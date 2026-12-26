package com.birmessenger.core.domain

import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationKind
import com.birmessenger.core.model.GroupId
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonAddress
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel

sealed interface InboxEntry {
    val stableKey: String
    val isPinned: Boolean
    val lastMessageAtMs: Long
    val totalUnread: Int

    data class UnifiedPerson(
        val person: Person,
        val conversations: List<Conversation>,
        val protocols: List<ProtocolType>,
        val highestSecurity: SecurityLevel,
        override val totalUnread: Int,
        override val lastMessageAtMs: Long,
        val lastMessagePreview: String,
        override val isPinned: Boolean,
        val groupIds: Set<GroupId>,
    ) : InboxEntry {
        override val stableKey: String = "person:${person.id.value}"
    }

    data class UnknownDirect(
        val conversation: Conversation,
    ) : InboxEntry {
        override val stableKey: String = "direct:${conversation.id.value}"
        override val isPinned: Boolean = conversation.pinned
        override val lastMessageAtMs: Long = conversation.lastMessageAtMs
        override val totalUnread: Int = conversation.unreadCount
    }

    data class ProtocolRoom(
        val conversation: Conversation,
    ) : InboxEntry {
        override val stableKey: String = "room:${conversation.id.value}"
        override val isPinned: Boolean = conversation.pinned
        override val lastMessageAtMs: Long = conversation.lastMessageAtMs
        override val totalUnread: Int = conversation.unreadCount
    }
}

data class InboxFilter(
    val protocol: ProtocolType? = null,
    val groupId: GroupId? = null,
    val unreadOnly: Boolean = false,
    val query: String = "",
    val groupsOnly: Boolean = false,
)

/**
 * Aggregates protocol-native conversations non-destructively into the unified inbox:
 * - Linked 1:1 DIRECT conversations merge visually under their Person.
 * - Unknown 1:1 DIRECT conversations stay visible for one-tap linking.
 * - Multi-party rooms/channels/groups/spaces NEVER merge across protocols.
 */
object UnifiedInboxAggregator {
    fun aggregate(
        conversations: List<Conversation>,
        people: List<Person>,
        addresses: List<PersonAddress>,
        personGroups: Map<PersonId, Set<GroupId>>,
        filter: InboxFilter = InboxFilter(),
    ): List<InboxEntry> {
        val peopleById = people.associateBy { it.id }
        val addressesByPerson = addresses.groupBy { it.personId }
        val normalizedQuery = filter.query.trim().lowercase()

        val directByPerson = mutableMapOf<PersonId, MutableList<Conversation>>()
        val entries = mutableListOf<InboxEntry>()

        for (conversation in conversations) {
            when {
                conversation.kind != ConversationKind.DIRECT -> {
                    entries += InboxEntry.ProtocolRoom(conversation)
                }
                conversation.linkedPersonId != null && conversation.linkedPersonId in peopleById -> {
                    val pid = conversation.linkedPersonId!!
                    directByPerson.getOrPut(pid) { mutableListOf() }.add(conversation)
                }
                else -> {
                    entries += InboxEntry.UnknownDirect(conversation)
                }
            }
        }

        for ((personId, personConvs) in directByPerson) {
            val person = peopleById.getValue(personId)
            val ordered = personConvs.sortedByDescending { it.lastMessageAtMs }
            val latest = ordered.first()
            val protocolSet =
                (
                    ordered.map { it.protocol } +
                        addressesByPerson[personId].orEmpty().map { it.protocol }
                ).distinct()
            val highestSecurity = ordered.maxBy { it.encryptionLevel.rank }.encryptionLevel
            entries +=
                InboxEntry.UnifiedPerson(
                    person = person,
                    conversations = ordered,
                    protocols = protocolSet,
                    highestSecurity = highestSecurity,
                    totalUnread = ordered.sumOf { it.unreadCount },
                    lastMessageAtMs = latest.lastMessageAtMs,
                    lastMessagePreview = latest.lastMessagePreview,
                    isPinned = person.pinned || ordered.any { it.pinned },
                    groupIds = personGroups[personId].orEmpty(),
                )
        }

        return entries
            .filter { matchesFilter(it, filter, normalizedQuery) }
            .sortedWith(
                compareByDescending<InboxEntry> { it.isPinned }
                    .thenByDescending { it.lastMessageAtMs }
                    .thenBy { it.stableKey },
            )
    }

    private fun matchesFilter(
        entry: InboxEntry,
        filter: InboxFilter,
        query: String,
    ): Boolean {
        if (filter.unreadOnly && entry.totalUnread <= 0) return false
        if (filter.groupsOnly && entry !is InboxEntry.ProtocolRoom) return false
        if (filter.protocol != null) {
            val hasProtocol =
                when (entry) {
                    is InboxEntry.UnifiedPerson -> filter.protocol in entry.protocols
                    is InboxEntry.UnknownDirect -> entry.conversation.protocol == filter.protocol
                    is InboxEntry.ProtocolRoom -> entry.conversation.protocol == filter.protocol
                }
            if (!hasProtocol) return false
        }
        if (filter.groupId != null) {
            if (entry !is InboxEntry.UnifiedPerson || filter.groupId !in entry.groupIds) return false
        }
        if (query.isNotEmpty()) {
            val haystack =
                when (entry) {
                    is InboxEntry.UnifiedPerson -> "${entry.person.displayName} ${entry.lastMessagePreview}"
                    is InboxEntry.UnknownDirect ->
                        "${entry.conversation.title} ${entry.conversation.lastMessagePreview}"
                    is InboxEntry.ProtocolRoom ->
                        "${entry.conversation.title} ${entry.conversation.lastMessagePreview}"
                }.lowercase()
            if (!haystack.contains(query)) return false
        }
        return true
    }
}
