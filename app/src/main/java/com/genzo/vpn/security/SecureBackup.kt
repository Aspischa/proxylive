package com.genzo.vpn.security

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
object SecureBackup {
    private const val HEADER = "GENZO1"
    private const val ITERATIONS = 120_000

    @OptIn(ExperimentalEncodingApi::class)
    fun encrypt(plainText: String, password: String): String {
        require(password.length >= 8) { "Пароль копии должен содержать не менее 8 символов" }
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, passwordKey(password, salt), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return listOf(
            HEADER,
            encodeUrl(salt),
            encodeUrl(iv),
            encodeUrl(encrypted),
        ).joinToString(".")
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun decrypt(encoded: String, password: String): String {
        val parts = encoded.trim().split('.')
        require(parts.size == 4 && parts[0] == HEADER) { "Некорректный формат копии Genzo" }
        val salt = decodeUrl(parts[1])
        val iv = decodeUrl(parts[2])
        val encrypted = decodeUrl(parts[3])
        require(iv.size == 12) { "Повреждён вектор инициализации" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, passwordKey(password, salt), GCMParameterSpec(128, iv))
        val plain = runCatching { cipher.doFinal(encrypted) }
            .getOrElse { throw SecurityException("Неверный пароль или повреждённая копия") }
        return String(plain, Charsets.UTF_8)
    }

    private fun encodeUrl(value: ByteArray): String = Base64.UrlSafe.encode(value).trimEnd('=')

    private fun decodeUrl(value: String): ByteArray {
        val padded = value.padEnd((value.length + 3) / 4 * 4, '=')
        return Base64.UrlSafe.decode(padded)
    }

    private fun passwordKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec)
        spec.clearPassword()
        return SecretKeySpec(key.encoded, "AES")
    }
}
