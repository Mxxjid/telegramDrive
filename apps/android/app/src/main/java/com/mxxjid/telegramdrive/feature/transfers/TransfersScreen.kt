package com.mxxjid.telegramdrive.feature.transfers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.CheckCircle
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.mxxjid.telegramdrive.ui.components.EmptyStateCard
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.util.Formatters
import kotlinx.coroutines.delay

@Composable
fun TransfersTabScreen(
    transfers: List<TransferUiItem>,
    lastNotice: String?,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancel: (String) -> Unit,
    onClearCompleted: () -> Unit,
    onClearNotice: () -> Unit,
    onPauseAll: () -> Unit = {},
) {
    val colors = DriveTheme.colors
    val active = transfers.filter { it.status == TransferState.Running }
    val queuedOrLimited = transfers.filter {
        it.status == TransferState.Queued || it.status == TransferState.Paused || it.status == TransferState.RateLimited
    }
    val completed = transfers.filter { it.status == TransferState.Completed }
    val failed = transfers.filter { it.status == TransferState.Failed || it.status == TransferState.Cancelled }

    val pausableCount = transfers.count {
        it.status == TransferState.Running || it.status == TransferState.Queued
    }
    val hasRateLimited = queuedOrLimited.any { it.status == TransferState.RateLimited }
    var nowEpochSec by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    LaunchedEffect(hasRateLimited) {
        while (hasRateLimited) {
            nowEpochSec = System.currentTimeMillis() / 1000L
            delay(1000L)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 128.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header") {
            val totalSpeed = active.sumOf { it.speedBytesPerSec }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Transfers",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                )
                if (totalSpeed > 0L) {
                    Text(
                        text = Formatters.formatSpeed(totalSpeed),
                        style = MaterialTheme.typography.labelMedium.merge(TabularNumStyle).copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = colors.accent,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = if (colors.isLight) 0.11f else 0.15f))
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                    )
                }
            }
        }

        if (transfers.isNotEmpty()) {
            item(key = "summary-banner") {
                val aggSpeed = active.sumOf { it.speedBytesPerSec }
                val summaryTitle = when {
                    active.isNotEmpty() -> "${active.size} active transfer${if (active.size == 1) "" else "s"}"
                    pausableCount > 0 -> "$pausableCount queued"
                    failed.isNotEmpty() -> "${failed.size} need attention"
                    else -> "All transfers complete"
                }
                val summarySubtitle = when {
                    aggSpeed > 0L -> "Aggregate ${Formatters.formatSpeed(aggSpeed)}"
                    completed.isNotEmpty() -> "${completed.size} completed · ${transfers.size} total"
                    else -> "Max 2↑ / 3↓ concurrent streams"
                }
                val summaryIcon = when {
                    active.isNotEmpty() -> Icons.Rounded.SwapVert
                    failed.isNotEmpty() -> Icons.Rounded.ErrorOutline
                    else -> Icons.Rounded.CheckCircle
                }
                val summaryTint = when {
                    active.isNotEmpty() -> colors.accent
                    failed.isNotEmpty() -> colors.error
                    else -> colors.success
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.card)
                        .border(1.dp, colors.border, RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(summaryTint.copy(alpha = if (colors.isLight) 0.12f else 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = summaryIcon,
                            contentDescription = null,
                            tint = summaryTint,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = summaryTitle,
                            style = MaterialTheme.typography.titleSmall.merge(TabularNumStyle).copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                        )
                        Text(
                            text = summarySubtitle,
                            style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                            color = colors.textMuted,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (pausableCount > 0) {
                            SummaryPillButton(
                                label = "Pause All",
                                icon = Icons.Rounded.Pause,
                                tint = colors.warning,
                                onClick = onPauseAll,
                            )
                        }
                        if (completed.isNotEmpty()) {
                            SummaryPillButton(
                                label = "Clear",
                                icon = Icons.Rounded.ClearAll,
                                tint = colors.accent,
                                onClick = onClearCompleted,
                            )
                        }
                    }
                }
            }
        }

        item(key = "notice") {
            AnimatedVisibility(
                visible = !lastNotice.isNullOrBlank(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                lastNotice?.let { msg ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScale(pressedScale = 0.98f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.accent.copy(alpha = if (colors.isLight) 0.10f else 0.14f))
                            .border(1.dp, colors.accent.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                            .clickable(onClick = onClearNotice)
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
        }

        if (transfers.isEmpty()) {
            item(key = "empty") {
                EmptyStateCard(
                    icon = Icons.Rounded.SwapVert,
                    title = "No transfers yet",
                    description = "Uploads and downloads stream in 512 KiB chunks with automatic resume and FLOOD_WAIT backoff.",
                    badge = "Max 2↑ / 3↓ Concurrency",
                )
            }
        } else {
            if (active.isNotEmpty()) {
                item(key = "hdr-active") { SectionHeader("ACTIVE (${active.size})") }
                items(active, key = { it.id }) { item ->
                    TransferRowCard(
                        item = item,
                        nowEpochSec = nowEpochSec,
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onRetry = { onRetry(item.id) },
                        onCancel = { onCancel(item.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
            if (queuedOrLimited.isNotEmpty()) {
                item(key = "hdr-queued") { SectionHeader("QUEUED / PAUSED (${queuedOrLimited.size})") }
                items(queuedOrLimited, key = { it.id }) { item ->
                    TransferRowCard(
                        item = item,
                        nowEpochSec = nowEpochSec,
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onRetry = { onRetry(item.id) },
                        onCancel = { onCancel(item.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
            if (failed.isNotEmpty()) {
                item(key = "hdr-failed") { SectionHeader("FAILED (${failed.size})") }
                items(failed, key = { it.id }) { item ->
                    TransferRowCard(
                        item = item,
                        nowEpochSec = nowEpochSec,
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onRetry = { onRetry(item.id) },
                        onCancel = { onCancel(item.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
            if (completed.isNotEmpty()) {
                item(key = "hdr-done") { SectionHeader("COMPLETED (${completed.size})") }
                items(completed, key = { it.id }) { item ->
                    TransferRowCard(
                        item = item,
                        nowEpochSec = nowEpochSec,
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onRetry = { onRetry(item.id) },
                        onCancel = { onCancel(item.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryPillButton(
    label: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit,
) {
    val colors = DriveTheme.colors
    Row(
        modifier = Modifier
            .pressScale(pressedScale = 0.92f, hapticOnPress = true)
            .clip(CircleShape)
            .background(tint.copy(alpha = if (colors.isLight) 0.12f else 0.15f))
            .border(1.dp, tint.copy(alpha = 0.30f), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = tint,
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle).copy(fontWeight = FontWeight.SemiBold),
        color = DriveTheme.colors.textMuted,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
    )
}

@Composable
private fun TransferRowCard(
    item: TransferUiItem,
    nowEpochSec: Long,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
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
        label = "transfer-progress",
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
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.card)
            .border(0.5.dp, colors.border.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(accent.copy(alpha = if (colors.isLight) 0.12f else 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(statusIcon, contentDescription = null, tint = accent, modifier = Modifier.size(21.dp))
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
                Spacer(modifier = Modifier.height(2.dp))
                val metaText = when (item.status) {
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
                        if (item.direction == TransferDir.Upload) {
                            "Uploaded · $sizeText"
                        } else {
                            item.savedLocation?.let { "Downloaded · $sizeText · $it" }
                                ?: "Downloaded · $sizeText"
                        }
                    }
                    TransferState.Paused -> "Paused · ${Formatters.formatBytes(item.transferredBytes)} / ${Formatters.formatBytes(item.totalBytes)}"
                    TransferState.Failed -> item.errorDetail ?: "Failed"
                    TransferState.Cancelled -> "Cancelled"
                    TransferState.Queued -> "Queued · ${Formatters.formatBytes(item.totalBytes)}"
                }
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                    color = if (item.status == TransferState.RateLimited) colors.warning else colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.width(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (item.status) {
                    TransferState.Running, TransferState.Queued -> {
                        CircularActionButton(Icons.Rounded.Pause, "Pause", colors.textSecondary, onPause)
                        CircularActionButton(Icons.Rounded.Close, "Cancel", colors.error, onCancel)
                    }
                    TransferState.Paused -> {
                        CircularActionButton(Icons.Rounded.PlayArrow, "Resume", colors.accent, onResume)
                        CircularActionButton(Icons.Rounded.Close, "Cancel", colors.error, onCancel)
                    }
                    TransferState.Failed, TransferState.Cancelled, TransferState.RateLimited -> {
                        CircularActionButton(Icons.Rounded.Refresh, "Retry", colors.accent, onRetry)
                    }
                    TransferState.Completed -> Unit
                }
            }
        }

        if (item.status == TransferState.Running || item.status == TransferState.Paused) {
            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { progress },
                color = accent,
                trackColor = colors.surface,
                strokeCap = StrokeCap.Round,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
            )
        }
    }
}

@Composable
private fun CircularActionButton(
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
            .border(1.dp, colors.border, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(16.dp))
    }
}
