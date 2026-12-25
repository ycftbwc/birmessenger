package com.birmessenger.protocol.sms

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.whispersystems.libsignal.IdentityKey
import org.whispersystems.libsignal.IdentityKeyPair
import org.whispersystems.libsignal.InvalidKeyIdException
import org.whispersystems.libsignal.SessionBuilder
import org.whispersystems.libsignal.SessionCipher
import org.whispersystems.libsignal.SignalProtocolAddress
import org.whispersystems.libsignal.ecc.Curve
import org.whispersystems.libsignal.fingerprint.NumericFingerprintGenerator
import org.whispersystems.libsignal.protocol.CiphertextMessage
import org.whispersystems.libsignal.protocol.PreKeySignalMessage
import org.whispersystems.libsignal.protocol.SignalMessage
import org.whispersystems.libsignal.state.IdentityKeyStore
import org.whispersystems.libsignal.state.PreKeyBundle
import org.whispersystems.libsignal.state.PreKeyRecord
import org.whispersystems.libsignal.state.SessionRecord
import org.whispersystems.libsignal.state.SignalProtocolStore
import org.whispersystems.libsignal.state.SignedPreKeyRecord
import org.whispersystems.libsignal.state.impl.InMemorySignalProtocolStore
import org.whispersystems.libsignal.util.KeyHelper
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class SmsKeyExchangeBundle(
    val registrationId: Int,
    val deviceId: Int,
    val preKeyId: Int,
    val preKeyPublicB64: String,
    val signedPreKeyId: Int,
    val signedPreKeyPublicB64: String,
    val signedPreKeySigB64: String,
    val identityKeyB64: String,
)

@Serializable
private data class SerializedSignalState(
    val identityKeyPairB64: String,
    val registrationId: Int,
    val preKeys: Map<Int, String>,
    val signedPreKeys: Map<Int, String>,
    val sessions: Map<String, String>,
    val identities: Map<String, String>,
)

data class SignalEncryptedPacket(
    val isPreKeyMessage: Boolean,
    val ciphertext: ByteArray,
)

data class EncryptedMmsBlob(
    val ciphertext: ByteArray,
    val keyB64: String,
    val ivB64: String,
    val sha256Hex: String,
)

/**
 * File-backed (or in-memory for JVM tests) Signal Protocol Double Ratchet store for
 * SMSecure/Silence v3 and DekuSMS end-to-end encrypted messaging.
 */
