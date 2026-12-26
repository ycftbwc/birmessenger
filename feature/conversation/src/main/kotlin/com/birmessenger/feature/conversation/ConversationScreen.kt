package com.birmessenger.feature.conversation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.birmessenger.core.designsystem.AvatarWithProtocolBadge
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.ChatThemePreset
import com.birmessenger.core.designsystem.OfflineStatusBanner
import com.birmessenger.core.designsystem.formatDateHeader
import com.birmessenger.core.designsystem.protocolShortName
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module
import kotlin.math.abs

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
    val darkTheme = isSystemInDarkTheme()
    val chatTheme = remember(state.activeThemeId) { ChatThemePreset.fromId(state.activeThemeId) }
    var selectedMessage by remember { mutableStateOf<Message?>(null) }
    var infoMessage by remember { mutableStateOf<Message?>(null) }
    var forwardingMessage by remember { mutableStateOf<Message?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showExtensions by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showTimerDialog by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(false) }
    val activeProtocol = state.activeConversation?.protocol
    val supportsCalls = activeProtocol in setOf(ProtocolType.SIP, ProtocolType.MATRIX, ProtocolType.XMPP)

    BackHandler(enabled = searchExpanded) {
        searchExpanded = false
        viewModel.updateInChatQuery("")
    }

    val visibleMessages =
        remember(state.messages, state.inChatQuery) {
            val q = state.inChatQuery.trim().lowercase()
            if (q.isEmpty()) state.messages else state.messages.filter { it.bodyText.lowercase().contains(q) }
        }
    val messageById = remember(state.messages) { state.messages.associateBy { it.id } }
    val listState = rememberLazyListState()
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(visibleMessages.size, imeVisible) {
        if (visibleMessages.isNotEmpty()) listState.scrollToItem(visibleMessages.lastIndex)
    }

    Scaffold(
        containerColor = chatTheme.chatBackground(darkTheme),
        contentColor = MaterialTheme.colorScheme.onSurface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            ConversationTopBar(
                state = state,
                supportsCalls = supportsCalls,
                showMenu = showMenu,
                actions =
                    ConversationTopBarActions(
                        onBack = onBack,
                        onOpenInfo = {
                            state.person?.let { onOpenPersonDetail(it.id) } ?: run { showSettings = true }
                        },
                        onVoiceCall = { viewModel.startCall(withVideo = false) },
                        onVideoCall = { viewModel.startCall(withVideo = true) },
                        onToggleMenu = { showMenu = it },
                        onSearch = {
                            showMenu = false
                            searchExpanded = true
                        },
                        onOpenTheme = {
                            showMenu = false
                            showThemeDialog = true
                        },
                        onOpenTimer = {
                            showMenu = false
                            showTimerDialog = true
                        },
                        onOpenSettings = {
                            showMenu = false
                            showSettings = true
                        },
                        onTogglePin = {
                            showMenu = false
                            viewModel.toggleConversationFlag(archive = false)
                        },
                        onToggleArchive = {
                            showMenu = false
                            viewModel.toggleConversationFlag(archive = true)
                        },
                        onOpenExtensions = {
                            showMenu = false
                            showExtensions = true
                        },
                        onDelete = {
                            showMenu = false
                            viewModel.deleteConversation(onBack)
                        },
                    ),
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
        ) {
            if (searchExpanded) {
                InChatSearchBar(
                    query = state.inChatQuery,
                    matchCount = visibleMessages.size,
                    onQueryChange = viewModel::updateInChatQuery,
                    onClose = {
                        searchExpanded = false
                        viewModel.updateInChatQuery("")
                    },
                )
            }
            state.statusNotice?.let { OfflineStatusBanner(text = it) }
            ThreadFilterRow(state, viewModel::selectThreadFilter)
            ConversationMessageList(
                visibleMessages = visibleMessages,
                messageById = messageById,
                state = state,
                listState = listState,
                config =
                    MessageListConfig(
                        chatTheme = chatTheme,
                        darkTheme = darkTheme,
                        onSelectMessage = { selectedMessage = it },
                        onSwipeReply = { msg -> viewModel.beginReplyOrEdit(msg, isEdit = false) },
                    ),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            SendOverrideRow(state, viewModel::selectOverrideAddress)
            ConversationComposer(
                state = state,
                onAttach = viewModel::setPendingAttachment,
                onClearContext = viewModel::clearComposerContext,
                onDraftChange = viewModel::updateDraft,
                onOpenTools = { showExtensions = true },
                onScheduleSms = { text, mins -> viewModel.scheduleMessage(text, mins) },
                onSend = { params -> viewModel.send(params.text, params.extras) },
            )
        }
    }

    ConversationOverlays(
        params =
            ConversationOverlayState(
                state = state,
                selectedMessage = selectedMessage,
                infoMessage = infoMessage,
                forwardingMessage = forwardingMessage,
                showSettings = showSettings,
                showExtensions = showExtensions,
                showThemeDialog = showThemeDialog,
                showTimerDialog = showTimerDialog,
                onDismissMessage = { selectedMessage = null },
                onShowInfo = { infoMessage = it },
                onDismissInfo = { infoMessage = null },
                onStartForward = { forwardingMessage = it },
                onDismissForward = { forwardingMessage = null },
                onDismissSettings = { showSettings = false },
                onDismissExtensions = { showExtensions = false },
                onOpenExtensions = {
                    showSettings = false
                    showExtensions = true
                },
                onDismissTheme = { showThemeDialog = false },
                onDismissTimer = { showTimerDialog = false },
                viewModel = viewModel,
            ),
    )
}

