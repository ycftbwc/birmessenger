package com.birmessenger.feature.conversation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.birmessenger.core.database.AccountRepository
import com.birmessenger.core.database.ConversationRepository
import com.birmessenger.core.database.PeopleRepository
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.EncryptionBadge
import com.birmessenger.core.designsystem.OfflineStatusBanner
import com.birmessenger.core.designsystem.ProtocolBadge
import com.birmessenger.core.domain.ProtocolPriorityEngine
import com.birmessenger.core.domain.SendTargetDecision
import com.birmessenger.core.model.AddressId
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageDirection
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonAddress
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import com.birmessenger.core.service.ConnectionCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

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
    val selectedThreadFilter: ConversationId? = null,
    val messages: List<Message> = emptyList(),
    val addresses: List<PersonAddress> = emptyList(),
    val overrideAddressId: AddressId? = null,
    val statusNotice: String? = null,
    val downgradePrompt: PendingDowngradePrompt? = null,
    val fallbackPrompt: PendingFallbackPrompt? = null,
)

class ConversationViewModel(
    private val conversationRepository: ConversationRepository,
    private val peopleRepository: PeopleRepository,
    private val accountRepository: AccountRepository,
    private val connectionCoordinator: ConnectionCoordinator,
) : ViewModel() {
    private val target = MutableStateFlow<ConversationTarget?>(null)
    private val threadFilter = MutableStateFlow<ConversationId?>(null)
    private val overrideAddressId = MutableStateFlow<AddressId?>(null)
    private val statusNotice = MutableStateFlow<String?>(null)
    private val downgradePrompt = MutableStateFlow<PendingDowngradePrompt?>(null)
    private val fallbackPrompt = MutableStateFlow<PendingFallbackPrompt?>(null)
    private var latestAccounts = emptyMap<com.birmessenger.core.model.AccountId, com.birmessenger.core.model.Account>()
    private var latestGroups = emptyList<com.birmessenger.core.model.Group>()

    val uiState: StateFlow<ConversationUiState> =
        target
            .flatMapLatest { t ->
                when (t) {
                    null -> flowOf(ConversationUiState())
                    is ConversationTarget.UnifiedPerson -> observeUnified(t.identityId, t.personId)
                    is ConversationTarget.SingleConversation -> observeSingle(t.identityId, t.conversationId)
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = ConversationUiState(),
            )

    private fun observeUnified(
        identityId: IdentityId,
        personId: PersonId,
    ) = combine(
        peopleRepository.observePeople(identityId),
        peopleRepository.observeAddressesForPerson(personId),
        conversationRepository.observeForPerson(identityId, personId),
        conversationRepository.observeUnifiedTimeline(identityId, personId),
        accountRepository.observeByIdentity(identityId),
    ) { people, addrs, threads, timeline, accounts ->
        latestAccounts = accounts.associateBy { it.id }
        val person = people.firstOrNull { it.id == personId }
        val filter = threadFilter.value
        val filteredMessages =
            if (filter == null) {
                timeline.map { it.message }
            } else {
                timeline.map { it.message }.filter { it.conversationId == filter }
            }
        ConversationUiState(
            title = person?.displayName ?: "Contact",
            person = person,
            threads = threads,
            selectedThreadFilter = filter,
            messages = filteredMessages,
            addresses = addrs,
        )
    }.combine(
        combine(overrideAddressId, statusNotice, downgradePrompt, fallbackPrompt) { ov, notice, dg, fb ->
            PromptOverlay(ov, notice, dg, fb)
        },
    ) { base, overlay ->
        base.copy(
            overrideAddressId = overlay.overrideAddressId,
            statusNotice = overlay.statusNotice,
            downgradePrompt = overlay.downgradePrompt,
            fallbackPrompt = overlay.fallbackPrompt,
        )
    }

    private fun observeSingle(
        identityId: IdentityId,
        conversationId: ConversationId,
    ) = combine(
        conversationRepository.observeByIdentity(identityId),
        conversationRepository.observeMessages(conversationId),
        accountRepository.observeByIdentity(identityId),
    ) { convs, messages, accounts ->
        latestAccounts = accounts.associateBy { it.id }
        val conv = convs.firstOrNull { it.id == conversationId }
        ConversationUiState(
            title = conv?.title ?: "Conversation",
            threads = listOfNotNull(conv),
            selectedThreadFilter = conversationId,
            messages = messages,
        )
    }.combine(statusNotice) { base, notice -> base.copy(statusNotice = notice) }

    fun bind(newTarget: ConversationTarget) {
        if (target.value != newTarget) {
            target.value = newTarget
            threadFilter.value = null
            overrideAddressId.value = null
            statusNotice.value = null
        }
    }

    fun selectThreadFilter(conversationId: ConversationId?) {
        threadFilter.value = conversationId
    }

    fun selectOverrideAddress(addressId: AddressId?) {
        overrideAddressId.value = addressId
    }

    fun send(bodyText: String) {
        val text = bodyText.trim()
        if (text.isEmpty()) return
        val state = uiState.value
        val person = state.person
        if (person == null) {
            val conv = state.threads.firstOrNull() ?: return
            viewModelScope.launch {
                val liveSession = connectionCoordinator.activeSession(conv.accountId)
                val msg =
                    conversationRepository.recordOutgoingMessage(
                        conversationId = conv.id,
                        senderAddress = "me",
                        senderDisplayName = "You",
                        bodyText = text,
                        securityLevel = conv.encryptionLevel,
                        status = if (liveSession != null) MessageStatus.SENDING else MessageStatus.SENT,
                    )
                if (msg != null && liveSession != null) {
                    when (
                        val result =
                            liveSession.sendMessage(
                                SendRequest(
                                    localMessageId = msg.id,
                                    conversationId = conv.id,
                                    nativeTarget = conv.nativeConversationId,
                                    bodyText = text,
                                    minimumSecurityLevel = conv.encryptionLevel,
                                ),
                            )
                    ) {
                        is SendResult.Sent -> conversationRepository.updateMessageStatus(msg.id, MessageStatus.SENT)
                        is SendResult.Failed -> {
                            conversationRepository.updateMessageStatus(msg.id, MessageStatus.FAILED, result.code)
                            statusNotice.value =
                                if (result.encryptionUnavailable) {
                                    "Blocked downgrade: ${result.message}"
                                } else {
                                    "Send failed: ${result.message}"
                                }
                        }
                    }
                } else if (msg != null) {
                    conversationRepository.updateMessageStatus(msg.id, MessageStatus.DELIVERED)
                }
            }
            return
        }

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
                dispatchToAddress(text, decision.address, decision.securityLevel, notice)
            }
            is SendTargetDecision.ConfirmDowngrade -> {
                downgradePrompt.value = PendingDowngradePrompt(text, decision)
            }
            is SendTargetDecision.SuggestFallback -> {
                fallbackPrompt.value = PendingFallbackPrompt(text, decision)
            }
            is SendTargetDecision.Unavailable -> {
                statusNotice.value = decision.reason
            }
        }
    }

    fun confirmDowngrade() {
        val prompt = downgradePrompt.value ?: return
        downgradePrompt.value = null
        dispatchToAddress(
            bodyText = prompt.bodyText,
            address = prompt.decision.candidateAddress,
            securityLevel = prompt.decision.candidateSecurity,
            notice = "User confirmed downgrade to ${prompt.decision.candidateSecurity.label}",
        )
    }

    fun dismissDowngrade() {
        downgradePrompt.value = null
    }

    fun acceptSuggestedFallback() {
        val prompt = fallbackPrompt.value ?: return
        fallbackPrompt.value = null
        dispatchToAddress(
            bodyText = prompt.bodyText,
            address = prompt.decision.candidateAddress,
            securityLevel = prompt.decision.candidateSecurity,
            notice = "Sent via ${prompt.decision.candidateAddress.protocol.displayName}",
        )
    }

    fun dismissSuggestedFallback() {
        fallbackPrompt.value = null
    }

    private fun dispatchToAddress(
        bodyText: String,
        address: PersonAddress,
        securityLevel: SecurityLevel,
        notice: String?,
    ) {
        val t = target.value as? ConversationTarget.UnifiedPerson ?: return
        viewModelScope.launch {
            val existing =
                uiState.value.threads.firstOrNull {
                    it.accountId == address.accountId && it.nativeConversationId == address.nativeAddress
                }
            val convId =
                if (existing != null) {
                    existing.id
                } else {
                    val created =
                        Conversation(
                            id = ConversationId("conv-${address.id.value}"),
                            identityId = t.identityId,
                            accountId = address.accountId,
                            protocol = address.protocol,
                            nativeConversationId = address.nativeAddress,
                            kind = com.birmessenger.core.model.ConversationKind.DIRECT,
                            linkedPersonId = t.personId,
                            title = uiState.value.title,
                            encryptionLevel = securityLevel,
                        )
                    conversationRepository.upsertConversation(created)
                    created.id
                }
            val liveSession = connectionCoordinator.activeSession(address.accountId)
            val msg =
                conversationRepository.recordOutgoingMessage(
                    conversationId = convId,
                    senderAddress = "me",
                    senderDisplayName = "You",
                    bodyText = bodyText,
                    securityLevel = securityLevel,
                    status = if (liveSession != null) MessageStatus.SENDING else MessageStatus.SENT,
                )
            if (msg != null && liveSession != null) {
                when (
                    val result =
                        liveSession.sendMessage(
                            SendRequest(
                                localMessageId = msg.id,
                                conversationId = convId,
                                nativeTarget = address.nativeAddress,
                                bodyText = bodyText,
                                minimumSecurityLevel = securityLevel,
                            ),
                        )
                ) {
                    is SendResult.Sent -> {
                        conversationRepository.updateMessageStatus(msg.id, MessageStatus.SENT)
                        statusNotice.value = notice
                    }
                    is SendResult.Failed -> {
                        conversationRepository.updateMessageStatus(msg.id, MessageStatus.FAILED, result.code)
                        statusNotice.value =
                            if (result.encryptionUnavailable) {
                                "Blocked downgrade: ${result.message}"
                            } else {
                                "Send failed: ${result.message}"
                            }
                    }
                }
            } else {
                if (msg != null) {
                    conversationRepository.updateMessageStatus(msg.id, MessageStatus.DELIVERED)
                }
                statusNotice.value = notice
            }
        }
    }

    private data class PromptOverlay(
        val overrideAddressId: AddressId?,
        val statusNotice: String?,
        val downgradePrompt: PendingDowngradePrompt?,
        val fallbackPrompt: PendingFallbackPrompt?,
    )
}

