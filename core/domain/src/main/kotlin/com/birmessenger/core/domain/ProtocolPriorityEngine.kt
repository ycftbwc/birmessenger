package com.birmessenger.core.domain

import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.AddressId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.FallbackMode
import com.birmessenger.core.model.Group
import com.birmessenger.core.model.Person
import com.birmessenger.core.model.PersonAddress
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel

sealed interface SendTargetDecision {
    data class Ready(
        val address: PersonAddress,
        val securityLevel: SecurityLevel,
        val wasAutoFallback: Boolean,
        val fallbackReason: String? = null,
    ) : SendTargetDecision

    /**
     * Returned whenever switching to [candidateAddress] would lower security compared
     * to [preferredAddress] — even when AUTO_SAFE_ONLY is enabled.
     */
    data class ConfirmDowngrade(
        val preferredAddress: PersonAddress,
        val preferredSecurity: SecurityLevel,
        val candidateAddress: PersonAddress,
        val candidateSecurity: SecurityLevel,
        val reason: String,
    ) : SendTargetDecision

    data class SuggestFallback(
        val preferredAddress: PersonAddress,
        val candidateAddress: PersonAddress,
        val candidateSecurity: SecurityLevel,
        val reason: String,
    ) : SendTargetDecision

    data class Unavailable(
        val reason: String,
        val queueForPreferred: PersonAddress? = null,
    ) : SendTargetDecision
}

/**
 * Pure Kotlin engine resolving protocol priority, group inheritance, reachability,
 * and fallback rules while strictly enforcing the never-silent-downgrade invariant.
 */
object ProtocolPriorityEngine {
    fun rankAddresses(
        addresses: List<PersonAddress>,
        groups: List<Group>,
        securityLevels: Map<AddressId, SecurityLevel>,
    ): List<PersonAddress> {
        if (addresses.isEmpty()) return emptyList()
        val groupProtocolRank = buildGroupProtocolRank(groups)
        val explicit = addresses.filter { it.priorityOrder != null }.sortedBy { it.priorityOrder }
        val inherited =
            addresses
                .filter { it.priorityOrder == null }
                .sortedWith(
                    compareBy<PersonAddress>(
                        { groupProtocolRank[it.protocol] ?: Int.MAX_VALUE },
                        { -(it.lastSeenAtMs ?: 0L) },
                        { -(securityLevels[it.id]?.rank ?: defaultSecurityFor(it.protocol).rank) },
                        { it.protocol.ordinal },
                    ),
                )
        return explicit + inherited
    }