class FileSignalProtocolStore private constructor(
    private val delegate: InMemorySignalProtocolStore,
    private val stateFile: File?,
) : SignalProtocolStore {
    private val preKeys = mutableMapOf<Int, ByteArray>()
    private val signedPreKeys = mutableMapOf<Int, ByteArray>()
    private val sessions = mutableMapOf<String, ByteArray>()
    private val identities = mutableMapOf<String, ByteArray>()

    @Synchronized
    override fun getIdentityKeyPair(): IdentityKeyPair = delegate.identityKeyPair

    @Synchronized
    override fun getLocalRegistrationId(): Int = delegate.localRegistrationId

    @Synchronized
    override fun saveIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
    ): Boolean {
        val changed = delegate.saveIdentity(address, identityKey)
        identities[addrKey(address)] = identityKey.serialize()
        persist()
        return changed
    }

    @Synchronized
    override fun isTrustedIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
        direction: IdentityKeyStore.Direction,
    ): Boolean = delegate.isTrustedIdentity(address, identityKey, direction)

    @Synchronized
    override fun getIdentity(address: SignalProtocolAddress): IdentityKey? = delegate.getIdentity(address)

    @Synchronized
    override fun loadPreKey(preKeyId: Int): PreKeyRecord = delegate.loadPreKey(preKeyId)

    @Synchronized
    override fun storePreKey(
        preKeyId: Int,
        record: PreKeyRecord,
    ) {
        delegate.storePreKey(preKeyId, record)
        preKeys[preKeyId] = record.serialize()
        persist()
    }

    @Synchronized
    override fun containsPreKey(preKeyId: Int): Boolean = delegate.containsPreKey(preKeyId)

    @Synchronized
    override fun removePreKey(preKeyId: Int) {
        delegate.removePreKey(preKeyId)
        preKeys.remove(preKeyId)
        persist()
    }

    @Synchronized
    override fun loadSession(address: SignalProtocolAddress): SessionRecord = delegate.loadSession(address)

    @Synchronized
    override fun getSubDeviceSessions(name: String): List<Int> = delegate.getSubDeviceSessions(name)

    @Synchronized
    override fun storeSession(
        address: SignalProtocolAddress,
        record: SessionRecord,
    ) {
        delegate.storeSession(address, record)
        sessions[addrKey(address)] = record.serialize()
        persist()
    }

    @Synchronized
    override fun containsSession(address: SignalProtocolAddress): Boolean = delegate.containsSession(address)

    @Synchronized
    override fun deleteSession(address: SignalProtocolAddress) {
        delegate.deleteSession(address)
        sessions.remove(addrKey(address))
        persist()
    }

    @Synchronized
    override fun deleteAllSessions(name: String) {
        delegate.deleteAllSessions(name)
        sessions.keys.removeAll { it.startsWith("$name:") }
        persist()
    }

    @Synchronized
    override fun loadSignedPreKey(signedPreKeyId: Int): SignedPreKeyRecord =
        delegate.loadSignedPreKey(signedPreKeyId)

    @Synchronized
    override fun loadSignedPreKeys(): List<SignedPreKeyRecord> = delegate.loadSignedPreKeys()

    @Synchronized
    override fun storeSignedPreKey(
        signedPreKeyId: Int,
        record: SignedPreKeyRecord,
    ) {
        delegate.storeSignedPreKey(signedPreKeyId, record)
        signedPreKeys[signedPreKeyId] = record.serialize()
        persist()
    }

    @Synchronized
    override fun containsSignedPreKey(signedPreKeyId: Int): Boolean =
        delegate.containsSignedPreKey(signedPreKeyId)

    @Synchronized
    override fun removeSignedPreKey(signedPreKeyId: Int) {
        delegate.removeSignedPreKey(signedPreKeyId)
        signedPreKeys.remove(signedPreKeyId)
        persist()
    }

    private fun addrKey(address: SignalProtocolAddress): String = "${address.name}:${address.deviceId}"

    private fun persist() {
        val file = stateFile ?: return
        val enc = Base64.getEncoder()
        val payload =
            SerializedSignalState(
                identityKeyPairB64 = enc.encodeToString(delegate.identityKeyPair.serialize()),
                registrationId = delegate.localRegistrationId,
                preKeys = preKeys.mapValues { enc.encodeToString(it.value) },
                signedPreKeys = signedPreKeys.mapValues { enc.encodeToString(it.value) },
                sessions = sessions.mapValues { enc.encodeToString(it.value) },
                identities = identities.mapValues { enc.encodeToString(it.value) },
            )
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(payload))
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun loadOrCreate(stateFile: File?): FileSignalProtocolStore {
            val loaded =
                stateFile
                    ?.takeIf { it.exists() }
                    ?.let { runCatching { json.decodeFromString<SerializedSignalState>(it.readText()) }.getOrNull() }
            if (loaded != null) {
                return restore(loaded, stateFile)
            }
            val identity = KeyHelper.generateIdentityKeyPair()
            val regId = KeyHelper.generateRegistrationId(false)
            val mem = InMemorySignalProtocolStore(identity, regId)
            val store = FileSignalProtocolStore(mem, stateFile)
            KeyHelper.generatePreKeys(1, INITIAL_PREKEY_COUNT).forEach { store.storePreKey(it.id, it) }
            val signedPreKey = KeyHelper.generateSignedPreKey(identity, 1)
            store.storeSignedPreKey(signedPreKey.id, signedPreKey)
            return store
        }

        private fun restore(
            loaded: SerializedSignalState,
            stateFile: File,
        ): FileSignalProtocolStore {
            val dec = Base64.getDecoder()
            val identity = IdentityKeyPair(dec.decode(loaded.identityKeyPairB64))
            val mem = InMemorySignalProtocolStore(identity, loaded.registrationId)
            val store = FileSignalProtocolStore(mem, stateFile)
            loaded.preKeys.forEach { (id, b64) ->
                val raw = dec.decode(b64)
                mem.storePreKey(id, PreKeyRecord(raw))
                store.preKeys[id] = raw
            }
            loaded.signedPreKeys.forEach { (id, b64) ->
                val raw = dec.decode(b64)
                mem.storeSignedPreKey(id, SignedPreKeyRecord(raw))
                store.signedPreKeys[id] = raw
            }
            loaded.sessions.forEach { (key, b64) ->
                val addr = parseAddr(key) ?: return@forEach
                val raw = dec.decode(b64)
                mem.storeSession(addr, SessionRecord(raw))
                store.sessions[key] = raw
            }
            loaded.identities.forEach { (key, b64) ->
                val addr = parseAddr(key) ?: return@forEach
                val raw = dec.decode(b64)
                mem.saveIdentity(addr, IdentityKey(raw, 0))
                store.identities[key] = raw
            }
            return store
        }

        private fun parseAddr(key: String): SignalProtocolAddress? {
            val idx = key.lastIndexOf(':')
            if (idx <= 0) return null
            val dev = key.substring(idx + 1).toIntOrNull() ?: return null
            return SignalProtocolAddress(key.substring(0, idx), dev)
        }

        private const val INITIAL_PREKEY_COUNT = 20
    }
}

