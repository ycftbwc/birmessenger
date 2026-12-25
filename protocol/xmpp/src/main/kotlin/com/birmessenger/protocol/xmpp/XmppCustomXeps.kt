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

sealed interface Xep0393Span {
    data class Plain(
        val text: String,
    ) : Xep0393Span

    data class Bold(
        val text: String,
    ) : Xep0393Span

    data class Italic(
        val text: String,
    ) : Xep0393Span

    data class Strike(
        val text: String,
    ) : Xep0393Span

    data class Code(
        val text: String,
    ) : Xep0393Span

    data class Quote(
        val text: String,
    ) : Xep0393Span
}

object XmppCustomXeps {
    const val NS_OMEMO_2 = "urn:xmpp:omemo:2"
    const val NS_SCE = "urn:xmpp:sce:1"
    const val NS_REACTIONS = "urn:xmpp:reactions:0"
    const val NS_REPLY = "urn:xmpp:message-reply:0"
    const val NS_RETRACT = "urn:xmpp:message-retract:1"
    const val NS_CORRECT = "urn:xmpp:message-correct:0"
    const val NS_CHAT_MARKERS = "urn:xmpp:chat-markers:0"
    const val NS_JINGLE_MESSAGE = "urn:xmpp:jingle-message:0"
    const val NS_BOOKMARKS_2 = "urn:xmpp:bookmarks:1"
    const val NS_OCCUPANT_ID = "urn:xmpp:occupant-id:0"
    const val NS_JINGLE_FT = "urn:xmpp:jingle:apps:file-transfer:5"
    const val NS_MUJI = "urn:xmpp:jingle:muji:0"
    const val NS_CALL_INVITES = "urn:xmpp:call-invites:0"
    const val NS_PUSH = "urn:xmpp:push:0"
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

    fun buildSceEnvelopeXml(
        body: String,
        fromJid: String,
        toJid: String,
        timestampIso: String,
        rpad: String,
    ): String =
        "<envelope xmlns=\"$NS_SCE\">" +
            "<content><body>${escapeXml(body)}</body></content>" +
            "<rpad>${escapeXml(rpad)}</rpad>" +
            "<to jid=\"${escapeXml(toJid)}\"/>" +
            "<from jid=\"${escapeXml(fromJid)}\"/>" +
            "<time stamp=\"${escapeXml(timestampIso)}\"/>" +
            "</envelope>"

    fun extractBodyFromSceEnvelope(envelopeXml: String): String? {
        val match = Regex("<body>(.*?)</body>", RegexOption.DOT_MATCHES_ALL).find(envelopeXml) ?: return null
        return unescapeXml(match.groupValues[1])
    }

    fun buildOmemo2HeaderXml(
        sid: Int,
        ivBase64: String,
        payloadBase64: String,
    ): String =
        "<encrypted xmlns=\"$NS_OMEMO_2\">" +
            "<header sid=\"$sid\"><iv>${escapeXml(ivBase64)}</iv></header>" +
            "<payload>${escapeXml(payloadBase64)}</payload>" +
            "</encrypted>"

    fun buildBookmark2Xml(
        name: String,
        nick: String,
        autoJoin: Boolean,
    ): String =
        "<conference xmlns=\"$NS_BOOKMARKS_2\" name=\"${escapeXml(name)}\" autojoin=\"$autoJoin\">" +
            "<nick>${escapeXml(nick)}</nick>" +
            "</conference>"

    fun buildJingleFileTransferXml(
        fileName: String,
        sizeBytes: Long,
        mimeType: String,
        sha256Base64: String,
    ): String =
        "<description xmlns=\"$NS_JINGLE_FT\"><file>" +
            "<name>${escapeXml(fileName)}</name>" +
            "<size>$sizeBytes</size>" +
            "<media-type>${escapeXml(mimeType)}</media-type>" +
            "<hash xmlns=\"urn:xmpp:hashes:2\" algo=\"sha-256\">${escapeXml(sha256Base64)}</hash>" +
            "</file></description>"

    fun buildMujiInviteXml(
        mucJid: String,
        withVideo: Boolean,
    ): String {
        val media = if (withVideo) "video" else "audio"
        return "<invite xmlns=\"$NS_CALL_INVITES\" video=\"$withVideo\">" +
            "<jingle xmlns=\"$NS_MUJI\"><content name=\"$media\"/></jingle>" +
            "<external uri=\"xmpp:${escapeXml(mucJid)}?join\"/>" +
            "</invite>"
    }

    fun buildPushEnableXml(
        pushServiceJid: String,
        node: String,
    ): String = "<enable xmlns=\"$NS_PUSH\" jid=\"${escapeXml(pushServiceJid)}\" node=\"${escapeXml(node)}\"/>"

    fun parseXep0393Styling(text: String): List<Xep0393Span> {
        val out = mutableListOf<Xep0393Span>()
        text.lines().forEach { line ->
            if (line.startsWith("> ")) {
                out += Xep0393Span.Quote(line.removePrefix("> "))
            } else {
                out.addAll(parseInlineSpans(line))
            }
        }
        return out
    }

    private fun parseInlineSpans(line: String): List<Xep0393Span> {
        val pattern = Regex("(\\*[^*\\n]+\\*|_[^_\\n]+_|~[^~\\n]+~|`[^`\\n]+`)")
        val spans = mutableListOf<Xep0393Span>()
        var cursor = 0
        for (m in pattern.findAll(line)) {
            if (m.range.first > cursor) {
                spans += Xep0393Span.Plain(line.substring(cursor, m.range.first))
            }
            val token = m.value
            val inner = token.substring(1, token.length - 1)
            spans +=
                when (token.first()) {
                    '*' -> Xep0393Span.Bold(inner)
                    '_' -> Xep0393Span.Italic(inner)
                    '~' -> Xep0393Span.Strike(inner)
                    else -> Xep0393Span.Code(inner)
                }
            cursor = m.range.last + 1
        }
        if (cursor < line.length) spans += Xep0393Span.Plain(line.substring(cursor))
        return spans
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

    private fun unescapeXml(raw: String): String =
        raw
            .replace("&apos;", "'")
            .replace("&quot;", "\"")
            .replace("&gt;", ">")
            .replace("&lt;", "<")
            .replace("&amp;", "&")

    private const val HEX_RADIX = 16
}
