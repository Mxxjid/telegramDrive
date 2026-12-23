package com.mxxjid.telegramdrive.ui.state

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mxxjid.telegramdrive.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.drive_ffi.DriveEngine
import uniffi.drive_ffi.FfiStorageSource
import uniffi.drive_ffi.FfiTransferEvent
import uniffi.drive_ffi.TransferEventListener

@Immutable
data class FolderItem(
    val id: String,
    val name: String,
)

@Immutable
data class FileItem(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
)

@Immutable
data class MainUiState(
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val engineVersion: String = "—",
    val hasBuiltInCredentials: Boolean = false,
    val folderCount: Long = 0L,
    val fileCount: Long = 0L,
    val pendingTransferCount: Long = 0L,
    val isOnline: Boolean = false,
    val hasProxy: Boolean = false,
    val isSearchExpanded: Boolean = false,
    val searchQuery: String = "",
    val rootFolders: List<FolderItem> = emptyList(),
    val searchHits: List<FileItem> = emptyList(),
    val statusNote: String? = null,
)

class MainViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var listenerAttached = false

    init {
        refreshEngineState()
    }

    fun refreshEngineState() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = container.getEngine()
            result.fold(
                onSuccess = { engine ->
                    attachListenerIfNeeded(engine)
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val info = engine.engineInfo()
                            val folders = engine.listFolders(null).map { FolderItem(it.id, it.name) }
                            val hasProxy = engine.getProxyConfig() != null
                            Triple(info, folders, hasProxy)
                        }
                    }.fold(
                        onSuccess = { (info, folders, hasProxy) ->
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    errorMessage = null,
                                    engineVersion = info.version,
                                    hasBuiltInCredentials = info.hasBuiltInCredentials,
                                    folderCount = info.folderCount.toLong(),
                                    fileCount = info.fileCount.toLong(),
                                    pendingTransferCount = info.pendingTransferCount.toLong(),
                                    hasProxy = hasProxy,
                                    rootFolders = folders,
                                )
                            }
                        },
                        onFailure = { err ->
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    errorMessage = err.message ?: "Failed to query core engine",
                                )
                            }
                        },
                    )
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.message ?: "Failed to initialize Rust core engine",
                        )
                    }
                },
            )
        }
    }

    fun createTestFolder() {
        viewModelScope.launch {
            val engineResult = container.getEngine()
            val engine = engineResult.getOrElse { err ->
                _uiState.update {
                    it.copy(errorMessage = err.message ?: "Core engine unavailable")
                }
                return@launch
            }

            runCatching {
                withContext(Dispatchers.IO) {
                    val existingNames = engine.listFolders(null).map { it.name }.toSet()
                    var index = existingNames.size + 1
                    var candidate = "Local Test #$index"
                    while (existingNames.contains(candidate)) {
                        index++
                        candidate = "Local Test #$index"
                    }
                    val created = engine.createFolder(
                        parentId = null,
                        name = candidate,
                        source = FfiStorageSource.SavedMessages,
                    )
                    val info = engine.engineInfo()
                    val folders = engine.listFolders(null).map { FolderItem(it.id, it.name) }
                    Triple(created.name, info, folders)
                }
            }.fold(
                onSuccess = { (name, info, folders) ->
                    _uiState.update {
                        it.copy(
                            errorMessage = null,
                            engineVersion = info.version,
                            hasBuiltInCredentials = info.hasBuiltInCredentials,
                            folderCount = info.folderCount.toLong(),
                            fileCount = info.fileCount.toLong(),
                            pendingTransferCount = info.pendingTransferCount.toLong(),
                            rootFolders = folders,
                            statusNote = "Created \"$name\" in SQLite via Rust UniFFI",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(errorMessage = err.message ?: "Failed to create folder")
                    }
                },
            )
        }
    }

    fun toggleSearch(expanded: Boolean) {
        _uiState.update {
            it.copy(
                isSearchExpanded = expanded,
                searchQuery = if (expanded) it.searchQuery else "",
                searchHits = if (expanded) it.searchHits else emptyList(),
            )
        }
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(searchHits = emptyList()) }
            return
        }

        viewModelScope.launch {
            val engine = container.getEngine().getOrNull() ?: return@launch
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.searchFiles(trimmed, 25u).map {
                        FileItem(
                            id = it.id,
                            name = it.name,
                            mimeType = it.mimeType,
                            sizeBytes = it.sizeBytes.toLong(),
                        )
                    }
                }
            }.onSuccess { hits ->
                _uiState.update { state ->
                    if (state.searchQuery.trim() == trimmed) {
                        state.copy(searchHits = hits)
                    } else {
                        state
                    }
                }
            }
        }
    }

    private suspend fun attachListenerIfNeeded(engine: DriveEngine) {
        if (listenerAttached) return
        listenerAttached = true
        withContext(Dispatchers.IO) {
            engine.setEventListener(
                object : TransferEventListener {
                    override fun onEvent(event: FfiTransferEvent) {
                        // Refresh lightweight counts when scheduler emits events.
                        viewModelScope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    engine.engineInfo().pendingTransferCount.toLong()
                                }
                            }.onSuccess { pending ->
                                _uiState.update { it.copy(pendingTransferCount = pending) }
                            }
                        }
                    }
                },
            )
        }
    }

    class Factory(
        private val container: AppContainer,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(container) as T
        }
    }
}