/**
 * Signal Double Ratchet engine (X3DH + Double Ratchet + 60-digit NumericFingerprintGenerator)
 * shared by SMSecure/Silence v3 and DekuSMS formats.
 */
class SignalSmsRatchetEngine(
    private val localAddress: String,
    val store: FileSignalProtocolStore,
) {
    private val enc = Base64.getEncoder()
    private val dec = Base64.getDecoder()

    fun exportPreKeyBundle(): SmsKeyExchangeBundle {
        val preKey = loadFirstPreKey()
        val signedPreKey = store.loadSignedPreKeys().firstOrNull() ?: error("No signed pre-key available")
        return SmsKeyExchangeBundle(
            registrationId = store.localRegistrationId,
            deviceId = DEFAULT_DEVICE_ID,
            preKeyId = preKey.id,
            preKeyPublicB64 = enc.encodeToString(preKey.keyPair.publicKey.serialize()),
            signedPreKeyId = signedPreKey.id,
            signedPreKeyPublicB64 = enc.encodeToString(signedPreKey.keyPair.publicKey.serialize()),
            signedPreKeySigB64 = enc.encodeToString(signedPreKey.signature),
            identityKeyB64 = enc.encodeToString(store.identityKeyPair.publicKey.serialize()),
        )
    }

    fun processRemotePreKeyBundle(
        peerAddress: String,
        bundle: SmsKeyExchangeBundle,
    ) {
        val preKeyPub = Curve.decodePoint(dec.decode(bundle.preKeyPublicB64), 0)
        val signedPub = Curve.decodePoint(dec.decode(bundle.signedPreKeyPublicB64), 0)
        val identityKey = IdentityKey(dec.decode(bundle.identityKeyB64), 0)
        val remote =
            PreKeyBundle(
                bundle.registrationId,
                bundle.deviceId,
                bundle.preKeyId,
                preKeyPub,
                bundle.signedPreKeyId,
                signedPub,
                dec.decode(bundle.signedPreKeySigB64),
                identityKey,
            )
        SessionBuilder(store, SignalProtocolAddress(peerAddress, bundle.deviceId)).process(remote)
    }

    fun hasSession(peerAddress: String): Boolean =
        store.containsSession(SignalProtocolAddress(peerAddress, DEFAULT_DEVICE_ID))

    fun endSession(peerAddress: String) {
        store.deleteAllSessions(peerAddress)
    }

    fun encrypt(
        peerAddress: String,
        plaintext: ByteArray,
    ): SignalEncryptedPacket {
        val addr = SignalProtocolAddress(peerAddress, DEFAULT_DEVICE_ID)
        val msg = SessionCipher(store, addr).encrypt(plaintext)
        return SignalEncryptedPacket(
            isPreKeyMessage = msg.type == CiphertextMessage.PREKEY_TYPE,
            ciphertext = msg.serialize(),
        )
    }

    fun decrypt(
        peerAddress: String,
        packet: SignalEncryptedPacket,
    ): ByteArray {
        val addr = SignalProtocolAddress(peerAddress, DEFAULT_DEVICE_ID)
        val cipher = SessionCipher(store, addr)
        return if (packet.isPreKeyMessage) {
            cipher.decrypt(PreKeySignalMessage(packet.ciphertext))
        } else {
            cipher.decrypt(SignalMessage(packet.ciphertext))
        }
    }

    fun safetyNumber(peerAddress: String): String? {
        val peerIdentity = store.getIdentity(SignalProtocolAddress(peerAddress, DEFAULT_DEVICE_ID)) ?: return null
        val generator = NumericFingerprintGenerator(FINGERPRINT_ITERATIONS)
        val fp =
            generator.createFor(
                0,
                localAddress.toByteArray(Charsets.UTF_8),
                store.identityKeyPair.publicKey,
                peerAddress.toByteArray(Charsets.UTF_8),
                peerIdentity,
            )
        return fp.displayableFingerprint.displayText
    }

    private fun loadFirstPreKey(): PreKeyRecord {
        for (id in 1..MAX_PREKEY_SCAN) {
            try {
                return store.loadPreKey(id)
            } catch (_: InvalidKeyIdException) {
                continue
            }
        }
        val extra = KeyHelper.generatePreKeys(MAX_PREKEY_SCAN + 1, 1).first()
        store.storePreKey(extra.id, extra)
        return extra
    }

    companion object {
        const val DEFAULT_DEVICE_ID = 1
        private const val FINGERPRINT_ITERATIONS = 5200
        private const val MAX_PREKEY_SCAN = 100
    }
}

