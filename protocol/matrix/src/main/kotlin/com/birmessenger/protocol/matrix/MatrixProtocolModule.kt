package com.birmessenger.protocol.matrix

import com.birmessenger.core.protocol.ProtocolPlugin
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.bind
import org.koin.dsl.module

val matrixProtocolModule =
    module {
        single {
            MatrixProtocolPlugin(
                context = androidContext(),
                clock = get(),
                dispatchers = get(),
                telecomCallBridge = get(),
            )
        } bind ProtocolPlugin::class
    }
