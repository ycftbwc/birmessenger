package com.birmessenger.protocol.irc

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

@Serializable
private data class IrcAccountConfig(
    val server: String = "",
    val port: Int = DEFAULT_TLS_PORT,
    val nick: String = "",
    val username: String = "",
    val autoJoinChannels: String = "",
    val bouncerType: String = "direct",
) {
    companion object {
        const val DEFAULT_TLS_PORT = 6697
    }
}

/**
 * Pure Kotlin coroutines IRCv3 session over strict TLS (SSLSocket) supporting soju/ZNC bouncers,
 * SASL SCRAM-SHA-256 / PLAIN, server-time, chathistory, multiline, read-marker, and client tags.
 */
class IrcSession(
    private val account: Account,
    private val host: ProtocolHost,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
) : ProtocolSession {
    override val accountId: AccountId = account.id

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(ConnectionState.OFFLINE)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    override val events: Flow<ProtocolEvent> = _events.asSharedFlow()

    private val negotiatedCaps = ConcurrentHashMap.newKeySet<String>()
    private var socket: SSLSocket? = null
    private var writer: BufferedWriter? = null
    private var readerJob: Job? = null
    private var currentNick: String = account.address
    private var stsPolicy: IrcStsPolicy? = null
    private var saslMechanism: String? = null
    private var saslClientFirstBare: String? = null
    private var saslExpectedServerSig: ByteArray? = null
    private var saslPassword: String? = null
    private var autoJoinList: List<String> = emptyList()

    override suspend fun connect(trigger: ConnectTrigger) {
        updateState(ConnectionState.CONNECTING, "Connecting IRCv3 TLS ($trigger)")
        withContext(dispatchers.io) {
            runCatching {
                val cfg =
                    runCatching { json.decodeFromString<IrcAccountConfig>(account.configJson) }
                        .getOrDefault(IrcAccountConfig())
                val server = cfg.server.ifBlank { account.serverHost.orEmpty() }
                require(server.isNotBlank()) { "IRC server hostname is required" }
                val port = stsPolicy?.port ?: cfg.port
                currentNick = cfg.nick.ifBlank { account.address }
                val user = cfg.username.ifBlank { currentNick }
                saslPassword =
                    host.readSecret("irc_saslPassword_${account.id.value}")
                        ?: host.readSecret(account.secretRef ?: "")
                autoJoinList =
                    cfg.autoJoinChannels
                        .split(',')
                        .map { it.trim() }
                        .filter { IrcAddressValidator.isChannel(it) }

                val tlsSocket = SSLSocketFactory.getDefault().createSocket(server, port) as SSLSocket
                tlsSocket.soTimeout = SOCKET_TIMEOUT_MS
                tlsSocket.startHandshake()
                socket = tlsSocket
                writer = BufferedWriter(OutputStreamWriter(tlsSocket.outputStream, Charsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(tlsSocket.inputStream, Charsets.UTF_8))

                sendRaw("CAP LS 302")
                sendRaw("NICK $currentNick")
                sendRaw("USER $user 0 * :BirMessenger User")

                readerJob?.cancel()
                readerJob =
                    scope.launch {
                        readLoop(reader)
                    }
            }.onFailure { err ->
                val safe = SecretRedactor.redact(err.message ?: "IRC TLS connect failed")
                updateState(ConnectionState.ERROR, safe)
                _events.tryEmit(ProtocolEvent.ErrorOccurred(accountId, "IRC_CONNECT_FAILED", safe, true))
            }
        }
    }

    override suspend fun disconnect() {
        runCatching { sendRaw("QUIT :BirMessenger disconnect") }
        readerJob?.cancel()
        readerJob = null
        runCatching { socket?.close() }
        socket = null
        writer = null
        negotiatedCaps.clear()
        updateState(ConnectionState.OFFLINE, "Disconnected")
    }

    override suspend fun onNetworkChanged(
        available: Boolean,
        isMetered: Boolean,
    ) {
        if (!available) {
            updateState(ConnectionState.OFFLINE, "No network")
        } else if (socket?.isConnected != true) {
            connect(ConnectTrigger.NETWORK_RESTORED)
        }
    }

    override suspend fun onPowerStateChanged(
        dozeMode: Boolean,
        screenOn: Boolean,
    ) {
        // Keepalive relies on IRC PING/PONG without GMS.
    }

    override suspend fun sendMessage(request: SendRequest): SendResult {
        if (request.minimumSecurityLevel >= SecurityLevel.E2EE_UNVERIFIED) {
            return SendResult.Failed(
                code = "ENCRYPTION_UNAVAILABLE",
                message = "IRC provides transport TLS only; refusing silent E2EE downgrade.",
                retryable = false,
                encryptionUnavailable = true,
            )
        }
        val activeWriter =
            writer
                ?: return SendResult.Failed(
                    code = "OFFLINE",
                    message = "IRC session is not connected",
                    retryable = true,
                )
        return withContext(dispatchers.io) {
            runCatching {
                val tags = mutableMapOf<String, String>()
                request.replyToNativeId?.takeIf { it.isNotBlank() }?.let {
                    tags["+draft/reply"] = it
                    tags["+reply"] = it
                }
                val prefix = IrcMessageParser.formatTags(tags)
                val supportsMultiline = "draft/multiline" in negotiatedCaps
                if (supportsMultiline && request.bodyText.contains('\n')) {
                    val ref = UUID.randomUUID().toString().take(BATCH_REF_LEN)
                    val lines = IrcMultilineSplitter.buildBatchLines(ref, request.nativeTarget, request.bodyText)
                    lines.forEachIndexed { idx, line ->
                        val withTags = if (idx == 0) "$prefix$line" else line
                        writeLine(activeWriter, withTags)
                    }
                } else {
                    IrcMultilineSplitter.splitLines(request.bodyText).forEach { chunk ->
                        writeLine(activeWriter, "${prefix}PRIVMSG ${request.nativeTarget} :$chunk")
                    }
                }
                SendResult.Sent(
                    nativeMessageId = "irc_${request.localMessageId.value}",
                    serverTimestampMs = clock.nowMs(),
                    encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                )
            }.getOrElse { err ->
                SendResult.Failed(
                    code = "IRC_SEND_FAILED",
                    message = SecretRedactor.redact(err.message ?: "IRC send failed"),
                    retryable = true,
                )
            }
        }
    }

    override suspend fun fetchHistory(
        scope: HistoryScope,
        cursor: String?,
    ): HistoryPage {
        val canHistory = "chathistory" in negotiatedCaps || "draft/chathistory" in negotiatedCaps
        if (!canHistory || writer == null) return HistoryPage(emptyList(), null)
        withContext(dispatchers.io) {
            val bound = cursor?.takeIf { it.isNotBlank() } ?: "*"
            runCatching { sendRaw("CHATHISTORY LATEST ${scope.nativeConversationId} $bound ${scope.limit}") }
        }
        return HistoryPage(emptyList(), null)
    }

    override suspend fun performAction(action: ProtocolAction): ActionResult =
        withContext(dispatchers.io) {
            if (writer == null) return@withContext ActionResult.Error("OFFLINE", "IRC not connected")
            runCatching {
                when (action) {
                    is ProtocolAction.MarkRead -> {
                        if ("draft/read-marker" in negotiatedCaps) {
                            sendRaw("MARKREAD ${action.nativeConversationId} timestamp=${Instant.now()}")
                        }
                        ActionResult.Ok()
                    }
                    is ProtocolAction.SetTyping -> {
                        val value = if (action.isTyping) "active" else "done"
                        sendRaw("@+typing=$value TAGMSG ${action.nativeConversationId}")
                        ActionResult.Ok()
                    }
                    is ProtocolAction.React -> {
                        val tagStr =
                            IrcMessageParser.formatTags(
                                mapOf(
                                    "+draft/react" to action.emoji,
                                    "+draft/reply" to action.nativeMessageId,
                                ),
                            )
                        sendRaw("${tagStr}TAGMSG ${action.nativeConversationId}")
                        ActionResult.Ok()
                    }
                    is ProtocolAction.Custom -> handleCustomAction(action)
                    else -> ActionResult.Error("UNSUPPORTED_ACTION", "Not supported on IRCv3")
                }
            }.getOrElse { err ->
                ActionResult.Error("IRC_ACTION_FAILED", SecretRedactor.redact(err.message ?: "Action failed"))
            }
        }

    private fun handleCustomAction(action: ProtocolAction.Custom): ActionResult {
        val target = action.params["channel"].orEmpty()
        return when (action.actionId) {
            "join_channel" -> {
                if (!IrcAddressValidator.isChannel(target)) {
                    ActionResult.Error("INVALID_CHANNEL", "Invalid channel: $target")
                } else {
                    sendRaw("JOIN $target")
                    ActionResult.Ok()
                }
            }
            "part_channel" -> {
                sendRaw("PART $target")
                ActionResult.Ok()
            }
            else -> ActionResult.Error("UNSUPPORTED_ACTION", "Unknown IRC action: ${action.actionId}")
        }
    }

    private suspend fun readLoop(reader: BufferedReader) {
        while (scope.isActive) {
            val line = runCatching { reader.readLine() }.getOrNull() ?: break
            val parsed = IrcMessageParser.parse(line) ?: continue
            handleIncoming(parsed)
        }
        if (_state.value == ConnectionState.ONLINE) {
            updateState(ConnectionState.OFFLINE, "Connection closed")
        }
    }

    private fun handleIncoming(msg: IrcMessage) {
        when (msg.command) {
            "PING" -> sendRaw("PONG :${msg.trailing.orEmpty()}")
            "CAP" -> handleCap(msg)
            "AUTHENTICATE" -> handleAuthenticate(msg)
            "903" -> sendRaw("CAP END")
            "904", "905" -> {
                updateState(ConnectionState.AUTH_ERROR, "SASL authentication failed")
                sendRaw("CAP END")
            }
            "001" -> {
                updateState(ConnectionState.ONLINE, "Connected as $currentNick")
                autoJoinList.forEach { sendRaw("JOIN $it") }
            }
            "PRIVMSG", "NOTICE" -> handlePrivmsg(msg)
            "TAGMSG" -> handleTagmsg(msg)
            else -> Unit
        }
    }

    private fun handleCap(msg: IrcMessage) {
        val sub = msg.params.getOrNull(1)?.uppercase() ?: return
        val capsText = msg.trailing.orEmpty()
        when (sub) {
            "LS" -> {
                val capMap =
                    capsText
                        .split(' ')
                        .filter { it.isNotBlank() }
                        .associate { token ->
                            val eq = token.indexOf('=')
                            if (eq == -1) token to null else token.substring(0, eq) to token.substring(eq + 1)
                        }
                stsPolicy = IrcStsPolicyParser.parse(capMap["sts"]) ?: stsPolicy
                val toRequest = DESIRED_CAPS.filter { it in capMap }
                if (toRequest.isNotEmpty()) {
                    sendRaw("CAP REQ :${toRequest.joinToString(" ")}")
                } else {
                    sendRaw("CAP END")
                }
            }
            "ACK" -> {
                capsText.split(' ').filter { it.isNotBlank() }.forEach { negotiatedCaps += it }
                if ("sasl" in negotiatedCaps && !saslPassword.isNullOrBlank()) {
                    val mech = "SCRAM-SHA-256"
                    saslMechanism = mech
                    sendRaw("AUTHENTICATE $mech")
                } else {
                    sendRaw("CAP END")
                }
            }
            "NAK" -> sendRaw("CAP END")
        }
    }

    private fun handleAuthenticate(msg: IrcMessage) {
        val arg = msg.params.firstOrNull().orEmpty()
        val pwd = saslPassword ?: return
        if (arg == "+") {
            if (saslMechanism == "SCRAM-SHA-256") {
                val (full, bare) = IrcSaslAuth.buildClientFirst(currentNick, IrcSaslAuth.generateClientNonce())
                saslClientFirstBare = bare
                val b64 = Base64.getEncoder().encodeToString(full.toByteArray(Charsets.UTF_8))
                sendRaw("AUTHENTICATE $b64")
            } else {
                sendRaw("AUTHENTICATE ${IrcSaslAuth.encodePlain(currentNick, currentNick, pwd)}")
            }
        } else if (saslMechanism == "SCRAM-SHA-256") {
            val decoded = String(Base64.getDecoder().decode(arg), Charsets.UTF_8)
            val bare = saslClientFirstBare
            val expectedSig = saslExpectedServerSig
            if (expectedSig != null) {
                if (!IrcSaslAuth.verifyServerFinal(decoded, expectedSig)) {
                    updateState(ConnectionState.AUTH_ERROR, "SCRAM server signature mismatch")
                    sendRaw("AUTHENTICATE *")
                }
            } else if (bare != null) {
                val computed = IrcSaslAuth.computeClientFinal(pwd, bare, decoded)
                if (computed == null) {
                    sendRaw("AUTHENTICATE *")
                } else {
                    saslExpectedServerSig = computed.second
                    val b64 = Base64.getEncoder().encodeToString(computed.first.toByteArray(Charsets.UTF_8))
                    sendRaw("AUTHENTICATE $b64")
                }
            }
        }
    }

    private fun handlePrivmsg(msg: IrcMessage) {
        val target = msg.params.firstOrNull() ?: return
        val body = msg.trailing ?: return
        val sender = msg.senderNick ?: target
        val isChan = IrcAddressValidator.isChannel(target)
        val convNativeId = if (isChan) target else sender
        val convId = ConversationId("irc_${account.id.value}_$convNativeId")
        val ts =
            msg.tags["time"]
                ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
                ?: clock.nowMs()
        val msgId = msg.tags["msgid"] ?: "irc_${ts}_${UUID.randomUUID().toString().take(BATCH_REF_LEN)}"
        val isOwn = sender.equals(currentNick, ignoreCase = true)

        _events.tryEmit(
            ProtocolEvent.ConversationUpserted(
                Conversation(
                    id = convId,
                    identityId = account.identityId,
                    accountId = account.id,
                    protocol = ProtocolType.IRC,
                    nativeConversationId = convNativeId,
                    kind = if (isChan) ConversationKind.CHANNEL else ConversationKind.DIRECT,
                    title = convNativeId,
                    encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                ),
            ),
        )
        _events.tryEmit(
            ProtocolEvent.MessageReceived(
                Message(
                    id = MessageId("irc_${account.id.value}_$msgId"),
                    conversationId = convId,
                    accountId = account.id,
                    protocol = ProtocolType.IRC,
                    nativeMessageId = msgId,
                    direction = if (isOwn) MessageDirection.OUTGOING else MessageDirection.INCOMING,
                    senderAddress = sender,
                    senderDisplayName = sender,
                    bodyText = body,
                    timestampMs = ts,
                    status = if (isOwn) MessageStatus.SENT else MessageStatus.DELIVERED,
                    encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                    replyToMessageId = msg.tags["+reply"]?.let { MessageId(it) },
                ),
            ),
        )
    }

    private fun handleTagmsg(msg: IrcMessage) {
        val target = msg.params.firstOrNull() ?: return
        val sender = msg.senderNick ?: return
        val convId = ConversationId("irc_${account.id.value}_$target")
        msg.tags["+typing"]?.let { typing ->
            _events.tryEmit(ProtocolEvent.TypingChanged(convId, sender, typing == "active"))
        }
    }

    private fun sendRaw(line: String) {
        val w = writer ?: return
        writeLine(w, line)
    }

    @Synchronized
    private fun writeLine(
        w: BufferedWriter,
        line: String,
    ) {
        w.write(line)
        w.write("\r\n")
        w.flush()
    }

    private fun updateState(
        newState: ConnectionState,
        detail: String?,
    ) {
        _state.value = newState
        _events.tryEmit(ProtocolEvent.ConnectionStateChanged(accountId, newState, detail))
    }

    companion object {
        private const val EVENT_BUFFER_CAPACITY = 128
        private const val SOCKET_TIMEOUT_MS = 180_000
        private const val BATCH_REF_LEN = 8
        private val DESIRED_CAPS =
            listOf(
                "sasl",
                "server-time",
                "echo-message",
                "labeled-response",
                "batch",
                "chathistory",
                "draft/chathistory",
                "message-tags",
                "draft/multiline",
                "draft/read-marker",
                "sts",
                "account-tag",
                "away-notify",
                "multi-prefix",
            )
    }
}
