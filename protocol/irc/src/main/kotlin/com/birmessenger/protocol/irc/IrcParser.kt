package com.birmessenger.protocol.irc

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class IrcMessage(
    val tags: Map<String, String> = emptyMap(),
    val prefix: String? = null,
    val command: String,
    val params: List<String> = emptyList(),
) {
    val senderNick: String?
        get() = prefix?.substringBefore('!')?.takeIf { it.isNotBlank() }

    val trailing: String?
        get() = params.lastOrNull()
}

/**
 * Pure Kotlin RFC 1459/2812 + IRCv3 message tag parser and encoder.
 */
object IrcMessageParser {
    fun parse(rawLine: String): IrcMessage? {
        var rest = rawLine.trimEnd('\r', '\n')
        if (rest.isBlank()) return null
        val tags = mutableMapOf<String, String>()
        if (rest.startsWith('@')) {
            val sp = rest.indexOf(' ')
            if (sp == -1) return null
            tags.putAll(parseTags(rest.substring(1, sp)))
            rest = rest.substring(sp + 1).trimStart(' ')
        }
        var prefix: String? = null
        if (rest.startsWith(':')) {
            val sp = rest.indexOf(' ')
            if (sp == -1) return null
            prefix = rest.substring(1, sp)
            rest = rest.substring(sp + 1).trimStart(' ')
        }
        val params = mutableListOf<String>()
        var trailing: String? = null
        val trailingIdx = rest.indexOf(" :")
        val head =
            if (trailingIdx != -1) {
                trailing = rest.substring(trailingIdx + 2)
                rest.substring(0, trailingIdx)
            } else {
                rest
            }
        val tokens = head.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val command = tokens.first().uppercase()
        params.addAll(tokens.drop(1))
        if (trailing != null) params.add(trailing)
        return IrcMessage(tags = tags, prefix = prefix, command = command, params = params)
    }

    private fun parseTags(tagPart: String): Map<String, String> {
        val tags = mutableMapOf<String, String>()
        tagPart.split(';').filter { it.isNotEmpty() }.forEach { entry ->
            val eq = entry.indexOf('=')
            if (eq == -1) {
                tags[entry] = ""
            } else {
                tags[entry.substring(0, eq)] = unescapeTagValue(entry.substring(eq + 1))
            }
        }
        return tags
    }

    fun formatTags(tags: Map<String, String>): String {
        if (tags.isEmpty()) return ""
        val joined =
            tags.entries.joinToString(";") { (k, v) ->
                if (v.isEmpty()) k else "$k=${escapeTagValue(v)}"
            }
        return "@$joined "
    }

    fun escapeTagValue(value: String): String =
        buildString(value.length) {
            value.forEach { ch ->
                when (ch) {
                    ';' -> append("\\:")
                    ' ' -> append("\\s")
                    '\\' -> append("\\\\")
                    '\r' -> append("\\r")
                    '\n' -> append("\\n")
                    else -> append(ch)
                }
            }
        }

    fun unescapeTagValue(value: String): String =
        buildString(value.length) {
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                if (ch == '\\' && i + 1 < value.length) {
                    val next = value[i + 1]
                    when (next) {
                        ':' -> append(';')
                        's' -> append(' ')
                        '\\' -> append('\\')
                        'r' -> append('\r')
                        'n' -> append('\n')
                        else -> append(next)
                    }
                    i += 2
                } else {
                    append(ch)
                    i += 1
                }
            }
        }
}

object IrcAddressValidator {
    private val CHANNEL_REGEX = Regex("^[#&+!][^\\s,\\u0007]{1,199}$")
    private val NICK_REGEX = Regex("^[A-Za-z\\[\\]\\\\`_^{|}][A-Za-z0-9\\[\\]\\\\`_^{|}\\-]{0,63}$")

    fun isChannel(target: String): Boolean = CHANNEL_REGEX.matches(target.trim())

    fun isValidNick(nick: String): Boolean = NICK_REGEX.matches(nick.trim())

    fun isValidTarget(target: String): Boolean = isChannel(target) || isValidNick(target)
}

data class IrcStsPolicy(
    val port: Int?,
    val durationSeconds: Long,
)

object IrcStsPolicyParser {
    fun parse(capValue: String?): IrcStsPolicy? {
        if (capValue.isNullOrBlank()) return null
        val kv =
            capValue
                .split(',')
                .mapNotNull { part ->
                    val idx = part.indexOf('=')
                    if (idx <= 0) null else part.substring(0, idx) to part.substring(idx + 1)
                }.toMap()
        val duration = kv["duration"]?.toLongOrNull() ?: return null
        val port = kv["port"]?.toIntOrNull()?.takeIf { it in 1..MAX_PORT }
        return IrcStsPolicy(port = port, durationSeconds = duration)
    }

