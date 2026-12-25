package com.birmessenger.protocol.irc

import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.common.FakeAppClock
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.MessageId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.protocol.ProtocolHost
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IrcTests {
    @Test
    fun parsesAndUnescapesIrcv3Tags() {
        val line =
            "@time=2026-12-25T10:00:00Z;+draft/react=hello\\sworld\\:;msgid=m1 " +
                ":alice!u@h PRIVMSG #birmessenger :Hi there!"
        val msg = IrcMessageParser.parse(line)
        assertNotNull(msg)
        assertEquals("PRIVMSG", msg!!.command)
        assertEquals("alice", msg.senderNick)
        assertEquals("#birmessenger", msg.params[0])
        assertEquals("Hi there!", msg.trailing)
        assertEquals("hello world;", msg.tags["+draft/react"])
        assertEquals("m1", msg.tags["msgid"])
    }

    @Test
    fun encodesPlainAndBuildsScramChallenge() {
        val plain = IrcSaslAuth.encodePlain("alice", "alice", "s3cr3t")
        assertTrue(plain.isNotBlank())
        val (full, bare) = IrcSaslAuth.buildClientFirst("alice=1,2", "nonce123")
        assertEquals("n,,n=alice=3D1=2C2,r=nonce123", full)
        assertEquals("n=alice=3D1=2C2,r=nonce123", bare)
        val final =
            IrcSaslAuth.computeClientFinal(
                password = "pencil",
                clientFirstBare = "n=user,r=fyko+d2lbbFgONRv9qkxdawL",
                serverFirst = "r=fyko+d2lbbFgONRv9qkxdawL3rfcNHYJY1ZVvWVs7j,s=QSXCR+Q6sek8bf92,i=4096",
            )
        assertNotNull(final)
        assertTrue(final!!.first.startsWith("c=biws,r="))
        assertTrue(final.first.contains(",p="))
    }

    @Test
    fun parsesStsPolicyAndSplitsMultilineUtf8() {
        val sts = IrcStsPolicyParser.parse("port=6697,duration=2592000")
        assertEquals(6697, sts?.port)
        assertEquals(2592000L, sts?.durationSeconds)

        val chunks = IrcMultilineSplitter.buildBatchLines("b1", "#dev", "line1\nline2")
        assertEquals(4, chunks.size)
        assertTrue(chunks[0].startsWith("BATCH +b1 draft/multiline #dev"))
        assertTrue(chunks[3] == "BATCH -b1")
        assertTrue(IrcAddressValidator.isChannel("#birmessenger"))
        assertFalse(IrcAddressValidator.isChannel("notachannel"))
    }

    @Test
    fun refusesSilentE2eeDowngrade() =
        runTest {
            val session =
                IrcSession(
                    account =
                        Account(
                            id = AccountId("a1"),
                            identityId = IdentityId("i1"),
                            protocol = ProtocolType.IRC,
                            label = "Test IRC",
                            address = "alice",
                            createdAtMs = 1L,
                        ),
                    host =
                        object : ProtocolHost {
                            override suspend fun readSecret(secretRef: String): String? = null

                            override suspend fun writeSecret(
                                secretRef: String,
                                value: String,
                            ) = Unit
                        },
                    clock = FakeAppClock(1000L),
                    dispatchers =
                        object : AppDispatchers {
                            override val io = Dispatchers.Unconfined
                            override val default = Dispatchers.Unconfined
                            override val main = Dispatchers.Unconfined
                        },
                )
            val result =
                session.sendMessage(
                    SendRequest(
                        localMessageId = MessageId("m1"),
                        conversationId = ConversationId("c1"),
                        nativeTarget = "#test",
                        bodyText = "secret",
                        minimumSecurityLevel = SecurityLevel.E2EE_UNVERIFIED,
                    ),
                )
            assertTrue(result is SendResult.Failed && result.encryptionUnavailable)
        }
}
