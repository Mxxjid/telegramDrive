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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.mxxjid.telegramdrive.di.AppContainer
import com.mxxjid.telegramdrive.feature.player.MediaViewerTarget
import com.mxxjid.telegramdrive.ui.theme.ElectricCyan
import com.mxxjid.telegramdrive.ui.theme.ElevatedCard
import com.mxxjid.telegramdrive.ui.theme.EmeraldSuccess
import com.mxxjid.telegramdrive.ui.theme.HairlineBorder
import com.mxxjid.telegramdrive.ui.theme.InteractiveSurface
import com.mxxjid.telegramdrive.ui.theme.ObsidianBase
import com.mxxjid.telegramdrive.ui.theme.RoseError
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.theme.TextPrimary
import com.mxxjid.telegramdrive.ui.theme.TextSecondary
import com.mxxjid.telegramdrive.ui.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val MAX_PHOTO_STREAM_BYTES = 24 * 1024 * 1024
private const val STREAM_CHUNK_BYTES = 512 * 1024
private const val MAX_DECODED_DIMENSION = 2048

private sealed interface PhotoLoadState {
    data object Loading : PhotoLoadState
    data class Ready(val bitmap: Bitmap) : PhotoLoadState
    data class Error(val detail: String) : PhotoLoadState
}

@Composable
fun PhotoViewerScreen(
    photos: List<MediaViewerTarget>,
    initialIndex: Int,
    @Suppress("UNUSED_PARAMETER") imageLoader: ImageLoader,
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
    container: AppContainer,
) {
    var scale by remember(photo.fileId) { mutableFloatStateOf(1f) }
    var offset by remember(photo.fileId) { mutableStateOf(Offset.Zero) }
    var retryNonce by remember(photo.fileId) { mutableIntStateOf(0) }

    // Stream both regular photos and encrypted Vault photos via readMediaStreamRange in 512 KiB chunks.
    // Never call fetchFilePreview on encrypted Vault items, and never swallow real error details.
    val loadState by produceState<PhotoLoadState>(
        initialValue = PhotoLoadState.Loading,
        photo.fileId,
        photo.sizeBytes,
        retryNonce,
    ) {
        value = PhotoLoadState.Loading
        value = withContext(Dispatchers.IO) {
            runCatching {
                val engine = container.getEngine().getOrThrow()
                val targetLimit = if (photo.sizeBytes > 0L) {
                    photo.sizeBytes.coerceAtMost(MAX_PHOTO_STREAM_BYTES.toLong())
                } else {
                    MAX_PHOTO_STREAM_BYTES.toLong()
                }
                val out = ByteArrayOutputStream()
                var cursor = 0L
                while (cursor < targetLimit) {
                    val want = (targetLimit - cursor).coerceAtMost(STREAM_CHUNK_BYTES.toLong())
                    val chunk = engine.readMediaStreamRange(
                        fileId = photo.fileId,
                        offset = cursor.toULong(),
                        length = want.toUInt(),
                    )
                    if (chunk.isEmpty()) break
                    out.write(chunk)
                    cursor += chunk.size.toLong()
                    if (chunk.size.toLong() < want) break
                }
                val bytes = out.toByteArray()
                if (bytes.isEmpty()) {
                    error("No image bytes received (file size=${photo.sizeBytes}, encrypted=${photo.isEncrypted})")
                }
                decodeDownsampledBitmap(bytes, MAX_DECODED_DIMENSION)
                    ?: error(
                        "Image decoding failed (${bytes.size} bytes received, header=${
                            bytes.take(4).joinToString(" ") { "%02X".format(it) }
                        })",
                    )
            }.fold(
                onSuccess = { PhotoLoadState.Ready(it) },
                onFailure = { err ->
                    PhotoLoadState.Error(
                        err.message?.takeIf { it.isNotBlank() }
                            ?: err::class.simpleName
                            ?: "Unknown error loading photo",
                    )
                },
            )
        }
    }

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
        when (val state = loadState) {
            PhotoLoadState.Loading -> {
                CircularProgressIndicator(color = ElectricCyan, strokeWidth = 2.5.dp)
            }

            is PhotoLoadState.Ready -> {
                Image(
                    bitmap = state.bitmap.asImageBitmap(),
                    contentDescription = photo.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                )
            }

            is PhotoLoadState.Error -> {
                Column(
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(ElevatedCard)
                        .border(1.dp, RoseError.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = RoseError,
                        modifier = Modifier.size(30.dp),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = if (photo.isEncrypted) "Vault Decryption Error" else "Failed to Load Photo",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = state.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedButton(onClick = { retryNonce++ }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = ElectricCyan)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retry", color = ElectricCyan)
                    }
                }
            }
        }
    }
}

private fun decodeDownsampledBitmap(bytes: ByteArray, maxDimension: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > maxDimension || bounds.outHeight / sampleSize > maxDimension) {
        sampleSize *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}
