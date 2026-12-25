package com.birmessenger.protocol.xmpp

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure Kotlin helpers for modern XMPP Compliance Suite (XEP-0479) extensions and OMEMO media.
 */
object XmppJidValidator {
    private val BARE_JID_REGEX = Regex("^[^@\\s/]+@[^@\\s/]+\\.[^@\\s/]+$")
    private val FULL_JID_REGEX = Regex("^[^@\\s/]+@[^@\\s/]+\\.[^@\\s/]+/[^\\s]+$")

    fun isValidBareJid(jid: String): Boolean = BARE_JID_REGEX.matches(jid.trim())

    fun isValidFullJid(jid: String): Boolean = FULL_JID_REGEX.matches(jid.trim())

    fun isValidJid(jid: String): Boolean = isValidBareJid(jid) || isValidFullJid(jid)

    fun toBareJid(jid: String): String = jid.trim().substringBefore('/')

    fun extractDomain(jid: String): String? {
        val bare = toBareJid(jid)
        val at = bare.indexOf('@')
        if (at <= 0 || at == bare.lastIndex) return null
        return bare.substring(at + 1).lowercase()
    }
}

object XmppCustomXeps {
    const val NS_OMEMO_2 = "urn:xmpp:omemo:2"
    const val NS_REACTIONS = "urn:xmpp:reactions:0"
    const val NS_REPLY = "urn:xmpp:message-reply:0"
    const val NS_RETRACT = "urn:xmpp:message-retract:1"
    const val NS_CORRECT = "urn:xmpp:message-correct:0"
    const val NS_CHAT_MARKERS = "urn:xmpp:chat-markers:0"
    const val NS_JINGLE_MESSAGE = "urn:xmpp:jingle-message:0"
    const val NS_HINTS = "urn:xmpp:hints"

    private const val AES_KEY_BYTES = 32
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val random = SecureRandom()

    data class EncryptedMediaPayload(
        val ciphertextAndTag: ByteArray,
        val key: ByteArray,
        val iv: ByteArray,
    ) {
        fun buildAesGcmUrl(httpsUploadUrl: String): String {
            require(httpsUploadUrl.startsWith("https://")) { "Upload URL must use HTTPS" }
            val fragment = (iv + key).joinToString("") { "%02x".format(it) }
            return httpsUploadUrl.replaceFirst("https://", "aesgcm://") + "#" + fragment
        }
    }

    data class AesGcmUrlParts(
        val httpsUrl: String,
        val iv: ByteArray,
        val key: ByteArray,
    )

    fun encryptAesGcmMedia(plaintext: ByteArray): EncryptedMediaPayload {
        val key = ByteArray(AES_KEY_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        return EncryptedMediaPayload(
            ciphertextAndTag = cipher.doFinal(plaintext),
            key = key,
            iv = iv,
        )
    }

    fun decryptAesGcmMedia(
        ciphertextAndTag: ByteArray,
        key: ByteArray,
        iv: ByteArray,
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertextAndTag)
    }

    fun parseAesGcmUrl(url: String): AesGcmUrlParts? {
        if (!url.startsWith("aesgcm://") || '#' !in url) return null
        val (base, fragment) = url.split('#', limit = 2)
        val expectedHexLen = (GCM_IV_BYTES + AES_KEY_BYTES) * 2
        if (fragment.length != expectedHexLen || !fragment.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            return null
        }
        val raw =
            ByteArray(GCM_IV_BYTES + AES_KEY_BYTES) { i ->
                fragment.substring(i * 2, i * 2 + 2).toInt(HEX_RADIX).toByte()
            }
        return AesGcmUrlParts(
            httpsUrl = base.replaceFirst("aesgcm://", "https://"),
            iv = raw.copyOfRange(0, GCM_IV_BYTES),
            key = raw.copyOfRange(GCM_IV_BYTES, raw.size),
        )
    }

    fun buildReactionsXml(
        targetMessageId: String,
        emojis: List<String>,
    ): String {
        val escId = escapeXml(targetMessageId)
        val body = emojis.joinToString("") { "<reaction>${escapeXml(it)}</reaction>" }
        return "<reactions id=\"$escId\" xmlns=\"$NS_REACTIONS\">$body</reactions>"
    }

    fun buildReplyXml(
        toJid: String,
        replyToId: String,
    ): String = "<reply to=\"${escapeXml(toJid)}\" id=\"${escapeXml(replyToId)}\" xmlns=\"$NS_REPLY\"/>"

    fun buildRetractXml(originId: String): String = "<retract id=\"${escapeXml(originId)}\" xmlns=\"$NS_RETRACT\"/>"

    fun buildJingleProposeXml(
        callId: String,
        withVideo: Boolean,
    ): String {
        val media = if (withVideo) "video" else "audio"
        return "<propose xmlns=\"$NS_JINGLE_MESSAGE\" id=\"${escapeXml(callId)}\">" +
            "<description xmlns=\"urn:xmpp:jingle:apps:rtp:1\" media=\"$media\"/>" +
            "</propose>"
    }

    fun buildJingleActionXml(
        action: String,
        callId: String,
    ): String {
        require(action in setOf("ringing", "proceed", "reject", "retract")) {
            "Unsupported JMI action: $action"
        }
        return "<$action xmlns=\"$NS_JINGLE_MESSAGE\" id=\"${escapeXml(callId)}\"/>"
    }

    private fun escapeXml(raw: String): String =
        raw
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    private const val HEX_RADIX = 16
}
