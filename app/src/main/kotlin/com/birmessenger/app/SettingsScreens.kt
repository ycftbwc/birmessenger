package com.birmessenger.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.SwitchAccount
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.ChatThemePreset
import com.birmessenger.core.designsystem.EmptyStateCard
import com.birmessenger.core.designsystem.EncryptionBadge
import com.birmessenger.core.designsystem.IdentityAvatar
import com.birmessenger.core.designsystem.ProtocolBadge
import com.birmessenger.core.designsystem.ProtocolIconBadge
import com.birmessenger.core.designsystem.formatRelativeTime
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.protocol.sms.DefaultSmsRoleHelper

internal data class SettingsActions(
    val onManageIdentities: () -> Unit,
    val onOpenAccounts: () -> Unit,
    val onOpenStarred: () -> Unit,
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
    val onSetDefaultTheme: (String) -> Unit,
    val onSetReadReceipts: (Boolean) -> Unit,
    val onSetAboutBio: (String) -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsTab(
    state: AppShellUiState,
    actions: SettingsActions,
) {
    var showBioDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showDevTools by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val isDefaultSms = remember { DefaultSmsRoleHelper.isDefaultSmsApp(context) }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(BirSpacing.Large),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.Medium),
    ) {
        ProfileHeaderCard(state, actions.onManageIdentities) { showBioDialog = true }

        SettingsGroupCard(title = "Accounts & Protocols") {
            SettingsNavRow(
                icon = Icons.Outlined.Hub,
                title = "Connected Accounts",
                subtitle = "${state.connectivity.registeredProtocols.size} protocols ready",
                onClick = actions.onOpenAccounts,
            )
            FlowRow(
                modifier = Modifier.padding(horizontal = BirSpacing.Large, vertical = BirSpacing.XSmall),
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                ProtocolType.entries.forEach { ProtocolIconBadge(it, size = 24.dp) }
            }
            HorizontalDivider(modifier = Modifier.padding(horizontal = BirSpacing.Large))
            SettingsNavRow(
                icon = Icons.Outlined.Sms,
                title = stringResource(R.string.sms_role_title),
                subtitle = if (isDefaultSms) "Default SMS app active" else "Tap to set as default SMS app",
                onClick = {
                    if (!isDefaultSms) {
                        DefaultSmsRoleHelper.buildRequestIntent(context)?.let {
                            runCatching { context.startActivity(it) }
                        }
                    }
                },
            )
        }

        SettingsGroupCard(title = "Chats & Storage") {
            SettingsNavRow(
                icon = Icons.Outlined.Palette,
                title = "Default Chat Theme",
                subtitle = ChatThemePreset.fromId(state.defaultChatTheme).displayName,
                onClick = { showThemeDialog = true },
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = BirSpacing.Large))
            SettingsNavRow(
                icon = Icons.Outlined.StarOutline,
                title = "Starred Messages",
                subtitle = if (state.starredCount == 0) "None yet" else "${state.starredCount} starred",
                onClick = actions.onOpenStarred,
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = BirSpacing.Large))
            BackupSection(state.backupStatus, actions.onExportBackup, actions.onImportBackup)
        }

        AppLockSettingsCard(state, actions)

        NotificationsSyncCard(state, actions)

        SettingsGroupCard(title = null) {
            SettingsNavRow(
                icon = Icons.Outlined.BugReport,
                title = "Developer & Demo Tools",
                subtitle = if (showDevTools) "Tap to collapse" else "Sample inbox & offline simulator",
                trailing = {
                    Icon(
                        if (showDevTools) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                    )
                },
                onClick = { showDevTools = !showDevTools },
            )
            if (showDevTools) {
                Column(
                    modifier = Modifier.padding(horizontal = BirSpacing.Large).padding(bottom = BirSpacing.Large),
                    verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                ) {
                    Button(onClick = actions.onLoadDemoSandbox) {
                        Text("Load demo sandbox", maxLines = 1, softWrap = false)
                    }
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
        }
    }

    if (showBioDialog) {
        AboutBioDialog(
            currentBio = state.aboutBio,
            onDismiss = { showBioDialog = false },
            onSave = {
                actions.onSetAboutBio(it)
                showBioDialog = false
            },
        )
    }
    if (showThemeDialog) {
        DefaultThemePickerDialog(
            selectedId = state.defaultChatTheme,
            onDismiss = { showThemeDialog = false },
            onSelect = {
                actions.onSetDefaultTheme(it)
                showThemeDialog = false
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotificationsSyncCard(
    state: AppShellUiState,
    actions: SettingsActions,
) {
    SettingsGroupCard(title = "Notifications & Sync") {
        Column(
            modifier = Modifier.padding(BirSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                Icon(Icons.Outlined.Notifications, contentDescription = null)
                Text(
                    if (state.connectivity.serviceRunning) {
                        stringResource(R.string.connectivity_running)
                    } else {
                        stringResource(R.string.connectivity_stopped)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                Button(onClick = actions.onStartService) {
                    Text(stringResource(R.string.start_service), maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = actions.onStopService) {
                    Text(stringResource(R.string.pause_service), maxLines = 1, softWrap = false)
                }
            }
            if (state.unifiedPushDistributors.isEmpty()) {
                Text(stringResource(R.string.unifiedpush_none), style = MaterialTheme.typography.bodySmall)
            } else {
                state.unifiedPushDistributors.forEach { dist ->
                    val active = dist == state.activeUnifiedPushDistributor
                    OutlinedButton(onClick = { actions.onSelectDistributor(if (active) null else dist) }) {
                        Text(if (active) "Disable $dist" else "Use $dist", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileHeaderCard(
    state: AppShellUiState,
    onManageIdentities: () -> Unit,
    onEditBio: () -> Unit,
) {
    val identity = state.activeIdentity
    Card(
        shape = RoundedCornerShape(GROUP_CARD_RADIUS_DP.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(BirSpacing.Large),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IdentityAvatar(
                displayName = identity?.displayName ?: "Bir",
                colorSeed = identity?.colorSeed ?: 0,
                size = 56.dp,
            )
            Spacer(modifier = Modifier.width(BirSpacing.Medium))
            Column(modifier = Modifier.weight(1f).clickable(onClick = onEditBio)) {
                Text(
                    identity?.displayName ?: stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    state.aboutBio,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onEditBio) {
                Icon(Icons.Outlined.Edit, contentDescription = "Edit about")
            }
            IconButton(onClick = onManageIdentities) {
                Icon(Icons.Outlined.SwitchAccount, contentDescription = stringResource(R.string.switch_identity))
            }
        }
    }
}

@Composable
private fun SettingsGroupCard(
    title: String?,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall)) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = BirSpacing.Small),
            )
        }
        Card(
            shape = RoundedCornerShape(GROUP_CARD_RADIUS_DP.dp),
            colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(CARD_ALPHA),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) { content() }
        }
    }
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(modifier = Modifier.width(BirSpacing.Large))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.invoke()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackupSection(
    status: String?,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(BirSpacing.Large),
        verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
        ) {
            Icon(Icons.Outlined.Backup, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.backup_title), style = MaterialTheme.typography.bodyLarge)
        }
        Text(
            "Argon2id + AES-256-GCM archive via Android SAF. Zero cloud servers.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        status?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        ) {
            Button(onClick = onExport) { Text(stringResource(R.string.backup_export), maxLines = 1, softWrap = false) }
            OutlinedButton(onClick = onImport) {
                Text(stringResource(R.string.backup_restore), maxLines = 1, softWrap = false)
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
    SettingsGroupCard(title = "Privacy & Security") {
        Column(
            modifier = Modifier.padding(BirSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(BirSpacing.Small))
                Text(stringResource(R.string.app_lock_title), style = MaterialTheme.typography.bodyLarge)
            }
            SettingsToggleRow(
                label = stringResource(R.string.app_lock_biometric),
                checked = state.biometricLockEnabled,
                onChange = actions.onSetBiometric,
            )
            SettingsToggleRow(
                label = stringResource(R.string.app_lock_flag_secure),
                checked = state.flagSecureEnabled,
                onChange = actions.onSetFlagSecure,
            )
            SettingsToggleRow(
                label = "Read receipts (blue ticks)",
                checked = state.readReceiptsEnabled,
                onChange = actions.onSetReadReceipts,
            )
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
                    enabled = pinDraft.length >= MIN_PIN_LEN,
                ) {
                    Text("Save", maxLines = 1, softWrap = false)
                }
                if (state.hasPin) {
                    TextButton(onClick = actions.onClearPin) {
                        Text("Clear", maxLines = 1, softWrap = false)
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                EncryptionBadge(SecurityLevel.E2EE_VERIFIED)
                Text(
                    stringResource(R.string.security_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(end = BirSpacing.Small),
        )
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun AboutBioDialog(
    currentBio: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by remember(currentBio) { mutableStateOf(currentBio) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("About") },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("Your bio / status") },
                singleLine = true,
            )
        },
        confirmButton = { TextButton(onClick = { onSave(draft) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DefaultThemePickerDialog(
    selectedId: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Default chat theme") },
        text = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                ChatThemePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = preset.name == selectedId,
                        onClick = { onSelect(preset.name) },
                        leadingIcon = {
                            Box(
                                modifier =
                                    Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(preset.previewColor),
                            )
                        },
                        label = { Text(preset.displayName, maxLines = 1, softWrap = false) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StarredMessagesScreen(
    messages: List<Message>,
    onBack: () -> Unit,
    onOpenConversation: (ConversationId) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Starred Messages", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        if (messages.isEmpty()) {
            Column(modifier = Modifier.padding(padding).padding(BirSpacing.Large)) {
                EmptyStateCard(
                    title = "No starred messages",
                    body = "Tap any message inside a chat and choose Star to keep it handy here.",
                )
            }
        } else {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(BirSpacing.Large),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                items(messages, key = { it.id.value }) { msg ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenConversation(msg.conversationId) },
                    ) {
                        Column(
                            modifier = Modifier.padding(BirSpacing.Medium),
                            verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                            ) {
                                ProtocolBadge(msg.protocol)
                                Text(
                                    msg.senderDisplayName,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    formatRelativeTime(msg.timestampMs),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            Text(msg.bodyText, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

private const val GROUP_CARD_RADIUS_DP = 16
private const val MIN_PIN_LEN = 4
private const val CARD_ALPHA = 0.45f
