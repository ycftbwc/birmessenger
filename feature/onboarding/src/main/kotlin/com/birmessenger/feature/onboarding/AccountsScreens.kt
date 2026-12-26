package com.birmessenger.feature.onboarding

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.birmessenger.core.common.AppClock
import com.birmessenger.core.common.IdGenerator
import com.birmessenger.core.database.AccountRepository
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.EmptyStateCard
import com.birmessenger.core.designsystem.ProtocolBadge
import com.birmessenger.core.designsystem.ProtocolIconBadge
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.protocol.ConnectTrigger
import com.birmessenger.core.protocol.ProtocolPlugin
import com.birmessenger.core.protocol.ProtocolRegistry
import com.birmessenger.core.security.SecretVault
import com.birmessenger.core.service.ConnectionCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.androidx.compose.koinViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

data class AccountsUiState(
    val accounts: List<Account> = emptyList(),
    val connectionStates: Map<AccountId, ConnectionState> = emptyMap(),
    val plugins: List<ProtocolPlugin> = emptyList(),
    val statusNotice: String? = null,
)

class AccountsViewModel(
    private val accountRepository: AccountRepository,
    private val protocolRegistry: ProtocolRegistry,
    private val secretVault: SecretVault,
    private val coordinator: ConnectionCoordinator,
    private val clock: AppClock,
    private val idGenerator: IdGenerator,
) : ViewModel() {
    private val identityId = MutableStateFlow<IdentityId?>(null)
    private val statusNotice = MutableStateFlow<String?>(null)

    val uiState: StateFlow<AccountsUiState> =
        identityId
            .flatMapLatest { id ->
                if (id == null) {
                    flowOf(AccountsUiState(plugins = protocolRegistry.all()))
                } else {
                    combine(
                        accountRepository.observeByIdentity(id),
                        coordinator.summary,
                        statusNotice,
                    ) { accounts, summary, notice ->
                        AccountsUiState(
                            accounts = accounts,
                            connectionStates = summary.accountStates,
                            plugins = protocolRegistry.all(),
                            statusNotice = notice,
                        )
                    }
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = AccountsUiState(plugins = protocolRegistry.all()),
            )

    fun bind(activeIdentityId: IdentityId) {
        identityId.value = activeIdentityId
    }

    fun toggleEnabled(
        account: Account,
        enabled: Boolean,
    ) {
        viewModelScope.launch {
            accountRepository.upsert(account.copy(enabled = enabled))
            coordinator.start(ConnectTrigger.MANUAL_RETRY)
        }
    }

    fun reconnectAll() {
        coordinator.start(ConnectTrigger.MANUAL_RETRY)
        statusNotice.value = "Reconnecting enabled accounts…"
    }

    fun deleteAccount(account: Account) {
        viewModelScope.launch {
            account.secretRef?.let { secretVault.delete(it) }
            accountRepository.delete(account.id)
            statusNotice.value = "Removed ${account.label}"
        }
    }

    fun createAccount(
        plugin: ProtocolPlugin,
        values: Map<String, String>,
        onDone: () -> Unit,
    ) {
        val activeId = identityId.value ?: return
        val schema = plugin.onboardingSchema()
        val missing = schema.fields.firstOrNull { it.required && values[it.key].isNullOrBlank() }
        if (missing != null) {
            statusNotice.value = "${missing.label} is required"
            return
        }
        viewModelScope.launch {
            val accId = AccountId(idGenerator.nextId())
            val nonSecrets = mutableMapOf<String, String>()
            var primarySecretRef: String? = null
            schema.fields.forEach { field ->
                val raw = values[field.key]?.trim().orEmpty()
                if (raw.isEmpty()) return@forEach
                if (field.isSecret) {
                    val ref = "${plugin.type.name.lowercase()}_${field.key}_${accId.value}"
                    secretVault.put(ref, raw)
                    if (primarySecretRef == null) primarySecretRef = ref
                } else {
                    nonSecrets[field.key] = raw
                }
            }
            val address =
                nonSecrets["jid"]
                    ?: nonSecrets["username"]
                    ?: nonSecrets["email"]
                    ?: nonSecrets["phone"]
                    ?: "${plugin.type.name.lowercase()}_${accId.value.take(SHORT_ID_LEN)}"
            val account =
                Account(
                    id = accId,
                    identityId = activeId,
                    protocol = plugin.type,
                    label = "$address (${plugin.displayName})",
                    address = address,
                    serverHost = nonSecrets["homeserverUrl"] ?: nonSecrets["host"],
                    enabled = true,
                    state = ConnectionState.CONNECTING,
                    secretRef = primarySecretRef,
                    configJson = Json.encodeToString(nonSecrets),
                    createdAtMs = clock.nowMs(),
                )
            accountRepository.upsert(account)
            coordinator.start(ConnectTrigger.MANUAL_RETRY)
            statusNotice.value = "Added ${account.label}"
            onDone()
        }
    }

    companion object {
        private const val SHORT_ID_LEN = 6
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    identityId: IdentityId,
    onBack: () -> Unit,
    onAddAccount: () -> Unit,
    viewModel: AccountsViewModel = koinViewModel(),
) {
    LaunchedEffect(identityId) { viewModel.bind(identityId) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Accounts", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::reconnectAll) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Reconnect")
                    }
                    IconButton(onClick = onAddAccount) {
                        Icon(Icons.Outlined.Add, contentDescription = "Add account")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = BirSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Medium),
        ) {
            state.statusNotice?.let { notice ->
                Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            if (state.accounts.isEmpty()) {
                EmptyStateCard(
                    title = "No accounts yet",
                    body = "Add Matrix, XMPP, or sandbox accounts directly inside this identity.",
                    action = {
                        OutlinedButton(onClick = onAddAccount) {
                            Text("Add account")
                        }
                    },
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(BirSpacing.Small)) {
                    items(state.accounts, key = { it.id.value }) { account ->
                        val connState = state.connectionStates[account.id] ?: account.state
                        Card(modifier = Modifier.fillMaxWidth()) {
                            ListItem(
                                leadingContent = { ProtocolIconBadge(account.protocol, size = 32.dp) },
                                headlineContent = {
                                    Text(
                                        account.label,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                supportingContent = {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        ProtocolBadge(account.protocol)
                                        Text(
                                            connState.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                },
                                trailingContent = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Switch(
                                            checked = account.enabled,
                                            onCheckedChange = { viewModel.toggleEnabled(account, it) },
                                        )
                                        IconButton(onClick = { viewModel.deleteAccount(account) }) {
                                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete account")
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddAccountScreen(
    identityId: IdentityId,
    onBack: () -> Unit,
    viewModel: AccountsViewModel = koinViewModel(),
) {
    LaunchedEffect(identityId) { viewModel.bind(identityId) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var selectedType by remember { mutableStateOf<ProtocolType?>(null) }
    val fieldValues = remember(selectedType) { mutableStateMapOf<String, String>() }

    val activePlugin = state.plugins.firstOrNull { it.type == selectedType }

    BackHandler(enabled = selectedType != null) {
        selectedType = null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        activePlugin?.let { "Add ${it.displayName}" } ?: "Choose Protocol",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (selectedType != null) selectedType = null else onBack()
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(BirSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Medium),
        ) {
            state.statusNotice?.let { notice ->
                Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (activePlugin == null) {
                state.plugins.forEach { plugin ->
                    val schema = plugin.onboardingSchema()
                    Card(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedType = plugin.type
                                    schema.fields.forEach { f ->
                                        if (f.defaultValue.isNotEmpty()) fieldValues[f.key] = f.defaultValue
                                    }
                                },
                    ) {
                        Column(
                            modifier = Modifier.padding(BirSpacing.Large),
                            verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ProtocolIconBadge(plugin.type, size = 32.dp)
                                ProtocolBadge(plugin.type)
                                Text(
                                    schema.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Text(schema.summary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            } else {
                val schema = activePlugin.onboardingSchema()
                Text(schema.summary, style = MaterialTheme.typography.bodyMedium)
                schema.fields.forEach { field ->
                    OutlinedTextField(
                        value = fieldValues[field.key].orEmpty(),
                        onValueChange = { fieldValues[field.key] = it },
                        label = { Text(if (field.required) "${field.label} *" else field.label) },
                        placeholder = { if (field.placeholder.isNotEmpty()) Text(field.placeholder) },
                        singleLine = true,
                        visualTransformation =
                            if (field.isSecret) PasswordVisualTransformation() else VisualTransformation.None,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (schema.supportsOAuthCustomTab) {
                    val hsUrl = fieldValues["homeserverUrl"].orEmpty().trim()
                    OutlinedButton(
                        onClick = {
                            if (hsUrl.startsWith("https://")) {
                                runCatching {
                                    CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(hsUrl))
                                }
                            }
                        },
                        enabled = hsUrl.startsWith("https://"),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.OpenInBrowser, contentDescription = null)
                        Text(
                            text = "Open Homeserver in Custom Tab",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = BirSpacing.Small),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(BirSpacing.Small))
                Button(
                    onClick = {
                        viewModel.createAccount(activePlugin, fieldValues.toMap(), onDone = onBack)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save & Connect")
                }
            }
        }
    }
}

val onboardingFeatureModule =
    module {
        viewModelOf(::AccountsViewModel)
    }