val conversationFeatureModule =
    module {
        viewModelOf(::ConversationViewModel)
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    target: ConversationTarget,
    onBack: () -> Unit,
    onOpenPersonDetail: (PersonId) -> Unit,
    viewModel: ConversationViewModel = koinViewModel(),
) {
    LaunchedEffect(target) { viewModel.bind(target) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var composerText by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    state.person?.let { person ->
                        IconButton(onClick = { onOpenPersonDetail(person.id) }) {
                            Icon(Icons.Outlined.Person, contentDescription = "Contact priority")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            state.statusNotice?.let { OfflineStatusBanner(text = it) }

            if (state.person != null && state.threads.size > 1) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.XSmall),
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                ) {
                    FilterChip(
                        selected = state.selectedThreadFilter == null,
                        onClick = { viewModel.selectThreadFilter(null) },
                        label = { Text("Unified") },
                    )
                    state.threads.forEach { thread ->
                        FilterChip(
                            selected = state.selectedThreadFilter == thread.id,
                            onClick = { viewModel.selectThreadFilter(thread.id) },
                            label = { Text(thread.protocol.badgeCode) },
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = BirSpacing.Large),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                items(state.messages, key = { it.id.value }) { message ->
                    MessageBubble(message)
                }
            }

            if (state.addresses.size > 1) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = BirSpacing.Large),
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Send via:", style = MaterialTheme.typography.labelSmall)
                    FilterChip(
                        selected = state.overrideAddressId == null,
                        onClick = { viewModel.selectOverrideAddress(null) },
                        label = { Text("Auto") },
                    )
                    state.addresses.sortedBy { it.priorityOrder ?: Int.MAX_VALUE }.forEach { addr ->
                        FilterChip(
                            selected = state.overrideAddressId == addr.id,
                            onClick = { viewModel.selectOverrideAddress(addr.id) },
                            label = { Text(addr.protocol.badgeCode) },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(BirSpacing.Medium),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = composerText,
                    onValueChange = { composerText = it },
                    placeholder = { Text("Message") },
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                )
                Spacer(modifier = Modifier.width(BirSpacing.Small))
                IconButton(
                    onClick = {
                        viewModel.send(composerText)
                        composerText = ""
                    },
                    enabled = composerText.isNotBlank(),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send")
                }
            }
        }
    }

    state.downgradePrompt?.let { prompt ->
        val d = prompt.decision
        AlertDialog(
            onDismissRequest = viewModel::dismissDowngrade,
            title = { Text("Encryption downgrade warning") },
            text = {
                Text(
                    "${d.reason}. Sending via ${d.candidateAddress.protocol.displayName} " +
                        "(${d.candidateSecurity.label}) lowers security from ${d.preferredSecurity.label}. " +
                        "Send anyway?",
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDowngrade) { Text("Send with lower security") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDowngrade) { Text("Cancel") }
            },
        )
    }

    state.fallbackPrompt?.let { prompt ->
        val d = prompt.decision
        AlertDialog(
            onDismissRequest = viewModel::dismissSuggestedFallback,
            title = { Text("Try another protocol?") },
            text = {
                Text(
                    "${d.reason}. Send via ${d.candidateAddress.protocol.displayName} " +
                        "(${d.candidateSecurity.label}) instead?",
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::acceptSuggestedFallback) {
                    Text("Send via ${d.candidateAddress.protocol.badgeCode}")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissSuggestedFallback) { Text("Keep waiting") }
            },
        )
    }
}

@Composable
private fun MessageBubble(message: Message) {
    val isOutgoing = message.direction == MessageDirection.OUTGOING
    val alignment = if (isOutgoing) Alignment.End else Alignment.Start
    val container =
        if (isOutgoing) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        }
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = alignment) {
        Surface(
            color = container,
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = BirSpacing.Medium, vertical = BirSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                ) {
                    ProtocolBadge(message.protocol)
                    EncryptionBadge(message.encryptionLevel)
                    if (!isOutgoing) {
                        Text(
                            text = message.senderDisplayName,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Text(text = message.bodyText, style = MaterialTheme.typography.bodyMedium)
                if (isOutgoing) {
                    Text(
                        text = message.status.name.lowercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
