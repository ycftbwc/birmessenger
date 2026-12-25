package com.birmessenger.protocol.deltachat

import com.birmessenger.core.protocol.ProtocolPlugin
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.bind
import org.koin.dsl.module

val deltaChatProtocolModule =
    module {
        single {
            DeltaChatProtocolPlugin(
                context = androidContext(),
                clock = get(),
                dispatchers = get(),
            )
        } bind ProtocolPlugin::class
    }
