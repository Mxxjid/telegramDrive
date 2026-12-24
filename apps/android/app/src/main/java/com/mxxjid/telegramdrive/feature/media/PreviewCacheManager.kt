package com.mxxjid.telegramdrive.feature.media

import java.io.File
import java.security.MessageDigest

/**
 * Bounded LRU disk cache (default 64 MiB) storing non-encrypted media thumbnails/previews.
 * Evicts least-recently-used files by `lastModified` whenever writes exceed [maxBytes].
 */
class PreviewCacheManager(
    val cacheDir: File,
    val maxBytes: Long = DEFAULT_MAX_CACHE_BYTES,
) {
    private val lock = Any()

    fun get(key: String): File? = synchronized(lock) {
        val file = fileForKey(key)
        if (!file.exists()) return null
        if (file.length() <= 0L || !hasValidImageHeader(file)) {
            file.delete()
            return null
        }
        file.setLastModified(System.currentTimeMillis())
        file
    }

    fun put(key: String, bytes: ByteArray): File? = synchronized(lock) {
        if (!isValidImageBytes(bytes)) return null
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val target = fileForKey(key)
        val tmp = File(cacheDir, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
        target.setLastModified(System.currentTimeMillis())
        evictIfNeeded()
        target
    }

    fun clear(): Long = synchronized(lock) {
        val removed = currentSizeBytes()
        cacheDir.listFiles()?.forEach { it.delete() }
        removed
    }

    fun purgeInvalidEntries(): Int = synchronized(lock) {
        var purged = 0
        cacheDir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.endsWith(".tmp") || file.length() <= 0L || !hasValidImageHeader(file))) {
                if (file.delete()) purged++
            }
        }
        purged
    }

    fun currentSizeBytes(): Long = synchronized(lock) {
        cacheDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?.sumOf { it.length() }
            ?: 0L
    }

    private fun evictIfNeeded() {
        val files = cacheDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?.sortedBy { it.lastModified() }
            ?: return
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= maxBytes) break
            val len = file.length()
            if (file.delete()) {
                total -= len
            }
        }
    }

    private fun fileForKey(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (b in digest) {
                val v = b.toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
        return File(cacheDir, "$hex.bin")
    }

    private fun hasValidImageHeader(file: File): Boolean = runCatching {
        val header = ByteArray(12)
        val read = file.inputStream().use { it.read(header) }
        if (read <= 0) return false
        isValidImageBytes(header.copyOf(read))
    }.getOrDefault(false)

    companion object {
        const val DEFAULT_MAX_CACHE_BYTES: Long = 64L * 1024L * 1024L
        private const val HEX_CHARS = "0123456789abcdef"

        fun isValidImageBytes(bytes: ByteArray): Boolean {
            if (bytes.size >= 3 &&
                (bytes[0].toInt() and 0xFF) == 0xFF &&
                (bytes[1].toInt() and 0xFF) == 0xD8 &&
                (bytes[2].toInt() and 0xFF) == 0xFF
            ) {
                return true
            }
            if (bytes.size >= 8 &&
                (bytes[0].toInt() and 0xFF) == 0x89 &&
                bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x4E.toByte() &&
                bytes[3] == 0x47.toByte() &&
                bytes[4] == 0x0D.toByte() &&
                bytes[5] == 0x0A.toByte() &&
                bytes[6] == 0x1A.toByte() &&
                bytes[7] == 0x0A.toByte()
            ) {
                return true
            }
            if (bytes.size >= 12 &&
                bytes[0] == 'R'.code.toByte() &&
                bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() &&
                bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() &&
                bytes[9] == 'E'.code.toByte() &&
                bytes[10] == 'B'.code.toByte() &&
                bytes[11] == 'P'.code.toByte()
            ) {
                return true
            }
            if (bytes.size >= 6 &&
                bytes[0] == 'G'.code.toByte() &&
                bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() &&
                bytes[3] == '8'.code.toByte() &&
                (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
                bytes[5] == 'a'.code.toByte()
            ) {
                return true
            }
            if (bytes.size >= 12 &&
                bytes[4] == 'f'.code.toByte() &&
                bytes[5] == 't'.code.toByte() &&
                bytes[6] == 'y'.code.toByte() &&
                bytes[7] == 'p'.code.toByte()
            ) {
                val brand = String(bytes, 8, 4, Charsets.US_ASCII)
                if (brand in HEIF_BRANDS) {
                    return true
                }
            }
            return false
        }

        private val HEIF_BRANDS = setOf("heic", "heix", "mif1", "msf1", "hevc")
    }
}
