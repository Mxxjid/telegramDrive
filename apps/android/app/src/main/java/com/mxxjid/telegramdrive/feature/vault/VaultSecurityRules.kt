package com.mxxjid.telegramdrive.feature.vault

/**
 * Pure Kotlin validation and auto-lock timeout rules for the zero-knowledge Vault.
 */
object VaultSecurityRules {
    const val MIN_PASSPHRASE_LENGTH: Int = 6
    const val AUTO_LOCK_BACKGROUND_MS: Long = 5L * 60L * 1000L

    enum class PassphraseStrength(val label: String, val score: Float) {
        Weak("Weak", 0.3f),
        Fair("Fair", 0.65f),
        Strong("Strong", 1.0f),
    }

    fun evaluateStrength(passphrase: String): PassphraseStrength {
        if (passphrase.length < MIN_PASSPHRASE_LENGTH) return PassphraseStrength.Weak
        var categories = 0
        if (passphrase.any { it.isLowerCase() }) categories++
        if (passphrase.any { it.isUpperCase() }) categories++
        if (passphrase.any { it.isDigit() }) categories++
        if (passphrase.any { !it.isLetterOrDigit() }) categories++

        return when {
            passphrase.length >= 12 && categories >= 3 -> PassphraseStrength.Strong
            passphrase.length >= 10 && categories >= 2 -> PassphraseStrength.Strong
            passphrase.length >= 8 && categories >= 2 -> PassphraseStrength.Fair
            else -> PassphraseStrength.Weak
        }
    }

    fun validateSetup(passphrase: String, confirm: String): String? {
        if (passphrase.length < MIN_PASSPHRASE_LENGTH) {
            return "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters"
        }
        if (passphrase != confirm) {
            return "Passphrases do not match"
        }
        return null
    }

    fun shouldAutoLock(
        backgroundedAtMs: Long?,
        nowMs: Long,
        timeoutMs: Long = AUTO_LOCK_BACKGROUND_MS,
    ): Boolean {
        if (backgroundedAtMs == null || backgroundedAtMs <= 0L) return false
        return (nowMs - backgroundedAtMs) >= timeoutMs
    }
}
