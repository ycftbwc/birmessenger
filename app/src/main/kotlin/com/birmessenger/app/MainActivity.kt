package com.birmessenger.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.birmessenger.core.designsystem.BirLogoMark
import com.birmessenger.core.designsystem.BirMessengerTheme
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.IdentityAvatar
import com.birmessenger.core.designsystem.OfflineStatusBanner
import com.birmessenger.core.designsystem.SkeletonConversationList
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.Identity
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.service.ConnectionForegroundService
import com.birmessenger.feature.contacts.PeopleScreen
import com.birmessenger.feature.contacts.PersonDetailScreen
import com.birmessenger.feature.conversation.ConversationScreen
import com.birmessenger.feature.conversation.ConversationTarget
import com.birmessenger.feature.inbox.InboxScreen
import com.birmessenger.feature.onboarding.AccountsScreen
import com.birmessenger.feature.onboarding.AddAccountScreen
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

private sealed interface DetailRoute {
    data class PersonDetail(
        val personId: PersonId,
    ) : DetailRoute

    data class PersonChat(
        val personId: PersonId,
    ) : DetailRoute

    data class DirectConversation(
        val conversationId: ConversationId,
    ) : DetailRoute

    data object Accounts : DetailRoute

    data object AddAccount : DetailRoute

    data object StarredMessages : DetailRoute
}

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val incomingSharedText =
            if (intent?.action == Intent.ACTION_SEND) {
                intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.toString()
            } else {
                null
            }
        setContent {
            BirMessengerTheme {
                BirMessengerShell(
                    activity = this,
                    initialSharedText = incomingSharedText,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BirMessengerShell(
    activity: FragmentActivity,
    initialSharedText: String? = null,
    viewModel: AppShellViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var unlocked by remember { mutableStateOf(!viewModel.isLockRequired()) }
    var sharedText by remember { mutableStateOf(initialSharedText) }
    var showIdentitySheet by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var renamingIdentity by remember { mutableStateOf<Identity?>(null) }
    var backStack by remember { mutableStateOf<List<DetailRoute>>(emptyList()) }
    var inboxSearchQuery by remember { mutableStateOf("") }
    var inboxSearchExpanded by remember { mutableStateOf(false) }
    var pendingBackupExportUri by remember { mutableStateOf<Uri?>(null) }
    var pendingBackupImportBytes by remember { mutableStateOf<ByteArray?>(null) }
    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
            pendingBackupExportUri = it
        }
    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let {
                pendingBackupImportBytes =
                    runCatching { context.contentResolver.openInputStream(it)?.use { s -> s.readBytes() } }
                        .getOrNull()
            }
        }

    LaunchedEffect(state.flagSecureEnabled) {
        if (state.flagSecureEnabled) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    // Proper Android back-stack navigation instead of closing the app immediately.
    BackHandler(enabled = backStack.isNotEmpty() || inboxSearchExpanded || state.selectedTab != ShellTab.INBOX) {
        when {
            backStack.isNotEmpty() -> backStack = backStack.dropLast(1)
            inboxSearchExpanded -> {
                inboxSearchExpanded = false
                inboxSearchQuery = ""
            }
            else -> viewModel.selectTab(ShellTab.INBOX)
        }
    }

    if (!unlocked && (state.biometricLockEnabled || state.hasPin)) {
        AppLockGate(
            activity = activity,
            hasPin = state.hasPin,
            biometricEnabled = state.biometricLockEnabled,
            onVerifyPin = viewModel::verifyPin,
            onUnlocked = { unlocked = true },
        )
        return
    }

    val activeIdentity = state.activeIdentity
    val currentRoute = backStack.lastOrNull()
    if (currentRoute != null && activeIdentity != null) {
        DetailRouteHost(
            activeIdentity = activeIdentity,
            route = currentRoute,
            state = state,
            onPush = { next -> backStack = backStack + next },
            onPop = { backStack = backStack.dropLast(1) },
        )
        return
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            FloatingShellTopBar(
                state =
                    ShellTopBarState(
                        selectedTab = state.selectedTab,
                        activeIdentity = activeIdentity,
                        searchQuery = inboxSearchQuery,
                        searchExpanded = inboxSearchExpanded,
                        onExpandSearch = { inboxSearchExpanded = true },
                        onCollapseSearch = {
                            inboxSearchExpanded = false
                            inboxSearchQuery = ""
                        },
                        onSearchQueryChange = { inboxSearchQuery = it },
                        onOpenStarred = { backStack = backStack + DetailRoute.StarredMessages },
                        onSwitchIdentity = { showIdentitySheet = true },
                    ),
            )
        },
        bottomBar = {
            ShellNavigationBar(
                selectedTab = state.selectedTab,
                unreadCount = state.totalUnreadCount,
                onSelectTab = { tab ->
                    if (tab != ShellTab.INBOX) {
                        inboxSearchExpanded = false
                        inboxSearchQuery = ""
                    }
                    viewModel.selectTab(tab)
                },
            )
        },
    ) { innerPadding ->
        ShellBody(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding(),
            params =
                ShellBodyParams(
                    state = state,
                    activeIdentity = activeIdentity,
                    searchQuery = inboxSearchQuery,
                    onClearSearch = {
                        inboxSearchQuery = ""
                        inboxSearchExpanded = false
                    },
                    viewModel = viewModel,
                    onPush = { next -> backStack = backStack + next },
                    onShowIdentities = { showIdentitySheet = true },
                    onStartService = { ConnectionForegroundService.start(context) },
                    onStopService = { ConnectionForegroundService.stop(context) },
                    onExportBackup = { exportLauncher.launch("birmessenger-backup.birmbak") },
                    onImportBackup = { importLauncher.launch(arrayOf("*/*")) },
                ),
        )
    }

    ShellOverlays(
        params =
            ShellOverlayParams(
                state = state,
                activeIdentity = activeIdentity,
                showIdentitySheet = showIdentitySheet,
                showCreateDialog = showCreateDialog,
                renamingIdentity = renamingIdentity,
                sharedText = sharedText,
                pendingExportUri = pendingBackupExportUri,
                pendingImportBytes = pendingBackupImportBytes,
                onDismissIdentitySheet = { showIdentitySheet = false },
                onShowCreateDialog = { showCreateDialog = true },
                onDismissCreateDialog = { showCreateDialog = false },
                onSetRenaming = { renamingIdentity = it },
                onDismissShare = { sharedText = null },
                onDismissExport = { pendingBackupExportUri = null },
                onDismissImport = { pendingBackupImportBytes = null },
                onConfirmExport = { uri, pass ->
                    pendingBackupExportUri = null
                    scope.launch {
                        viewModel.exportBackupBytes(pass).onSuccess { bytes ->
                            runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
                        }
                    }
                },
                onConfirmImport = { bytes, pass ->
                    pendingBackupImportBytes = null
                    viewModel.importBackupBytes(bytes, pass)
                },
                viewModel = viewModel,
            ),
    )
}

private data class ShellTopBarState(
    val selectedTab: ShellTab,
    val activeIdentity: Identity?,
    val searchQuery: String,
    val searchExpanded: Boolean,
    val onExpandSearch: () -> Unit,
    val onCollapseSearch: () -> Unit,
    val onSearchQueryChange: (String) -> Unit,
    val onOpenStarred: () -> Unit,
    val onSwitchIdentity: () -> Unit,
)

@Composable
private fun FloatingShellTopBar(state: ShellTopBarState) {
    val barColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = FLOATING_BAR_ALPHA)
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = FLOATING_BAR_MARGIN_DP.dp, vertical = FLOATING_BAR_TOP_DP.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(FLOATING_BAR_CORNER_DP.dp),
            color = barColor,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = FLOATING_TOP_ELEVATION_DP.dp,
            modifier = Modifier.fillMaxWidth().heightIn(min = FLOATING_BAR_HEIGHT_DP.dp),
        ) {
            if (state.selectedTab == ShellTab.INBOX && state.searchExpanded) {
                ExpandedInboxSearchContent(state)
            } else if (state.selectedTab == ShellTab.INBOX) {
                CollapsedInboxSearchContent(state)
            } else {
                TabHeaderBarContent(state)
            }
        }
    }
}

