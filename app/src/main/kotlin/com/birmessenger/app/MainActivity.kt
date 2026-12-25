package com.birmessenger.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.birmessenger.core.designsystem.BirMessengerTheme
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.EmptyStateCard
import com.birmessenger.core.designsystem.EncryptionBadge
import com.birmessenger.core.designsystem.IdentityAvatar
import com.birmessenger.core.designsystem.OfflineStatusBanner
import com.birmessenger.core.designsystem.ProtocolBadge
import com.birmessenger.core.designsystem.SkeletonConversationList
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BirMessengerTheme {
                BirMessengerShell()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BirMessengerShell(viewModel: AppShellViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showIdentitySheet by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var renamingIdentity by remember { mutableStateOf<Identity?>(null) }
    var activeRoute by remember { mutableStateOf<DetailRoute?>(null) }
    val activeIdentity = state.activeIdentity

    if (activeRoute != null && activeIdentity != null) {
        when (val route = activeRoute) {
            is DetailRoute.PersonDetail ->
                PersonDetailScreen(
                    identityId = activeIdentity.id,
                    personId = route.personId,
                    onBack = { activeRoute = null },
                    onOpenChat = { activeRoute = DetailRoute.PersonChat(it) },
                )
            is DetailRoute.PersonChat ->
                ConversationScreen(
                    target = ConversationTarget.UnifiedPerson(activeIdentity.id, route.personId),
                    onBack = { activeRoute = null },
                    onOpenPersonDetail = { activeRoute = DetailRoute.PersonDetail(it) },
                )
            is DetailRoute.DirectConversation ->
                ConversationScreen(
                    target = ConversationTarget.SingleConversation(activeIdentity.id, route.conversationId),
                    onBack = { activeRoute = null },
                    onOpenPersonDetail = { activeRoute = DetailRoute.PersonDetail(it) },
                )
            DetailRoute.Accounts ->
                AccountsScreen(
                    identityId = activeIdentity.id,
                    onBack = { activeRoute = null },
                    onAddAccount = { activeRoute = DetailRoute.AddAccount },
                )
            DetailRoute.AddAccount ->
                AddAccountScreen(
                    identityId = activeIdentity.id,
                    onBack = { activeRoute = DetailRoute.Accounts },
                )
            null -> Unit
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val title = activeIdentity?.displayName ?: stringResource(R.string.app_name)
                    Column {
                        Text(text = stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    activeIdentity?.let { identity ->
                        IconButton(onClick = { showIdentitySheet = true }) {
                            IdentityAvatar(
                                displayName = identity.displayName,
                                colorSeed = identity.colorSeed,
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = state.selectedTab == ShellTab.INBOX,
                    onClick = { viewModel.selectTab(ShellTab.INBOX) },
                    icon = { Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_inbox)) },
                )
                NavigationBarItem(
                    selected = state.selectedTab == ShellTab.PEOPLE,
                    onClick = { viewModel.selectTab(ShellTab.PEOPLE) },
                    icon = { Icon(Icons.Outlined.PeopleOutline, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_people)) },
                )
                NavigationBarItem(
                    selected = state.selectedTab == ShellTab.CALLS,
                    onClick = { viewModel.selectTab(ShellTab.CALLS) },
                    icon = { Icon(Icons.Outlined.Call, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_calls)) },
                )
                NavigationBarItem(
                    selected = state.selectedTab == ShellTab.SETTINGS,
                    onClick = { viewModel.selectTab(ShellTab.SETTINGS) },
                    icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_settings)) },
                )
            }
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (!state.connectivity.networkAvailable) {
                OfflineStatusBanner(text = stringResource(R.string.offline_banner))
            }
            if (state.loading || activeIdentity == null) {
                SkeletonConversationList(modifier = Modifier.padding(top = BirSpacing.Large))
            } else {
                when (state.selectedTab) {
                    ShellTab.INBOX ->
                        InboxScreen(
                            identityId = activeIdentity.id,
                            onOpenPerson = { activeRoute = DetailRoute.PersonChat(it) },
                            onOpenConversation = { activeRoute = DetailRoute.DirectConversation(it) },
                            onLoadDemoSandbox = viewModel::loadDemoSandbox,
                            onAddAccount = { activeRoute = DetailRoute.AddAccount },
                        )
                    ShellTab.PEOPLE ->
                        PeopleScreen(
                            identityId = activeIdentity.id,
                            onOpenPersonDetail = { activeRoute = DetailRoute.PersonDetail(it) },
                        )
                    ShellTab.CALLS -> CallsPlaceholder()
                    ShellTab.SETTINGS ->
                        SettingsTab(
                            state = state,
                            actions =
                                SettingsActions(
                                    onManageIdentities = { showIdentitySheet = true },
                                    onOpenAccounts = { activeRoute = DetailRoute.Accounts },
                                    onStartService = { ConnectionForegroundService.start(context) },
                                    onStopService = { ConnectionForegroundService.stop(context) },
                                    onSelectDistributor = viewModel::selectUnifiedPushDistributor,
                                    onLoadDemoSandbox = viewModel::loadDemoSandbox,
                                    onToggleMatrixOffline = viewModel::toggleDemoMatrixOffline,
                                ),
                        )
                }
            }
        }
    }

    if (showIdentitySheet) {
        ModalBottomSheet(onDismissRequest = { showIdentitySheet = false }) {
            IdentitySheetContent(
                identities = state.identities,
                activeIdentity = activeIdentity,
                onSelect = {
                    viewModel.selectIdentity(it.id)
                    showIdentitySheet = false
                },
                onRename = { renamingIdentity = it },
                onDelete = { viewModel.deleteIdentity(it.id) },
                onAddClick = { showCreateDialog = true },
            )
        }
    }

    if (showCreateDialog) {
        IdentityNameDialog(
            title = stringResource(R.string.add_identity),
            initialValue = "",
            confirmLabel = stringResource(R.string.create),
            onDismiss = { showCreateDialog = false },
            onConfirm = {
                viewModel.createIdentity(it)
                showCreateDialog = false
            },
        )
    }

    renamingIdentity?.let { target ->
        IdentityNameDialog(
            title = stringResource(R.string.rename),
            initialValue = target.displayName,
            confirmLabel = stringResource(R.string.rename),
            onDismiss = { renamingIdentity = null },
            onConfirm = {
                viewModel.renameIdentity(target.id, it)
                renamingIdentity = null
            },
        )
    }
}

