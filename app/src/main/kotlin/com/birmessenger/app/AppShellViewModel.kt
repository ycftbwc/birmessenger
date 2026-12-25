package com.birmessenger.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.birmessenger.core.database.AccountRepository
import com.birmessenger.core.database.BackupManager
import com.birmessenger.core.database.DemoSandboxSeeder
import com.birmessenger.core.database.IdentityRepository
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.Identity
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.service.ConnectionCoordinator
import com.birmessenger.core.service.ConnectivitySummary
import com.birmessenger.core.service.UnifiedPushController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ShellTab {
    INBOX,
    PEOPLE,
    CALLS,
    SETTINGS,
}

data class AppShellUiState(
    val loading: Boolean = true,
    val selectedTab: ShellTab = ShellTab.INBOX,
    val identities: List<Identity> = emptyList(),
    val activeIdentity: Identity? = null,
    val connectivity: ConnectivitySummary = ConnectivitySummary(),
    val unifiedPushDistributors: List<String> = emptyList(),
    val activeUnifiedPushDistributor: String? = null,
    val matrixSimulatedOffline: Boolean = false,
    val backupStatus: String? = null,
)

class AppShellViewModel(
    private val identityRepository: IdentityRepository,
    private val accountRepository: AccountRepository,
    private val demoSandboxSeeder: DemoSandboxSeeder,
    private val backupManager: BackupManager,
    private val coordinator: ConnectionCoordinator,
    private val unifiedPushController: UnifiedPushController,
) : ViewModel() {
    private val selectedTab = MutableStateFlow(ShellTab.INBOX)
    private val selectedIdentityId = MutableStateFlow<IdentityId?>(null)
    private val pushRefresh = MutableStateFlow(0)
    private val matrixOffline = MutableStateFlow(false)
    private val backupStatus = MutableStateFlow<String?>(null)

    val uiState: StateFlow<AppShellUiState> =
        combine(
            identityRepository.observeAll(),
            selectedTab,
            selectedIdentityId,
            coordinator.summary,
            combine(pushRefresh, matrixOffline, backupStatus) { _, m, b -> m to b },
        ) { identities, tab, activeId, connectivity, (simOffline, bakStatus) ->
            val resolved =
                identities.firstOrNull { it.id == activeId }
                    ?: identities.firstOrNull { it.isDefault }
                    ?: identities.firstOrNull()
            AppShellUiState(
                loading = identities.isEmpty(),
                selectedTab = tab,
                identities = identities,
                activeIdentity = resolved,
                connectivity = connectivity,
                unifiedPushDistributors = unifiedPushController.availableDistributors(),
                activeUnifiedPushDistributor = unifiedPushController.savedDistributor(),
                matrixSimulatedOffline = simOffline,
                backupStatus = bakStatus,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AppShellUiState(),
        )

    init {
        viewModelScope.launch {
            val defaultIdentity = identityRepository.ensureDefaultIdentity()
            if (selectedIdentityId.value == null) {
                selectedIdentityId.value = defaultIdentity.id
            }
        }
    }

    fun selectTab(tab: ShellTab) {
        selectedTab.value = tab
    }

    fun selectIdentity(identityId: IdentityId) {
        selectedIdentityId.value = identityId
        viewModelScope.launch { identityRepository.setDefault(identityId) }
    }

    fun createIdentity(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val nextColor = uiState.value.identities.size
            val created = identityRepository.create(displayName = name, colorSeed = nextColor, setAsDefault = true)
            selectedIdentityId.value = created.id
        }
    }

    fun renameIdentity(
        identityId: IdentityId,
        newName: String,
    ) {
        if (newName.isBlank()) return
        viewModelScope.launch { identityRepository.rename(identityId, newName) }
    }

    fun deleteIdentity(identityId: IdentityId) {
        if (uiState.value.identities.size <= 1) return
        viewModelScope.launch {
            identityRepository.delete(identityId)
            if (selectedIdentityId.value == identityId) {
                selectedIdentityId.value = null
            }
        }
    }

    fun selectUnifiedPushDistributor(distributor: String?) {
        if (distributor == null) {
            unifiedPushController.disable()
        } else {
            unifiedPushController.enableWithDistributor(distributor)
        }
        pushRefresh.value += 1
    }

    fun loadDemoSandbox() {
        val active = uiState.value.activeIdentity ?: return
        viewModelScope.launch {
            demoSandboxSeeder.seed(active.id)
            selectedTab.value = ShellTab.INBOX
        }
    }

    suspend fun exportBackupBytes(passphrase: String): Result<ByteArray> {
        val chars = passphrase.toCharArray()
        return try {
            runCatching { backupManager.exportEncrypted(chars) }.also { res ->
                backupStatus.value =
                    if (res.isSuccess) {
                        "Exported encrypted .birmbak archive."
                    } else {
                        "Backup export failed: ${res.exceptionOrNull()?.message}"
                    }
            }
        } finally {
            chars.fill('\u0000')
        }
    }

    fun importBackupBytes(
        bytes: ByteArray,
        passphrase: String,
    ) {
        viewModelScope.launch {
            val chars = passphrase.toCharArray()
            try {
                runCatching { backupManager.importEncrypted(bytes, chars) }
                    .onSuccess { summary ->
                        backupStatus.value =
                            "Restored ${summary.identities} identities, " +
                                "${summary.people} people, ${summary.messages} messages."
                    }.onFailure { err ->
                        backupStatus.value = "Restore failed: ${err.message}"
                    }
            } finally {
                chars.fill('\u0000')
            }
        }
    }

    fun toggleDemoMatrixOffline() {
        val active = uiState.value.activeIdentity ?: return
        val nextOffline = !matrixOffline.value
        matrixOffline.value = nextOffline
        val demoMatrixId = AccountId("demo-mx-${active.id.value.take(8)}")
        viewModelScope.launch {
            accountRepository.updateState(
                accountId = demoMatrixId,
                state = if (nextOffline) ConnectionState.OFFLINE.name else ConnectionState.ONLINE.name,
            )
        }
    }
}
