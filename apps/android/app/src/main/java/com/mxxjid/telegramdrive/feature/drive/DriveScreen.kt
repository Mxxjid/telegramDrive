package com.mxxjid.telegramdrive.feature.drive

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.mxxjid.telegramdrive.feature.media.TelegramPreviewKey
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mxxjid.telegramdrive.feature.auth.AuthUiState
import com.mxxjid.telegramdrive.feature.auth.ProxyUiState
import com.mxxjid.telegramdrive.feature.auth.Socks5ProxySheet
import com.mxxjid.telegramdrive.feature.auth.obsidianFieldColors
import com.mxxjid.telegramdrive.ui.components.EmptyStateCard
import com.mxxjid.telegramdrive.ui.components.ErrorStateCard
import com.mxxjid.telegramdrive.ui.components.OfflineBanner
import com.mxxjid.telegramdrive.ui.components.ShimmerBox
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.AmberWarning
import com.mxxjid.telegramdrive.ui.theme.ElectricCyan
import com.mxxjid.telegramdrive.ui.theme.ElevatedCard
import com.mxxjid.telegramdrive.ui.theme.EmeraldSuccess
import com.mxxjid.telegramdrive.ui.theme.HairlineBorder
import com.mxxjid.telegramdrive.ui.theme.InteractiveSurface
import com.mxxjid.telegramdrive.ui.theme.ObsidianBase
import com.mxxjid.telegramdrive.ui.theme.RoseError
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.theme.TextMuted
import com.mxxjid.telegramdrive.ui.theme.TextPrimary
import com.mxxjid.telegramdrive.ui.theme.TextSecondary
import com.mxxjid.telegramdrive.ui.util.Formatters

@Immutable
data class FileVisualStyle(
    val icon: ImageVector,
    val tint: Color,
    val badge: String,
)

