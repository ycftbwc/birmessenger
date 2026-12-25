package com.birmessenger.protocol.email

import com.birmessenger.core.protocol.ProtocolPlugin
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.bind
import org.koin.dsl.module

val emailProtocolModule =
    module {
        single {
            EmailProtocolPlugin(
                context = androidContext(),
                clock = get(),
                dispatchers = get(),
            )
        } bind ProtocolPlugin::class
    }
