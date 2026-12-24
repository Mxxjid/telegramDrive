package com.mxxjid.telegramdrive.core.transfer

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import com.mxxjid.telegramdrive.core.storage.StreamingFileHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.drive_ffi.DriveEngine
import uniffi.drive_ffi.FfiFileNode
import uniffi.drive_ffi.FfiTransferDirection
import uniffi.drive_ffi.FfiTransferEvent
import uniffi.drive_ffi.FfiTransferStatus
import uniffi.drive_ffi.FfiTransferTask
import uniffi.drive_ffi.TransferEventListener
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@Immutable
enum class TransferState {
    Queued,
    Running,
    Paused,
    RateLimited,
    Completed,
    Failed,
    Cancelled,
}

@Immutable
enum class TransferDir {
    Upload,
    Download,
}

@Immutable
data class TransferUiItem(
    val id: String,
    val fileName: String,
    val direction: TransferDir,
    val status: TransferState,
    val localPath: String,
    val totalBytes: Long,
    val transferredBytes: Long,
    val speedBytesPerSec: Long = 0L,
    val nextRetryAtEpochSec: Long? = null,
    val errorDetail: String? = null,
    val savedLocation: String? = null,
)

private data class SpeedSample(
    val timestampMs: Long,
    val bytes: Long,
)

/**
 * Coordinates reactive transfer state from Rust's [TransferEventListener], computes smoothed
 * transfer speeds, stages SAF uploads, exports finished downloads, and drives
 * [TransferForegroundService].
 */
