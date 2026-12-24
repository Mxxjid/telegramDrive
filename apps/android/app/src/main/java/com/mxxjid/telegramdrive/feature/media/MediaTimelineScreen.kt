package com.mxxjid.telegramdrive.feature.media

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.mxxjid.telegramdrive.feature.player.MediaViewerTarget
import com.mxxjid.telegramdrive.ui.components.DriveMotion
import com.mxxjid.telegramdrive.ui.components.EmptyStateCard
import com.mxxjid.telegramdrive.ui.components.ErrorStateCard
import com.mxxjid.telegramdrive.ui.components.ShimmerBox
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.components.shimmerBrush
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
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
    val colors = DriveTheme.colors
    val photoTargets = remember(state.items) {
        state.items.filter { it.isPhoto }.map { it.toViewerTarget() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 14.dp, bottom = 10.dp),
        ) {
            Text(
                text = "Media",
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary,
            )
            Spacer(modifier = Modifier.height(12.dp))
            MediaSegmentedFilter(
                selected = state.filter,
                onSelect = onSelectFilter,
            )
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
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 120.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(15) {
                            ShimmerBox(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(8.dp)),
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
                    AnimatedContent(
                        targetState = state.filter == MediaTabFilter.Audio,
                        transitionSpec = { DriveMotion.layoutSwitchTransform() },
                        label = "media-mode-switch",
                        modifier = Modifier.fillMaxSize(),
                    ) { isAudioMode ->
                        if (isAudioMode) {
                            LazyColumn(
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 120.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                items(state.items, key = { "audio-${it.id}" }) { item ->
                                    AudioTrackCard(
                                        item = item,
                                        onClick = { onOpenMedia(item.toViewerTarget()) },
                                        modifier = Modifier.animateItem(),
                                    )
                                }
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 120.dp),
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                if (state.continueWatching.isNotEmpty() && state.filter != MediaTabFilter.Photos) {
                                    item(span = { GridItemSpan(3) }, key = "continue-watching-header") {
                                        Column(modifier = Modifier.padding(bottom = 12.dp)) {
                                            Text(
                                                text = "CONTINUE WATCHING",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.textMuted,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            )
                                            LazyRow(
                                                contentPadding = PaddingValues(horizontal = 12.dp),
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
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = "ALL MEDIA",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.textMuted,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }

                                items(state.items, key = { "media-${it.id}" }) { item ->
                                    MediaMosaicTile(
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
}

@Composable
private fun ContinueWatchingCard(
    item: ContinueWatchingUiItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
) {
    val colors = DriveTheme.colors
    val context = LocalContext.current
    var loaded by remember(item.file.id) { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .width(248.dp)
            .aspectRatio(16f / 9f)
            .pressScale(pressedScale = 0.96f)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.card)
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
    ) {
        if (!loaded) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(shimmerBrush()),
            )
        }
        val request = remember(item.file.id, context) {
            ImageRequest.Builder(context)
                .data(TelegramPreviewKey(fileId = item.file.id, mimeType = "image/jpeg"))
                .crossfade(220)
                .build()
        }
        AsyncImage(
            model = request,
            imageLoader = imageLoader,
            contentDescription = item.file.name,
            contentScale = ContentScale.Crop,
            onState = { if (it is AsyncImagePainter.State.Success) loaded = true },
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.56f))
                .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Resume",
                tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = item.file.name,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (item.remainingSeconds > 0L) {
                    "${Formatters.formatDuration(item.remainingSeconds)} left"
                } else {
                    "Resume ${Formatters.formatDuration(item.positionMs / 1000L)}"
                },
                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                color = Color(0xFF7DD3FC),
            )
        }
        // Thin Cyan progress bar pinned cleanly to bottom edge.
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(3.dp)
                .background(Color.White.copy(alpha = 0.22f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(item.progressFraction)
                    .height(3.dp)
                    .background(colors.accent),
            )
        }
    }
}

@Composable
private fun MediaMosaicTile(
    item: MediaGridItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DriveTheme.colors
    val context = LocalContext.current
    var loaded by remember(item.id) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .pressScale(pressedScale = 0.94f)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.card)
            .clickable(onClick = onClick),
    ) {
        if (!item.isAudio) {
            if (!loaded) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(shimmerBrush()),
                )
            }
            val request = remember(item.id, context) {
                ImageRequest.Builder(context)
                    .data(TelegramPreviewKey(fileId = item.id, mimeType = "image/jpeg"))
                    .crossfade(220)
                    .build()
            }
            AsyncImage(
                model = request,
                imageLoader = imageLoader,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                onState = { if (it is AsyncImagePainter.State.Success) loaded = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.success.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.AudioFile,
                    contentDescription = null,
                    tint = colors.success,
                    modifier = Modifier.size(30.dp),
                )
            }
        }

        if (item.isVideo) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = Formatters.formatBytes(item.sizeBytes),
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                    color = Color.White,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun AudioTrackCard(
    item: MediaGridItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DriveTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(66.dp)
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
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.success.copy(alpha = if (colors.isLight) 0.12f else 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.AudioFile,
                contentDescription = null,
                tint = colors.success,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = Formatters.formatBytes(item.sizeBytes),
                style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                color = colors.textMuted,
            )
        }
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(colors.accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Play audio",
                tint = colors.accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun MediaSegmentedFilter(
    selected: MediaTabFilter,
    onSelect: (MediaTabFilter) -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val options = remember {
        listOf(
            MediaTabFilter.All,
            MediaTabFilter.Photos,
            MediaTabFilter.Videos,
            MediaTabFilter.Audio,
        )
    }
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)

    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surface)
            .padding(4.dp),
    ) {
        val slotWidth = maxWidth / options.size
        val indicatorOffset by androidx.compose.animation.core.animateDpAsState(
            targetValue = slotWidth * selectedIndex,
            animationSpec = DriveMotion.TabIndicatorSpring,
            label = "media-seg-offset",
        )

        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(slotWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.card),
        )

        Row(modifier = Modifier.matchParentSize()) {
            options.forEach { option ->
                val isSelected = option == selected
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) colors.textPrimary else colors.textSecondary,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = 450f),
                    label = "media-seg-text",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (!isSelected) {
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            }
                            onSelect(option)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = textColor,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