    private const val MAX_PORT = 65535
}

object IrcMultilineSplitter {
    const val DEFAULT_MAX_BYTES = 400

    fun splitLines(
        text: String,
        maxUtf8Bytes: Int = DEFAULT_MAX_BYTES,
    ): List<String> {
        val result = mutableListOf<String>()
        text.split('\n').forEach { rawLine ->
            if (rawLine.toByteArray(Charsets.UTF_8).size <= maxUtf8Bytes) {
                result += rawLine
            } else {
                result.addAll(splitLongLine(rawLine, maxUtf8Bytes))
            }
        }
        return if (result.isEmpty()) listOf("") else result
    }

    private fun splitLongLine(
        rawLine: String,
        maxUtf8Bytes: Int,
    ): List<String> {
        val out = mutableListOf<String>()
        var current = StringBuilder()
        var bytes = 0
        rawLine.forEach { ch ->
            val chBytes = ch.toString().toByteArray(Charsets.UTF_8).size
            if (bytes + chBytes > maxUtf8Bytes && current.isNotEmpty()) {
                out += current.toString()
                current = StringBuilder()
                bytes = 0
            }
            current.append(ch)
            bytes += chBytes
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }

    fun buildBatchLines(
        batchRef: String,
        target: String,
        body: String,
        maxUtf8Bytes: Int = DEFAULT_MAX_BYTES,
    ): List<String> {
        val parts = splitLines(body, maxUtf8Bytes)
        if (parts.size == 1) return listOf("PRIVMSG $target :${parts.first()}")
        val out = mutableListOf<String>()
        out += "BATCH +$batchRef draft/multiline $target"
        parts.forEach { line ->
            out += "@batch=$batchRef PRIVMSG $target :$line"
        }
        out += "BATCH -$batchRef"
        return out
    }
}

/**
 * RFC 5802 / 7677 SASL SCRAM-SHA-256 and SASL PLAIN helpers.
 */
object IrcSaslAuth {
    private const val NONCE_BYTES = 18
    private const val KEY_LENGTH_BITS = 256

    fun encodePlain(
        authzid: String,
        username: String,
        password: String,
    ): String {
        val payload = "$authzid\u0000$username\u0000$password".toByteArray(Charsets.UTF_8)
        return Base64.getEncoder().encodeToString(payload)
    }

    fun generateClientNonce(): String {
        val bytes = ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }
        return Base64.getEncoder().encodeToString(bytes)
    }

    fun buildClientFirst(
        username: String,
        clientNonce: String,
    ): Pair<String, String> {
        val safeUser = username.replace("=", "=3D").replace(",", "=2C")
        val bare = "n=$safeUser,r=$clientNonce"
        return "n,,$bare" to bare
    }

    fun computeClientFinal(
        password: String,
        clientFirstBare: String,
        serverFirst: String,
    ): Pair<String, ByteArray>? {
        val fields =
            serverFirst
                .split(',')
                .mapNotNull { part ->
                    val eq = part.indexOf('=')
                    if (eq <= 0) null else part.substring(0, eq) to part.substring(eq + 1)
                }.toMap()
        val combinedNonce = fields["r"] ?: return null
        val saltB64 = fields["s"] ?: return null
        val iterations = fields["i"]?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val salt = Base64.getDecoder().decode(saltB64)
        val saltedPassword = pbkdf2HmacSha256(password, salt, iterations)
        val clientKey = hmacSha256(saltedPassword, "Client Key".toByteArray(Charsets.UTF_8))
        val storedKey = sha256(clientKey)
        val serverKey = hmacSha256(saltedPassword, "Server Key".toByteArray(Charsets.UTF_8))
        val withoutProof = "c=biws,r=$combinedNonce"
        val authMessage = "$clientFirstBare,$serverFirst,$withoutProof".toByteArray(Charsets.UTF_8)
        val clientSig = hmacSha256(storedKey, authMessage)
        val proof = ByteArray(clientKey.size) { i -> (clientKey[i].toInt() xor clientSig[i].toInt()).toByte() }
        val expectedServerSig = hmacSha256(serverKey, authMessage)
        val proofB64 = Base64.getEncoder().encodeToString(proof)
        return "$withoutProof,p=$proofB64" to expectedServerSig
    }

    fun verifyServerFinal(
        serverFinal: String,
        expectedServerSig: ByteArray,
    ): Boolean {
        if (!serverFinal.startsWith("v=")) return false
        val actual =
            runCatching { Base64.getDecoder().decode(serverFinal.removePrefix("v=")) }
                .getOrNull() ?: return false
        return MessageDigest.isEqual(actual, expectedServerSig)
    }

    private fun pbkdf2HmacSha256(
        password: String,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun hmacSha256(
        key: ByteArray,
        data: ByteArray,
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
}
