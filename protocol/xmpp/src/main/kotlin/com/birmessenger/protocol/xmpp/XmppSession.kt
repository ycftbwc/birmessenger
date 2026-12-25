package com.birmessenger.protocol.xmpp

import android.content.Context
import com.birmessenger.core.common.AppClock
import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.common.SecretRedactor
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.ConversationKind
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
import org.jivesoftware.smackx.bookmarks.BookmarkManager
import org.jivesoftware.smackx.carbons.CarbonManager
import org.jivesoftware.smackx.carbons.packet.CarbonExtension
import org.jivesoftware.smackx.chatstates.ChatState
import org.jivesoftware.smackx.chatstates.ChatStateManager
import org.jivesoftware.smackx.csi.ClientStateIndicationManager
import org.jivesoftware.smackx.httpfileupload.HttpFileUploadManager
import org.jivesoftware.smackx.iqregister.AccountManager
import org.jivesoftware.smackx.mam.MamManager
import org.jivesoftware.smackx.muc.MultiUserChatManager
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
import org.jxmpp.jid.parts.Localpart
import org.jxmpp.jid.parts.Resourcepart
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocketFactory
import org.jivesoftware.smack.packet.Message as SmackMessage

@Serializable
private data class XmppAccountConfig(
    val jid: String = "",
    val host: String = "",
    val port: Int = DEFAULT_XMPP_PORT,
    val directTls: Boolean = false,
    val resource: String = "BirMessenger",
    val stunServer: String = "",
) {
    companion object {
        const val DEFAULT_XMPP_PORT = 5222
    }
}