class TransferCoordinator(
    private val context: Context,
    private val engineProvider: suspend () -> Result<DriveEngine>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val speedSamples = ConcurrentHashMap<String, SpeedSample>()
    private val speedMap = ConcurrentHashMap<String, Long>()
    private val exportedPaths = ConcurrentHashMap<String, String>()
    private val downloadMeta = ConcurrentHashMap<String, Pair<String, String>>() // taskId -> (name, mime)

    private val _transfers = MutableStateFlow<List<TransferUiItem>>(emptyList())
    val transfers: StateFlow<List<TransferUiItem>> = _transfers.asStateFlow()

    private val _lastNotice = MutableStateFlow<String?>(null)
    val lastNotice: StateFlow<String?> = _lastNotice.asStateFlow()

    @Volatile
    private var listenerBound = false

    val uploadStagingDir: File
        get() = File(context.cacheDir, "upload_staging")

    val downloadStagingDir: File
        get() = File(context.cacheDir, "download_staging")

    fun activeTransfersCount(): Int =
        _transfers.value.count {
            it.status == TransferState.Running ||
                it.status == TransferState.Queued ||
                it.status == TransferState.RateLimited
        }

    fun clearNotice() {
        _lastNotice.value = null
    }

    suspend fun bind(engine: DriveEngine) {
        if (!listenerBound) {
            listenerBound = true
            withContext(Dispatchers.IO) {
                engine.registerTransferListener(
                    object : TransferEventListener {
                        override fun onEvent(event: FfiTransferEvent) {
                            handleRustEvent(event)
                        }
                    },
                )
            }
        }
        refreshFromDb(engine)
    }

    suspend fun refreshFromDb(engine: DriveEngine? = null) {
        val target = engine ?: engineProvider().getOrNull() ?: return
        runCatching {
            withContext(Dispatchers.IO) {
                target.listTransfers().map { it.toUiItem() }
            }
        }.onSuccess { items ->
            _transfers.value = items
            if (items.any {
                    it.status == TransferState.Running ||
                        it.status == TransferState.Queued ||
                        it.status == TransferState.RateLimited
                }
            ) {
                TransferForegroundService.start(context)
            }
        }
    }

    fun enqueueUploads(uris: List<Uri>, folderId: String?, encryptVault: Boolean = false) {
        if (uris.isEmpty()) return
        scope.launch {
            val engine = engineProvider().getOrElse { err ->
                _lastNotice.value = err.message ?: "Engine unavailable"
                return@launch
            }
            bind(engine)

            var queuedCount = 0
            for (uri in uris) {
                runCatching {
                    val staged = StreamingFileHelper.stageUriToFile(context, uri, uploadStagingDir)
                    engine.enqueueUpload(
                        localPath = staged.file.absolutePath,
                        folderId = folderId,
                        encryptVault = encryptVault,
                    )
                }.onSuccess {
                    queuedCount++
                }.onFailure { err ->
                    _lastNotice.value = err.message ?: "Failed to stage file for upload"
                }
            }

            if (queuedCount > 0) {
                refreshFromDb(engine)
                TransferForegroundService.start(context)
                _lastNotice.value = if (queuedCount == 1) {
                    if (encryptVault) "Queued 1 encrypted Vault upload" else "Queued 1 upload"
                } else {
                    if (encryptVault) "Queued $queuedCount encrypted Vault uploads" else "Queued $queuedCount uploads"
                }
            }
        }
    }

    fun enqueueDownload(file: FfiFileNode) {
        scope.launch {
            val engine = engineProvider().getOrElse { err ->
                _lastNotice.value = err.message ?: "Engine unavailable"
                return@launch
            }
            bind(engine)

            if (!downloadStagingDir.exists()) {
                downloadStagingDir.mkdirs()
            }
            val destFile = File(downloadStagingDir, "${file.id}-${file.name.replace(Regex("[\\\\/:*?\"<>|]"), "_")}")
            runCatching {
                val task = engine.enqueueDownload(file.id, destFile.absolutePath)
                downloadMeta[task.id] = file.name to file.mimeType
            }.onSuccess {
                refreshFromDb(engine)
                TransferForegroundService.start(context)
                _lastNotice.value = "Downloading ${file.name}"
            }.onFailure { err ->
                _lastNotice.value = err.message ?: "Failed to enqueue download"
            }
        }
    }

    fun pause(taskId: String) {
        scope.launch {
            val engine = engineProvider().getOrNull() ?: return@launch
            runCatching { engine.pauseTransfer(taskId) }
            refreshFromDb(engine)
        }
    }

    fun resume(taskId: String) {
        scope.launch {
            val engine = engineProvider().getOrNull() ?: return@launch
            runCatching { engine.resumeTransfer(taskId) }
            refreshFromDb(engine)
            TransferForegroundService.start(context)
        }
    }

    fun retry(taskId: String) {
        scope.launch {
            val engine = engineProvider().getOrNull() ?: return@launch
            runCatching { engine.retryTransfer(taskId) }
            refreshFromDb(engine)
            TransferForegroundService.start(context)
        }
    }

    fun cancel(taskId: String) {
        scope.launch {
            val existing = _transfers.value.firstOrNull { it.id == taskId }
            val engine = engineProvider().getOrNull() ?: return@launch
            runCatching { engine.cancelTransfer(taskId) }
            cleanupTempFileIfStaged(existing?.localPath)
            refreshFromDb(engine)
        }
    }

    fun pauseAllActive() {
        scope.launch {
            val engine = engineProvider().getOrNull() ?: return@launch
            val targets = _transfers.value.filter {
                it.status == TransferState.Running || it.status == TransferState.Queued
            }
            for (t in targets) {
                runCatching { engine.pauseTransfer(t.id) }
            }
            refreshFromDb(engine)
        }
    }

    fun clearCompleted() {
        scope.launch {
            val engine = engineProvider().getOrNull() ?: return@launch
            runCatching { engine.clearCompletedTransfers() }
            refreshFromDb(engine)
        }
    }

    private fun handleRustEvent(event: FfiTransferEvent) {
        when (event) {
            is FfiTransferEvent.Enqueued -> {
                scope.launch { refreshFromDb() }
            }
            is FfiTransferEvent.Progress -> {
                val id = event.taskId
                val bytes = event.transferredBytes.toLong()
                val total = event.totalBytes.toLong()
                val speed = updateSpeed(id, bytes)
                _transfers.update { list ->
                    list.map { item ->
                        if (item.id == id) {
                            item.copy(
                                transferredBytes = bytes,
                                totalBytes = if (total > 0L) total else item.totalBytes,
                                speedBytesPerSec = speed,
                                status = if (item.status == TransferState.Queued) TransferState.Running else item.status,
                            )
                        } else {
                            item
                        }
                    }
                }
            }
            is FfiTransferEvent.StatusChanged -> {
                val status = event.status.toUiState()
                val id = event.taskId
                if (status != TransferState.Running) {
                    speedSamples.remove(id)
                    speedMap.remove(id)
                }

                scope.launch {
                    val current = _transfers.value.firstOrNull { it.id == id }
                    if (status == TransferState.Completed && current != null) {
                        if (current.direction == TransferDir.Upload) {
                            cleanupTempFileIfStaged(current.localPath)
                            if (_lastNotice.value?.contains(current.fileName) == true) {
                                _lastNotice.value = null
                            }
                        } else if (current.direction == TransferDir.Download) {
                            val meta = downloadMeta.remove(id)
                            val name = meta?.first ?: current.fileName
                            val mime = meta?.second ?: "application/octet-stream"
                            val exported = StreamingFileHelper.exportToDownloads(
                                context = context,
                                sourceFile = File(current.localPath),
                                displayName = name,
                                mimeType = mime,
                            )
                            exported.onSuccess { location ->
                                exportedPaths[id] = location
                                _lastNotice.value = "Saved to $location"
                            }.onFailure { err ->
                                _lastNotice.value = "Export failed: ${err.message}"
                            }
                        }
                    } else if ((status == TransferState.Failed || status == TransferState.Cancelled) && current != null) {
                        if (status == TransferState.Cancelled) {
                            cleanupTempFileIfStaged(current.localPath)
                        }
                        if (_lastNotice.value == "Downloading ${current.fileName}") {
                            _lastNotice.value = null
                        }
                    }
                    refreshFromDb()
                }
            }
        }
    }

    private fun updateSpeed(taskId: String, bytes: Long): Long {
        val now = System.currentTimeMillis()
        val prev = speedSamples[taskId]
        speedSamples[taskId] = SpeedSample(now, bytes)
        if (prev == null) return speedMap[taskId] ?: 0L
        val dtMs = now - prev.timestampMs
        val deltaBytes = bytes - prev.bytes
        if (dtMs <= 0L || deltaBytes < 0L) return speedMap[taskId] ?: 0L
        val instant = (deltaBytes * 1000L) / dtMs
        val previousSpeed = speedMap[taskId] ?: instant
        val smoothed = ((previousSpeed * 3L) + instant) / 4L
        speedMap[taskId] = smoothed
        return smoothed
    }

    private fun cleanupTempFileIfStaged(path: String?) {
        if (path.isNullOrBlank()) return
        val file = File(path)
        val inUploadCache = file.absolutePath.startsWith(uploadStagingDir.absolutePath)
        val inDownloadCache = file.absolutePath.startsWith(downloadStagingDir.absolutePath)
        if ((inUploadCache || inDownloadCache) && file.exists()) {
            file.delete()
            val parent = file.parentFile
            if (parent != null && parent != uploadStagingDir && parent != downloadStagingDir) {
                if (parent.list().isNullOrEmpty()) parent.delete()
            }
        }
    }

    private fun FfiTransferTask.toUiItem(): TransferUiItem {
        val uiState = status.toUiState()
        return TransferUiItem(
            id = id,
            fileName = fileName,
            direction = when (direction) {
                FfiTransferDirection.UPLOAD -> TransferDir.Upload
                FfiTransferDirection.DOWNLOAD -> TransferDir.Download
            },
            status = uiState,
            localPath = localPath,
            totalBytes = totalBytes.toLong(),
            transferredBytes = transferredBytes.toLong(),
            speedBytesPerSec = speedMap[id] ?: 0L,
            nextRetryAtEpochSec = nextRetryAt,
            errorDetail = lastError,
            savedLocation = exportedPaths[id],
        )
    }

    private fun FfiTransferStatus.toUiState(): TransferState = when (this) {
        FfiTransferStatus.QUEUED -> TransferState.Queued
        FfiTransferStatus.RUNNING -> TransferState.Running
        FfiTransferStatus.PAUSED -> TransferState.Paused
        FfiTransferStatus.RATE_LIMITED -> TransferState.RateLimited
        FfiTransferStatus.COMPLETED -> TransferState.Completed
        FfiTransferStatus.FAILED -> TransferState.Failed
        FfiTransferStatus.CANCELLED -> TransferState.Cancelled
    }
}
