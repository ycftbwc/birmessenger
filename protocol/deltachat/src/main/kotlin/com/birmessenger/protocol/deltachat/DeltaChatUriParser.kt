package com.birmessenger.protocol.deltachat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.net.URLDecoder

sealed interface DeltaChatUri {
    data class Account(
        val host: String,
    ) : DeltaChatUri

    data class Login(
        val email: String,
        val params: Map<String, String>,
    ) : DeltaChatUri

    data class SecureJoin(
        val fingerprint: String,
        val address: String?,
        val name: String?,
        val invitenumber: String?,
        val auth: String?,
    ) : DeltaChatUri

    data class MailTo(
        val email: String,
    ) : DeltaChatUri
}

object DeltaChatUriParser {
    private val HEX40_REGEX = Regex("^[A-Fa-f0-9]{40}$")

    fun parse(raw: String): DeltaChatUri? {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("dcaccount:", ignoreCase = true) -> {
                val host = trimmed.substringAfter(':').trim().trimEnd('/')
                if (host.isEmpty()) null else DeltaChatUri.Account(host)
            }
            trimmed.startsWith("dclogin:", ignoreCase = true) -> {
                val rest = trimmed.substringAfter(':')
                val email = rest.substringBefore('/').substringBefore('?').trim()
                val query = rest.substringAfter('?', "")
                if (email.isEmpty()) null else DeltaChatUri.Login(email, parseQuery(query))
            }
            trimmed.startsWith("OPENPGP4FPR:", ignoreCase = true) -> {
                val rest = trimmed.substringAfter(':')
                val fpr = rest.substringBefore('#').trim().uppercase()
                if (!HEX40_REGEX.matches(fpr)) return null
                val params = parseQuery(rest.substringAfter('#', ""))
                DeltaChatUri.SecureJoin(
                    fingerprint = fpr,
                    address = params["a"],
                    name = params["n"],
                    invitenumber = params["i"],
                    auth = params["s"],
                )
            }
            trimmed.startsWith("mailto:", ignoreCase = true) -> {
                val email = trimmed.substringAfter(':').substringBefore('?').trim()
                if (email.isEmpty()) null else DeltaChatUri.MailTo(email)
            }
            else -> null
        }
    }

    private fun parseQuery(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        return rawQuery
            .split('&')
            .mapNotNull { pair ->
                val eq = pair.indexOf('=')
                if (eq <= 0) {
                    null
                } else {
                    val key = pair.substring(0, eq)
                    val value = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault("")
                    key to value
                }
            }.toMap()
    }
}

@Serializable
data class RpcRequest(
    val jsonrpc: String = "2.0",
    val id: Long,
    val method: String,
    val params: List<JsonElement> = emptyList(),
)

@Serializable
data class RpcError(
    val code: Int,
    val message: String,
)

@Serializable
data class RpcResponse(
    val jsonrpc: String = "2.0",
    val id: Long? = null,
    val result: JsonElement? = null,
    val error: RpcError? = null,
)
