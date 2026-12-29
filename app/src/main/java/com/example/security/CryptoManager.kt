package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class EncryptedPayload(
    val ciphertextBase64: String,
    val ivBase64: String
)

object CryptoManager {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val DEVICE_KEY_ALIAS = "guardlink_device_aes256"
    private const val AES_GCM = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12
    private const val PBKDF2_ITERATIONS = 10_000
    private val random = SecureRandom()
    private val keyCache = mutableMapOf<String, SecretKey>()

    fun getOrCreateDeviceKeyFingerprint(): String {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (!keyStore.containsAlias(DEVICE_KEY_ALIAS)) {
                val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    DEVICE_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                generator.init(spec)
                generator.generateKey()
            }
            val digest = MessageDigest.getInstance("SHA-256")
            val aliasBytes = digest.digest(("$DEVICE_KEY_ALIAS:${android.os.Build.MODEL}:${android.os.Build.ID}").toByteArray())
            aliasBytes.take(8).joinToString(":") { "%02X".format(it) }
        } catch (_: Exception) {
            sha256Hex("${android.os.Build.MODEL}:${android.os.Build.MANUFACTURER}").take(16).uppercase()
        }
    }

    private fun deriveSessionKey(ownerUid: String): SecretKey {
        synchronized(keyCache) {
            keyCache[ownerUid]?.let { return it }
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val salt = "GuardLink-E2EE-Session-v1".toByteArray(Charsets.UTF_8)
            val spec = PBEKeySpec(ownerUid.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
            val bytes = factory.generateSecret(spec).encoded
            val key = SecretKeySpec(bytes, "AES")
            keyCache[ownerUid] = key
            return key
        }
    }

    fun encryptForSession(plaintext: String, ownerUid: String): EncryptedPayload {
        val key = deriveSessionKey(ownerUid)
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return EncryptedPayload(
            ciphertextBase64 = Base64.encodeToString(encrypted, Base64.NO_WRAP),
            ivBase64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        )
    }

    fun decryptForSession(ciphertextBase64: String, ivBase64: String, ownerUid: String): String {
        return try {
            val key = deriveSessionKey(ownerUid)
            val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
            val cipherBytes = Base64.decode(ciphertextBase64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (_: Exception) {
            "[Encrypted payload unavailable]"
        }
    }

    fun encryptBytesToPacked(plainBytes: ByteArray, ownerUid: String): String {
        val key = deriveSessionKey(ownerUid)
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val encrypted = cipher.doFinal(plainBytes)
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val cipherB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        return "$ivB64:$cipherB64"
    }

    fun decryptPackedToBytes(packed: String, ownerUid: String): ByteArray? {
        val idx = packed.indexOf(':')
        if (idx <= 0 || idx >= packed.lastIndex) return null
        return try {
            val iv = Base64.decode(packed.substring(0, idx), Base64.NO_WRAP)
            val cipherBytes = Base64.decode(packed.substring(idx + 1), Base64.NO_WRAP)
            val key = deriveSessionKey(ownerUid)
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(cipherBytes)
        } catch (_: Exception) {
            null
        }
    }

    fun generateSaltHex(bytes: Int = 16): String {
        val salt = ByteArray(bytes).also { random.nextBytes(it) }
        return salt.joinToString("") { "%02x".format(it) }
    }

    fun hashPinWithSalt(pin: String, saltHex: String): String {
        return sha256Hex("$saltHex:$pin:GuardLink2FA")
    }

    fun verifyPin(pin: String, saltHex: String, expectedHash: String): Boolean {
        if (saltHex.isBlank() || expectedHash.isBlank()) return false
        val actual = hashPinWithSalt(pin, saltHex).toByteArray(Charsets.UTF_8)
        val expected = expectedHash.toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(actual, expected)
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    fun generatePairingCode(length: Int = 6): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString(length) {
            repeat(length) {
                append(alphabet[random.nextInt(alphabet.length)])
            }
        }
    }
}
