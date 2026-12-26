package com.birmessenger.app

import android.app.Application
import com.birmessenger.core.common.commonModule
import com.birmessenger.core.database.databaseModule
import com.birmessenger.core.security.securityModule
import com.birmessenger.core.service.serviceModule
import com.birmessenger.core.telecom.telecomModule
import com.birmessenger.feature.contacts.contactsFeatureModule
import com.birmessenger.feature.conversation.conversationFeatureModule
import com.birmessenger.feature.inbox.inboxFeatureModule
import com.birmessenger.feature.onboarding.onboardingFeatureModule
import com.birmessenger.protocol.deltachat.deltaChatProtocolModule
import com.birmessenger.protocol.email.emailProtocolModule
import com.birmessenger.protocol.irc.ircProtocolModule
import com.birmessenger.protocol.matrix.matrixProtocolModule
import com.birmessenger.protocol.mumble.mumbleProtocolModule
import com.birmessenger.protocol.sip.sipProtocolModule
import com.birmessenger.protocol.sms.smsProtocolModule
import com.birmessenger.protocol.xmpp.xmppProtocolModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val appModule =
    module {
        single { AppShellPrefs(get(), get()) }
        viewModelOf(::AppShellViewModel)
    }

class BirMessengerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@BirMessengerApplication)
            modules(
                commonModule,
                securityModule,
                databaseModule,
                serviceModule,
                telecomModule,
                matrixProtocolModule,
                xmppProtocolModule,
                ircProtocolModule,
                deltaChatProtocolModule,
                emailProtocolModule,
                smsProtocolModule,
                sipProtocolModule,
                mumbleProtocolModule,
                inboxFeatureModule,
                contactsFeatureModule,
                conversationFeatureModule,
                onboardingFeatureModule,
                appModule,
            )
        }
    }
}
