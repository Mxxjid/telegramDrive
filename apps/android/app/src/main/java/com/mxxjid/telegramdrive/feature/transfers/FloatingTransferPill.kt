package com.mxxjid.telegramdrive.feature.transfers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mxxjid.telegramdrive.core.transfer.TransferDir
import com.mxxjid.telegramdrive.core.transfer.TransferState
import com.mxxjid.telegramdrive.core.transfer.TransferUiItem
import com.mxxjid.telegramdrive.ui.components.DriveMotion
import com.mxxjid.telegramdrive.ui.components.LocalAppHaptics
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.util.Formatters
import kotlinx.coroutines.delay

@Immutable
data class TransferPillSummary(
    val activeCount: Int = 0,
    val pausedCount: Int = 0,
    val failedCount: Int = 0,
    val completedCount: Int = 0,
    val progressFraction: Float = 0f,
    val title: String = "",
    val isWarning: Boolean = false,
    val isError: Boolean = false,
) {
    val shouldShowLive: Boolean
        get() = activeCount > 0 || pausedCount > 0 || failedCount > 0
}

/**
 * Pure visibility & copy logic for the contextual Floating Live Transfers Pill.
 */
object TransferPillLogic {
    fun summarize(transfers: List<TransferUiItem>): TransferPillSummary {
        val active = transfers.filter {
            it.status == TransferState.Running ||
                it.status == TransferState.Queued ||
                it.status == TransferState.RateLimited
        }
        val paused = transfers.filter { it.status == TransferState.Paused }
        val failed = transfers.filter { it.status == TransferState.Failed }
        val completed = transfers.filter { it.status == TransferState.Completed }

        val progressItems = active + paused
        val totalBytes = progressItems.sumOf { it.totalBytes.coerceAtLeast(0L) }
        val doneBytes = progressItems.sumOf { it.transferredBytes.coerceAtLeast(0L) }
        val fraction = if (totalBytes > 0L) {
            (doneBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val pct = (fraction * 100f).toInt().coerceIn(0, 100)

        val title = when {
            active.isNotEmpty() -> {
                val allUploads = active.all { it.direction == TransferDir.Upload }
                val allDownloads = active.all { it.direction == TransferDir.Download }
                val noun = if (active.size == 1) "file" else "files"
                when {
                    allUploads -> "Uploading ${active.size} $noun · $pct%"
                    allDownloads -> "Downloading ${active.size} $noun · $pct%"
                    else -> "Syncing ${active.size} $noun · $pct%"
                }
            }
            failed.isNotEmpty() -> {
                val noun = if (failed.size == 1) "transfer" else "transfers"
                "${failed.size} $noun failed"
            }
            paused.isNotEmpty() -> "${paused.size} paused"
            completed.isNotEmpty() -> "Transfers complete"
            else -> ""
        }

        return TransferPillSummary(
            activeCount = active.size,
            pausedCount = paused.size,
            failedCount = failed.size,
            completedCount = completed.size,
            progressFraction = fraction,
            title = title,
            isWarning = active.isEmpty() && failed.isEmpty() && paused.isNotEmpty(),
            isError = active.isEmpty() && failed.isNotEmpty(),
        )
    }

    fun shouldBeVisible(summary: TransferPillSummary, showCompletedBanner: Boolean): Boolean =
        summary.shouldShowLive || (showCompletedBanner && summary.completedCount > 0)
}

/**
 * Sleek contextual pill anchored directly above the FloatingNavBar.
 * Hidden completely when idle/cleared; stays visible ~3s after all transfers finish cleanly.
 */
@Composable
fun FloatingTransferPill(
    transfers: List<TransferUiItem>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val summary = remember(transfers) { TransferPillLogic.summarize(transfers) }
    var hadActiveOrPaused by remember { mutableStateOf(false) }
    var showCompletedGrace by remember { mutableStateOf(false) }

    LaunchedEffect(summary.activeCount, summary.pausedCount, summary.failedCount, summary.completedCount) {
        if (summary.activeCount > 0 || summary.pausedCount > 0) {
            hadActiveOrPaused = true
            showCompletedGrace = false
        } else if (hadActiveOrPaused && summary.failedCount == 0 && summary.completedCount > 0) {
            hadActiveOrPaused = false
            showCompletedGrace = true
            delay(3000L)
            showCompletedGrace = false
        } else if (summary.completedCount == 0) {
            hadActiveOrPaused = false
            showCompletedGrace = false
        }
    }

    val visible = TransferPillLogic.shouldBeVisible(summary, showCompletedGrace)
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    val animatedProgress by animateFloatAsState(
        targetValue = summary.progressFraction,
        animationSpec = DriveMotion.GentleSpring,
        label = "transfer-pill-progress",
    )

    val accentColor = when {
        summary.isError -> colors.error
        summary.isWarning -> colors.warning
        summary.activeCount == 0 && summary.completedCount > 0 -> colors.success
        else -> colors.accent
    }
    val shadowColor = if (colors.isLight) Color(0xFF0F172A).copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.65f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(bottom = 86.dp),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(12.dp, RoundedCornerShape(18.dp), ambientColor = shadowColor, spotColor = shadowColor)
                    .pressScale(pressedScale = 0.97f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.surfaceElevated.copy(alpha = 0.97f))
                    .border(1.dp, accentColor.copy(alpha = 0.34f), RoundedCornerShape(18.dp))
                    .clickable {
                        haptics.tap()
                        onClick()
                    },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when {
                        summary.activeCount > 0 -> {
                            CircularProgressIndicator(
                                progress = { animatedProgress.coerceAtLeast(0.08f) },
                                color = accentColor,
                                trackColor = accentColor.copy(alpha = 0.2f),
                                strokeWidth = 2.6.dp,
                                strokeCap = StrokeCap.Round,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        summary.isError || summary.isWarning -> {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(accentColor),
                            )
                        }
                        else -> {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = colors.success,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = summary.title,
                        style = MaterialTheme.typography.labelLarge.merge(TabularNumStyle).copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "Open transfers",
                        tint = colors.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }

                if (summary.activeCount > 0) {
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        color = accentColor,
                        trackColor = accentColor.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp),
                    )
                }
            }
        }
    }
}

