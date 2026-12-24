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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.UploadFile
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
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
    val colors = DriveTheme.colors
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
                // Sleek 46dp FTS5 search bar pill.
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(CircleShape)
                        .background(colors.card)
                        .border(
                            width = 1.dp,
                            color = if (displayingSearch) colors.accent.copy(alpha = 0.5f) else colors.border,
                            shape = CircleShape,
                        )
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = if (displayingSearch) colors.accent else colors.textMuted,
                        modifier = Modifier.size(19.dp),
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

                // Compact account avatar with live connection ring/dot.
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .pressScale(pressedScale = 0.92f, hapticOnPress = true)
                        .clickable { onAccountSheetVisible(true) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(colors.card)
                            .border(1.5.dp, statusColor.copy(alpha = 0.75f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = accountInitial,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = colors.textPrimary,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(2.dp)
                            .size(11.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                            .border(2.dp, colors.background, CircleShape),
                    )
                }
            }

            // 2. Compact secondary strip: scrollable Storage Root chips + Sort & Layout pills.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(state.roots, key = { it.id }) { root ->
                        val selected = root.id == state.selectedRootId
                        val bg by animateColorAsState(
                            targetValue = if (selected) colors.accent else colors.card,
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = 450f),
                            label = "root-chip-bg",
                        )
                        val borderColor by animateColorAsState(
                            targetValue = if (selected) colors.accent else colors.border,
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = 450f),
                            label = "root-chip-border",
                        )
                        Text(
                            text = root.title,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (selected) colors.onAccent else colors.textSecondary,
                            maxLines = 1,
                            modifier = Modifier
                                .pressScale(pressedScale = 0.94f, hapticOnPress = true)
                                .clip(CircleShape)
                                .background(bg)
                                .border(1.dp, borderColor, CircleShape)
                                .clickable { onSelectRoot(root) }
                                .padding(horizontal = 13.dp, vertical = 7.dp),
                        )
                    }
                    item(key = "add-channel") {
                        Row(
                            modifier = Modifier
                                .pressScale(pressedScale = 0.94f)
                                .clip(CircleShape)
                                .background(colors.surface)
                                .border(1.dp, colors.border, CircleShape)
                                .clickable { onNewChannelDialogVisible(true) }
                                .padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "Channel",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accent,
                            )
                        }
                    }
                }

                // Trailing Sort & Grid/List toggle pills.
                Row(
                    modifier = Modifier.padding(end = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        ToolbarIconPill(
                            icon = Icons.Rounded.SwapVert,
                            contentDescription = "Sort (${state.sortOption.label})",
                            onClick = { sortMenuExpanded = true },
                        )
                        DropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false },
                            containerColor = colors.surfaceElevated,
                        ) {
                            DriveSortOption.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = option.label,
                                            fontWeight = if (state.sortOption == option) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (state.sortOption == option) colors.accent else colors.textPrimary,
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
                    ToolbarIconPill(
                        icon = if (state.viewMode == DriveViewMode.Grid) Icons.Rounded.ViewAgenda else Icons.Rounded.GridView,
                        contentDescription = "Toggle Grid or List view",
                        onClick = onToggleViewMode,
                    )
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

            // Notice banner
            AnimatedVisibility(
                visible = !state.notice.isNullOrBlank(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                state.notice?.let { msg ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .pressScale(pressedScale = 0.98f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.accent.copy(alpha = if (colors.isLight) 0.10f else 0.14f))
                            .border(1.dp, colors.accent.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                            .clickable { onClearNotice() }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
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
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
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
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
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
private fun ToolbarIconPill(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val colors = DriveTheme.colors
    Box(
        modifier = Modifier
            .size(34.dp)
            .pressScale(pressedScale = 0.90f, hapticOnPress = true)
            .clip(CircleShape)
            .background(colors.card)
            .border(1.dp, colors.border, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = colors.textSecondary,
            modifier = Modifier.size(18.dp),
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

@Composable
private fun FolderTile(
    folder: DriveFolderItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DriveTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(pressedScale = 0.965f)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.card)
            .border(1.dp, colors.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(colors.accent.copy(alpha = if (colors.isLight) 0.12f else 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Folder,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = folder.name,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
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
                    text = file.name,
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

@Composable
private fun FolderRowList(
    folder: DriveFolderItem,
    onClick: () -> Unit,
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
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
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
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier.size(18.dp),
        )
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
                text = file.name,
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
private fun CreateOrUploadSheet(
    onDismiss: () -> Unit,
    onUploadFiles: () -> Unit,
    onNewFolder: () -> Unit,
    onNewChannel: () -> Unit,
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
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Create or Upload",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Spacer(modifier = Modifier.height(2.dp))
            SheetActionRow(
                icon = Icons.Rounded.UploadFile,
                title = "Upload Files",
                subtitle = "Stream from device in 512 KiB chunks",
                tint = colors.accent,
                onClick = onUploadFiles,
            )
            SheetActionRow(
                icon = Icons.Rounded.CreateNewFolder,
                title = "New Virtual Folder",
                subtitle = "Organize files inside current space",
                tint = colors.textPrimary,
                onClick = onNewFolder,
            )
            SheetActionRow(
                icon = Icons.Rounded.Add,
                title = "New Telegram Channel",
                subtitle = "Create a private channel storage root",
                tint = colors.success,
                onClick = onNewChannel,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileDetailsSheet(
    file: DriveFileItem,
    folderPath: String,
    imageLoader: ImageLoader,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = DriveTheme.colors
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
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilePreviewTile(
                    fileId = file.id,
                    fileName = file.name,
                    mimeType = file.mimeType,
                    isEncrypted = file.isEncrypted,
                    imageLoader = imageLoader,
                    cornerRadius = 12.dp,
                    isCompact = true,
                    showExtensionPill = false,
                    modifier = Modifier.size(52.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.name,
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

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.card)
                    .border(1.dp, colors.border, RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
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

            Spacer(modifier = Modifier.height(2.dp))
            if (canStreamOrPreview) {
                Button(
                    onClick = onOpen,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .pressScale(pressedScale = 0.97f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.success,
                        contentColor = colors.onAccent,
                    ),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (visual.category == FileCategory.Video || visual.category == FileCategory.Audio) {
                            "Stream Now"
                        } else {
                            "Preview Now"
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Button(
                onClick = onDownload,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .pressScale(pressedScale = 0.97f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent,
                ),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Download to Device", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = onDelete,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .pressScale(pressedScale = 0.97f),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, colors.error.copy(alpha = 0.45f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Delete File", fontWeight = FontWeight.Medium)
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
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = (authState.account?.firstName?.firstOrNull() ?: 'T').uppercase(),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.accent,
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = authState.account?.firstName ?: "Offline Workspace",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    val subtitle = when {
                        authState.account?.username != null -> "@${authState.account.username}"
                        authState.isConnected -> "Connected to Telegram"
                        else -> "Offline cache mode"
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (authState.isConnected) colors.success else colors.warning),
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            SheetActionRow(
                icon = Icons.Rounded.Settings,
                title = "Settings",
                subtitle = "Theme, App Lock PIN, storage cache & account",
                tint = colors.accent,
                onClick = onOpenSettings,
            )
            SheetActionRow(
                icon = Icons.Rounded.Security,
                title = "SOCKS5 Proxy",
                subtitle = if (authState.proxy.isActive) "${authState.proxy.host}:${authState.proxy.portText}" else "Disabled",
                tint = if (authState.proxy.isActive) colors.success else colors.textPrimary,
                onClick = onOpenProxy,
            )
            if (!authState.isConnected) {
                SheetActionRow(
                    icon = Icons.Rounded.Refresh,
                    title = "Reconnect to Telegram",
                    subtitle = "Retry MTProto session connection",
                    tint = colors.accent,
                    onClick = onReconnect,
                )
            }
            SheetActionRow(
                icon = Icons.AutoMirrored.Rounded.Logout,
                title = "Sign Out",
                subtitle = "Log out remotely and wipe local session",
                tint = colors.error,
                onClick = onSignOut,
            )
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
    val colors = DriveTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(pressedScale = 0.975f)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.card)
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(tint.copy(alpha = if (colors.isLight) 0.11f else 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
private fun DeleteFileDialog(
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
