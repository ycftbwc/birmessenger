package com.birmessenger.core.domain

import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.ConversationKind
import com.birmessenger.core.model.GroupId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedInboxAggregatorTest {
    private val identityId = IdentityId("i1")
    private val alice = Person(PersonId("alice"), identityId, "Alice", createdAtMs = 0L, updatedAtMs = 0L)

    @Test
    fun `merges linked direct conversations non-destructively and keeps rooms separate`() {
        val cMx =
            Conversation(
                id = ConversationId("c-mx"),
                identityId = identityId,
                accountId = AccountId("a-mx"),
                protocol = ProtocolType.MATRIX,
                nativeConversationId = "@alice:ex",
                kind = ConversationKind.DIRECT,
                linkedPersonId = alice.id,
                title = "Alice",
                unreadCount = 2,
                lastMessageAtMs = 200L,
                lastMessagePreview = "Matrix msg",
                encryptionLevel = SecurityLevel.E2EE_VERIFIED,
            )
        val cEm =
            Conversation(
                id = ConversationId("c-em"),
                identityId = identityId,
                accountId = AccountId("a-em"),
                protocol = ProtocolType.EMAIL,
                nativeConversationId = "alice@ex",
                kind = ConversationKind.DIRECT,
                linkedPersonId = alice.id,
                title = "Alice",
                unreadCount = 1,
                lastMessageAtMs = 100L,
                lastMessagePreview = "Email msg",
                encryptionLevel = SecurityLevel.TRANSPORT_TLS,
            )
        val room =
            Conversation(
                id = ConversationId("room"),
                identityId = identityId,
                accountId = AccountId("a-irc"),
                protocol = ProtocolType.IRC,
                nativeConversationId = "#chat",
                kind = ConversationKind.CHANNEL,
                linkedPersonId = alice.id,
                title = "#chat",
                lastMessageAtMs = 300L,
                lastMessagePreview = "IRC channel",
                encryptionLevel = SecurityLevel.TRANSPORT_TLS,
            )
        val entries =
            UnifiedInboxAggregator.aggregate(
                conversations = listOf(cMx, cEm, room),
                people = listOf(alice),
                addresses = emptyList(),
                personGroups = mapOf(alice.id to setOf(GroupId("friends"))),
            )
        assertEquals(2, entries.size)
        assertTrue(entries[0] is InboxEntry.ProtocolRoom)
        assertTrue(entries[1] is InboxEntry.UnifiedPerson)
        val unified = entries[1] as InboxEntry.UnifiedPerson
        assertEquals(3, unified.totalUnread)
        assertEquals(listOf(ProtocolType.MATRIX, ProtocolType.EMAIL), unified.protocols)
        assertEquals(SecurityLevel.E2EE_VERIFIED, unified.highestSecurity)

        val filtered =
            UnifiedInboxAggregator.aggregate(
                conversations = listOf(cMx, cEm, room),
                people = listOf(alice),
                addresses = emptyList(),
                personGroups = mapOf(alice.id to setOf(GroupId("friends"))),
                filter = InboxFilter(groupId = GroupId("friends"), unreadOnly = true),
            )
        assertEquals(1, filtered.size)
        assertTrue(filtered.first() is InboxEntry.UnifiedPerson)
    }
}
