package com.mxxjid.telegramdrive.feature.media

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.mxxjid.telegramdrive.ui.components.LocalAppHaptics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.mxxjid.telegramdrive.di.AppContainer
import com.mxxjid.telegramdrive.feature.player.MediaViewerTarget
import com.mxxjid.telegramdrive.ui.components.DriveMotion
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.EmeraldSuccess
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

private const val MAX_PHOTO_STREAM_BYTES = 24 * 1024 * 1024
private const val STREAM_CHUNK_BYTES = 1024 * 1024
private const val MAX_DECODED_DIMENSION = 2048

private sealed interface PhotoLoadState {
    data object Loading : PhotoLoadState
    data class Ready(val bitmap: Bitmap, val rawBytes: ByteArray) : PhotoLoadState
    data class Error(val detail: String) : PhotoLoadState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoViewerScreen(
    photos: List<MediaViewerTarget>,
    initialIndex: Int,
    imageLoader: ImageLoader,
    container: AppContainer,
    onClose: () -> Unit,
    onDownloadPhoto: ((MediaViewerTarget) -> Unit)? = null,
    onMovePhoto: ((MediaViewerTarget) -> Unit)? = null,
    onDeletePhoto: ((MediaViewerTarget, Boolean) -> Unit)? = null,
) {
    if (photos.isEmpty()) {
        onClose()
        return
    }
    val context = LocalContext.current
    val view = LocalView.current
    val haptics = LocalAppHaptics.current
    val scope = rememberCoroutineScope()

    val safeIndex = initialIndex.coerceIn(0, photos.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeIndex) { photos.size }
    val filmstripState = rememberLazyListState()
    val current = photos[pagerState.currentPage]

    var chromeVisible by remember { mutableStateOf(true) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var currentZoomed by remember { mutableStateOf(false) }
    var cachedRawBytes by remember(current.fileId) { mutableStateOf<ByteArray?>(null) }

    // Keep filmstrip centered/visible on active photo.
    LaunchedEffect(pagerState.currentPage) {
        if (photos.size > 1) {
            filmstripState.animateScrollToItem(
                index = (pagerState.currentPage - 2).coerceAtLeast(0),
            )
        }
    }

    // Toggle system bars in sync with immersive tap-to-toggle chrome.
    DisposableEffect(view, chromeVisible) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (controller != null) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (chromeVisible) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            kotlinx.coroutines.delay(2400L)
            toastMessage = null
        }
    }

