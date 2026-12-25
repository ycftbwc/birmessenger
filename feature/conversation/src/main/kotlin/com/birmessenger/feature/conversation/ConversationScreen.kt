package com.birmessenger.feature.conversation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.OfflineStatusBanner
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import org.koin.androidx.compose.koinViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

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
    var selectedMessage by remember { mutableStateOf<Message?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showExtensions by remember { mutableStateOf(false) }
    val activeProtocol = state.activeConversation?.protocol
    val supportsCalls = activeProtocol in setOf(ProtocolType.SIP, ProtocolType.MATRIX, ProtocolType.XMPP)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (supportsCalls) {
                        IconButton(onClick = { viewModel.startCall(withVideo = false) }) {
                            Icon(Icons.Outlined.Call, contentDescription = "Voice call")
                        }
                        IconButton(onClick = { viewModel.startCall(withVideo = true) }) {
                            Icon(Icons.Outlined.Videocam, contentDescription = "Video call")
                        }
                    }
                    if (activeProtocol != null) {
                        IconButton(onClick = { showExtensions = true }) {
                            Icon(Icons.Outlined.Build, contentDescription = "Protocol tools")
                        }
                    }
                    state.person?.let { person ->
                        IconButton(onClick = { onOpenPersonDetail(person.id) }) {
                            Icon(Icons.Outlined.Person, contentDescription = "Contact priority")
                        }
                    }
                    if (state.activeConversation != null) {
                        IconButton(onClick = { showSettings = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "Conversation settings")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            state.statusNotice?.let { OfflineStatusBanner(text = it) }
            if (state.typingUsers.isNotEmpty()) {
                Text(
                    text = "${state.typingUsers.joinToString(", ")} typing...",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = BirSpacing.Large, vertical = BirSpacing.XSmall),
                )
            }
            ThreadFilterRow(state, viewModel::selectThreadFilter)
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = BirSpacing.Large),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                items(state.messages, key = { it.id.value }) { message ->
                    MessageBubble(
                        message = message,
                        reactions = state.reactions[message.id].orEmpty(),
                        attachments = state.attachments[message.id].orEmpty(),
                        onClick = { selectedMessage = message },
                    )
                }
            }
            SendOverrideRow(state, viewModel::selectOverrideAddress)
            ConversationComposer(
                state = state,
                onAttach = viewModel::setPendingAttachment,
                onClearContext = viewModel::clearComposerContext,
                onSend = { params -> viewModel.send(params.text, params.extras) },
            )
        }
    }

    ConversationOverlays(
        params =
            ConversationOverlayState(
                state = state,
                selectedMessage = selectedMessage,
                showSettings = showSettings,
                showExtensions = showExtensions,
                onDismissMessage = { selectedMessage = null },
                onDismissSettings = { showSettings = false },
                onDismissExtensions = { showExtensions = false },
                onOpenExtensions = {
                    showSettings = false
                    showExtensions = true
                },
                viewModel = viewModel,
            ),
    )
}

@Composable
private fun ThreadFilterRow(
    state: ConversationUiState,
    onSelect: (com.birmessenger.core.model.ConversationId?) -> Unit,
) {
    if (state.person == null || state.threads.size <= 1) return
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
            onClick = { onSelect(null) },
            label = { Text("Unified", maxLines = 1, softWrap = false) },
        )
        state.threads.forEach { thread ->
            FilterChip(
                selected = state.selectedThreadFilter == thread.id,
                onClick = { onSelect(thread.id) },
                label = { Text(thread.protocol.badgeCode, maxLines = 1, softWrap = false) },
            )
        }
    }
}

