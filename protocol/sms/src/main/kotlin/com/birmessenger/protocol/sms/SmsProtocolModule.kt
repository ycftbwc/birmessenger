package com.birmessenger.protocol.sms

import com.birmessenger.core.protocol.ProtocolPlugin
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.bind
import org.koin.dsl.module

val smsProtocolModule =
    module {
        single {
            SmsProtocolPlugin(
                context = androidContext(),
                clock = get(),
                dispatchers = get(),
                appLockPreferences = get(),
            )
        } bind ProtocolPlugin::class
    }
