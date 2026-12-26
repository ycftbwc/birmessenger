package com.birmessenger.feature.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Merge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.birmessenger.core.database.AccountRepository
import com.birmessenger.core.database.PeopleRepository
import com.birmessenger.core.designsystem.AvatarWithProtocolBadge
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.designsystem.EmptyStateCard
import com.birmessenger.core.designsystem.ProtocolBadge
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.AddressId
import com.birmessenger.core.model.FallbackMode
import com.birmessenger.core.model.Group
import com.birmessenger.core.model.GroupId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonAddress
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

data class ContactsUiState(
    val people: List<Person> = emptyList(),
    val groups: List<Group> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val addresses: List<PersonAddress> = emptyList(),
    val memberships: Map<PersonId, Set<GroupId>> = emptyMap(),
)

class PeopleViewModel(
    private val peopleRepository: PeopleRepository,
    private val accountRepository: AccountRepository,
) : ViewModel() {
    private val identityId = MutableStateFlow<IdentityId?>(null)

    val uiState: StateFlow<ContactsUiState> =
        identityId
            .flatMapLatest { id ->
                if (id == null) {
                    flowOf(ContactsUiState())
                } else {
                    combine(
                        peopleRepository.observePeople(id),
                        peopleRepository.observeGroups(id),
                        accountRepository.observeByIdentity(id),
                        peopleRepository.observeAllAddresses(),
                        peopleRepository.observeMemberships(),
                    ) { people, groups, accounts, addresses, memberships ->
                        ContactsUiState(people, groups, accounts, addresses, memberships)
                    }
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = ContactsUiState(),
            )

    fun bindIdentity(id: IdentityId) {
        if (identityId.value != id) identityId.value = id
    }

    fun createPerson(
        name: String,
        notes: String = "",
    ) {
        val id = identityId.value ?: return
        if (name.isBlank()) return
        viewModelScope.launch { peopleRepository.createPerson(id, name, notes) }
    }

    fun createGroup(
        name: String,
        priority: List<ProtocolType>,
    ) {
        val id = identityId.value ?: return
        if (name.isBlank()) return
        viewModelScope.launch { peopleRepository.createGroup(id, name, priority, uiState.value.groups.size) }
    }

    fun updateFallbackMode(
        person: Person,
        mode: FallbackMode,
    ) {
        viewModelScope.launch { peopleRepository.updatePerson(person.copy(fallbackMode = mode)) }
    }

    fun toggleMembership(
        personId: PersonId,
        groupId: GroupId,
        currentlyMember: Boolean,
    ) {
        viewModelScope.launch { peopleRepository.setMembership(personId, groupId, !currentlyMember) }
    }

    fun addAddress(
        personId: PersonId,
        accountId: AccountId,
        protocol: ProtocolType,
        nativeAddress: String,
        currentCount: Int,
    ) {
        if (nativeAddress.isBlank()) return
        viewModelScope.launch {
            peopleRepository.addAddress(
                personId = personId,
                accountId = accountId,
                protocol = protocol,
                nativeAddress = nativeAddress,
                priorityOrder = currentCount,
            )
        }
    }

    fun removeAddress(addressId: AddressId) {
        viewModelScope.launch { peopleRepository.removeAddress(addressId) }
    }

    fun moveAddress(
        personId: PersonId,
        current: List<PersonAddress>,
        fromIndex: Int,
        toIndex: Int,
    ) {
        if (toIndex !in current.indices) return
        val reordered = current.toMutableList()
        val item = reordered.removeAt(fromIndex)
        reordered.add(toIndex, item)
        viewModelScope.launch { peopleRepository.reorderAddresses(personId, reordered.map { it.id }) }
    }

    fun mergeInto(
        sourceId: PersonId,
        targetId: PersonId,
    ) {
        viewModelScope.launch { peopleRepository.mergePeople(sourceId, targetId) }
    }

    fun splitAddress(
        address: PersonAddress,
        newName: String,
    ) {
        viewModelScope.launch { peopleRepository.splitAddressToNewPerson(address, newName) }
    }

    fun importLocalAndroidContacts(context: Context) {
        val id = identityId.value ?: return
        viewModelScope.launch {
            val names = mutableListOf<String>()
            context.contentResolver
                .query(
                    ContactsContract.Contacts.CONTENT_URI,
                    arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                    null,
                    null,
                    "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} ASC",
                )?.use { cursor ->
                    while (cursor.moveToNext() && names.size < MAX_IMPORTED_CONTACTS) {
                        val name = cursor.getString(0)?.trim()
                        if (!name.isNullOrEmpty()) names += name
                    }
                }
            val existing =
                uiState.value.people
                    .map { it.displayName.lowercase() }
                    .toSet()
            names
                .distinct()
                .filter { it.lowercase() !in existing }
                .forEach {
                    peopleRepository.createPerson(id, it, notes = "Imported locally from Android Contacts")
                }
        }
    }

    companion object {
        private const val MAX_IMPORTED_CONTACTS = 50
    }
}

val contactsFeatureModule =
    module {
        viewModelOf(::PeopleViewModel)
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PeopleScreen(
    identityId: IdentityId,
    onOpenPersonDetail: (PersonId) -> Unit,
    viewModel: PeopleViewModel = koinViewModel(),
) {
    LaunchedEffect(identityId) { viewModel.bindIdentity(identityId) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showAddPerson by remember { mutableStateOf(false) }
    var showAddGroup by remember { mutableStateOf(false) }

    val contactsPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) viewModel.importLocalAndroidContacts(context)
        }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddPerson = true }) {
                Icon(Icons.Outlined.Add, contentDescription = "Add person")
            }
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Small),
                horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            ) {
                OutlinedButton(onClick = { showAddGroup = true }) {
                    Text("+ Group", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = {
                        val granted =
                            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
                                PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            viewModel.importLocalAndroidContacts(context)
                        } else {
                            contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                        }
                    },
                ) {
                    Icon(Icons.Outlined.Contacts, contentDescription = null)
                    Spacer(modifier = Modifier.width(BirSpacing.XSmall))
                    Text("Import contacts", maxLines = 1, softWrap = false)
                }
                state.groups.forEach { group ->
                    FilterChip(
                        selected = false,
                        onClick = {},
                        label = {
                            val prio = group.defaultPriority.joinToString("→") { it.badgeCode }
                            Text(
                                if (prio.isEmpty()) group.name else "${group.name} ($prio)",
                                maxLines = 1,
                                softWrap = false,
                            )
                        },
                    )
                }
            }

            if (state.people.isEmpty()) {
                Column(modifier = Modifier.padding(BirSpacing.Large)) {
                    EmptyStateCard(
                        title = "No people yet",
                        body = "Add a contact or import locally from Android Contacts, then rank protocols per person.",
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(state.people, key = { it.id.value }) { person ->
                        val addrs = state.addresses.filter { it.personId == person.id }
                        val sortedAddrs = addrs.sortedBy { it.priorityOrder ?: Int.MAX_VALUE }
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenPersonDetail(person.id) }
                                    .padding(horizontal = BirSpacing.Large, vertical = BirSpacing.Medium),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AvatarWithProtocolBadge(
                                displayName = person.displayName,
                                colorSeed = person.displayName.hashCode(),
                                protocol = sortedAddrs.firstOrNull()?.protocol,
                                size = 44.dp,
                            )
                            Spacer(modifier = Modifier.width(BirSpacing.Medium))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    person.displayName,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                                    verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                                ) {
                                    sortedAddrs
                                        .take(5)
                                        .forEach { ProtocolBadge(it.protocol) }
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    if (showAddPerson) {
        SimpleNameDialog(
            title = "Add person",
            label = "Name",
            onDismiss = { showAddPerson = false },
            onConfirm = {
                viewModel.createPerson(it)
                showAddPerson = false
            },
        )
    }

    if (showAddGroup) {
        SimpleNameDialog(
            title = "New group",
            label = "Group name (defaults to Matrix → XMPP → SMS)",
            onDismiss = { showAddGroup = false },
            onConfirm = {
                viewModel.createGroup(it, listOf(ProtocolType.MATRIX, ProtocolType.XMPP, ProtocolType.SMS))
                showAddGroup = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PersonDetailScreen(
    identityId: IdentityId,
    personId: PersonId,
    onBack: () -> Unit,
    onOpenChat: (PersonId) -> Unit,
    viewModel: PeopleViewModel = koinViewModel(),
) {
    LaunchedEffect(identityId) { viewModel.bindIdentity(identityId) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val person = state.people.firstOrNull { it.id == personId }
    val addresses =
        state.addresses
            .filter { it.personId == personId }
            .sortedWith(compareBy({ it.priorityOrder ?: Int.MAX_VALUE }, { it.protocol.ordinal }))
    var showAddAddress by remember { mutableStateOf(false) }
    var showMergeDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(person?.displayName ?: "Contact", maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (state.people.size > 1 && person != null) {
                        IconButton(onClick = { showMergeDialog = true }) {
                            Icon(Icons.Outlined.Merge, contentDescription = "Merge person")
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (person == null) {
            Column(modifier = Modifier.padding(padding).padding(BirSpacing.Large)) {
                Text("Person not found.")
            }
            return@Scaffold
        }
        val personGroups = state.memberships[person.id].orEmpty()

        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding()
                    .padding(BirSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Medium),
        ) {
            item {
                PersonDetailHeader(
                    person = person,
                    addresses = addresses,
                    canMerge = state.people.size > 1,
                    onOpenChat = { onOpenChat(person.id) },
                    onAddAddress = { showAddAddress = true },
                    onMerge = { showMergeDialog = true },
                )
            }

            item {
                Text("Fallback mode", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                    verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                ) {
                    FallbackMode.entries.forEach { mode ->
                        FilterChip(
                            selected = person.fallbackMode == mode,
                            onClick = { viewModel.updateFallbackMode(person, mode) },
                            label = {
                                Text(
                                    when (mode) {
                                        FallbackMode.AUTO_SAFE_ONLY -> "Auto (safe)"
                                        FallbackMode.SUGGEST -> "Suggest"
                                        FallbackMode.DISABLED -> "Disabled"
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
                }
            }

            item {
                Text("Groups", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
                ) {
                    state.groups.forEach { group ->
                        val member = group.id in personGroups
                        FilterChip(
                            selected = member,
                            onClick = { viewModel.toggleMembership(person.id, group.id, member) },
                            label = { Text(group.name) },
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Protocol priority (top = default)",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showAddAddress = true }) {
                        Text("+ Add", maxLines = 1, softWrap = false)
                    }
                }
            }

            itemsIndexed(addresses, key = { _, item -> item.id.value }) { index, addr ->
                PriorityAddressCard(
                    index = index,
                    addr = addr,
                    total = addresses.size,
                    onMove = { toIndex -> viewModel.moveAddress(person.id, addresses, index, toIndex) },
                    onSplit = { viewModel.splitAddress(addr, addr.nativeAddress) },
                    onRemove = { viewModel.removeAddress(addr.id) },
                )
            }
        }
    }

    if (showAddAddress && person != null) {
        AddAddressDialog(
            accounts = state.accounts,
            onDismiss = { showAddAddress = false },
            onConfirm = { acc, proto, value ->
                viewModel.addAddress(person.id, acc.id, proto, value, addresses.size)
                showAddAddress = false
            },
        )
    }

    if (showMergeDialog && person != null) {
        MergePersonDialog(
            person = person,
            candidates = state.people.filter { it.id != person.id },
            onDismiss = { showMergeDialog = false },
            onMergeInto = { targetId ->
                viewModel.mergeInto(person.id, targetId)
                showMergeDialog = false
                onBack()
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonDetailHeader(
    person: Person,
    addresses: List<PersonAddress>,
    canMerge: Boolean,
    onOpenChat: () -> Unit,
    onAddAddress: () -> Unit,
    onMerge: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(BirSpacing.Small),
    ) {
        AvatarWithProtocolBadge(
            displayName = person.displayName,
            colorSeed = person.displayName.hashCode(),
            protocol = addresses.firstOrNull()?.protocol,
            size = 80.dp,
        )
        Text(
            person.displayName,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${addresses.size} linked protocol${if (addresses.size == 1) "" else "s"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        ) {
            Button(onClick = onOpenChat) {
                Text("Message", maxLines = 1, softWrap = false)
            }
            OutlinedButton(onClick = onAddAddress) {
                Text("Add protocol", maxLines = 1, softWrap = false)
            }
            if (canMerge) {
                OutlinedButton(onClick = onMerge) {
                    Text("Merge", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun PriorityAddressCard(
    index: Int,
    addr: PersonAddress,
    total: Int,
    onMove: (Int) -> Unit,
    onSplit: () -> Unit,
    onRemove: () -> Unit,
) {
    var dragOffsetY by remember(addr.id) { mutableFloatStateOf(0f) }
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .pointerInput(total, index) {
                    detectDragGesturesAfterLongPress(
                        onDragEnd = { dragOffsetY = 0f },
                        onDragCancel = { dragOffsetY = 0f },
                    ) { change, dragAmount ->
                        change.consume()
                        dragOffsetY += dragAmount.y
                        if (dragOffsetY > DRAG_REORDER_THRESHOLD_PX && index < total - 1) {
                            onMove(index + 1)
                            dragOffsetY = 0f
                        } else if (dragOffsetY < -DRAG_REORDER_THRESHOLD_PX && index > 0) {
                            onMove(index - 1)
                            dragOffsetY = 0f
                        }
                    }
                },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(BirSpacing.Medium)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.DragHandle, contentDescription = "Drag to reorder")
                Spacer(modifier = Modifier.width(BirSpacing.XSmall))
                Text("#${index + 1}", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                Spacer(modifier = Modifier.width(BirSpacing.Small))
                ProtocolBadge(addr.protocol)
                Spacer(modifier = Modifier.width(BirSpacing.Small))
                Text(
                    addr.nativeAddress,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                IconButton(onClick = { onMove(index - 1) }, enabled = index > 0) {
                    Icon(Icons.Outlined.ArrowUpward, contentDescription = "Move up")
                }
                IconButton(onClick = { onMove(index + 1) }, enabled = index < total - 1) {
                    Icon(Icons.Outlined.ArrowDownward, contentDescription = "Move down")
                }
                IconButton(onClick = onSplit, enabled = total > 1) {
                    Icon(Icons.Outlined.CallSplit, contentDescription = "Split to new person")
                }
                IconButton(onClick = onRemove) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove address")
                }
            }
        }
    }
}

@Composable
private fun MergePersonDialog(
    person: Person,
    candidates: List<Person>,
    onDismiss: () -> Unit,
    onMergeInto: (PersonId) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Merge ${person.displayName} into…") },
        text = {
            Column {
                candidates.forEach { target ->
                    TextButton(onClick = { onMergeInto(target.id) }, modifier = Modifier.fillMaxWidth()) {
                        Text(target.displayName)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private const val DRAG_REORDER_THRESHOLD_PX = 72f

@Composable
private fun SimpleNameDialog(
    title: String,
    label: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = value.isNotBlank()) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun AddAddressDialog(
    accounts: List<Account>,
    onDismiss: () -> Unit,
    onConfirm: (Account, ProtocolType, String) -> Unit,
) {
    var selectedAccount by remember { mutableStateOf(accounts.firstOrNull()) }
    var nativeAddress by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add protocol address") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(BirSpacing.Small)) {
                if (accounts.isEmpty()) {
                    Text("No accounts configured in this identity yet. Load the demo sandbox in Settings first.")
                } else {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
                    ) {
                        accounts.forEach { acc ->
                            FilterChip(
                                selected = selectedAccount?.id == acc.id,
                                onClick = { selectedAccount = acc },
                                label = { Text(acc.protocol.badgeCode) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = nativeAddress,
                        onValueChange = { nativeAddress = it },
                        label = { Text("Native address (JID, MXID, email, phone...)") },
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = {
            val acc = selectedAccount
            TextButton(
                onClick = { if (acc != null) onConfirm(acc, acc.protocol, nativeAddress) },
                enabled = acc != null && nativeAddress.isNotBlank(),
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