@Composable
private fun SendOverrideRow(
    state: ConversationUiState,
    onSelect: (com.birmessenger.core.model.AddressId?) -> Unit,
) {
    if (state.addresses.size <= 1) return
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = BirSpacing.Large),
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Send via:", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
        FilterChip(
            selected = state.overrideAddressId == null,
            onClick = { onSelect(null) },
            label = { Text("Auto", maxLines = 1, softWrap = false) },
        )
        state.addresses.sortedBy { it.priorityOrder ?: Int.MAX_VALUE }.forEach { addr ->
            FilterChip(
                selected = state.overrideAddressId == addr.id,
                onClick = { onSelect(addr.id) },
                label = { Text(addr.protocol.badgeCode, maxLines = 1, softWrap = false) },
            )
        }
    }
}

private data class ConversationOverlayState(
    val state: ConversationUiState,
    val selectedMessage: Message?,
    val showSettings: Boolean,
    val showExtensions: Boolean,
    val onDismissMessage: () -> Unit,
    val onDismissSettings: () -> Unit,
    val onDismissExtensions: () -> Unit,
    val onOpenExtensions: () -> Unit,
    val viewModel: ConversationViewModel,
)

@Composable
private fun ConversationOverlays(params: ConversationOverlayState) {
    val state = params.state
    val viewModel = params.viewModel
    params.selectedMessage?.let { msg ->
        MessageActionDialog(
            message = msg,
            onDismiss = params.onDismissMessage,
            onReply = {
                viewModel.startReply(msg)
                params.onDismissMessage()
            },
            onReact = { emoji ->
                viewModel.reactToMessage(msg, emoji)
                params.onDismissMessage()
            },
            onEdit = {
                viewModel.startEdit(msg)
                params.onDismissMessage()
            },
            onRetract = {
                viewModel.retractMessage(msg)
                params.onDismissMessage()
            },
        )
    }
    if (params.showSettings) {
        state.activeConversation?.let { conv ->
            ConversationSettingsDialog(
                conversation = conv,
                onDismiss = params.onDismissSettings,
                onTogglePin = {
                    viewModel.togglePinned()
                    params.onDismissSettings()
                },
                onSetMute = {
                    viewModel.setMuteDurationMs(it)
                    params.onDismissSettings()
                },
                onOpenExtensions = params.onOpenExtensions,
            )
        }
    }
    if (params.showExtensions) {
        state.activeConversation?.let { conv ->
            ProtocolExtensionDialog(
                protocol = conv.protocol,
                onDismiss = params.onDismissExtensions,
                onAction = viewModel::dispatchExtension,
                onScheduleSms = viewModel::scheduleMessage,
            )
        }
    }
    state.extensionResult?.let { res ->
        AlertDialog(
            onDismissRequest = viewModel::clearExtensionResult,
            title = { Text("Protocol result") },
            text = { Text(res) },
            confirmButton = { TextButton(onClick = viewModel::clearExtensionResult) { Text("OK") } },
        )
    }
    state.downgradePrompt?.let { prompt ->
        val d = prompt.decision
        AlertDialog(
            onDismissRequest = viewModel::dismissDowngrade,
            title = { Text("Encryption downgrade warning") },
            text = {
                Text(
                    "${d.reason}. Sending via ${d.candidateAddress.protocol.displayName} " +
                        "(${d.candidateSecurity.label}) lowers security from " +
                        "${d.preferredSecurity.label}. Send anyway?",
                )
            },
            confirmButton = { TextButton(onClick = viewModel::confirmDowngrade) { Text("Send with lower security") } },
            dismissButton = { TextButton(onClick = viewModel::dismissDowngrade) { Text("Cancel") } },
        )
    }
    state.fallbackPrompt?.let { prompt ->
        val d = prompt.decision
        AlertDialog(
            onDismissRequest = viewModel::dismissSuggestedFallback,
            title = { Text("Try another protocol?") },
            text = {
                Text("${d.reason}. Send via ${d.candidateAddress.protocol.displayName} (${d.candidateSecurity.label})?")
            },
            confirmButton = {
                TextButton(onClick = viewModel::acceptSuggestedFallback) {
                    Text("Send via ${d.candidateAddress.protocol.badgeCode}")
                }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissSuggestedFallback) { Text("Keep waiting") } },
        )
    }
}
