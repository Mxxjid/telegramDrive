package com.mxxjid.telegramdrive.feature.drive

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mxxjid.telegramdrive.core.preferences.DefaultDriveLayout
import com.mxxjid.telegramdrive.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.drive_ffi.FfiFileNode
import uniffi.drive_ffi.FfiFileSortField
import uniffi.drive_ffi.FfiFolderNode
import uniffi.drive_ffi.FfiRemoteChannel
import uniffi.drive_ffi.FfiSortOrder
import uniffi.drive_ffi.FfiStorageSource

@Immutable
enum class DriveViewMode {
    Grid,
    List,
}

@Immutable
enum class DriveSortOption(val label: String, val field: FfiFileSortField, val order: FfiSortOrder) {
    DateNewest("Date", FfiFileSortField.UPDATED_AT, FfiSortOrder.DESC),
    NameAsc("Name", FfiFileSortField.NAME, FfiSortOrder.ASC),
    SizeLargest("Size", FfiFileSortField.SIZE_BYTES, FfiSortOrder.DESC),
}

@Immutable
data class StorageRootItem(
    val id: String,
    val title: String,
    val source: FfiStorageSource,
)

@Immutable
data class DriveFolderItem(
    val id: String,
    val name: String,
    val parentId: String?,
    val source: FfiStorageSource,
)

@Immutable
data class DriveFileItem(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val updatedAtEpochSec: Long,
    val isEncrypted: Boolean,
    val hasManifest: Boolean,
    val raw: FfiFileNode,
)

@Immutable
data class FolderDeleteStats(
    val subfolderCount: Int,
    val fileCount: Int,
)

/**
 * Pure hierarchy helpers backing folder rename validation and cycle-free folder moves.
 */
object FolderHierarchyRules {
    /** Returns `folderId` plus all descendant folder IDs so moves cannot introduce cycles. */
    fun excludedIdsForMove(folderId: String, allFolders: List<DriveFolderItem>): Set<String> {
        val childrenByParent = allFolders.groupBy { it.parentId }
        val excluded = mutableSetOf(folderId)
        val queue = ArrayDeque<String>()
        queue.add(folderId)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (child in childrenByParent[current].orEmpty()) {
                if (excluded.add(child.id)) {
                    queue.add(child.id)
                }
            }
        }
        return excluded
    }

    /** Returns an inline validation error message, or `null` when the folder name is valid. */
    fun validateFolderName(raw: String): String? {
        val trimmed = raw.trim()
        return when {
            trimmed.isEmpty() -> "Folder name cannot be empty"
            trimmed == "." || trimmed.contains("..") -> "Folder name cannot contain '..'"
            trimmed.contains('/') || trimmed.contains('\\') -> "Folder name cannot contain '/'"
            else -> null
        }
    }

    fun formatDeleteSummary(folderName: String, stats: FolderDeleteStats): String {
        val parts = mutableListOf<String>()
        if (stats.subfolderCount > 0) {
            parts.add("${stats.subfolderCount} subfolder${if (stats.subfolderCount == 1) "" else "s"}")
        }
        if (stats.fileCount > 0) {
            parts.add("${stats.fileCount} file${if (stats.fileCount == 1) "" else "s"}")
        }
        return if (parts.isEmpty()) {
            "Delete empty folder \"$folderName\"?"
        } else {
            "Delete \"$folderName\" along with ${parts.joinToString(" and ")}?"
        }
    }
}

@Immutable
data class DriveUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val notice: String? = null,
    val viewMode: DriveViewMode = DriveViewMode.Grid,
    val sortOption: DriveSortOption = DriveSortOption.DateNewest,
    val roots: List<StorageRootItem> = listOf(
        StorageRootItem("saved", "Saved Messages", FfiStorageSource.SavedMessages),
    ),
    val selectedRootId: String = "saved",
    val currentFolderId: String? = null,
    val breadcrumbs: List<DriveFolderItem> = emptyList(),
    val folders: List<DriveFolderItem> = emptyList(),
    val allFolders: List<DriveFolderItem> = emptyList(),
    val files: List<DriveFileItem> = emptyList(),
    val isSearchExpanded: Boolean = false,
    val searchQuery: String = "",
    val searchResults: List<DriveFileItem> = emptyList(),
    val selectedFileForSheet: DriveFileItem? = null,
    val filePendingMove: DriveFileItem? = null,
    val filePendingDelete: DriveFileItem? = null,
    val folderPendingActions: DriveFolderItem? = null,
    val folderPendingRename: DriveFolderItem? = null,
    val folderPendingMove: DriveFolderItem? = null,
    val folderPendingDelete: Pair<DriveFolderItem, FolderDeleteStats>? = null,
    val showCreateSheet: Boolean = false,
    val showNewFolderDialog: Boolean = false,
    val showNewChannelDialog: Boolean = false,
    val showAccountSheet: Boolean = false,
) {
    val selectedRoot: StorageRootItem
        get() = roots.firstOrNull { it.id == selectedRootId } ?: roots.first()
}

