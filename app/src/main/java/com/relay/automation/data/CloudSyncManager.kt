package com.relay.automation.data

import android.content.Context
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class RelayEncryptedEnvelope(
    val version: Int = 2,
    val alg: String = "AES-256-GCM+PBKDF2-SHA256",
    val iterations: Int = 600_000,
    val saltB64: String,
    val ivB64: String,
    val ciphertextB64: String
)

data class CloudSyncConfig(
    val provider: String = "GITHUB",
    val target: String = "",
    val filePath: String = "relay-backup.relay.enc",
    val token: String = "",
    val passphrase: String = "",
    val autoSync: Boolean = false
)

object CloudSyncManager {
    private const val PREFS = "relay_cloud_sync"
    private const val LEGACY_ITERATIONS = 100_000
    private const val MODERN_ITERATIONS = 600_000
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun loadConfig(context: Context): CloudSyncConfig {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return CloudSyncConfig(
            provider = sp.getString("provider", "GITHUB") ?: "GITHUB",
            target = sp.getString("target", "") ?: "",
            filePath = sp.getString("filePath", "relay-backup.relay.enc") ?: "relay-backup.relay.enc",
            token = SecretVault.decrypt(sp.getString("token", "") ?: ""),
            passphrase = SecretVault.decrypt(sp.getString("passphrase", "") ?: ""),
            autoSync = sp.getBoolean("autoSync", false)
        )
    }

    fun saveConfig(context: Context, cfg: CloudSyncConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("provider", cfg.provider)
            .putString("target", cfg.target.trim())
            .putString("filePath", cfg.filePath.trim().ifBlank { "relay-backup.relay.enc" })
            .putString("token", SecretVault.encrypt(cfg.token.trim()))
            .putString("passphrase", SecretVault.encrypt(cfg.passphrase))
            .putBoolean("autoSync", cfg.autoSync)
            .apply()
    }