private data class ConversationTopBarActions(
    val onBack: () -> Unit,
    val onOpenInfo: () -> Unit,
    val onVoiceCall: () -> Unit,
    val onVideoCall: () -> Unit,
    val onToggleMenu: (Boolean) -> Unit,
    val onSearch: () -> Unit,
    val onOpenTheme: () -> Unit,
    val onOpenTimer: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onTogglePin: () -> Unit,
    val onToggleArchive: () -> Unit,
    val onOpenExtensions: () -> Unit,
    val onDelete: () -> Unit,
)

@Composable
private fun ConversationTopBar(
    state: ConversationUiState,
    supportsCalls: Boolean,
    showMenu: Boolean,
    actions: ConversationTopBarActions,
) {
    val activeConv = state.activeConversation
    val subtitle =
        when {
            state.typingUsers.isNotEmpty() -> "typing..."
            activeConv != null ->
                "${protocolShortName(activeConv.protocol)} · ${activeConv.encryptionLevel.label}"
            else -> "Tap for contact info"
        }
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = TOP_BAR_MARGIN_DP.dp, vertical = TOP_BAR_VERT_DP.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(TOP_BAR_CORNER_DP.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = FLOATING_BAR_ALPHA),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = TOP_BAR_ELEVATION_DP.dp,
            modifier = Modifier.fillMaxWidth().heightIn(min = TOP_BAR_MIN_HEIGHT_DP.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = BirSpacing.XSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = actions.onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
                Row(
                    modifier = Modifier.weight(1f).clickable(onClick = actions.onOpenInfo),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AvatarWithProtocolBadge(
                        displayName = state.title,
                        colorSeed = state.title.hashCode(),
                        protocol = activeConv?.protocol,
                        size = TOP_BAR_AVATAR_DP.dp,
                    )
                    Spacer(modifier = Modifier.width(BirSpacing.Small))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            state.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color =
                                if (state.typingUsers.isNotEmpty()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (supportsCalls) {
                    IconButton(onClick = actions.onVideoCall) {
                        Icon(Icons.Outlined.Videocam, contentDescription = "Video call")
                    }
                    IconButton(onClick = actions.onVoiceCall) {
                        Icon(Icons.Outlined.Call, contentDescription = "Voice call")
                    }
                }
                Box {
                    IconButton(onClick = { actions.onToggleMenu(true) }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "More options")
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { actions.onToggleMenu(false) }) {
                        DropdownMenuItem(text = { Text("Search in chat") }, onClick = actions.onSearch)
                        DropdownMenuItem(text = { Text("Chat theme") }, onClick = actions.onOpenTheme)
                        DropdownMenuItem(text = { Text("Disappearing messages") }, onClick = actions.onOpenTimer)
                        DropdownMenuItem(text = { Text("Mute & notifications") }, onClick = actions.onOpenSettings)
                        DropdownMenuItem(
                            text = { Text(if (activeConv?.pinned == true) "Unpin chat" else "Pin chat") },
                            onClick = actions.onTogglePin,
                        )
                        DropdownMenuItem(
                            text = { Text(if (state.isArchived) "Unarchive chat" else "Archive chat") },
                            onClick = actions.onToggleArchive,
                        )
                        if (activeConv != null) {
                            DropdownMenuItem(text = { Text("Protocol tools") }, onClick = actions.onOpenExtensions)
                            DropdownMenuItem(text = { Text("Delete chat") }, onClick = actions.onDelete)
                        }
                    }
                }
            }
        }
    }
}

private data class MessageListConfig(
    val chatTheme: ChatThemePreset,
    val darkTheme: Boolean,
    val onSelectMessage: (Message) -> Unit,
    val onSwipeReply: (Message) -> Unit,
)

