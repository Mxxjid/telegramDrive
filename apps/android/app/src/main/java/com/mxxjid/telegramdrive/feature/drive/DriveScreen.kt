package com.mxxjid.telegramdrive.feature.drive

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import com.mxxjid.telegramdrive.ui.components.LocalAppHaptics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil3.ImageLoader
import com.mxxjid.telegramdrive.feature.auth.AuthUiState
import com.mxxjid.telegramdrive.feature.auth.ProxyUiState
import com.mxxjid.telegramdrive.feature.auth.Socks5ProxySheet
import com.mxxjid.telegramdrive.feature.auth.obsidianFieldColors
import com.mxxjid.telegramdrive.ui.components.DriveMotion
import com.mxxjid.telegramdrive.ui.components.EmptyStateCard
import com.mxxjid.telegramdrive.ui.components.ErrorStateCard
import com.mxxjid.telegramdrive.ui.components.FileCategory
import com.mxxjid.telegramdrive.ui.components.FilePreviewTile
import com.mxxjid.telegramdrive.ui.components.FileVisualStyle
import com.mxxjid.telegramdrive.ui.components.FileVisuals
import com.mxxjid.telegramdrive.ui.components.OfflineBanner
import com.mxxjid.telegramdrive.ui.components.ShimmerBox
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.util.Formatters

