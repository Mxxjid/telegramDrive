package com.mxxjid.telegramdrive.di

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.drive_ffi.DriveEngine

/**
 * Manual dependency container owning the lazily opened Rust [DriveEngine].
 * All native initialization is strictly confined to [Dispatchers.IO].
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val initMutex = Mutex()

    @Volatile
    private var cachedEngine: DriveEngine? = null

    suspend fun getEngine(): Result<DriveEngine> {
        cachedEngine?.let { return Result.success(it) }
        return initMutex.withLock {
            cachedEngine?.let { return@withLock Result.success(it) }
            runCatching {
                withContext(Dispatchers.IO) {
                    DriveEngine.open(appContext.filesDir.absolutePath)
                }
            }.onSuccess { engine ->
                cachedEngine = engine
            }
        }
    }
}
