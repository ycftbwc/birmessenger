package com.birmessenger.core.database

import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val databaseModule =
    module {
        single<DatabaseDriverFactory> { SqlCipherDatabaseDriverFactory(get()) }
        single { buildBirMessengerDatabase(androidContext(), get()) }
        single { get<BirMessengerDatabase>().identityDao() }
        single { get<BirMessengerDatabase>().accountDao() }
        single { get<BirMessengerDatabase>().groupDao() }
        single { get<BirMessengerDatabase>().personDao() }
        single { get<BirMessengerDatabase>().conversationDao() }
        single { get<BirMessengerDatabase>().messageDao() }
        single { get<BirMessengerDatabase>().outboxDao() }
        single { get<BirMessengerDatabase>().callRecordDao() }
        single { IdentityRepository(get(), get(), get()) }
        single { AccountRepository(get()) }
        single { PeopleRepository(get(), get(), get(), get(), get(), get()) }
        single { ConversationRepository(get(), get(), get(), get(), get()) }
        single { DemoSandboxSeeder(get(), get()) }
        single { BackupManager(get(), get()) }
    }
