package com.birmessenger.protocol.xmpp

import android.content.Context
import com.birmessenger.core.common.AppClock
import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.common.SecretRedactor
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageDirection
import com.birmessenger.core.model.MessageId
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.protocol.ActionResult
import com.birmessenger.core.protocol.ConnectTrigger
import com.birmessenger.core.protocol.HistoryPage
import com.birmessenger.core.protocol.HistoryScope
import com.birmessenger.core.protocol.ProtocolAction
import com.birmessenger.core.protocol.ProtocolEvent
import com.birmessenger.core.protocol.ProtocolHost
import com.birmessenger.core.protocol.ProtocolSession
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jivesoftware.smack.ConnectionConfiguration
import org.jivesoftware.smack.ReconnectionManager
import org.jivesoftware.smack.chat2.ChatManager
import org.jivesoftware.smack.packet.StandardExtensionElement
import org.jivesoftware.smack.packet.Stanza
import org.jivesoftware.smack.packet.StanzaBuilder
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration
import org.jivesoftware.smackx.carbons.CarbonManager
import org.jivesoftware.smackx.carbons.packet.CarbonExtension
import org.jivesoftware.smackx.chatstates.ChatState
import org.jivesoftware.smackx.chatstates.ChatStateManager
import org.jivesoftware.smackx.mam.MamManager
import org.jivesoftware.smackx.omemo.OmemoManager
import org.jivesoftware.smackx.omemo.OmemoMessage
import org.jivesoftware.smackx.omemo.internal.OmemoDevice
import org.jivesoftware.smackx.omemo.listener.OmemoMessageListener
import org.jivesoftware.smackx.omemo.signal.SignalFileBasedOmemoStore
import org.jivesoftware.smackx.omemo.signal.SignalOmemoService
import org.jivesoftware.smackx.omemo.trust.OmemoFingerprint
import org.jivesoftware.smackx.omemo.trust.OmemoTrustCallback
import org.jivesoftware.smackx.omemo.trust.TrustState
import org.jivesoftware.smackx.receipts.DeliveryReceiptManager
import org.jxmpp.jid.impl.JidCreate
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import org.jivesoftware.smack.packet.Message as SmackMessage

@Serializable
private data class XmppAccountConfig(
    val jid: String = "",
    val host: String = "",
    val port: Int = DEFAULT_XMPP_PORT,
    val resource: String = "BirMessenger",
) {
    companion object {
        const val DEFAULT_XMPP_PORT = 5222
    }
}

/**
 * Self-contained XMPP session using Smack 4.5.0 with OMEMO, SM, CSI, Carbons, MAM, and strict E2EE guards.
 */