@Composable
private fun ExpandedInboxSearchContent(state: ShellTopBarState) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = BirSpacing.XSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = state.onCollapseSearch) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Close search")
        }
        Box(modifier = Modifier.weight(1f).padding(vertical = BirSpacing.Small)) {
            if (state.searchQuery.isEmpty()) {
                Text(
                    text = "Search chats or messages",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = state.searchQuery,
                onValueChange = state.onSearchQueryChange,
                singleLine = true,
                textStyle =
                    MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        }
        if (state.searchQuery.isNotEmpty()) {
            IconButton(onClick = { state.onSearchQueryChange("") }) {
                Icon(Icons.Outlined.Close, contentDescription = "Clear search")
            }
        }
    }
}

@Composable
private fun CollapsedInboxSearchContent(state: ShellTopBarState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = BirSpacing.Medium, end = BirSpacing.XSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BirLogoMark(size = LOGO_BAR_SIZE_DP.dp)
        Spacer(modifier = Modifier.width(BirSpacing.Small))
        Text(
            text = "Search BirMessenger",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .weight(1f)
                    .clickable(onClick = state.onExpandSearch)
                    .padding(vertical = BirSpacing.Medium),
        )
        IconButton(onClick = state.onOpenStarred) {
            Icon(Icons.Outlined.StarOutline, contentDescription = "Starred messages")
        }
        IdentityBarButton(state.activeIdentity, state.onSwitchIdentity)
    }
}

