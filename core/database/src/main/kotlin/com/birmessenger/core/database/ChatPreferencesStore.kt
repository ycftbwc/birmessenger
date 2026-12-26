package com.birmessenger.core.database

import android.content.Context
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.MessageId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Local-only WhatsApp-parity chat preferences stored outside Room so the v1 schema
 * stays unchanged: archives, starred messages, drafts, chat themes, disappearing
 * timers, read receipts toggle, and identity "About" bio.
 */
class ChatPreferencesStore(
    context: Context,
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _archivedConversationIds =
        MutableStateFlow(prefs.getStringSet(KEY_ARCHIVED, emptySet())?.toSet().orEmpty())
    val archivedConversationIds: StateFlow<Set<String>> = _archivedConversationIds.asStateFlow()

    private val _starredMessageIds =
        MutableStateFlow(prefs.getStringSet(KEY_STARRED, emptySet())?.toSet().orEmpty())
    val starredMessageIds: StateFlow<Set<String>> = _starredMessageIds.asStateFlow()

    private val _drafts = MutableStateFlow(decodeStringMap(prefs.getString(KEY_DRAFTS, null)))
    val drafts: StateFlow<Map<String, String>> = _drafts.asStateFlow()

    private val _defaultChatTheme = MutableStateFlow(prefs.getString(KEY_DEFAULT_THEME, DEFAULT_THEME) ?: DEFAULT_THEME)
    val defaultChatTheme: StateFlow<String> = _defaultChatTheme.asStateFlow()

    private val _perChatThemes = MutableStateFlow(decodeStringMap(prefs.getString(KEY_CHAT_THEMES, null)))
    val perChatThemes: StateFlow<Map<String, String>> = _perChatThemes.asStateFlow()

    private val _disappearingTimersSec = MutableStateFlow(decodeLongMap(prefs.getString(KEY_TIMERS, null)))
    val disappearingTimersSec: StateFlow<Map<String, Long>> = _disappearingTimersSec.asStateFlow()

    private val _readReceiptsEnabled = MutableStateFlow(prefs.getBoolean(KEY_READ_RECEIPTS, true))
    val readReceiptsEnabled: StateFlow<Boolean> = _readReceiptsEnabled.asStateFlow()

    private val _aboutBio = MutableStateFlow(prefs.getString(KEY_ABOUT_BIO, DEFAULT_BIO) ?: DEFAULT_BIO)
    val aboutBio: StateFlow<String> = _aboutBio.asStateFlow()

    fun setArchived(
        conversationId: ConversationId,
        archived: Boolean,
    ) {
        val next =
            if (archived) {
                _archivedConversationIds.value + conversationId.value
            } else {
                _archivedConversationIds.value - conversationId.value
            }
        prefs.edit().putStringSet(KEY_ARCHIVED, next).apply()
        _archivedConversationIds.value = next
    }

    fun toggleStarred(messageId: MessageId): Boolean {
        val id = messageId.value
        val nowStarred = id !in _starredMessageIds.value
        val next = if (nowStarred) _starredMessageIds.value + id else _starredMessageIds.value - id
        prefs.edit().putStringSet(KEY_STARRED, next).apply()
        _starredMessageIds.value = next
        return nowStarred
    }

    fun setDraft(
        conversationId: ConversationId,
        text: String,
    ) {
        val current = _drafts.value
        val next =
            if (text.isBlank()) {
                current - conversationId.value
            } else {
                current + (conversationId.value to text)
            }
        if (next == current) return
        prefs.edit().putString(KEY_DRAFTS, json.encodeToString(next)).apply()
        _drafts.value = next
    }

    fun setDefaultChatTheme(themeId: String) {
        prefs.edit().putString(KEY_DEFAULT_THEME, themeId).apply()
        _defaultChatTheme.value = themeId
    }

    fun setChatTheme(
        conversationId: ConversationId,
        themeId: String?,
    ) {
        val next =
            if (themeId == null) {
                _perChatThemes.value - conversationId.value
            } else {
                _perChatThemes.value + (conversationId.value to themeId)
            }
        prefs.edit().putString(KEY_CHAT_THEMES, json.encodeToString(next)).apply()
        _perChatThemes.value = next
    }

    fun setDisappearingTimer(
        conversationId: ConversationId,
        seconds: Long,
    ) {
        val next =
            if (seconds <= 0L) {
                _disappearingTimersSec.value - conversationId.value
            } else {
                _disappearingTimersSec.value + (conversationId.value to seconds)
            }
        prefs.edit().putString(KEY_TIMERS, json.encodeToString(next)).apply()
        _disappearingTimersSec.value = next
    }

    fun setReadReceiptsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_READ_RECEIPTS, enabled).apply()
        _readReceiptsEnabled.value = enabled
    }

    fun setAboutBio(bio: String) {
        val cleaned = bio.trim().ifEmpty { DEFAULT_BIO }
        prefs.edit().putString(KEY_ABOUT_BIO, cleaned).apply()
        _aboutBio.value = cleaned
    }

    private fun decodeStringMap(raw: String?): Map<String, String> =
        if (raw.isNullOrBlank()) {
            emptyMap()
        } else {
            runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
        }

    private fun decodeLongMap(raw: String?): Map<String, Long> =
        if (raw.isNullOrBlank()) {
            emptyMap()
        } else {
            runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())
        }

    companion object {
        private const val PREFS_NAME = "birmessenger_chat_prefs"
        private const val KEY_ARCHIVED = "archived_conversations"
        private const val KEY_STARRED = "starred_messages"
        private const val KEY_DRAFTS = "drafts_json"
        private const val KEY_DEFAULT_THEME = "default_chat_theme"
        private const val KEY_CHAT_THEMES = "per_chat_themes_json"
        private const val KEY_TIMERS = "disappearing_timers_json"
        private const val KEY_READ_RECEIPTS = "read_receipts_enabled"
        private const val KEY_ABOUT_BIO = "about_bio"
        private const val DEFAULT_THEME = "TEAL"
        private const val DEFAULT_BIO = "Hey there! I am using BirMessenger."
    }
}
