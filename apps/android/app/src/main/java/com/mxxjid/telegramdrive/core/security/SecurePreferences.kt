package com.mxxjid.telegramdrive.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class StoredProxyConfig(
    val host: String,
    val port: Int,
    val username: String?,
    val password: String?,
    val enabled: Boolean,
)

data class StoredApiCredentials(
    val apiId: Int,
    val apiHash: String,
)

/**
 * Encrypts sensitive proxy credentials and optional custom API keys using an Android Keystore
 * AES-256-GCM key so secrets are never written to plain-text SharedPreferences, SQLite, or logs.
 */
class SecurePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveProxy(config: StoredProxyConfig?) {
        if (config == null) {
            prefs.edit().remove(KEY_PROXY).apply()
            return
        }
        val json = JSONObject().apply {
            put("host", config.host)
            put("port", config.port)
            put("username", config.username ?: "")
            put("password", config.password ?: "")
            put("enabled", config.enabled)
        }
        val encrypted = encrypt(json.toString())
        prefs.edit().putString(KEY_PROXY, encrypted).apply()
    }

    fun loadProxy(): StoredProxyConfig? {
        val blob = prefs.getString(KEY_PROXY, null) ?: return null
        return runCatching {
            val json = JSONObject(decrypt(blob))
            StoredProxyConfig(
                host = json.getString("host"),
                port = json.getInt("port"),
                username = json.optString("username").takeIf { it.isNotEmpty() },
                password = json.optString("password").takeIf { it.isNotEmpty() },
                enabled = json.optBoolean("enabled", true),
            )
        }.getOrNull()
    }

    fun saveCustomCredentials(creds: StoredApiCredentials?) {
        if (creds == null) {
            prefs.edit().remove(KEY_API_CREDS).apply()
            return
        }
        val json = JSONObject().apply {
            put("apiId", creds.apiId)
            put("apiHash", creds.apiHash)
        }
        prefs.edit().putString(KEY_API_CREDS, encrypt(json.toString())).apply()
    }

    fun loadCustomCredentials(): StoredApiCredentials? {
        val blob = prefs.getString(KEY_API_CREDS, null) ?: return null
        return runCatching {
            val json = JSONObject(decrypt(blob))
            val id = json.getInt("apiId")
            val hash = json.getString("apiHash")
            if (id > 0 && hash.isNotBlank()) StoredApiCredentials(id, hash) else null
        }.getOrNull()
    }

    fun saveAppLockPinRecord(encoded: String?) {
        if (encoded.isNullOrBlank()) {
            prefs.edit().remove(KEY_APP_LOCK_PIN).apply()
            return
        }
        prefs.edit().putString(KEY_APP_LOCK_PIN, encrypt(encoded)).apply()
    }

    fun loadAppLockPinRecord(): String? {
        val blob = prefs.getString(KEY_APP_LOCK_PIN, null) ?: return null
        return runCatching { decrypt(blob) }.getOrNull()
    }

    /**
     * Stores the Vault passphrase wrapped directly by the hardware biometric-gated
     * Android Keystore key (`td_vault_biometric_key`). Never log or expose this value.
     */
    fun saveVaultBiometricBlob(blob: String?) {
        if (blob.isNullOrBlank()) {
            prefs.edit().remove(KEY_VAULT_BIOMETRIC_BLOB).apply()
            return
        }
        prefs.edit().putString(KEY_VAULT_BIOMETRIC_BLOB, blob).apply()
    }

    fun loadVaultBiometricBlob(): String? =
        prefs.getString(KEY_VAULT_BIOMETRIC_BLOB, null)?.takeIf { it.isNotBlank() }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLen = combined[0].toInt() and 0xFF
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "telegram_drive_secure_prefs_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "td_secure_store"
        private const val KEY_PROXY = "proxy_v1"
        private const val KEY_API_CREDS = "api_creds_v1"
        private const val KEY_APP_LOCK_PIN = "app_lock_pin_v1"
        private const val KEY_VAULT_BIOMETRIC_BLOB = "vault_biometric_blob_v1"
    }
}
