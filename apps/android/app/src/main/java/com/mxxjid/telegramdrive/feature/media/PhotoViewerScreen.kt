package com.mxxjid.telegramdrive.feature.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.mxxjid.telegramdrive.di.AppContainer
import com.mxxjid.telegramdrive.feature.player.MediaViewerTarget
import com.mxxjid.telegramdrive.ui.theme.ElectricCyan
import com.mxxjid.telegramdrive.ui.theme.EmeraldSuccess
import com.mxxjid.telegramdrive.ui.theme.HairlineBorder
import com.mxxjid.telegramdrive.ui.theme.InteractiveSurface
import com.mxxjid.telegramdrive.ui.theme.ObsidianBase
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.theme.TextPrimary
import com.mxxjid.telegramdrive.ui.theme.TextSecondary
import com.mxxjid.telegramdrive.ui.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val MAX_IN_MEMORY_ENCRYPTED_PHOTO_BYTES = 16 * 1024 * 1024
private const val STREAM_CHUNK_BYTES = 512 * 1024

@Composable
fun PhotoViewerScreen(
    photos: List<MediaViewerTarget>,
    initialIndex: Int,
    imageLoader: ImageLoader,
    container: AppContainer,
    onClose: () -> Unit,
) {
    if (photos.isEmpty()) {
        onClose()
        return
    }
    val safeIndex = initialIndex.coerceIn(0, photos.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeIndex) { photos.size }
    val current = photos[pagerState.currentPage]

    BackHandler { onClose() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBase),
    ) {
        HorizontalPager(
            state = pagerState,
            key = { photos[it].fileId },
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val photo = photos[page]
            ZoomablePhotoPage(
                photo = photo,
                imageLoader = imageLoader,
                container = container,
            )
        }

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
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = TextPrimary)
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = current.name,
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
                        text = "${pagerState.currentPage + 1}/${photos.size} · ${Formatters.formatBytes(current.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                        color = TextSecondary,
                    )
                    if (current.isEncrypted) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = "Encrypted",
                            tint = EmeraldSuccess,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomablePhotoPage(
    photo: MediaViewerTarget,
    imageLoader: ImageLoader,
    container: AppContainer,
) {
    var scale by remember(photo.fileId) { mutableFloatStateOf(1f) }
    var offset by remember(photo.fileId) { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(photo.fileId) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.2f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    },
                )
            }
            .pointerInput(photo.fileId) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val nextScale = (scale * zoom).coerceIn(1f, 5f)
                    scale = nextScale
                    offset = if (nextScale > 1f) {
                        Offset(offset.x + pan.x, offset.y + pan.y)
                    } else {
                        Offset.Zero
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val zoomModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }

        if (photo.isEncrypted) {
            // Zero-knowledge path: decrypt in memory without caching plaintext pixels to disk.
            val bitmapState by produceState<Pair<Bitmap?, Boolean>>(initialValue = null to true, photo.fileId) {
                val bmp = withContext(Dispatchers.IO) {
                    val engine = container.getEngine().getOrNull() ?: return@withContext null
                    val maxLen = photo.sizeBytes.coerceAtMost(MAX_IN_MEMORY_ENCRYPTED_PHOTO_BYTES.toLong())
                    val out = ByteArrayOutputStream()
                    var cursor = 0L
                    while (cursor < maxLen) {
                        val want = (maxLen - cursor).coerceAtMost(STREAM_CHUNK_BYTES.toLong())
                        val chunk = runCatching {
                            engine.readMediaStreamRange(photo.fileId, cursor.toULong(), want.toUInt())
                        }.getOrNull() ?: break
                        if (chunk.isEmpty()) break
                        out.write(chunk)
                        cursor += chunk.size.toLong()
                    }
                    val bytes = out.toByteArray()
                    if (bytes.isEmpty()) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
                value = bmp to false
            }
            val (bmp, loading) = bitmapState
            when {
                loading -> CircularProgressIndicator(color = ElectricCyan, strokeWidth = 2.5.dp)
                bmp != null -> Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = photo.name,
                    contentScale = ContentScale.Fit,
                    modifier = zoomModifier,
                )
                else -> Text("Unable to decrypt photo", color = TextSecondary)
            }
        } else {
            AsyncImage(
                model = TelegramPreviewKey(
                    fileId = photo.fileId,
                    maxBytes = TelegramPreviewKey.FULL_PHOTO_MAX_BYTES,
                    mimeType = photo.mimeType,
                ),
                imageLoader = imageLoader,
                contentDescription = photo.name,
                contentScale = ContentScale.Fit,
                modifier = zoomModifier,
            )
        }
    }
}