@Composable
private fun ConversationMessageList(
    visibleMessages: List<Message>,
    messageById: Map<com.birmessenger.core.model.MessageId, Message>,
    state: ConversationUiState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    config: MessageListConfig,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val showScrollToBottom by remember(listState, visibleMessages.size) {
        derivedStateOf {
            val last =
                listState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            visibleMessages.isNotEmpty() && last < visibleMessages.lastIndex - 1
        }
    }
    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(vertical = BirSpacing.Small),
            verticalArrangement = Arrangement.Top,
            modifier = Modifier.fillMaxSize().padding(horizontal = BirSpacing.Medium),
        ) {
            itemsIndexed(visibleMessages, key = { _, msg -> msg.id.value }) { idx, message ->
                val prev = visibleMessages.getOrNull(idx - 1)
                val next = visibleMessages.getOrNull(idx + 1)
                val curDay = formatDateHeader(message.timestampMs)
                val prevDay = prev?.let { formatDateHeader(it.timestampMs) }
                if (curDay != prevDay) {
                    DateDividerPill(curDay)
                }
                val mergeTop = shouldGroupMessages(prev, message)
                val mergeBottom = next != null && shouldGroupMessages(message, next)
                val groupPos =
                    when {
                        mergeTop && mergeBottom -> BubbleGroupPosition.MIDDLE
                        mergeBottom -> BubbleGroupPosition.TOP
                        mergeTop -> BubbleGroupPosition.BOTTOM
                        else -> BubbleGroupPosition.SINGLE
                    }
                MessageBubble(
                    message = message,
                    quotedMessage = message.replyToMessageId?.let { messageById[it] },
                    reactions = state.reactions[message.id].orEmpty(),
                    attachments = state.attachments[message.id].orEmpty(),
                    style =
                        MessageBubbleStyle(
                            chatTheme = config.chatTheme,
                            darkTheme = config.darkTheme,
                            isStarred = message.id.value in state.starredIds,
                            groupPosition = groupPos,
                        ),
                    onClick = { config.onSelectMessage(message) },
                    onSwipeReply = { config.onSwipeReply(message) },
                )
            }
        }
        if (showScrollToBottom) {
            SmallFloatingActionButton(
                onClick = {
                    scope.launch {
                        if (visibleMessages.isNotEmpty()) {
                            listState.animateScrollToItem(visibleMessages.lastIndex)
                        }
                    }
                },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(BirSpacing.Medium)
                        .alpha(SCROLL_FAB_ALPHA),
            ) {
                Icon(Icons.Outlined.ArrowDownward, contentDescription = "Scroll to latest")
            }
        }
    }
}

private fun shouldGroupMessages(
    previous: Message?,
    current: Message,
): Boolean {
    if (previous == null) return false
    if (previous.direction != current.direction) return false
    if (previous.senderDisplayName != current.senderDisplayName) return false
    if (previous.protocol != current.protocol) return false
    if (formatDateHeader(previous.timestampMs) != formatDateHeader(current.timestampMs)) return false
    return abs(current.timestampMs - previous.timestampMs) <= GROUP_WINDOW_MS
}

private const val TOP_BAR_MARGIN_DP = 10
private const val TOP_BAR_VERT_DP = 6
private const val TOP_BAR_CORNER_DP = 26
private const val TOP_BAR_MIN_HEIGHT_DP = 52
private const val TOP_BAR_AVATAR_DP = 36
private const val TOP_BAR_ELEVATION_DP = 3
private const val FLOATING_BAR_ALPHA = 0.92f
private const val SCROLL_FAB_ALPHA = 0.90f
private const val GROUP_WINDOW_MS = 5L * 60L * 1000L

@Composable
private fun InChatSearchBar(
    query: String,
    matchCount: Int,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = BirSpacing.Small, vertical = BirSpacing.XSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text("Search in chat", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Text(
                "$matchCount",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = BirSpacing.Small),
            )
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, contentDescription = "Close search")
            }
        }
    }
}

@Composable
private fun DateDividerPill(label: String) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = BirSpacing.Small),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            shape = RoundedCornerShape(10.dp),
            tonalElevation = 1.dp,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = BirSpacing.Medium, vertical = 4.dp),
            )
        }
    }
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
                label = { Text(protocolShortName(thread.protocol), maxLines = 1, softWrap = false) },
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
                label = { Text(protocolShortName(addr.protocol), maxLines = 1, softWrap = false) },
            )
        }
    }
}

