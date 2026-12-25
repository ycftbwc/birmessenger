package com.birmessenger.core.service

import com.birmessenger.core.protocol.ProtocolRegistry
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val serviceModule =
    module {
        single { ProtocolRegistry(getAll()) }
        single { UnifiedPushController(androidContext()) }
        single { MessageNotificationManager(androidContext()) }
        single { CoordinatorDeps(get(), get(), get(), get(), get(), get(), get(), get()) }
        single { ConnectionCoordinator(androidContext(), get()) }
    }
