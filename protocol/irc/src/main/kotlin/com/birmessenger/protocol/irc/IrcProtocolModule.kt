package com.birmessenger.protocol.irc

import com.birmessenger.core.protocol.ProtocolPlugin
import org.koin.dsl.bind
import org.koin.dsl.module

val ircProtocolModule =
    module {
        single {
            IrcProtocolPlugin(
                clock = get(),
                dispatchers = get(),
            )
        } bind ProtocolPlugin::class
    }
