package com.mxxjid.telegramdrive.feature.settings

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PBKDF2-HMAC-SHA256 PIN hashing and timeout logic for App Lock.
 * Raw PINs are never persisted; hashes are stored inside Keystore-backed SecurePreferences.
 */
object AppLockManager {
    const val MIN_PIN_LENGTH: Int = 4
    const val MAX_PIN_LENGTH: Int = 6
    const val PBKDF2_ITERATIONS: Int = 100_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val HEX_CHARS = "0123456789abcdef"

    data class StoredPinHash(
        val iterations: Int,
        val saltHex: String,
        val hashHex: String,
    )

    fun isValidPinFormat(pin: String): Boolean =
        pin.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && pin.all { it.isDigit() }

    fun generateSalt(): ByteArray {
        val salt = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(salt)
        return salt
    }

    fun hashPin(pin: String, salt: ByteArray = generateSalt()): StoredPinHash {
        require(isValidPinFormat(pin)) { "PIN must be 4 to 6 digits" }
        val chars = pin.toCharArray()
        return try {
            val derived = pbkdf2(chars, salt, PBKDF2_ITERATIONS)
            StoredPinHash(
                iterations = PBKDF2_ITERATIONS,
                saltHex = toHex(salt),
                hashHex = toHex(derived),
            )
        } finally {
            chars.fill('\u0000')
        }
    }

    fun encode(record: StoredPinHash): String =
        "v1:${record.iterations}:${record.saltHex}:${record.hashHex}"

    fun decode(encoded: String): StoredPinHash? {
        val parts = encoded.split(':')
        if (parts.size != 4 || parts[0] != "v1") return null
        val iterations = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
        val saltHex = parts[2].takeIf { it.length == SALT_BYTES * 2 } ?: return null
        val hashHex = parts[3].takeIf { it.length == (KEY_BITS / 8) * 2 } ?: return null
        return StoredPinHash(iterations, saltHex, hashHex)
    }

    fun verifyPin(pin: String, encoded: String): Boolean {
        if (!isValidPinFormat(pin)) return false
        val record = decode(encoded) ?: return false
        val salt = fromHex(record.saltHex) ?: return false
        val expected = fromHex(record.hashHex) ?: return false
        val chars = pin.toCharArray()
        return try {
            val candidate = pbkdf2(chars, salt, record.iterations)
            MessageDigest.isEqual(candidate, expected)
        } finally {
            chars.fill('\u0000')
        }
    }

    fun shouldRequireUnlock(
        enabled: Boolean,
        hasStoredPin: Boolean,
        backgroundedAtMs: Long?,
        nowMs: Long,
        timeoutMs: Long,
    ): Boolean {
        if (!enabled || !hasStoredPin) return false
        if (backgroundedAtMs == null || backgroundedAtMs <= 0L) return false
        if (timeoutMs <= 0L) return true
        return (nowMs - backgroundedAtMs) >= timeoutMs
    }

    private fun pbkdf2(chars: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            append(HEX_CHARS[v ushr 4])
            append(HEX_CHARS[v and 0x0F])
        }
    }

    private fun fromHex(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return runCatching {
            ByteArray(hex.length / 2) { idx ->
                val hi = hex[idx * 2].digitToInt(16)
                val lo = hex[idx * 2 + 1].digitToInt(16)
                ((hi shl 4) or lo).toByte()
            }
        }.getOrNull()
    }
}
