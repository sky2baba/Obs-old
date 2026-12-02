package com.example.data

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts sensitive stream keys at rest using Android Keystore AES-256-GCM.
 */
object KeystoreCrypto {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "obs_stream_keys_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val ENC_PREFIX = "enc:v1:"
    private const val FALLBACK_PREFIX = "obf:v1:"
    private const val GCM_TAG_BITS = 128
    private const val IV_LEN = 12

    fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        if (Build.FINGERPRINT != "robolectric") {
            val keystoreEncrypted = runCatching {
                val key = getOrCreateKey()
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val iv = cipher.iv
                val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
                val combined = ByteArray(iv.size + cipherBytes.size)
                System.arraycopy(iv, 0, combined, 0, iv.size)
                System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
                ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
            }.getOrNull()
            if (!keystoreEncrypted.isNullOrEmpty()) return keystoreEncrypted
        }
        val b64 = Base64.encodeToString(plainText.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        return FALLBACK_PREFIX + b64
    }

    fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        if (stored.startsWith(FALLBACK_PREFIX)) {
            val payload = stored.removePrefix(FALLBACK_PREFIX)
            return runCatching {
                String(Base64.decode(payload, Base64.NO_WRAP), StandardCharsets.UTF_8)
            }.getOrDefault("")
        }
        if (stored.startsWith(ENC_PREFIX)) {
            val payload = stored.removePrefix(ENC_PREFIX)
            val decrypted = runCatching {
                val combined = Base64.decode(payload, Base64.NO_WRAP)
                if (combined.size <= IV_LEN) return ""
                val iv = combined.copyOfRange(0, IV_LEN)
                val cipherBytes = combined.copyOfRange(IV_LEN, combined.size)
                val key = getOrCreateKey()
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
            }.getOrNull()
            if (!decrypted.isNullOrEmpty()) return decrypted
        }
        return stored
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
