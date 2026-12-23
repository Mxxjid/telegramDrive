package com.mxxjid.telegramdrive.feature.player

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.mxxjid.telegramdrive.di.AppContainer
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class MediaViewerTarget(
    val fileId: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val isEncrypted: Boolean,
) {
    val isVideo: Boolean
        get() = mimeType.startsWith("video/") ||
            name.substringAfterLast('.', "").lowercase() in setOf("mp4", "mkv", "mov", "webm", "m4v")

    val isAudio: Boolean
        get() = mimeType.startsWith("audio/") ||
            name.substringAfterLast('.', "").lowercase() in setOf("mp3", "flac", "m4a", "ogg", "opus", "wav")

    val isImage: Boolean
        get() = mimeType.startsWith("image/") ||
            name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif")

    val isPdf: Boolean
        get() = mimeType == "application/pdf" ||
            name.substringAfterLast('.', "").lowercase() == "pdf"
}

private val PLAYBACK_SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerScreen(
    target: MediaViewerTarget,
    container: AppContainer,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var speedMenuExpanded by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }

    val exoPlayer = remember(target.fileId) {
        val factory = TelegramMediaDataSource.Factory(
            fileId = target.fileId,
            totalSizeBytes = target.sizeBytes,
            engineProvider = container::getEngine,
        )
        val mediaItem = MediaItem.fromUri(TelegramMediaDataSource.streamUriFor(target.fileId))
        val mediaSource = ProgressiveMediaSource.Factory(factory).createMediaSource(mediaItem)
        ExoPlayer.Builder(context).build().apply {
            setMediaSource(mediaSource)
            playWhenReady = true
            prepare()
        }
    }

    fun persistProgress() {
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val dur = exoPlayer.duration.takeIf { it > 0L } ?: 0L
        if (pos <= 0L) return
        scope.launch(Dispatchers.IO) {
            container.getEngine().getOrNull()?.let { engine ->
                runCatching { engine.savePlaybackPosition(target.fileId, pos, dur) }
            }
        }
    }

    // Restore last playback position for unfinished items.
    LaunchedEffect(target.fileId) {
        val saved = withContext(Dispatchers.IO) {
            container.getEngine().getOrNull()?.let { engine ->
                runCatching { engine.getPlaybackPosition(target.fileId) }.getOrNull()
            }
        }
        if (saved != null && saved.positionMs > 0L) {
            val notNearEnd = saved.durationMs == 0L || saved.positionMs < saved.durationMs - 3000L
            if (notNearEnd) {
                exoPlayer.seekTo(saved.positionMs)
                positionMs = saved.positionMs
                durationMs = saved.durationMs
            }
        }
    }

    // Immersive system bars for video playback.
    DisposableEffect(target.isVideo, view) {
        val activity = context as? Activity
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (target.isVideo && controller != null) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (target.isVideo && controller != null) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Track ExoPlayer events and release cleanly on dispose.
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                val dur = exoPlayer.duration
                if (dur > 0L) durationMs = dur
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing) persistProgress()
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                errorMessage = error.localizedMessage ?: "Playback failed"
            }
        }
        exoPlayer.addListener(listener)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                persistProgress()
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            persistProgress()
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Poll UI timer smoothly (250ms) and persist to SQLite every 5 seconds.
    LaunchedEffect(exoPlayer) {
        var elapsedTicks = 0
        while (true) {
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            val dur = exoPlayer.duration
            if (dur > 0L) durationMs = dur
            elapsedTicks++
            if (elapsedTicks >= 20) {
                elapsedTicks = 0
                if (exoPlayer.isPlaying) persistProgress()
            }
            delay(250L)
        }
    }

    BackHandler { onClose() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBase),
    ) {
        if (target.isVideo) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = true
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) {
                        view.player = exoPlayer
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            ObsidianAudioPlayerBody(
                target = target,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                positionMs = positionMs,
                durationMs = durationMs,
                onSeek = { targetMs ->
                    exoPlayer.seekTo(targetMs)
                    positionMs = targetMs
                },
                onTogglePlay = {
                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                },
                onSkip = { deltaMs ->
                    val next = (exoPlayer.currentPosition + deltaMs)
                        .coerceAtLeast(0L)
                        .let { pos -> if (durationMs > 0L) pos.coerceAtMost(durationMs) else pos }
                    exoPlayer.seekTo(next)
                    positionMs = next
                },
            )
        }

        // Sleek floating top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent),
                    ),
                )
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(InteractiveSurface.copy(alpha = 0.78f))
                    .border(1.dp, HairlineBorder, CircleShape),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = TextPrimary,
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = target.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = Formatters.formatBytes(target.sizeBytes),
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                        color = TextSecondary,
                    )
                    if (target.isEncrypted) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(EmeraldSuccess.copy(alpha = 0.16f))
                                .border(1.dp, EmeraldSuccess.copy(alpha = 0.35f), CircleShape)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = EmeraldSuccess,
                                modifier = Modifier.size(10.dp),
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "TDV1",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldSuccess,
                            )
                        }
                    }
                }
            }

            Box {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(InteractiveSurface.copy(alpha = 0.8f))
                        .border(1.dp, HairlineBorder, CircleShape)
                        .clickable { speedMenuExpanded = true }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = "Playback speed",
                        tint = ElectricCyan,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "${formatSpeedLabel(playbackSpeed)}x",
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                        color = TextPrimary,
                    )
                }
                DropdownMenu(
                    expanded = speedMenuExpanded,
                    onDismissRequest = { speedMenuExpanded = false },
                    containerColor = InteractiveSurface,
                ) {
                    PLAYBACK_SPEEDS.forEach { spd ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "${formatSpeedLabel(spd)}x",
                                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumStyle),
                                    color = if (spd == playbackSpeed) ElectricCyan else TextPrimary,
                                )
                            },
                            onClick = {
                                speedMenuExpanded = false
                                playbackSpeed = spd
                                exoPlayer.playbackParameters = PlaybackParameters(spd)
                            },
                        )
                    }
                }
            }
        }

        if (isBuffering && target.isVideo) {
            CircularProgressIndicator(
                color = ElectricCyan,
                strokeWidth = 2.5.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(38.dp),
            )
        }

        errorMessage?.let { err ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(ElevatedCard)
                    .border(1.dp, RoseError.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                    .padding(18.dp),
            ) {
                Text(text = err, style = MaterialTheme.typography.bodyMedium, color = RoseError)
            }
        }
    }
}

