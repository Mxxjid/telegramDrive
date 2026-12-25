package com.mxxjid.telegramdrive.core.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed biometric authentication helper supporting:
 * 1. Strong biometric verification for App Lock (PIN fallback).
 * 2. Zero-knowledge Vault unlock where the Vault passphrase is wrapped inside an
 *    Android Keystore AES-256-GCM key requiring per-operation `BIOMETRIC_STRONG` auth
 *    and invalidated automatically if device biometric enrollment changes.
 */
object BiometricHelper {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "td_vault_biometric_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun isStrongBiometricAvailable(context: Context): Boolean {
        val manager = BiometricManager.from(context)
        return manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    fun authenticateAppLock(
        activity: FragmentActivity,
        onSuccess: () -> Unit,
        onError: (String?) -> Unit = {},
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val userDismissed = errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    onError(if (userDismissed) null else errString.toString())
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Telegram Drive")
            .setSubtitle("Verify your identity to continue")
            .setNegativeButtonText("Use PIN")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info)
    }

    fun enrollVaultBiometric(
        activity: FragmentActivity,
        passphrase: String,
        onSuccess: (wrappedBlob: String) -> Unit,
        onError: (String?) -> Unit,
    ) {
        val cipher = try {
            val key = createFreshVaultBiometricKey()
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, key)
            }
        } catch (err: Exception) {
            onError(err.message ?: "Unable to initialize biometric key")
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authedCipher = result.cryptoObject?.cipher
                    if (authedCipher == null) {
                        onError("Biometric cipher unavailable")
                        return
                    }
                    val plainBytes = passphrase.toByteArray(Charsets.UTF_8)
                    try {
                        val iv = authedCipher.iv
                        val ciphertext = authedCipher.doFinal(plainBytes)
                        val combined = ByteArray(1 + iv.size + ciphertext.size)
                        combined[0] = iv.size.toByte()
                        System.arraycopy(iv, 0, combined, 1, iv.size)
                        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
                        onSuccess(Base64.encodeToString(combined, Base64.NO_WRAP))
                    } catch (err: Exception) {
                        onError(err.message ?: "Failed to protect Vault passphrase")
                    } finally {
                        Arrays.fill(plainBytes, 0.toByte())
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val userDismissed = errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    onError(if (userDismissed) null else errString.toString())
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Enable Vault Biometrics")
            .setSubtitle("Encrypt your Vault passphrase with biometrics")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    fun unlockVaultWithBiometric(
        activity: FragmentActivity,
        wrappedBlob: String,
        onSuccess: (passphrase: String) -> Unit,
        onInvalidated: () -> Unit,
        onError: (String?) -> Unit,
    ) {
        val combined = runCatching { Base64.decode(wrappedBlob, Base64.NO_WRAP) }.getOrNull()
        if (combined == null || combined.size < 2) {
            clearVaultBiometricKey()
            onInvalidated()
            return
        }
        val ivLen = combined[0].toInt() and 0xFF
        if (1 + ivLen >= combined.size) {
            clearVaultBiometricKey()
            onInvalidated()
            return
        }
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)

        val cipher = try {
            val key = loadVaultBiometricKey()
            if (key == null) {
                onInvalidated()
                return
            }
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            clearVaultBiometricKey()
            onInvalidated()
            return
        } catch (err: Exception) {
            onError(err.message ?: "Biometric unlock unavailable")
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authedCipher = result.cryptoObject?.cipher
                    if (authedCipher == null) {
                        onError("Biometric cipher unavailable")
                        return
                    }
                    var plainBytes: ByteArray? = null
                    try {
                        plainBytes = authedCipher.doFinal(ciphertext)
                        val passphrase = String(plainBytes, Charsets.UTF_8)
                        onSuccess(passphrase)
                    } catch (_: Exception) {
                        clearVaultBiometricKey()
                        onInvalidated()
                    } finally {
                        plainBytes?.let { Arrays.fill(it, 0.toByte()) }
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val userDismissed = errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    onError(if (userDismissed) null else errString.toString())
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Vault")
            .setSubtitle("Authenticate to decrypt your Vault key")
            .setNegativeButtonText("Use Passphrase")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    fun clearVaultBiometricKey() {
        runCatching {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (ks.containsAlias(KEY_ALIAS)) {
                ks.deleteEntry(KEY_ALIAS)
            }
        }
    }

    private fun loadVaultBiometricKey(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        return ks.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun createFreshVaultBiometricKey(): SecretKey {
        clearVaultBiometricKey()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }

        generator.init(builder.build())
        return generator.generateKey()
    }
}