@Composable
private fun TabHeaderBarContent(state: ShellTopBarState) {
    val tabTitle =
        when (state.selectedTab) {
            ShellTab.INBOX -> stringResource(R.string.nav_inbox)
            ShellTab.PEOPLE -> stringResource(R.string.nav_people)
            ShellTab.CALLS -> stringResource(R.string.nav_calls)
            ShellTab.SETTINGS -> stringResource(R.string.nav_settings)
        }
    val subtitle = state.activeIdentity?.displayName ?: stringResource(R.string.app_name)
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = BirSpacing.Medium, end = BirSpacing.XSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BirLogoMark(size = LOGO_BAR_SIZE_DP.dp)
        Spacer(modifier = Modifier.width(BirSpacing.Small))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = tabTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IdentityBarButton(state.activeIdentity, state.onSwitchIdentity)
    }
}

@Composable
private fun IdentityBarButton(
    activeIdentity: Identity?,
    onSwitchIdentity: () -> Unit,
) {
    activeIdentity?.let { identity ->
        val label = stringResource(R.string.switch_identity)
        IconButton(
            onClick = onSwitchIdentity,
            modifier = Modifier.semantics { contentDescription = label },
        ) {
            IdentityAvatar(
                displayName = identity.displayName,
                colorSeed = identity.colorSeed,
                size = AVATAR_BAR_SIZE_DP.dp,
            )
        }
    }
}

private data class ShellBodyParams(
    val state: AppShellUiState,
    val activeIdentity: Identity?,
    val searchQuery: String,
    val onClearSearch: () -> Unit,
    val viewModel: AppShellViewModel,
    val onPush: (DetailRoute) -> Unit,
    val onShowIdentities: () -> Unit,
    val onStartService: () -> Unit,
    val onStopService: () -> Unit,
    val onExportBackup: () -> Unit,
    val onImportBackup: () -> Unit,
)

private data class ShellOverlayParams(
    val state: AppShellUiState,
    val activeIdentity: Identity?,
    val showIdentitySheet: Boolean,
    val showCreateDialog: Boolean,
    val renamingIdentity: Identity?,
    val sharedText: String?,
    val pendingExportUri: Uri?,
    val pendingImportBytes: ByteArray?,
    val onDismissIdentitySheet: () -> Unit,
    val onShowCreateDialog: () -> Unit,
    val onDismissCreateDialog: () -> Unit,
    val onSetRenaming: (Identity?) -> Unit,
    val onDismissShare: () -> Unit,
    val onDismissExport: () -> Unit,
    val onDismissImport: () -> Unit,
    val onConfirmExport: (Uri, String) -> Unit,
    val onConfirmImport: (ByteArray, String) -> Unit,
    val viewModel: AppShellViewModel,
)

