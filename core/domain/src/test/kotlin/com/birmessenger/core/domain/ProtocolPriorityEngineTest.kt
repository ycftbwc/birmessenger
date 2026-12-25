package com.birmessenger.core.domain

import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.AddressId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.FallbackMode
import com.birmessenger.core.model.Group
import com.birmessenger.core.model.GroupId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonAddress
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolPriorityEngineTest {
    private val identityId = IdentityId("i1")
    private val personId = PersonId("p1")
    private val accMatrix = AccountId("a-mx")
    private val accXmpp = AccountId("a-xm")
    private val accEmail = AccountId("a-em")
    private val accSms = AccountId("a-sms")

    private fun person(mode: FallbackMode) =
        Person(
            id = personId,
            identityId = identityId,
            displayName = "Alice",
            fallbackMode = mode,
            createdAtMs = 0L,
            updatedAtMs = 0L,
        )

    private fun addr(
        id: String,
        accountId: AccountId,
        protocol: ProtocolType,
        order: Int? = null,
    ) = PersonAddress(
        id = AddressId(id),
        personId = personId,
        accountId = accountId,
        protocol = protocol,
        nativeAddress = "$id@example",
        priorityOrder = order,
    )

    @Test
    fun `explicit priority overrides group default order`() {
        val group =
            Group(
                id = GroupId("g1"),
                identityId = identityId,
                name = "Work",
                defaultPriority = listOf(ProtocolType.EMAIL, ProtocolType.XMPP),
            )
        val ranked =
            ProtocolPriorityEngine.rankAddresses(
                addresses =
                    listOf(
                        addr("em", accEmail, ProtocolType.EMAIL, order = null),
                        addr("xm", accXmpp, ProtocolType.XMPP, order = null),
                        addr("mx", accMatrix, ProtocolType.MATRIX, order = 0),
                    ),
                groups = listOf(group),
                securityLevels = emptyMap(),
            )
        assertEquals(listOf("mx", "em", "xm"), ranked.map { it.id.value })
    }

    @Test
    fun `auto fallback NEVER silently downgrades from E2EE to TLS`() {
        val decision =
            ProtocolPriorityEngine.resolveSendTarget(
                person = person(FallbackMode.AUTO_SAFE_ONLY),
                addresses =
                    listOf(
                        addr("mx", accMatrix, ProtocolType.MATRIX, order = 0),
                        addr("em", accEmail, ProtocolType.EMAIL, order = 1),
                    ),
                groups = emptyList(),
                accountStates =
                    mapOf(
                        accMatrix to ConnectionState.OFFLINE,
                        accEmail to ConnectionState.ONLINE,
                    ),
                addressSecurityLevels =
                    mapOf(
                        AddressId("mx") to SecurityLevel.E2EE_VERIFIED,
                        AddressId("em") to SecurityLevel.TRANSPORT_TLS,
                    ),
            )
        assertTrue(decision is SendTargetDecision.ConfirmDowngrade)
        val downgrade = decision as SendTargetDecision.ConfirmDowngrade
        assertEquals(ProtocolType.EMAIL, downgrade.candidateAddress.protocol)
        assertEquals(SecurityLevel.E2EE_VERIFIED, downgrade.preferredSecurity)
        assertEquals(SecurityLevel.TRANSPORT_TLS, downgrade.candidateSecurity)
    }

    @Test
    fun `auto fallback switches automatically when security is equal or higher`() {
        val decision =
            ProtocolPriorityEngine.resolveSendTarget(
                person = person(FallbackMode.AUTO_SAFE_ONLY),
                addresses =
                    listOf(
                        addr("mx", accMatrix, ProtocolType.MATRIX, order = 0),
                        addr("xm", accXmpp, ProtocolType.XMPP, order = 1),
                    ),
                groups = emptyList(),
                accountStates =
                    mapOf(
                        accMatrix to ConnectionState.OFFLINE,
                        accXmpp to ConnectionState.ONLINE,
                    ),
                addressSecurityLevels =
                    mapOf(
                        AddressId("mx") to SecurityLevel.E2EE_UNVERIFIED,
                        AddressId("xm") to SecurityLevel.E2EE_VERIFIED,
                    ),
            )
        assertTrue(decision is SendTargetDecision.Ready)
        val ready = decision as SendTargetDecision.Ready
        assertTrue(ready.wasAutoFallback)
        assertEquals(ProtocolType.XMPP, ready.address.protocol)
    }

    @Test
    fun `suggest mode prompts instead of auto sending even on safe upgrade`() {
        val decision =
            ProtocolPriorityEngine.resolveSendTarget(
                person = person(FallbackMode.SUGGEST),
                addresses =
                    listOf(
                        addr("mx", accMatrix, ProtocolType.MATRIX, order = 0),
                        addr("xm", accXmpp, ProtocolType.XMPP, order = 1),
                    ),
                groups = emptyList(),
                accountStates =
                    mapOf(
                        accMatrix to ConnectionState.OFFLINE,
                        accXmpp to ConnectionState.ONLINE,
                    ),
                addressSecurityLevels =
                    mapOf(
                        AddressId("mx") to SecurityLevel.E2EE_UNVERIFIED,
                        AddressId("xm") to SecurityLevel.E2EE_UNVERIFIED,
                    ),
            )
        assertTrue(decision is SendTargetDecision.SuggestFallback)
    }

    @Test
    fun `disabled mode queues for preferred when preferred fails`() {
        val decision =
            ProtocolPriorityEngine.resolveSendTarget(
                person = person(FallbackMode.DISABLED),
                addresses =
                    listOf(
                        addr("mx", accMatrix, ProtocolType.MATRIX, order = 0),
                        addr("sms", accSms, ProtocolType.SMS, order = 1),
                    ),
                groups = emptyList(),
                accountStates =
                    mapOf(
                        accMatrix to ConnectionState.ONLINE,
                        accSms to ConnectionState.ONLINE,
                    ),
                failedAddressIds = setOf(AddressId("mx")),
            )
        assertTrue(decision is SendTargetDecision.Unavailable)
    }

    @Test
    fun `explicit override bypasses default ranking`() {
        val decision =
            ProtocolPriorityEngine.resolveSendTarget(
                person = person(FallbackMode.AUTO_SAFE_ONLY),
                addresses =
                    listOf(
                        addr("mx", accMatrix, ProtocolType.MATRIX, order = 0),
                        addr("em", accEmail, ProtocolType.EMAIL, order = 1),
                    ),
                groups = emptyList(),
                accountStates =
                    mapOf(
                        accMatrix to ConnectionState.ONLINE,
                        accEmail to ConnectionState.ONLINE,
                    ),
                explicitOverrideAddressId = AddressId("em"),
            )
        assertTrue(decision is SendTargetDecision.Ready)
        assertEquals(ProtocolType.EMAIL, (decision as SendTargetDecision.Ready).address.protocol)
    }
}