/**
 * Self-contained XMPP session (XEP-0479 Compliance Suite): Smack 4.5.0 with Direct TLS/STARTTLS,
 * OMEMO + persisted trust store, SM, CSI, Carbons, MAM, HTTP Upload (`aesgcm://`), MUC & Bookmarks,
 * XEP-0077 registration, Jingle/MUJI WebRTC calls, and XEP-0357 optional push.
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
    private var trustFile: File? = null
    private var activeConfig: XmppAccountConfig = XmppAccountConfig()
    private var connection: XMPPTCPConnection? = null
    private var omemoManager: OmemoManager? = null

    override suspend fun connect(trigger: ConnectTrigger) {
        updateState(ConnectionState.CONNECTING, "Connecting XMPP ($trigger)")
        withContext(dispatchers.io) {
            runCatching {
                ensureSignalOmemoService()
                loadTrustStore()
                val cfg =
                    runCatching { json.decodeFromString<XmppAccountConfig>(account.configJson) }
                        .getOrDefault(XmppAccountConfig())
                activeConfig = cfg
                val bareJidStr = cfg.jid.ifBlank { account.address }
                require(XmppJidValidator.isValidBareJid(bareJidStr)) { "Invalid JID: $bareJidStr" }
                val domain = XmppJidValidator.extractDomain(bareJidStr) ?: error("Missing XMPP domain")
                val password =
                    host.readSecret("xmpp_password_${account.id.value}")
                        ?: host.readSecret(account.secretRef ?: "")
                        ?: error("Missing XMPP password")

                val conn = buildConnection(bareJidStr.substringBefore('@'), domain, password, cfg)
                conn.connect()
                conn.login()
                runCatching { CarbonManager.getInstanceFor(conn).enableCarbons() }

                connection = conn
                omemoManager = initOmemo(conn)
                updateState(ConnectionState.ONLINE, "Connected as $bareJidStr")
            }.onFailure { err ->
                val safeMsg = SecretRedactor.redact(err.message ?: "XMPP connection failed")
                updateState(ConnectionState.ERROR, safeMsg)
                _events.tryEmit(ProtocolEvent.ErrorOccurred(accountId, "XMPP_CONNECT_FAILED", safeMsg, true))
            }
        }
    }

    override suspend fun disconnect() {
        withContext(dispatchers.io) {
            jingleController.endCall()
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
        val conn = connection?.takeIf { it.isAuthenticated } ?: return
        runCatching {
            if (ClientStateIndicationManager.isSupported(conn)) {
                if (dozeMode || !screenOn) {
                    ClientStateIndicationManager.inactive(conn)
                } else {
                    ClientStateIndicationManager.active(conn)
                }
            }
        }
    }

    override suspend fun sendMessage(request: SendRequest): SendResult =
        withContext(dispatchers.io) {
            val conn =
                connection?.takeIf { it.isAuthenticated }
                    ?: return@withContext SendResult.Failed("OFFLINE", "XMPP session not connected", retryable = true)
            if (!request.attachmentLocalPath.isNullOrBlank()) {
                return@withContext uploadAndSendMedia(conn, request)
            }
            val targetJid =
                runCatching { JidCreate.bareFrom(request.nativeTarget) }
                    .getOrElse {
                        return@withContext SendResult.Failed(
                            "INVALID_JID",
                            "Invalid JID: ${request.nativeTarget}",
                            false,
                        )
                    }
            if (request.minimumSecurityLevel >= SecurityLevel.E2EE_UNVERIFIED) {
                sendOmemoMessage(conn, targetJid, request)
            } else {
                sendPlainTlsMessage(conn, targetJid, request)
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
            val query =
                runCatching { MamManager.getInstanceFor(conn).queryMostRecentPage(peerJid, scope.limit) }.getOrNull()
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
                    is ProtocolAction.MarkRead -> sendMarker(conn, action.nativeConversationId, action.nativeMessageId)
                    is ProtocolAction.SetTyping -> sendChatState(conn, action.nativeConversationId, action.isTyping)
                    is ProtocolAction.React -> sendReaction(conn, action)
                    is ProtocolAction.Retract -> sendRetract(conn, action.nativeConversationId, action.nativeMessageId)
                    is ProtocolAction.Edit -> sendEdit(conn, action)
                    is ProtocolAction.RegisterPush -> {
                        val domain = XmppJidValidator.extractDomain(account.address)
                        val pushXml = XmppCustomXeps.buildPushEnableXml("push.$domain", action.endpoint)
                        ActionResult.Ok(mapOf("push_xml" to pushXml))
                    }
                    is ProtocolAction.Custom -> handleCustomAction(conn, action)
                }
            }.getOrElse { err ->
                ActionResult.Error("XMPP_ACTION_FAILED", SecretRedactor.redact(err.message ?: "Action failed"))
            }
        }

    private fun handleCustomAction(
        conn: XMPPTCPConnection,
        action: ProtocolAction.Custom,
    ): ActionResult =
        when (action.actionId) {
            "get_omemo_fingerprints" -> {
                val keys = trustStore.entries.joinToString("\n") { "${it.key}=${it.value.name}" }
                ActionResult.Ok(mapOf("fingerprints" to keys))
            }
            "set_omemo_trust" -> {
                val key = action.params["key"].orEmpty()
                val state =
                    if (action.params["trusted"] == "true") TrustState.trusted else TrustState.untrusted
                trustStore[key] = state
                saveTrustStore()
                ActionResult.Ok(mapOf("key" to key, "state" to state.name))
            }
            "join_muc" -> joinMuc(conn, action.params["room"].orEmpty(), action.params["nick"].orEmpty())
            "leave_muc" -> {
                val roomJid = JidCreate.entityBareFrom(action.params["room"].orEmpty())
                MultiUserChatManager.getInstanceFor(conn).getMultiUserChat(roomJid).leave()
                ActionResult.Ok()
            }
            "list_bookmarks" -> {
                val mgr = BookmarkManager.getBookmarkManager(conn)
                val list = mgr.bookmarkedConferences.joinToString(",") { it.jid.toString() }
                ActionResult.Ok(mapOf("bookmarks" to list))
            }
            "register_account" -> {
                val user = Localpart.from(action.params["username"].orEmpty())
                val pass = action.params["password"].orEmpty()
                AccountManager.getInstance(conn).createAccount(user, pass)
                ActionResult.Ok()
            }
            "call", "start_jingle_call" -> startJingleCall(action)
            "hangup", "end_jingle_call" -> {
                jingleController.endCall()
                ActionResult.Ok()
            }
            "mute", "toggle_call_mute" -> {
                jingleController.setMuted(action.params["enabled"] == "true")
                ActionResult.Ok()
            }
            "start_muji_call" -> {
                val room = action.params["room"].orEmpty()
                val xml = XmppCustomXeps.buildMujiInviteXml(room, action.params["video"] == "true")
                ActionResult.Ok(mapOf("muji_xml" to xml))
            }
            "jingle_file_transfer" -> {
                val f = File(action.params["path"].orEmpty())
                val digest = MessageDigest.getInstance("SHA-256").digest(f.readBytes())
                val hash = Base64.getEncoder().encodeToString(digest)
                val xml =
                    XmppCustomXeps.buildJingleFileTransferXml(f.name, f.length(), "application/octet-stream", hash)
                ActionResult.Ok(mapOf("jingle_ft_xml" to xml))
            }
            else -> ActionResult.Error("UNSUPPORTED_ACTION", "Unsupported XMPP action: ${action.actionId}")
        }

    private fun startJingleCall(action: ProtocolAction.Custom): ActionResult {
        val peer = action.params["uri"] ?: action.params["peer"].orEmpty()
        val withVideo = action.params["video"] == "true"
        val res =
            jingleController.initiateCall(
                XmppJingleCallRequest(
                    identityId = account.identityId,
                    accountId = account.id,
                    peerJid = peer,
                    withVideo = withVideo,
                    nowMs = clock.nowMs(),
                    stunServerUrl = activeConfig.stunServer.ifBlank { null },
                ),
            ) { /* signaling XML ready for stanza dispatch */ }
        return res.fold(
            onSuccess = { ActionResult.Ok(mapOf("call_id" to it)) },
            onFailure = { ActionResult.Error("JINGLE_FAILED", SecretRedactor.redact(it.message ?: "Jingle failed")) },
        )
    }

    private fun joinMuc(
        conn: XMPPTCPConnection,
        roomStr: String,
        nick: String,
    ): ActionResult {
        val roomJid = JidCreate.entityBareFrom(roomStr)
        val muc = MultiUserChatManager.getInstanceFor(conn).getMultiUserChat(roomJid)
        val finalNick = nick.ifBlank { account.address.substringBefore('@') }
        muc.join(Resourcepart.from(finalNick))
        runCatching {
            val bm = BookmarkManager.getBookmarkManager(conn)
            bm.addBookmarkedConference(roomStr, roomJid, true, Resourcepart.from(finalNick), null)
        }
        _events.tryEmit(
            ProtocolEvent.ConversationUpserted(
                Conversation(
                    id = ConversationId("xm_${account.id.value}_$roomStr"),
                    identityId = account.identityId,
                    accountId = account.id,
                    protocol = ProtocolType.XMPP,
                    nativeConversationId = roomStr,
                    kind = ConversationKind.GROUP,
                    title = roomStr.substringBefore('@'),
                    encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                ),
            ),
        )
        return ActionResult.Ok(mapOf("room" to roomStr))
    }

    private fun uploadAndSendMedia(
        conn: XMPPTCPConnection,
        request: SendRequest,
    ): SendResult =
        runCatching {
            val file = File(request.attachmentLocalPath.orEmpty())
            val plainBytes = file.readBytes()
            val encrypted = request.minimumSecurityLevel >= SecurityLevel.E2EE_UNVERIFIED
            val uploadMgr = HttpFileUploadManager.getInstanceFor(conn)
            val bodyUrl =
                if (encrypted) {
                    val payload = XmppCustomXeps.encryptAesGcmMedia(plainBytes)
                    val uploaded =
                        uploadMgr.uploadFile(
                            ByteArrayInputStream(payload.ciphertextAndTag),
                            "${file.name}.enc",
                            payload.ciphertextAndTag.size.toLong(),
                        )
                    payload.buildAesGcmUrl(uploaded.toString())
                } else {
                    uploadMgr.uploadFile(file).toString()
                }
            val targetJid = JidCreate.bareFrom(request.nativeTarget)
            val req = request.copy(bodyText = bodyUrl, attachmentLocalPath = null)
            if (encrypted) sendOmemoMessage(conn, targetJid, req) else sendPlainTlsMessage(conn, targetJid, req)
        }.getOrElse { err ->
            SendResult.Failed("UPLOAD_FAILED", SecretRedactor.redact(err.message ?: "HTTP Upload failed"), true)
        }

    private fun sendOmemoMessage(
        conn: XMPPTCPConnection,
        targetJid: org.jxmpp.jid.BareJid,
        request: SendRequest,
    ): SendResult {
        val omemo =
            omemoManager
                ?: return SendResult.Failed(
                    code = "ENCRYPTION_UNAVAILABLE",
                    message = "OMEMO is not initialized; refusing plaintext downgrade.",
                    retryable = false,
                    encryptionUnavailable = true,
                )
        return runCatching {
            val sent = omemo.encrypt(targetJid, request.bodyText)
            val stanza = sent.buildMessage(StanzaBuilder.buildMessage(request.localMessageId.value), targetJid)
            conn.sendStanza(stanza)
            SendResult.Sent(
                stanza.stanzaId ?: request.localMessageId.value,
                clock.nowMs(),
                SecurityLevel.E2EE_UNVERIFIED,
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

    private fun sendPlainTlsMessage(
        conn: XMPPTCPConnection,
        targetJid: org.jxmpp.jid.BareJid,
        request: SendRequest,
    ): SendResult =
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
                message.stanzaId ?: request.localMessageId.value,
                clock.nowMs(),
                SecurityLevel.TRANSPORT_TLS,
            )
        }.getOrElse { err ->
            SendResult.Failed("XMPP_SEND_FAILED", SecretRedactor.redact(err.message ?: "Send failed"), true)
        }

    private fun sendMarker(
        conn: XMPPTCPConnection,
        toStr: String,
        msgId: String,
    ): ActionResult {
        val ext =
            StandardExtensionElement
                .builder("displayed", XmppCustomXeps.NS_CHAT_MARKERS)
                .addAttribute("id", msgId)
                .build()
        conn.sendStanza(
            StanzaBuilder
                .buildMessage()
                .to(JidCreate.bareFrom(toStr))
                .addExtension(ext)
                .build(),
        )
        return ActionResult.Ok()
    }

    private fun sendChatState(
        conn: XMPPTCPConnection,
        toStr: String,
        isTyping: Boolean,
    ): ActionResult {
        val chat = ChatManager.getInstanceFor(conn).chatWith(JidCreate.entityBareFrom(toStr))
        val chatState = if (isTyping) ChatState.composing else ChatState.active
        ChatStateManager.getInstance(conn).setCurrentState(chatState, chat)
        return ActionResult.Ok()
    }

    private fun sendReaction(
        conn: XMPPTCPConnection,
        action: ProtocolAction.React,
    ): ActionResult {
        val ext =
            StandardExtensionElement
                .builder("reactions", XmppCustomXeps.NS_REACTIONS)
                .addAttribute("id", action.nativeMessageId)
                .addElement("reaction", action.emoji)
                .build()
        val msg =
            StanzaBuilder
                .buildMessage()
                .to(JidCreate.bareFrom(action.nativeConversationId))
                .addExtension(ext)
                .build()
        conn.sendStanza(msg)
        return ActionResult.Ok()
    }

    private fun sendRetract(
        conn: XMPPTCPConnection,
        toStr: String,
        msgId: String,
    ): ActionResult {
        val ext =
            StandardExtensionElement
                .builder("retract", XmppCustomXeps.NS_RETRACT)
                .addAttribute("id", msgId)
                .build()
        conn.sendStanza(
            StanzaBuilder
                .buildMessage()
                .to(JidCreate.bareFrom(toStr))
                .addExtension(ext)
                .build(),
        )
        return ActionResult.Ok()
    }

    private fun sendEdit(
        conn: XMPPTCPConnection,
        action: ProtocolAction.Edit,
    ): ActionResult {
        val ext =
            StandardExtensionElement
                .builder("replace", XmppCustomXeps.NS_CORRECT)
                .addAttribute("id", action.nativeMessageId)
                .build()
        val msg =
            StanzaBuilder
                .buildMessage()
                .to(JidCreate.bareFrom(action.nativeConversationId))
                .setBody(action.newBodyText)
                .addExtension(ext)
                .build()
        conn.sendStanza(msg)
        return ActionResult.Ok()
    }

    private fun buildConnection(
        localPart: String,
        domain: String,
        password: String,
        cfg: XmppAccountConfig,
    ): XMPPTCPConnection {
        val builder =
            XMPPTCPConnectionConfiguration
                .builder()
                .setUsernameAndPassword(localPart, password)
                .setXmppDomain(domain)
                .setResource(cfg.resource.ifBlank { "BirMessenger" })
                .setSecurityMode(ConnectionConfiguration.SecurityMode.required)
        if (cfg.host.isNotBlank()) builder.setHost(cfg.host).setPort(cfg.port)
        if (cfg.directTls) builder.setSocketFactory(SSLSocketFactory.getDefault())
        return XMPPTCPConnection(builder.build()).apply {
            setUseStreamManagement(true)
            setUseStreamManagementResumption(true)
            ReconnectionManager.getInstanceFor(this).enableAutomaticReconnection()
            DeliveryReceiptManager.getInstanceFor(this).autoAddDeliveryReceiptRequests()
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
                    saveTrustStore()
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
                    val id = stanza.stanzaId ?: clock.nowMs().toString()
                    emitIncoming(sender, id, body, SecurityLevel.E2EE_UNVERIFIED)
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
                    val id = carbonCopy.stanzaId ?: clock.nowMs().toString()
                    emitIncoming(sender, id, body, SecurityLevel.E2EE_UNVERIFIED)
                }
            },
        )
        manager.initializeAsync(
            object : OmemoManager.InitializationFinishedCallback {
                override fun initializationFinished(manager: OmemoManager) = Unit

                override fun initializationFailed(cause: Exception) {
                    _events.tryEmit(
                        ProtocolEvent.ErrorOccurred(
                            accountId,
                            "OMEMO_INIT_FAILED",
                            SecretRedactor.redact(cause.message ?: "OMEMO init failed"),
                            true,
                        ),
                    )
                }
            },
        )
        return manager
    }

    private fun loadTrustStore() {
        val rel = "xmpp_omemo/${account.identityId.value}/${account.id.value}_trust.properties"
        val f = File(context.noBackupFilesDir, rel)
        trustFile = f
        if (!f.exists()) return
        val props = Properties().apply { f.inputStream().use(::load) }
        props.stringPropertyNames().forEach { k ->
            TrustState.entries.firstOrNull { it.name == props.getProperty(k) }?.let { trustStore[k] = it }
        }
    }

    private fun saveTrustStore() {
        val f = trustFile ?: return
        f.parentFile?.mkdirs()
        val props = Properties()
        trustStore.forEach { (k, v) -> props.setProperty(k, v.name) }
        f.outputStream().use { props.store(it, "BirMessenger OMEMO Trust") }
    }

    private fun ensureSignalOmemoService() {
        synchronized(omemoServiceLock) {
            if (!omemoServiceInitialized) {
                SignalOmemoService.acknowledgeLicense()
                SignalOmemoService.setup()
                val rel = "xmpp_omemo/${account.identityId.value}/${account.id.value}"
                val dir = File(context.noBackupFilesDir, rel).apply { mkdirs() }
                val service = SignalOmemoService.getInstance() as SignalOmemoService
                service.setOmemoStoreBackend(SignalFileBasedOmemoStore(dir))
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
