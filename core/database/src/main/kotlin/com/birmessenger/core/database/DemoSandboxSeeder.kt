package com.birmessenger.core.database

import androidx.room.withTransaction
import com.birmessenger.core.common.AppClock
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.AddressId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.ConversationKind
import com.birmessenger.core.model.FallbackMode
import com.birmessenger.core.model.Group
import com.birmessenger.core.model.GroupId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageDirection
import com.birmessenger.core.model.MessageId
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonAddress
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.model.VerificationState

/**
 * Seeds a deterministic local sandbox inside the active identity so users can test unified
 * person timelines, group priority inheritance, and never-silent-downgrade prompts immediately.
 */
class DemoSandboxSeeder(
    private val database: BirMessengerDatabase,
    private val clock: AppClock,
) {
    suspend fun seed(identityId: IdentityId) {
        val now = clock.nowMs()
        val pfx = identityId.value.take(8)
        database.withTransaction {
            val accMatrix = AccountId("demo-mx-$pfx")
            val accXmpp = AccountId("demo-xm-$pfx")
            val accEmail = AccountId("demo-em-$pfx")
            val accIrc = AccountId("demo-irc-$pfx")
            val accSms = AccountId("demo-sms-$pfx")

            listOf(
                Account(accMatrix, identityId, ProtocolType.MATRIX, "Matrix (Sandbox)", "@me:sandbox.local",
                    state = ConnectionState.ONLINE, createdAtMs = now),
                Account(accXmpp, identityId, ProtocolType.XMPP, "XMPP (Sandbox)", "me@xmpp.sandbox.local",
                    state = ConnectionState.ONLINE, createdAtMs = now),
                Account(accEmail, identityId, ProtocolType.EMAIL, "Email (Sandbox)", "me@sandbox.local",
                    state = ConnectionState.ONLINE, createdAtMs = now),
                Account(accIrc, identityId, ProtocolType.IRC, "IRC / soju (Sandbox)", "me@libera",
                    state = ConnectionState.ONLINE, createdAtMs = now),
                Account(accSms, identityId, ProtocolType.SMS, "SMS (Sandbox)", "+15550100",
                    state = ConnectionState.ONLINE, createdAtMs = now),
            ).forEach { database.accountDao().upsert(it.toEntity()) }

            val grpClose =
                Group(
                    id = GroupId("demo-grp-close-$pfx"),
                    identityId = identityId,
                    name = "Close friends",
                    defaultPriority = listOf(ProtocolType.MATRIX, ProtocolType.XMPP, ProtocolType.SMS),
                    sortOrder = 0,
                )
            val grpWork =
                Group(
                    id = GroupId("demo-grp-work-$pfx"),
                    identityId = identityId,
                    name = "Work",
                    defaultPriority = listOf(ProtocolType.EMAIL, ProtocolType.IRC),
                    sortOrder = 1,
                )
            database.groupDao().upsert(grpClose.toEntity())
            database.groupDao().upsert(grpWork.toEntity())

            val alice =
                Person(
                    id = PersonId("demo-alice-$pfx"),
                    identityId = identityId,
                    displayName = "Alice Vance",
                    notes = "Prefer Matrix E2EE; toggle Matrix offline in Settings to test downgrade guard.",
                    pinned = true,
                    fallbackMode = FallbackMode.AUTO_SAFE_ONLY,
                    createdAtMs = now,
                    updatedAtMs = now,
                )
            val bob =
                Person(
                    id = PersonId("demo-bob-$pfx"),
                    identityId = identityId,
                    displayName = "Bob Chen",
                    fallbackMode = FallbackMode.SUGGEST,
                    createdAtMs = now,
                    updatedAtMs = now,
                )
            database.personDao().upsert(alice.toEntity())
            database.personDao().upsert(bob.toEntity())
            database.groupDao().attachPerson(PersonGroupCrossRefEntity(alice.id.value, grpClose.id.value))
            database.groupDao().attachPerson(PersonGroupCrossRefEntity(bob.id.value, grpWork.id.value))

            listOf(
                PersonAddress(AddressId("demo-a-mx-$pfx"), alice.id, accMatrix, ProtocolType.MATRIX,
                    "@alice:sandbox.local", priorityOrder = 0, verifiedState = VerificationState.VERIFIED),
                PersonAddress(AddressId("demo-a-em-$pfx"), alice.id, accEmail, ProtocolType.EMAIL,
                    "alice@sandbox.local", priorityOrder = 1, verifiedState = VerificationState.UNKNOWN),
                PersonAddress(AddressId("demo-a-sms-$pfx"), alice.id, accSms, ProtocolType.SMS,
                    "+15550199", priorityOrder = 2, verifiedState = VerificationState.UNKNOWN),
                PersonAddress(AddressId("demo-b-irc-$pfx"), bob.id, accIrc, ProtocolType.IRC,
                    "bob@libera", priorityOrder = null),
                PersonAddress(AddressId("demo-b-em-$pfx"), bob.id, accEmail, ProtocolType.EMAIL,
                    "bob@work.sandbox.local", priorityOrder = null),
            ).forEach { database.personDao().upsertAddress(it.toEntity()) }

            val convAliceMx = Conversation(
                id = ConversationId("demo-c-a-mx-$pfx"), identityId = identityId, accountId = accMatrix,
                protocol = ProtocolType.MATRIX, nativeConversationId = "@alice:sandbox.local",
                kind = ConversationKind.DIRECT, linkedPersonId = alice.id, title = "Alice Vance",
                pinned = true, unreadCount = 1, lastMessageAtMs = now - 60_000L,
                lastMessagePreview = "Matrix E2EE thread ready!", encryptionLevel = SecurityLevel.E2EE_VERIFIED,
            )
            val convAliceEm = Conversation(
                id = ConversationId("demo-c-a-em-$pfx"), identityId = identityId, accountId = accEmail,
                protocol = ProtocolType.EMAIL, nativeConversationId = "alice@sandbox.local",
                kind = ConversationKind.DIRECT, linkedPersonId = alice.id, title = "Alice Vance",
                lastMessageAtMs = now - 300_000L,
                lastMessagePreview = "Re: Weekend plans (TLS email)", encryptionLevel = SecurityLevel.TRANSPORT_TLS,
            )
            val convBobIrc = Conversation(
                id = ConversationId("demo-c-b-irc-$pfx"), identityId = identityId, accountId = accIrc,
                protocol = ProtocolType.IRC, nativeConversationId = "bob@libera",
                kind = ConversationKind.DIRECT, linkedPersonId = bob.id, title = "Bob Chen",
                lastMessageAtMs = now - 600_000L,
                lastMessagePreview = "Pushed the IRCv3 spec draft.", encryptionLevel = SecurityLevel.TRANSPORT_TLS,
            )
            val convIrcChan = Conversation(
                id = ConversationId("demo-c-chan-$pfx"), identityId = identityId, accountId = accIrc,
                protocol = ProtocolType.IRC, nativeConversationId = "#birmessenger",
                kind = ConversationKind.CHANNEL, linkedPersonId = null, title = "#birmessenger",
                unreadCount = 2, lastMessageAtMs = now - 120_000L,
                lastMessagePreview = "Multi-party channels never merge across protocols.",
                encryptionLevel = SecurityLevel.TRANSPORT_TLS,
            )
            val convUnknownXm = Conversation(
                id = ConversationId("demo-c-unk-$pfx"), identityId = identityId, accountId = accXmpp,
                protocol = ProtocolType.XMPP, nativeConversationId = "newpeer@xmpp.sandbox.local",
                kind = ConversationKind.DIRECT, linkedPersonId = null, title = "newpeer@xmpp.sandbox.local",
                unreadCount = 1, lastMessageAtMs = now - 180_000L,
                lastMessagePreview = "Hey! Add me to a person or create a new one.",
                encryptionLevel = SecurityLevel.E2EE_UNVERIFIED,
            )
            listOf(convAliceMx, convAliceEm, convBobIrc, convIrcChan, convUnknownXm).forEach {
                database.conversationDao().upsert(it.toEntity())
            }

            listOf(
                Message(MessageId("demo-m1-$pfx"), convAliceEm.id, accEmail, ProtocolType.EMAIL, "m1",
                    MessageDirection.INCOMING, "alice@sandbox.local", "Alice Vance",
                    "Re: Weekend plans (TLS email)", timestampMs = now - 300_000L,
                    status = MessageStatus.DELIVERED, encryptionLevel = SecurityLevel.TRANSPORT_TLS),
                Message(MessageId("demo-m2-$pfx"), convAliceMx.id, accMatrix, ProtocolType.MATRIX, "m2",
                    MessageDirection.INCOMING, "@alice:sandbox.local", "Alice Vance",
                    "Matrix E2EE thread ready!", timestampMs = now - 60_000L,
                    status = MessageStatus.DELIVERED, encryptionLevel = SecurityLevel.E2EE_VERIFIED),
                Message(MessageId("demo-m3-$pfx"), convBobIrc.id, accIrc, ProtocolType.IRC, "m3",
                    MessageDirection.INCOMING, "bob@libera", "Bob Chen",
                    "Pushed the IRCv3 spec draft.", timestampMs = now - 600_000L,
                    status = MessageStatus.DELIVERED, encryptionLevel = SecurityLevel.TRANSPORT_TLS),
                Message(MessageId("demo-m4-$pfx"), convIrcChan.id, accIrc, ProtocolType.IRC, "m4",
                    MessageDirection.INCOMING, "dev@libera", "dev",
                    "Multi-party channels never merge across protocols.", timestampMs = now - 120_000L,
                    status = MessageStatus.DELIVERED, encryptionLevel = SecurityLevel.TRANSPORT_TLS),
                Message(MessageId("demo-m5-$pfx"), convUnknownXm.id, accXmpp, ProtocolType.XMPP, "m5",
                    MessageDirection.INCOMING, "newpeer@xmpp.sandbox.local", "newpeer@xmpp.sandbox.local",
                    "Hey! Add me to a person or create a new one.", timestampMs = now - 180_000L,
                    status = MessageStatus.DELIVERED, encryptionLevel = SecurityLevel.E2EE_UNVERIFIED),
            ).forEach { database.messageDao().upsert(it.toEntity()) }
        }
    }
}
