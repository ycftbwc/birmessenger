package com.birmessenger.core.database

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class UnifiedMessageRow(
    @Embedded val message: MessageEntity,
    val conversationTitle: String,
    val linkedPersonId: String?,
)

@Dao
interface IdentityDao {
    @Query("SELECT * FROM identities ORDER BY isDefault DESC, createdAtMs ASC")
    fun observeAll(): Flow<List<IdentityEntity>>

    @Query("SELECT * FROM identities ORDER BY isDefault DESC, createdAtMs ASC")
    suspend fun listAll(): List<IdentityEntity>

    @Query("SELECT * FROM identities WHERE id = :id")
    suspend fun getById(id: String): IdentityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: IdentityEntity)

    @Update
    suspend fun update(entity: IdentityEntity)

    @Query("DELETE FROM identities WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE identities SET isDefault = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun setDefault(id: String)
}

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE identityId = :identityId ORDER BY createdAtMs ASC")
    fun observeByIdentity(identityId: String): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE enabled = 1 ORDER BY createdAtMs ASC")
    fun observeEnabled(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY createdAtMs ASC")
    suspend fun listAll(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: String): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AccountEntity)

    @Query("UPDATE accounts SET state = :state WHERE id = :accountId")
    suspend fun updateState(
        accountId: String,
        state: String,
    )

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface GroupDao {
    @Query("SELECT * FROM groups WHERE identityId = :identityId ORDER BY sortOrder ASC, name ASC")
    fun observeByIdentity(identityId: String): Flow<List<GroupEntity>>

    @Query("SELECT * FROM groups ORDER BY sortOrder ASC, name ASC")
    suspend fun listAll(): List<GroupEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: GroupEntity)

    @Query("DELETE FROM groups WHERE id = :id")
    suspend fun deleteById(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun attachPerson(ref: PersonGroupCrossRefEntity)

    @Query("DELETE FROM person_groups WHERE personId = :personId AND groupId = :groupId")
    suspend fun detachPerson(
        personId: String,
        groupId: String,
    )

    @Query("SELECT * FROM person_groups")
    fun observeAllMemberships(): Flow<List<PersonGroupCrossRefEntity>>
}

@Dao
interface PersonDao {
    @Query("SELECT * FROM people WHERE identityId = :identityId ORDER BY pinned DESC, displayName ASC")
    fun observeByIdentity(identityId: String): Flow<List<PersonEntity>>

    @Query("SELECT * FROM people ORDER BY pinned DESC, displayName ASC")
    suspend fun listAll(): List<PersonEntity>

