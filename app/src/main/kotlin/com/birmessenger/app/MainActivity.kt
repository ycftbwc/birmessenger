package com.birmessenger.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.birmessenger.core.designsystem.BirMessengerTheme
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.EncryptionBadge
import com.birmessenger.core.designsystem.IdentityAvatar
import com.birmessenger.core.designsystem.OfflineStatusBanner
import com.birmessenger.core.designsystem.ProtocolBadge
import com.birmessenger.core.designsystem.SkeletonConversationList
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.Identity
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.service.ConnectionForegroundService
import com.birmessenger.feature.contacts.PeopleScreen
import com.birmessenger.feature.contacts.PersonDetailScreen
import com.birmessenger.feature.conversation.ConversationScreen
import com.birmessenger.feature.conversation.ConversationTarget
import com.birmessenger.feature.inbox.InboxScreen
import com.birmessenger.feature.onboarding.AccountsScreen
import com.birmessenger.feature.onboarding.AddAccountScreen
import com.birmessenger.protocol.sms.DefaultSmsRoleHelper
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
    var activeRoute by remember { mutableStateOf<DetailRoute?>(null) }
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
    val currentRoute = activeRoute
    if (currentRoute != null && activeIdentity != null) {
        DetailRouteHost(activeIdentity, currentRoute) { activeRoute = it }
        return
    }

    Scaffold(
        topBar = {
            ShellTopBar(activeIdentity) { showIdentitySheet = true }
        },
        bottomBar = {
            ShellNavigationBar(state.selectedTab, viewModel::selectTab)
        },
    ) { innerPadding ->
        ShellBody(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            params =
                ShellBodyParams(
                    state = state,
                    activeIdentity = activeIdentity,
                    viewModel = viewModel,
                    onNavigate = { activeRoute = it },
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShellTopBar(
    activeIdentity: Identity?,
    onSwitchIdentity: () -> Unit,
) {
    TopAppBar(
        title = {
            val title = activeIdentity?.displayName ?: stringResource(R.string.app_name)
            Column {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        actions = {
            activeIdentity?.let { identity ->
                val label = stringResource(R.string.switch_identity)
                IconButton(
                    onClick = onSwitchIdentity,
                    modifier = Modifier.semantics { contentDescription = label },
                ) {
                    IdentityAvatar(displayName = identity.displayName, colorSeed = identity.colorSeed)
                }
            }
        },
    )
}

private data class ShellBodyParams(
    val state: AppShellUiState,
    val activeIdentity: Identity?,
    val viewModel: AppShellViewModel,
    val onNavigate: (DetailRoute) -> Unit,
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
                    onOpenPerson = { params.onNavigate(DetailRoute.PersonChat(it)) },
                    onOpenConversation = { params.onNavigate(DetailRoute.DirectConversation(it)) },
                    onLoadDemoSandbox = viewModel::loadDemoSandbox,
                    onAddAccount = { params.onNavigate(DetailRoute.AddAccount) },
                )
            ShellTab.PEOPLE ->
                PeopleScreen(
                    identityId = activeIdentity.id,
                    onOpenPersonDetail = { params.onNavigate(DetailRoute.PersonDetail(it)) },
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
                            onOpenAccounts = { params.onNavigate(DetailRoute.Accounts) },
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
    onNavigate: (DetailRoute?) -> Unit,
) {
    when (route) {
        is DetailRoute.PersonDetail ->
            PersonDetailScreen(
                identityId = activeIdentity.id,
                personId = route.personId,
                onBack = { onNavigate(null) },
                onOpenChat = { onNavigate(DetailRoute.PersonChat(it)) },
            )
        is DetailRoute.PersonChat ->
            ConversationScreen(
                target = ConversationTarget.UnifiedPerson(activeIdentity.id, route.personId),
                onBack = { onNavigate(null) },
                onOpenPersonDetail = { onNavigate(DetailRoute.PersonDetail(it)) },
            )
        is DetailRoute.DirectConversation ->
            ConversationScreen(
                target = ConversationTarget.SingleConversation(activeIdentity.id, route.conversationId),
                onBack = { onNavigate(null) },
                onOpenPersonDetail = { onNavigate(DetailRoute.PersonDetail(it)) },
            )
        DetailRoute.Accounts ->
            AccountsScreen(
                identityId = activeIdentity.id,
                onBack = { onNavigate(null) },
                onAddAccount = { onNavigate(DetailRoute.AddAccount) },
            )
        DetailRoute.AddAccount ->
            AddAccountScreen(
                identityId = activeIdentity.id,
                onBack = { onNavigate(DetailRoute.Accounts) },
            )
    }
}

@Composable
private fun ShellNavigationBar(
    selectedTab: ShellTab,
    onSelectTab: (ShellTab) -> Unit,
) {
    val density = LocalDensity.current
    val clampedDensity = Density(density.density, fontScale = density.fontScale.coerceAtMost(MAX_NAV_FONT_SCALE))
    CompositionLocalProvider(LocalDensity provides clampedDensity) {
        NavigationBar {
            NavigationBarItem(
                selected = selectedTab == ShellTab.INBOX,
                onClick = { onSelectTab(ShellTab.INBOX) },
                icon = { Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null) },
                label = {
                    Text(
                        stringResource(R.string.nav_inbox),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
            NavigationBarItem(
                selected = selectedTab == ShellTab.PEOPLE,
                onClick = { onSelectTab(ShellTab.PEOPLE) },
                icon = { Icon(Icons.Outlined.PeopleOutline, contentDescription = null) },
                label = {
                    Text(
                        stringResource(R.string.nav_people),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
            NavigationBarItem(
                selected = selectedTab == ShellTab.CALLS,
                onClick = { onSelectTab(ShellTab.CALLS) },
                icon = { Icon(Icons.Outlined.Call, contentDescription = null) },
                label = {
                    Text(
                        stringResource(R.string.nav_calls),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
            NavigationBarItem(
                selected = selectedTab == ShellTab.SETTINGS,
                onClick = { onSelectTab(ShellTab.SETTINGS) },
                icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                label = {
                    Text(
                        stringResource(R.string.nav_settings),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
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

private data class SettingsActions(
    val onManageIdentities: () -> Unit,
    val onOpenAccounts: () -> Unit,
    val onStartService: () -> Unit,
    val onStopService: () -> Unit,
    val onSelectDistributor: (String?) -> Unit,
    val onLoadDemoSandbox: () -> Unit,
    val onToggleMatrixOffline: () -> Unit,
    val onExportBackup: () -> Unit,
    val onImportBackup: () -> Unit,
    val onSetBiometric: (Boolean) -> Unit,
    val onSetFlagSecure: (Boolean) -> Unit,
    val onSetPin: (String) -> Unit,
    val onClearPin: () -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsTab(
    state: AppShellUiState,
    actions: SettingsActions,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(BirSpacing.Large),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.Large),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(BirSpacing.Large),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                Text(stringResource(R.string.identities_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.identities_subtitle), style = MaterialTheme.typography.bodySmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                    verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                ) {
                    OutlinedButton(onClick = actions.onManageIdentities) {
                        Text(
                            stringResource(R.string.switch_identity),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(onClick = actions.onOpenAccounts) {
                        Text(
                            "Accounts & Onboarding",
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        AppLockSettingsCard(state, actions)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(BirSpacing.Large),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                Text("Sandbox & Fallback Tester", style = MaterialTheme.typography.titleMedium)
                Button(onClick = actions.onLoadDemoSandbox) { Text("Load demo sandbox") }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Simulate Matrix offline",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).padding(end = BirSpacing.Small),
                    )
                    Switch(
                        checked = state.matrixSimulatedOffline,
                        onCheckedChange = { actions.onToggleMatrixOffline() },
                    )
                }
            }
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(BirSpacing.Large),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                Text(stringResource(R.string.connectivity_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    if (state.connectivity.serviceRunning) {
                        stringResource(R.string.connectivity_running)
                    } else {
                        stringResource(R.string.connectivity_stopped)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                    verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                ) {
                    Button(onClick = actions.onStartService) {
                        Text(
                            stringResource(R.string.start_service),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(onClick = actions.onStopService) {
                        Text(
                            stringResource(R.string.pause_service),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(BirSpacing.Large),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                Text(stringResource(R.string.unifiedpush_title), style = MaterialTheme.typography.titleMedium)
                if (state.unifiedPushDistributors.isEmpty()) {
                    Text(stringResource(R.string.unifiedpush_none), style = MaterialTheme.typography.bodySmall)
                } else {
                    state.unifiedPushDistributors.forEach { dist ->
                        val active = dist == state.activeUnifiedPushDistributor
                        OutlinedButton(onClick = { actions.onSelectDistributor(if (active) null else dist) }) {
                            Text(if (active) "Disable $dist" else "Use $dist")
                        }
                    }
                }
            }
        }
        BackupSettingsCard(state.backupStatus, actions.onExportBackup, actions.onImportBackup)
        SmsRoleSettingsCard()
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(BirSpacing.Large),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                ) {
                    EncryptionBadge(SecurityLevel.E2EE_VERIFIED)
                    Text(stringResource(R.string.security_title), style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    "${state.connectivity.registeredProtocols.size}/${ProtocolType.entries.size} " +
                        "protocol engines registered locally.",
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(stringResource(R.string.security_body), style = MaterialTheme.typography.bodySmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                    verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                ) {
                    ProtocolType.entries.forEach { ProtocolBadge(it) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppLockSettingsCard(
    state: AppShellUiState,
    actions: SettingsActions,
) {
    var pinDraft by remember { mutableStateOf("") }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(BirSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
        ) {
            Text(stringResource(R.string.app_lock_title), style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.app_lock_biometric),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = BirSpacing.Small),
                )
                Switch(checked = state.biometricLockEnabled, onCheckedChange = actions.onSetBiometric)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.app_lock_flag_secure),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = BirSpacing.Small),
                )
                Switch(checked = state.flagSecureEnabled, onCheckedChange = actions.onSetFlagSecure)
            }
            OutlinedTextField(
                value = pinDraft,
                onValueChange = { pinDraft = it },
                label = { Text(if (state.hasPin) "Change PIN" else "Set PIN (4+ digits)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                Button(
                    onClick = {
                        actions.onSetPin(pinDraft)
                        pinDraft = ""
                    },
                    enabled = pinDraft.length >= 4,
                ) {
                    Text("Save", maxLines = 1, softWrap = false)
                }
                if (state.hasPin) {
                    TextButton(onClick = actions.onClearPin) {
                        Text("Clear", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackupSettingsCard(
    status: String?,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(BirSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
        ) {
            Text(stringResource(R.string.backup_title), style = MaterialTheme.typography.titleMedium)
            Text(
                "Argon2id + AES-256-GCM archive via Android Storage Access Framework. No cloud servers involved.",
                style = MaterialTheme.typography.bodySmall,
            )
            status?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                Button(onClick = onExport) {
                    Text(stringResource(R.string.backup_export), maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = onImport) {
                    Text(stringResource(R.string.backup_restore), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun SmsRoleSettingsCard() {
    val context = LocalContext.current
    val isDefault = remember { DefaultSmsRoleHelper.isDefaultSmsApp(context) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(BirSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
        ) {
            Text(stringResource(R.string.sms_role_title), style = MaterialTheme.typography.titleMedium)
            Text(
                if (isDefault) {
                    "BirMessenger is your default SMS app (SMSecure v3 + DekuSMS active)."
                } else {
                    "Optional: opt in explicitly to handle SMS/MMS and encrypted SMS."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (!isDefault) {
                OutlinedButton(
                    onClick = {
                        DefaultSmsRoleHelper.buildRequestIntent(context)?.let {
                            runCatching { context.startActivity(it) }
                        }
                    },
                ) {
                    Text("Set as default SMS app")
                }
            }
        }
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
private const val MAX_NAV_FONT_SCALE = 1.2f
