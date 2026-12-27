package com.genzo.vpn.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

class SecureStore(context: Context) {
    private val appContext = context.applicationContext

    @Volatile
    private var cachedKey: SecretKey? = null

    @OptIn(ExperimentalEncodingApi::class)
    fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = cipher.iv + encrypted
        return Base64.Default.encode(combined)
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun decrypt(encoded: String): String {
        val combined = Base64.Default.decode(encoded)
        require(combined.size > 12) { "Повреждён зашифрованный payload" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, combined.copyOfRange(0, 12)))
        val plain = cipher.doFinal(combined, 12, combined.size - 12)
        return String(plain, Charsets.UTF_8)
    }

    private fun key(): SecretKey {
        cachedKey?.let { return it }
        // Avoid reopening Android Keystore for every profile during a bulk
        // import. The key remains backed by Android Keystore; this is only an
        // in-memory reference for the lifetime of this repository.
        return synchronized(this) {
            cachedKey ?: loadOrCreateKey().also { cachedKey = it }
        }
    }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ALIAS = "genzo_profile_secrets_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
