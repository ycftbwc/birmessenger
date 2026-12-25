package com.birmessenger.core.database

import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.ConversationKind
import com.birmessenger.core.model.Group
import com.birmessenger.core.model.GroupId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import org.junit.Assert.assertEquals
import org.junit.Test

class EntityMapperTest {
    @Test
    fun `group priority list round trips through JSON entity column`() {
        val group =
            Group(
                id = GroupId("g1"),
                identityId = IdentityId("i1"),
                name = "Family",
                defaultPriority = listOf(ProtocolType.MATRIX, ProtocolType.XMPP, ProtocolType.SMS),
                sortOrder = 2,
            )
        assertEquals(group, group.toEntity().toDomain())
    }

    @Test
    fun `conversation preserves linked person id and encryption level`() {
        val conv =
            Conversation(
                id = ConversationId("c1"),
                identityId = IdentityId("i1"),
                accountId = AccountId("a1"),
                protocol = ProtocolType.XMPP,
                nativeConversationId = "alice@example.org",
                kind = ConversationKind.DIRECT,
                linkedPersonId = PersonId("p1"),
                title = "Alice",
                encryptionLevel = SecurityLevel.E2EE_VERIFIED,
            )
        assertEquals(conv, conv.toEntity().toDomain())
    }
}