@Composable
private fun ObsidianAudioPlayerBody(
    target: MediaViewerTarget,
    isPlaying: Boolean,
    isBuffering: Boolean,
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onSkip: (Long) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBase)
            .navigationBarsPadding()
            .padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(196.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            ElectricCyan.copy(alpha = 0.22f),
                            ElevatedCard,
                        ),
                    ),
                )
                .border(1.dp, HairlineBorder, RoundedCornerShape(28.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = ElectricCyan,
                modifier = Modifier.size(72.dp),
            )
        }

        Spacer(modifier = Modifier.height(28.dp))

        Text(
            text = target.name,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            color = TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (target.isEncrypted) "Encrypted Vault Stream · TDV1" else "Direct MTProto Stream",
            style = MaterialTheme.typography.bodySmall,
            color = if (target.isEncrypted) EmeraldSuccess else TextSecondary,
        )

        Spacer(modifier = Modifier.height(30.dp))

        val sliderMax = durationMs.coerceAtLeast(1L).toFloat()
        val sliderValue = positionMs.coerceIn(0L, durationMs.coerceAtLeast(1L)).toFloat()
        Slider(
            value = sliderValue,
            onValueChange = { onSeek(it.toLong()) },
            valueRange = 0f..sliderMax,
            colors = SliderDefaults.colors(
                thumbColor = ElectricCyan,
                activeTrackColor = ElectricCyan,
                inactiveTrackColor = InteractiveSurface,
            ),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = Formatters.formatDuration(positionMs / 1000L),
                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                color = TextSecondary,
            )
            Text(
                text = if (durationMs > 0L) Formatters.formatDuration(durationMs / 1000L) else "--:--",
                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                color = TextMuted,
            )
        }

        Spacer(modifier = Modifier.height(26.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            IconButton(
                onClick = { onSkip(-10_000L) },
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(ElevatedCard)
                    .border(1.dp, HairlineBorder, CircleShape),
            ) {
                Icon(Icons.Rounded.Replay10, contentDescription = "Back 10s", tint = TextPrimary)
            }

            IconButton(
                onClick = onTogglePlay,
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(ElectricCyan),
            ) {
                if (isBuffering) {
                    CircularProgressIndicator(
                        color = ObsidianBase,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(26.dp),
                    )
                } else {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = ObsidianBase,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }

            IconButton(
                onClick = { onSkip(10_000L) },
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(ElevatedCard)
                    .border(1.dp, HairlineBorder, CircleShape),
            ) {
                Icon(Icons.Rounded.Forward10, contentDescription = "Forward 10s", tint = TextPrimary)
            }
        }
    }
}

private fun formatSpeedLabel(speed: Float): String {
    return if (speed % 1f == 0f) {
        speed.toInt().toString()
    } else {
        speed.toString().trimEnd('0').trimEnd('.')
    }
}
