package com.birmessenger.core.security

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Pure PIN hashing helper (PBKDF2-HMAC-SHA256 with random 16-byte salt) testable on JVM.
 */
object PinHashCodec {
    private const val SALT_BYTES = 16
    private const val HASH_BITS = 256
    private const val ITERATIONS = 100_000
    private val random = SecureRandom()

    fun hashPin(pin: String): String {
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val derived = derive(pin, salt, ITERATIONS)
        val enc = Base64.getEncoder()
        return "$ITERATIONS:${enc.encodeToString(salt)}:${enc.encodeToString(derived)}"
    }

    fun verifyPin(
        pin: String,
        stored: String?,
    ): Boolean {
        if (stored.isNullOrBlank()) return false
        val parts = stored.split(':')
        if (parts.size != PART_COUNT) return false
        val iterations = parts[0].toIntOrNull() ?: return false
        val salt = runCatching { Base64.getDecoder().decode(parts[1]) }.getOrNull() ?: return false
        val expected = runCatching { Base64.getDecoder().decode(parts[2]) }.getOrNull() ?: return false
        val actual = derive(pin, salt, iterations)
        return MessageDigest.isEqual(expected, actual)
    }

    private fun derive(
        pin: String,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, HASH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private const val PART_COUNT = 3
}

/**
 * Local-only security & privacy preferences: biometric/PIN app lock, FLAG_SECURE,
 * and SMS/call local number blocklist.
 */
class AppLockPreferences(
    context: Context,
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _biometricLockEnabled = MutableStateFlow(prefs.getBoolean(KEY_BIOMETRIC, false))
    val biometricLockEnabled: StateFlow<Boolean> = _biometricLockEnabled.asStateFlow()

    private val _flagSecureEnabled = MutableStateFlow(prefs.getBoolean(KEY_FLAG_SECURE, false))
    val flagSecureEnabled: StateFlow<Boolean> = _flagSecureEnabled.asStateFlow()

    private val _hasPin = MutableStateFlow(!prefs.getString(KEY_PIN_HASH, null).isNullOrBlank())
    val hasPin: StateFlow<Boolean> = _hasPin.asStateFlow()

    private val _blockedNumbers =
        MutableStateFlow(prefs.getStringSet(KEY_BLOCKED, emptySet())?.toSet().orEmpty())
    val blockedNumbers: StateFlow<Set<String>> = _blockedNumbers.asStateFlow()

    fun setBiometricLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC, enabled).apply()
        _biometricLockEnabled.value = enabled
    }

    fun setFlagSecureEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FLAG_SECURE, enabled).apply()
        _flagSecureEnabled.value = enabled
    }

    fun setPin(pin: String) {
        require(pin.length >= MIN_PIN_LEN) { "PIN must be at least $MIN_PIN_LEN digits" }
        prefs.edit().putString(KEY_PIN_HASH, PinHashCodec.hashPin(pin)).apply()
        _hasPin.value = true
    }

    fun clearPin() {
        prefs.edit().remove(KEY_PIN_HASH).apply()
        _hasPin.value = false
    }

    fun verifyPin(pin: String): Boolean = PinHashCodec.verifyPin(pin, prefs.getString(KEY_PIN_HASH, null))

    fun isLockRequired(): Boolean = _biometricLockEnabled.value || _hasPin.value

    fun blockNumber(number: String) {
        val norm = normalizeNumber(number)
        if (norm.isEmpty()) return
        val next = _blockedNumbers.value + norm
        prefs.edit().putStringSet(KEY_BLOCKED, next).apply()
        _blockedNumbers.value = next
    }

    fun unblockNumber(number: String) {
        val norm = normalizeNumber(number)
        val next = _blockedNumbers.value - norm
        prefs.edit().putStringSet(KEY_BLOCKED, next).apply()
        _blockedNumbers.value = next
    }

    fun isBlocked(number: String): Boolean {
        val norm = normalizeNumber(number)
        return norm.isNotEmpty() && _blockedNumbers.value.contains(norm)
    }

    private fun normalizeNumber(raw: String): String = raw.filter { it.isDigit() || it == '+' }.trim()

    companion object {
        private const val PREFS_NAME = "birmessenger_security_prefs"
        private const val KEY_BIOMETRIC = "biometric_lock_enabled"
        private const val KEY_FLAG_SECURE = "flag_secure_enabled"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_BLOCKED = "blocked_numbers"
        private const val MIN_PIN_LEN = 4
    }
}
