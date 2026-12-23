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
import okio.Path.Companion.toOkioPath
import uniffi.drive_ffi.DriveEngine
import java.io.File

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
 * `fetchFilePreview` into a bounded 64 MiB LRU disk cache (`cacheDir/media_previews`).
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
                mimeType = data.mimeType ?: "image/jpeg",
                dataSource = DataSource.DISK,
            )
        }

        val engine = engineProvider().getOrNull() ?: return null
        val bytes = runCatching {
            engine.fetchFilePreview(data.fileId, data.maxBytes.toUInt())
        }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null

        val savedFile = cache.put(data.cacheKey, bytes)
        return SourceFetchResult(
            source = ImageSource(
                file = savedFile.toOkioPath(),
                fileSystem = options.fileSystem,
            ),
            mimeType = data.mimeType ?: "image/jpeg",
            dataSource = DataSource.NETWORK,
        )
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
            engineProvider: suspend () -> Result<DriveEngine>,
        ): ImageLoader {
            val cache = PreviewCacheManager(File(context.cacheDir, "media_previews"))
            return ImageLoader.Builder(context.applicationContext)
                .components {
                    add(TelegramPreviewKeyer())
                    add(Factory(cache, engineProvider))
                }
                .build()
        }
    }
}