/**
 * Clean borderless modal bottom sheet displaying the full transfer queue with
 * Pause / Resume / Retry / Cancel, Pause All, and Clear Completed controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransfersBottomSheet(
    transfers: List<TransferUiItem>,
    lastNotice: String?,
    onDismiss: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancel: (String) -> Unit,
    onPauseAll: () -> Unit,
    onClearCompleted: () -> Unit,
    onClearNotice: () -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val activeCount = transfers.count { it.status == TransferState.Running || it.status == TransferState.Queued }
    val completedCount = transfers.count { it.status == TransferState.Completed }
    val hasRateLimited = transfers.any { it.status == TransferState.RateLimited }
    var nowEpochSec by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    LaunchedEffect(hasRateLimited) {
        while (hasRateLimited) {
            nowEpochSec = System.currentTimeMillis() / 1000L
            delay(1000L)
        }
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
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapVert,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = "Transfers",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (activeCount > 0) {
                        TextButton(
                            onClick = {
                                haptics.tap()
                                onPauseAll()
                            },
                        ) {
                            Icon(Icons.Rounded.Pause, contentDescription = null, tint = colors.warning, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Pause All", color = colors.warning, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (completedCount > 0) {
                        TextButton(
                            onClick = {
                                haptics.tap()
                                onClearCompleted()
                            },
                        ) {
                            Icon(Icons.Rounded.ClearAll, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Clear Done", color = colors.accent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            if (!lastNotice.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.accent.copy(alpha = 0.12f))
                        .clickable(onClick = onClearNotice)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = lastNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = colors.textMuted, modifier = Modifier.size(15.dp))
                }
            }

            HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)

            if (transfers.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Transfer queue is empty",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textSecondary,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                ) {
                    items(transfers, key = { it.id }) { item ->
                        SheetTransferRow(
                            item = item,
                            nowEpochSec = nowEpochSec,
                            onPause = { onPause(item.id) },
                            onResume = { onResume(item.id) },
                            onRetry = { onRetry(item.id) },
                            onCancel = { onCancel(item.id) },
                        )
                        HorizontalDivider(color = colors.border.copy(alpha = 0.45f), thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetTransferRow(
    item: TransferUiItem,
    nowEpochSec: Long,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = DriveTheme.colors
    val targetFraction = if (item.totalBytes > 0L) {
        (item.transferredBytes.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val progress by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = DriveMotion.GentleSpring,
        label = "sheet-transfer-progress",
    )
    val accent = when (item.status) {
        TransferState.Running -> if (item.direction == TransferDir.Upload) colors.accent else colors.success
        TransferState.Completed -> colors.success
        TransferState.RateLimited, TransferState.Paused -> colors.warning
        TransferState.Failed, TransferState.Cancelled -> colors.error
        TransferState.Queued -> colors.textSecondary
    }
    val statusIcon = when (item.status) {
        TransferState.Completed -> Icons.Rounded.CheckCircle
        TransferState.RateLimited -> Icons.Rounded.Schedule
        TransferState.Failed, TransferState.Cancelled -> Icons.Rounded.ErrorOutline
        else -> if (item.direction == TransferDir.Upload) Icons.Rounded.UploadFile else Icons.Rounded.Download
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(accent.copy(alpha = if (colors.isLight) 0.12f else 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(statusIcon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = Formatters.cleanDisplayName(item.fileName),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = when (item.status) {
                    TransferState.Running -> {
                        val speed = if (item.speedBytesPerSec > 0L) " · ${Formatters.formatSpeed(item.speedBytesPerSec)}" else ""
                        "${Formatters.formatBytes(item.transferredBytes)} / ${Formatters.formatBytes(item.totalBytes)}$speed"
                    }
                    TransferState.RateLimited -> {
                        val remaining = ((item.nextRetryAtEpochSec ?: nowEpochSec) - nowEpochSec).coerceAtLeast(0L)
                        "FLOOD_WAIT · retry in ${Formatters.formatDuration(remaining)}"
                    }
                    TransferState.Completed -> {
                        val sizeText = Formatters.formatBytes(item.totalBytes)
                        if (item.direction == TransferDir.Upload) "Uploaded · $sizeText"
                        else item.savedLocation?.let { "Saved · $sizeText · $it" } ?: "Downloaded · $sizeText"
                    }
                    TransferState.Paused -> "Paused · ${Formatters.formatBytes(item.transferredBytes)} / ${Formatters.formatBytes(item.totalBytes)}"
                    TransferState.Failed -> item.errorDetail ?: "Failed"
                    TransferState.Cancelled -> "Cancelled"
                    TransferState.Queued -> "Queued · ${Formatters.formatBytes(item.totalBytes)}"
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                    color = if (item.status == TransferState.RateLimited || item.status == TransferState.Failed) accent else colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (item.status) {
                    TransferState.Running, TransferState.Queued -> {
                        SheetActionIcon(Icons.Rounded.Pause, "Pause", colors.textSecondary, onPause)
                        SheetActionIcon(Icons.Rounded.Close, "Cancel", colors.error, onCancel)
                    }
                    TransferState.Paused -> {
                        SheetActionIcon(Icons.Rounded.PlayArrow, "Resume", colors.accent, onResume)
                        SheetActionIcon(Icons.Rounded.Close, "Cancel", colors.error, onCancel)
                    }
                    TransferState.Failed, TransferState.Cancelled, TransferState.RateLimited -> {
                        SheetActionIcon(Icons.Rounded.Refresh, "Retry", colors.accent, onRetry)
                    }
                    TransferState.Completed -> Unit
                }
            }
        }
        if (item.status == TransferState.Running || item.status == TransferState.Paused) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { progress },
                color = accent,
                trackColor = colors.surface,
                strokeCap = StrokeCap.Round,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape),
            )
        }
    }
}

@Composable
private fun SheetActionIcon(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val colors = DriveTheme.colors
    Box(
        modifier = Modifier
            .size(32.dp)
            .pressScale(pressedScale = 0.88f, hapticOnPress = true)
            .clip(CircleShape)
            .background(colors.surface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(16.dp))
    }
}
