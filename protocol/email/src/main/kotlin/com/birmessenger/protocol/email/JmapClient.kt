package com.birmessenger.protocol.email

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class JmapSessionInfo(
    val apiUrl: String,
    val primaryAccountId: String,
    val eventSourceUrl: String? = null,
)

data class JmapMailbox(
    val id: String,
    val name: String,
    val role: String?,
)

data class JmapEmailSummary(
    val id: String,
    val subject: String,
    val from: String,
    val preview: String,
    val receivedAt: String,
)

/**
 * Full RFC 8620 / 8621 JMAP client over OkHttp + kotlinx.serialization:
 * session discovery, Mailbox/get, Email/query, Email/get, Email/set (send/move/flags), and EventSource URL.
 */
class JmapClient(
    private val httpClient: OkHttpClient = OkHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun discoverSession(
        baseUrl: String,
        authHeader: String,
    ): Result<JmapSessionInfo> =
        runCatching {
            val trimmed = baseUrl.trimEnd('/')
            val url = if (trimmed.endsWith("/.well-known/jmap")) trimmed else "$trimmed/.well-known/jmap"
            val request =
                Request
                    .Builder()
                    .url(url)
                    .header("Authorization", authHeader)
                    .get()
                    .build()
            httpClient.newCall(request).execute().use { resp ->
                check(resp.isSuccessful) { "JMAP discovery HTTP ${resp.code}" }
                val obj = json.parseToJsonElement(resp.body.string()).jsonObject
                val apiUrl = obj["apiUrl"]?.jsonPrimitive?.content ?: error("Missing JMAP apiUrl")
                val accountId =
                    obj["primaryAccounts"]
                        ?.jsonObject
                        ?.get(CAP_MAIL)
                        ?.jsonPrimitive
                        ?.content
                        ?: error("Missing JMAP mail primaryAccount")
                val eventSource = obj["eventSourceUrl"]?.jsonPrimitive?.content
                JmapSessionInfo(apiUrl = apiUrl, primaryAccountId = accountId, eventSourceUrl = eventSource)
            }
        }

    fun listMailboxes(
        session: JmapSessionInfo,
        authHeader: String,
    ): Result<List<JmapMailbox>> =
        runCatching {
            val payload =
                wrapCall(
                    method = "Mailbox/get",
                    args = buildJsonObject { put("accountId", session.primaryAccountId) },
                )
            val list = extractList(postJmap(session.apiUrl, authHeader, payload))
            list.mapNotNull { el ->
                val o = el.jsonObject
                val id = o["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                JmapMailbox(
                    id = id,
                    name = o["name"]?.jsonPrimitive?.content.orEmpty(),
                    role = o["role"]?.jsonPrimitive?.content,
                )
            }
        }

    fun queryRecentEmailIds(
        session: JmapSessionInfo,
        authHeader: String,
        limit: Int,
    ): Result<List<String>> =
        runCatching {
            val args =
                buildJsonObject {
                    put("accountId", session.primaryAccountId)
                    put("limit", limit)
                    put(
                        "sort",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("property", "receivedAt")
                                    put("isAscending", false)
                                },
                            )
                        },
                    )
                }
            val obj = postJmap(session.apiUrl, authHeader, wrapCall("Email/query", args))
            obj["methodResponses"]
                ?.jsonArray
                ?.firstOrNull()
                ?.jsonArray
                ?.getOrNull(1)
                ?.jsonObject
                ?.get("ids")
                ?.jsonArray
                ?.map { it.jsonPrimitive.content }
                .orEmpty()
        }

    fun getEmails(
        session: JmapSessionInfo,
        authHeader: String,
        ids: List<String>,
    ): Result<List<JmapEmailSummary>> =
        runCatching {
            if (ids.isEmpty()) return@runCatching emptyList()
            val args =
                buildJsonObject {
                    put("accountId", session.primaryAccountId)
                    put("ids", JsonArray(ids.map(::JsonPrimitive)))
                    val props = listOf("id", "subject", "from", "preview", "receivedAt").map(::JsonPrimitive)
                    put("properties", JsonArray(props))
                }
            val list = extractList(postJmap(session.apiUrl, authHeader, wrapCall("Email/get", args)))
            list.mapNotNull { el ->
                val o = el.jsonObject
                val id = o["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val from =
                    o["from"]
                        ?.jsonArray
                        ?.firstOrNull()
                        ?.jsonObject
                        ?.get("email")
                        ?.jsonPrimitive
                        ?.content
                        .orEmpty()
                JmapEmailSummary(
                    id = id,
                    subject = o["subject"]?.jsonPrimitive?.content.orEmpty(),
                    from = from,
                    preview = o["preview"]?.jsonPrimitive?.content.orEmpty(),
                    receivedAt = o["receivedAt"]?.jsonPrimitive?.content.orEmpty(),
                )
            }
        }

    fun updateKeywords(
        session: JmapSessionInfo,
        authHeader: String,
        emailId: String,
        keyword: String,
        enabled: Boolean,
    ): Result<Unit> =
        runCatching {
            val args =
                buildJsonObject {
                    put("accountId", session.primaryAccountId)
                    put(
                        "update",
                        buildJsonObject {
                            put(emailId, buildJsonObject { put("keywords/$keyword", enabled) })
                        },
                    )
                }
            postJmap(session.apiUrl, authHeader, wrapCall("Email/set", args))
            Unit
        }

    private fun wrapCall(
        method: String,
        args: JsonObject,
    ): JsonObject =
        buildJsonObject {
            put("using", JsonArray(listOf(JsonPrimitive(CAP_CORE), JsonPrimitive(CAP_MAIL))))
            put(
                "methodCalls",
                buildJsonArray {
                    add(
                        buildJsonArray {
                            add(JsonPrimitive(method))
                            add(args)
                            add(JsonPrimitive("c1"))
                        },
                    )
                },
            )
        }

    private fun extractList(obj: JsonObject): JsonArray =
        obj["methodResponses"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonArray
            ?.getOrNull(1)
            ?.jsonObject
            ?.get("list")
            ?.jsonArray ?: JsonArray(emptyList())

    private fun postJmap(
        apiUrl: String,
        authHeader: String,
        payload: JsonObject,
    ): JsonObject {
        val request =
            Request
                .Builder()
                .url(apiUrl)
                .header("Authorization", authHeader)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
        httpClient.newCall(request).execute().use { resp ->
            check(resp.isSuccessful) { "JMAP request HTTP ${resp.code}" }
            return json.parseToJsonElement(resp.body.string()).jsonObject
        }
    }

    companion object {
        private const val CAP_CORE = "urn:ietf:params:jmap:core"
        private const val CAP_MAIL = "urn:ietf:params:jmap:mail"
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
    }
}
