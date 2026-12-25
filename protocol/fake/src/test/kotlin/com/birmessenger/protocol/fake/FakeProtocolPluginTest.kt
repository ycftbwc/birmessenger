package com.birmessenger.protocol.fake

import app.cash.turbine.test
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.MessageId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.protocol.ConnectTrigger
import com.birmessenger.core.protocol.ProtocolEvent
import com.birmessenger.core.protocol.ProtocolHost
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeProtocolPluginTest {
    private val host =
        object : ProtocolHost {
            override suspend fun readSecret(secretRef: String): String? = null

            override suspend fun writeSecret(
                secretRef: String,
                value: String,
            ) = Unit
        }

    @Test
    fun `connects, sends, echoes reply, and respects offline failure`() =
        runTest {
            val plugin = FakeProtocolPlugin(ProtocolType.MATRIX, SecurityLevel.E2EE_VERIFIED, autoEchoReplies = true)
            val account =
                Account(
                    id = AccountId("a1"),
                    identityId = IdentityId("i1"),
                    protocol = ProtocolType.MATRIX,
                    label = "Sandbox",
                    address = "@me:sandbox",
                    createdAtMs = 0L,
                )
            val session = plugin.createSession(account, host) as FakeProtocolSession
            session.connect(ConnectTrigger.APP_START)
            assertEquals(ConnectionState.ONLINE, session.state.value)

            session.events.test {
                val res =
                    session.sendMessage(
                        SendRequest(
                            localMessageId = MessageId("m1"),
                            conversationId = ConversationId("c1"),
                            nativeTarget = "@alice:sandbox",
                            bodyText = "hi",
                            minimumSecurityLevel = SecurityLevel.E2EE_UNVERIFIED,
                        ),
                    )
                assertTrue(res is SendResult.Sent)
                val event = awaitItem()
                assertTrue(event is ProtocolEvent.MessageReceived)
                cancelAndIgnoreRemainingEvents()
            }

            session.setOnlineAllowed(false)
            val offlineRes =
                session.sendMessage(
                    SendRequest(
                        localMessageId = MessageId("m2"),
                        conversationId = ConversationId("c1"),
                        nativeTarget = "@alice:sandbox",
                        bodyText = "queued",
                    ),
                )
            assertTrue(offlineRes is SendResult.Failed)
        }
}