@OptIn(FlowPreview::class)
class DriveViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DriveUiState())
    val uiState: StateFlow<DriveUiState> = _uiState.asStateFlow()

    private val searchFlow = MutableStateFlow("")

    init {
        viewModelScope.launch {
            val prefs = runCatching { container.appPreferences.state.first() }.getOrNull()
            if (prefs != null) {
                _uiState.update {
                    it.copy(
                        viewMode = if (prefs.defaultDriveLayout == DefaultDriveLayout.LIST) {
                            DriveViewMode.List
                        } else {
                            DriveViewMode.Grid
                        },
                    )
                }
            }
            loadDirectory(folderId = null, showSpinner = true)
        }
        viewModelScope.launch {
            searchFlow
                .debounce(120L)
                .distinctUntilChanged()
                .collect { query ->
                    runLocalSearch(query)
                }
        }
    }

    fun selectRoot(root: StorageRootItem) {
        _uiState.update {
            it.copy(
                selectedRootId = root.id,
                currentFolderId = null,
                breadcrumbs = emptyList(),
                isSearchExpanded = false,
                searchQuery = "",
                searchResults = emptyList(),
            )
        }
        searchFlow.value = ""
        loadDirectory(folderId = null, showSpinner = true)
    }

    fun openFolder(folder: DriveFolderItem) {
        _uiState.update { it.copy(currentFolderId = folder.id) }
        loadDirectory(folderId = folder.id, showSpinner = false)
    }

    fun navigateToBreadcrumb(folderId: String?) {
        _uiState.update { it.copy(currentFolderId = folderId) }
        loadDirectory(folderId = folderId, showSpinner = false)
    }

    fun navigateUp(): Boolean {
        val current = _uiState.value.currentFolderId ?: return false
        val crumbs = _uiState.value.breadcrumbs
        val idx = crumbs.indexOfFirst { it.id == current }
        val parentId = if (idx > 0) crumbs[idx - 1].id else null
        navigateToBreadcrumb(parentId)
        return true
    }

    fun toggleViewMode() {
        _uiState.update {
            it.copy(
                viewMode = if (it.viewMode == DriveViewMode.Grid) DriveViewMode.List else DriveViewMode.Grid,
            )
        }
    }

    fun selectSort(option: DriveSortOption) {
        _uiState.update { it.copy(sortOption = option) }
        loadDirectory(folderId = _uiState.value.currentFolderId, showSpinner = false)
    }

    fun toggleSearch(expanded: Boolean) {
        _uiState.update {
            it.copy(
                isSearchExpanded = expanded,
                searchQuery = if (expanded) it.searchQuery else "",
                searchResults = if (expanded) it.searchResults else emptyList(),
            )
        }
        if (!expanded) searchFlow.value = ""
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchFlow.value = query
    }

    fun refresh(isOnline: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
            val engine = container.getEngine().getOrElse { err ->
                _uiState.update { it.copy(isRefreshing = false, errorMessage = err.message) }
                return@launch
            }

            if (isOnline) {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val channels = engine.listDriveChannels()
                        engine.syncSource(_uiState.value.selectedRoot.source)
                        channels
                    }
                }.onSuccess { channels ->
                    applyChannels(channels)
                }.onFailure { err ->
                    _uiState.update { it.copy(notice = err.message ?: "Sync failed — showing cached index") }
                }
            }

            loadDirectoryInternal(engine, _uiState.value.currentFolderId, showSpinner = false)
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    fun loadChannelsIfOnline(isOnline: Boolean) {
        if (!isOnline) return
        viewModelScope.launch {
            val engine = container.getEngine().getOrNull() ?: return@launch
            runCatching {
                withContext(Dispatchers.IO) { engine.listDriveChannels() }
            }.onSuccess { applyChannels(it) }
        }
    }

    fun createVirtualFolder(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val engine = container.getEngine().getOrElse { err ->
                _uiState.update { it.copy(errorMessage = err.message) }
                return@launch
            }
            val state = _uiState.value
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.createFolder(
                        parentId = state.currentFolderId,
                        name = trimmed,
                        source = state.selectedRoot.source,
                    )
                }
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        showNewFolderDialog = false,
                        showCreateSheet = false,
                        notice = "Created folder \"$trimmed\"",
                    )
                }
                loadDirectoryInternal(engine, state.currentFolderId, showSpinner = false)
                loadAllFolders()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        showNewFolderDialog = false,
                        notice = err.message ?: "Could not create folder",
                    )
                }
            }
        }
    }

    fun createDriveChannel(title: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val engine = container.getEngine().getOrElse { err ->
                _uiState.update { it.copy(notice = err.message) }
                return@launch
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.createDriveChannel(trimmed)
                }
            }.onSuccess { created ->
                val newRoot = StorageRootItem(
                    id = "ch-${created.chatId}",
                    title = created.title,
                    source = FfiStorageSource.PrivateChannel(created.chatId),
                )
                _uiState.update { state ->
                    state.copy(
                        roots = (state.roots + newRoot).distinctBy { it.id },
                        selectedRootId = newRoot.id,
                        currentFolderId = null,
                        breadcrumbs = emptyList(),
                        showNewChannelDialog = false,
                        showCreateSheet = false,
                        notice = "Created channel \"${created.title}\"",
                    )
                }
                loadDirectoryInternal(engine, null, showSpinner = false)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        showNewChannelDialog = false,
                        notice = err.message ?: "Failed to create Telegram channel",
                    )
                }
            }
        }
    }

    fun uploadFiles(uris: List<Uri>) {
        _uiState.update { it.copy(showCreateSheet = false) }
        container.transferCoordinator.enqueueUploads(uris, _uiState.value.currentFolderId)
    }

    fun downloadFile(file: DriveFileItem) {
        _uiState.update { it.copy(selectedFileForSheet = null) }
        container.transferCoordinator.enqueueDownload(file.raw)
    }

    fun deleteFile(file: DriveFileItem, deleteRemote: Boolean) {
        _uiState.update { it.copy(filePendingDelete = null, selectedFileForSheet = null) }
        viewModelScope.launch {
            val engine = container.getEngine().getOrNull() ?: return@launch
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.deleteFile(file.id, deleteRemote)
                }
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        notice = if (deleteRemote) {
                            "Deleted \"${file.name}\" locally and on Telegram"
                        } else {
                            "Removed \"${file.name}\" from local index"
                        },
                    )
                }
                loadDirectoryInternal(engine, _uiState.value.currentFolderId, showSpinner = false)
                if (_uiState.value.searchQuery.isNotBlank()) {
                    runLocalSearch(_uiState.value.searchQuery)
                }
            }.onFailure { err ->
                _uiState.update { it.copy(notice = err.message ?: "Failed to delete file") }
            }
        }
    }

    fun loadAllFolders() {
        viewModelScope.launch {
            val engine = container.getEngine().getOrNull() ?: return@launch
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.listAllFolders().map {
                        DriveFolderItem(
                            id = it.id,
                            name = it.name,
                            parentId = it.parentId,
                            source = it.source,
                        )
                    }
                }
            }.onSuccess { all ->
                _uiState.update { it.copy(allFolders = all) }
            }
        }
    }

    fun openMoveSheet(file: DriveFileItem) {
        _uiState.update { it.copy(selectedFileForSheet = null, filePendingMove = file) }
        loadAllFolders()
    }

    fun dismissMoveSheet() {
        _uiState.update { it.copy(filePendingMove = null) }
    }

    fun moveFile(file: DriveFileItem, targetFolderId: String?, onMoved: ((String) -> Unit)? = null) {
        _uiState.update { it.copy(filePendingMove = null, selectedFileForSheet = null) }
        viewModelScope.launch {
            val engine = container.getEngine().getOrNull() ?: return@launch
            val destinationLabel = if (targetFolderId == null) {
                "Drive"
            } else {
                _uiState.value.allFolders.firstOrNull { it.id == targetFolderId }?.name ?: "Folder"
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.moveFile(file.id, targetFolderId)
                }
            }.onSuccess {
                val msg = "Moved to $destinationLabel"
                _uiState.update { it.copy(notice = msg) }
                onMoved?.invoke(msg)
                loadDirectoryInternal(engine, _uiState.value.currentFolderId, showSpinner = false)
                if (_uiState.value.searchQuery.isNotBlank()) {
                    runLocalSearch(_uiState.value.searchQuery)
                }
            }.onFailure { err ->
                _uiState.update { it.copy(notice = err.message ?: "Failed to move file") }
            }
        }
    }

    fun reloadCurrentDirectory() {
        loadDirectory(_uiState.value.currentFolderId, showSpinner = false)
    }

    fun setCreateSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showCreateSheet = visible) }
    }

    fun setNewFolderDialogVisible(visible: Boolean) {
        _uiState.update { it.copy(showNewFolderDialog = visible, showCreateSheet = false) }
    }

    fun setNewChannelDialogVisible(visible: Boolean) {
        _uiState.update { it.copy(showNewChannelDialog = visible, showCreateSheet = false) }
    }

    fun setSelectedFileForSheet(file: DriveFileItem?) {
        _uiState.update { it.copy(selectedFileForSheet = file) }
    }

    fun setFilePendingDelete(file: DriveFileItem?) {
        _uiState.update { it.copy(filePendingDelete = file) }
    }

    fun setAccountSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showAccountSheet = visible) }
    }

    fun clearNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    fun openFolderActions(folder: DriveFolderItem) {
        _uiState.update { it.copy(folderPendingActions = folder) }
    }

    fun dismissFolderActions() {
        _uiState.update { it.copy(folderPendingActions = null) }
    }

    fun openRenameFolderDialog(folder: DriveFolderItem) {
        _uiState.update { it.copy(folderPendingActions = null, folderPendingRename = folder) }
    }

    fun dismissRenameFolderDialog() {
        _uiState.update { it.copy(folderPendingRename = null) }
    }

    fun renameFolder(
        folder: DriveFolderItem,
        newName: String,
        onResult: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        val trimmed = newName.trim()
        val validationError = FolderHierarchyRules.validateFolderName(trimmed)
        if (validationError != null) {
            onResult(false, validationError)
            return
        }
        _uiState.update { it.copy(folderPendingRename = null, folderPendingActions = null) }
        viewModelScope.launch {
            val engine = container.getEngine().getOrElse { err ->
                onResult(false, err.message ?: "Core engine unavailable")
                return@launch
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.renameFolder(folder.id, trimmed)
                }
            }.onSuccess {
                loadDirectoryInternal(engine, _uiState.value.currentFolderId, showSpinner = false)
                loadAllFolders()
                onResult(true, "Renamed to $trimmed")
            }.onFailure { err ->
                onResult(false, err.message ?: "Failed to rename folder")
            }
        }
    }

    fun openMoveFolderSheet(folder: DriveFolderItem) {
        _uiState.update { it.copy(folderPendingActions = null, folderPendingMove = folder) }
        loadAllFolders()
    }

    fun dismissMoveFolderSheet() {
        _uiState.update { it.copy(folderPendingMove = null) }
    }

    fun moveFolder(
        folder: DriveFolderItem,
        targetParentId: String?,
        onResult: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        _uiState.update { it.copy(folderPendingMove = null, folderPendingActions = null) }
        viewModelScope.launch {
            val engine = container.getEngine().getOrElse { err ->
                onResult(false, err.message ?: "Core engine unavailable")
                return@launch
            }
            val destLabel = if (targetParentId == null) {
                "Drive"
            } else {
                _uiState.value.allFolders.firstOrNull { it.id == targetParentId }?.name ?: "folder"
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.moveFolder(folder.id, targetParentId)
                }
            }.onSuccess {
                loadDirectoryInternal(engine, _uiState.value.currentFolderId, showSpinner = false)
                loadAllFolders()
                onResult(true, "Moved to $destLabel")
            }.onFailure { err ->
                onResult(false, err.message ?: "Failed to move folder")
            }
        }
    }

    fun openDeleteFolderDialog(folder: DriveFolderItem) {
        _uiState.update { it.copy(folderPendingActions = null) }
        viewModelScope.launch {
            val engine = container.getEngine().getOrNull() ?: return@launch
            val stats = withContext(Dispatchers.IO) {
                runCatching { engine.folderStats(folder.id) }.getOrNull()?.let { s ->
                    FolderDeleteStats(
                        subfolderCount = (s.deletedFolders.toInt() - 1).coerceAtLeast(0),
                        fileCount = s.deletedFiles.toInt(),
                    )
                } ?: FolderDeleteStats(0, 0)
            }
            _uiState.update { it.copy(folderPendingDelete = folder to stats) }
        }
    }

    fun dismissDeleteFolderDialog() {
        _uiState.update { it.copy(folderPendingDelete = null) }
    }

    fun deleteFolder(
        folder: DriveFolderItem,
        deleteRemote: Boolean,
        onResult: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        _uiState.update { it.copy(folderPendingDelete = null, folderPendingActions = null) }
        viewModelScope.launch {
            val engine = container.getEngine().getOrElse { err ->
                onResult(false, err.message ?: "Core engine unavailable")
                return@launch
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.deleteFolder(folder.id, deleteRemote)
                }
            }.onSuccess { summary ->
                val targetReloadId = if (_uiState.value.currentFolderId == folder.id) {
                    folder.parentId
                } else {
                    _uiState.value.currentFolderId
                }
                _uiState.update { it.copy(currentFolderId = targetReloadId) }
                loadDirectoryInternal(engine, targetReloadId, showSpinner = false)
                loadAllFolders()
                val fileCount = summary.deletedFiles.toInt()
                val msg = if (fileCount > 0) {
                    "Deleted folder & $fileCount file${if (fileCount == 1) "" else "s"}"
                } else {
                    "Deleted folder \"${folder.name}\""
                }
                onResult(true, msg)
            }.onFailure { err ->
                onResult(false, err.message ?: "Failed to delete folder")
            }
        }
    }

    private fun applyChannels(channels: List<FfiRemoteChannel>) {
        val savedRoot = StorageRootItem("saved", "Saved Messages", FfiStorageSource.SavedMessages)
        val channelRoots = channels.map {
            StorageRootItem(
                id = "ch-${it.chatId}",
                title = it.title,
                source = FfiStorageSource.PrivateChannel(it.chatId),
            )
        }
        _uiState.update { it.copy(roots = listOf(savedRoot) + channelRoots) }
    }

    private fun loadDirectory(folderId: String?, showSpinner: Boolean) {
        viewModelScope.launch {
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
                return@launch
            }
            loadDirectoryInternal(engine, folderId, showSpinner)
        }
    }

    private suspend fun loadDirectoryInternal(
        engine: uniffi.drive_ffi.DriveEngine,
        folderId: String?,
        showSpinner: Boolean,
    ) {
        val state = _uiState.value
        val sort = state.sortOption
        val selectedSource = state.selectedRoot.source

        runCatching {
            withContext(Dispatchers.IO) {
                val folders = engine.listFolders(folderId)
                    .filter { folder ->
                        folderId != null || sameRoot(folder.source, selectedSource)
                    }
                    .map { it.toItem() }

                val files = engine.listFilesSorted(
                    folderId = folderId,
                    sortBy = sort.field,
                    sortOrder = sort.order,
                    limit = 200u,
                    offset = 0u,
                ).map { it.toItem() }

                val crumbs = if (folderId != null) {
                    engine.getFolderBreadcrumbs(folderId).map { it.toItem() }
                } else {
                    emptyList()
                }
                Triple(folders, files, crumbs)
            }
        }.onSuccess { (folders, files, crumbs) ->
            _uiState.update {
                it.copy(
                    isLoading = false,
                    errorMessage = null,
                    folders = folders,
                    files = files,
                    breadcrumbs = crumbs,
                )
            }
        }.onFailure { err ->
            if (showSpinner) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = err.message ?: "Failed to load folder")
                }
            } else {
                _uiState.update { it.copy(notice = err.message) }
            }
        }
    }

    private suspend fun runLocalSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(searchResults = emptyList()) }
            return
        }
        val engine = container.getEngine().getOrNull() ?: return
        runCatching {
            withContext(Dispatchers.IO) {
                engine.searchFiles(trimmed, 50u).map { it.toItem() }
            }
        }.onSuccess { hits ->
            _uiState.update {
                if (it.searchQuery.trim() == trimmed) it.copy(searchResults = hits) else it
            }
        }
    }

    private fun sameRoot(a: FfiStorageSource, b: FfiStorageSource): Boolean = when {
        a is FfiStorageSource.SavedMessages && b is FfiStorageSource.SavedMessages -> true
        a is FfiStorageSource.PrivateChannel && b is FfiStorageSource.PrivateChannel -> a.chatId == b.chatId
        a is FfiStorageSource.SupergroupTopic && b is FfiStorageSource.SupergroupTopic ->
            a.chatId == b.chatId && a.topicId == b.topicId
        else -> false
    }

    private fun FfiFolderNode.toItem() = DriveFolderItem(
        id = id,
        name = name,
        parentId = parentId,
        source = source,
    )

    private fun FfiFileNode.toItem() = DriveFileItem(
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
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DriveViewModel(container) as T
        }
    }
}