@Composable
private fun ShellBody(
    modifier: Modifier,
    params: ShellBodyParams,
) {
    val state = params.state
    val activeIdentity = params.activeIdentity
    val viewModel = params.viewModel
    Column(modifier = modifier) {
        if (!state.connectivity.networkAvailable) {
            OfflineStatusBanner(text = stringResource(R.string.offline_banner))
        }
        if (state.loading || activeIdentity == null) {
            SkeletonConversationList(modifier = Modifier.padding(top = BirSpacing.Large))
            return
        }
        when (state.selectedTab) {
            ShellTab.INBOX ->
                InboxScreen(
                    identityId = activeIdentity.id,
                    onOpenPerson = { params.onPush(DetailRoute.PersonChat(it)) },
                    onOpenConversation = { params.onPush(DetailRoute.DirectConversation(it)) },
                    onLoadDemoSandbox = viewModel::loadDemoSandbox,
                    onAddAccount = { params.onPush(DetailRoute.AddAccount) },
                    onOpenPeople = { viewModel.selectTab(ShellTab.PEOPLE) },
                    searchQuery = params.searchQuery,
                    onClearSearch = params.onClearSearch,
                )
            ShellTab.PEOPLE ->
                PeopleScreen(
                    identityId = activeIdentity.id,
                    onOpenPersonDetail = { params.onPush(DetailRoute.PersonDetail(it)) },
                )
            ShellTab.CALLS ->
                CallsScreen(
                    activeCall = state.activeCall,
                    callHistory = state.callHistory,
                    callableAccounts = state.callableAccounts,
                    onPlaceCall = viewModel::placeCall,
                    onAnswer = viewModel::answerCall,
                    onHangup = viewModel::hangupCall,
                    onCallControl = viewModel::callControl,
                )
            ShellTab.SETTINGS ->
                SettingsTab(
                    state = state,
                    actions =
                        SettingsActions(
                            onManageIdentities = params.onShowIdentities,
                            onOpenAccounts = { params.onPush(DetailRoute.Accounts) },
                            onOpenStarred = { params.onPush(DetailRoute.StarredMessages) },
                            onStartService = params.onStartService,
                            onStopService = params.onStopService,
                            onSelectDistributor = viewModel::selectUnifiedPushDistributor,
                            onLoadDemoSandbox = viewModel::loadDemoSandbox,
                            onToggleMatrixOffline = viewModel::toggleDemoMatrixOffline,
                            onExportBackup = params.onExportBackup,
                            onImportBackup = params.onImportBackup,
                            onSetBiometric = viewModel::setBiometricLock,
                            onSetFlagSecure = viewModel::setFlagSecure,
                            onSetPin = viewModel::setPin,
                            onClearPin = viewModel::clearPin,
                            onSetDefaultTheme = viewModel::setDefaultChatTheme,
                            onSetReadReceipts = viewModel::setReadReceiptsEnabled,
                            onSetAboutBio = viewModel::setAboutBio,
                        ),
                )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShellOverlays(params: ShellOverlayParams) {
    if (params.showIdentitySheet) {
        ModalBottomSheet(onDismissRequest = params.onDismissIdentitySheet) {
            IdentitySheetContent(
                identities = params.state.identities,
                activeIdentity = params.activeIdentity,
                onSelect = {
                    params.viewModel.selectIdentity(it.id)
                    params.onDismissIdentitySheet()
                },
                onRename = params.onSetRenaming,
                onDelete = { params.viewModel.deleteIdentity(it.id) },
                onAddClick = params.onShowCreateDialog,
            )
        }
    }
    if (params.showCreateDialog) {
        IdentityNameDialog(
            title = stringResource(R.string.add_identity),
            initialValue = "",
            confirmLabel = stringResource(R.string.create),
            onDismiss = params.onDismissCreateDialog,
            onConfirm = {
                params.viewModel.createIdentity(it)
                params.onDismissCreateDialog()
            },
        )
    }
    params.sharedText?.let { payload ->
        ShareTargetDialog(
            conversations = params.state.conversations,
            payloadPreview = payload,
            onDismiss = params.onDismissShare,
            onSelect = { conv ->
                params.viewModel.sendSharedText(conv, payload)
                params.onDismissShare()
            },
        )
    }
    BackupDialogs(
        pendingExportUri = params.pendingExportUri,
        pendingImportBytes = params.pendingImportBytes,
        onDismissExport = params.onDismissExport,
        onDismissImport = params.onDismissImport,
        onConfirmExport = params.onConfirmExport,
        onConfirmImport = params.onConfirmImport,
    )
    params.renamingIdentity?.let { target ->
        IdentityNameDialog(
            title = stringResource(R.string.rename),
            initialValue = target.displayName,
            confirmLabel = stringResource(R.string.rename),
            onDismiss = { params.onSetRenaming(null) },
            onConfirm = {
                params.viewModel.renameIdentity(target.id, it)
                params.onSetRenaming(null)
            },
        )
    }
}

@Composable
private fun ShareTargetDialog(
    conversations: List<Conversation>,
    payloadPreview: String,
    onDismiss: () -> Unit,
    onSelect: (Conversation) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.share_target_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall)) {
                Text(payloadPreview.take(SHARE_PREVIEW_LEN), style = MaterialTheme.typography.bodySmall)
                if (conversations.isEmpty()) {
                    Text("No conversations yet.")
                } else {
                    conversations.take(MAX_SHARE_TARGETS).forEach { conv ->
                        TextButton(onClick = { onSelect(conv) }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                "${conv.protocol.badgeCode} · ${conv.title}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun DetailRouteHost(
    activeIdentity: Identity,
    route: DetailRoute,
    state: AppShellUiState,
    onPush: (DetailRoute) -> Unit,
    onPop: () -> Unit,
) {
    when (route) {
        is DetailRoute.PersonDetail ->
            PersonDetailScreen(
                identityId = activeIdentity.id,
                personId = route.personId,
                onBack = onPop,
                onOpenChat = { onPush(DetailRoute.PersonChat(it)) },
            )
        is DetailRoute.PersonChat ->
            ConversationScreen(
                target = ConversationTarget.UnifiedPerson(activeIdentity.id, route.personId),
                onBack = onPop,
                onOpenPersonDetail = { onPush(DetailRoute.PersonDetail(it)) },
            )
        is DetailRoute.DirectConversation ->
            ConversationScreen(
                target = ConversationTarget.SingleConversation(activeIdentity.id, route.conversationId),
                onBack = onPop,
                onOpenPersonDetail = { onPush(DetailRoute.PersonDetail(it)) },
            )
        DetailRoute.Accounts ->
            AccountsScreen(
                identityId = activeIdentity.id,
                onBack = onPop,
                onAddAccount = { onPush(DetailRoute.AddAccount) },
            )
        DetailRoute.AddAccount ->
            AddAccountScreen(
                identityId = activeIdentity.id,
                onBack = onPop,
            )
        DetailRoute.StarredMessages ->
            StarredMessagesScreen(
                messages = state.starredMessages,
                onBack = onPop,
                onOpenConversation = { onPush(DetailRoute.DirectConversation(it)) },
            )
    }
}

@Composable
private fun ShellNavigationBar(
    selectedTab: ShellTab,
    unreadCount: Int,
    onSelectTab: (ShellTab) -> Unit,
) {
    val density = LocalDensity.current
    val clampedDensity = Density(density.density, fontScale = density.fontScale.coerceAtMost(MAX_NAV_FONT_SCALE))
    CompositionLocalProvider(LocalDensity provides clampedDensity) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = BirSpacing.Medium, vertical = FLOATING_BAR_TOP_DP.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(FLOATING_BAR_CORNER_DP.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = FLOATING_NAV_ELEVATION_DP.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = FLOATING_BAR_TOP_DP.dp, vertical = FLOATING_BAR_TOP_DP.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FloatingNavItem(
                        icon = Icons.Outlined.ChatBubbleOutline,
                        label = stringResource(R.string.nav_inbox),
                        selected = selectedTab == ShellTab.INBOX,
                        badgeCount = unreadCount,
                        onClick = { onSelectTab(ShellTab.INBOX) },
                        modifier = Modifier.weight(1f),
                    )
                    FloatingNavItem(
                        icon = Icons.Outlined.PeopleOutline,
                        label = stringResource(R.string.nav_people),
                        selected = selectedTab == ShellTab.PEOPLE,
                        badgeCount = 0,
                        onClick = { onSelectTab(ShellTab.PEOPLE) },
                        modifier = Modifier.weight(1f),
                    )
                    FloatingNavItem(
                        icon = Icons.Outlined.Call,
                        label = stringResource(R.string.nav_calls),
                        selected = selectedTab == ShellTab.CALLS,
                        badgeCount = 0,
                        onClick = { onSelectTab(ShellTab.CALLS) },
                        modifier = Modifier.weight(1f),
                    )
                    FloatingNavItem(
                        icon = Icons.Outlined.Settings,
                        label = stringResource(R.string.nav_settings),
                        selected = selectedTab == ShellTab.SETTINGS,
                        badgeCount = 0,
                        onClick = { onSelectTab(ShellTab.SETTINGS) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    val fgColor =
        if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier =
            modifier
                .clip(RoundedCornerShape(FLOATING_NAV_ITEM_CORNER_DP.dp))
                .background(bgColor)
                .clickable(onClick = onClick)
                .padding(horizontal = BirSpacing.XSmall, vertical = FLOATING_NAV_ITEM_PAD_DP.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (badgeCount > 0) {
            BadgedBox(badge = { Badge { Text(badgeCount.toString(), maxLines = 1, softWrap = false) } }) {
                Icon(icon, contentDescription = null, tint = fgColor, modifier = Modifier.size(NAV_ICON_SIZE_DP.dp))
            }
        } else {
            Icon(icon, contentDescription = null, tint = fgColor, modifier = Modifier.size(NAV_ICON_SIZE_DP.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fgColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BackupDialogs(
    pendingExportUri: Uri?,
    pendingImportBytes: ByteArray?,
    onDismissExport: () -> Unit,
    onDismissImport: () -> Unit,
    onConfirmExport: (Uri, String) -> Unit,
    onConfirmImport: (ByteArray, String) -> Unit,
) {
    pendingExportUri?.let { uri ->
        BackupPassphraseDialog(
            title = "Export Encrypted Backup (.birmbak)",
            confirmLabel = "Export",
            onDismiss = onDismissExport,
            onConfirm = { pass -> onConfirmExport(uri, pass) },
        )
    }
    pendingImportBytes?.let { bytes ->
        BackupPassphraseDialog(
            title = "Restore Encrypted Backup (.birmbak)",
            confirmLabel = "Restore",
            onDismiss = onDismissImport,
            onConfirm = { pass -> onConfirmImport(bytes, pass) },
        )
    }
}

@Composable
private fun BackupPassphraseDialog(
    title: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = passphrase,
                onValueChange = { passphrase = it },
                label = { Text("Passphrase") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(passphrase) }, enabled = passphrase.length >= 8) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun IdentitySheetContent(
    identities: List<Identity>,
    activeIdentity: Identity?,
    onSelect: (Identity) -> Unit,
    onRename: (Identity) -> Unit,
    onDelete: (Identity) -> Unit,
    onAddClick: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = BirSpacing.XLarge)) {
        Text(
            text = stringResource(R.string.identities_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
        )
        identities.forEach { identity ->
            val isActive = identity.id == activeIdentity?.id
            ListItem(
                modifier = Modifier.clickable { onSelect(identity) },
                leadingContent = { IdentityAvatar(identity.displayName, identity.colorSeed) },
                headlineContent = {
                    Text(identity.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                supportingContent = { if (isActive) Text(stringResource(R.string.default_badge)) },
                trailingContent = {
                    Row {
                        IconButton(onClick = { onRename(identity) }) {
                            Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.rename))
                        }
                        if (identities.size > 1) {
                            IconButton(onClick = { onDelete(identity) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.delete))
                            }
                        }
                    }
                },
            )
        }
        Spacer(modifier = Modifier.height(BirSpacing.Small))
        Button(
            onClick = onAddClick,
            modifier = Modifier.fillMaxWidth().padding(horizontal = BirSpacing.Large),
        ) {
            Icon(Icons.Outlined.Add, contentDescription = null)
            Text(text = stringResource(R.string.add_identity), modifier = Modifier.padding(start = BirSpacing.Small))
        }
    }
}

@Composable
private fun IdentityNameDialog(
    title: String,
    initialValue: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.identity_name_label)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private const val SHARE_PREVIEW_LEN = 120
private const val MAX_SHARE_TARGETS = 10
private const val MAX_NAV_FONT_SCALE = 1.15f
private const val FLOATING_BAR_MARGIN_DP = 10
private const val FLOATING_BAR_TOP_DP = 6
private const val FLOATING_BAR_CORNER_DP = 26
private const val FLOATING_BAR_HEIGHT_DP = 52
private const val FLOATING_BAR_ALPHA = 0.92f
private const val FLOATING_TOP_ELEVATION_DP = 3
private const val FLOATING_NAV_ELEVATION_DP = 6
private const val FLOATING_NAV_ITEM_CORNER_DP = 20
private const val FLOATING_NAV_ITEM_PAD_DP = 6
private const val LOGO_BAR_SIZE_DP = 28
private const val AVATAR_BAR_SIZE_DP = 32
private const val NAV_ICON_SIZE_DP = 22