/**
 * Encrypts/decrypts MMS attachment blobs using ephemeral AES-256-GCM;
 * key/IV/SHA-256 travel inside the Signal Double Ratchet text envelope.
 */
object SmsEncryptedMmsCodec {
    private const val KEY_BYTES = 32
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val BYTE_MASK = 0xFF
    private val random = SecureRandom()

    fun encrypt(plaintext: ByteArray): EncryptedMmsBlob {
        val key = ByteArray(KEY_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(plaintext)
        val digest = MessageDigest.getInstance("SHA-256").digest(ct)
        val enc = Base64.getEncoder()
        return EncryptedMmsBlob(
            ciphertext = ct,
            keyB64 = enc.encodeToString(key),
            ivB64 = enc.encodeToString(iv),
            sha256Hex = digest.joinToString("") { "%02x".format(it.toInt() and BYTE_MASK) },
        )
    }

    fun decrypt(
        ciphertext: ByteArray,
        keyB64: String,
        ivB64: String,
        expectedSha256Hex: String? = null,
    ): ByteArray {
        if (!expectedSha256Hex.isNullOrBlank()) {
            val actual =
                MessageDigest
                    .getInstance("SHA-256")
                    .digest(ciphertext)
                    .joinToString("") { "%02x".format(it.toInt() and BYTE_MASK) }
            require(actual.equals(expectedSha256Hex, ignoreCase = true)) { "Encrypted MMS hash mismatch" }
        }
        val dec = Base64.getDecoder()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(dec.decode(keyB64), "AES"),
            GCMParameterSpec(TAG_BITS, dec.decode(ivB64)),
        )
        return cipher.doFinal(ciphertext)
    }
}
