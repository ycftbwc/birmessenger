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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class JmapSessionInfo(
    val apiUrl: String,
    val primaryAccountId: String,
)

/**
 * Lightweight RFC 8620 / 8621 JMAP client over OkHttp + kotlinx.serialization.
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
            val url =
                if (trimmed.endsWith("/.well-known/jmap")) {
                    trimmed
                } else {
                    "$trimmed/.well-known/jmap"
                }
            val request =
                Request
                    .Builder()
                    .url(url)
                    .header("Authorization", authHeader)
                    .get()
                    .build()
            httpClient.newCall(request).execute().use { resp ->
                check(resp.isSuccessful) { "JMAP discovery HTTP ${resp.code}" }
                val body = resp.body.string()
                val obj = json.parseToJsonElement(body).jsonObject
                val apiUrl = obj["apiUrl"]?.jsonPrimitive?.content ?: error("Missing JMAP apiUrl")
                val accounts =
                    obj["primaryAccounts"]
                        ?.jsonObject
                        ?.get("urn:ietf:params:jmap:mail")
                        ?.jsonPrimitive
                        ?.content
                        ?: error("Missing JMAP mail primaryAccount")
                JmapSessionInfo(apiUrl = apiUrl, primaryAccountId = accounts)
            }
        }

    fun queryRecentEmailIds(
        session: JmapSessionInfo,
        authHeader: String,
        limit: Int,
    ): Result<List<String>> =
        runCatching {
            val payload =
                buildJsonObject {
                    put("using", JsonArray(listOf(JsonPrimitive(CAP_CORE), JsonPrimitive(CAP_MAIL))))
                    put(
                        "methodCalls",
                        buildJsonArray {
                            add(
                                buildJsonArray {
                                    add(JsonPrimitive("Email/query"))
                                    add(
                                        buildJsonObject {
                                            put("accountId", JsonPrimitive(session.primaryAccountId))
                                            put("limit", JsonPrimitive(limit))
                                            put(
                                                "sort",
                                                buildJsonArray {
                                                    add(
                                                        buildJsonObject {
                                                            put("property", JsonPrimitive("receivedAt"))
                                                            put("isAscending", JsonPrimitive(false))
                                                        },
                                                    )
                                                },
                                            )
                                        },
                                    )
                                    add(JsonPrimitive("q1"))
                                },
                            )
                        },
                    )
                }
            val obj = postJmap(session.apiUrl, authHeader, payload)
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
