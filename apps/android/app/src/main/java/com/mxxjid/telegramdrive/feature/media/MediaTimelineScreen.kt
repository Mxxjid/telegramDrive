package com.mxxjid.telegramdrive.feature.media

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.mxxjid.telegramdrive.feature.player.MediaViewerTarget
import com.mxxjid.telegramdrive.ui.components.EmptyStateCard
import com.mxxjid.telegramdrive.ui.components.ErrorStateCard
import com.mxxjid.telegramdrive.ui.components.ShimmerBox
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaTimelineScreen(
    state: MediaUiState,
    imageLoader: ImageLoader,
    onSelectFilter: (MediaTabFilter) -> Unit,
    onRefresh: () -> Unit,
    onOpenMedia: (MediaViewerTarget) -> Unit,
    onOpenPhotoGallery: (List<MediaViewerTarget>, Int) -> Unit,
) {
    val photoTargets = state.items.filter { it.isPhoto }.map { it.toViewerTarget() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBase)
            .statusBarsPadding(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                text = "Media",
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MediaTabFilter.entries.forEach { filter ->
                    val selected = filter == state.filter
                    val bg by animateColorAsState(
                        targetValue = if (selected) ElectricCyan.copy(alpha = 0.16f) else ElevatedCard,
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 450f),
                        label = "media-filter-bg",
                    )
                    val border by animateColorAsState(
                        targetValue = if (selected) ElectricCyan.copy(alpha = 0.45f) else HairlineBorder,
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 450f),
                        label = "media-filter-border",
                    )
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(bg)
                            .border(1.dp, border, CircleShape)
                            .clickable { onSelectFilter(filter) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = filter.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) ElectricCyan else TextSecondary,
                        )
                    }
                }
            }
        }

        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                state.isLoading -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 112.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(12) {
                            ShimmerBox(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f),
                            )
                        }
                    }
                }

                state.errorMessage != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                    ) {
                        ErrorStateCard(
                            title = "Could not load Media",
                            message = state.errorMessage,
                            onRetry = onRefresh,
                        )
                    }
                }

                state.items.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                    ) {
                        EmptyStateCard(
                            icon = Icons.Rounded.PermMedia,
                            title = "No ${state.filter.label.lowercase()} yet",
                            description = "Videos, photos, and audio synced from Telegram appear here with direct zero-download streaming.",
                            badge = "Media3 · Coil 3 LRU Cache",
                        )
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 112.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        if (state.continueWatching.isNotEmpty() && state.filter != MediaTabFilter.Photos) {
                            item(span = { GridItemSpan(3) }, key = "continue-watching-header") {
                                Column(modifier = Modifier.padding(bottom = 14.dp)) {
                                    Text(
                                        text = "Continue Watching",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = TextPrimary,
                                        modifier = Modifier.padding(bottom = 10.dp),
                                    )
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        items(
                                            state.continueWatching,
                                            key = { "cw-${it.file.id}" },
                                        ) { cwItem ->
                                            ContinueWatchingCard(
                                                item = cwItem,
                                                imageLoader = imageLoader,
                                                onClick = { onOpenMedia(cwItem.file.toViewerTarget()) },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        items(state.items, key = { "media-${it.id}" }) { item ->
                            MediaGridTile(
                                item = item,
                                imageLoader = imageLoader,
                                onClick = {
                                    if (item.isPhoto) {
                                        val idx = photoTargets.indexOfFirst { it.fileId == item.id }.coerceAtLeast(0)
                                        onOpenPhotoGallery(photoTargets, idx)
                                    } else {
                                        onOpenMedia(item.toViewerTarget())
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueWatchingCard(
    item: ContinueWatchingUiItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(190.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(ElevatedCard)
            .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(102.dp)
                .background(InteractiveSurface),
        ) {
            AsyncImage(
                model = TelegramPreviewKey(fileId = item.file.id, mimeType = "image/jpeg"),
                imageLoader = imageLoader,
                contentDescription = item.file.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .border(1.dp, ElectricCyan.copy(alpha = 0.7f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Resume",
                    tint = ElectricCyan,
                    modifier = Modifier.size(20.dp),
                )
            }
            // Cyan resume progress bar overlay
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(HairlineBorder),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(item.progressFraction)
                        .height(3.dp)
                        .background(ElectricCyan),
                )
            }
        }
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = item.file.name,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = if (item.remainingSeconds > 0L) {
                    "${Formatters.formatDuration(item.remainingSeconds)} left"
                } else {
                    "Resume ${Formatters.formatDuration(item.positionMs / 1000L)}"
                },
                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                color = ElectricCyan,
            )
        }
    }
}

@Composable
private fun MediaGridTile(
    item: MediaGridItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
) {
    val accent = when {
        item.isVideo -> ElectricCyan
        item.isAudio -> AmberWarning
        else -> EmeraldSuccess
    }
    val fallbackIcon = when {
        item.isVideo -> Icons.Rounded.Videocam
        item.isAudio -> Icons.Rounded.AudioFile
        else -> Icons.Rounded.Image
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedCard)
            .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Icon(
            imageVector = fallbackIcon,
            contentDescription = null,
            tint = accent.copy(alpha = 0.45f),
            modifier = Modifier
                .align(Alignment.Center)
                .size(26.dp),
        )
        if (!item.isAudio) {
            AsyncImage(
                model = TelegramPreviewKey(fileId = item.id, mimeType = "image/jpeg"),
                imageLoader = imageLoader,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)),
                    ),
                )
                .padding(horizontal = 6.dp, vertical = 5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = Formatters.formatBytes(item.sizeBytes),
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                    color = TextPrimary,
                    maxLines = 1,
                )
                if (item.isVideo) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = ElectricCyan,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}
