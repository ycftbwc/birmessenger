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
        val pfx = identityId.value.take(PREFIX_LEN)
        database.withTransaction {
            val accMatrix = AccountId("demo-mx-$pfx")
            val accXmpp = AccountId("demo-xm-$pfx")
            val accEmail = AccountId("demo-em-$pfx")
            val accIrc = AccountId("demo-irc-$pfx")
            val accSms = AccountId("demo-sms-$pfx")

            seedAccounts(identityId, accMatrix, accXmpp, accEmail, accIrc, accSms, now)
            val (grpClose, grpWork) = seedGroups(identityId, pfx)
            val (alice, bob) = seedPeople(identityId, pfx, grpClose, grpWork, now)
            seedAddresses(alice.id, bob.id, accMatrix, accEmail, accSms, accIrc, pfx)
            seedConversationsAndMessages(
                SeedContext(
                    identityId = identityId,
                    aliceId = alice.id,
                    bobId = bob.id,
                    accMatrix = accMatrix,
                    accXmpp = accXmpp,
                    accEmail = accEmail,
                    accIrc = accIrc,
                    pfx = pfx,
                    now = now,
                ),
            )
        }
    }

    private suspend fun seedAccounts(
        identityId: IdentityId,
        accMatrix: AccountId,
        accXmpp: AccountId,
        accEmail: AccountId,
        accIrc: AccountId,
        accSms: AccountId,
        now: Long,
    ) {
        val accounts =
            listOf(
                Account(
                    id = accMatrix,
                    identityId = identityId,
                    protocol = ProtocolType.MATRIX,
                    label = "Matrix (Sandbox)",
                    address = "@me:sandbox.local",
                    state = ConnectionState.ONLINE,
                    createdAtMs = now,
                ),
                Account(
                    id = accXmpp,
                    identityId = identityId,
                    protocol = ProtocolType.XMPP,
                    label = "XMPP (Sandbox)",
                    address = "me@xmpp.sandbox.local",
                    state = ConnectionState.ONLINE,
                    createdAtMs = now,
                ),
                Account(
                    id = accEmail,
                    identityId = identityId,
                    protocol = ProtocolType.EMAIL,
                    label = "Email (Sandbox)",
                    address = "me@sandbox.local",
                    state = ConnectionState.ONLINE,
                    createdAtMs = now,
                ),
                Account(
                    id = accIrc,
                    identityId = identityId,
                    protocol = ProtocolType.IRC,
                    label = "IRC / soju (Sandbox)",
                    address = "me@libera",
                    state = ConnectionState.ONLINE,
                    createdAtMs = now,
                ),
                Account(
                    id = accSms,
                    identityId = identityId,
                    protocol = ProtocolType.SMS,
                    label = "SMS (Sandbox)",
                    address = "+15550100",
                    state = ConnectionState.ONLINE,
                    createdAtMs = now,
                ),
            )
        accounts.forEach { database.accountDao().upsert(it.toEntity()) }
    }

    private suspend fun seedGroups(
        identityId: IdentityId,
        pfx: String,
    ): Pair<Group, Group> {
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
        return grpClose to grpWork
    }

    private suspend fun seedPeople(
        identityId: IdentityId,
        pfx: String,
        grpClose: Group,
        grpWork: Group,
        now: Long,
    ): Pair<Person, Person> {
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
        return alice to bob
    }

    private suspend fun seedAddresses(
        aliceId: PersonId,
        bobId: PersonId,
        accMatrix: AccountId,
        accEmail: AccountId,
        accSms: AccountId,
        accIrc: AccountId,
        pfx: String,
    ) {
        val addresses =
            listOf(
                PersonAddress(
                    id = AddressId("demo-a-mx-$pfx"),
                    personId = aliceId,
                    accountId = accMatrix,
                    protocol = ProtocolType.MATRIX,
                    nativeAddress = "@alice:sandbox.local",
                    priorityOrder = 0,
                    verifiedState = VerificationState.VERIFIED,
                ),
                PersonAddress(
                    id = AddressId("demo-a-em-$pfx"),
                    personId = aliceId,
                    accountId = accEmail,
                    protocol = ProtocolType.EMAIL,
                    nativeAddress = "alice@sandbox.local",
                    priorityOrder = 1,
                ),
                PersonAddress(
                    id = AddressId("demo-a-sms-$pfx"),
                    personId = aliceId,
                    accountId = accSms,
                    protocol = ProtocolType.SMS,
                    nativeAddress = "+15550199",
                    priorityOrder = 2,
                ),
                PersonAddress(
                    id = AddressId("demo-b-irc-$pfx"),
                    personId = bobId,
                    accountId = accIrc,
                    protocol = ProtocolType.IRC,
                    nativeAddress = "bob@libera",
                ),
                PersonAddress(
                    id = AddressId("demo-b-em-$pfx"),
                    personId = bobId,
                    accountId = accEmail,
                    protocol = ProtocolType.EMAIL,
                    nativeAddress = "bob@work.sandbox.local",
                ),
            )
        addresses.forEach { database.personDao().upsertAddress(it.toEntity()) }
    }

    private data class SeedContext(
        val identityId: IdentityId,
        val aliceId: PersonId,
        val bobId: PersonId,
        val accMatrix: AccountId,
        val accXmpp: AccountId,
        val accEmail: AccountId,
        val accIrc: AccountId,
        val pfx: String,
        val now: Long,
    )

    private suspend fun seedConversationsAndMessages(ctx: SeedContext) {
        val identityId = ctx.identityId
        val aliceId = ctx.aliceId
        val bobId = ctx.bobId
        val accMatrix = ctx.accMatrix
        val accXmpp = ctx.accXmpp
        val accEmail = ctx.accEmail
        val accIrc = ctx.accIrc
        val pfx = ctx.pfx
        val now = ctx.now
        val convAliceMx =
            Conversation(
                id = ConversationId("demo-c-a-mx-$pfx"),
                identityId = identityId,
                accountId = accMatrix,
                protocol = ProtocolType.MATRIX,
                nativeConversationId = "@alice:sandbox.local",
                kind = ConversationKind.DIRECT,
                linkedPersonId = aliceId,
                title = "Alice Vance",
                pinned = true,
                unreadCount = 1,
                lastMessageAtMs = now - ONE_MIN_MS,
                lastMessagePreview = "Matrix E2EE thread ready!",
                encryptionLevel = SecurityLevel.E2EE_VERIFIED,
            )
        val convAliceEm =
            Conversation(
                id = ConversationId("demo-c-a-em-$pfx"),
                identityId = identityId,
                accountId = accEmail,
                protocol = ProtocolType.EMAIL,
                nativeConversationId = "alice@sandbox.local",
                kind = ConversationKind.DIRECT,
                linkedPersonId = aliceId,
                title = "Alice Vance",
                lastMessageAtMs = now - FIVE_MIN_MS,
                lastMessagePreview = "Re: Weekend plans (TLS email)",
                encryptionLevel = SecurityLevel.TRANSPORT_TLS,
            )
        val convBobIrc =
            Conversation(
                id = ConversationId("demo-c-b-irc-$pfx"),
                identityId = identityId,
                accountId = accIrc,
                protocol = ProtocolType.IRC,
                nativeConversationId = "bob@libera",
                kind = ConversationKind.DIRECT,
                linkedPersonId = bobId,
                title = "Bob Chen",
                lastMessageAtMs = now - TEN_MIN_MS,
                lastMessagePreview = "Pushed the IRCv3 spec draft.",
                encryptionLevel = SecurityLevel.TRANSPORT_TLS,
            )
        val convIrcChan =
            Conversation(
                id = ConversationId("demo-c-chan-$pfx"),
                identityId = identityId,
                accountId = accIrc,
                protocol = ProtocolType.IRC,
                nativeConversationId = "#birmessenger",
                kind = ConversationKind.CHANNEL,
                title = "#birmessenger",
                unreadCount = 2,
                lastMessageAtMs = now - TWO_MIN_MS,
                lastMessagePreview = "Multi-party channels never merge across protocols.",
                encryptionLevel = SecurityLevel.TRANSPORT_TLS,
            )
        val convUnknownXm =
            Conversation(
                id = ConversationId("demo-c-unk-$pfx"),
                identityId = identityId,
                accountId = accXmpp,
                protocol = ProtocolType.XMPP,
                nativeConversationId = "newpeer@xmpp.sandbox.local",
                kind = ConversationKind.DIRECT,
                title = "newpeer@xmpp.sandbox.local",
                unreadCount = 1,
                lastMessageAtMs = now - THREE_MIN_MS,
                lastMessagePreview = "Hey! Add me to a person or create a new one.",
                encryptionLevel = SecurityLevel.E2EE_UNVERIFIED,
            )
        listOf(convAliceMx, convAliceEm, convBobIrc, convIrcChan, convUnknownXm).forEach {
            database.conversationDao().upsert(it.toEntity())
        }

        val messages =
            listOf(
                Message(
                    id = MessageId("demo-m1-$pfx"),
                    conversationId = convAliceEm.id,
                    accountId = accEmail,
                    protocol = ProtocolType.EMAIL,
                    nativeMessageId = "m1",
                    direction = MessageDirection.INCOMING,
                    senderAddress = "alice@sandbox.local",
                    senderDisplayName = "Alice Vance",
                    bodyText = "Re: Weekend plans (TLS email)",
                    timestampMs = now - FIVE_MIN_MS,
                    status = MessageStatus.DELIVERED,
                    encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                ),
                Message(
                    id = MessageId("demo-m2-$pfx"),
                    conversationId = convAliceMx.id,
                    accountId = accMatrix,
                    protocol = ProtocolType.MATRIX,
                    nativeMessageId = "m2",
                    direction = MessageDirection.INCOMING,
                    senderAddress = "@alice:sandbox.local",
                    senderDisplayName = "Alice Vance",
                    bodyText = "Matrix E2EE thread ready!",
                    timestampMs = now - ONE_MIN_MS,
                    status = MessageStatus.DELIVERED,
                    encryptionLevel = SecurityLevel.E2EE_VERIFIED,
                ),
                Message(
                    id = MessageId("demo-m3-$pfx"),
                    conversationId = convBobIrc.id,
                    accountId = accIrc,
                    protocol = ProtocolType.IRC,
                    nativeMessageId = "m3",
                    direction = MessageDirection.INCOMING,
                    senderAddress = "bob@libera",
                    senderDisplayName = "Bob Chen",
                    bodyText = "Pushed the IRCv3 spec draft.",
                    timestampMs = now - TEN_MIN_MS,
                    status = MessageStatus.DELIVERED,
                    encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                ),
                Message(
                    id = MessageId("demo-m4-$pfx"),
                    conversationId = convIrcChan.id,
                    accountId = accIrc,
                    protocol = ProtocolType.IRC,
                    nativeMessageId = "m4",
                    direction = MessageDirection.INCOMING,
                    senderAddress = "dev@libera",
                    senderDisplayName = "dev",
                    bodyText = "Multi-party channels never merge across protocols.",
                    timestampMs = now - TWO_MIN_MS,
                    status = MessageStatus.DELIVERED,
                    encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                ),
                Message(
                    id = MessageId("demo-m5-$pfx"),
                    conversationId = convUnknownXm.id,
                    accountId = accXmpp,
                    protocol = ProtocolType.XMPP,
                    nativeMessageId = "m5",
                    direction = MessageDirection.INCOMING,
                    senderAddress = "newpeer@xmpp.sandbox.local",
                    senderDisplayName = "newpeer@xmpp.sandbox.local",
                    bodyText = "Hey! Add me to a person or create a new one.",
                    timestampMs = now - THREE_MIN_MS,
                    status = MessageStatus.DELIVERED,
                    encryptionLevel = SecurityLevel.E2EE_UNVERIFIED,
                ),
            )
        messages.forEach { database.messageDao().upsert(it.toEntity()) }
    }

    companion object {
        private const val PREFIX_LEN = 8
        private const val ONE_MIN_MS = 60_000L
        private const val TWO_MIN_MS = 120_000L
        private const val THREE_MIN_MS = 180_000L
        private const val FIVE_MIN_MS = 300_000L
        private const val TEN_MIN_MS = 600_000L
    }
}
