package com.birmessenger.protocol.matrix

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientBuilder
import org.matrix.rustcomponents.sdk.EditedContent
import org.matrix.rustcomponents.sdk.EventOrTransactionId
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.ReceiptType
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.RoomListDynamicEntriesController
import org.matrix.rustcomponents.sdk.RoomListEntriesListener
import org.matrix.rustcomponents.sdk.RoomListEntriesUpdate
import org.matrix.rustcomponents.sdk.Session
import org.matrix.rustcomponents.sdk.SlidingSyncVersion
import org.matrix.rustcomponents.sdk.SlidingSyncVersionBuilder
import org.matrix.rustcomponents.sdk.SyncService
import org.matrix.rustcomponents.sdk.SyncServiceState
import org.matrix.rustcomponents.sdk.SyncServiceStateObserver
import org.matrix.rustcomponents.sdk.TaskHandle
import org.matrix.rustcomponents.sdk.Timeline
import org.matrix.rustcomponents.sdk.TimelineDiff
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.TimelineListener
import org.matrix.rustcomponents.sdk.messageEventContentFromMarkdown
import uniffi.matrix_sdk_base.EncryptionState
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@Serializable
private data class StoredMatrixSession(
    val accessToken: String,
    val refreshToken: String? = null,
    val userId: String,
    val deviceId: String,
    val homeserverUrl: String,
    val oauthData: String? = null,
    val slidingSyncVersion: String = "NONE",
)

@Serializable
private data class MatrixAccountConfig(
    val homeserverUrl: String = "",
    val username: String = "",
)

/**
 * Self-contained Matrix session backed by matrix-rust-sdk UniFFI with strict E2EE downgrade guards.
 */
