package com.birmessenger.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.birmessenger.core.database.AccountRepository
import com.birmessenger.core.database.BackupManager
import com.birmessenger.core.database.CallRecordRepository
import com.birmessenger.core.database.ChatPreferencesStore
import com.birmessenger.core.database.ConversationRepository
import com.birmessenger.core.database.DemoSandboxSeeder
import com.birmessenger.core.database.IdentityRepository
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.CallRecord
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.Identity
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.protocol.ActiveCallState
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import com.birmessenger.core.security.AppLockPreferences
import com.birmessenger.core.service.ConnectionCoordinator
import com.birmessenger.core.service.ConnectivitySummary
import com.birmessenger.core.service.UnifiedPushController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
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
    val activeCall: ActiveCallState? = null,
    val callHistory: List<CallRecord> = emptyList(),
    val callableAccounts: List<Account> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val biometricLockEnabled: Boolean = false,
    val flagSecureEnabled: Boolean = false,
    val hasPin: Boolean = false,
    val defaultChatTheme: String = "TEAL",
    val readReceiptsEnabled: Boolean = true,
    val aboutBio: String = "Hey there! I am using BirMessenger.",
    val starredMessages: List<Message> = emptyList(),
    val starredCount: Int = 0,
    val totalUnreadCount: Int = 0,
)

data class AppShellPrefs(
    val appLockPreferences: AppLockPreferences,
    val chatPreferencesStore: ChatPreferencesStore,
)