private data class ConversationOverlayState(
    val state: ConversationUiState,
    val selectedMessage: Message?,
    val infoMessage: Message?,
    val forwardingMessage: Message?,
    val showSettings: Boolean,
    val showExtensions: Boolean,
    val showThemeDialog: Boolean,
    val showTimerDialog: Boolean,
    val onDismissMessage: () -> Unit,
    val onShowInfo: (Message) -> Unit,
    val onDismissInfo: () -> Unit,
    val onStartForward: (Message) -> Unit,
    val onDismissForward: () -> Unit,
    val onDismissSettings: () -> Unit,
    val onDismissExtensions: () -> Unit,
    val onOpenExtensions: () -> Unit,
    val onDismissTheme: () -> Unit,
    val onDismissTimer: () -> Unit,
    val viewModel: ConversationViewModel,
)

@Composable
private fun ConversationOverlays(params: ConversationOverlayState) {
    val state = params.state
    val viewModel = params.viewModel
    val clipboard = LocalClipboardManager.current
    params.selectedMessage?.let { msg ->
        MessageActionDialog(
            message = msg,
            isStarred = msg.id.value in state.starredIds,
            actions =
                MessageActionCallbacks(
                    onDismiss = params.onDismissMessage,
                    onReply = {
                        viewModel.beginReplyOrEdit(msg, isEdit = false)
                        params.onDismissMessage()
                    },
                    onCopy = {
                        clipboard.setText(AnnotatedString(msg.bodyText))
                        params.onDismissMessage()
                    },
                    onForward = {
                        params.onDismissMessage()
                        params.onStartForward(msg)
                    },
                    onToggleStar = {
                        viewModel.toggleStarMessage(msg.id)
                        params.onDismissMessage()
                    },
                    onInfo = {
                        params.onDismissMessage()
                        params.onShowInfo(msg)
                    },
                    onReact = { emoji ->
                        viewModel.reactToMessage(msg, emoji)
                        params.onDismissMessage()
                    },
                    onEdit = {
                        viewModel.beginReplyOrEdit(msg, isEdit = true)
                        params.onDismissMessage()
                    },
                    onRetract = {
                        viewModel.retractMessage(msg)
                        params.onDismissMessage()
                    },
                ),
        )
    }
    params.infoMessage?.let { msg ->
        MessageInfoDialog(message = msg, onDismiss = params.onDismissInfo)
    }
    params.forwardingMessage?.let { msg ->
        ForwardMessageDialog(
            conversations = state.allConversations,
            onDismiss = params.onDismissForward,
            onSelect = { conv ->
                viewModel.forwardMessage(msg, conv)
                params.onDismissForward()
            },
        )
    }
    if (params.showThemeDialog) {
        ChatThemeDialog(
            selectedThemeId = state.activeThemeId,
            onDismiss = params.onDismissTheme,
            onSelect = { themeId ->
                viewModel.setChatTheme(themeId)
                params.onDismissTheme()
            },
        )
    }
    if (params.showTimerDialog) {
        DisappearingTimerDialog(
            currentSeconds = state.disappearingTimerSec,
            onDismiss = params.onDismissTimer,
            onSelect = { secs ->
                viewModel.setDisappearingTimer(secs)
                params.onDismissTimer()
            },
        )
    }
    if (params.showSettings) {
        state.activeConversation?.let { conv ->
            ConversationSettingsDialog(
                conversation = conv,
                onDismiss = params.onDismissSettings,
                onTogglePin = {
                    viewModel.toggleConversationFlag(archive = false)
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
    PromptDialogs(state, viewModel)
}

@Composable
private fun PromptDialogs(
    state: ConversationUiState,
    viewModel: ConversationViewModel,
) {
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
            onDismissRequest = { viewModel.resolveDowngrade(confirm = false) },
            title = { Text("Encryption downgrade warning") },
            text = {
                Text(
                    "${d.reason}. Sending via ${d.candidateAddress.protocol.displayName} " +
                        "(${d.candidateSecurity.label}) lowers security from " +
                        "${d.preferredSecurity.label}. Send anyway?",
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.resolveDowngrade(confirm = true) }) {
                    Text("Send with lower security")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.resolveDowngrade(confirm = false) }) { Text("Cancel") }
            },
        )
    }
    state.fallbackPrompt?.let { prompt ->
        val d = prompt.decision
        AlertDialog(
            onDismissRequest = { viewModel.resolveFallback(accept = false) },
            title = { Text("Try another protocol?") },
            text = {
                Text("${d.reason}. Send via ${d.candidateAddress.protocol.displayName} (${d.candidateSecurity.label})?")
            },
            confirmButton = {
                TextButton(onClick = { viewModel.resolveFallback(accept = true) }) {
                    Text("Send via ${protocolShortName(d.candidateAddress.protocol)}")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.resolveFallback(accept = false) }) { Text("Keep waiting") }
            },
        )
    }
}