class MatrixSession(
    private val context: Context,
    private val account: Account,
    private val host: ProtocolHost,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
    val rtcController: MatrixRtcCallController,
) : ProtocolSession {
    override val accountId: AccountId = account.id

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val _state = MutableStateFlow(ConnectionState.OFFLINE)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    override val events: Flow<ProtocolEvent> = _events.asSharedFlow()

    private val json = Json { ignoreUnknownKeys = true }
    private var client: Client? = null
    private var syncService: SyncService? = null
    private var syncStateHandle: TaskHandle? = null
    private var roomListHandle: TaskHandle? = null
    private var roomListController: RoomListDynamicEntriesController? = null
    private val timelines = ConcurrentHashMap<String, Timeline>()
    private val timelineHandles = ConcurrentHashMap<String, TaskHandle>()

    override suspend fun connect(trigger: ConnectTrigger) {
        updateState(ConnectionState.CONNECTING, "Starting Matrix client ($trigger)")
        withContext(dispatchers.io) {
            runCatching {
                val activeClient = ensureClient()
                val activeSync = activeClient.syncService().finish()
                syncService = activeSync
                syncStateHandle =
                    activeSync.state(
                        object : SyncServiceStateObserver {
                            override fun onUpdate(state: SyncServiceState) {
                                val mapped =
                                    when (state) {
                                        SyncServiceState.RUNNING -> ConnectionState.ONLINE
                                        SyncServiceState.OFFLINE -> ConnectionState.OFFLINE
                                        SyncServiceState.ERROR -> ConnectionState.ERROR
                                        SyncServiceState.IDLE -> ConnectionState.CONNECTING
                                        SyncServiceState.TERMINATED -> ConnectionState.OFFLINE
                                    }
                                updateState(mapped, state.name)
                            }
                        },
                    )
                subscribeRoomList(activeSync)
                activeSync.start()
            }.onFailure { err ->
                val safeMsg = SecretRedactor.redact(err.message ?: "Matrix connection failed")
                updateState(ConnectionState.ERROR, safeMsg)
                _events.tryEmit(
                    ProtocolEvent.ErrorOccurred(
                        accountId = accountId,
                        code = "MATRIX_CONNECT_FAILED",
                        message = safeMsg,
                        recoverable = true,
                    ),
                )
            }
        }
    }

    override suspend fun disconnect() {
        runCatching { syncService?.stop() }
        syncStateHandle?.cancel()
        roomListHandle?.cancel()
        timelineHandles.values.forEach { it.cancel() }
        timelineHandles.clear()
        timelines.clear()
        syncStateHandle = null
        roomListHandle = null
        roomListController = null
        updateState(ConnectionState.OFFLINE, "Disconnected")
    }

    override suspend fun onNetworkChanged(
        available: Boolean,
        isMetered: Boolean,
    ) {
        if (!available) {
            updateState(ConnectionState.OFFLINE, "No network")
        } else if (syncService != null) {
            runCatching { syncService?.start() }
        }
    }

    override suspend fun onPowerStateChanged(
        dozeMode: Boolean,
        screenOn: Boolean,
    ) {
        // Matrix Rust SDK handles internal backoff cleanly without GMS.
    }

    override suspend fun sendMessage(request: SendRequest): SendResult =
        withContext(dispatchers.io) {
            val activeClient = client ?: return@withContext notConnectedFailure()
            val room =
                resolveRoom(activeClient, request.nativeTarget)
                    ?: return@withContext SendResult.Failed(
                        code = "ROOM_NOT_FOUND",
                        message = "Matrix room not found: ${request.nativeTarget}",
                        retryable = false,
                    )
            val level = securityLevelFor(room)
            if (level < request.minimumSecurityLevel) {
                return@withContext SendResult.Failed(
                    code = "ENCRYPTION_UNAVAILABLE",
                    message = "Room security ($level) is below required (${request.minimumSecurityLevel})",
                    retryable = false,
                    encryptionUnavailable = true,
                )
            }
            runCatching {
                val timeline = getOrOpenTimeline(room)
                val content = messageEventContentFromMarkdown(request.bodyText)
                val replyId = request.replyToNativeId
                if (replyId.isNullOrBlank()) {
                    timeline.send(content)
                } else {
                    timeline.sendReply(content, replyId)
                }
                SendResult.Sent(
                    nativeMessageId = "pending_${request.localMessageId.value}",
                    serverTimestampMs = clock.nowMs(),
                    encryptionLevel = level,
                )
            }.getOrElse { err ->
                SendResult.Failed(
                    code = "MATRIX_SEND_FAILED",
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
            val activeClient = client ?: return@withContext HistoryPage(emptyList(), null)
            val room =
                resolveRoom(activeClient, scope.nativeConversationId)
                    ?: return@withContext HistoryPage(emptyList(), null)
            val timeline = getOrOpenTimeline(room)
            val reachedStart = runCatching { timeline.paginateBackwards(scope.limit.toUShort()) }.getOrDefault(true)
            HistoryPage(messages = emptyList(), nextCursor = if (reachedStart) null else "more")
        }

    override suspend fun performAction(action: ProtocolAction): ActionResult =
        withContext(dispatchers.io) {
            val activeClient = client ?: return@withContext ActionResult.Error("OFFLINE", "Matrix client not ready")
            runCatching {
                when (action) {
                    is ProtocolAction.MarkRead -> {
                        val room =
                            activeClient.getRoom(action.nativeConversationId)
                                ?: return@runCatching ActionResult.Error("ROOM_NOT_FOUND", action.nativeConversationId)
                        getOrOpenTimeline(room).sendReadReceipt(ReceiptType.READ, action.nativeMessageId)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.SetTyping -> {
                        val room =
                            activeClient.getRoom(action.nativeConversationId)
                                ?: return@runCatching ActionResult.Error("ROOM_NOT_FOUND", action.nativeConversationId)
                        room.typingNotice(action.isTyping)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.React -> {
                        val room =
                            activeClient.getRoom(action.nativeConversationId)
                                ?: return@runCatching ActionResult.Error("ROOM_NOT_FOUND", action.nativeConversationId)
                        getOrOpenTimeline(room).toggleReaction(
                            EventOrTransactionId.EventId(action.nativeMessageId),
                            action.emoji,
                        )
                        ActionResult.Ok()
                    }
                    is ProtocolAction.Retract -> {
                        val room =
                            activeClient.getRoom(action.nativeConversationId)
                                ?: return@runCatching ActionResult.Error("ROOM_NOT_FOUND", action.nativeConversationId)
                        room.redact(action.nativeMessageId, null)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.Edit -> {
                        val room =
                            activeClient.getRoom(action.nativeConversationId)
                                ?: return@runCatching ActionResult.Error("ROOM_NOT_FOUND", action.nativeConversationId)
                        val edited = EditedContent.RoomMessage(messageEventContentFromMarkdown(action.newBodyText))
                        getOrOpenTimeline(room).edit(EventOrTransactionId.EventId(action.nativeMessageId), edited)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.Custom ->
                        ActionResult.Error("UNSUPPORTED_ACTION", "Unsupported Matrix action: ${action.actionId}")
                }
            }.getOrElse { err ->
                ActionResult.Error("MATRIX_ACTION_FAILED", SecretRedactor.redact(err.message ?: "Action failed"))
            }
        }

    fun close() {
        scope.cancel()
        rtcController.leaveCall()
    }

    private suspend fun ensureClient(): Client {
        client?.let { return it }
        val config =
            runCatching { json.decodeFromString<MatrixAccountConfig>(account.configJson) }
                .getOrDefault(MatrixAccountConfig())
        val storedJson = host.readSecret(sessionSecretKey())
        val stored = storedJson?.let { runCatching { json.decodeFromString<StoredMatrixSession>(it) }.getOrNull() }
        val homeserver =
            MatrixAddressValidator.normalizeHomeserverUrl(stored?.homeserverUrl ?: config.homeserverUrl)
                ?: error("Invalid Matrix homeserver URL")
        val baseDir = File(context.noBackupFilesDir, "matrix/${account.identityId.value}/${account.id.value}")
        val dataDir = File(baseDir, "data").apply { mkdirs() }
        val cacheDir = File(baseDir, "cache").apply { mkdirs() }

        val built =
            ClientBuilder()
                .homeserverUrl(homeserver)
                .sessionPaths(dataDir.absolutePath, cacheDir.absolutePath)
                .slidingSyncVersionBuilder(SlidingSyncVersionBuilder.DISCOVER)
                .build()

        if (stored != null) {
            built.restoreSession(
                Session(
                    accessToken = stored.accessToken,
                    refreshToken = stored.refreshToken,
                    userId = stored.userId,
                    deviceId = stored.deviceId,
                    homeserverUrl = stored.homeserverUrl,
                    oauthData = stored.oauthData,
                    slidingSyncVersion = parseSlidingSyncVersion(stored.slidingSyncVersion),
                ),
            )
        } else {
            val oauthToken = host.readSecret(secretFieldKey("oauth_token"))
            if (!oauthToken.isNullOrBlank()) {
                val userId = account.address
                built.restoreSession(
                    Session(
                        accessToken = oauthToken,
                        refreshToken = null,
                        userId = userId,
                        deviceId = "BIRMESSENGER_${account.id.value.take(DEVICE_ID_SUFFIX_LEN)}",
                        homeserverUrl = homeserver,
                        oauthData = null,
                        slidingSyncVersion = SlidingSyncVersion.NONE,
                    ),
                )
            } else {
                val password =
                    host.readSecret(secretFieldKey("password"))
                        ?: host.readSecret(account.secretRef ?: "")
                        ?: error("Missing Matrix credentials")
                val user = config.username.ifBlank { account.address }
                built.login(user, password, "BirMessenger Android", null)
            }
            persistSession(built.session())
        }
        client = built
        return built
    }

    private suspend fun persistSession(session: Session) {
        val payload =
            StoredMatrixSession(
                accessToken = session.accessToken,
                refreshToken = session.refreshToken,
                userId = session.userId,
                deviceId = session.deviceId,
                homeserverUrl = session.homeserverUrl,
                oauthData = session.oauthData,
                slidingSyncVersion = session.slidingSyncVersion.name,
            )
        host.writeSecret(sessionSecretKey(), json.encodeToString(payload))
    }

    private suspend fun subscribeRoomList(activeSync: SyncService) {
        val allRooms = activeSync.roomListService().allRooms()
        val result =
            allRooms.entriesWithDynamicAdapters(
                pageSize = ROOM_PAGE_SIZE,
                listener =
                    object : RoomListEntriesListener {
                        override fun onUpdate(roomEntriesUpdate: List<RoomListEntriesUpdate>) {
                            scope.launch {
                                roomEntriesUpdate.forEach { update ->
                                    when (update) {
                                        is RoomListEntriesUpdate.Append -> update.values.forEach { emitRoom(it) }
                                        is RoomListEntriesUpdate.Reset -> update.values.forEach { emitRoom(it) }
                                        is RoomListEntriesUpdate.PushFront -> emitRoom(update.value)
                                        is RoomListEntriesUpdate.PushBack -> emitRoom(update.value)
                                        is RoomListEntriesUpdate.Insert -> emitRoom(update.value)
                                        is RoomListEntriesUpdate.Set -> emitRoom(update.value)
                                        else -> Unit
                                    }
                                }
                            }
                        }
                    },
            )
        roomListController = result.controller()
        roomListHandle = result.entriesStream()
    }

    private suspend fun emitRoom(room: Room) {
        val convId = ConversationId("mx_${account.id.value}_${room.id()}")
        val kind = if (room.isDirect()) ConversationKind.DIRECT else ConversationKind.GROUP
        val title = room.displayName()?.takeIf { it.isNotBlank() } ?: room.id()
        val conversation =
            Conversation(
                id = convId,
                identityId = account.identityId,
                accountId = account.id,
                protocol = ProtocolType.MATRIX,
                nativeConversationId = room.id(),
                kind = kind,
                title = title,
                encryptionLevel = securityLevelFor(room),
            )
        _events.tryEmit(ProtocolEvent.ConversationUpserted(conversation))
    }

    private suspend fun resolveRoom(
        activeClient: Client,
        target: String,
    ): Room? =
        activeClient.getRoom(target)
            ?: if (MatrixAddressValidator.isValidRoomAlias(target) || MatrixAddressValidator.isValidRoomId(target)) {
                runCatching { activeClient.joinRoomByIdOrAlias(target, emptyList()) }.getOrNull()
            } else {
                null
            }

    private suspend fun getOrOpenTimeline(room: Room): Timeline {
        timelines[room.id()]?.let { return it }
        val timeline = room.timeline()
        timelines[room.id()] = timeline
        val ownUser = client?.userId().orEmpty()
        val roomLevel = securityLevelFor(room)
        val convId = ConversationId("mx_${account.id.value}_${room.id()}")
        timelineHandles[room.id()] =
            timeline.addListener(
                object : TimelineListener {
                    override fun onUpdate(diff: List<TimelineDiff>) {
                        diff.forEach { d ->
                            val items =
                                when (d) {
                                    is TimelineDiff.Append -> d.values
                                    is TimelineDiff.Reset -> d.values
                                    is TimelineDiff.PushBack -> listOf(d.value)
                                    is TimelineDiff.PushFront -> listOf(d.value)
                                    is TimelineDiff.Insert -> listOf(d.value)
                                    is TimelineDiff.Set -> listOf(d.value)
                                    else -> emptyList()
                                }
                            items.forEach { item ->
                                val ev = item.asEvent() ?: return@forEach
                                val msgLike = ev.content as? TimelineItemContent.MsgLike ?: return@forEach
                                val msgKind = msgLike.content.kind as? MsgLikeKind.Message ?: return@forEach
                                val body =
                                    when (val t = msgKind.content.msgType) {
                                        is MessageType.Text -> t.content.body
                                        is MessageType.Notice -> t.content.body
                                        is MessageType.Emote -> "/me ${t.content.body}"
                                        else -> msgKind.content.body
                                    }
                                val nativeId =
                                    when (val id = ev.eventOrTransactionId) {
                                        is EventOrTransactionId.EventId -> id.eventId
                                        is EventOrTransactionId.TransactionId -> id.transactionId
                                    }
                                val isOut = ev.isOwn || ev.sender == ownUser
                                val message =
                                    Message(
                                        id = MessageId("mx_${account.id.value}_$nativeId"),
                                        conversationId = convId,
                                        accountId = account.id,
                                        protocol = ProtocolType.MATRIX,
                                        nativeMessageId = nativeId,
                                        direction = if (isOut) MessageDirection.OUTGOING else MessageDirection.INCOMING,
                                        senderAddress = ev.sender,
                                        senderDisplayName = ev.sender,
                                        bodyText = body,
                                        timestampMs = ev.timestamp.toLong(),
                                        status = if (isOut) MessageStatus.SENT else MessageStatus.DELIVERED,
                                        encryptionLevel = roomLevel,
                                        isEdited = msgKind.content.isEdited,
                                    )
                                _events.tryEmit(ProtocolEvent.MessageReceived(message))
                            }
                        }
                    }
                },
            )
        return timeline
    }

    private fun securityLevelFor(room: Room): SecurityLevel =
        when (room.encryptionState()) {
            EncryptionState.ENCRYPTED -> SecurityLevel.E2EE_UNVERIFIED
            EncryptionState.NOT_ENCRYPTED -> SecurityLevel.TRANSPORT_TLS
            EncryptionState.UNKNOWN -> SecurityLevel.TRANSPORT_TLS
        }

    private fun parseSlidingSyncVersion(raw: String): SlidingSyncVersion =
        SlidingSyncVersion.entries.firstOrNull { it.name == raw } ?: SlidingSyncVersion.NONE

    private fun sessionSecretKey(): String = "matrix_session_${account.id.value}"

    private fun secretFieldKey(field: String): String = "matrix_${field}_${account.id.value}"

    private fun notConnectedFailure(): SendResult.Failed =
        SendResult.Failed(
            code = "OFFLINE",
            message = "Matrix session is not connected",
            retryable = true,
        )

    private fun updateState(
        newState: ConnectionState,
        detail: String?,
    ) {
        _state.value = newState
        _events.tryEmit(ProtocolEvent.ConnectionStateChanged(accountId, newState, detail))
    }

    companion object {
        private const val EVENT_BUFFER_CAPACITY = 128
        private const val ROOM_PAGE_SIZE = 50u
        private const val DEVICE_ID_SUFFIX_LEN = 8
    }
}
