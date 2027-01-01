package com.actionanand.vaultnest.wear

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

enum class WatchEntryOrigin { PHONE, WATCH }

internal const val WATCH_PASSWORD_LABEL_MAX_LENGTH = 24

data class WatchEntry(
    val id: String,
    val title: String,
    val username: String,
    val password: String,
    val updatedAt: String,
    val origin: WatchEntryOrigin = WatchEntryOrigin.PHONE,
)

data class PinResult(val success: Boolean, val waitMillis: Long = 0)

data class WatchAccessState(val configured: Boolean, val hasPin: Boolean, val requiresPin: Boolean)

internal enum class WatchSnapshotResult { APPLIED, ALREADY_APPLIED, STALE }

private data class WatchSnapshotCheckpoint(
    val sequence: Long,
    val nodeId: String,
    val requestId: String,
    val envelopeDigest: String,
    val completed: Boolean,
)

class WatchVaultRepository internal constructor(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val vaultFile = File(context.filesDir, "watch-vault-v1.enc")
    private val temporaryVaultFile = File(context.filesDir, "watch-vault-v1.tmp")
    private val checkpointFile = File(context.filesDir, "phone-snapshot-order.json")
    private val temporaryCheckpointFile = File(context.filesDir, "phone-snapshot-order.tmp")
    private val entryChanges = MutableStateFlow(0)
    val entryRevision = entryChanges.asStateFlow()

    @Synchronized
    fun entries(): List<WatchEntry> {
        if (!vaultFile.exists()) return emptyList()
        val plaintext = decryptAtRest(vaultFile.readBytes(), "watch-vault-records-v1")
        return WatchEntryCodec.decode(String(plaintext, StandardCharsets.UTF_8))
    }

    @Synchronized
    fun visibleEntries(unlocked: Boolean): List<WatchEntry> =
        if (!unlocked && accessState().requiresPin) emptyList() else entries()

    @Synchronized
    private fun replace(entries: List<WatchEntry>) {
        WatchPayloadValidator.validate(
            WatchProtocol.VERSION,
            entries,
            BuildConfig.WATCH_VAULT_MAX_TOTAL_ENTRIES,
        )
        WatchEntryCollection.validateLimits(
            entries,
            BuildConfig.WATCH_VAULT_MAX_ENTRIES,
            BuildConfig.WATCH_VAULT_MAX_LOCAL_ENTRIES,
        )
        val encrypted = encryptAtRest(
            WatchEntryCodec.encode(entries).toByteArray(StandardCharsets.UTF_8),
            "watch-vault-records-v1",
        )
        replaceFile(vaultFile, temporaryVaultFile, encrypted)
        entryChanges.update { it + 1 }
    }

    private fun replaceFile(file: File, temporary: File, contents: ByteArray) {
        try {
            FileOutputStream(temporary).use { output ->
                output.write(contents)
                output.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }

    private fun checkpoint(): WatchSnapshotCheckpoint? {
        if (!checkpointFile.exists()) return null
        val value = JSONObject(checkpointFile.readText())
        return WatchSnapshotCheckpoint(
            WatchWirePayload.sequence(value),
            value.get("nodeId") as String,
            value.get("requestId") as String,
            value.get("envelopeDigest") as String,
            value.get("completed") as Boolean,
        )
    }

    private fun saveCheckpoint(checkpoint: WatchSnapshotCheckpoint) {
        val contents = JSONObject()
            .put("sequence", checkpoint.sequence)
            .put("nodeId", checkpoint.nodeId)
            .put("requestId", checkpoint.requestId)
            .put("envelopeDigest", checkpoint.envelopeDigest)
            .put("completed", checkpoint.completed)
        replaceFile(checkpointFile, temporaryCheckpointFile, contents.toString().encodeToByteArray())
    }

    @Synchronized
    internal fun lastPhoneSequence(): Long = checkpoint()?.sequence ?: 0

    @Synchronized
    internal fun applyOrderedPhoneSnapshot(
        sequence: Long,
        nodeId: String,
        requestId: String,
        encryptedEnvelope: ByteArray,
        entries: List<WatchEntry>?,
        pinRequired: Boolean,
    ): WatchSnapshotResult {
        require(sequence > 0)
        val previous = checkpoint()
        if (previous != null && sequence < previous.sequence) return WatchSnapshotResult.STALE
        val digest = MessageDigest.getInstance("SHA-256").digest(encryptedEnvelope)
        val next = WatchSnapshotCheckpoint(
            sequence, nodeId, requestId, Base64.encodeToString(digest, Base64.NO_WRAP), completed = false,
        )
        if (previous?.sequence == sequence) {
            if (previous.copy(completed = false) != next) return WatchSnapshotResult.STALE
            if (previous.completed) return WatchSnapshotResult.ALREADY_APPLIED
        } else {
            // Reserve before changing records. An interrupted write can only resume with the same envelope or a newer sequence.
            saveCheckpoint(next)
        }
        if (entries == null) clearPhoneEntries() else applyPhoneSnapshot(entries, pinRequired)
        saveCheckpoint(next.copy(completed = true))
        return WatchSnapshotResult.APPLIED
    }

    @Synchronized
    private fun clearEntries() {
        if (vaultFile.exists()) check(vaultFile.delete()) { "Watch Vault could not be erased" }
        entryChanges.update { it + 1 }
    }

    @Synchronized
    fun replacePhoneEntries(entries: List<WatchEntry>) {
        val current = this.entries()
        val merged = WatchEntryCollection.mergePhoneEntries(
            current,
            entries,
            BuildConfig.WATCH_VAULT_MAX_ENTRIES,
            BuildConfig.WATCH_VAULT_MAX_LOCAL_ENTRIES,
        )
        val currentPhoneEntries = current.filter { it.origin == WatchEntryOrigin.PHONE }
        val mergedPhoneEntries = merged.filter { it.origin == WatchEntryOrigin.PHONE }
        if (mergedPhoneEntries != currentPhoneEntries) replace(merged)
    }

    @Synchronized
    fun clearPhoneEntries() {
        val current = entries()
        val remaining = WatchEntryCollection.clearPhoneEntries(current)
        if (remaining.size != current.size) replace(remaining)
    }

    @Synchronized
    fun addWatchEntry(entry: WatchEntry, storageNoticeAccepted: Boolean = false) {
        check(hasPin()) { "Create a Watch PIN before saving a watch-only password." }
        replace(
            WatchEntryCollection.addLocalEntry(
                entries(),
                entry,
                BuildConfig.WATCH_VAULT_MAX_ENTRIES,
                BuildConfig.WATCH_VAULT_MAX_LOCAL_ENTRIES,
            ),
        )
        if (storageNoticeAccepted) preferences.edit().putBoolean(LOCAL_STORAGE_NOTICE, true).apply()
    }

    fun localStorageNoticeAcknowledged(): Boolean = preferences.getBoolean(LOCAL_STORAGE_NOTICE, false)

    @Synchronized
    fun deleteWatchEntry(id: String) {
        check(hasPin()) { "A Watch PIN is required." }
        val current = entries()
        val remaining = WatchEntryCollection.deleteLocalEntry(current, id)
        check(remaining.size < current.size) { "Only watch-only entries can be deleted here." }
        replace(remaining)
    }

    fun renameWatchEntry(id: String, label: String) {
        val title = label.trim()
        require(title.isNotEmpty() && title.length <= WATCH_PASSWORD_LABEL_MAX_LENGTH) { "Invalid label" }
        editWatchEntry(id) { it.copy(title = title) }
    }

    fun regenerateWatchPassword(id: String) {
        editWatchEntry(id) { entry -> entry.copy(password = WatchPasswordGenerator.generate()) }
    }

    @Synchronized
    private fun editWatchEntry(id: String, edit: (WatchEntry) -> WatchEntry) {
        check(hasPin()) { "A Watch PIN is required." }
        val current = entries()
        val index = current.indexOfFirst { it.id == id && it.origin == WatchEntryOrigin.WATCH }
        check(index >= 0) { "Only watch-only entries can be edited here." }
        val updated = edit(current[index])
        if (updated == current[index]) return
        replace(current.toMutableList().apply {
            this[index] = updated.copy(updatedAt = Instant.now().toString())
        })
    }

    private fun hasPin(): Boolean = preferences.contains(PIN_HASH) && preferences.contains(PIN_SALT)

    @Synchronized
    fun accessState(): WatchAccessState {
        val hasPin = hasPin()
        val requiresPin = hasPin || preferences.getBoolean(PIN_REQUIRED, true) ||
            runCatching { entries().any { it.origin == WatchEntryOrigin.WATCH } }.getOrDefault(true)
        return WatchAccessState(preferences.contains(PIN_REQUIRED), hasPin, requiresPin)
    }

    @Synchronized
    fun applyPhoneSnapshot(entries: List<WatchEntry>, pinRequired: Boolean) {
        // Enable protection before displaying any newly synced records.
        if (pinRequired) setPhonePinPreference(true)
        replacePhoneEntries(entries)
        if (!pinRequired) setPhonePinPreference(false)
    }

    private fun setPhonePinPreference(required: Boolean) {
        if (!preferences.contains(PIN_REQUIRED) || preferences.getBoolean(PIN_REQUIRED, true) != required) {
            check(preferences.edit().putBoolean(PIN_REQUIRED, required).commit()) {
                "Watch PIN preference could not be saved."
            }
        }
    }

    fun registerChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        preferences.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
    }

    @Synchronized
    fun setupPin(pin: String) {
        check(!hasPin()) { "The Watch PIN is already configured." }
        require(pin.matches(Regex("\\d{4,6}"))) { "PIN must contain 4 to 6 digits" }
        val salt = ByteArray(16).also(RANDOM::nextBytes)
        val hash = PinHasher.hash(pin.toCharArray(), salt)
        check(preferences.edit()
            .putString(PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(PIN_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putInt(PIN_FAILURES, 0)
            .remove(PIN_LOCK_UNTIL)
            .putBoolean(PIN_REQUIRED, true)
            .commit()) { "Watch PIN could not be persisted" }
    }

    @Synchronized
    fun verifyPin(pin: String): PinResult {
        val now = System.currentTimeMillis()
        val lockUntil = preferences.getLong(PIN_LOCK_UNTIL, 0)
        if (lockUntil > now) return PinResult(false, lockUntil - now)
        val salt = preferences.getString(PIN_SALT, null)?.let { Base64.decode(it, Base64.NO_WRAP) }
            ?: return PinResult(false)
        val expected = preferences.getString(PIN_HASH, null)?.let { Base64.decode(it, Base64.NO_WRAP) }
            ?: return PinResult(false)
        if (PinHasher.matches(pin.toCharArray(), salt, expected)) {
            preferences.edit().putInt(PIN_FAILURES, 0).remove(PIN_LOCK_UNTIL).apply()
            return PinResult(true)
        }
        val failures = preferences.getInt(PIN_FAILURES, 0) + 1
        val delay = if (failures >= 5) {
            val level = ((failures - 5) / 3).coerceAtMost(7)
            (30_000L * (1L shl level)).coerceAtMost(3_600_000L)
        } else 0L
        preferences.edit().putInt(PIN_FAILURES, failures).apply {
            if (delay > 0) putLong(PIN_LOCK_UNTIL, now + delay)
        }.apply()
        return PinResult(false, delay)
    }

    @Synchronized
    fun resetAll() {
        clearEntries()
        if (checkpointFile.exists()) check(checkpointFile.delete()) { "Watch sync state could not be erased" }
        preferences.edit().clear().apply()
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        listOf(AT_REST_ALIAS, PAIR_WRAP_ALIAS).forEach { alias ->
            if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        }
    }

    fun storePhonePublicKey(nodeId: String, encoded: ByteArray) {
        val preference = "$PHONE_KEY_PREFIX$nodeId"
        if (preferences.getString(preference, null) == Base64.encodeToString(encoded, Base64.NO_WRAP)) return
        val key = java.security.KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encoded))
        preferences.edit().putString(preference, Base64.encodeToString(key.encoded, Base64.NO_WRAP)).apply()
    }

    @Synchronized
    fun ownTransportPublicKey(): PublicKey {
        val encoded = preferences.getString(PAIR_PUBLIC, null)
        if (encoded == null || !preferences.contains(PAIR_PRIVATE)) return ownTransportKeyPair().public
        return java.security.KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(Base64.decode(encoded, Base64.NO_WRAP)),
        )
    }

    @Synchronized
    fun ownTransportKeyPair(): KeyPair {
        val publicValue = preferences.getString(PAIR_PUBLIC, null)
        val privateValue = preferences.getString(PAIR_PRIVATE, null)
        if (publicValue != null && privateValue != null) {
            val factory = java.security.KeyFactory.getInstance("EC")
            val publicKey = factory.generatePublic(X509EncodedKeySpec(Base64.decode(publicValue, Base64.NO_WRAP)))
            val privateBytes = decryptWithKey(
                Base64.decode(privateValue, Base64.NO_WRAP),
                key(PAIR_WRAP_ALIAS),
                "watch-pair-private-v1",
            )
            val privateKey = factory.generatePrivate(PKCS8EncodedKeySpec(privateBytes))
            return KeyPair(publicKey, privateKey)
        }
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"), RANDOM)
        val pair = generator.generateKeyPair()
        preferences.edit()
            .putString(PAIR_PUBLIC, Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP))
            .putString(
                PAIR_PRIVATE,
                Base64.encodeToString(
                    encryptWithKey(pair.private.encoded, key(PAIR_WRAP_ALIAS), "watch-pair-private-v1"),
                    Base64.NO_WRAP,
                ),
            )
            .apply()
        return pair
    }

    fun phonePublicKey(nodeId: String): PublicKey? = runCatching {
        val encoded = preferences.getString("$PHONE_KEY_PREFIX$nodeId", null) ?: return null
        java.security.KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(Base64.decode(encoded, Base64.NO_WRAP)),
        )
    }.getOrNull()

    fun decryptTransport(path: String, nodeId: String, envelopeBytes: ByteArray): ByteArray {
        val peer = phonePublicKey(nodeId) ?: error("Untrusted phone")
        val own = ownTransportKeyPair()
        val envelope = JSONObject(String(envelopeBytes, StandardCharsets.UTF_8))
        require(envelope.getInt("version") == WatchProtocol.VERSION) { "Unsupported protocol" }
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(own.private)
        agreement.doPhase(peer, true)
        val derived = deriveTransportKey(agreement.generateSecret(), own.public.encoded, peer.encoded)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(derived, "AES"),
            GCMParameterSpec(128, Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)),
        )
        cipher.updateAAD("$path:${WatchProtocol.VERSION}".toByteArray(StandardCharsets.UTF_8))
        return cipher.doFinal(Base64.decode(envelope.getString("ciphertext"), Base64.NO_WRAP))
    }

    private fun encryptAtRest(plaintext: ByteArray, aad: String): ByteArray =
        encryptWithKey(plaintext, key(AT_REST_ALIAS), aad)

    private fun decryptAtRest(envelope: ByteArray, aad: String): ByteArray =
        decryptWithKey(envelope, key(AT_REST_ALIAS), aad)

    private fun encryptWithKey(plaintext: ByteArray, key: SecretKey, aad: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad.toByteArray(StandardCharsets.UTF_8))
        return JSONObject()
            .put("version", 1)
            .put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .put("ciphertext", Base64.encodeToString(cipher.doFinal(plaintext), Base64.NO_WRAP))
            .toString().toByteArray(StandardCharsets.UTF_8)
    }

    private fun decryptWithKey(envelopeBytes: ByteArray, key: SecretKey, aad: String): ByteArray {
        val envelope = JSONObject(String(envelopeBytes, StandardCharsets.UTF_8))
        require(envelope.getInt("version") == 1) { "Unsupported encrypted record" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            key,
            GCMParameterSpec(128, Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)),
        )
        cipher.updateAAD(aad.toByteArray(StandardCharsets.UTF_8))
        return cipher.doFinal(Base64.decode(envelope.getString("ciphertext"), Base64.NO_WRAP))
    }

    private fun key(alias: String): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private fun deriveTransportKey(secret: ByteArray, first: ByteArray, second: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("vault-nest-watch-transport-v1".toByteArray(StandardCharsets.UTF_8))
        digest.update(secret)
        if (compare(first, second) <= 0) { digest.update(first); digest.update(second) }
        else { digest.update(second); digest.update(first) }
        return digest.digest()
    }

    private fun compare(first: ByteArray, second: ByteArray): Int {
        for (index in 0 until minOf(first.size, second.size)) {
            val comparison = (first[index].toInt() and 0xff).compareTo(second[index].toInt() and 0xff)
            if (comparison != 0) return comparison
        }
        return first.size.compareTo(second.size)
    }

    companion object {
        @Volatile
        private var instance: WatchVaultRepository? = null

        fun getInstance(context: Context): WatchVaultRepository =
            instance ?: synchronized(this) {
                instance ?: WatchVaultRepository(context.applicationContext).also { instance = it }
            }

        private const val PREFERENCES = "vault_nest_wear_v1"
        private const val PIN_SALT = "pin_salt"
        private const val PIN_HASH = "pin_hash"
        private const val PIN_FAILURES = "pin_failures"
        private const val PIN_LOCK_UNTIL = "pin_lock_until"
        private const val PIN_REQUIRED = "pin_required"
        private const val LOCAL_STORAGE_NOTICE = "local_storage_notice"
        private const val PAIR_PUBLIC = "pair_public"
        private const val PAIR_PRIVATE = "pair_private"
        private const val PHONE_KEY_PREFIX = "phone_key_"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val AT_REST_ALIAS = "vault_nest_wear_at_rest_v1"
        private const val PAIR_WRAP_ALIAS = "vault_nest_wear_pair_wrap_v1"
        private val RANDOM = SecureRandom()
    }
}

object WatchProtocol {
    const val VERSION = 3
    const val MAX_MESSAGE_BYTES = 100 * 1024
    const val MAX_PAIR_BYTES = 1024
    const val PAIR_REQUEST = "/vaultnest/watch/pair/request"
    const val PAIR_PUBLIC_KEY = "/vaultnest/watch/pair/public-key"
    const val SYNC = "/vaultnest/watch/sync"
    const val CLEAR = "/vaultnest/watch/clear"
    const val ACK = "/vaultnest/watch/ack"
}
