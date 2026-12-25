package com.birmessenger.protocol.xmpp

import com.birmessenger.core.protocol.ProtocolPlugin
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.bind
import org.koin.dsl.module

val xmppProtocolModule =
    module {
        single {
            XmppProtocolPlugin(
                context = androidContext(),
                clock = get(),
                dispatchers = get(),
                telecomCallBridge = get(),
            )
        } bind ProtocolPlugin::class
    }
