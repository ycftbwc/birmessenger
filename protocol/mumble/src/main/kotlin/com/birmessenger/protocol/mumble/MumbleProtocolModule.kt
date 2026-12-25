package com.birmessenger.protocol.mumble

import com.birmessenger.core.protocol.ProtocolPlugin
import org.koin.dsl.bind
import org.koin.dsl.module

val mumbleProtocolModule =
    module {
        single {
            MumbleProtocolPlugin(
                clock = get(),
                dispatchers = get(),
                pinStore = get(),
            )
        } bind ProtocolPlugin::class
    }