    val shareCurrentPhoto: () -> Unit = {
        scope.launch {
            val bytes = cachedRawBytes ?: withContext(Dispatchers.IO) {
                runCatching { streamPhotoBytes(container, current) }.getOrNull()
            }
            if (bytes == null || bytes.isEmpty()) {
                toastMessage = "Photo is still loading"
                return@launch
            }
            val shared = withContext(Dispatchers.IO) {
                runCatching {
                    val shareDir = File(context.cacheDir, "shared_media").apply { mkdirs() }
                    val safeName = Formatters.cleanDisplayName(current.name)
                        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    val outFile = File(shareDir, safeName)
                    outFile.writeBytes(bytes)
                    FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        outFile,
                    )
                }
            }
            shared.onSuccess { uri ->
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = current.mimeType.ifBlank { "image/*" }
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(intent, Formatters.cleanDisplayName(current.name)),
                )
            }.onFailure { err ->
                toastMessage = err.message ?: "Unable to share photo"
            }
        }
    }

    BackHandler { onClose() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Full-screen swipeable photo pager.
        HorizontalPager(
            state = pagerState,
            key = { photos[it].fileId },
            userScrollEnabled = !currentZoomed,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val photo = photos[page]
            ZoomablePhotoPage(
                photo = photo,
                container = container,
                onTap = { chromeVisible = !chromeVisible },
                onZoomChanged = { zoomed ->
                    if (page == pagerState.currentPage) currentZoomed = zoomed
                },
                onBytesReady = { bytes ->
                    if (page == pagerState.currentPage) cachedRawBytes = bytes
                },
            )
        }

        // Top overlay chrome (Back, clean filename, counter, More).
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.80f), Color.Transparent),
                        ),
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .pressScale(pressedScale = 0.90f, hapticOnPress = true)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = Formatters.cleanDisplayName(current.name),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "${pagerState.currentPage + 1} of ${photos.size} · ${Formatters.formatBytes(current.sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                            color = Color.White.copy(alpha = 0.72f),
                        )
                        if (current.isEncrypted) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "Vault Encrypted",
                                tint = EmeraldSuccess,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .pressScale(pressedScale = 0.90f, hapticOnPress = true)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { showInfoSheet = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Photo details",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Transient status toast above bottom bar.
        AnimatedVisibility(
            visible = toastMessage != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (photos.size > 1) 146.dp else 88.dp),
        ) {
            toastMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.78f))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        // Bottom overlay HUD: thumbnail filmstrip + action bar.
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.84f)),
                        ),
                    )
                    .navigationBarsPadding()
                    .padding(top = 18.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (photos.size > 1) {
                    LazyRow(
                        state = filmstripState,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        itemsIndexed(
                            items = photos,
                            key = { _, item -> "film-${item.fileId}" },
                        ) { idx, item ->
                            val isActive = idx == pagerState.currentPage
                            val scale by animateFloatAsState(
                                targetValue = if (isActive) 1.08f else 1f,
                                animationSpec = DriveMotion.SnappySpring,
                                label = "filmstrip-scale",
                            )
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        alpha = if (isActive) 1f else 0.58f
                                    }
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (item.isEncrypted) EmeraldSuccess.copy(alpha = 0.22f)
                                        else Color.White.copy(alpha = 0.12f),
                                    )
                                    .border(
                                        width = if (isActive) 2.dp else 0.5.dp,
                                        color = if (isActive) Color.White else Color.White.copy(alpha = 0.2f),
                                        shape = RoundedCornerShape(10.dp),
                                    )
                                    .clickable {
                                        haptics.tick()
                                        scope.launch { pagerState.animateScrollToPage(idx) }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (item.isEncrypted) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = null,
                                        tint = EmeraldSuccess,
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    val req = remember(item.fileId, context) {
                                        ImageRequest.Builder(context)
                                            .data(TelegramPreviewKey(fileId = item.fileId, mimeType = item.mimeType))
                                            .crossfade(160)
                                            .build()
                                    }
                                    AsyncImage(
                                        model = req,
                                        imageLoader = imageLoader,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom action bar.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ViewerActionItem(
                        icon = Icons.Rounded.Share,
                        label = "Share",
                        onClick = shareCurrentPhoto,
                    )
                    ViewerActionItem(
                        icon = Icons.Rounded.Download,
                        label = "Download",
                        onClick = {
                            if (onDownloadPhoto != null) {
                                onDownloadPhoto(current)
                                toastMessage = "Download queued"
                            } else {
                                toastMessage = "Use Drive tab to download"
                            }
                        },
                    )
                    ViewerActionItem(
                        icon = if (current.isEncrypted) Icons.Rounded.Shield else Icons.Rounded.Lock,
                        label = if (current.isEncrypted) "In Vault" else "Vault",
                        tint = if (current.isEncrypted) EmeraldSuccess else Color.White,
                        onClick = {
                            toastMessage = if (current.isEncrypted) {
                                "Protected with TDV1 AES-256-GCM"
                            } else {
                                "Open Vault tab to encrypt & store"
                            }
                        },
                    )
                    ViewerActionItem(
                        icon = Icons.Rounded.Info,
                        label = "Info",
                        onClick = { showInfoSheet = true },
                    )
                    if (onDeletePhoto != null) {
                        ViewerActionItem(
                            icon = Icons.Rounded.Delete,
                            label = "Delete",
                            tint = Color(0xFFFB7185),
                            onClick = { showDeleteDialog = true },
                        )
                    }
                }
            }
        }
    }

    if (showInfoSheet) {
        val colors = DriveTheme.colors
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showInfoSheet = false },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = colors.surfaceElevated,
            dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 22.dp),
            ) {
                Text(
                    text = "Photo Details",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                InfoRow("Name", Formatters.cleanDisplayName(current.name))
                HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                InfoRow("Format", current.mimeType.ifBlank { "image/*" })
                HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                InfoRow("Size", Formatters.formatBytes(current.sizeBytes), tabular = true)
                HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                InfoRow("Storage", if (current.isEncrypted) "Encrypted Vault (TDV1)" else "Telegram Cloud")
                if (onMovePhoto != null && !current.isEncrypted) {
                    HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .pressScale(pressedScale = 0.985f)
                            .clickable {
                                haptics.tap()
                                showInfoSheet = false
                                onMovePhoto(current)
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.DriveFileMove,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(
                            text = "Move to folder",
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accent,
                        )
                    }
                }
            }
        }
    }

    if (showDeleteDialog && onDeletePhoto != null) {
        val colors = DriveTheme.colors
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            containerColor = colors.surfaceElevated,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = "Delete \"${Formatters.cleanDisplayName(current.name)}\"?",
                    color = colors.textPrimary,
                )
            },
            text = {
                Text(
                    text = "Remove this photo from the local index only or also delete it from Telegram.",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onDeletePhoto(current, true)
                    },
                ) {
                    Text("Delete everywhere", color = colors.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showDeleteDialog = false }) {
                        Text("Cancel", color = colors.textSecondary)
                    }
                    TextButton(
                        onClick = {
                            showDeleteDialog = false
                            onDeletePhoto(current, false)
                        },
                    ) {
                        Text("Local only", color = colors.accent)
                    }
                }
            },
        )
    }
}