class AppShellViewModel(
    private val identityRepository: IdentityRepository,
    private val accountRepository: AccountRepository,
    private val conversationRepository: ConversationRepository,
    private val callRecordRepository: CallRecordRepository,
    private val demoSandboxSeeder: DemoSandboxSeeder,
    private val backupManager: BackupManager,
    private val coordinator: ConnectionCoordinator,
    private val unifiedPushController: UnifiedPushController,
    private val prefs: AppShellPrefs,
) : ViewModel() {
    private val appLockPreferences: AppLockPreferences = prefs.appLockPreferences
    private val chatPreferencesStore: ChatPreferencesStore = prefs.chatPreferencesStore
    private val selectedTab = MutableStateFlow(ShellTab.INBOX)
    private val selectedIdentityId = MutableStateFlow<IdentityId?>(null)
    private val pushRefresh = MutableStateFlow(0)
    private val matrixOffline = MutableStateFlow(false)
    private val backupStatus = MutableStateFlow<String?>(null)
    private val starredMessages = MutableStateFlow<List<Message>>(emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val activeIdentityData =
        selectedIdentityId.flatMapLatest { id ->
            if (id == null) {
                flowOf(Triple(emptyList(), emptyList(), emptyList()))
            } else {
                combine(
                    callRecordRepository.observeByIdentity(id),
                    accountRepository.observeByIdentity(id),
                    conversationRepository.observeByIdentity(id),
                ) { calls, accounts, convs ->
                    val callable =
                        accounts.filter {
                            it.protocol in setOf(ProtocolType.SIP, ProtocolType.MATRIX, ProtocolType.XMPP)
                        }
                    Triple(calls, callable, convs)
                }
            }
        }

    private val securityFlow =
        combine(
            appLockPreferences.biometricLockEnabled,
            appLockPreferences.flagSecureEnabled,
            appLockPreferences.hasPin,
        ) { bio, secure, pin -> Triple(bio, secure, pin) }

    private val chatPrefsFlow =
        combine(
            chatPreferencesStore.defaultChatTheme,
            chatPreferencesStore.readReceiptsEnabled,
            chatPreferencesStore.aboutBio,
            chatPreferencesStore.starredMessageIds,
            chatPreferencesStore.archivedConversationIds,
        ) { theme, receipts, bio, starred, archived ->
            ChatPrefsSnapshot(theme, receipts, bio, starred, archived)
        }

    val uiState: StateFlow<AppShellUiState> =
        combine(
            combine(identityRepository.observeAll(), selectedTab, selectedIdentityId) { ids, tab, activeId ->
                Triple(ids, tab, activeId)
            },
            combine(coordinator.summary, coordinator.activeCall) { sum, call -> sum to call },
            combine(pushRefresh, matrixOffline, backupStatus) { _, m, b -> m to b },
            activeIdentityData,
            combine(securityFlow, chatPrefsFlow, starredMessages) { sec, cp, stars ->
                Triple(sec, cp, stars)
            },
        ) { (identities, tab, activeId), (connectivity, activeCall), (simOffline, bakStatus), data, tail ->
            val (sec, cp, stars) = tail
            val resolved =
                identities.firstOrNull { it.id == activeId }
                    ?: identities.firstOrNull { it.isDefault }
                    ?: identities.firstOrNull()
            val unreadTotal =
                data.third
                    .filter { it.id.value !in cp.archivedIds }
                    .sumOf { it.unreadCount }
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
                activeCall = activeCall,
                callHistory = data.first,
                callableAccounts = data.second,
                conversations = data.third,
                biometricLockEnabled = sec.first,
                flagSecureEnabled = sec.second,
                hasPin = sec.third,
                defaultChatTheme = cp.defaultTheme,
                readReceiptsEnabled = cp.readReceipts,
                aboutBio = cp.aboutBio,
                starredMessages = stars,
                starredCount = cp.starredIds.size,
                totalUnreadCount = unreadTotal,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = AppShellUiState(),
        )

    init {
        viewModelScope.launch {
            val defaultIdentity = identityRepository.ensureDefaultIdentity()
            if (selectedIdentityId.value == null) {
                selectedIdentityId.value = defaultIdentity.id
            }
        }
        viewModelScope.launch {
            chatPreferencesStore.starredMessageIds.collect { ids ->
                starredMessages.value = conversationRepository.loadMessagesByIds(ids)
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
            if (selectedIdentityId.value == identityId) selectedIdentityId.value = null
        }
    }

    fun selectUnifiedPushDistributor(distributor: String?) {
        if (distributor == null) {
            unifiedPushController.disable()
        } else {
            unifiedPushController.enableWithDistributor(distributor)
            viewModelScope.launch { coordinator.registerUnifiedPushEndpoint(distributor) }
        }
        pushRefresh.value += 1
    }

    fun setBiometricLock(enabled: Boolean) = appLockPreferences.setBiometricLockEnabled(enabled)

    fun setFlagSecure(enabled: Boolean) = appLockPreferences.setFlagSecureEnabled(enabled)

    fun setDefaultChatTheme(themeId: String) = chatPreferencesStore.setDefaultChatTheme(themeId)

    fun setReadReceiptsEnabled(enabled: Boolean) = chatPreferencesStore.setReadReceiptsEnabled(enabled)

    fun setAboutBio(bio: String) = chatPreferencesStore.setAboutBio(bio)

    fun setPin(pin: String) {
        if (pin.length >= MIN_PIN_LEN) appLockPreferences.setPin(pin)
    }

    fun clearPin() = appLockPreferences.clearPin()

    fun verifyPin(pin: String): Boolean = appLockPreferences.verifyPin(pin)

    fun isLockRequired(): Boolean = appLockPreferences.isLockRequired()

    fun placeCall(
        account: Account,
        target: String,
        withVideo: Boolean,
    ) {
        val active = uiState.value.activeIdentity ?: return
        viewModelScope.launch {
            coordinator.placeCall(active.id, account.id, account.protocol, target, withVideo)
        }
    }

    fun answerCall() {
        viewModelScope.launch { coordinator.answerCall() }
    }

    fun hangupCall() {
        viewModelScope.launch { coordinator.hangupCall() }
    }

    fun callControl(
        actionId: String,
        params: Map<String, String>,
    ) {
        viewModelScope.launch { coordinator.updateActiveCallControl(actionId, params) }
    }

    fun sendSharedText(
        conversation: Conversation,
        sharedText: String,
    ) {
        viewModelScope.launch {
            val session = coordinator.activeSession(conversation.accountId)
            val msg =
                conversationRepository.recordOutgoingMessage(
                    conversationId = conversation.id,
                    senderAddress = "me",
                    senderDisplayName = "You",
                    bodyText = sharedText,
                    securityLevel = conversation.encryptionLevel,
                    status = if (session != null) MessageStatus.SENDING else MessageStatus.SENT,
                ) ?: return@launch
            if (session != null) {
                val res =
                    session.sendMessage(
                        SendRequest(
                            localMessageId = msg.id,
                            conversationId = conversation.id,
                            nativeTarget = conversation.nativeConversationId,
                            bodyText = sharedText,
                            minimumSecurityLevel = conversation.encryptionLevel,
                        ),
                    )
                val status = if (res is SendResult.Sent) MessageStatus.SENT else MessageStatus.FAILED
                conversationRepository.updateMessageStatus(msg.id, status)
            }
        }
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

    private data class ChatPrefsSnapshot(
        val defaultTheme: String,
        val readReceipts: Boolean,
        val aboutBio: String,
        val starredIds: Set<String>,
        val archivedIds: Set<String>,
    )

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val MIN_PIN_LEN = 4
    }
}