object DriveUiHelpers {
    fun classifyFile(name: String, mimeType: String, isEncrypted: Boolean): FileVisualStyle {
        if (isEncrypted) {
            return FileVisualStyle(Icons.Rounded.Lock, AmberWarning, "VAULT")
        }
        val lowerMime = mimeType.lowercase()
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            lowerMime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "webm", "avi") ->
                FileVisualStyle(Icons.Rounded.VideoFile, ElectricCyan, "VIDEO")
            lowerMime.startsWith("audio/") || ext in setOf("mp3", "flac", "m4a", "ogg", "opus", "wav") ->
                FileVisualStyle(Icons.Rounded.AudioFile, EmeraldSuccess, "AUDIO")
            lowerMime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif") ->
                FileVisualStyle(Icons.Rounded.Image, Color(0xFFA78BFA), "IMAGE")
            lowerMime == "application/pdf" || ext == "pdf" ->
                FileVisualStyle(Icons.Rounded.PictureAsPdf, RoseError, "PDF")
            ext in setOf("zip", "rar", "7z", "tar", "gz") ->
                FileVisualStyle(Icons.Rounded.FolderZip, AmberWarning, "ZIP")
            else ->
                FileVisualStyle(Icons.Rounded.InsertDriveFile, TextSecondary, "FILE")
        }
    }

    fun formatBreadcrumbPath(crumbs: List<DriveFolderItem>): String {
        if (crumbs.isEmpty()) return "Home"
        return "Home / " + crumbs.joinToString(" / ") { it.name }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DriveBrowserScreen(
    state: DriveUiState,
    authState: AuthUiState,
    imageLoader: ImageLoader,
    onSelectRoot: (StorageRootItem) -> Unit,
    onOpenFolder: (DriveFolderItem) -> Unit,
    onNavigateToBreadcrumb: (String?) -> Unit,
    onNavigateUp: () -> Boolean,
    onToggleViewMode: () -> Unit,
    onSelectSort: (DriveSortOption) -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onRefresh: () -> Unit,
    onCreateSheetVisible: (Boolean) -> Unit,
    onNewFolderDialogVisible: (Boolean) -> Unit,
    onNewChannelDialogVisible: (Boolean) -> Unit,
    onCreateFolder: (String) -> Unit,
    onCreateChannel: (String) -> Unit,
    onUploadUris: (List<Uri>) -> Unit,
    onOpenMedia: (DriveFileItem) -> Unit,
    onSelectFile: (DriveFileItem?) -> Unit,
    onDownloadFile: (DriveFileItem) -> Unit,
    onRequestDeleteFile: (DriveFileItem?) -> Unit,
    onConfirmDeleteFile: (DriveFileItem, Boolean) -> Unit,
    onAccountSheetVisible: (Boolean) -> Unit,
    onOpenProxySheet: () -> Unit,
    onDismissProxySheet: () -> Unit,
    onSaveProxy: (ProxyUiState) -> Unit,
    onReconnect: () -> Unit,
    onSignOut: () -> Unit,
    onOpenSettings: () -> Unit,
    onClearNotice: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var sortMenuExpanded by remember { mutableStateOf(false) }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> /* Non-blocking: transfers proceed even if notification permission is denied. */ }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            onUploadUris(uris)
        }
    }

    BackHandler(enabled = state.currentFolderId != null) {
        onNavigateUp()
    }

    val isOnline = authState.account != null && authState.isConnected
    val displayingSearch = state.searchQuery.isNotBlank()
    val visibleFiles = if (displayingSearch) state.searchResults else state.files
    val visibleFolders = if (displayingSearch) emptyList() else state.folders

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DriveTheme.colors.background)
            .statusBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onAccountSheetVisible(true) }
                        .padding(vertical = 2.dp),
                ) {
                    Text(
                        text = "Telegram Drive",
                        style = MaterialTheme.typography.headlineSmall,
                        color = DriveTheme.colors.textPrimary,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val dotColor = when {
                            state.isRefreshing -> DriveTheme.colors.accent
                            isOnline -> DriveTheme.colors.success
                            else -> DriveTheme.colors.warning
                        }
                        val statusLabel = when {
                            state.isRefreshing -> "Syncing…"
                            isOnline && authState.proxy.isActive -> "Connected · SOCKS5"
                            isOnline -> "Connected"
                            authState.proxy.isActive -> "Offline · SOCKS5"
                            else -> "Offline cache"
                        }
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = DriveTheme.colors.textSecondary,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HeaderIconButton(
                        icon = if (state.isSearchExpanded) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = "Search",
                        tint = if (state.isSearchExpanded) DriveTheme.colors.accent else DriveTheme.colors.textPrimary,
                        onClick = { onToggleSearch(!state.isSearchExpanded) },
                    )
                    Box {
                        HeaderIconButton(
                            icon = Icons.Rounded.Sort,
                            contentDescription = "Sort",
                            tint = DriveTheme.colors.textPrimary,
                            onClick = { sortMenuExpanded = true },
                        )
                        DropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false },
                            containerColor = DriveTheme.colors.surface,
                        ) {
                            DriveSortOption.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = option.label,
                                            color = if (state.sortOption == option) DriveTheme.colors.accent else DriveTheme.colors.textPrimary,
                                        )
                                    },
                                    onClick = {
                                        sortMenuExpanded = false
                                        onSelectSort(option)
                                    },
                                )
                            }
                        }
                    }
                    HeaderIconButton(
                        icon = if (state.viewMode == DriveViewMode.Grid) Icons.Rounded.ViewAgenda else Icons.Rounded.GridView,
                        contentDescription = "Toggle layout",
                        tint = DriveTheme.colors.textPrimary,
                        onClick = onToggleViewMode,
                    )
                    HeaderIconButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = DriveTheme.colors.textPrimary,
                        onClick = onOpenSettings,
                    )
                }
            }

            // Collapsible debounced FTS5 search pill
            AnimatedVisibility(
                visible = state.isSearchExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchQueryChanged,
                    placeholder = { Text("Search files instantly (FTS5)…", color = DriveTheme.colors.textMuted) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = DriveTheme.colors.textSecondary) },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchQueryChanged("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = DriveTheme.colors.textSecondary)
                            }
                        }
                    },
                    singleLine = true,
                    shape = CircleShape,
                    colors = obsidianFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            // Storage roots horizontal switcher
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.roots, key = { it.id }) { root ->
                    val selected = root.id == state.selectedRootId
                    Text(
                        text = root.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) DriveTheme.colors.onAccent else DriveTheme.colors.textSecondary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (selected) DriveTheme.colors.accent else DriveTheme.colors.card)
                            .border(
                                width = 1.dp,
                                color = if (selected) DriveTheme.colors.accent else DriveTheme.colors.border,
                                shape = CircleShape,
                            )
                            .clickable { onSelectRoot(root) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
                item(key = "add-channel") {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(DriveTheme.colors.surface)
                            .border(1.dp, DriveTheme.colors.border, CircleShape)
                            .clickable { onNewChannelDialogVisible(true) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = DriveTheme.colors.accent,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Channel",
                            style = MaterialTheme.typography.labelMedium,
                            color = DriveTheme.colors.accent,
                        )
                    }
                }
            }

            // Virtual folder breadcrumb bar
            if (!displayingSearch && state.breadcrumbs.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Home",
                        style = MaterialTheme.typography.labelMedium,
                        color = DriveTheme.colors.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onNavigateToBreadcrumb(null) }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                    state.breadcrumbs.forEachIndexed { idx, crumb ->
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = DriveTheme.colors.textMuted,
                            modifier = Modifier.size(16.dp),
                        )
                        val isLeaf = idx == state.breadcrumbs.lastIndex
                        Text(
                            text = crumb.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isLeaf) DriveTheme.colors.textPrimary else DriveTheme.colors.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = !isLeaf) { onNavigateToBreadcrumb(crumb.id) }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // Notice banner
            if (!state.notice.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(DriveTheme.colors.accent.copy(alpha = 0.12f))
                        .border(1.dp, DriveTheme.colors.accent.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                        .clickable { onClearNotice() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = DriveTheme.colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = DriveTheme.colors.textSecondary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            // Main content with Pull-to-Refresh
            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f),
            ) {
                when {
                    state.isLoading -> {
                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item { ShimmerBox(Modifier.fillMaxWidth().height(72.dp)) }
                            item { ShimmerBox(Modifier.fillMaxWidth().height(110.dp)) }
                            item { ShimmerBox(Modifier.fillMaxWidth().height(110.dp)) }
                        }
                    }
                    state.errorMessage != null -> {
                        Box(modifier = Modifier.padding(16.dp)) {
                            ErrorStateCard(
                                title = "Unable to load Drive",
                                message = state.errorMessage,
                                onRetry = onRefresh,
                            )
                        }
                    }
                    visibleFolders.isEmpty() && visibleFiles.isEmpty() -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 140.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (!isOnline) {
                                item {
                                    OfflineBanner(message = "Showing local cached index. Pull to retry sync when online.")
                                }
                            }
                            item {
                                EmptyStateCard(
                                    icon = if (displayingSearch) Icons.Rounded.Search else Icons.Rounded.Folder,
                                    title = if (displayingSearch) "No matches found" else "This space is empty",
                                    description = if (displayingSearch) {
                                        "No indexed files match \"${state.searchQuery}\"."
                                    } else {
                                        "Tap + to upload files or create a virtual folder."
                                    },
                                )
                            }
                        }
                    }
                    state.viewMode == DriveViewMode.Grid -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 152.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (!isOnline) {
                                item(span = { GridItemSpan(2) }) {
                                    OfflineBanner(message = "Offline mode — browsing cached SQLite index.")
                                }
                            }
                            items(visibleFolders, key = { "folder-${it.id}" }) { folder ->
                                FolderCardGrid(
                                    folder = folder,
                                    onClick = { onOpenFolder(folder) },
                                )
                            }
                            items(visibleFiles, key = { "file-${it.id}" }) { file ->
                                FileCardGrid(
                                    file = file,
                                    imageLoader = imageLoader,
                                    onClick = { onOpenMedia(file) },
                                    onLongPress = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onSelectFile(file)
                                    },
                                )
                            }
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 152.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!isOnline) {
                                item {
                                    OfflineBanner(message = "Offline mode — browsing cached SQLite index.")
                                }
                            }
                            items(visibleFolders, key = { "folder-${it.id}" }) { folder ->
                                FolderRowList(folder = folder, onClick = { onOpenFolder(folder) })
                            }
                            items(visibleFiles, key = { "file-${it.id}" }) { file ->
                                FileRowList(
                                    file = file,
                                    imageLoader = imageLoader,
                                    onClick = { onOpenMedia(file) },
                                    onMoreClick = { onSelectFile(file) },
                                    onLongPress = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onSelectFile(file)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // FAB positioned cleanly above the frosted floating pill bottom nav bar.
        FloatingActionButton(
            onClick = { onCreateSheetVisible(true) },
            containerColor = DriveTheme.colors.accent,
            contentColor = DriveTheme.colors.onAccent,
            shape = RoundedCornerShape(18.dp),
            elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 104.dp),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "Create or upload")
        }
    }

    if (state.showCreateSheet) {
        CreateOrUploadSheet(
            onDismiss = { onCreateSheetVisible(false) },
            onUploadFiles = {
                onCreateSheetVisible(false)
                pickerLauncher.launch(arrayOf("*/*"))
            },
            onNewFolder = { onNewFolderDialogVisible(true) },
            onNewChannel = { onNewChannelDialogVisible(true) },
        )
    }

    if (state.showNewFolderDialog) {
        TextInputDialog(
            title = "New Virtual Folder",
            placeholder = "e.g., Invoices 2026",
            confirmLabel = "Create",
            onDismiss = { onNewFolderDialogVisible(false) },
            onConfirm = onCreateFolder,
        )
    }

    if (state.showNewChannelDialog) {
        TextInputDialog(
            title = "New Telegram Channel",
            placeholder = "e.g., Drive Backup",
            confirmLabel = "Create",
            onDismiss = { onNewChannelDialogVisible(false) },
            onConfirm = onCreateChannel,
        )
    }

    state.selectedFileForSheet?.let { file ->
        FileDetailsSheet(
            file = file,
            folderPath = DriveUiHelpers.formatBreadcrumbPath(state.breadcrumbs),
            onDismiss = { onSelectFile(null) },
            onOpen = {
                onSelectFile(null)
                onOpenMedia(file)
            },
            onDownload = { onDownloadFile(file) },
            onDelete = { onRequestDeleteFile(file) },
        )
    }

    state.filePendingDelete?.let { file ->
        DeleteFileDialog(
            file = file,
            onDismiss = { onRequestDeleteFile(null) },
            onRemoveLocally = { onConfirmDeleteFile(file, false) },
            onDeleteRemotely = { onConfirmDeleteFile(file, true) },
        )
    }

    if (state.showAccountSheet) {
        AccountConnectionSheet(
            authState = authState,
            onDismiss = { onAccountSheetVisible(false) },
            onOpenProxy = {
                onAccountSheetVisible(false)
                onOpenProxySheet()
            },
            onOpenSettings = {
                onAccountSheetVisible(false)
                onOpenSettings()
            },
            onReconnect = {
                onAccountSheetVisible(false)
                onReconnect()
            },
            onSignOut = {
                onAccountSheetVisible(false)
                onSignOut()
            },
        )
    }

    if (authState.showProxySheet) {
        Socks5ProxySheet(
            current = authState.proxy,
            errorMessage = authState.errorMessage,
            onDismiss = onDismissProxySheet,
            onSave = onSaveProxy,
        )
    }
}

