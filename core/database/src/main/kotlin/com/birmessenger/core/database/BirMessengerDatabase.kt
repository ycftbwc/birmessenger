package com.birmessenger.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.birmessenger.core.security.DatabasePassphraseProvider
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        IdentityEntity::class,
        AccountEntity::class,
        GroupEntity::class,
        PersonEntity::class,
        PersonGroupCrossRefEntity::class,
        PersonAddressEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        MessageFtsEntity::class,
        AttachmentEntity::class,
        ReactionEntity::class,
        CallRecordEntity::class,
        SyncCursorEntity::class,
        PendingOutboxEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class BirMessengerDatabase : RoomDatabase() {
    abstract fun identityDao(): IdentityDao

    abstract fun accountDao(): AccountDao

    abstract fun groupDao(): GroupDao

    abstract fun personDao(): PersonDao

    abstract fun conversationDao(): ConversationDao

    abstract fun messageDao(): MessageDao

    abstract fun outboxDao(): OutboxDao

    abstract fun callRecordDao(): CallRecordDao

    abstract fun reactionDao(): ReactionDao

    abstract fun attachmentDao(): AttachmentDao

    companion object {
        const val DATABASE_NAME = "birmessenger.db"
    }
}

/**
 * Seam isolating SQLCipher native library loading so JVM/Robolectric tests never crash
 * with UnsatisfiedLinkError when constructing repositories or database wrappers.
 */
interface DatabaseDriverFactory {
    fun createOpenHelperFactory(): SupportSQLiteOpenHelper.Factory?
}

class SqlCipherDatabaseDriverFactory(
    private val passphraseProvider: DatabasePassphraseProvider,
) : DatabaseDriverFactory {
    override fun createOpenHelperFactory(): SupportSQLiteOpenHelper.Factory {
        System.loadLibrary("sqlcipher")
        val passphrase = passphraseProvider.getOrCreatePassphrase()
        return SupportOpenHelperFactory(passphrase)
    }
}

fun buildBirMessengerDatabase(
    context: Context,
    driverFactory: DatabaseDriverFactory,
): BirMessengerDatabase {
    val builder =
        Room.databaseBuilder(
            context.applicationContext,
            BirMessengerDatabase::class.java,
            BirMessengerDatabase.DATABASE_NAME,
        )
    val factory = driverFactory.createOpenHelperFactory()
    if (factory != null) {
        builder.openHelperFactory(factory)
    }
    return builder.build()
}
