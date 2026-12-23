package com.mxxjid.telegramdrive.feature.transfers

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mxxjid.telegramdrive.core.transfer.TransferDir
import com.mxxjid.telegramdrive.core.transfer.TransferState
import com.mxxjid.telegramdrive.core.transfer.TransferUiItem
import com.mxxjid.telegramdrive.ui.components.EmptyStateCard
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
) {
    val active = transfers.filter { it.status == TransferState.Running }
    val queuedOrLimited = transfers.filter {
        it.status == TransferState.Queued || it.status == TransferState.Paused || it.status == TransferState.RateLimited
    }
    val completed = transfers.filter { it.status == TransferState.Completed }
    val failed = transfers.filter { it.status == TransferState.Failed || it.status == TransferState.Cancelled }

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
            .background(ObsidianBase)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Transfers", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                if (completed.isNotEmpty()) {
                    TextButton(onClick = onClearCompleted) {
                        Icon(Icons.Rounded.ClearAll, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear Completed", color = ElectricCyan)
                    }
                }
            }
        }

        if (!lastNotice.isNullOrBlank()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(InteractiveSurface)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(lastNotice, style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClearNotice, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = TextSecondary, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }

        if (transfers.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Rounded.SwapVert,
                    title = "No transfers yet",
                    description = "Uploads and downloads stream in 512 KiB chunks with automatic resume and FLOOD_WAIT backoff.",
                    badge = "Max 2↑ / 3↓ Concurrency",
                )
            }
        } else {
            if (active.isNotEmpty()) {
                item { SectionHeader("Active (${active.size})") }
                items(active, key = { it.id }) { item ->
                    TransferRowCard(
                        item = item,
                        nowEpochSec = nowEpochSec,
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onRetry = { onRetry(item.id) },
                        onCancel = { onCancel(item.id) },
                    )
                }
            }
            if (queuedOrLimited.isNotEmpty()) {
                item { SectionHeader("Queued / Rate-Limited (${queuedOrLimited.size})") }
                items(queuedOrLimited, key = { it.id }) { item ->
                    TransferRowCard(
                        item = item,
                        nowEpochSec = nowEpochSec,
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onRetry = { onRetry(item.id) },
                        onCancel = { onCancel(item.id) },
                    )
                }
            }
            if (completed.isNotEmpty()) {
                item { SectionHeader("Completed (${completed.size})") }
                items(completed, key = { it.id }) { item ->
                    TransferRowCard(
                        item = item,
                        nowEpochSec = nowEpochSec,
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onRetry = { onRetry(item.id) },
                        onCancel = { onCancel(item.id) },
                    )
                }
            }
            if (failed.isNotEmpty()) {
                item { SectionHeader("Failed (${failed.size})") }
                items(failed, key = { it.id }) { item ->
                    TransferRowCard(
                        item = item,
                        nowEpochSec = nowEpochSec,
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onRetry = { onRetry(item.id) },
                        onCancel = { onCancel(item.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall.merge(TabularNumStyle),
        color = TextSecondary,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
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
) {
    val targetFraction = if (item.totalBytes > 0L) {
        (item.transferredBytes.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val progress by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 350f),
        label = "transfer-progress",
    )
    val accent = when (item.status) {
        TransferState.Running -> ElectricCyan
        TransferState.Completed -> EmeraldSuccess
        TransferState.RateLimited, TransferState.Paused -> AmberWarning
        TransferState.Failed, TransferState.Cancelled -> RoseError
        TransferState.Queued -> TextSecondary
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
            .clip(RoundedCornerShape(16.dp))
            .background(ElevatedCard)
            .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(statusIcon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
                        item.savedLocation?.let { "Saved to $it" } ?: Formatters.formatBytes(item.totalBytes)
                    }
                    TransferState.Paused -> "Paused · ${Formatters.formatBytes(item.transferredBytes)} / ${Formatters.formatBytes(item.totalBytes)}"
                    TransferState.Failed -> item.errorDetail ?: "Failed"
                    TransferState.Cancelled -> "Cancelled"
                    TransferState.Queued -> "Queued · ${Formatters.formatBytes(item.totalBytes)}"
                }
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                    color = if (item.status == TransferState.RateLimited) AmberWarning else TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            when (item.status) {
                TransferState.Running, TransferState.Queued -> {
                    IconButton(onClick = onPause, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Pause, contentDescription = "Pause", tint = TextSecondary, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = RoseError, modifier = Modifier.size(18.dp))
                    }
                }
                TransferState.Paused -> {
                    IconButton(onClick = onResume, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume", tint = ElectricCyan, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = RoseError, modifier = Modifier.size(18.dp))
                    }
                }
                TransferState.Failed, TransferState.Cancelled, TransferState.RateLimited -> {
                    IconButton(onClick = onRetry, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Retry", tint = ElectricCyan, modifier = Modifier.size(18.dp))
                    }
                }
                TransferState.Completed -> {}
            }
        }

        if (item.status == TransferState.Running || item.status == TransferState.Paused) {
            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { progress },
                color = accent,
                trackColor = InteractiveSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(CircleShape),
            )
        }
    }
}
