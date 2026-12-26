package com.birmessenger.feature.inbox

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.birmessenger.core.database.ChatPreferencesStore
import com.birmessenger.core.database.ConversationRepository
import com.birmessenger.core.database.PeopleRepository
import com.birmessenger.core.designsystem.AvatarWithProtocolBadge
import com.birmessenger.core.designsystem.BirLogoMark
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.EncryptionBadge
import com.birmessenger.core.designsystem.IdentityAvatar
import com.birmessenger.core.designsystem.ProtocolBadge
import com.birmessenger.core.designsystem.formatRelativeTime
import com.birmessenger.core.designsystem.protocolIcon
import com.birmessenger.core.designsystem.protocolShortName
import com.birmessenger.core.domain.InboxEntry
import com.birmessenger.core.domain.InboxFilter
import com.birmessenger.core.domain.UnifiedInboxAggregator
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.Group
import com.birmessenger.core.model.GroupId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonAddress
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

data class InboxUiState(
    val entries: List<InboxEntry> = emptyList(),
    val archivedEntries: List<InboxEntry> = emptyList(),
    val archivedCount: Int = 0,
    val drafts: Map<String, String> = emptyMap(),
    val archivedIds: Set<String> = emptySet(),
    val groups: List<Group> = emptyList(),
    val people: List<Person> = emptyList(),
    val filter: InboxFilter = InboxFilter(),
    val ftsHits: List<Message> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class InboxViewModel(
    private val conversationRepository: ConversationRepository,
    private val peopleRepository: PeopleRepository,
    private val chatPreferencesStore: ChatPreferencesStore,
) : ViewModel() {
    private val identityId = MutableStateFlow<IdentityId?>(null)
    private val filter = MutableStateFlow(InboxFilter())
    private val ftsHits = MutableStateFlow<List<Message>>(emptyList())

    val uiState: StateFlow<InboxUiState> =
        identityId
            .flatMapLatest { id ->
                if (id == null) {
                    flowOf(InboxUiState())
                } else {
                    combine(
                        conversationRepository.observeByIdentity(id),
                        peopleRepository.observePeople(id),
                        peopleRepository.observeAllAddresses(),
                        peopleRepository.observeGroups(id),
                        peopleRepository.observeMemberships(),
                    ) { convs, people, addresses, groups, memberships ->
                        InboxSnapshot(convs, people, addresses, groups, memberships)
                    }.combine(filter) { snap, activeFilter ->
                        snap to activeFilter
                    }.combine(
                        combine(
                            chatPreferencesStore.archivedConversationIds,
                            chatPreferencesStore.drafts,
                            ftsHits,
                        ) { arch, drafts, hits -> Triple(arch, drafts, hits) },
                    ) { (snap, activeFilter), (archivedIds, drafts, hits) ->
                        val aggregated =
                            UnifiedInboxAggregator.aggregate(
                                conversations = snap.conversations,
                                people = snap.people,
                                addresses = snap.addresses,
                                personGroups = snap.memberships,
                                filter = activeFilter,
                            )
                        val (archived, active) = aggregated.partition { entry -> entry.isArchivedIn(archivedIds) }
                        InboxUiState(
                            entries = active,
                            archivedEntries = archived,
                            archivedCount = archived.size,
                            drafts = drafts,
                            archivedIds = archivedIds,
                            groups = snap.groups,
                            people = snap.people,
                            filter = activeFilter,
                            ftsHits = hits,
                        )
                    }
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = InboxUiState(),
            )

    fun bindIdentity(id: IdentityId) {
        if (identityId.value != id) {
            identityId.value = id
            ftsHits.value = emptyList()
        }
    }

    fun updateQuery(query: String) {
        filter.value = filter.value.copy(query = query)
        val id = identityId.value ?: return
        viewModelScope.launch {
            ftsHits.value =
                if (query.trim().length >= MIN_FTS_LEN) {
                    runCatching { conversationRepository.searchMessages(id, query) }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
        }
    }

    fun clearFilters() {
        filter.value = InboxFilter(query = filter.value.query)
    }

    fun toggleUnreadOnly() {
        filter.value = filter.value.copy(unreadOnly = !filter.value.unreadOnly, groupsOnly = false)
    }

    fun toggleGroupsOnly() {
        filter.value = filter.value.copy(groupsOnly = !filter.value.groupsOnly, unreadOnly = false)
    }

    fun toggleProtocol(protocol: ProtocolType) {
        val next = if (filter.value.protocol == protocol) null else protocol
        filter.value = filter.value.copy(protocol = next)
    }

    fun toggleGroup(groupId: GroupId) {
        val next = if (filter.value.groupId == groupId) null else groupId
        filter.value = filter.value.copy(groupId = next)
    }

    fun togglePinned(
        conversationId: ConversationId,
        pinned: Boolean,
    ) {
        viewModelScope.launch { conversationRepository.setPinned(conversationId, pinned) }
    }

    fun setMuted(
        convIds: List<ConversationId>,
        durationMs: Long?,
    ) {
        val target = if (durationMs == null || durationMs < 0L) durationMs else System.currentTimeMillis() + durationMs
        viewModelScope.launch {
            convIds.forEach { conversationRepository.setMutedUntil(it, target) }
        }
    }

    fun toggleArchive(
        convIds: List<ConversationId>,
        archive: Boolean,
    ) {
        convIds.forEach { chatPreferencesStore.setArchived(it, archive) }
    }

    fun markRead(convIds: List<ConversationId>) {
        viewModelScope.launch { convIds.forEach { conversationRepository.markConversationRead(it) } }
    }

    fun markUnread(convIds: List<ConversationId>) {
        viewModelScope.launch { convIds.forEach { conversationRepository.markConversationUnread(it) } }
    }

    fun deleteChats(convIds: List<ConversationId>) {
        viewModelScope.launch {
            convIds.forEach { id ->
                chatPreferencesStore.setArchived(id, false)
                chatPreferencesStore.setDraft(id, "")
                conversationRepository.deleteConversation(id)
            }
        }
    }

    fun createPersonFromUnknown(
        conversationId: ConversationId,
        name: String,
    ) {
        viewModelScope.launch { peopleRepository.createPersonFromConversation(conversationId, name) }
    }

    fun linkUnknownToPerson(
        conversationId: ConversationId,
        personId: PersonId,
    ) {
        viewModelScope.launch { peopleRepository.linkConversationToPerson(conversationId, personId) }
    }

    private fun InboxEntry.isArchivedIn(archivedIds: Set<String>): Boolean =
        conversationIds().let { ids -> ids.isNotEmpty() && ids.all { it.value in archivedIds } }

    private data class InboxSnapshot(
        val conversations: List<Conversation>,
        val people: List<Person>,
        val addresses: List<PersonAddress>,
        val groups: List<Group>,
        val memberships: Map<PersonId, Set<GroupId>>,
    )

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val MIN_FTS_LEN = 2
    }
}

val inboxFeatureModule =
    module {
        viewModelOf(::InboxViewModel)
    }

private fun InboxEntry.conversationIds(): List<ConversationId> =
    when (this) {
        is InboxEntry.UnifiedPerson -> conversations.map { it.id }
        is InboxEntry.UnknownDirect -> listOf(conversation.id)
        is InboxEntry.ProtocolRoom -> listOf(conversation.id)
    }

private fun InboxEntry.entryTitle(): String =
    when (this) {
        is InboxEntry.UnifiedPerson -> person.displayName
        is InboxEntry.UnknownDirect -> conversation.title
        is InboxEntry.ProtocolRoom -> conversation.title
    }

private fun InboxEntry.isMuted(): Boolean {
    val now = System.currentTimeMillis()
    val convs =
        when (this) {
            is InboxEntry.UnifiedPerson -> conversations
            is InboxEntry.UnknownDirect -> listOf(conversation)
            is InboxEntry.ProtocolRoom -> listOf(conversation)
        }
    return convs.any { c -> c.mutedUntilMs != null && (c.mutedUntilMs == -1L || c.mutedUntilMs!! > now) }
}

private data class InboxSheetActions(
    val onPin: (InboxEntry) -> Unit,
    val onMute: (InboxEntry, Long?) -> Unit,
    val onArchive: (InboxEntry, Boolean) -> Unit,
    val onMarkRead: (InboxEntry, Boolean) -> Unit,
    val onLink: (InboxEntry.UnknownDirect) -> Unit,
    val onDelete: (InboxEntry) -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun InboxScreen(
    identityId: IdentityId,
    onOpenPerson: (PersonId) -> Unit,
    onOpenConversation: (ConversationId) -> Unit,
    onLoadDemoSandbox: () -> Unit,
    onAddAccount: () -> Unit = {},
    onOpenPeople: () -> Unit = {},
    onOpenStarred: () -> Unit = {},
    viewModel: InboxViewModel = koinViewModel(),
) {
    LaunchedEffect(identityId) { viewModel.bindIdentity(identityId) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var linkingConversation by remember { mutableStateOf<InboxEntry.UnknownDirect?>(null) }
    var actionTarget by remember { mutableStateOf<InboxEntry?>(null) }
    var showingArchived by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(false) }
    var showNewChatSheet by remember { mutableStateOf(false) }

    BackHandler(enabled = showingArchived || searchExpanded) {
        if (searchExpanded) {
            searchExpanded = false
            viewModel.updateQuery("")
        } else {
            showingArchived = false
        }
    }

    val visibleEntries = if (showingArchived) state.archivedEntries else state.entries
    val openEntry: (InboxEntry) -> Unit = { entry ->
        when (entry) {
            is InboxEntry.UnifiedPerson -> onOpenPerson(entry.person.id)
            is InboxEntry.UnknownDirect -> onOpenConversation(entry.conversation.id)
            is InboxEntry.ProtocolRoom -> onOpenConversation(entry.conversation.id)
        }
    }

    Scaffold(
        floatingActionButton = {
            if (!showingArchived) {
                FloatingActionButton(
                    onClick = { showNewChatSheet = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = "New chat")
                }
            }
        },
    ) { fabPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(fabPadding)) {
            if (showingArchived) {
                ArchivedHeaderBar(onBack = { showingArchived = false })
            } else {
                InboxSearchHeader(
                    query = state.filter.query,
                    expanded = searchExpanded,
                    onExpand = { searchExpanded = true },
                    onCollapse = {
                        searchExpanded = false
                        viewModel.updateQuery("")
                    },
                    onQueryChange = viewModel::updateQuery,
                    onOpenStarred = onOpenStarred,
                )
                FilterChipRow(
                    filter = state.filter,
                    groups = state.groups,
                    onClear = viewModel::clearFilters,
                    onToggleUnread = viewModel::toggleUnreadOnly,
                    onToggleGroups = viewModel::toggleGroupsOnly,
                    onToggleGroup = viewModel::toggleGroup,
                    onToggleProtocol = viewModel::toggleProtocol,
                )
            }

            if (visibleEntries.isEmpty() && (showingArchived || state.archivedCount == 0)) {
                val hasActiveFilter =
                    state.filter.query.isNotBlank() ||
                        state.filter.protocol != null ||
                        state.filter.unreadOnly ||
                        state.filter.groupsOnly
                InboxWelcomeEmpty(
                    isArchivedView = showingArchived,
                    hasActiveFilter = hasActiveFilter,
                    onClearFilters = viewModel::clearFilters,
                    onAddAccount = onAddAccount,
                    onLoadDemoSandbox = onLoadDemoSandbox,
                )
            } else {
                InboxListContent(
                    visibleEntries = visibleEntries,
                    showingArchived = showingArchived,
                    state = state,
                    onOpenArchived = { showingArchived = true },
                    onOpenEntry = openEntry,
                    onLongClickEntry = { actionTarget = it },
                    onOpenConversation = onOpenConversation,
                )
            }
        }
    }

    actionTarget?.let { target ->
        val actions =
            InboxSheetActions(
                onPin = { e ->
                    e
                        .conversationIds()
                        .firstOrNull()
                        ?.let { viewModel.togglePinned(it, !e.isPinned) }
                },
                onMute = { e, dur -> viewModel.setMuted(e.conversationIds(), dur) },
                onArchive = { e, arch -> viewModel.toggleArchive(e.conversationIds(), arch) },
                onMarkRead = { e, read ->
                    if (read) viewModel.markRead(e.conversationIds()) else viewModel.markUnread(e.conversationIds())
                },
                onLink = { u -> linkingConversation = u },
                onDelete = { e -> viewModel.deleteChats(e.conversationIds()) },
            )
        ChatActionsBottomSheet(
            entry = target,
            isArchived = showingArchived,
            actions = actions,
            onDismiss = { actionTarget = null },
        )
    }

    if (showNewChatSheet) {
        NewChatBottomSheet(
            people = state.people,
            onDismiss = { showNewChatSheet = false },
            onSelectPerson = { person ->
                showNewChatSheet = false
                onOpenPerson(person.id)
            },
            onConnectAccount = {
                showNewChatSheet = false
                onAddAccount()
            },
            onOpenContacts = {
                showNewChatSheet = false
                onOpenPeople()
            },
        )
    }

    linkingConversation?.let { unknown ->
        LinkUnknownSheet(
            unknown = unknown,
            people = state.people,
            onDismiss = { linkingConversation = null },
            onCreateNew = { name ->
                viewModel.createPersonFromUnknown(unknown.conversation.id, name)
                linkingConversation = null
            },
            onLinkExisting = { personId ->
                viewModel.linkUnknownToPerson(unknown.conversation.id, personId)
                linkingConversation = null
            },
        )
    }
}

@Composable
private fun InboxListContent(
    visibleEntries: List<InboxEntry>,
    showingArchived: Boolean,
    state: InboxUiState,
    onOpenArchived: () -> Unit,
    onOpenEntry: (InboxEntry) -> Unit,
    onLongClickEntry: (InboxEntry) -> Unit,
    onOpenConversation: (ConversationId) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (!showingArchived && state.archivedCount > 0) {
            item(key = "archived-row") {
                ArchivedSummaryRow(count = state.archivedCount, onClick = onOpenArchived)
                HorizontalDivider()
            }
        }
        items(visibleEntries, key = { it.stableKey }) { entry ->
            val draft =
                entry
                    .conversationIds()
                    .firstNotNullOfOrNull { id -> state.drafts[id.value] }
            InboxRow(
                entry = entry,
                draftText = draft,
                onClick = { onOpenEntry(entry) },
                onLongClick = { onLongClickEntry(entry) },
            )
            HorizontalDivider(modifier = Modifier.padding(start = DIVIDER_INSET_DP.dp))
        }
        if (!showingArchived && state.ftsHits.isNotEmpty()) {
            item(key = "fts-header") {
                Text(
                    text = "Message matches (${state.ftsHits.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(BirSpacing.Large),
                )
            }
            items(state.ftsHits, key = { "fts-${it.id.value}" }) { msg ->
                SearchHitRow(msg = msg, onClick = { onOpenConversation(msg.conversationId) })
            }
        }
    }
}

@Composable
private fun ArchivedHeaderBar(onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = BirSpacing.Small, vertical = BirSpacing.Small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
        }
        Text(
            "Archived",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun InboxSearchHeader(
    query: String,
    expanded: Boolean,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    onQueryChange: (String) -> Unit,
    onOpenStarred: () -> Unit,
) {
    if (expanded) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = {
                Text("Search chats or messages", maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            leadingIcon = {
                IconButton(onClick = onCollapse) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Close search")
                }
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                    }
                }
            },
            shape = RoundedCornerShape(SEARCH_PILL_DP.dp),
            singleLine = true,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
        )
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
        ) {
            Surface(
                shape = RoundedCornerShape(SEARCH_PILL_DP.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                onClick = onExpand,
                modifier = Modifier.weight(1f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = BirSpacing.Medium, vertical = BirSpacing.Small),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                ) {
                    Icon(
                        Icons.Outlined.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Search chats or messages",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onOpenStarred) {
                Icon(Icons.Outlined.StarOutline, contentDescription = "Starred messages")
            }
        }
    }
}