object DriveUiHelpers {
    fun classifyFile(
        name: String,
        mimeType: String,
        isEncrypted: Boolean,
        isLight: Boolean = false,
    ): FileVisualStyle = FileVisuals.classify(name, mimeType, isEncrypted, isLight)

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
    onRequestMoveFile: (DriveFileItem) -> Unit,
    onDismissMoveSheet: () -> Unit,
    onConfirmMoveFile: (DriveFileItem, String?) -> Unit,
    onRequestDeleteFile: (DriveFileItem?) -> Unit,
    onConfirmDeleteFile: (DriveFileItem, Boolean) -> Unit,
    onOpenFolderActions: (DriveFolderItem) -> Unit,
    onDismissFolderActions: () -> Unit,
    onRequestRenameFolder: (DriveFolderItem) -> Unit,
    onDismissRenameFolder: () -> Unit,
    onConfirmRenameFolder: (DriveFolderItem, String) -> Unit,
    onRequestMoveFolder: (DriveFolderItem) -> Unit,
    onDismissMoveFolder: () -> Unit,
    onConfirmMoveFolder: (DriveFolderItem, String?) -> Unit,
    onRequestDeleteFolder: (DriveFolderItem) -> Unit,
    onDismissDeleteFolder: () -> Unit,
    onConfirmDeleteFolder: (DriveFolderItem, Boolean) -> Unit,
    onAccountSheetVisible: (Boolean) -> Unit,
    onOpenProxySheet: () -> Unit,
    onDismissProxySheet: () -> Unit,
    onSaveProxy: (ProxyUiState) -> Unit,
    onReconnect: () -> Unit,
    onSignOut: () -> Unit,
    onOpenSettings: () -> Unit,
    onClearNotice: () -> Unit,
) {
    val colors = DriveTheme.colors
    val context = LocalContext.current
    val haptics = LocalAppHaptics.current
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

    val statusColor = when {
        state.isRefreshing -> colors.accent
        isOnline -> colors.success
        else -> colors.warning
    }
    val accountInitial = (authState.account?.firstName?.firstOrNull() ?: 'T').uppercaseChar().toString()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Slim, uncluttered top row: Search pill + Account/Settings status avatar.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Sleek 48dp FTS5 search bar pill.
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(CircleShape)
                        .background(colors.card)
                        .border(
                            width = 1.dp,
                            color = if (displayingSearch) colors.accent.copy(alpha = 0.5f) else colors.border,
                            shape = CircleShape,
                        )
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = if (displayingSearch) colors.accent else colors.textMuted,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (state.searchQuery.isEmpty()) {
                            Text(
                                text = "Search Drive…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = state.searchQuery,
                            onValueChange = {
                                if (!state.isSearchExpanded && it.isNotEmpty()) {
                                    onToggleSearch(true)
                                }
                                onSearchQueryChanged(it)
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                            cursorBrush = SolidColor(colors.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    AnimatedVisibility(
                        visible = state.searchQuery.isNotEmpty(),
                        enter = fadeIn() + scaleIn(initialScale = 0.7f),
                        exit = fadeOut() + scaleOut(targetScale = 0.7f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .pressScale(pressedScale = 0.88f)
                                .clip(CircleShape)
                                .background(colors.surface)
                                .clickable {
                                    onSearchQueryChanged("")
                                    onToggleSearch(false)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear search",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }

                // Clean 42dp profile avatar with live status dot.
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .pressScale(pressedScale = 0.92f, hapticOnPress = true)
                        .clickable { onAccountSheetVisible(true) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = if (colors.isLight) 0.14f else 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = accountInitial,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = colors.accent,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(1.dp)
                            .size(11.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                            .border(2.dp, colors.background, CircleShape),
                    )
                }
            }

            // 2. Ultra-clean compact control bar: Sort pill (left) + Segmented Grid/List toggle (right).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 2.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val sortLabel = when (state.sortOption) {
                    DriveSortOption.DateNewest -> "Date ↓"
                    DriveSortOption.NameAsc -> "Name A–Z"
                    DriveSortOption.SizeLargest -> "Size ↓"
                }
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .pressScale(pressedScale = 0.94f, hapticOnPress = true)
                        .clip(CircleShape)
                        .background(colors.surface)
                        .clickable { sortMenuExpanded = true }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = sortLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Sort options",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }

                // Clean 2-part segmented Grid / List toggle.
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(colors.surface)
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val isGrid = state.viewMode == DriveViewMode.Grid
                    Box(
                        modifier = Modifier
                            .size(width = 38.dp, height = 30.dp)
                            .pressScale(pressedScale = 0.90f, hapticOnPress = true)
                            .clip(CircleShape)
                            .background(if (isGrid) colors.card else Color.Transparent)
                            .clickable { if (!isGrid) onToggleViewMode() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GridView,
                            contentDescription = "Grid view",
                            tint = if (isGrid) colors.textPrimary else colors.textMuted,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(width = 38.dp, height = 30.dp)
                            .pressScale(pressedScale = 0.90f, hapticOnPress = true)
                            .clip(CircleShape)
                            .background(if (!isGrid) colors.card else Color.Transparent)
                            .clickable { if (isGrid) onToggleViewMode() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ViewAgenda,
                            contentDescription = "List view",
                            tint = if (!isGrid) colors.textPrimary else colors.textMuted,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }

            // 3. Animated breadcrumb strip when inside a nested folder.
            AnimatedVisibility(
                visible = !displayingSearch && state.breadcrumbs.isNotEmpty(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Home",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = colors.accent,
                        modifier = Modifier
                            .pressScale(pressedScale = 0.94f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onNavigateToBreadcrumb(null) }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                    state.breadcrumbs.forEachIndexed { idx, crumb ->
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = colors.textMuted,
                            modifier = Modifier.size(16.dp),
                        )
                        val isLeaf = idx == state.breadcrumbs.lastIndex
                        Text(
                            text = crumb.name,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (isLeaf) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (isLeaf) colors.textPrimary else colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .pressScale(enabled = !isLeaf, pressedScale = 0.94f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !isLeaf) { onNavigateToBreadcrumb(crumb.id) }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // Route transient notices to the global auto-dismiss floating toast.
            val toastController = com.mxxjid.telegramdrive.ui.components.LocalToastController.current
            androidx.compose.runtime.LaunchedEffect(state.notice) {
                val msg = state.notice
                if (!msg.isNullOrBlank()) {
                    toastController.show(msg)
                    onClearNotice()
                }
            }

            // 4. Main content with Pull-to-Refresh & smooth Grid/List AnimatedContent switch.
            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f),
            ) {
                when {
                    state.isLoading -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 152.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            item(span = { GridItemSpan(2) }) {
                                ShimmerBox(Modifier.fillMaxWidth().height(54.dp))
                            }
                            items(6) {
                                ShimmerBox(Modifier.fillMaxWidth().height(168.dp))
                            }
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
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 152.dp),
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

                    else -> {
                        AnimatedContent(
                            targetState = state.viewMode,
                            transitionSpec = { DriveMotion.layoutSwitchTransform() },
                            label = "drive-layout-switch",
                            modifier = Modifier.fillMaxSize(),
                        ) { mode ->
                            if (mode == DriveViewMode.Grid) {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(2),
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 164.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (!isOnline) {
                                        item(span = { GridItemSpan(2) }, key = "offline-banner") {
                                            OfflineBanner(message = "Offline mode — browsing cached SQLite index.")
                                        }
                                    }
                                    if (visibleFolders.isNotEmpty()) {
                                        item(span = { GridItemSpan(2) }, key = "folders-section-label") {
                                            SectionMicroHeader("FOLDERS")
                                        }
                                        items(visibleFolders, key = { "folder-${it.id}" }) { folder ->
                                            FolderTile(
                                                folder = folder,
                                                onClick = { onOpenFolder(folder) },
                                                onMoreClick = { onOpenFolderActions(folder) },
                                                onLongPress = {
                                                    haptics.longPress()
                                                    onOpenFolderActions(folder)
                                                },
                                                modifier = Modifier.animateItem(),
                                            )
                                        }
                                        if (visibleFiles.isNotEmpty()) {
                                            item(span = { GridItemSpan(2) }, key = "files-section-label") {
                                                SectionMicroHeader(
                                                    title = "FILES",
                                                    modifier = Modifier.padding(top = 6.dp),
                                                )
                                            }
                                        }
                                    } else if (displayingSearch) {
                                        item(span = { GridItemSpan(2) }, key = "search-count") {
                                            SectionMicroHeader("${visibleFiles.size} RESULTS")
                                        }
                                    }
                                    items(visibleFiles, key = { "file-${it.id}" }) { file ->
                                        FileCardGrid(
                                            file = file,
                                            imageLoader = imageLoader,
                                            onClick = { onOpenMedia(file) },
                                            onMoreClick = { onSelectFile(file) },
                                            onLongPress = {
                                                haptics.longPress()
                                                onSelectFile(file)
                                            },
                                            modifier = Modifier.animateItem(),
                                        )
                                    }
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 164.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (!isOnline) {
                                        item(key = "offline-banner") {
                                            Box(modifier = Modifier.padding(bottom = 4.dp)) {
                                                OfflineBanner(message = "Offline mode — browsing cached SQLite index.")
                                            }
                                        }
                                    }
                                    if (visibleFolders.isNotEmpty()) {
                                        item(key = "folders-section-label") {
                                            SectionMicroHeader("FOLDERS")
                                        }
                                        items(visibleFolders, key = { "folder-${it.id}" }) { folder ->
                                            FolderRowList(
                                                folder = folder,
                                                onClick = { onOpenFolder(folder) },
                                                onMoreClick = { onOpenFolderActions(folder) },
                                                onLongPress = {
                                                    haptics.longPress()
                                                    onOpenFolderActions(folder)
                                                },
                                                modifier = Modifier.animateItem(),
                                            )
                                        }
                                        if (visibleFiles.isNotEmpty()) {
                                            item(key = "files-section-label") {
                                                SectionMicroHeader(
                                                    title = "FILES",
                                                    modifier = Modifier.padding(top = 8.dp),
                                                )
                                            }
                                        }
                                    } else if (displayingSearch) {
                                        item(key = "search-count") {
                                            SectionMicroHeader("${visibleFiles.size} RESULTS")
                                        }
                                    }
                                    items(visibleFiles, key = { "file-${it.id}" }) { file ->
                                        FileRowList(
                                            file = file,
                                            imageLoader = imageLoader,
                                            onClick = { onOpenMedia(file) },
                                            onMoreClick = { onSelectFile(file) },
                                            onLongPress = {
                                                haptics.longPress()
                                                onSelectFile(file)
                                            },
                                            modifier = Modifier.animateItem(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Tactile squircle FAB positioned cleanly above the floating capsule nav bar.
        FloatingActionButton(
            onClick = { onCreateSheetVisible(true) },
            containerColor = colors.accent,
            contentColor = colors.onAccent,
            shape = RoundedCornerShape(18.dp),
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = if (colors.isLight) 6.dp else 4.dp,
                pressedElevation = 2.dp,
            ),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 20.dp, bottom = 92.dp)
                .pressScale(pressedScale = 0.92f, hapticOnPress = true),
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "Create or upload",
                modifier = Modifier.size(24.dp),
            )
        }
    }

    if (sortMenuExpanded) {
        SortOptionsSheet(
            selected = state.sortOption,
            onDismiss = { sortMenuExpanded = false },
            onSelect = { option ->
                sortMenuExpanded = false
                onSelectSort(option)
            },
        )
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
            imageLoader = imageLoader,
            onDismiss = { onSelectFile(null) },
            onOpen = {
                onSelectFile(null)
                onOpenMedia(file)
            },
            onDownload = { onDownloadFile(file) },
            onMove = { onRequestMoveFile(file) },
            onDelete = { onRequestDeleteFile(file) },
        )
    }

    state.filePendingMove?.let { file ->
        MoveFileBottomSheet(
            file = file,
            allFolders = state.allFolders,
            onDismiss = onDismissMoveSheet,
            onNewFolder = {
                onNewFolderDialogVisible(true)
            },
            onSelectDestination = { targetFolderId ->
                haptics.confirm()
                onConfirmMoveFile(file, targetFolderId)
            },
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

    state.folderPendingActions?.let { folder ->
        FolderActionsBottomSheet(
            folder = folder,
            onDismiss = onDismissFolderActions,
            onRename = { onRequestRenameFolder(folder) },
            onMove = { onRequestMoveFolder(folder) },
            onDelete = { onRequestDeleteFolder(folder) },
        )
    }

    state.folderPendingRename?.let { folder ->
        RenameFolderDialog(
            folder = folder,
            onDismiss = onDismissRenameFolder,
            onConfirm = { newName -> onConfirmRenameFolder(folder, newName) },
        )
    }

    state.folderPendingMove?.let { folder ->
        MoveFolderBottomSheet(
            folder = folder,
            allFolders = state.allFolders,
            onDismiss = onDismissMoveFolder,
            onNewFolder = { onNewFolderDialogVisible(true) },
            onSelectDestination = { targetParentId ->
                haptics.confirm()
                onConfirmMoveFolder(folder, targetParentId)
            },
        )
    }

    state.folderPendingDelete?.let { (folder, stats) ->
        DeleteFolderDialog(
            folder = folder,
            stats = stats,
            onDismiss = onDismissDeleteFolder,
            onConfirm = { deleteRemote -> onConfirmDeleteFolder(folder, deleteRemote) },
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
private fun SectionMicroHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
        ),
        color = DriveTheme.colors.textMuted,
        modifier = modifier.padding(start = 2.dp, top = 4.dp, bottom = 2.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderTile(
    folder: DriveFolderItem,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DriveTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(pressedScale = 0.965f)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.card)
            .border(0.5.dp, colors.border.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.25f)
                .background(colors.accent.copy(alpha = if (colors.isLight) 0.10f else 0.13f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Folder,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(46.dp),
            )
        }
        HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = Formatters.cleanDisplayName(folder.name),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Folder",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .pressScale(pressedScale = 0.86f)
                    .clip(CircleShape)
                    .clickable(onClick = onMoreClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Folder options",
                    tint = colors.textMuted,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileCardGrid(
    file: DriveFileItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DriveTheme.colors
    val dateText = remember(file.updatedAtEpochSec) { Formatters.formatShortDate(file.updatedAtEpochSec) }
    val metaText = remember(file.sizeBytes, dateText) {
        if (dateText.isNotEmpty()) "${Formatters.formatBytes(file.sizeBytes)} · $dateText"
        else Formatters.formatBytes(file.sizeBytes)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(pressedScale = 0.965f)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.card)
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        FilePreviewTile(
            fileId = file.id,
            fileName = file.name,
            mimeType = file.mimeType,
            isEncrypted = file.isEncrypted,
            imageLoader = imageLoader,
            cornerRadius = 0.dp,
            hasManifest = file.hasManifest,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.25f),
        )
        HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = Formatters.cleanDisplayName(file.name),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .pressScale(pressedScale = 0.86f)
                    .clip(CircleShape)
                    .clickable(onClick = onMoreClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "File options",
                    tint = colors.textMuted,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderRowList(
    folder: DriveFolderItem,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DriveTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(58.dp)
            .pressScale(pressedScale = 0.975f)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.card)
            .border(1.dp, colors.border, RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.accent.copy(alpha = if (colors.isLight) 0.12f else 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Folder,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = folder.name,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onMoreClick,
            modifier = Modifier.pressScale(pressedScale = 0.88f),
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Folder actions",
                tint = colors.textMuted,
                modifier = Modifier.size(19.dp),
            )
        }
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
    modifier: Modifier = Modifier,
) {
    val colors = DriveTheme.colors
    val dateText = remember(file.updatedAtEpochSec) { Formatters.formatShortDate(file.updatedAtEpochSec) }
    val metaText = remember(file.sizeBytes, dateText, file.hasManifest, file.isEncrypted) {
        buildList {
            add(Formatters.formatBytes(file.sizeBytes))
            if (file.isEncrypted) add("TDV1")
            if (file.hasManifest) add("Split")
            if (dateText.isNotEmpty()) add(dateText)
        }.joinToString(" · ")
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(66.dp)
            .pressScale(pressedScale = 0.975f)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.card)
            .border(1.dp, colors.border, RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilePreviewTile(
            fileId = file.id,
            fileName = file.name,
            mimeType = file.mimeType,
            isEncrypted = file.isEncrypted,
            imageLoader = imageLoader,
            cornerRadius = 12.dp,
            isCompact = true,
            showExtensionPill = false,
            modifier = Modifier.size(46.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = Formatters.cleanDisplayName(file.name),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = metaText,
                style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                color = if (file.isEncrypted) colors.success else colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = onMoreClick,
            modifier = Modifier.pressScale(pressedScale = 0.88f),
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "File actions",
                tint = colors.textMuted,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SortOptionsSheet(
    selected: DriveSortOption,
    onDismiss: () -> Unit,
    onSelect: (DriveSortOption) -> Unit,
) {
    val colors = DriveTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.surfaceElevated,
        scrimColor = Color.Black.copy(alpha = if (colors.isLight) 0.40f else 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = "Sort by",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            val labels = mapOf(
                DriveSortOption.DateNewest to ("Date modified" to "Newest first"),
                DriveSortOption.NameAsc to ("Name" to "A to Z"),
                DriveSortOption.SizeLargest to ("File size" to "Largest first"),
            )
            DriveSortOption.entries.forEachIndexed { idx, option ->
                val isSelected = option == selected
                val (title, subtitle) = labels[option] ?: (option.label to "")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .pressScale(pressedScale = 0.98f, hapticOnPress = true)
                        .clickable { onSelect(option) }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                            ),
                            color = if (isSelected) colors.accent else colors.textPrimary,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                        )
                    }
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Selected",
                            tint = colors.accent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (idx < DriveSortOption.entries.lastIndex) {
                    HorizontalDivider(
                        color = colors.border.copy(alpha = 0.55f),
                        thickness = 0.5.dp,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateOrUploadSheet(
    onDismiss: () -> Unit,
    onUploadFiles: () -> Unit,
    onNewFolder: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onNewChannel: () -> Unit,
) {
    val colors = DriveTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.surfaceElevated,
        scrimColor = Color.Black.copy(alpha = if (colors.isLight) 0.40f else 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Add to Drive",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CreateActionTile(
                    icon = Icons.Rounded.UploadFile,
                    title = "Upload Files",
                    subtitle = "Photos, videos & documents",
                    tint = colors.accent,
                    onClick = onUploadFiles,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                CreateActionTile(
                    icon = Icons.Rounded.CreateNewFolder,
                    title = "New Folder",
                    subtitle = "Organize your cloud files",
                    tint = colors.success,
                    onClick = onNewFolder,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun CreateActionTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    Column(
        modifier = modifier
            .heightIn(min = 148.dp)
            .pressScale(pressedScale = 0.95f)
            .clip(RoundedCornerShape(20.dp))
            .background(tint.copy(alpha = if (colors.isLight) 0.10f else 0.14f))
            .clickable {
                haptics.tap()
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(tint.copy(alpha = if (colors.isLight) 0.18f else 0.24f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileDetailsSheet(
    file: DriveFileItem,
    folderPath: String,
    imageLoader: ImageLoader,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onShare: (() -> Unit)? = null,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val visual = remember(file.name, file.mimeType, file.isEncrypted, colors.isLight) {
        DriveUiHelpers.classifyFile(file.name, file.mimeType, file.isEncrypted, colors.isLight)
    }
    val canStreamOrPreview = visual.category in setOf(
        FileCategory.Video,
        FileCategory.Audio,
        FileCategory.Image,
        FileCategory.Pdf,
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.surfaceElevated,
        scrimColor = Color.Black.copy(alpha = if (colors.isLight) 0.40f else 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 12.dp),
            ) {
                FilePreviewTile(
                    fileId = file.id,
                    fileName = file.name,
                    mimeType = file.mimeType,
                    isEncrypted = file.isEncrypted,
                    imageLoader = imageLoader,
                    cornerRadius = 12.dp,
                    isCompact = true,
                    showExtensionPill = false,
                    modifier = Modifier.size(50.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = Formatters.cleanDisplayName(file.name),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${Formatters.formatBytes(file.sizeBytes)} · ${file.mimeType}",
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = "Path: $folderPath",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Text(
                    text = when {
                        file.isEncrypted -> "End-to-end encrypted (TDV1 AES-256-GCM)"
                        file.hasManifest -> "Multi-part manifest file (>2 GB split)"
                        else -> "Synced on Telegram"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.success,
                )
            }
            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)

            if (canStreamOrPreview) {
                ProfileMenuRow(
                    icon = Icons.Rounded.PlayArrow,
                    title = if (visual.category == FileCategory.Video || visual.category == FileCategory.Audio) {
                        "Stream Now"
                    } else {
                        "Preview Now"
                    },
                    trailing = null,
                    tint = colors.success,
                    onClick = {
                        haptics.tap()
                        onOpen()
                    },
                )
                HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
            }
            ProfileMenuRow(
                icon = Icons.Rounded.Download,
                title = "Download to Device",
                trailing = null,
                tint = colors.accent,
                onClick = {
                    haptics.tap()
                    onDownload()
                },
            )
            if (onShare != null) {
                HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                ProfileMenuRow(
                    icon = Icons.Rounded.ChevronRight,
                    title = "Download & Share",
                    trailing = null,
                    tint = colors.textPrimary,
                    onClick = {
                        haptics.tap()
                        onShare()
                    },
                )
            }
            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
            ProfileMenuRow(
                icon = Icons.AutoMirrored.Rounded.DriveFileMove,
                title = "Move to folder",
                trailing = null,
                tint = colors.textPrimary,
                onClick = {
                    haptics.tap()
                    onMove()
                },
            )
            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
            ProfileMenuRow(
                icon = Icons.Rounded.Delete,
                title = "Delete File",
                trailing = null,
                tint = colors.error,
                titleColor = colors.error,
                onClick = {
                    haptics.tap()
                    onDelete()
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveFileBottomSheet(
    file: DriveFileItem,
    allFolders: List<DriveFolderItem>,
    onDismiss: () -> Unit,
    onNewFolder: () -> Unit,
    onSelectDestination: (String?) -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val folderMap = remember(allFolders) { allFolders.associateBy { it.id } }

    fun buildFolderSubtitle(folder: DriveFolderItem): String {
        val parts = mutableListOf<String>()
        var cursor = folder.parentId?.let { folderMap[it] }
        var guard = 0
        while (cursor != null && guard < 12) {
            parts.add(cursor.name)
            cursor = cursor.parentId?.let { folderMap[it] }
            guard++
        }
        return if (parts.isEmpty()) "Drive" else parts.reversed().joinToString(" / ")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.surfaceElevated,
        scrimColor = Color.Black.copy(alpha = if (colors.isLight) 0.40f else 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Move to folder",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = Formatters.cleanDisplayName(file.name),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = {
                        haptics.tap()
                        onNewFolder()
                    },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CreateNewFolder,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("New Folder", fontWeight = FontWeight.Bold)
                }
            }

            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
            ) {
                item(key = "dest-root") {
                    val isCurrent = file.raw.folderId == null
                    MoveDestinationRow(
                        icon = Icons.Rounded.Home,
                        title = "Drive (Root)",
                        subtitle = null,
                        isCurrent = isCurrent,
                        onClick = {
                            if (!isCurrent) onSelectDestination(null) else onDismiss()
                        },
                    )
                    if (allFolders.isNotEmpty()) {
                        HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                    }
                }
                items(allFolders.size, key = { idx -> "dest-${allFolders[idx].id}" }) { idx ->
                    val folder = allFolders[idx]
                    val isCurrent = file.raw.folderId == folder.id
                    MoveDestinationRow(
                        icon = Icons.Rounded.Folder,
                        title = folder.name,
                        subtitle = buildFolderSubtitle(folder),
                        isCurrent = isCurrent,
                        onClick = {
                            if (!isCurrent) onSelectDestination(folder.id) else onDismiss()
                        },
                    )
                    if (idx < allFolders.lastIndex) {
                        HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun MoveDestinationRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    isCurrent: Boolean,
    enabled: Boolean = true,
    disabledLabel: String? = null,
    onClick: () -> Unit,
) {
    val colors = DriveTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .alpha(if (enabled) 1f else 0.42f)
            .pressScale(enabled = enabled, pressedScale = 0.985f, hapticOnPress = enabled)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isCurrent) colors.accent else colors.textSecondary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                ),
                color = if (isCurrent) colors.accent else colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when {
            !enabled && !disabledLabel.isNullOrBlank() -> {
                Text(
                    text = disabledLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                )
            }
            isCurrent -> {
                Text(
                    text = "Current",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accent,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Current folder",
                    tint = colors.accent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderActionsBottomSheet(
    folder: DriveFolderItem,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.surfaceElevated,
        scrimColor = Color.Black.copy(alpha = if (colors.isLight) 0.40f else 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.accent.copy(alpha = if (colors.isLight) 0.12f else 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Folder,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Folder",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
                }
            }
            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
            ProfileMenuRow(
                icon = Icons.Rounded.Edit,
                title = "Rename Folder",
                trailing = null,
                tint = colors.accent,
                onClick = {
                    haptics.tap()
                    onRename()
                },
            )
            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
            ProfileMenuRow(
                icon = Icons.AutoMirrored.Rounded.DriveFileMove,
                title = "Move Folder",
                trailing = null,
                tint = colors.textPrimary,
                onClick = {
                    haptics.tap()
                    onMove()
                },
            )
            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
            ProfileMenuRow(
                icon = Icons.Rounded.Delete,
                title = "Delete Folder",
                trailing = null,
                tint = colors.error,
                titleColor = colors.error,
                onClick = {
                    haptics.tap()
                    onDelete()
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoveFolderBottomSheet(
    folder: DriveFolderItem,
    allFolders: List<DriveFolderItem>,
    onDismiss: () -> Unit,
    onNewFolder: () -> Unit,
    onSelectDestination: (String?) -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val folderMap = remember(allFolders) { allFolders.associateBy { it.id } }
    val excludedIds = remember(folder.id, allFolders) {
        FolderHierarchyRules.excludedIdsForMove(folder.id, allFolders)
    }

    fun buildFolderSubtitle(item: DriveFolderItem): String {
        val parts = mutableListOf<String>()
        var cursor = item.parentId?.let { folderMap[it] }
        var guard = 0
        while (cursor != null && guard < 12) {
            parts.add(cursor.name)
            cursor = cursor.parentId?.let { folderMap[it] }
            guard++
        }
        return if (parts.isEmpty()) "Drive" else parts.reversed().joinToString(" / ")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.surfaceElevated,
        scrimColor = Color.Black.copy(alpha = if (colors.isLight) 0.40f else 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Move folder",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = {
                        haptics.tap()
                        onNewFolder()
                    },
                ) {
                    Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("New Folder", fontWeight = FontWeight.Bold)
                }
            }
            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
            ) {
                item(key = "move-folder-root") {
                    val isCurrent = folder.parentId == null
                    MoveDestinationRow(
                        icon = Icons.Rounded.Home,
                        title = "Drive (Root)",
                        subtitle = null,
                        isCurrent = isCurrent,
                        onClick = {
                            if (!isCurrent) onSelectDestination(null) else onDismiss()
                        },
                    )
                    if (allFolders.isNotEmpty()) {
                        HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                    }
                }
                items(allFolders.size, key = { idx -> "move-folder-${allFolders[idx].id}" }) { idx ->
                    val dest = allFolders[idx]
                    val isExcluded = dest.id in excludedIds
                    val isCurrent = folder.parentId == dest.id
                    MoveDestinationRow(
                        icon = Icons.Rounded.Folder,
                        title = dest.name,
                        subtitle = buildFolderSubtitle(dest),
                        isCurrent = isCurrent,
                        enabled = !isExcluded,
                        disabledLabel = if (dest.id == folder.id) "Self" else "Inside",
                        onClick = {
                            if (!isExcluded && !isCurrent) {
                                onSelectDestination(dest.id)
                            } else {
                                onDismiss()
                            }
                        },
                    )
                    if (idx < allFolders.lastIndex) {
                        HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun RenameFolderDialog(
    folder: DriveFolderItem,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val colors = DriveTheme.colors
    var value by remember(folder.id) { mutableStateOf(folder.name) }
    val errorText = remember(value) { FolderHierarchyRules.validateFolderName(value) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        shape = RoundedCornerShape(22.dp),
        title = { Text("Rename Folder", color = colors.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    placeholder = { Text("Folder name", color = colors.textMuted) },
                    isError = errorText != null,
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = obsidianFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorText != null) {
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value.trim()) },
                enabled = errorText == null && value.trim() != folder.name,
            ) {
                Text("Rename", color = colors.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textSecondary)
            }
        },
    )
}

@Composable
private fun DeleteFolderDialog(
    folder: DriveFolderItem,
    stats: FolderDeleteStats,
    onDismiss: () -> Unit,
    onConfirm: (Boolean) -> Unit,
) {
    val colors = DriveTheme.colors
    var deleteRemote by remember(folder.id) { mutableStateOf(false) }
    val message = remember(folder.name, stats) {
        FolderHierarchyRules.formatDeleteSummary(folder.name, stats)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        shape = RoundedCornerShape(22.dp),
        title = { Text("Delete Folder?", color = colors.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(message, color = colors.textSecondary)
                if (stats.fileCount > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { deleteRemote = !deleteRemote }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = deleteRemote,
                            onCheckedChange = { deleteRemote = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = colors.error,
                                checkmarkColor = Color.White,
                                uncheckedColor = colors.textMuted,
                            ),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Also delete files from Telegram",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(deleteRemote) }) {
                Text("Delete", color = colors.error, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textSecondary)
            }
        },
    )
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
    val colors = DriveTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.surfaceElevated,
        scrimColor = Color.Black.copy(alpha = if (colors.isLight) 0.40f else 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            // Flagship hero profile row sitting directly on the clean sheet surface.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = if (colors.isLight) 0.14f else 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = (authState.account?.firstName?.firstOrNull() ?: 'T').uppercase(),
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = colors.accent,
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = authState.account?.firstName ?: "Offline Workspace",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        authState.account?.username?.takeIf { it.isNotBlank() }?.let { username ->
                            Text(
                                text = "@$username",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        val statusColor = if (authState.isConnected) colors.success else colors.warning
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(statusColor.copy(alpha = if (colors.isLight) 0.12f else 0.16f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(statusColor),
                            )
                            Text(
                                text = if (authState.isConnected) "Connected" else "Offline",
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)

            ProfileMenuRow(
                icon = Icons.Rounded.Settings,
                title = "Settings",
                trailing = null,
                tint = colors.accent,
                onClick = onOpenSettings,
            )
            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
            ProfileMenuRow(
                icon = Icons.Rounded.Security,
                title = "SOCKS5 Proxy",
                trailing = if (authState.proxy.isActive) "${authState.proxy.host}:${authState.proxy.portText}" else "Off",
                tint = if (authState.proxy.isActive) colors.success else colors.textSecondary,
                onClick = onOpenProxy,
            )
            if (!authState.isConnected) {
                HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                ProfileMenuRow(
                    icon = Icons.Rounded.Refresh,
                    title = "Reconnect",
                    trailing = null,
                    tint = colors.accent,
                    onClick = onReconnect,
                )
            }
            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
            ProfileMenuRow(
                icon = Icons.AutoMirrored.Rounded.Logout,
                title = "Sign Out",
                trailing = null,
                tint = colors.error,
                titleColor = colors.error,
                onClick = onSignOut,
            )
        }
    }
}

@Composable
private fun ProfileMenuRow(
    icon: ImageVector,
    title: String,
    trailing: String?,
    tint: Color,
    titleColor: Color? = null,
    onClick: () -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .pressScale(pressedScale = 0.985f)
            .clickable {
                haptics.tap()
                onClick()
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = titleColor ?: colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        if (!trailing.isNullOrBlank()) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier.size(18.dp),
        )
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
    val colors = DriveTheme.colors
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title, color = colors.textPrimary) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                placeholder = { Text(placeholder, color = colors.textMuted) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = obsidianFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = value.trim().isNotEmpty()) {
                Text(confirmLabel, color = colors.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textSecondary)
            }
        },
    )
}

@Composable
fun DeleteFileDialog(
    file: DriveFileItem,
    onDismiss: () -> Unit,
    onRemoveLocally: () -> Unit,
    onDeleteRemotely: () -> Unit,
) {
    val colors = DriveTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        shape = RoundedCornerShape(22.dp),
        title = { Text("Delete \"${file.name}\"?", color = colors.textPrimary) },
        text = {
            Text(
                "Choose whether to remove this entry only from the local index or also delete the message on Telegram.",
                color = colors.textSecondary,
            )
        },
        confirmButton = {
            TextButton(onClick = onDeleteRemotely) {
                Text("Delete from Telegram too", color = colors.error, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = colors.textSecondary)
                }
                TextButton(onClick = onRemoveLocally) {
                    Text("Local only", color = colors.accent)
                }
            }
        },
    )
}
