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
        if (!file.exists() || file.length() <= 0L) return null
        file.setLastModified(System.currentTimeMillis())
        file
    }

    fun put(key: String, bytes: ByteArray): File = synchronized(lock) {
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

    companion object {
        const val DEFAULT_MAX_CACHE_BYTES: Long = 64L * 1024L * 1024L
        private const val HEX_CHARS = "0123456789abcdef"
    }
}
