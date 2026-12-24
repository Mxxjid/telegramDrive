package com.mxxjid.telegramdrive.feature.media

import android.content.Context
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath
import uniffi.drive_ffi.DriveEngine

data class TelegramPreviewKey(
    val fileId: String,
    val maxBytes: Int = DEFAULT_THUMB_MAX_BYTES,
    val mimeType: String? = null,
) {
    val cacheKey: String get() = "${fileId}_$maxBytes"

    companion object {
        const val DEFAULT_THUMB_MAX_BYTES: Int = 256 * 1024
        const val FULL_PHOTO_MAX_BYTES: Int = 4 * 1024 * 1024
    }
}

class TelegramPreviewKeyer : Keyer<TelegramPreviewKey> {
    override fun key(data: TelegramPreviewKey, options: Options): String = data.cacheKey
}

/**
 * Coil 3 [Fetcher] loading non-encrypted Telegram thumbnails/previews through Rust's
 * `fetchFilePreview` into a bounded 64 MiB LRU disk cache (`cacheDir/media_previews`),
 * automatically downsampling large/HEIC/AVIF/PNG documents to crisp 480px JPEGs off the main thread.
 */
class TelegramPreviewFetcher(
    private val data: TelegramPreviewKey,
    private val options: Options,
    private val cache: PreviewCacheManager,
    private val engineProvider: suspend () -> Result<DriveEngine>,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        cache.get(data.cacheKey)?.let { cachedFile ->
            return SourceFetchResult(
                source = ImageSource(
                    file = cachedFile.toOkioPath(),
                    fileSystem = options.fileSystem,
                ),
                mimeType = "image/jpeg",
                dataSource = DataSource.DISK,
            )
        }

        val engine = engineProvider().getOrNull() ?: return null
        val rawBytes = withContext(Dispatchers.IO) {
            runCatching {
                engine.fetchFilePreview(data.fileId, data.maxBytes.toUInt())
            }.getOrNull()
        } ?: return null
        if (!PreviewCacheManager.isValidImageBytes(rawBytes)) return null

        val shouldTranscode = rawBytes.size > 160 * 1024 ||
            PreviewCacheManager.isHeifOrAvif(rawBytes) ||
            (rawBytes.size >= 4 && rawBytes[0] == 0x89.toByte() && rawBytes[1] == 0x50.toByte()) ||
            (rawBytes.size >= 2 && rawBytes[0] == 'B'.code.toByte() && rawBytes[1] == 'M'.code.toByte())

        val bytesToCache = if (shouldTranscode) {
            withContext(Dispatchers.IO) {
                PreviewCacheManager.downsampleToThumbnailJpeg(rawBytes) ?: rawBytes
            }
        } else {
            rawBytes
        }

        val savedFile = cache.put(data.cacheKey, bytesToCache) ?: return null
        return SourceFetchResult(
            source = ImageSource(
                file = savedFile.toOkioPath(),
                fileSystem = options.fileSystem,
            ),
            mimeType = detectMimeType(bytesToCache, data.mimeType),
            dataSource = DataSource.NETWORK,
        )
    }

    private fun detectMimeType(bytes: ByteArray, fallback: String?): String = when {
        bytes.size >= 3 && (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8 -> "image/jpeg"
        bytes.size >= 4 && (bytes[0].toInt() and 0xFF) == 0x89 && bytes[1] == 0x50.toByte() -> "image/png"
        bytes.size >= 12 && bytes[8] == 'W'.code.toByte() -> "image/webp"
        bytes.size >= 3 && bytes[0] == 'G'.code.toByte() -> "image/gif"
        PreviewCacheManager.isHeifOrAvif(bytes) -> "image/heic"
        !fallback.isNullOrBlank() -> fallback
        else -> "image/jpeg"
    }

    class Factory(
        private val cache: PreviewCacheManager,
        private val engineProvider: suspend () -> Result<DriveEngine>,
    ) : Fetcher.Factory<TelegramPreviewKey> {
        override fun create(
            data: TelegramPreviewKey,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher = TelegramPreviewFetcher(data, options, cache, engineProvider)
    }

    companion object {
        fun buildImageLoader(
            context: Context,
            cache: PreviewCacheManager,
            engineProvider: suspend () -> Result<DriveEngine>,
        ): ImageLoader {
            cache.purgeInvalidEntries()
            return ImageLoader.Builder(context.applicationContext)
                .components {
                    add(TelegramPreviewKeyer())
                    add(Factory(cache, engineProvider))
                }
                .build()
        }
    }
}