    internal fun assertSafeWebDavUrl(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            throw SecurityException("WebDAV cloud sync requires https:// to protect credentials in transit")
        }
        RelayHttpClient.assertNotSelfWebhook(trimmed)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations.coerceIn(LEGACY_ITERATIONS, 1_000_000), 256)
        return try {
            val skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val keyBytes = skf.generateSecret(spec).encoded
            SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun encryptToEnvelope(plainJson: String, passphrase: String): String {
        if (passphrase.length < 8) throw IllegalArgumentException("Passphrase must be at least 8 characters")
        val rng = SecureRandom()
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val key = deriveKey(passphrase, salt, MODERN_ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val env = RelayEncryptedEnvelope(
            version = 2,
            iterations = MODERN_ITERATIONS,
            saltB64 = Base64.getEncoder().encodeToString(salt),
            ivB64 = Base64.getEncoder().encodeToString(iv),
            ciphertextB64 = Base64.getEncoder().encodeToString(ct)
        )
        return json.encodeToString(env)
    }

    fun decryptFromEnvelope(rawEnvelope: String, passphrase: String): String {
        if (passphrase.length < 4) throw IllegalArgumentException("Passphrase must be at least 4 characters")
        val env = json.decodeFromString<RelayEncryptedEnvelope>(rawEnvelope)
        val salt = Base64.getDecoder().decode(env.saltB64.trim())
        val iv = Base64.getDecoder().decode(env.ivB64.trim())
        val ct = Base64.getDecoder().decode(env.ciphertextB64.trim())
        val iters = if (env.version <= 1) LEGACY_ITERATIONS else env.iterations
        val key = deriveKey(passphrase, salt, iters)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        val plain = cipher.doFinal(ct)
        return String(plain, Charsets.UTF_8)
    }

    suspend fun pushEncryptedBackup(context: Context, plainJson: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = loadConfig(context)
            if (cfg.target.isBlank()) throw IllegalArgumentException("Set GitHub repo (owner/repo) or WebDAV URL first")
            val encrypted = encryptToEnvelope(plainJson, cfg.passphrase)

            if (cfg.provider == "GITHUB") {
                if (cfg.token.isBlank()) throw IllegalArgumentException("GitHub Personal Access Token required")
                val apiUrl = "https://api.github.com/repos/${cfg.target.trim('/')}/contents/${cfg.filePath.trimStart('/')}"
                val getReq = Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer ${cfg.token}")
                    .header("Accept", "application/vnd.github+json")
                    .get()
                    .build()
                var existingSha: String? = null
                RelayHttpClient.client.newCall(getReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = RelayHttpClient.readBoundedBody(resp)
                        existingSha = runCatching {
                            json.parseToJsonElement(body).jsonObject["sha"]?.jsonPrimitive?.content
                        }.getOrNull()
                    }
                }
                val contentB64 = Base64.getEncoder().encodeToString(encrypted.toByteArray(Charsets.UTF_8))
                val putBody = buildJsonObject {
                    put("message", "Relay encrypted backup sync")
                    put("content", contentB64)
                    if (!existingSha.isNullOrBlank()) put("sha", existingSha)
                }.toString()
                val putReq = Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer ${cfg.token}")
                    .header("Accept", "application/vnd.github+json")
                    .put(putBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                RelayHttpClient.client.newCall(putReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val err = RelayHttpClient.readBoundedBody(resp, 4096).take(200)
                        throw IllegalStateException("GitHub sync HTTP ${resp.code}: $err")
                    }
                }
                "Encrypted backup pushed to GitHub (${cfg.target}/${cfg.filePath})"
            } else {
                assertSafeWebDavUrl(cfg.target)
                val reqBuilder = Request.Builder()
                    .url(cfg.target)
                    .put(encrypted.toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (cfg.token.isNotBlank()) {
                    val headerVal = if (cfg.token.startsWith("Basic ") || cfg.token.startsWith("Bearer ")) {
                        cfg.token
                    } else {
                        "Bearer ${cfg.token}"
                    }
                    reqBuilder.header("Authorization", headerVal)
                }
                RelayHttpClient.client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("WebDAV PUT HTTP ${resp.code}")
                }
                "Encrypted backup pushed to WebDAV"
            }
        }
    }

    suspend fun pullEncryptedBackup(context: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = loadConfig(context)
            if (cfg.target.isBlank()) throw IllegalArgumentException("Set GitHub repo (owner/repo) or WebDAV URL first")
            val rawEnvelope = if (cfg.provider == "GITHUB") {
                if (cfg.token.isBlank()) throw IllegalArgumentException("GitHub Personal Access Token required")
                val apiUrl = "https://api.github.com/repos/${cfg.target.trim('/')}/contents/${cfg.filePath.trimStart('/')}"
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer ${cfg.token}")
                    .header("Accept", "application/vnd.github+json")
                    .get()
                    .build()
                RelayHttpClient.client.newCall(req).execute().use { resp ->
                    val body = RelayHttpClient.readBoundedBody(resp)
                    if (!resp.isSuccessful) throw IllegalStateException("GitHub pull HTTP ${resp.code}: ${body.take(180)}")
                    val contentB64 = json.parseToJsonElement(body).jsonObject["content"]?.jsonPrimitive?.content
                        ?: throw IllegalStateException("Missing content field in GitHub response")
                    String(Base64.getDecoder().decode(contentB64.replace("\n", "").replace("\r", "").trim()), Charsets.UTF_8)
                }
            } else {
                val reqBuilder = Request.Builder().url(cfg.target).get()
                if (cfg.token.isNotBlank()) {
                    val headerVal = if (cfg.token.startsWith("Basic ") || cfg.token.startsWith("Bearer ")) {
                        cfg.token
                    } else {
                        "Bearer ${cfg.token}"
                    }
                    reqBuilder.header("Authorization", headerVal)
                }
                RelayHttpClient.client.newCall(reqBuilder.build()).execute().use { resp ->
                    val body = RelayHttpClient.readBoundedBody(resp)
                    if (!resp.isSuccessful) throw IllegalStateException("WebDAV GET HTTP ${resp.code}")
                    body
                }
            }
            decryptFromEnvelope(rawEnvelope, cfg.passphrase)
        }
    }
}