    fun resolveSendTarget(
        person: Person,
        addresses: List<PersonAddress>,
        groups: List<Group>,
        accountStates: Map<AccountId, ConnectionState>,
        addressSecurityLevels: Map<AddressId, SecurityLevel> = emptyMap(),
        explicitOverrideAddressId: AddressId? = null,
        failedAddressIds: Set<AddressId> = emptySet(),
    ): SendTargetDecision {
        val ranked = rankAddresses(addresses, groups, addressSecurityLevels)
        if (ranked.isEmpty()) {
            return SendTargetDecision.Unavailable(reason = "No protocol addresses configured for ${person.displayName}")
        }

        if (explicitOverrideAddressId != null) {
            val overridden = ranked.firstOrNull { it.id == explicitOverrideAddressId }
            if (overridden != null) {
                val sec = addressSecurityLevels[overridden.id] ?: defaultSecurityFor(overridden.protocol)
                return if (isReachable(overridden, accountStates, failedAddressIds)) {
                    SendTargetDecision.Ready(
                        address = overridden,
                        securityLevel = sec,
                        wasAutoFallback = false,
                    )
                } else {
                    SendTargetDecision.Unavailable(
                        reason = "${overridden.protocol.displayName} is currently offline",
                        queueForPreferred = overridden,
                    )
                }
            }
        }

        val preferred = ranked.first()
        val preferredSecurity = addressSecurityLevels[preferred.id] ?: defaultSecurityFor(preferred.protocol)
        if (isReachable(preferred, accountStates, failedAddressIds)) {
            return SendTargetDecision.Ready(
                address = preferred,
                securityLevel = preferredSecurity,
                wasAutoFallback = false,
            )
        }

        val reason = unavailabilityReason(preferred, accountStates, failedAddressIds)
        if (person.fallbackMode == FallbackMode.DISABLED) {
            return SendTargetDecision.Unavailable(reason = reason, queueForPreferred = preferred)
        }

        val candidate =
            ranked.drop(1).firstOrNull { isReachable(it, accountStates, failedAddressIds) }
                ?: return SendTargetDecision.Unavailable(reason = reason, queueForPreferred = preferred)

        val candidateSecurity = addressSecurityLevels[candidate.id] ?: defaultSecurityFor(candidate.protocol)

        // Strict never-silent-downgrade invariant: applies regardless of AUTO_SAFE_ONLY or SUGGEST.
        if (preferredSecurity.isDowngradeTo(candidateSecurity)) {
            return SendTargetDecision.ConfirmDowngrade(
                preferredAddress = preferred,
                preferredSecurity = preferredSecurity,
                candidateAddress = candidate,
                candidateSecurity = candidateSecurity,
                reason = reason,
            )
        }

        return when (person.fallbackMode) {
            FallbackMode.AUTO_SAFE_ONLY ->
                SendTargetDecision.Ready(
                    address = candidate,
                    securityLevel = candidateSecurity,
                    wasAutoFallback = true,
                    fallbackReason = reason,
                )
            FallbackMode.SUGGEST ->
                SendTargetDecision.SuggestFallback(
                    preferredAddress = preferred,
                    candidateAddress = candidate,
                    candidateSecurity = candidateSecurity,
                    reason = reason,
                )
            FallbackMode.DISABLED ->
                SendTargetDecision.Unavailable(reason = reason, queueForPreferred = preferred)
        }
    }

    fun defaultSecurityFor(protocol: ProtocolType): SecurityLevel =
        when (protocol) {
            ProtocolType.MATRIX,
            ProtocolType.XMPP,
            ProtocolType.DELTA_CHAT,
            -> SecurityLevel.E2EE_UNVERIFIED
            ProtocolType.IRC,
            ProtocolType.EMAIL,
            ProtocolType.SIP,
            ProtocolType.MUMBLE,
            -> SecurityLevel.TRANSPORT_TLS
            ProtocolType.SMS -> SecurityLevel.PLAINTEXT
        }

    private fun buildGroupProtocolRank(groups: List<Group>): Map<ProtocolType, Int> {
        val sortedGroups = groups.sortedBy { it.sortOrder }
        val result = mutableMapOf<ProtocolType, Int>()
        var nextIndex = 0
        for (group in sortedGroups) {
            for (protocol in group.defaultPriority) {
                if (protocol !in result) {
                    result[protocol] = nextIndex
                    nextIndex += 1
                }
            }
        }
        return result
    }

    private fun isReachable(
        address: PersonAddress,
        accountStates: Map<AccountId, ConnectionState>,
        failedAddressIds: Set<AddressId>,
    ): Boolean {
        if (address.id in failedAddressIds) return false
        val state = accountStates[address.accountId] ?: return false
        return state == ConnectionState.ONLINE
    }

    private fun unavailabilityReason(
        address: PersonAddress,
        accountStates: Map<AccountId, ConnectionState>,
        failedAddressIds: Set<AddressId>,
    ): String =
        when {
            address.id in failedAddressIds -> "${address.protocol.displayName} delivery failed"
            accountStates[address.accountId] != ConnectionState.ONLINE ->
                "${address.protocol.displayName} account is offline"
            else -> "${address.protocol.displayName} is unavailable"
        }
}
