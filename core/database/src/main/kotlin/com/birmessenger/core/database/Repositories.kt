package com.birmessenger.core.database

import com.birmessenger.core.common.AppClock
import com.birmessenger.core.common.IdGenerator
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.CallRecord
import com.birmessenger.core.model.Identity
import com.birmessenger.core.model.IdentityId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class IdentityRepository(
    private val identityDao: IdentityDao,
    private val clock: AppClock,
    private val idGenerator: IdGenerator,
) {
    fun observeAll(): Flow<List<Identity>> = identityDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    suspend fun ensureDefaultIdentity(defaultName: String = "Personal"): Identity {
        val existing = identityDao.listAll()
        if (existing.isNotEmpty()) {
            return existing.first().toDomain()
        }
        val created =
            Identity(
                id = IdentityId(idGenerator.nextId()),
                displayName = defaultName,
                colorSeed = 0,
                isDefault = true,
                createdAtMs = clock.nowMs(),
            )
        identityDao.upsert(created.toEntity())
        return created
    }

    suspend fun create(
        displayName: String,
        colorSeed: Int,
        setAsDefault: Boolean = false,
    ): Identity {
        val trimmed = displayName.trim()
        require(trimmed.isNotEmpty()) { "Identity name cannot be blank" }
        val identity =
            Identity(
                id = IdentityId(idGenerator.nextId()),
                displayName = trimmed,
                colorSeed = colorSeed,
                isDefault = setAsDefault,
                createdAtMs = clock.nowMs(),
            )
        identityDao.upsert(identity.toEntity())
        if (setAsDefault) {
            identityDao.setDefault(identity.id.value)
        }
        return identity
    }

    suspend fun rename(
        identityId: IdentityId,
        newName: String,
    ) {
        val trimmed = newName.trim()
        require(trimmed.isNotEmpty()) { "Identity name cannot be blank" }
        val existing = identityDao.getById(identityId.value) ?: return
        identityDao.update(existing.copy(displayName = trimmed))
    }

    suspend fun setDefault(identityId: IdentityId) {
        identityDao.setDefault(identityId.value)
    }

    suspend fun delete(identityId: IdentityId) {
        val all = identityDao.listAll()
        require(all.size > 1) { "At least one identity must remain" }
        identityDao.deleteById(identityId.value)
        val remaining = identityDao.listAll()
        if (remaining.none { it.isDefault } && remaining.isNotEmpty()) {
            identityDao.setDefault(remaining.first().id)
        }
    }
}

class AccountRepository(
    private val accountDao: AccountDao,
) {
    fun observeByIdentity(identityId: IdentityId): Flow<List<Account>> =
        accountDao.observeByIdentity(identityId.value).map { rows -> rows.map { it.toDomain() } }

    fun observeEnabled(): Flow<List<Account>> = accountDao.observeEnabled().map { rows -> rows.map { it.toDomain() } }

    suspend fun upsert(account: Account) {
        accountDao.upsert(account.toEntity())
    }

    suspend fun updateState(
        accountId: AccountId,
        state: String,
    ) {
        accountDao.updateState(accountId.value, state)
    }

    suspend fun delete(accountId: AccountId) {
        accountDao.deleteById(accountId.value)
    }
}

class CallRecordRepository(
    private val callRecordDao: CallRecordDao,
) {
    fun observeByIdentity(identityId: IdentityId): Flow<List<CallRecord>> =
        callRecordDao.observeByIdentity(identityId.value).map { rows -> rows.map { it.toDomain() } }

    suspend fun upsert(record: CallRecord) {
        callRecordDao.upsert(record.toEntity())
    }
}
