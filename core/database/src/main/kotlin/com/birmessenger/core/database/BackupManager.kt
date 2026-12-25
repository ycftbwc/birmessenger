package com.birmessenger.core.database

import androidx.room.withTransaction
import com.birmessenger.core.common.AppClock
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.Attachment
import com.birmessenger.core.model.CallRecord
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.Group
import com.birmessenger.core.model.Identity
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonAddress
import com.birmessenger.core.model.Reaction
import com.birmessenger.core.security.Argon2Config
import com.birmessenger.core.security.BackupCrypto
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class BackupPayload(
    val version: Int = 1,
    val exportedAtMs: Long,
    val identities: List<Identity> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val groups: List<Group> = emptyList(),
    val people: List<Person> = emptyList(),
    val addresses: List<PersonAddress> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val messages: List<Message> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    val reactions: List<Reaction> = emptyList(),
    val callRecords: List<CallRecord> = emptyList(),
)

data class BackupSummary(
    val identities: Int,
    val accounts: Int,
    val people: Int,
    val messages: Int,
)

/**
 * Exports and restores encrypted `.birmbak` archives (Argon2id + AES-256-GCM via [BackupCrypto]).
 * Secrets/tokens stored in Android Keystore are intentionally excluded from portable archives.
 */
class BackupManager(
    private val database: BirMessengerDatabase,
    private val clock: AppClock,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun exportEncrypted(
        passphrase: CharArray,
        config: Argon2Config = Argon2Config(),
    ): ByteArray {
        val payload =
            database.withTransaction {
                BackupPayload(
                    exportedAtMs = clock.nowMs(),
                    identities = database.identityDao().listAll().map { it.toDomain() },
                    accounts = database.accountDao().listAll().map { it.toDomain() },
                    groups = database.groupDao().listAll().map { it.toDomain() },
                    people = database.personDao().listAll().map { it.toDomain() },
                    addresses = database.personDao().listAllAddresses().map { it.toDomain() },
                    conversations = database.conversationDao().listAll().map { it.toDomain() },
                    messages = database.messageDao().listAll().map { it.toDomain() },
                    attachments = database.attachmentDao().listAll().map { it.toDomain() },
                    reactions = database.reactionDao().listAll().map { it.toDomain() },
                    callRecords = database.callRecordDao().listAll().map { it.toDomain() },
                )
            }
        val plaintext = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        return BackupCrypto.encrypt(plaintext, passphrase, config)
    }

    suspend fun importEncrypted(
        archive: ByteArray,
        passphrase: CharArray,
    ): BackupSummary {
        val plaintext = BackupCrypto.decrypt(archive, passphrase)
        val payload = json.decodeFromString<BackupPayload>(String(plaintext, Charsets.UTF_8))
        database.withTransaction {
            payload.identities.forEach { database.identityDao().upsert(it.toEntity()) }
            payload.accounts.forEach { database.accountDao().upsert(it.toEntity()) }
            payload.groups.forEach { database.groupDao().upsert(it.toEntity()) }
            payload.people.forEach { database.personDao().upsert(it.toEntity()) }
            payload.addresses.forEach { database.personDao().upsertAddress(it.toEntity()) }
            payload.conversations.forEach { database.conversationDao().upsert(it.toEntity()) }
            payload.messages.forEach { database.messageDao().upsert(it.toEntity()) }
            payload.attachments.forEach { database.attachmentDao().upsert(it.toEntity()) }
            payload.reactions.forEach { database.reactionDao().upsert(it.toEntity()) }
            payload.callRecords.forEach { database.callRecordDao().upsert(it.toEntity()) }
        }
        return BackupSummary(
            identities = payload.identities.size,
            accounts = payload.accounts.size,
            people = payload.people.size,
            messages = payload.messages.size,
        )
    }
}