@Composable
private fun CallsPlaceholder() {
    Column(modifier = Modifier.padding(BirSpacing.Large)) {
        EmptyStateCard(
            title = stringResource(R.string.calls_empty_title),
            body = stringResource(R.string.calls_empty_body),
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
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsTab(
    state: AppShellUiState,
    actions: SettingsActions,
) {
    val onManageIdentities = actions.onManageIdentities
    val onOpenAccounts = actions.onOpenAccounts
    val onStartService = actions.onStartService
    val onStopService = actions.onStopService
    val onSelectDistributor = actions.onSelectDistributor
    val onLoadDemoSandbox = actions.onLoadDemoSandbox
    val onToggleMatrixOffline = actions.onToggleMatrixOffline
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
                Row(horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small)) {
                    OutlinedButton(onClick = onManageIdentities) {
                        Text(stringResource(R.string.switch_identity))
                    }
                    OutlinedButton(onClick = onOpenAccounts) {
                        Text("Accounts & Onboarding")
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(BirSpacing.Large),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                Text("M2 Sandbox & Fallback Tester", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Seed Alice/Bob/#birmessenger locally to test unified timelines, priority reorder, and " +
                        "E2EE downgrade prompts without external servers.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = onLoadDemoSandbox) { Text("Load demo sandbox") }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Simulate Matrix offline", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = state.matrixSimulatedOffline, onCheckedChange = { onToggleMatrixOffline() })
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
                    text =
                        if (state.connectivity.serviceRunning) {
                            stringResource(R.string.connectivity_running)
                        } else {
                            stringResource(R.string.connectivity_stopped)
                        },
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small)) {
                    Button(onClick = onStartService) { Text(stringResource(R.string.start_service)) }
                    OutlinedButton(onClick = onStopService) { Text(stringResource(R.string.pause_service)) }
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
                        OutlinedButton(onClick = { onSelectDistributor(if (active) null else dist) }) {
                            Text(if (active) "Disable $dist" else "Use $dist")
                        }
                    }
                }
            }
        }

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
                headlineContent = { Text(identity.displayName) },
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
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
