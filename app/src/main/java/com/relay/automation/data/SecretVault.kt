package com.relay.automation.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES-256-GCM) vault for encrypting sensitive
 * credentials (cloud sync tokens, passphrases, secret workflow variables, and
 * the local webhook Bearer token) at rest.
 */
object SecretVault {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "relay_master_aes_gcm_v1"
    private const val PREFIX = "enc:v1:"
    private const val SECURITY_PREFS = "relay_security_vault"
    private const val KEY_WEBHOOK_TOKEN = "webhook_bearer_token"

    @Volatile
    private var cachedKey: SecretKey? = null

    private fun isAndroidRuntime(): Boolean =
        System.getProperty("java.vm.name")?.equals("Dalvik", ignoreCase = true) == true

    private fun getOrCreateKey(): SecretKey? {
        cachedKey?.let { return it }
        return synchronized(this) {
            cachedKey?.let { return@synchronized it }
            runCatching {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
                if (existing != null) {
                    cachedKey = existing
                    return@runCatching existing
                }
                val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                gen.init(spec)
                val fresh = gen.generateKey()
                cachedKey = fresh
                fresh
            }.getOrNull()
        }
    }

    fun encrypt(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        if (plaintext.startsWith(PREFIX)) return plaintext
        val key = getOrCreateKey()
        if (key == null) {
            if (isAndroidRuntime()) {
                throw SecurityException("Android Keystore unavailable; refusing to store secret in plaintext")
            }
            return plaintext
        }
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.getEncoder().encodeToString(iv)
            val ctB64 = Base64.getEncoder().encodeToString(ct)
            "$PREFIX$ivB64:$ctB64"
        }.getOrElse { err ->
            if (isAndroidRuntime()) {
                throw SecurityException("SecretVault encryption failed; refusing plaintext fallback", err)
            }
            plaintext
        }
    }

    fun decrypt(stored: String): String {
        if (stored.isEmpty() || !stored.startsWith(PREFIX)) return stored
        val key = getOrCreateKey() ?: return ""
        return runCatching {
            val parts = stored.removePrefix(PREFIX).split(":", limit = 2)
            if (parts.size != 2) return@runCatching ""
            val iv = Base64.getDecoder().decode(parts[0])
            val ct = Base64.getDecoder().decode(parts[1])
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun getOrCreateWebhookToken(context: Context): String {
        val sp = context.applicationContext.getSharedPreferences(SECURITY_PREFS, Context.MODE_PRIVATE)
        val existing = sp.getString(KEY_WEBHOOK_TOKEN, null)?.let { decrypt(it) }
        if (!existing.isNullOrBlank()) return existing
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val fresh = bytes.joinToString("") { "%02x".format(it) }
        sp.edit().putString(KEY_WEBHOOK_TOKEN, encrypt(fresh)).apply()
        return fresh
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        val ab = a.toByteArray(Charsets.UTF_8)
        val bb = b.toByteArray(Charsets.UTF_8)
        return ab.isNotEmpty() && MessageDigest.isEqual(ab, bb)
    }
}
