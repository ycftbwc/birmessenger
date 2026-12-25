package com.birmessenger.core.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.database.AccountRepository
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.protocol.ConnectTrigger
import com.birmessenger.core.protocol.ProtocolHost
import com.birmessenger.core.protocol.ProtocolRegistry
import com.birmessenger.core.protocol.ProtocolSession
import com.birmessenger.core.security.SecretVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ConnectivitySummary(
    val serviceRunning: Boolean = false,
    val networkAvailable: Boolean = true,
    val isMetered: Boolean = false,
    val connectedCount: Int = 0,
    val totalEnabledCount: Int = 0,
    val accountStates: Map<AccountId, ConnectionState> = emptyMap(),
    val registeredProtocols: Set<ProtocolType> = emptySet(),
)

/**
 * Coordinates all self-contained protocol sessions, network handoffs, and WorkManager fallbacks.
 */
class ConnectionCoordinator(
    private val context: Context,
    private val accountRepository: AccountRepository,
    private val protocolRegistry: ProtocolRegistry,
    private val secretVault: SecretVault,
    private val dispatchers: AppDispatchers,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val sessions = ConcurrentHashMap<AccountId, ProtocolSession>()
    private val host =
        object : ProtocolHost {
            override suspend fun readSecret(secretRef: String): String? = secretVault.get(secretRef)

            override suspend fun writeSecret(
                secretRef: String,
                value: String,
            ) {
                secretVault.put(secretRef, value)
            }
        }

    private val _summary =
        MutableStateFlow(
            ConnectivitySummary(registeredProtocols = protocolRegistry.registeredTypes()),
        )
    val summary: StateFlow<ConnectivitySummary> = _summary.asStateFlow()

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private var networkCallbackRegistered = false

    private val networkCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val metered = connectivityManager?.isActiveNetworkMetered ?: false
                _summary.value = _summary.value.copy(networkAvailable = true, isMetered = metered)
                scope.launch {
                    sessions.values.forEach { it.onNetworkChanged(available = true, isMetered = metered) }
                }
            }

            override fun onLost(network: Network) {
                _summary.value = _summary.value.copy(networkAvailable = false)
                scope.launch {
                    sessions.values.forEach { it.onNetworkChanged(available = false, isMetered = false) }
                }
            }
        }

    fun start(trigger: ConnectTrigger = ConnectTrigger.APP_START) {
        registerNetworkCallback()
        scheduleFallbackSync()
        _summary.value = _summary.value.copy(serviceRunning = true)
        scope.launch {
            val enabled = accountRepository.observeEnabled().first()
            val states = mutableMapOf<AccountId, ConnectionState>()
            for (account in enabled) {
                val plugin = protocolRegistry.get(account.protocol) ?: continue
                val session =
                    sessions.getOrPut(account.id) {
                        plugin.createSession(account, host)
                    }
                session.connect(trigger)
                states[account.id] = session.state.value
            }
            _summary.value =
                _summary.value.copy(
                    totalEnabledCount = enabled.size,
                    connectedCount = states.values.count { it == ConnectionState.ONLINE },
                    accountStates = states,
                    registeredProtocols = protocolRegistry.registeredTypes(),
                )
        }
    }

    fun stop() {
        unregisterNetworkCallback()
        _summary.value = _summary.value.copy(serviceRunning = false, connectedCount = 0)
        scope.launch {
            sessions.values.forEach { it.disconnect() }
            sessions.clear()
        }
    }

    fun shutdown() {
        stop()
        scope.cancel()
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        val request =
            NetworkRequest
                .Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
        runCatching {
            connectivityManager?.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
        networkCallbackRegistered = false
    }

    private fun scheduleFallbackSync() {
        val constraints =
            Constraints
                .Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
        val request =
            PeriodicWorkRequestBuilder<FallbackSyncWorker>(SYNC_INTERVAL_MINUTES, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            FALLBACK_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    companion object {
        private const val FALLBACK_WORK_NAME = "birmessenger_fallback_sync"
        private const val SYNC_INTERVAL_MINUTES = 15L
    }
}
