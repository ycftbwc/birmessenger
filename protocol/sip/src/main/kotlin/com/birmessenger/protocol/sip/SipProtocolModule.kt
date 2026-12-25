package com.birmessenger.protocol.sip

import com.birmessenger.core.protocol.ProtocolPlugin
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.bind
import org.koin.dsl.module

val sipProtocolModule =
    module {
        single {
            SipProtocolPlugin(
                context = androidContext(),
                clock = get(),
                dispatchers = get(),
                telecomCallBridge = get(),
            )
        } bind ProtocolPlugin::class
    }
