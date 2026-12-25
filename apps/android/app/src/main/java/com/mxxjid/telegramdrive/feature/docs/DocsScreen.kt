package com.mxxjid.telegramdrive.feature.docs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mxxjid.telegramdrive.feature.drive.DriveFileItem
import com.mxxjid.telegramdrive.ui.components.DriveMotion
import com.mxxjid.telegramdrive.ui.components.EmptyStateCard
import com.mxxjid.telegramdrive.ui.components.ErrorStateCard
import com.mxxjid.telegramdrive.ui.components.LocalAppHaptics
import com.mxxjid.telegramdrive.ui.components.ShimmerBox
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.theme.CategoryAmberDark
import com.mxxjid.telegramdrive.ui.theme.CategoryAmberLight
import com.mxxjid.telegramdrive.ui.theme.CategoryBlueDark
import com.mxxjid.telegramdrive.ui.theme.CategoryBlueLight
import com.mxxjid.telegramdrive.ui.theme.CategoryCyanDark
import com.mxxjid.telegramdrive.ui.theme.CategoryCyanLight
import com.mxxjid.telegramdrive.ui.theme.CategoryEmeraldDark
import com.mxxjid.telegramdrive.ui.theme.CategoryEmeraldLight
import com.mxxjid.telegramdrive.ui.theme.CategoryRoseDark
import com.mxxjid.telegramdrive.ui.theme.CategoryRoseLight
import com.mxxjid.telegramdrive.ui.theme.CategorySlateDark
import com.mxxjid.telegramdrive.ui.theme.CategorySlateLight
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.util.Formatters
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocsTabScreen(
    state: DocsUiState,
    onSelectFilter: (DocsFilter) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpenDoc: (DriveFileItem, DocKind) -> Unit,
    onOpenActions: (DriveFileItem) -> Unit,
) {
    val colors = DriveTheme.colors
    val visibleDocs = remember(state.allDocs, state.filter, state.searchQuery) { state.visibleDocs }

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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Docs",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                )
                if (visibleDocs.isNotEmpty()) {
                    Text(
                        text = "${visibleDocs.size}",
                        style = MaterialTheme.typography.labelMedium.merge(TabularNumStyle).copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.surface)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            // Sleek instant search bar pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(colors.card)
                    .border(
                        width = 1.dp,
                        color = if (state.searchQuery.isNotBlank()) colors.accent.copy(alpha = 0.5f) else colors.border,
                        shape = CircleShape,
                    )
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = if (state.searchQuery.isNotBlank()) colors.accent else colors.textMuted,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (state.searchQuery.isEmpty()) {
                        Text(
                            text = "Filter PDFs, archives, APKs…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = state.searchQuery,
                        onValueChange = onSearchQueryChanged,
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
                            .size(22.dp)
                            .pressScale(pressedScale = 0.88f)
                            .clip(CircleShape)
                            .background(colors.surface)
                            .clickable { onSearchQueryChanged("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear filter",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }

            DocsSegmentedFilter(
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
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 148.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(7) {
                            ShimmerBox(Modifier.fillMaxWidth().height(68.dp))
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
                            title = "Could not load Docs",
                            message = state.errorMessage,
                            onRetry = onRefresh,
                        )
                    }
                }

                visibleDocs.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                    ) {
                        EmptyStateCard(
                            icon = Icons.Rounded.Description,
                            title = if (state.searchQuery.isNotBlank()) {
                                "No matching documents"
                            } else {
                                "No ${if (state.filter == DocsFilter.All) "documents" else state.filter.label.lowercase()} yet"
                            },
                            description = "PDFs, office docs, code files, ZIP archives, APKs, and other non-media files appear here automatically.",
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 148.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(visibleDocs, key = { "doc-${it.file.id}" }) { entry ->
                            DocRowCard(
                                entry = entry,
                                onClick = { onOpenDoc(entry.file, entry.kind) },
                                onMoreClick = { onOpenActions(entry.file) },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocRowCard(
    entry: DocEntry,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DriveTheme.colors
    val file = entry.file
    val (icon, tint) = docVisual(entry.kind, colors.isLight)
    val cleanName = remember(file.name) { Formatters.cleanDisplayName(file.name) }
    val ext = remember(cleanName) {
        cleanName.substringAfterLast('.', "").uppercase(Locale.US).take(6)
    }
    val dateText = remember(file.updatedAtEpochSec) { Formatters.formatShortDate(file.updatedAtEpochSec) }
    val meta = remember(ext, file.sizeBytes, dateText, file.hasManifest) {
        buildList {
            if (ext.isNotBlank() && ext != cleanName.uppercase(Locale.US)) add(ext)
            add(Formatters.formatBytes(file.sizeBytes))
            if (file.hasManifest) add("Split")
            if (dateText.isNotBlank()) add(dateText)
        }.joinToString(" · ")
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(68.dp)
            .pressScale(pressedScale = 0.975f)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.card)
            .border(1.dp, colors.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(tint.copy(alpha = if (colors.isLight) 0.12f else 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = cleanName,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                color = colors.textMuted,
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
                contentDescription = "Document actions",
                tint = colors.textMuted,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

private fun docVisual(kind: DocKind, isLight: Boolean): Pair<ImageVector, Color> = when (kind) {
    DocKind.Pdf -> Icons.Rounded.PictureAsPdf to if (isLight) CategoryRoseLight else CategoryRoseDark
    DocKind.Archive -> Icons.Rounded.FolderZip to if (isLight) CategoryAmberLight else CategoryAmberDark
    DocKind.Apk -> Icons.Rounded.Android to if (isLight) CategoryEmeraldLight else CategoryEmeraldDark
    DocKind.Code -> Icons.Rounded.Code to if (isLight) CategoryCyanLight else CategoryCyanDark
    DocKind.Office, DocKind.Text -> Icons.Rounded.Description to if (isLight) CategoryBlueLight else CategoryBlueDark
    DocKind.Other -> Icons.Rounded.InsertDriveFile to if (isLight) CategorySlateLight else CategorySlateDark
}

@Composable
private fun DocsSegmentedFilter(
    selected: DocsFilter,
    onSelect: (DocsFilter) -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    val options = remember { DocsFilter.entries }
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surface)
            .padding(4.dp),
    ) {
        val slotWidth = maxWidth / options.size
        val indicatorOffset by animateDpAsState(
            targetValue = slotWidth * selectedIndex,
            animationSpec = DriveMotion.TabIndicatorSpring,
            label = "docs-seg-offset",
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
                    label = "docs-seg-text",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (!isSelected) {
                                haptics.tick()
                            }
                            onSelect(option)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                        ),
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
