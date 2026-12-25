package com.birmessenger.core.security

import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val securityModule =
    module {
        single<KeyWrapper> { KeystoreKeyManager() }
        single { DatabasePassphraseProvider(androidContext(), get()) }
        single { SecretVault(androidContext(), get()) }
        single { TlsPinStore() }
        single { AppLockPreferences(androidContext()) }
    }
