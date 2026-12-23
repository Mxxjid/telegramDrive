package com.mxxjid.telegramdrive.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mxxjid.telegramdrive.ui.components.EmptyStateCard
import com.mxxjid.telegramdrive.ui.components.EngineStatusCard
import com.mxxjid.telegramdrive.ui.components.ErrorStateCard
import com.mxxjid.telegramdrive.ui.components.OfflineBanner
import com.mxxjid.telegramdrive.ui.components.ShimmerBox
import com.mxxjid.telegramdrive.ui.state.MainUiState
import com.mxxjid.telegramdrive.ui.theme.AmberWarning
import com.mxxjid.telegramdrive.ui.theme.ElectricCyan
import com.mxxjid.telegramdrive.ui.theme.ElevatedCard
import com.mxxjid.telegramdrive.ui.theme.EmeraldSuccess
import com.mxxjid.telegramdrive.ui.theme.HairlineBorder
import com.mxxjid.telegramdrive.ui.theme.InteractiveSurface
import com.mxxjid.telegramdrive.ui.theme.ObsidianBase
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.theme.TextMuted
import com.mxxjid.telegramdrive.ui.theme.TextPrimary
import com.mxxjid.telegramdrive.ui.theme.TextSecondary
import com.mxxjid.telegramdrive.ui.util.Formatters

@Composable
fun DriveScreen(
    state: MainUiState,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onCreateTestFolder: () -> Unit,
    onRefresh: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBase)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            TopBrandHeader(
                title = "Telegram Drive",
                isOnline = state.isOnline,
                hasProxy = state.hasProxy,
                isSearchExpanded = state.isSearchExpanded,
                onToggleSearch = { onToggleSearch(!state.isSearchExpanded) },
            )
        }

        item {
            AnimatedVisibility(
                visible = state.isSearchExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchQueryChanged,
                    placeholder = { Text("Search indexed files (FTS5)…", color = TextMuted) },
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = TextSecondary)
                    },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchQueryChanged("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = TextSecondary)
                            }
                        }
                    },
                    singleLine = true,
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = HairlineBorder,
                        focusedContainerColor = InteractiveSurface,
                        unfocusedContainerColor = InteractiveSurface,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = ElectricCyan,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (!state.isOnline) {
            item {
                OfflineBanner(
                    message = "Offline local-first mode — connect Telegram in Phase 4 login.",
                )
            }
        }

        if (state.isLoading) {
            item { ShimmerBox(modifier = Modifier.fillMaxWidth().height(196.dp)) }
            item { ShimmerBox(modifier = Modifier.fillMaxWidth().height(62.dp)) }
            item { ShimmerBox(modifier = Modifier.fillMaxWidth().height(62.dp)) }
        } else if (state.errorMessage != null) {
            item {
                ErrorStateCard(
                    title = "Core Engine Error",
                    message = state.errorMessage,
                    onRetry = onRefresh,
                )
            }
        } else {
            item {
                EngineStatusCard(
                    version = state.engineVersion,
                    hasBuiltInCredentials = state.hasBuiltInCredentials,
                    folderCount = state.folderCount,
                    fileCount = state.fileCount,
                    pendingTransferCount = state.pendingTransferCount,
                    onCreateTestFolder = onCreateTestFolder,
                    onRefresh = onRefresh,
                )
            }

            state.statusNote?.let { note ->
                item {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = EmeraldSuccess,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            if (state.searchQuery.isNotBlank()) {
                item {
                    Text(
                        text = "Search Results",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextSecondary,
                    )
                }
                if (state.searchHits.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.Rounded.Search,
                            title = "No matching files",
                            description = "FTS5 index returned no matches for \"${state.searchQuery}\".",
                        )
                    }
                } else {
                    items(state.searchHits, key = { it.id }) { file ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(ElevatedCard)
                                .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = file.mimeType,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = Formatters.formatBytes(file.sizeBytes),
                                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                color = TextSecondary,
                            )
                        }
                    }
                }
            } else {
                item {
                    Text(
                        text = "Root Folders",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextSecondary,
                    )
                }
                if (state.rootFolders.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.Rounded.FolderOpen,
                            title = "No folders yet",
                            description = "Tap \"Test Local Folder\" above to verify Rust SQLite persistence.",
                        )
                    }
                } else {
                    items(state.rootFolders, key = { it.id }) { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(ElevatedCard)
                                .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = folder.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MediaScreen() {
    ScreenPlaceholder(
        title = "Media",
        icon = Icons.Rounded.PermMedia,
        emptyTitle = "Gallery ready for Phase 4",
        description = "Coil 3 thumbnails and Media3 random-access byte-range streaming are wired in the build.",
        badge = "4 KiB MTProto Range Ready",
    )
}

@Composable
fun TransfersScreen(pendingCount: Long) {
    ScreenPlaceholder(
        title = "Transfers",
        icon = Icons.Rounded.SwapVert,
        emptyTitle = "No active transfers",
        description = "Uploads and downloads run through the persistent SQLite queue with automatic FLOOD_WAIT backoff.",
        badge = "Pending: $pendingCount  ·  Max 2↑ / 3↓",
    )
}

@Composable
fun VaultScreen() {
    ScreenPlaceholder(
        title = "Vault",
        icon = Icons.Rounded.Lock,
        emptyTitle = "Vault is locked",
        description = "Files placed in Vault use streaming TDV1 AES-256-GCM encryption with 1 MiB seekable chunks.",
        badge = "TDV1 · Argon2id + AES-256-GCM",
    )
}

@Composable
private fun ScreenPlaceholder(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    emptyTitle: String,
    description: String,
    badge: String,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBase)
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 104.dp),
    ) {
        Text(text = title, style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
        Spacer(modifier = Modifier.height(18.dp))
        EmptyStateCard(
            icon = icon,
            title = emptyTitle,
            description = description,
            badge = badge,
        )
    }
}

@Composable
private fun TopBrandHeader(
    title: String,
    isOnline: Boolean,
    hasProxy: Boolean,
    isSearchExpanded: Boolean,
    onToggleSearch: () -> Unit,
) {
    val dotColor = if (isOnline) EmeraldSuccess else AmberWarning
    val statusText = when {
        isOnline && hasProxy -> "Online · SOCKS5"
        isOnline -> "Online"
        hasProxy -> "Offline · SOCKS5"
        else -> "Local"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(text = title, style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
            Spacer(modifier = Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
        }

        IconButton(
            onClick = onToggleSearch,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(InteractiveSurface)
                .border(1.dp, HairlineBorder, CircleShape),
        ) {
            Icon(
                imageVector = if (isSearchExpanded) Icons.Rounded.Close else Icons.Rounded.Search,
                contentDescription = if (isSearchExpanded) "Close search" else "Search files",
                tint = if (isSearchExpanded) ElectricCyan else TextPrimary,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}
