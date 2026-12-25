package com.birmessenger.protocol.email

import org.jsoup.Jsoup
import org.jsoup.safety.Safelist

object EmailAddressValidator {
    private val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")

    fun isValid(email: String): Boolean = EMAIL_REGEX.matches(email.trim())
}

data class EmailThreadNode(
    val messageId: String,
    val subject: String,
    val inReplyTo: String? = null,
    val references: List<String> = emptyList(),
)

/**
 * JWZ-style conversation threading using Message-ID, In-Reply-To, References, and normalized subjects.
 */
object EmailThreadResolver {
    private val SUBJECT_PREFIX_REGEX = Regex("^(\\s*(re|fwd|fw)(\\[\\d+\\])?:\\s*)+", RegexOption.IGNORE_CASE)

    fun normalizeMessageId(raw: String?): String? =
        raw
            ?.trim()
            ?.removePrefix("<")
            ?.removeSuffix(">")
            ?.takeIf { it.isNotEmpty() }

    fun normalizeSubject(subject: String): String =
        subject
            .replace(SUBJECT_PREFIX_REGEX, "")
            .trim()
            .lowercase()

    fun assignThreads(messages: List<EmailThreadNode>): Map<String, String> {
        val parent = mutableMapOf<String, String>()
        val subjectRoot = mutableMapOf<String, String>()

        fun find(id: String): String {
            var cur = id
            while (parent[cur] != null && parent[cur] != cur) {
                cur = parent[cur]!!
            }
            return cur
        }

        fun union(
            a: String,
            b: String,
        ) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        messages.forEach { msg ->
            val id = normalizeMessageId(msg.messageId) ?: return@forEach
            parent.putIfAbsent(id, id)
            val chain =
                buildList {
                    msg.references.mapNotNull(::normalizeMessageId).forEach(::add)
                    normalizeMessageId(msg.inReplyTo)?.let(::add)
                }
            chain.forEach { ref ->
                parent.putIfAbsent(ref, ref)
                union(ref, id)
            }
            val normSubj = normalizeSubject(msg.subject)
            if (normSubj.isNotEmpty()) {
                val existing = subjectRoot[normSubj]
                if (existing == null) {
                    subjectRoot[normSubj] = find(id)
                } else {
                    union(existing, id)
                }
            }
        }
        return messages
            .mapNotNull { msg ->
                val id = normalizeMessageId(msg.messageId) ?: return@mapNotNull null
                id to find(id)
            }.toMap()
    }
}

data class SanitizedHtmlResult(
    val html: String,
    val blockedRemoteImageCount: Int,
)

/**
 * Sanitizes incoming HTML email bodies and blocks remote tracking images by default.
 */
object EmailHtmlSanitizer {
    private val EMAIL_SAFELIST: Safelist =
        Safelist
            .relaxed()
            .removeTags("iframe", "script", "object", "embed", "form", "style")
            .addAttributes("img", "alt", "data-blocked-remote")

    fun sanitize(
        rawHtml: String,
        allowRemoteImages: Boolean = false,
    ): SanitizedHtmlResult {
        val cleaned = Jsoup.clean(rawHtml, EMAIL_SAFELIST)
        val doc = Jsoup.parseBodyFragment(cleaned)
        val blocked = if (allowRemoteImages) 0 else stripRemoteImages(doc)
        return SanitizedHtmlResult(html = doc.body().html(), blockedRemoteImageCount = blocked)
    }

    private fun stripRemoteImages(doc: org.jsoup.nodes.Document): Int {
        var blocked = 0
        doc.select("img[src]").forEach { img ->
            val src = img.attr("src").trim().lowercase()
            val isRemote = src.startsWith("http://") || src.startsWith("https://")
            if (isRemote) {
                img.removeAttr("src")
                img.attr("data-blocked-remote", "true")
                if (!img.hasAttr("alt") || img.attr("alt").isBlank()) {
                    img.attr("alt", "[Remote image blocked]")
                }
                blocked += 1
            }
        }
        return blocked
    }
}
