package com.mxxjid.telegramdrive.feature.media

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mxxjid.telegramdrive.di.AppContainer
import com.mxxjid.telegramdrive.feature.player.MediaViewerTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.drive_ffi.FfiContinueWatchingItem
import uniffi.drive_ffi.FfiFileNode
import uniffi.drive_ffi.FfiMediaFilter

@Immutable
enum class MediaTabFilter(val label: String, val ffi: FfiMediaFilter) {
    All("All", FfiMediaFilter.ALL),
    Videos("Videos", FfiMediaFilter.VIDEO),
    Photos("Photos", FfiMediaFilter.PHOTO),
    Audio("Audio", FfiMediaFilter.AUDIO),
}

@Immutable
data class MediaGridItem(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val updatedAtEpochSec: Long,
) {
    val isVideo: Boolean
        get() = mimeType.startsWith("video/")

    val isPhoto: Boolean
        get() = mimeType.startsWith("image/")

    val isAudio: Boolean
        get() = mimeType.startsWith("audio/")

    fun toViewerTarget(): MediaViewerTarget = MediaViewerTarget(
        fileId = id,
        name = name,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        isEncrypted = false,
    )
}

@Immutable
data class ContinueWatchingUiItem(
    val file: MediaGridItem,
    val positionMs: Long,
    val durationMs: Long,
) {
    val progressFraction: Float
        get() = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)

    val remainingSeconds: Long
        get() = if (durationMs > positionMs) (durationMs - positionMs) / 1000L else 0L
}

@Immutable
data class MediaUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val filter: MediaTabFilter = MediaTabFilter.All,
    val continueWatching: List<ContinueWatchingUiItem> = emptyList(),
    val items: List<MediaGridItem> = emptyList(),
    val errorMessage: String? = null,
)

class MediaViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MediaUiState())
    val uiState: StateFlow<MediaUiState> = _uiState.asStateFlow()

    init {
        load(showSpinner = true)
    }

    fun selectFilter(filter: MediaTabFilter) {
        if (_uiState.value.filter == filter) return
        _uiState.update { it.copy(filter = filter) }
        load(showSpinner = false)
    }

    fun refresh() {
        load(showSpinner = false, markRefreshing = true)
    }

    fun load(showSpinner: Boolean = false, markRefreshing: Boolean = false) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = showSpinner,
                    isRefreshing = markRefreshing,
                    errorMessage = null,
                )
            }
            val engine = container.getEngine().getOrElse { err ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = err.message ?: "Engine unavailable",
                    )
                }
                return@launch
            }
            val filter = _uiState.value.filter
            runCatching {
                withContext(Dispatchers.IO) {
                    val media = engine.listMediaFiles(filter.ffi, 300u, 0u).map { it.toMediaItem() }
                    val cw = engine.listContinueWatching(12u).map { it.toUiItem() }
                    media to cw
                }
            }.onSuccess { (media, cw) ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        items = media,
                        continueWatching = cw,
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = err.message ?: "Failed to load media",
                    )
                }
            }
        }
    }

    private fun FfiFileNode.toMediaItem() = MediaGridItem(
        id = id,
        name = name,
        mimeType = mimeType,
        sizeBytes = sizeBytes.toLong(),
        updatedAtEpochSec = updatedAt,
    )

    private fun FfiContinueWatchingItem.toUiItem() = ContinueWatchingUiItem(
        file = file.toMediaItem(),
        positionMs = positionMs,
        durationMs = durationMs,
    )

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = MediaViewModel(container) as T
    }
}