@Composable
private fun HeaderIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(DriveTheme.colors.surface)
            .border(1.dp, DriveTheme.colors.border, CircleShape),
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun FolderCardGrid(folder: DriveFolderItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(DriveTheme.colors.card)
            .border(1.dp, DriveTheme.colors.border, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Folder,
            contentDescription = null,
            tint = DriveTheme.colors.accent,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = folder.name,
            style = MaterialTheme.typography.titleSmall,
            color = DriveTheme.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileCardGrid(
    file: DriveFileItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    val visual = DriveUiHelpers.classifyFile(file.name, file.mimeType, file.isEncrypted)
    val showThumb = !file.isEncrypted && visual.badge in setOf("IMAGE", "VIDEO")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(DriveTheme.colors.card)
            .border(1.dp, DriveTheme.colors.border, RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(12.dp),
    ) {
        if (showThumb) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(visual.tint.copy(alpha = 0.12f))
                    .border(1.dp, visual.tint.copy(alpha = 0.25f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(visual.icon, contentDescription = null, tint = visual.tint.copy(alpha = 0.55f), modifier = Modifier.size(26.dp))
                AsyncImage(
                    model = TelegramPreviewKey(fileId = file.id, mimeType = file.mimeType),
                    imageLoader = imageLoader,
                    contentDescription = file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Text(
                    text = if (file.hasManifest) "SPLIT" else visual.badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(visual.tint.copy(alpha = 0.14f))
                        .border(1.dp, visual.tint.copy(alpha = 0.28f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(visual.icon, contentDescription = null, tint = visual.tint, modifier = Modifier.size(20.dp))
                }
                Text(
                    text = if (file.hasManifest) "SPLIT" else visual.badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = visual.tint,
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = file.name,
            style = MaterialTheme.typography.titleSmall,
            color = DriveTheme.colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = Formatters.formatBytes(file.sizeBytes),
            style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
            color = DriveTheme.colors.textMuted,
        )
    }
}

@Composable
private fun FolderRowList(folder: DriveFolderItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DriveTheme.colors.card)
            .border(1.dp, DriveTheme.colors.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Folder, contentDescription = null, tint = DriveTheme.colors.accent, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = folder.name,
            style = MaterialTheme.typography.titleSmall,
            color = DriveTheme.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = DriveTheme.colors.textMuted, modifier = Modifier.size(18.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRowList(
    file: DriveFileItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    val visual = DriveUiHelpers.classifyFile(file.name, file.mimeType, file.isEncrypted)
    val showThumb = !file.isEncrypted && visual.badge in setOf("IMAGE", "VIDEO")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DriveTheme.colors.card)
            .border(1.dp, DriveTheme.colors.border, RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(visual.tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(visual.icon, contentDescription = null, tint = visual.tint, modifier = Modifier.size(20.dp))
            if (showThumb) {
                AsyncImage(
                    model = TelegramPreviewKey(fileId = file.id, mimeType = file.mimeType),
                    imageLoader = imageLoader,
                    contentDescription = file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = file.name,
                style = MaterialTheme.typography.titleSmall,
                color = DriveTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${Formatters.formatBytes(file.sizeBytes)} · ${if (file.hasManifest) "Split >2GB" else visual.badge}",
                style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                color = DriveTheme.colors.textMuted,
            )
        }
        IconButton(onClick = onMoreClick) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "File actions", tint = DriveTheme.colors.textSecondary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateOrUploadSheet(
    onDismiss: () -> Unit,
    onUploadFiles: () -> Unit,
    onNewFolder: () -> Unit,
    onNewChannel: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DriveTheme.colors.surface.copy(alpha = 0.96f),
        scrimColor = Color.Black.copy(alpha = 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = DriveTheme.colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Create or Upload", style = MaterialTheme.typography.titleMedium, color = DriveTheme.colors.textPrimary)
            Spacer(modifier = Modifier.height(4.dp))
            SheetActionRow(Icons.Rounded.UploadFile, "Upload Files", "Stream from device in 512 KiB chunks", DriveTheme.colors.accent, onUploadFiles)
            SheetActionRow(Icons.Rounded.CreateNewFolder, "New Virtual Folder", "Organize files inside current space", DriveTheme.colors.textPrimary, onNewFolder)
            SheetActionRow(Icons.Rounded.Add, "New Telegram Channel", "Create a private channel root", DriveTheme.colors.success, onNewChannel)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileDetailsSheet(
    file: DriveFileItem,
    folderPath: String,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val visual = DriveUiHelpers.classifyFile(file.name, file.mimeType, file.isEncrypted)
    val canStreamOrPreview = visual.badge in setOf("VIDEO", "AUDIO", "IMAGE", "PDF")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DriveTheme.colors.surface.copy(alpha = 0.96f),
        scrimColor = Color.Black.copy(alpha = 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = DriveTheme.colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(visual.icon, contentDescription = null, tint = visual.tint, modifier = Modifier.size(26.dp))
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(file.name, style = MaterialTheme.typography.titleMedium, color = DriveTheme.colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        text = "${Formatters.formatBytes(file.sizeBytes)} · ${file.mimeType}",
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                        color = DriveTheme.colors.textMuted,
                    )
                }
            }
            Text("Path: $folderPath", style = MaterialTheme.typography.bodySmall, color = DriveTheme.colors.textSecondary)
            Text(
                text = if (file.hasManifest) "Multi-part manifest file (>2 GB split)" else "Synced on Telegram",
                style = MaterialTheme.typography.labelSmall,
                color = DriveTheme.colors.success,
            )
            Spacer(modifier = Modifier.height(6.dp))
            if (canStreamOrPreview) {
                Button(
                    onClick = onOpen,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = DriveTheme.colors.success, contentColor = DriveTheme.colors.onAccent),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (visual.badge == "VIDEO" || visual.badge == "AUDIO") "Stream Now" else "Preview Now")
                }
            }
            Button(
                onClick = onDownload,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DriveTheme.colors.accent, contentColor = DriveTheme.colors.onAccent),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Download to Device")
            }
            OutlinedButton(
                onClick = onDelete,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, DriveTheme.colors.error.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DriveTheme.colors.error),
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Delete File")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountConnectionSheet(
    authState: AuthUiState,
    onDismiss: () -> Unit,
    onOpenProxy: () -> Unit,
    onOpenSettings: () -> Unit,
    onReconnect: () -> Unit,
    onSignOut: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DriveTheme.colors.surface.copy(alpha = 0.96f),
        scrimColor = Color.Black.copy(alpha = 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = DriveTheme.colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = authState.account?.firstName ?: "Offline Workspace",
                style = MaterialTheme.typography.titleMedium,
                color = DriveTheme.colors.textPrimary,
            )
            authState.account?.username?.let {
                Text("@$it", style = MaterialTheme.typography.bodySmall, color = DriveTheme.colors.accent)
            }
            SheetActionRow(Icons.Rounded.Settings, "Settings", "Theme, App Lock PIN, storage cache & account", DriveTheme.colors.accent, onOpenSettings)
            SheetActionRow(
                Icons.Rounded.Security,
                "SOCKS5 Proxy",
                if (authState.proxy.isActive) "${authState.proxy.host}:${authState.proxy.portText}" else "Disabled",
                if (authState.proxy.isActive) DriveTheme.colors.success else DriveTheme.colors.textPrimary,
                onOpenProxy,
            )
            if (!authState.isConnected) {
                SheetActionRow(Icons.Rounded.Search, "Reconnect to Telegram", "Retry MTProto session connection", DriveTheme.colors.accent, onReconnect)
            }
            SheetActionRow(Icons.AutoMirrored.Rounded.Logout, "Sign Out", "Log out remotely and wipe local session", DriveTheme.colors.error, onSignOut)
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DriveTheme.colors.card)
            .border(1.dp, DriveTheme.colors.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium), color = tint)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = DriveTheme.colors.textMuted)
        }
    }
}

@Composable
private fun TextInputDialog(
    title: String,
    placeholder: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DriveTheme.colors.surface,
        title = { Text(title, color = DriveTheme.colors.textPrimary) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                placeholder = { Text(placeholder, color = DriveTheme.colors.textMuted) },
                singleLine = true,
                colors = obsidianFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = value.trim().isNotEmpty()) {
                Text(confirmLabel, color = DriveTheme.colors.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = DriveTheme.colors.textSecondary)
            }
        },
    )
}

@Composable
private fun DeleteFileDialog(
    file: DriveFileItem,
    onDismiss: () -> Unit,
    onRemoveLocally: () -> Unit,
    onDeleteRemotely: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DriveTheme.colors.surface,
        title = { Text("Delete \"${file.name}\"?", color = DriveTheme.colors.textPrimary) },
        text = {
            Text(
                "Choose whether to remove this entry only from the local index or also delete the message on Telegram.",
                color = DriveTheme.colors.textSecondary,
            )
        },
        confirmButton = {
            TextButton(onClick = onDeleteRemotely) {
                Text("Delete from Telegram too", color = DriveTheme.colors.error)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = DriveTheme.colors.textSecondary)
                }
                TextButton(onClick = onRemoveLocally) {
                    Text("Local only", color = DriveTheme.colors.accent)
                }
            }
        },
    )
}
