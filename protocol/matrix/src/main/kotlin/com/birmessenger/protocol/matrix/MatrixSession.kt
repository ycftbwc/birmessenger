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
import org.matrix.rustcomponents.sdk.AudioInfo
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientBuilder
import org.matrix.rustcomponents.sdk.EditedContent
import org.matrix.rustcomponents.sdk.EnableRecoveryProgress
import org.matrix.rustcomponents.sdk.EnableRecoveryProgressListener
import org.matrix.rustcomponents.sdk.EventOrTransactionId
import org.matrix.rustcomponents.sdk.FileInfo
import org.matrix.rustcomponents.sdk.HttpPusherData
import org.matrix.rustcomponents.sdk.ImageInfo
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.PollKind
import org.matrix.rustcomponents.sdk.PushFormat
import org.matrix.rustcomponents.sdk.PusherIdentifiers
import org.matrix.rustcomponents.sdk.PusherKind
import org.matrix.rustcomponents.sdk.ReceiptType
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.RoomListDynamicEntriesController
import org.matrix.rustcomponents.sdk.RoomListEntriesListener
import org.matrix.rustcomponents.sdk.RoomListEntriesUpdate
import org.matrix.rustcomponents.sdk.Session
import org.matrix.rustcomponents.sdk.SessionVerificationControllerDelegate
import org.matrix.rustcomponents.sdk.SessionVerificationData
import org.matrix.rustcomponents.sdk.SessionVerificationRequestDetails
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
import org.matrix.rustcomponents.sdk.UploadParameters
import org.matrix.rustcomponents.sdk.UploadSource
import org.matrix.rustcomponents.sdk.UserPowerLevelUpdate
import org.matrix.rustcomponents.sdk.messageEventContentFromMarkdown
import uniffi.matrix_sdk_base.EncryptionState
import java.io.File
import java.time.Duration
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
 * Self-contained Matrix session backed by matrix-rust-sdk 26.12.17 with Sliding Sync,
 * E2EE default + SSSS recovery/key backup, SAS Emoji verification, encrypted media/voice,
 * Spaces, room moderation, threads, polls, UnifiedPush pusher, and in-app MatrixRTC.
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

    private val _sasEmojis = MutableStateFlow<List<String>>(emptyList())
    val sasEmojis: StateFlow<List<String>> = _sasEmojis.asStateFlow()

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
                _events.tryEmit(ProtocolEvent.ErrorOccurred(accountId, "MATRIX_CONNECT_FAILED", safeMsg, true))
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
                        "ROOM_NOT_FOUND",
                        "Room not found: ${request.nativeTarget}",
                        false,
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
                val attachPath = request.attachmentLocalPath
                if (!attachPath.isNullOrBlank()) {
                    sendMediaAttachment(timeline, request, attachPath)
                } else {
                    val content = messageEventContentFromMarkdown(request.bodyText)
                    val replyId = request.replyToNativeId
                    if (replyId.isNullOrBlank()) timeline.send(content) else timeline.sendReply(content, replyId)
                }
                SendResult.Sent("pending_${request.localMessageId.value}", clock.nowMs(), level)
            }.getOrElse { err ->
                SendResult.Failed("MATRIX_SEND_FAILED", SecretRedactor.redact(err.message ?: "Send failed"), true)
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
            val reachedStart =
                runCatching { getOrOpenTimeline(room).paginateBackwards(scope.limit.toUShort()) }
                    .getOrDefault(true)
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
                                ?: return@runCatching roomNotFound(action.nativeConversationId)
                        getOrOpenTimeline(room).sendReadReceipt(ReceiptType.READ, action.nativeMessageId)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.SetTyping -> {
                        val room =
                            activeClient.getRoom(action.nativeConversationId)
                                ?: return@runCatching roomNotFound(action.nativeConversationId)
                        room.typingNotice(action.isTyping)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.React -> {
                        val room =
                            activeClient.getRoom(action.nativeConversationId)
                                ?: return@runCatching roomNotFound(action.nativeConversationId)
                        val eventId = EventOrTransactionId.EventId(action.nativeMessageId)
                        getOrOpenTimeline(room).toggleReaction(eventId, action.emoji)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.Retract -> {
                        val room =
                            activeClient.getRoom(action.nativeConversationId)
                                ?: return@runCatching roomNotFound(action.nativeConversationId)
                        room.redact(action.nativeMessageId, null)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.Edit -> {
                        val room =
                            activeClient.getRoom(action.nativeConversationId)
                                ?: return@runCatching roomNotFound(action.nativeConversationId)
                        val edited = EditedContent.RoomMessage(messageEventContentFromMarkdown(action.newBodyText))
                        getOrOpenTimeline(room).edit(EventOrTransactionId.EventId(action.nativeMessageId), edited)
                        ActionResult.Ok()
                    }
                    is ProtocolAction.RegisterPush -> {
                        activeClient.setPusher(
                            identifiers = PusherIdentifiers(action.endpoint, "com.birmessenger.app"),
                            kind = PusherKind.Http(HttpPusherData(action.endpoint, PushFormat.EVENT_ID_ONLY, null)),
                            appDisplayName = "BirMessenger",
                            deviceDisplayName = "BirMessenger Android",
                            profileTag = null,
                            lang = "en",
                            append = false,
                        )
                        ActionResult.Ok()
                    }
                    is ProtocolAction.Custom -> handleCustomAction(activeClient, action)
                }
            }.getOrElse { err ->
                ActionResult.Error("MATRIX_ACTION_FAILED", SecretRedactor.redact(err.message ?: "Action failed"))
            }
        }

    fun close() {
        scope.cancel()
        rtcController.leaveCall()
    }

    private suspend fun sendMediaAttachment(
        timeline: Timeline,
        request: SendRequest,
        path: String,
    ) {
        val file = File(path)
        val mime = request.attachmentMimeType ?: "application/octet-stream"
        val size = file.length().toULong()
        val params =
            UploadParameters(
                source = UploadSource.File(path),
                caption = request.bodyText.takeIf { it.isNotBlank() },
                formattedCaption = null,
                mentions = null,
                inReplyTo = request.replyToNativeId,
                extraContentJson = null,
            )
        val handle =
            when {
                mime.startsWith("image/") ->
                    timeline.sendImage(
                        params,
                        null,
                        ImageInfo(null, null, mime, size, null, null, null, null),
                    )
                mime.startsWith("audio/") -> {
                    val durationMs = request.attachmentDurationMs
                    if (durationMs != null) {
                        timeline.sendVoiceMessage(
                            params,
                            AudioInfo(Duration.ofMillis(durationMs), size, mime),
                            emptyList(),
                        )
                    } else {
                        timeline.sendAudio(params, AudioInfo(null, size, mime))
                    }
                }
                else -> timeline.sendFile(params, FileInfo(mime, size, null, null))
            }
        handle.join()
    }

    private suspend fun handleCustomAction(
        activeClient: Client,
        action: ProtocolAction.Custom,
    ): ActionResult =
        handleCryptoAndSasAction(activeClient, action)
            ?: handleRoomAndRtcAction(activeClient, action)
            ?: ActionResult.Error("UNSUPPORTED_ACTION", "Unsupported Matrix action: ${action.actionId}")

    private suspend fun handleCryptoAndSasAction(
        activeClient: Client,
        action: ProtocolAction.Custom,
    ): ActionResult? =
        when (action.actionId) {
            "encryption_status" -> {
                val enc = activeClient.encryption()
                ActionResult.Ok(
                    mapOf(
                        "recovery_state" to enc.recoveryState().name,
                        "backup_state" to enc.backupState().name,
                        "verification_state" to enc.verificationState().name,
                    ),
                )
            }
            "enable_recovery" -> {
                val key =
                    activeClient.encryption().enableRecovery(
                        waitForBackupsToUpload = true,
                        key = null,
                        progressListener =
                            object : EnableRecoveryProgressListener {
                                override fun onUpdate(status: EnableRecoveryProgress) = Unit
                            },
                    )
                ActionResult.Ok(mapOf("recovery_key" to key))
            }
            "recover" -> {
                activeClient.encryption().recover(action.params["recovery_key"].orEmpty())
                ActionResult.Ok()
            }
            "reset_recovery_key" -> {
                ActionResult.Ok(mapOf("recovery_key" to activeClient.encryption().resetRecoveryKey()))
            }
            "start_sas_verification" -> startSasVerification(activeClient, action.params["user_id"])
            "approve_sas" -> {
                activeClient.getSessionVerificationController().approveVerification()
                ActionResult.Ok()
            }
            "decline_sas" -> {
                activeClient.getSessionVerificationController().declineVerification()
                ActionResult.Ok()
            }
            "get_sas_emojis" -> ActionResult.Ok(mapOf("emojis" to _sasEmojis.value.joinToString("  ")))
            else -> null
        }

    private suspend fun handleRoomAndRtcAction(
        activeClient: Client,
        action: ProtocolAction.Custom,
    ): ActionResult? =
        when (action.actionId) {
            "list_spaces" -> {
                val spaces = activeClient.spaceService().topLevelJoinedSpaces()
                val text = spaces.joinToString("\n") { "${it.displayName} (${it.roomId})" }
                ActionResult.Ok(mapOf("spaces" to text))
            }
            "create_poll" -> {
                val room = activeClient.getRoom(action.params["room_id"].orEmpty()) ?: return roomNotFound("room")
                val answers =
                    action.params["answers"]
                        .orEmpty()
                        .split('|')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                getOrOpenTimeline(room).createPoll(action.params["question"].orEmpty(), answers, 1u, PollKind.DISCLOSED)
                ActionResult.Ok()
            }
            "vote_poll" -> {
                val room = activeClient.getRoom(action.params["room_id"].orEmpty()) ?: return roomNotFound("room")
                getOrOpenTimeline(room).sendPollResponse(
                    action.params["poll_id"].orEmpty(),
                    listOf(action.params["answer"].orEmpty()),
                )
                ActionResult.Ok()
            }
            "kick_user", "ban_user", "unban_user", "set_topic", "set_power_level", "subscribe_thread" ->
                handleRoomAdminAction(activeClient, action)
            "join_rtc_call" -> joinRtcCall(activeClient, action)
            "leave_rtc_call" -> {
                rtcController.leaveCall()
                ActionResult.Ok()
            }
            "mute" -> {
                rtcController.setMuted(action.params["enabled"] == "true")
                ActionResult.Ok()
            }
            "toggle_video" -> {
                rtcController.setVideoEnabled(action.params["enabled"] == "true")
                ActionResult.Ok()
            }
            else -> null
        }

    private suspend fun handleRoomAdminAction(
        activeClient: Client,
        action: ProtocolAction.Custom,
    ): ActionResult {
        val roomId = action.params["room_id"].orEmpty()
        val room = activeClient.getRoom(roomId) ?: return roomNotFound(roomId)
        val userId = action.params["user_id"].orEmpty()
        when (action.actionId) {
            "kick_user" -> room.kickUser(userId, action.params["reason"])
            "ban_user" -> room.banUser(userId, action.params["reason"])
            "unban_user" -> room.unbanUser(userId, action.params["reason"])
            "set_topic" -> room.setTopic(action.params["topic"].orEmpty())
            "set_power_level" -> {
                val lvl = action.params["level"]?.toLongOrNull() ?: 0L
                room.updatePowerLevelsForUsers(listOf(UserPowerLevelUpdate(userId, lvl)))
            }
            "subscribe_thread" ->
                room.setThreadSubscription(
                    action.params["thread_root"].orEmpty(),
                    action.params["subscribed"] == "true",
                )
        }
        return ActionResult.Ok()
    }

    private suspend fun startSasVerification(
        activeClient: Client,
        userId: String?,
    ): ActionResult {
        val ctrl = activeClient.getSessionVerificationController()
        ctrl.setDelegate(
            object : SessionVerificationControllerDelegate {
                override fun didReceiveVerificationRequest(details: SessionVerificationRequestDetails) = Unit

                override fun didAcceptVerificationRequest() {
                    scope.launch { runCatching { ctrl.startSasVerification() } }
                }

                override fun didStartSasVerification() = Unit

                override fun didReceiveVerificationData(data: SessionVerificationData) {
                    if (data is SessionVerificationData.Emojis) {
                        _sasEmojis.value = data.emojis.map { "${it.symbol()} ${it.description()}" }
                    }
                }

                override fun didFail() {
                    _sasEmojis.value = emptyList()
                }

                override fun didCancel() {
                    _sasEmojis.value = emptyList()
                }

                override fun didFinish() {
                    _sasEmojis.value = emptyList()
                }
            },
        )
        if (userId.isNullOrBlank()) ctrl.requestDeviceVerification() else ctrl.requestUserVerification(userId)
        return ActionResult.Ok()
    }

    private suspend fun joinRtcCall(
        activeClient: Client,
        action: ProtocolAction.Custom,
    ): ActionResult {
        val roomId = action.params["room_id"] ?: action.params["uri"].orEmpty()
        val url = action.params["livekit_url"].orEmpty()
        val key = action.params["e2ee_key"] ?: "default-key"
        return rtcController
            .joinCall(
                activeClient,
                MatrixRtcCallRequest(
                    identityId = account.identityId,
                    accountId = account.id,
                    roomId = roomId,
                    livekitUrl = url,
                    slotId = "m.call#$roomId",
                    e2eeSharedKey = key,
                    withVideo = action.params["video"] == "true",
                    nowMs = clock.nowMs(),
                ),
            ).fold(
                onSuccess = { ActionResult.Ok(mapOf("room_id" to roomId)) },
                onFailure = {
                    ActionResult.Error("RTC_FAILED", SecretRedactor.redact(it.message ?: "MatrixRTC failed"))
                },
            )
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
                    stored.accessToken,
                    stored.refreshToken,
                    stored.userId,
                    stored.deviceId,
                    stored.homeserverUrl,
                    stored.oauthData,
                    parseSlidingSyncVersion(stored.slidingSyncVersion),
                ),
            )
        } else {
            loginOrRestoreOAuth(built, config, homeserver)
            persistSession(built.session())
        }
        client = built
        return built
    }

    private suspend fun loginOrRestoreOAuth(
        built: Client,
        config: MatrixAccountConfig,
        homeserver: String,
    ) {
        val oauthToken = host.readSecret(secretFieldKey("oauth_token"))
        if (!oauthToken.isNullOrBlank()) {
            built.restoreSession(
                Session(
                    oauthToken,
                    null,
                    account.address,
                    "BIRMESSENGER_${account.id.value.take(DEVICE_ID_SUFFIX_LEN)}",
                    homeserver,
                    null,
                    SlidingSyncVersion.NONE,
                ),
            )
        } else {
            val password =
                host.readSecret(secretFieldKey("password"))
                    ?: host.readSecret(account.secretRef ?: "")
                    ?: error("Missing Matrix credentials")
            built.login(config.username.ifBlank { account.address }, password, "BirMessenger Android", null)
        }
    }

    private suspend fun persistSession(session: Session) {
        val payload =
            StoredMatrixSession(
                session.accessToken,
                session.refreshToken,
                session.userId,
                session.deviceId,
                session.homeserverUrl,
                session.oauthData,
                session.slidingSyncVersion.name,
            )
        host.writeSecret(sessionSecretKey(), json.encodeToString(payload))
    }

    private suspend fun subscribeRoomList(activeSync: SyncService) {
        val result =
            activeSync.roomListService().allRooms().entriesWithDynamicAdapters(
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
        _events.tryEmit(
            ProtocolEvent.ConversationUpserted(
                Conversation(
                    id = convId,
                    identityId = account.identityId,
                    accountId = account.id,
                    protocol = ProtocolType.MATRIX,
                    nativeConversationId = room.id(),
                    kind = kind,
                    title = title,
                    encryptionLevel = securityLevelFor(room),
                ),
            ),
        )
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
                        diff.forEach { d -> emitTimelineDiff(d, ownUser, roomLevel, convId) }
                    }
                },
            )
        return timeline
    }

    private fun emitTimelineDiff(
        diff: TimelineDiff,
        ownUser: String,
        roomLevel: SecurityLevel,
        convId: ConversationId,
    ) {
        extractDiffItems(diff).forEach { item ->
            mapEventToMessage(item, ownUser, roomLevel, convId)?.let { msg ->
                _events.tryEmit(ProtocolEvent.MessageReceived(msg))
            }
        }
    }

    private fun extractDiffItems(diff: TimelineDiff): List<org.matrix.rustcomponents.sdk.TimelineItem> =
        when (diff) {
            is TimelineDiff.Append -> diff.values
            is TimelineDiff.Reset -> diff.values
            is TimelineDiff.PushBack -> listOf(diff.value)
            is TimelineDiff.PushFront -> listOf(diff.value)
            is TimelineDiff.Insert -> listOf(diff.value)
            is TimelineDiff.Set -> listOf(diff.value)
            else -> emptyList()
        }

    private fun mapEventToMessage(
        item: org.matrix.rustcomponents.sdk.TimelineItem,
        ownUser: String,
        roomLevel: SecurityLevel,
        convId: ConversationId,
    ): Message? {
        val ev = item.asEvent() ?: return null
        val msgLike = ev.content as? TimelineItemContent.MsgLike ?: return null
        val msgKind = msgLike.content.kind as? MsgLikeKind.Message ?: return null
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
        return Message(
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
    }

    private fun securityLevelFor(room: Room): SecurityLevel =
        when (room.encryptionState()) {
            EncryptionState.ENCRYPTED -> SecurityLevel.E2EE_UNVERIFIED
            EncryptionState.NOT_ENCRYPTED -> SecurityLevel.TRANSPORT_TLS
            EncryptionState.UNKNOWN -> SecurityLevel.TRANSPORT_TLS
        }

    private fun parseSlidingSyncVersion(raw: String): SlidingSyncVersion =
        SlidingSyncVersion.entries.firstOrNull { it.name == raw } ?: SlidingSyncVersion.NONE

    private fun roomNotFound(id: String) = ActionResult.Error("ROOM_NOT_FOUND", id)

    private fun sessionSecretKey(): String = "matrix_session_${account.id.value}"

    private fun secretFieldKey(field: String): String = "matrix_${field}_${account.id.value}"

    private fun notConnectedFailure(): SendResult.Failed =
        SendResult.Failed("OFFLINE", "Matrix session is not connected", retryable = true)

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