    @Query("SELECT * FROM people WHERE id = :id")
    suspend fun getById(id: String): PersonEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PersonEntity)

    @Query("DELETE FROM people WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query(
        "SELECT * FROM person_addresses WHERE personId = :personId " +
            "ORDER BY priorityOrder IS NULL, priorityOrder ASC",
    )
    fun observeAddressesForPerson(personId: String): Flow<List<PersonAddressEntity>>

    @Query(
        "SELECT * FROM person_addresses WHERE personId = :personId " +
            "ORDER BY priorityOrder IS NULL, priorityOrder ASC",
    )
    suspend fun listAddressesForPerson(personId: String): List<PersonAddressEntity>

    @Query("SELECT * FROM person_addresses")
    fun observeAllAddresses(): Flow<List<PersonAddressEntity>>

    @Query("SELECT * FROM person_addresses")
    suspend fun listAllAddresses(): List<PersonAddressEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAddress(entity: PersonAddressEntity)

    @Query("DELETE FROM person_addresses WHERE id = :id")
    suspend fun deleteAddressById(id: String)

    @Query("UPDATE person_addresses SET personId = :targetPersonId WHERE personId = :sourcePersonId")
    suspend fun reassignAddresses(
        sourcePersonId: String,
        targetPersonId: String,
    )

    @Query("UPDATE person_addresses SET personId = :targetPersonId WHERE id = :addressId")
    suspend fun moveAddressToPerson(
        addressId: String,
        targetPersonId: String,
    )
}

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE identityId = :identityId ORDER BY pinned DESC, lastMessageAtMs DESC")
    fun observeByIdentity(identityId: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations ORDER BY pinned DESC, lastMessageAtMs DESC")
    suspend fun listAll(): List<ConversationEntity>

    @Query(
        "SELECT * FROM conversations WHERE identityId = :identityId AND linkedPersonId = :personId " +
            "ORDER BY lastMessageAtMs DESC",
    )
    fun observeForPerson(
        identityId: String,
        personId: String,
    ): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun getById(id: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ConversationEntity)

    @Query("UPDATE conversations SET linkedPersonId = :personId WHERE id = :conversationId")
    suspend fun linkToPerson(
        conversationId: String,
        personId: String?,
    )

    @Query("UPDATE conversations SET linkedPersonId = :targetPersonId WHERE linkedPersonId = :sourcePersonId")
    suspend fun reassignPersonLinks(
        sourcePersonId: String,
        targetPersonId: String,
    )

    @Query("UPDATE conversations SET pinned = :pinned WHERE id = :conversationId")
    suspend fun setPinned(
        conversationId: String,
        pinned: Boolean,
    )

    @Query("UPDATE conversations SET unreadCount = 0 WHERE id = :conversationId")
    suspend fun clearUnread(conversationId: String)

    @Query("UPDATE conversations SET unreadCount = 1 WHERE id = :conversationId AND unreadCount = 0")
    suspend fun markUnread(conversationId: String)

    @Query("DELETE FROM conversations WHERE id = :conversationId")
    suspend fun deleteById(conversationId: String)

    @Query("UPDATE conversations SET mutedUntilMs = :mutedUntilMs WHERE id = :conversationId")
    suspend fun setMutedUntil(
        conversationId: String,
        mutedUntilMs: Long?,
    )

    @Query(
        "SELECT m.*, c.title AS conversationTitle, c.linkedPersonId AS linkedPersonId " +
            "FROM messages m INNER JOIN conversations c ON c.id = m.conversationId " +
            "WHERE c.identityId = :identityId AND c.linkedPersonId = :personId " +
            "ORDER BY m.timestampMs ASC, m.id ASC",
    )
    fun observeUnifiedTimelineForPerson(
        identityId: String,
        personId: String,
    ): Flow<List<UnifiedMessageRow>>
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestampMs ASC, id ASC")
    fun observeByConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages ORDER BY timestampMs ASC, id ASC")
    suspend fun listAll(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id IN (:ids) ORDER BY timestampMs DESC")
    suspend fun listByIds(ids: List<String>): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MessageEntity)

    @Query("UPDATE messages SET status = :status, errorCode = :errorCode WHERE id = :messageId")
    suspend fun updateStatus(
        messageId: String,
        status: String,
        errorCode: String? = null,
    )

    @Query("UPDATE messages SET bodyText = :bodyText, isEdited = 1 WHERE id = :messageId")
    suspend fun updateBodyEdited(
        messageId: String,
        bodyText: String,
    )

    @Query("UPDATE messages SET bodyText = '', isRetracted = 1 WHERE id = :messageId")
    suspend fun markRetracted(messageId: String)

    @Query(
        "SELECT m.* FROM messages m " +
            "INNER JOIN messages_fts fts ON m.rowid = fts.rowid " +
            "INNER JOIN conversations c ON c.id = m.conversationId " +
            "WHERE c.identityId = :identityId AND messages_fts MATCH :ftsQuery " +
            "ORDER BY m.timestampMs DESC LIMIT :limit",
    )
    suspend fun searchMessages(
        identityId: String,
        ftsQuery: String,
        limit: Int = 50,
    ): List<MessageEntity>
}

@Dao
interface OutboxDao {
    @Query("SELECT * FROM pending_outbox WHERE nextAttemptAtMs <= :nowMs ORDER BY nextAttemptAtMs ASC")
    suspend fun dueItems(nowMs: Long): List<PendingOutboxEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(item: PendingOutboxEntity)

    @Query("DELETE FROM pending_outbox WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface CallRecordDao {
    @Query("SELECT * FROM call_records WHERE identityId = :identityId ORDER BY startedAtMs DESC")
    fun observeByIdentity(identityId: String): Flow<List<CallRecordEntity>>

    @Query("SELECT * FROM call_records ORDER BY startedAtMs DESC")
    suspend fun listAll(): List<CallRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CallRecordEntity)
}

@Dao
interface ReactionDao {
    @Query(
        "SELECT r.* FROM reactions r INNER JOIN messages m ON m.id = r.messageId " +
            "WHERE m.conversationId = :conversationId ORDER BY r.timestampMs ASC",
    )
    fun observeByConversation(conversationId: String): Flow<List<ReactionEntity>>

    @Query("SELECT * FROM reactions ORDER BY timestampMs ASC")
    suspend fun listAll(): List<ReactionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ReactionEntity)

    @Query("DELETE FROM reactions WHERE messageId = :messageId AND senderAddress = :senderAddress AND emoji = :emoji")
    suspend fun delete(
        messageId: String,
        senderAddress: String,
        emoji: String,
    )
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM attachments WHERE messageId = :messageId")
    fun observeByMessage(messageId: String): Flow<List<AttachmentEntity>>

    @Query(
        "SELECT a.* FROM attachments a INNER JOIN messages m ON m.id = a.messageId " +
            "WHERE m.conversationId = :conversationId",
    )
    fun observeByConversation(conversationId: String): Flow<List<AttachmentEntity>>

    @Query("SELECT * FROM attachments")
    suspend fun listAll(): List<AttachmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AttachmentEntity)
}
