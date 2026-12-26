package com.birmessenger.feature.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.birmessenger.core.database.AccountRepository
import com.birmessenger.core.database.ChatPreferencesStore
import com.birmessenger.core.database.ConversationRepository
import com.birmessenger.core.database.OutboxDao
import com.birmessenger.core.database.PeopleRepository
import com.birmessenger.core.domain.ProtocolPriorityEngine
import com.birmessenger.core.domain.SendTargetDecision
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.AddressId
import com.birmessenger.core.model.Attachment
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.Group
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageId
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonAddress
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.Reaction
import com.birmessenger.core.protocol.ActionResult
import com.birmessenger.core.protocol.ProtocolAction
import com.birmessenger.core.service.ConnectionCoordinator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

sealed interface ConversationTarget {
    data class UnifiedPerson(
        val identityId: IdentityId,
        val personId: PersonId,
    ) : ConversationTarget

    data class SingleConversation(
        val identityId: IdentityId,
        val conversationId: ConversationId,
    ) : ConversationTarget
}

data class PendingAttachment(
    val localPath: String,
    val mimeType: String,
    val fileName: String,
    val durationMs: Long? = null,
)

data class PendingDowngradePrompt(
    val bodyText: String,
    val decision: SendTargetDecision.ConfirmDowngrade,
)

data class PendingFallbackPrompt(
    val bodyText: String,
    val decision: SendTargetDecision.SuggestFallback,
)

data class ConversationUiState(
    val title: String = "",
    val person: Person? = null,
    val threads: List<Conversation> = emptyList(),
    val activeConversation: Conversation? = null,
    val selectedThreadFilter: ConversationId? = null,
    val messages: List<Message> = emptyList(),
    val reactions: Map<MessageId, List<Reaction>> = emptyMap(),
    val attachments: Map<MessageId, List<Attachment>> = emptyMap(),
    val typingUsers: Set<String> = emptySet(),
    val addresses: List<PersonAddress> = emptyList(),
    val overrideAddressId: AddressId? = null,
    val replyTo: Message? = null,
    val editingMessage: Message? = null,
    val pendingAttachment: PendingAttachment? = null,
    val statusNotice: String? = null,
    val extensionResult: String? = null,
    val downgradePrompt: PendingDowngradePrompt? = null,
    val fallbackPrompt: PendingFallbackPrompt? = null,
    val starredIds: Set<String> = emptySet(),
    val activeThemeId: String = DEFAULT_THEME,
    val disappearingTimerSec: Long = 0L,
    val draftText: String = "",
    val allConversations: List<Conversation> = emptyList(),
    val inChatQuery: String = "",
    val isArchived: Boolean = false,
)

private const val DEFAULT_THEME = "TEAL"