@Composable
private fun ViewerActionItem(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .pressScale(pressedScale = 0.88f, hapticOnPress = true)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = tint.copy(alpha = 0.90f),
            maxLines = 1,
        )
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    tabular: Boolean = false,
) {
    val colors = DriveTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = if (tabular) {
                MaterialTheme.typography.bodySmall.merge(TabularNumStyle).copy(fontWeight = FontWeight.Medium)
            } else {
                MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium)
            },
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

@Composable
private fun ZoomablePhotoPage(
    photo: MediaViewerTarget,
    container: AppContainer,
    onTap: () -> Unit,
    onZoomChanged: (Boolean) -> Unit,
    onBytesReady: (ByteArray) -> Unit,
) {
    var scale by remember(photo.fileId) { mutableFloatStateOf(1f) }
    var offset by remember(photo.fileId) { mutableStateOf(Offset.Zero) }
    var retryNonce by remember(photo.fileId) { mutableIntStateOf(0) }

    LaunchedEffect(scale) {
        onZoomChanged(scale > 1.01f)
    }

    val loadState by produceState<PhotoLoadState>(
        initialValue = PhotoLoadState.Loading,
        photo.fileId,
        photo.sizeBytes,
        retryNonce,
    ) {
        value = PhotoLoadState.Loading
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = streamPhotoBytes(container, photo)
                if (bytes.isEmpty()) {
                    error("No image bytes received")
                }
                val bitmap = PreviewCacheManager.decodeImageBytes(bytes, MAX_DECODED_DIMENSION)
                    ?: error(
                        "Unsupported image format (${bytes.size} bytes, header=${
                            bytes.take(4).joinToString(" ") { "%02X".format(it) }
                        })",
                    )
                onBytesReady(bytes)
                PhotoLoadState.Ready(bitmap, bytes)
            }.getOrElse { err ->
                PhotoLoadState.Error(
                    err.message?.takeIf { it.isNotBlank() }
                        ?: err::class.simpleName
                        ?: "Unknown error loading photo",
                )
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(photo.fileId) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1.2f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.6f
                        }
                    },
                )
            }
            .pointerInput(photo.fileId, scale > 1.01f) {
                if (scale > 1.01f) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                        scale = nextScale
                        offset = if (nextScale > 1.01f) {
                            Offset(offset.x + pan.x, offset.y + pan.y)
                        } else {
                            Offset.Zero
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when (val state = loadState) {
            PhotoLoadState.Loading -> {
                CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
            }

            is PhotoLoadState.Ready -> {
                Image(
                    bitmap = state.bitmap.asImageBitmap(),
                    contentDescription = Formatters.cleanDisplayName(photo.name),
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
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFF16161C))
                        .border(1.dp, Color(0xFFFB7185).copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = Color(0xFFFB7185),
                        modifier = Modifier.size(32.dp),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = if (photo.isEncrypted) "Vault Decryption Error" else "Failed to Load Photo",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = state.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.72f),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedButton(
                        onClick = { retryNonce++ },
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = Color.White,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retry", color = Color.White)
                    }
                }
            }
        }
    }
}

private suspend fun streamPhotoBytes(
    container: AppContainer,
    photo: MediaViewerTarget,
): ByteArray {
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
    return out.toByteArray()
}
