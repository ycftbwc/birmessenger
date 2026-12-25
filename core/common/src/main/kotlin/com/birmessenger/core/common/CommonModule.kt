package com.birmessenger.core.common

import org.koin.dsl.module

val commonModule =
    module {
        single<AppDispatchers> { DefaultAppDispatchers() }
        single<AppClock> { SystemAppClock() }
        single<IdGenerator> { UuidGenerator() }
    }
