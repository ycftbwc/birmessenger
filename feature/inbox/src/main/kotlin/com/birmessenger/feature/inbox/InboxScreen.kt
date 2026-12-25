package com.birmessenger.feature.inbox

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.birmessenger.core.database.ConversationRepository
import com.birmessenger.core.database.PeopleRepository
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.EmptyStateCard
import com.birmessenger.core.designsystem.EncryptionBadge
import com.birmessenger.core.designsystem.IdentityAvatar
import com.birmessenger.core.designsystem.ProtocolBadge
import com.birmessenger.core.domain.InboxEntry
import com.birmessenger.core.domain.InboxFilter
import com.birmessenger.core.domain.UnifiedInboxAggregator
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.Group
import com.birmessenger.core.model.GroupId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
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
    val groups: List<Group> = emptyList(),
    val people: List<Person> = emptyList(),
    val filter: InboxFilter = InboxFilter(),
    val ftsHits: List<Message> = emptyList(),
)

class InboxViewModel(
    private val conversationRepository: ConversationRepository,
    private val peopleRepository: PeopleRepository,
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
                        val aggregated =
                            UnifiedInboxAggregator.aggregate(
                                conversations = snap.conversations,
                                people = snap.people,
                                addresses = snap.addresses,
                                personGroups = snap.memberships,
                                filter = activeFilter,
                            )
                        InboxUiState(
                            entries = aggregated,
                            groups = snap.groups,
                            people = snap.people,
                            filter = activeFilter,
                        )
                    }.combine(ftsHits) { state, hits -> state.copy(ftsHits = hits) }
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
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
                if (query.trim().length >= 2) {
                    runCatching { conversationRepository.searchMessages(id, query) }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
        }
    }

    fun toggleUnreadOnly() {
        filter.value = filter.value.copy(unreadOnly = !filter.value.unreadOnly)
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

    private data class InboxSnapshot(
        val conversations: List<com.birmessenger.core.model.Conversation>,
        val people: List<Person>,
        val addresses: List<com.birmessenger.core.model.PersonAddress>,
        val groups: List<Group>,
        val memberships: Map<PersonId, Set<GroupId>>,
    )
}

val inboxFeatureModule =
    module {
        viewModelOf(::InboxViewModel)
    }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun InboxScreen(
    identityId: IdentityId,
    onOpenPerson: (PersonId) -> Unit,
    onOpenConversation: (ConversationId) -> Unit,
    onLoadDemoSandbox: () -> Unit,
    onAddAccount: () -> Unit = {},
    viewModel: InboxViewModel = koinViewModel(),
) {
    LaunchedEffect(identityId) { viewModel.bindIdentity(identityId) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var linkingConversation by remember { mutableStateOf<InboxEntry.UnknownDirect?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = state.filter.query,
            onValueChange = viewModel::updateQuery,
            placeholder = {
                Text(
                    "Search people, channels, or messages",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            singleLine = true,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
        )

        FilterChipRow(
            filter = state.filter,
            groups = state.groups,
            onToggleUnread = viewModel::toggleUnreadOnly,
            onToggleGroup = viewModel::toggleGroup,
            onToggleProtocol = viewModel::toggleProtocol,
        )

        if (state.entries.isEmpty()) {
            Column(modifier = Modifier.padding(BirSpacing.Large)) {
                EmptyStateCard(
                    title = "No conversations match",
                    body = "Load the local M2 sandbox to explore unified person timelines and downgrade guards.",
                    action = {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                            verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                        ) {
                            OutlinedButton(onClick = onAddAccount) {
                                Text(
                                    "Add account",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(onClick = onLoadDemoSandbox) {
                                Text(
                                    "Load demo sandbox",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(state.entries, key = { it.stableKey }) { entry ->
                    InboxRow(
                        entry = entry,
                        onClick = {
                            when (entry) {
                                is InboxEntry.UnifiedPerson -> onOpenPerson(entry.person.id)
                                is InboxEntry.UnknownDirect -> onOpenConversation(entry.conversation.id)
                                is InboxEntry.ProtocolRoom -> onOpenConversation(entry.conversation.id)
                            }
                        },
                        onLinkClick = {
                            if (entry is InboxEntry.UnknownDirect) linkingConversation = entry
                        },
                        onPinClick = {
                            when (entry) {
                                is InboxEntry.UnknownDirect ->
                                    viewModel.togglePinned(entry.conversation.id, !entry.isPinned)
                                is InboxEntry.ProtocolRoom ->
                                    viewModel.togglePinned(entry.conversation.id, !entry.isPinned)
                                is InboxEntry.UnifiedPerson -> Unit
                            }
                        },
                    )
                    HorizontalDivider()
                }
                if (state.ftsHits.isNotEmpty()) {
                    item(key = "fts-header") {
                        Text(
                            text = "Message matches (${state.ftsHits.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(BirSpacing.Large),
                        )
                    }
                    items(state.ftsHits, key = { "fts-${it.id.value}" }) { msg ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenConversation(msg.conversationId) }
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
                            )
                        }
                    }
                }
            }
        }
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
private fun FilterChipRow(
    filter: InboxFilter,
    groups: List<Group>,
    onToggleUnread: () -> Unit,
    onToggleGroup: (GroupId) -> Unit,
    onToggleProtocol: (ProtocolType) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.XSmall),
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
    ) {
        FilterChip(
            selected = filter.unreadOnly,
            onClick = onToggleUnread,
            label = { Text("Unread", maxLines = 1, softWrap = false) },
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
                label = { Text(protocol.badgeCode, maxLines = 1, softWrap = false) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InboxRow(
    entry: InboxEntry,
    onClick: () -> Unit,
    onLinkClick: () -> Unit,
    onPinClick: () -> Unit,
) {
    val title =
        when (entry) {
            is InboxEntry.UnifiedPerson -> entry.person.displayName
            is InboxEntry.UnknownDirect -> entry.conversation.title
            is InboxEntry.ProtocolRoom -> entry.conversation.title
        }
    val preview =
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

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IdentityAvatar(
            displayName = title,
            colorSeed = title.hashCode(),
            size = 44.dp,
        )
        Spacer(modifier = Modifier.width(BirSpacing.Medium))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                if (entry is InboxEntry.ProtocolRoom) {
                    Icon(Icons.Outlined.Group, contentDescription = "Group room", modifier = Modifier.size(16.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (entry.totalUnread > 0) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                EncryptionBadge(security)
                if (entry.isPinned) {
                    Icon(Icons.Outlined.PushPin, contentDescription = "Pinned", modifier = Modifier.size(14.dp))
                }
            }
            Text(
                text = preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            ) {
                protocols.take(4).forEach { ProtocolBadge(it) }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            if (entry.totalUnread > 0) {
                Badge { Text(entry.totalUnread.toString(), maxLines = 1, softWrap = false) }
            }
            when (entry) {
                is InboxEntry.UnknownDirect -> {
                    IconButton(onClick = onLinkClick) {
                        Icon(Icons.Outlined.PersonAdd, contentDescription = "Link to person")
                    }
                }
                is InboxEntry.ProtocolRoom -> {
                    IconButton(onClick = onPinClick) {
                        Icon(Icons.Outlined.PushPin, contentDescription = "Toggle pin")
                    }
                }
                is InboxEntry.UnifiedPerson -> Unit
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
                Text("Create new person")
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