class ConversationViewModel(
    private val conversationRepository: ConversationRepository,
    private val peopleRepository: PeopleRepository,
    private val accountRepository: AccountRepository,
    private val connectionCoordinator: ConnectionCoordinator,
    outboxDao: OutboxDao,
    private val chatPreferencesStore: ChatPreferencesStore,
) : ViewModel() {
    private val dispatcher =
        ConversationDispatcher(
            conversationRepository = conversationRepository,
            connectionCoordinator = connectionCoordinator,
            outboxDao = outboxDao,
            json = Json { ignoreUnknownKeys = true },
        )
    private val target = MutableStateFlow<ConversationTarget?>(null)
    private val threadFilter = MutableStateFlow<ConversationId?>(null)
    private val overrideAddressId = MutableStateFlow<AddressId?>(null)
    private val replyTo = MutableStateFlow<Message?>(null)
    private val editingMessage = MutableStateFlow<Message?>(null)
    private val pendingAttachment = MutableStateFlow<PendingAttachment?>(null)
    private val statusNotice = MutableStateFlow<String?>(null)
    private val extensionResult = MutableStateFlow<String?>(null)
    private val downgradePrompt = MutableStateFlow<PendingDowngradePrompt?>(null)
    private val fallbackPrompt = MutableStateFlow<PendingFallbackPrompt?>(null)
    private val inChatQuery = MutableStateFlow("")
    private var latestAccounts = emptyMap<AccountId, Account>()
    private var latestGroups = emptyList<Group>()

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<ConversationUiState> =
        target
            .flatMapLatest { t ->
                when (t) {
                    null -> flowOf(ConversationUiState())
                    is ConversationTarget.UnifiedPerson -> observeUnified(t.identityId, t.personId)
                    is ConversationTarget.SingleConversation -> observeSingle(t.identityId, t.conversationId)
                }
            }.combine(overlayFlow()) { base, ov ->
                base.copy(
                    overrideAddressId = ov.overrideAddressId,
                    replyTo = ov.replyTo,
                    editingMessage = ov.editingMessage,
                    pendingAttachment = ov.pendingAttachment,
                    statusNotice = ov.statusNotice,
                    extensionResult = ov.extensionResult,
                    downgradePrompt = ov.downgradePrompt,
                    fallbackPrompt = ov.fallbackPrompt,
                )
            }.combine(prefsFlow()) { base, pf ->
                val convKey = base.activeConversation?.id?.value
                base.copy(
                    starredIds = pf.starredIds,
                    activeThemeId = convKey?.let { pf.perChatThemes[it] } ?: pf.defaultTheme,
                    disappearingTimerSec = convKey?.let { pf.timers[it] } ?: 0L,
                    draftText = convKey?.let { pf.drafts[it] }.orEmpty(),
                    inChatQuery = pf.query,
                    isArchived = convKey != null && convKey in pf.archivedIds,
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = ConversationUiState(),
            )

    private fun overlayFlow() =
        combine(
            combine(overrideAddressId, replyTo, editingMessage, pendingAttachment) { ov, r, e, a ->
                ComposerOverlay(ov, r, e, a)
            },
            combine(statusNotice, extensionResult, downgradePrompt, fallbackPrompt) { n, ex, dg, fb ->
                PromptOverlay(n, ex, dg, fb)
            },
        ) { c, p -> MergedOverlay(c.ov, c.reply, c.edit, c.attach, p.notice, p.ext, p.dg, p.fb) }

    private fun prefsFlow() =
        combine(
            combine(
                chatPreferencesStore.starredMessageIds,
                chatPreferencesStore.archivedConversationIds,
                chatPreferencesStore.defaultChatTheme,
            ) { s, a, dt -> Triple(s, a, dt) },
            combine(
                chatPreferencesStore.perChatThemes,
                chatPreferencesStore.disappearingTimersSec,
                chatPreferencesStore.drafts,
            ) { pt, tm, dr -> Triple(pt, tm, dr) },
            inChatQuery,
        ) { (starred, archived, defaultTheme), (perChat, timers, drafts), query ->
            PrefsOverlay(starred, archived, defaultTheme, perChat, timers, drafts, query)
        }

    private fun observeUnified(
        identityId: IdentityId,
        personId: PersonId,
    ) = combine(
        peopleRepository.observePeople(identityId),
        peopleRepository.observeAddressesForPerson(personId),
        conversationRepository.observeForPerson(identityId, personId),
        conversationRepository.observeUnifiedTimeline(identityId, personId),
        conversationRepository.observeByIdentity(identityId),
    ) { people, addrs, threads, timeline, allConvs ->
        val person = people.firstOrNull { it.id == personId }
        val filter = threadFilter.value
        val filtered =
            if (filter == null) {
                timeline.map { it.message }
            } else {
                timeline.map { it.message }.filter { it.conversationId == filter }
            }
        ConversationUiState(
            title = person?.displayName ?: "Contact",
            person = person,
            threads = threads,
            activeConversation = threads.firstOrNull { it.id == filter } ?: threads.firstOrNull(),
            selectedThreadFilter = filter,
            messages = filtered,
            addresses = addrs,
            allConversations = allConvs,
        )
    }.combine(accountRepository.observeByIdentity(identityId)) { base, accounts ->
        latestAccounts = accounts.associateBy { it.id }
        base
    }

    private fun observeSingle(
        identityId: IdentityId,
        conversationId: ConversationId,
    ) = combine(
        conversationRepository.observeByIdentity(identityId),
        conversationRepository.observeMessages(conversationId),
        conversationRepository.observeReactionsForConversation(conversationId),
        conversationRepository.observeAttachmentsForConversation(conversationId),
        connectionCoordinator.typingUsers,
    ) { convs, messages, reactions, attachments, typingMap ->
        val conv = convs.firstOrNull { it.id == conversationId }
        ConversationUiState(
            title = conv?.title ?: "Conversation",
            threads = listOfNotNull(conv),
            activeConversation = conv,
            selectedThreadFilter = conversationId,
            messages = messages,
            reactions = reactions.groupBy { it.messageId },
            attachments = attachments.groupBy { it.messageId },
            typingUsers = typingMap[conversationId].orEmpty(),
            allConversations = convs,
        )
    }.combine(accountRepository.observeByIdentity(identityId)) { base, accounts ->
        latestAccounts = accounts.associateBy { it.id }
        base
    }

    fun bind(newTarget: ConversationTarget) {
        if (target.value != newTarget) {
            target.value = newTarget
            threadFilter.value = null
            overrideAddressId.value = null
            replyTo.value = null
            editingMessage.value = null
            pendingAttachment.value = null
            statusNotice.value = null
            extensionResult.value = null
            inChatQuery.value = ""
        }
        if (newTarget is ConversationTarget.SingleConversation) {
            viewModelScope.launch { conversationRepository.markConversationRead(newTarget.conversationId) }
        }
    }

    fun selectThreadFilter(conversationId: ConversationId?) {
        threadFilter.value = conversationId
    }

    fun selectOverrideAddress(addressId: AddressId?) {
        overrideAddressId.value = addressId
    }

    fun updateInChatQuery(query: String) {
        inChatQuery.value = query
    }

    fun updateDraft(text: String) {
        val convId = uiState.value.activeConversation?.id ?: return
        chatPreferencesStore.setDraft(convId, text)
    }

    fun beginReplyOrEdit(
        message: Message,
        isEdit: Boolean,
    ) {
        replyTo.value = if (isEdit) null else message
        editingMessage.value = if (isEdit) message else null
    }

    fun clearComposerContext() {
        replyTo.value = null
        editingMessage.value = null
        pendingAttachment.value = null
    }

    fun setPendingAttachment(attachment: PendingAttachment?) {
        pendingAttachment.value = attachment
    }

    fun toggleStarMessage(messageId: MessageId) {
        val starred = chatPreferencesStore.toggleStarred(messageId)
        statusNotice.value = if (starred) "Message starred" else "Removed from starred"
    }

    fun setChatTheme(themeId: String?) {
        val conv = uiState.value.activeConversation ?: return
        chatPreferencesStore.setChatTheme(conv.id, themeId)
    }

    fun setDisappearingTimer(seconds: Long) {
        val conv = uiState.value.activeConversation ?: return
        chatPreferencesStore.setDisappearingTimer(conv.id, seconds)
        if (conv.protocol == ProtocolType.DELTA_CHAT) {
            dispatchExtension("set_disappearing_timer", mapOf("seconds" to seconds.toString()))
        }
        statusNotice.value = if (seconds <= 0L) "Disappearing messages off" else "Disappearing timer updated"
    }

    fun toggleConversationFlag(archive: Boolean) {
        val conv = uiState.value.activeConversation ?: return
        if (archive) {
            val next = conv.id.value !in chatPreferencesStore.archivedConversationIds.value
            chatPreferencesStore.setArchived(conv.id, next)
            statusNotice.value = if (next) "Chat archived" else "Chat unarchived"
        } else {
            viewModelScope.launch { conversationRepository.setPinned(conv.id, !conv.pinned) }
        }
    }

    fun deleteConversation(onDeleted: () -> Unit) {
        val conv = uiState.value.activeConversation ?: return
        viewModelScope.launch {
            chatPreferencesStore.setArchived(conv.id, false)
            chatPreferencesStore.setDraft(conv.id, "")
            conversationRepository.deleteConversation(conv.id)
            onDeleted()
        }
    }

    fun forwardMessage(
        message: Message,
        targetConv: Conversation,
    ) {
        val text = message.bodyText.ifBlank { return }
        viewModelScope.launch {
            dispatcher.sendToConversation(
                conv = targetConv,
                params = OutgoingDispatchParams(bodyText = text, notice = "Forwarded to ${targetConv.title}"),
                onNotice = { statusNotice.value = it },
            )
        }
    }

    fun reactToMessage(
        message: Message,
        emoji: String,
    ) {
        viewModelScope.launch {
            val reaction = Reaction(message.id, "me", emoji, System.currentTimeMillis())
            conversationRepository.upsertReaction(reaction)
            val conv = uiState.value.threads.firstOrNull { it.id == message.conversationId } ?: return@launch
            connectionCoordinator
                .activeSession(message.accountId)
                ?.performAction(
                    ProtocolAction.React(conv.nativeConversationId, message.nativeMessageId, emoji, add = true),
                )
        }
    }

    fun retractMessage(message: Message) {
        viewModelScope.launch {
            conversationRepository.markMessageRetracted(message.id)
            val conv = uiState.value.threads.firstOrNull { it.id == message.conversationId } ?: return@launch
            connectionCoordinator
                .activeSession(message.accountId)
                ?.performAction(ProtocolAction.Retract(conv.nativeConversationId, message.nativeMessageId))
        }
    }

    fun setMuteDurationMs(durationMs: Long?) {
        val conv = uiState.value.activeConversation ?: return
        val until = durationMs?.let { if (it < 0) Long.MAX_VALUE else System.currentTimeMillis() + it }
        viewModelScope.launch { conversationRepository.setMutedUntil(conv.id, until) }
    }

    fun startCall(withVideo: Boolean) {
        val conv = uiState.value.activeConversation ?: return
        viewModelScope.launch {
            val res =
                connectionCoordinator.placeCall(
                    identityId = conv.identityId,
                    accountId = conv.accountId,
                    protocol = conv.protocol,
                    peerLabel = conv.nativeConversationId,
                    withVideo = withVideo,
                )
            if (res is ActionResult.Error) {
                statusNotice.value = "Call failed: ${res.message}"
            }
        }
    }

    fun dispatchExtension(
        actionId: String,
        params: Map<String, String> = emptyMap(),
    ) {
        val conv = uiState.value.activeConversation ?: return
        viewModelScope.launch {
            val merged =
                buildMap {
                    put("channel", conv.nativeConversationId)
                    put("room", conv.nativeConversationId)
                    put("room_id", conv.nativeConversationId)
                    put("chat_id", conv.nativeConversationId)
                    put("peer", conv.nativeConversationId)
                    putAll(params)
                }
            when (val res = connectionCoordinator.dispatchCustomAction(conv.accountId, actionId, merged)) {
                is ActionResult.Ok -> {
                    extensionResult.value =
                        if (res.payload.isEmpty()) {
                            "$actionId completed."
                        } else {
                            res.payload.entries.joinToString("\n") { "${it.key}: ${it.value}" }
                        }
                }
                is ActionResult.Error -> extensionResult.value = "Error (${res.code}): ${res.message}"
            }
        }
    }

    fun scheduleMessage(
        bodyText: String,
        delayMinutes: Long,
        extras: Map<String, String> = emptyMap(),
    ) {
        val conv = uiState.value.activeConversation ?: return
        if (bodyText.isBlank()) return
        viewModelScope.launch {
            dispatcher.scheduleOutgoing(conv, bodyText, delayMinutes, extras)
            statusNotice.value = "Scheduled for +${delayMinutes}m"
        }
    }

    fun clearExtensionResult() {
        extensionResult.value = null
    }

    fun send(
        bodyText: String,
        extras: Map<String, String> = emptyMap(),
    ) {
        val editTarget = editingMessage.value
        if (editTarget != null && bodyText.isNotBlank()) {
            submitEdit(editTarget, bodyText.trim())
            return
        }
        val attach = pendingAttachment.value
        val text = bodyText.trim()
        if (text.isEmpty() && attach == null) return
        val state = uiState.value
        val replyMsg = replyTo.value
        clearComposerContext()
        state.activeConversation?.id?.let { chatPreferencesStore.setDraft(it, "") }

        if (state.person == null) {
            val conv = state.activeConversation ?: return
            val params = OutgoingDispatchParams(text, replyMsg, attach, extras)
            viewModelScope.launch { dispatcher.sendToConversation(conv, params) { statusNotice.value = it } }
            return
        }
        resolveAndSendUnified(state, OutgoingDispatchParams(text, replyMsg, attach, extras))
    }

    fun resolveDowngrade(confirm: Boolean) {
        val prompt = downgradePrompt.value ?: return
        downgradePrompt.value = null
        if (!confirm) return
        val t = target.value as? ConversationTarget.UnifiedPerson ?: return
        val state = uiState.value
        val params =
            OutgoingDispatchParams(
                bodyText = prompt.bodyText,
                notice = "User confirmed downgrade to ${prompt.decision.candidateSecurity.label}",
            )
        viewModelScope.launch {
            dispatcher.sendToAddress(
                t,
                state.threads,
                state.title,
                prompt.decision.candidateAddress,
                prompt.decision.candidateSecurity,
                params,
            ) { statusNotice.value = it }
        }
    }

    fun resolveFallback(accept: Boolean) {
        val prompt = fallbackPrompt.value ?: return
        fallbackPrompt.value = null
        if (!accept) return
        val t = target.value as? ConversationTarget.UnifiedPerson ?: return
        val state = uiState.value
        val params =
            OutgoingDispatchParams(
                bodyText = prompt.bodyText,
                notice = "Sent via ${prompt.decision.candidateAddress.protocol.displayName}",
            )
        viewModelScope.launch {
            dispatcher.sendToAddress(
                t,
                state.threads,
                state.title,
                prompt.decision.candidateAddress,
                prompt.decision.candidateSecurity,
                params,
            ) { statusNotice.value = it }
        }
    }

    private fun submitEdit(
        targetMsg: Message,
        newText: String,
    ) {
        editingMessage.value = null
        viewModelScope.launch {
            conversationRepository.markMessageEdited(targetMsg.id, newText)
            val conv = uiState.value.threads.firstOrNull { it.id == targetMsg.conversationId } ?: return@launch
            connectionCoordinator
                .activeSession(targetMsg.accountId)
                ?.performAction(ProtocolAction.Edit(conv.nativeConversationId, targetMsg.nativeMessageId, newText))
        }
    }

    private fun resolveAndSendUnified(
        state: ConversationUiState,
        params: OutgoingDispatchParams,
    ) {
        val person = state.person ?: return
        val t = target.value as? ConversationTarget.UnifiedPerson ?: return
        val accountStates = latestAccounts.mapValues { it.value.state }
        val securityByAddress =
            state.addresses.associate { addr ->
                val conv =
                    state.threads.firstOrNull {
                        it.accountId == addr.accountId && it.nativeConversationId == addr.nativeAddress
                    }
                addr.id to (conv?.encryptionLevel ?: ProtocolPriorityEngine.defaultSecurityFor(addr.protocol))
            }
        when (
            val decision =
                ProtocolPriorityEngine.resolveSendTarget(
                    person = person,
                    addresses = state.addresses,
                    groups = latestGroups,
                    accountStates = accountStates,
                    addressSecurityLevels = securityByAddress,
                    explicitOverrideAddressId = state.overrideAddressId,
                )
        ) {
            is SendTargetDecision.Ready -> {
                val notice =
                    if (decision.wasAutoFallback) {
                        "Sent via ${decision.address.protocol.displayName} (${decision.fallbackReason})"
                    } else {
                        null
                    }
                viewModelScope.launch {
                    dispatcher.sendToAddress(
                        t,
                        state.threads,
                        state.title,
                        decision.address,
                        decision.securityLevel,
                        params.copy(notice = notice),
                    ) { statusNotice.value = it }
                }
            }
            is SendTargetDecision.ConfirmDowngrade ->
                downgradePrompt.value = PendingDowngradePrompt(params.bodyText, decision)
            is SendTargetDecision.SuggestFallback ->
                fallbackPrompt.value = PendingFallbackPrompt(params.bodyText, decision)
            is SendTargetDecision.Unavailable -> statusNotice.value = decision.reason
        }
    }

    private data class ComposerOverlay(
        val ov: AddressId?,
        val reply: Message?,
        val edit: Message?,
        val attach: PendingAttachment?,
    )

    private data class PromptOverlay(
        val notice: String?,
        val ext: String?,
        val dg: PendingDowngradePrompt?,
        val fb: PendingFallbackPrompt?,
    )

    private data class MergedOverlay(
        val overrideAddressId: AddressId?,
        val replyTo: Message?,
        val editingMessage: Message?,
        val pendingAttachment: PendingAttachment?,
        val statusNotice: String?,
        val extensionResult: String?,
        val downgradePrompt: PendingDowngradePrompt?,
        val fallbackPrompt: PendingFallbackPrompt?,
    )

    private data class PrefsOverlay(
        val starredIds: Set<String>,
        val archivedIds: Set<String>,
        val defaultTheme: String,
        val perChatThemes: Map<String, String>,
        val timers: Map<String, Long>,
        val drafts: Map<String, String>,
        val query: String,
    )

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
    }
}
