package com.mxxjid.telegramdrive.feature.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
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
        const val THUMB_MAX_DIMENSION_PX: Int = 480
        private const val HEX_CHARS = "0123456789abcdef"
        private val HEIF_AVIF_BRANDS = setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1", "avif", "avis")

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
                if (brand in HEIF_AVIF_BRANDS) {
                    return true
                }
            }
            if (bytes.size >= 2 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()) {
                return true
            }
            if (bytes.size >= 4 &&
                bytes[0] == 0x00.toByte() &&
                bytes[1] == 0x00.toByte() &&
                bytes[2] == 0x01.toByte() &&
                bytes[3] == 0x00.toByte()
            ) {
                return true
            }
            return false
        }

        fun isHeifOrAvif(bytes: ByteArray): Boolean {
            if (bytes.size < 12) return false
            if (bytes[4] != 'f'.code.toByte() || bytes[5] != 't'.code.toByte() ||
                bytes[6] != 'y'.code.toByte() || bytes[7] != 'p'.code.toByte()
            ) return false
            return String(bytes, 8, 4, Charsets.US_ASCII) in HEIF_AVIF_BRANDS
        }

        /**
         * Decodes JPEG, PNG, WebP, GIF, BMP, ICO, HEIC/HEIF (API 28+), and AVIF (API 31+)
         * safely downsampled so the largest dimension never exceeds [maxDimension].
         */
        fun decodeImageBytes(bytes: ByteArray, maxDimension: Int): Bitmap? {
            if (bytes.isEmpty()) return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val decoded = runCatching {
                    val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val w = info.size.width
                        val h = info.size.height
                        if (w > maxDimension || h > maxDimension) {
                            val scale = maxDimension.toFloat() / maxOf(w, h).toFloat()
                            val tw = (w * scale).toInt().coerceAtLeast(1)
                            val th = (h * scale).toInt().coerceAtLeast(1)
                            decoder.setTargetSize(tw, th)
                        }
                    }
                }.getOrNull()
                if (decoded != null) return decoded
            }
            // Fallback for API 26-27 or unusual formats.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > maxDimension || bounds.outHeight / sampleSize > maxDimension) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }

        /**
         * Downsamples large or HEIC/AVIF/PNG preview payloads into a crisp ~480px JPEG thumbnail
         * so scrolling grids stays instantaneous with minimal disk/RAM usage.
         */
        fun downsampleToThumbnailJpeg(
            bytes: ByteArray,
            maxDimension: Int = THUMB_MAX_DIMENSION_PX,
            quality: Int = 86,
        ): ByteArray? {
            val bitmap = decodeImageBytes(bytes, maxDimension) ?: return null
            return try {
                ByteArrayOutputStream().use { out ->
                    if (bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                        out.toByteArray()
                    } else {
                        null
                    }
                }
            } finally {
                bitmap.recycle()
            }
        }
    }
}
