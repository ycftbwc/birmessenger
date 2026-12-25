package com.birmessenger.core.protocol

import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.CallRecord
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageId
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.Reaction
import com.birmessenger.core.model.SecurityLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class ProtocolCapabilities(
    val supportsE2ee: Boolean,
    val supportsGroups: Boolean,
    val supportsThreads: Boolean,
    val supportsReplies: Boolean,
    val supportsReactions: Boolean,
    val supportsEdits: Boolean,
    val supportsRetractions: Boolean,
    val supportsTyping: Boolean,
    val supportsReadReceipts: Boolean,
    val supportsMedia: Boolean,
    val supportsVoiceNotes: Boolean,
    val supportsAudioCalls: Boolean,
    val supportsVideoCalls: Boolean,
    val supportsSearchRemote: Boolean,
    val supportsMultiPartyMerge: Boolean = false,
)

enum class ConnectTrigger {
    APP_START,
    MANUAL_RETRY,
    NETWORK_RESTORED,
    PUSH_WAKE,
    PERIODIC_SYNC,
}

sealed interface ProtocolEvent {
    data class ConnectionStateChanged(
        val accountId: AccountId,
        val state: ConnectionState,
        val detail: String? = null,
    ) : ProtocolEvent

    data class ConversationUpserted(
        val conversation: Conversation,
    ) : ProtocolEvent

    data class MessageReceived(
        val message: Message,
    ) : ProtocolEvent

    data class MessageStatusUpdated(
        val messageId: MessageId,
        val status: MessageStatus,
        val errorCode: String? = null,
    ) : ProtocolEvent

    data class TypingChanged(
        val conversationId: ConversationId,
        val senderAddress: String,
        val isTyping: Boolean,
    ) : ProtocolEvent

    data class ReactionUpdated(
        val reaction: Reaction,
        val added: Boolean,
    ) : ProtocolEvent

    data class IncomingCall(
        val call: CallRecord,
    ) : ProtocolEvent

    data class ErrorOccurred(
        val accountId: AccountId,
        val code: String,
        val message: String,
        val recoverable: Boolean,
    ) : ProtocolEvent
}

data class SendRequest(
    val localMessageId: MessageId,
    val conversationId: ConversationId,
    val nativeTarget: String,
    val bodyText: String,
    val replyToNativeId: String? = null,
    val minimumSecurityLevel: SecurityLevel = SecurityLevel.PLAINTEXT,
    val extras: Map<String, String> = emptyMap(),
    val attachmentLocalPath: String? = null,
    val attachmentMimeType: String? = null,
    val attachmentFileName: String? = null,
    val attachmentDurationMs: Long? = null,
)

sealed interface SendResult {
    data class Sent(
        val nativeMessageId: String,
        val serverTimestampMs: Long,
        val encryptionLevel: SecurityLevel,
    ) : SendResult

    data class Failed(
        val code: String,
        val message: String,
        val retryable: Boolean,
        val encryptionUnavailable: Boolean = false,
    ) : SendResult
}

data class HistoryScope(
    val conversationId: ConversationId,
    val nativeConversationId: String,
    val limit: Int = 50,
)

data class HistoryPage(
    val messages: List<Message>,
    val nextCursor: String?,
)

sealed interface ProtocolAction {
    data class MarkRead(
        val nativeConversationId: String,
        val nativeMessageId: String,
    ) : ProtocolAction

    data class SetTyping(
        val nativeConversationId: String,
        val isTyping: Boolean,
    ) : ProtocolAction

    data class React(
        val nativeConversationId: String,
        val nativeMessageId: String,
        val emoji: String,
        val add: Boolean,
    ) : ProtocolAction

    data class Retract(
        val nativeConversationId: String,
        val nativeMessageId: String,
    ) : ProtocolAction

    data class Edit(
        val nativeConversationId: String,
        val nativeMessageId: String,
        val newBodyText: String,
    ) : ProtocolAction

    data class RegisterPush(
        val endpoint: String,
    ) : ProtocolAction

    data class Custom(
        val actionId: String,
        val params: Map<String, String>,
    ) : ProtocolAction
}

data class ActiveCallState(
    val callId: String,
    val accountId: AccountId,
    val protocol: ProtocolType,
    val peerLabel: String,
    val isVideo: Boolean,
    val isIncoming: Boolean,
    val status: String,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val isHeld: Boolean = false,
    val zrtpSasToken: String? = null,
    val sasVerified: Boolean = false,
    val startedAtMs: Long = 0L,
)

sealed interface ActionResult {
    data class Ok(
        val payload: Map<String, String> = emptyMap(),
    ) : ActionResult

    data class Error(
        val code: String,
        val message: String,
    ) : ActionResult
}

data class OnboardingField(
    val key: String,
    val label: String,
    val required: Boolean,
    val isSecret: Boolean = false,
    val defaultValue: String = "",
    val placeholder: String = "",
)

data class OnboardingDescriptor(
    val protocol: ProtocolType,
    val title: String,
    val summary: String,
    val fields: List<OnboardingField>,
    val supportsOAuthCustomTab: Boolean = false,
    val supportsQrSetup: Boolean = false,
)

data class ProtocolExtensionDescriptor(
    val id: String,
    val label: String,
    val description: String,
)

interface ProtocolHost {
    suspend fun readSecret(secretRef: String): String?

    suspend fun writeSecret(
        secretRef: String,
        value: String,
    )
}

interface ProtocolPlugin {
    val type: ProtocolType
    val displayName: String
    val capabilities: ProtocolCapabilities

    fun createSession(
        account: Account,
        host: ProtocolHost,
    ): ProtocolSession

    fun onboardingSchema(): OnboardingDescriptor

    fun extensions(): List<ProtocolExtensionDescriptor> = emptyList()
}

interface ProtocolSession {
    val accountId: AccountId
    val state: StateFlow<ConnectionState>
    val events: Flow<ProtocolEvent>

    suspend fun connect(trigger: ConnectTrigger)

    suspend fun disconnect()

    suspend fun onNetworkChanged(
        available: Boolean,
        isMetered: Boolean,
    )

    suspend fun onPowerStateChanged(
        dozeMode: Boolean,
        screenOn: Boolean,
    )

    suspend fun sendMessage(request: SendRequest): SendResult

    suspend fun fetchHistory(
        scope: HistoryScope,
        cursor: String?,
    ): HistoryPage

    suspend fun performAction(action: ProtocolAction): ActionResult
}

class ProtocolRegistry(
    plugins: List<ProtocolPlugin>,
) {
    private val byType: Map<ProtocolType, ProtocolPlugin> = plugins.associateBy { it.type }

    fun all(): List<ProtocolPlugin> = byType.values.sortedBy { it.type.ordinal }

    fun get(type: ProtocolType): ProtocolPlugin? = byType[type]

    fun registeredTypes(): Set<ProtocolType> = byType.keys
}
