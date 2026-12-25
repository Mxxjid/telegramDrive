package com.mxxjid.telegramdrive.feature.docs

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mxxjid.telegramdrive.di.AppContainer
import com.mxxjid.telegramdrive.feature.drive.DriveFileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.drive_ffi.FfiFileNode

@Immutable
data class DocEntry(
    val file: DriveFileItem,
    val kind: DocKind,
)

@Immutable
data class DocsUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val filter: DocsFilter = DocsFilter.All,
    val searchQuery: String = "",
    val allDocs: List<DocEntry> = emptyList(),
    val errorMessage: String? = null,
) {
    val visibleDocs: List<DocEntry>
        get() {
            val q = searchQuery.trim().lowercase()
            return allDocs.filter { entry ->
                DocsClassifier.matchesFilter(entry.kind, filter) &&
                    (q.isEmpty() || entry.file.name.lowercase().contains(q))
            }
        }
}

class DocsViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DocsUiState())
    val uiState: StateFlow<DocsUiState> = _uiState.asStateFlow()

    init {
        load(showSpinner = true)
    }

    fun selectFilter(filter: DocsFilter) {
        _uiState.update { it.copy(filter = filter) }
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
            fetchDocs(showSpinner = false)
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    fun load(showSpinner: Boolean = false) {
        viewModelScope.launch {
            fetchDocs(showSpinner = showSpinner)
        }
    }

    private suspend fun fetchDocs(showSpinner: Boolean) {
        if (showSpinner) {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
        }
        val engine = container.getEngine().getOrElse { err ->
            _uiState.update {
                it.copy(
                    isLoading = false,
                    errorMessage = err.message ?: "Core engine unavailable",
                )
            }
            return
        }
        runCatching {
            withContext(Dispatchers.IO) {
                engine.listAllDriveFiles(limit = 500u, offset = 0u)
                    .mapNotNull { raw ->
                        val kind = DocsClassifier.classify(raw.name, raw.mimeType, raw.isEncrypted)
                            ?: return@mapNotNull null
                        DocEntry(file = raw.toDriveFileItem(), kind = kind)
                    }
            }
        }.onSuccess { docs ->
            _uiState.update {
                it.copy(
                    isLoading = false,
                    allDocs = docs,
                    errorMessage = null,
                )
            }
        }.onFailure { err ->
            _uiState.update {
                it.copy(
                    isLoading = false,
                    errorMessage = err.message ?: "Failed to load documents",
                )
            }
        }
    }

    private fun FfiFileNode.toDriveFileItem(): DriveFileItem = DriveFileItem(
        id = id,
        name = name,
        mimeType = mimeType,
        sizeBytes = sizeBytes.toLong(),
        updatedAtEpochSec = updatedAt,
        isEncrypted = isEncrypted,
        hasManifest = !manifestJson.isNullOrBlank(),
        raw = this,
    )

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = DocsViewModel(container) as T
    }
}
