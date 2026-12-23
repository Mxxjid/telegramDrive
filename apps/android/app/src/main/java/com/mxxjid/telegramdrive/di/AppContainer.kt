package com.mxxjid.telegramdrive.di

import android.content.Context
import coil3.ImageLoader
import com.mxxjid.telegramdrive.core.preferences.AppPreferences
import com.mxxjid.telegramdrive.core.security.SecurePreferences
import com.mxxjid.telegramdrive.core.transfer.TransferCoordinator
import com.mxxjid.telegramdrive.feature.media.PreviewCacheManager
import com.mxxjid.telegramdrive.feature.media.TelegramPreviewFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.drive_ffi.DriveEngine
import uniffi.drive_ffi.FfiProxyConfig
import java.io.File

/**
 * Manual dependency container owning the lazily opened Rust [DriveEngine],
 * Android Keystore-backed [SecurePreferences], and [TransferCoordinator].
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val initMutex = Mutex()

    val securePrefs: SecurePreferences by lazy { SecurePreferences(appContext) }

    val appPreferences: AppPreferences by lazy { AppPreferences(appContext) }

    val previewCache: PreviewCacheManager by lazy {
        PreviewCacheManager(File(appContext.cacheDir, "media_previews"))
    }

    val transferCoordinator: TransferCoordinator by lazy {
        TransferCoordinator(
            context = appContext,
            engineProvider = ::getEngine,
        )
    }

    val imageLoader: ImageLoader by lazy {
        TelegramPreviewFetcher.buildImageLoader(
            context = appContext,
            cache = previewCache,
            engineProvider = ::getEngine,
        )
    }

    @Volatile
    private var cachedEngine: DriveEngine? = null

    suspend fun getEngine(): Result<DriveEngine> {
        cachedEngine?.let { return Result.success(it) }
        return initMutex.withLock {
            cachedEngine?.let { return@withLock Result.success(it) }
            runCatching {
                withContext(Dispatchers.IO) {
                    val engine = DriveEngine.open(appContext.filesDir.absolutePath)
                    // Hydrate Keystore-encrypted proxy config into in-memory Rust state.
                    val savedProxy = securePrefs.loadProxy()
                    if (savedProxy != null && savedProxy.enabled) {
                        engine.setProxyConfig(
                            FfiProxyConfig(
                                host = savedProxy.host,
                                port = savedProxy.port.toUShort(),
                                username = savedProxy.username,
                                password = savedProxy.password,
                            ),
                        )
                    }
                    engine
                }
            }.onSuccess { engine ->
                cachedEngine = engine
                transferCoordinator.bind(engine)
            }
        }
    }
}
