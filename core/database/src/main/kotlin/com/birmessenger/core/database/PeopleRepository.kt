package com.birmessenger.core.database

import androidx.room.withTransaction
import com.birmessenger.core.common.AppClock
import com.birmessenger.core.common.IdGenerator
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.AddressId
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.FallbackMode
import com.birmessenger.core.model.Group
import com.birmessenger.core.model.GroupId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonAddress
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.VerificationState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class PeopleRepository(
    private val database: BirMessengerDatabase,
    private val personDao: PersonDao,
    private val groupDao: GroupDao,
    private val conversationDao: ConversationDao,
    private val clock: AppClock,
    private val idGenerator: IdGenerator,
) {
    fun observePeople(identityId: IdentityId): Flow<List<Person>> =
        personDao.observeByIdentity(identityId.value).map { rows -> rows.map { it.toDomain() } }

    fun observeGroups(identityId: IdentityId): Flow<List<Group>> =
        groupDao.observeByIdentity(identityId.value).map { rows -> rows.map { it.toDomain() } }

    fun observeAddressesForPerson(personId: PersonId): Flow<List<PersonAddress>> =
        personDao.observeAddressesForPerson(personId.value).map { rows -> rows.map { it.toDomain() } }

    fun observeAllAddresses(): Flow<List<PersonAddress>> =
        personDao.observeAllAddresses().map { rows -> rows.map { it.toDomain() } }

    fun observeMemberships(): Flow<Map<PersonId, Set<GroupId>>> =
        groupDao.observeAllMemberships().map { rows ->
            rows
                .groupBy { PersonId(it.personId) }
                .mapValues { (_, refs) -> refs.map { GroupId(it.groupId) }.toSet() }
        }

    suspend fun getPerson(personId: PersonId): Person? = personDao.getById(personId.value)?.toDomain()

    suspend fun createPerson(
        identityId: IdentityId,
        displayName: String,
        notes: String = "",
        fallbackMode: FallbackMode = FallbackMode.SUGGEST,
    ): Person {
        val now = clock.nowMs()
        val person =
            Person(
                id = PersonId(idGenerator.nextId()),
                identityId = identityId,
                displayName = displayName.trim().ifEmpty { "Unnamed" },
                notes = notes,
                fallbackMode = fallbackMode,
                createdAtMs = now,
                updatedAtMs = now,
            )
        personDao.upsert(person.toEntity())
        return person
    }

    suspend fun updatePerson(person: Person) {
        personDao.upsert(person.copy(updatedAtMs = clock.nowMs()).toEntity())
    }

    suspend fun deletePerson(personId: PersonId) {
        // Conversation.linkedPersonId uses SET_NULL so protocol history is never lost.
        personDao.deleteById(personId.value)
    }

    suspend fun addAddress(
        personId: PersonId,
        accountId: AccountId,
        protocol: ProtocolType,
        nativeAddress: String,
        displayLabel: String? = null,
        priorityOrder: Int? = null,
        verifiedState: VerificationState = VerificationState.UNKNOWN,
    ): PersonAddress {
        val address =
            PersonAddress(
                id = AddressId(idGenerator.nextId()),
                personId = personId,
                accountId = accountId,
                protocol = protocol,
                nativeAddress = nativeAddress.trim(),
                displayLabel = displayLabel,
                priorityOrder = priorityOrder,
                verifiedState = verifiedState,
                lastSeenAtMs = clock.nowMs(),
            )
        personDao.upsertAddress(address.toEntity())
        return address
    }

    suspend fun removeAddress(addressId: AddressId) {
        personDao.deleteAddressById(addressId.value)
    }

    suspend fun reorderAddresses(
        personId: PersonId,
        orderedIds: List<AddressId>,
    ) {
        database.withTransaction {
            val idRank = orderedIds.withIndex().associate { (idx, id) -> id.value to idx }
            val rows = personDao.listAddressesForPerson(personId.value)
            rows.forEach { row ->
                val newOrder = idRank[row.id]
                if (newOrder != null) {
                    personDao.upsertAddress(row.copy(priorityOrder = newOrder))
                }
            }
        }
    }

    suspend fun createGroup(
        identityId: IdentityId,
        name: String,
        defaultPriority: List<ProtocolType>,
        sortOrder: Int = 0,
    ): Group {
        val group =
            Group(
                id = GroupId(idGenerator.nextId()),
                identityId = identityId,
                name = name.trim(),
                defaultPriority = defaultPriority,
                sortOrder = sortOrder,
            )
        groupDao.upsert(group.toEntity())
        return group
    }

    suspend fun updateGroupPriority(
        group: Group,
        newPriority: List<ProtocolType>,
    ) {
        groupDao.upsert(group.copy(defaultPriority = newPriority).toEntity())
    }

    suspend fun deleteGroup(groupId: GroupId) {
        groupDao.deleteById(groupId.value)
    }

    suspend fun setMembership(
        personId: PersonId,
        groupId: GroupId,
        member: Boolean,
    ) {
        if (member) {
            groupDao.attachPerson(PersonGroupCrossRefEntity(personId.value, groupId.value))
        } else {
            groupDao.detachPerson(personId.value, groupId.value)
        }
    }

    suspend fun createPersonFromConversation(
        conversationId: ConversationId,
        displayName: String,
    ): Person? =
        database.withTransaction {
            val conv = conversationDao.getById(conversationId.value) ?: return@withTransaction null
            val person =
                createPerson(
                    identityId = IdentityId(conv.identityId),
                    displayName = displayName.ifBlank { conv.title },
                )
            addAddress(
                personId = person.id,
                accountId = AccountId(conv.accountId),
                protocol = ProtocolType.valueOf(conv.protocol),
                nativeAddress = conv.nativeConversationId,
                priorityOrder = 0,
            )
            conversationDao.linkToPerson(conv.id, person.id.value)
            person
        }

    suspend fun linkConversationToPerson(
        conversationId: ConversationId,
        personId: PersonId,
    ) {
        database.withTransaction {
            val conv = conversationDao.getById(conversationId.value) ?: return@withTransaction
            conversationDao.linkToPerson(conv.id, personId.value)
            addAddress(
                personId = personId,
                accountId = AccountId(conv.accountId),
                protocol = ProtocolType.valueOf(conv.protocol),
                nativeAddress = conv.nativeConversationId,
            )
        }
    }

    suspend fun mergePeople(
        sourcePersonId: PersonId,
        targetPersonId: PersonId,
    ) {
        if (sourcePersonId == targetPersonId) return
        database.withTransaction {
            personDao.reassignAddresses(sourcePersonId.value, targetPersonId.value)
            conversationDao.reassignPersonLinks(sourcePersonId.value, targetPersonId.value)
            personDao.deleteById(sourcePersonId.value)
        }
    }

    suspend fun splitAddressToNewPerson(
        address: PersonAddress,
        newDisplayName: String,
    ): Person =
        database.withTransaction {
            val source = personDao.getById(address.personId.value)
            val identityId = IdentityId(source?.identityId ?: error("Source person missing"))
            val newPerson =
                createPerson(
                    identityId = identityId,
                    displayName = newDisplayName.ifBlank { address.nativeAddress },
                )
            personDao.moveAddressToPerson(address.id.value, newPerson.id.value)
            val db = database.openHelper.writableDatabase
            db.execSQL(
                "UPDATE conversations SET linkedPersonId = ? " +
                    "WHERE accountId = ? AND nativeConversationId = ?",
                arrayOf(newPerson.id.value, address.accountId.value, address.nativeAddress),
            )
            newPerson
        }
}
