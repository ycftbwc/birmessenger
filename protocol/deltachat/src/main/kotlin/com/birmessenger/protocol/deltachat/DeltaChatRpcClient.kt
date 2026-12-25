package com.birmessenger.protocol.deltachat

import android.content.Context
import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.common.SecretRedactor
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.IdentityId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages the embedded `libdeltachat_rpc_server.so` child process speaking line-delimited
 * JSON-RPC 2.0 over stdin/stdout inside an isolated per-identity/account directory.
 */
class DeltaChatRpcClient(
    private val context: Context,
    private val identityId: IdentityId,
    private val accountId: AccountId,
    dispatchers: AppDispatchers,
    private val onStderr: (String) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val json = Json { ignoreUnknownKeys = true }
    private val nextId = AtomicLong(1L)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<RpcResponse>>()

    private var process: Process? = null
    private var stdinWriter: BufferedWriter? = null
    private var stdoutJob: Job? = null
    private var stderrJob: Job? = null

    fun isRunning(): Boolean = process?.isAlive == true

    fun start(): Result<Unit> =
        runCatching {
            if (isRunning()) return@runCatching
            val bin = File(context.applicationInfo.nativeLibraryDir, RPC_BINARY_NAME)
            require(bin.exists()) { "Delta Chat RPC binary missing: ${bin.absolutePath}" }
            val accountsDir =
                File(context.noBackupFilesDir, "deltachat/${identityId.value}/${accountId.value}")
                    .apply { mkdirs() }
            val pb =
                ProcessBuilder(bin.absolutePath)
                    .directory(accountsDir)
            pb.environment()["DC_ACCOUNTS_PATH"] = accountsDir.absolutePath
            val proc = pb.start()
            process = proc
            stdinWriter = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))

            stdoutJob =
                scope.launch {
                    val reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
                    while (isActive) {
                        val line = runCatching { reader.readLine() }.getOrNull() ?: break
                        handleStdoutLine(line)
                    }
                    failAllPending("Delta Chat RPC process terminated")
                }

            stderrJob =
                scope.launch {
                    val reader = BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8))
                    while (isActive) {
                        val line = runCatching { reader.readLine() }.getOrNull() ?: break
                        onStderr(SecretRedactor.redact(line))
                    }
                }
        }

    suspend fun call(
        method: String,
        params: List<JsonElement> = emptyList(),
    ): Result<JsonElement?> {
        val writer = stdinWriter ?: return Result.failure(IllegalStateException("RPC server not started"))
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<RpcResponse>()
        pending[id] = deferred
        val encoded = json.encodeToString(RpcRequest(id = id, method = method, params = params))
        val writeResult =
            runCatching {
                synchronized(writer) {
                    writer.write(encoded)
                    writer.write("\n")
                    writer.flush()
                }
            }
        if (writeResult.isFailure) {
            pending.remove(id)
            return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("RPC write failed"))
        }
        val response = deferred.await()
        return if (response.error != null) {
            Result.failure(IllegalStateException("RPC ${response.error.code}: ${response.error.message}"))
        } else {
            Result.success(response.result)
        }
    }

    fun close() {
        failAllPending("RPC client closed")
        stdoutJob?.cancel()
        stderrJob?.cancel()
        runCatching { stdinWriter?.close() }
        runCatching { process?.destroy() }
        stdinWriter = null
        process = null
        scope.cancel()
    }

    private fun handleStdoutLine(line: String) {
        val resp = runCatching { json.decodeFromString<RpcResponse>(line) }.getOrNull() ?: return
        val id = resp.id ?: return
        pending.remove(id)?.complete(resp)
    }

    private fun failAllPending(reason: String) {
        val err = IllegalStateException(reason)
        pending.values.forEach { it.completeExceptionally(err) }
        pending.clear()
    }

    companion object {
        const val RPC_BINARY_NAME = "libdeltachat_rpc_server.so"
    }
}