@Composable
private fun FilterChipRow(
    filter: InboxFilter,
    groups: List<Group>,
    onClear: () -> Unit,
    onToggleUnread: () -> Unit,
    onToggleGroups: () -> Unit,
    onToggleGroup: (GroupId) -> Unit,
    onToggleProtocol: (ProtocolType) -> Unit,
) {
    val isAll = !filter.unreadOnly && !filter.groupsOnly && filter.protocol == null && filter.groupId == null
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.XSmall),
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
    ) {
        FilterChip(
            selected = isAll,
            onClick = onClear,
            label = { Text("All", maxLines = 1, softWrap = false) },
        )
        FilterChip(
            selected = filter.unreadOnly,
            onClick = onToggleUnread,
            label = { Text("Unread", maxLines = 1, softWrap = false) },
        )
        FilterChip(
            selected = filter.groupsOnly,
            onClick = onToggleGroups,
            label = { Text("Groups", maxLines = 1, softWrap = false) },
        )
        groups.forEach { group ->
            FilterChip(
                selected = filter.groupId == group.id,
                onClick = { onToggleGroup(group.id) },
                label = { Text(group.name, maxLines = 1, softWrap = false) },
            )
        }
        ProtocolType.entries.forEach { protocol ->
            FilterChip(
                selected = filter.protocol == protocol,
                onClick = { onToggleProtocol(protocol) },
                leadingIcon = {
                    Icon(
                        imageVector = protocolIcon(protocol),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = { Text(protocolShortName(protocol), maxLines = 1, softWrap = false) },
            )
        }
    }
}

@Composable
private fun ArchivedSummaryRow(
    count: Int,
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
        Box(
            modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Archive,
                contentDescription = "Archived",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(modifier = Modifier.width(BirSpacing.Medium))
        Text(
            "Archived",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            count.toString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun InboxRow(
    entry: InboxEntry,
    draftText: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val title = entry.entryTitle()
    val rawPreview =
        when (entry) {
            is InboxEntry.UnifiedPerson -> entry.lastMessagePreview
            is InboxEntry.UnknownDirect -> entry.conversation.lastMessagePreview
            is InboxEntry.ProtocolRoom -> entry.conversation.lastMessagePreview
        }
    val security =
        when (entry) {
            is InboxEntry.UnifiedPerson -> entry.highestSecurity
            is InboxEntry.UnknownDirect -> entry.conversation.encryptionLevel
            is InboxEntry.ProtocolRoom -> entry.conversation.encryptionLevel
        }
    val protocols =
        when (entry) {
            is InboxEntry.UnifiedPerson -> entry.protocols
            is InboxEntry.UnknownDirect -> listOf(entry.conversation.protocol)
            is InboxEntry.ProtocolRoom -> listOf(entry.conversation.protocol)
        }
    val primaryProto = protocols.firstOrNull()
    val muted = entry.isMuted()
    val hasUnread = entry.totalUnread > 0

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarWithProtocolBadge(
            displayName = title,
            colorSeed = title.hashCode(),
            protocol = primaryProto,
            size = 48.dp,
        )
        Spacer(modifier = Modifier.width(BirSpacing.Medium))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                if (entry is InboxEntry.ProtocolRoom) {
                    Icon(Icons.Outlined.Group, contentDescription = "Group room", modifier = Modifier.size(16.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                EncryptionBadge(security)
                Text(
                    text = formatRelativeTime(entry.lastMessageAtMs),
                    style = MaterialTheme.typography.labelSmall,
                    color =
                        if (hasUnread) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                val previewText =
                    if (!draftText.isNullOrBlank()) {
                        "Draft: $draftText"
                    } else {
                        rawPreview.ifBlank { "No messages yet" }
                    }
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (!draftText.isNullOrBlank()) {
                            Color(DRAFT_GREEN_ARGB)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (muted) {
                    Icon(
                        Icons.Outlined.NotificationsOff,
                        contentDescription = "Muted",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                }
                if (entry.isPinned) {
                    Icon(
                        Icons.Outlined.PushPin,
                        contentDescription = "Pinned",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                }
                if (hasUnread) {
                    Box(
                        modifier =
                            Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = entry.totalUnread.toString(),
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            if (protocols.size > 1) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                    verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                ) {
                    protocols.take(MAX_MULTI_BADGES).forEach { ProtocolBadge(it) }
                }
            }
        }
    }
}

@Composable
private fun SearchHitRow(
    msg: Message,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
    ) {
        ProtocolBadge(msg.protocol)
        EncryptionBadge(msg.encryptionLevel)
        Text(
            text = "${msg.senderDisplayName}: ${msg.bodyText}",
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InboxWelcomeEmpty(
    isArchivedView: Boolean,
    hasActiveFilter: Boolean,
    onClearFilters: () -> Unit,
    onAddAccount: () -> Unit,
    onLoadDemoSandbox: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(BirSpacing.XLarge),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (isArchivedView) {
            Icon(
                Icons.Outlined.Archive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp),
            )
            Spacer(modifier = Modifier.height(BirSpacing.Medium))
            Text("No archived chats", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Long-press any chat to archive it and keep your inbox tidy.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        } else if (hasActiveFilter) {
            Text("No matching chats", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(BirSpacing.Small))
            OutlinedButton(onClick = onClearFilters) {
                Text("Clear filters", maxLines = 1, softWrap = false)
            }
        } else {
            BirLogoMark(size = 72.dp)
            Spacer(modifier = Modifier.height(BirSpacing.Large))
            Text(
                "Welcome to BirMessenger",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(BirSpacing.Small))
            Text(
                "One private inbox for Matrix, XMPP, IRC, Delta Chat, Email, SIP, SMS & Mumble.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(BirSpacing.Large))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                modifier = Modifier.fillMaxWidth().padding(bottom = BirSpacing.Large),
            ) {
                ProtocolType.entries.forEach { proto ->
                    ProtocolBadge(proto, showName = true)
                }
            }
            Button(onClick = onAddAccount, modifier = Modifier.fillMaxWidth()) {
                Text("Connect an Account", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = onLoadDemoSandbox) {
                Text("Try interactive demo", maxLines = 1, softWrap = false)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatActionsBottomSheet(
    entry: InboxEntry,
    isArchived: Boolean,
    actions: InboxSheetActions,
    onDismiss: () -> Unit,
) {
    val muted = entry.isMuted()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(bottom = BirSpacing.XLarge),
        ) {
            Text(
                text = entry.entryTitle(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
            )
            SheetActionRow(Icons.Outlined.PushPin, if (entry.isPinned) "Unpin chat" else "Pin chat") {
                actions.onPin(entry)
                onDismiss()
            }
            SheetActionRow(Icons.Outlined.NotificationsOff, if (muted) "Unmute notifications" else "Mute for 8 hours") {
                actions.onMute(entry, if (muted) null else EIGHT_HOURS_MS)
                onDismiss()
            }
            SheetActionRow(
                if (isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                if (isArchived) "Unarchive chat" else "Archive chat",
            ) {
                actions.onArchive(entry, !isArchived)
                onDismiss()
            }
            SheetActionRow(
                if (entry.totalUnread > 0) Icons.Outlined.MarkChatRead else Icons.Outlined.MarkChatUnread,
                if (entry.totalUnread > 0) "Mark as read" else "Mark as unread",
            ) {
                actions.onMarkRead(entry, entry.totalUnread > 0)
                onDismiss()
            }
            if (entry is InboxEntry.UnknownDirect) {
                SheetActionRow(Icons.Outlined.PersonAdd, "Link to contact") {
                    actions.onLink(entry)
                    onDismiss()
                }
            }
            SheetActionRow(Icons.Outlined.DeleteOutline, "Delete chat", tint = MaterialTheme.colorScheme.error) {
                actions.onDelete(entry)
                onDismiss()
            }
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.Large),
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Text(label, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewChatBottomSheet(
    people: List<Person>,
    onDismiss: () -> Unit,
    onSelectPerson: (Person) -> Unit,
    onConnectAccount: () -> Unit,
    onOpenContacts: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = BirSpacing.XLarge)) {
            Text(
                "New chat",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
            )
            SheetActionRow(Icons.Outlined.PersonAdd, "Add or browse contacts", onClick = onOpenContacts)
            SheetActionRow(Icons.Outlined.Group, "Connect another protocol", onClick = onConnectAccount)
            if (people.isNotEmpty()) {
                HorizontalDivider(modifier = Modifier.padding(vertical = BirSpacing.Small))
                people.take(MAX_NEW_CHAT_PEOPLE).forEach { person ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSelectPerson(person) }
                                .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(BirSpacing.Medium),
                    ) {
                        IdentityAvatar(person.displayName, person.displayName.hashCode(), size = 36.dp)
                        Text(person.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LinkUnknownSheet(
    unknown: InboxEntry.UnknownDirect,
    people: List<Person>,
    onDismiss: () -> Unit,
    onCreateNew: (String) -> Unit,
    onLinkExisting: (PersonId) -> Unit,
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
        ) {
            Text(
                text = "Organize ${unknown.conversation.title}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            OutlinedButton(onClick = { showCreateDialog = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Create new person", maxLines = 1, softWrap = false)
            }
            if (people.isNotEmpty()) {
                Text("Or add to existing person:", style = MaterialTheme.typography.labelMedium)
                people.forEach { person ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { onLinkExisting(person.id) }
                                .padding(vertical = BirSpacing.Small),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                    ) {
                        IdentityAvatar(person.displayName, person.displayName.hashCode(), size = 32.dp)
                        Text(person.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(modifier = Modifier.padding(bottom = BirSpacing.Large))
        }
    }
    if (showCreateDialog) {
        var name by remember { mutableStateOf(unknown.conversation.title) }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("New person") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Display name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onCreateNew(name)
                        showCreateDialog = false
                    },
                    enabled = name.isNotBlank(),
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            },
        )
    }
}

private const val SEARCH_PILL_DP = 24
private const val DIVIDER_INSET_DP = 76
private const val MAX_MULTI_BADGES = 4
private const val MAX_NEW_CHAT_PEOPLE = 12
private const val EIGHT_HOURS_MS = 8L * 60L * 60L * 1000L
private const val DRAFT_GREEN_ARGB = 0xFF008069