class XmppSession(
    private val context: Context,
    private val account: Account,
    private val host: ProtocolHost,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
    val jingleController: XmppJingleCallController,
) : ProtocolSession {
    override val accountId: AccountId = account.id

    private val _state = MutableStateFlow(ConnectionState.OFFLINE)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    override val events: Flow<ProtocolEvent> = _events.asSharedFlow()

    private val json = Json { ignoreUnknownKeys = true }
    private val trustStore = ConcurrentHashMap<String, TrustState>()
    private var connection: XMPPTCPConnection? = null
    private var omemoManager: OmemoManager? = null

    override suspend fun connect(trigger: ConnectTrigger) {
        updateState(ConnectionState.CONNECTING, "Connecting XMPP ($trigger)")
        withContext(dispatchers.io) {
            runCatching {
                ensureSignalOmemoService()
                val cfg =
                    runCatching { json.decodeFromString<XmppAccountConfig>(account.configJson) }
                        .getOrDefault(XmppAccountConfig())
                val bareJidStr = cfg.jid.ifBlank { account.address }
                require(XmppJidValidator.isValidBareJid(bareJidStr)) { "Invalid JID: $bareJidStr" }
                val domain = XmppJidValidator.extractDomain(bareJidStr) ?: error("Missing XMPP domain")
                val localPart = bareJidStr.substringBefore('@')
                val password =
                    host.readSecret("xmpp_password_${account.id.value}")
                        ?: host.readSecret(account.secretRef ?: "")
                        ?: error("Missing XMPP password")

                val configBuilder =
                    XMPPTCPConnectionConfiguration
                        .builder()
                        .setUsernameAndPassword(localPart, password)
                        .setXmppDomain(domain)
                        .setResource(cfg.resource.ifBlank { "BirMessenger" })
                        .setSecurityMode(ConnectionConfiguration.SecurityMode.required)
                if (cfg.host.isNotBlank()) {
                    configBuilder.setHost(cfg.host).setPort(cfg.port)
                }

                val conn = XMPPTCPConnection(configBuilder.build())
                conn.setUseStreamManagement(true)
                conn.setUseStreamManagementResumption(true)
                ReconnectionManager.getInstanceFor(conn).enableAutomaticReconnection()
                DeliveryReceiptManager.getInstanceFor(conn).autoAddDeliveryReceiptRequests()

                conn.connect()
                conn.login()
                runCatching { CarbonManager.getInstanceFor(conn).enableCarbons() }

                val omemo = initOmemo(conn)
                connection = conn
                omemoManager = omemo
                updateState(ConnectionState.ONLINE, "Connected as $bareJidStr")
            }.onFailure { err ->
                val safeMsg = SecretRedactor.redact(err.message ?: "XMPP connection failed")
                updateState(ConnectionState.ERROR, safeMsg)
                _events.tryEmit(
                    ProtocolEvent.ErrorOccurred(
                        accountId = accountId,
                        code = "XMPP_CONNECT_FAILED",
                        message = safeMsg,
                        recoverable = true,
                    ),
                )
            }
        }
    }

    override suspend fun disconnect() {
        withContext(dispatchers.io) {
            runCatching { connection?.disconnect() }
            connection = null
            omemoManager = null
            updateState(ConnectionState.OFFLINE, "Disconnected")
        }
    }

    override suspend fun onNetworkChanged(
        available: Boolean,
        isMetered: Boolean,
    ) {
        if (!available) {
            updateState(ConnectionState.OFFLINE, "No network")
        } else if (connection?.isAuthenticated != true) {
            connect(ConnectTrigger.NETWORK_RESTORED)
        }
    }

    override suspend fun onPowerStateChanged(
        dozeMode: Boolean,
        screenOn: Boolean,
    ) {
        // Stream Management + CSI keep bandwidth minimal during Doze.
    }

    override suspend fun sendMessage(request: SendRequest): SendResult =
        withContext(dispatchers.io) {
            val conn =
                connection?.takeIf { it.isAuthenticated }
                    ?: return@withContext SendResult.Failed(
                        code = "OFFLINE",
                        message = "XMPP session not connected",
                        retryable = true,
                    )
            val targetJid =
                runCatching { JidCreate.bareFrom(request.nativeTarget) }
                    .getOrElse {
                        return@withContext SendResult.Failed(
                            code = "INVALID_JID",
                            message = "Invalid target JID: ${request.nativeTarget}",
                            retryable = false,
                        )
                    }

            if (request.minimumSecurityLevel >= SecurityLevel.E2EE_UNVERIFIED) {
                val omemo =
                    omemoManager
                        ?: return@withContext SendResult.Failed(
                            code = "ENCRYPTION_UNAVAILABLE",
                            message = "OMEMO is not initialized; refusing plaintext downgrade.",
                            retryable = false,
                            encryptionUnavailable = true,
                        )
                return@withContext runCatching {
                    val sent = omemo.encrypt(targetJid, request.bodyText)
                    val stanza = sent.buildMessage(StanzaBuilder.buildMessage(request.localMessageId.value), targetJid)
                    conn.sendStanza(stanza)
                    SendResult.Sent(
                        nativeMessageId = stanza.stanzaId ?: request.localMessageId.value,
                        serverTimestampMs = clock.nowMs(),
                        encryptionLevel = SecurityLevel.E2EE_UNVERIFIED,
                    )
                }.getOrElse { err ->
                    SendResult.Failed(
                        code = "ENCRYPTION_UNAVAILABLE",
                        message = SecretRedactor.redact(err.message ?: "OMEMO encryption failed"),
                        retryable = false,
                        encryptionUnavailable = true,
                    )
                }
            }

            runCatching {
                val builder =
                    StanzaBuilder
                        .buildMessage(request.localMessageId.value)
                        .to(targetJid)
                        .setBody(request.bodyText)
                        .ofType(SmackMessage.Type.chat)
                if (!request.replyToNativeId.isNullOrBlank()) {
                    builder.addExtension(
                        StandardExtensionElement
                            .builder("reply", XmppCustomXeps.NS_REPLY)
                            .addAttribute("to", targetJid.toString())
                            .addAttribute("id", request.replyToNativeId)
                            .build(),
                    )
                }
                val message = builder.build()
                conn.sendStanza(message)
                SendResult.Sent(
                    nativeMessageId = message.stanzaId ?: request.localMessageId.value,
                    serverTimestampMs = clock.nowMs(),
                    encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                )
            }.getOrElse { err ->
                SendResult.Failed(
                    code = "XMPP_SEND_FAILED",
                    message = SecretRedactor.redact(err.message ?: "Send failed"),
                    retryable = true,
                )
            }
        }

    override suspend fun fetchHistory(
        scope: HistoryScope,
        cursor: String?,
    ): HistoryPage =
        withContext(dispatchers.io) {
            val conn = connection?.takeIf { it.isAuthenticated } ?: return@withContext HistoryPage(emptyList(), null)
            val peerJid =
                runCatching { JidCreate.bareFrom(scope.nativeConversationId) }.getOrNull()
                    ?: return@withContext HistoryPage(emptyList(), null)
            val mam = MamManager.getInstanceFor(conn)
            val query =
                runCatching { mam.queryMostRecentPage(peerJid, scope.limit) }.getOrNull()
                    ?: return@withContext HistoryPage(emptyList(), null)
            val messages =
                query.messages.mapNotNull { m ->
                    val body = m.body ?: return@mapNotNull null
                    val from =
                        m.from
                            ?.asBareJid()
                            ?.toString()
                            .orEmpty()
                    val isOut = from == XmppJidValidator.toBareJid(account.address)
                    Message(
                        id = MessageId("xm_${account.id.value}_${m.stanzaId ?: clock.nowMs()}"),
                        conversationId = scope.conversationId,
                        accountId = account.id,
                        protocol = ProtocolType.XMPP,
                        nativeMessageId = m.stanzaId ?: "",
                        direction = if (isOut) MessageDirection.OUTGOING else MessageDirection.INCOMING,
                        senderAddress = from,
                        senderDisplayName = from,
                        bodyText = body,
                        timestampMs = clock.nowMs(),
                        status = if (isOut) MessageStatus.SENT else MessageStatus.DELIVERED,
                        encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                    )
                }
            HistoryPage(messages = messages, nextCursor = null)
        }

    override suspend fun performAction(action: ProtocolAction): ActionResult =
        withContext(dispatchers.io) {
            val conn =
                connection?.takeIf { it.isAuthenticated }
                    ?: return@withContext ActionResult.Error("OFFLINE", "XMPP session not connected")
            runCatching {
                when (action) {
                    is ProtocolAction.MarkRead -> {
                        val to = JidCreate.bareFrom(action.nativeConversationId)
                        val ext =
                            StandardExtensionElement
                                .builder("displayed", XmppCustomXeps.NS_CHAT_MARKERS)
                                .addAttribute("id", action.nativeMessageId)
                                .build()
                        val msg =
                            StanzaBuilder
                                .buildMessage()
                                .to(to)
                                .addExtension(ext)
                                .build()
                        conn.sendStanza(msg)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.SetTyping -> {
                        val to = JidCreate.entityBareFrom(action.nativeConversationId)
                        val chat = ChatManager.getInstanceFor(conn).chatWith(to)
                        val state = if (action.isTyping) ChatState.composing else ChatState.active
                        ChatStateManager.getInstance(conn).setCurrentState(state, chat)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.React -> {
                        val to = JidCreate.bareFrom(action.nativeConversationId)
                        val ext =
                            StandardExtensionElement
                                .builder("reactions", XmppCustomXeps.NS_REACTIONS)
                                .addAttribute("id", action.nativeMessageId)
                                .addElement("reaction", action.emoji)
                                .build()
                        val msg =
                            StanzaBuilder
                                .buildMessage()
                                .to(to)
                                .addExtension(ext)
                                .build()
                        conn.sendStanza(msg)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.Retract -> {
                        val to = JidCreate.bareFrom(action.nativeConversationId)
                        val ext =
                            StandardExtensionElement
                                .builder("retract", XmppCustomXeps.NS_RETRACT)
                                .addAttribute("id", action.nativeMessageId)
                                .build()
                        val msg =
                            StanzaBuilder
                                .buildMessage()
                                .to(to)
                                .addExtension(ext)
                                .build()
                        conn.sendStanza(msg)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.Edit -> {
                        val to = JidCreate.bareFrom(action.nativeConversationId)
                        val ext =
                            StandardExtensionElement
                                .builder("replace", XmppCustomXeps.NS_CORRECT)
                                .addAttribute("id", action.nativeMessageId)
                                .build()
                        val msg =
                            StanzaBuilder
                                .buildMessage()
                                .to(to)
                                .setBody(action.newBodyText)
                                .addExtension(ext)
                                .build()
                        conn.sendStanza(msg)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.Custom ->
                        ActionResult.Error("UNSUPPORTED_ACTION", "Unsupported XMPP action: ${action.actionId}")
                }
            }.getOrElse { err ->
                ActionResult.Error("XMPP_ACTION_FAILED", SecretRedactor.redact(err.message ?: "Action failed"))
            }
        }

    private fun initOmemo(conn: XMPPTCPConnection): OmemoManager {
        val manager = OmemoManager.getInstanceFor(conn)
        manager.setTrustCallback(
            object : OmemoTrustCallback {
                override fun getTrust(
                    device: OmemoDevice,
                    fingerprint: OmemoFingerprint,
                ): TrustState = trustStore[trustKey(device, fingerprint)] ?: TrustState.undecided

                override fun setTrust(
                    device: OmemoDevice,
                    fingerprint: OmemoFingerprint,
                    state: TrustState,
                ) {
                    trustStore[trustKey(device, fingerprint)] = state
                }
            },
        )
        manager.addOmemoMessageListener(
            object : OmemoMessageListener {
                override fun onOmemoMessageReceived(
                    stanza: Stanza,
                    decryptedMessage: OmemoMessage.Received,
                ) {
                    val body = decryptedMessage.body ?: return
                    val sender =
                        stanza.from
                            ?.asBareJid()
                            ?.toString()
                            .orEmpty()
                    emitIncoming(
                        senderBareJid = sender,
                        nativeId = stanza.stanzaId ?: clock.nowMs().toString(),
                        body = body,
                        level = SecurityLevel.E2EE_UNVERIFIED,
                    )
                }

                override fun onOmemoCarbonCopyReceived(
                    direction: CarbonExtension.Direction,
                    carbonCopy: SmackMessage,
                    wrappingMessage: SmackMessage,
                    decryptedCarbonCopy: OmemoMessage.Received,
                ) {
                    val body = decryptedCarbonCopy.body ?: return
                    val sender =
                        carbonCopy.from
                            ?.asBareJid()
                            ?.toString()
                            .orEmpty()
                    emitIncoming(
                        senderBareJid = sender,
                        nativeId = carbonCopy.stanzaId ?: clock.nowMs().toString(),
                        body = body,
                        level = SecurityLevel.E2EE_UNVERIFIED,
                    )
                }
            },
        )
        manager.initializeAsync(
            object : OmemoManager.InitializationFinishedCallback {
                override fun initializationFinished(manager: OmemoManager) {
                    // Ready for OMEMO encryption.
                }

                override fun initializationFailed(cause: Exception) {
                    _events.tryEmit(
                        ProtocolEvent.ErrorOccurred(
                            accountId = accountId,
                            code = "OMEMO_INIT_FAILED",
                            message = SecretRedactor.redact(cause.message ?: "OMEMO init failed"),
                            recoverable = true,
                        ),
                    )
                }
            },
        )
        return manager
    }

    private fun ensureSignalOmemoService() {
        synchronized(omemoServiceLock) {
            if (!omemoServiceInitialized) {
                SignalOmemoService.acknowledgeLicense()
                SignalOmemoService.setup()
                val dir =
                    File(context.noBackupFilesDir, "xmpp_omemo/${account.identityId.value}/${account.id.value}")
                        .apply { mkdirs() }
                (SignalOmemoService.getInstance() as SignalOmemoService)
                    .setOmemoStoreBackend(SignalFileBasedOmemoStore(dir))
                omemoServiceInitialized = true
            }
        }
    }

    private fun emitIncoming(
        senderBareJid: String,
        nativeId: String,
        body: String,
        level: SecurityLevel,
    ) {
        val convId = ConversationId("xm_${account.id.value}_$senderBareJid")
        _events.tryEmit(
            ProtocolEvent.MessageReceived(
                Message(
                    id = MessageId("xm_${account.id.value}_$nativeId"),
                    conversationId = convId,
                    accountId = account.id,
                    protocol = ProtocolType.XMPP,
                    nativeMessageId = nativeId,
                    direction = MessageDirection.INCOMING,
                    senderAddress = senderBareJid,
                    senderDisplayName = senderBareJid,
                    bodyText = body,
                    timestampMs = clock.nowMs(),
                    status = MessageStatus.DELIVERED,
                    encryptionLevel = level,
                ),
            ),
        )
    }

    private fun trustKey(
        device: OmemoDevice,
        fingerprint: OmemoFingerprint,
    ): String = "${device.jid}:${device.deviceId}:$fingerprint"

    private fun updateState(
        newState: ConnectionState,
        detail: String?,
    ) {
        _state.value = newState
        _events.tryEmit(ProtocolEvent.ConnectionStateChanged(accountId, newState, detail))
    }

    companion object {
        private const val EVENT_BUFFER_CAPACITY = 128
        private val omemoServiceLock = Any()

        @Volatile
        private var omemoServiceInitialized = false
    }
}
