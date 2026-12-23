package com.mxxjid.telegramdrive.feature.media

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mxxjid.telegramdrive.di.AppContainer
import com.mxxjid.telegramdrive.feature.player.MediaViewerTarget
import com.mxxjid.telegramdrive.ui.components.ErrorStateCard
import com.mxxjid.telegramdrive.ui.theme.ElectricCyan
import com.mxxjid.telegramdrive.ui.theme.ElevatedCard
import com.mxxjid.telegramdrive.ui.theme.EmeraldSuccess
import com.mxxjid.telegramdrive.ui.theme.HairlineBorder
import com.mxxjid.telegramdrive.ui.theme.InteractiveSurface
import com.mxxjid.telegramdrive.ui.theme.ObsidianBase
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.theme.TextPrimary
import com.mxxjid.telegramdrive.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private const val PDF_STREAM_CHUNK_BYTES = 512 * 1024

/**
 * Zero-dependency Obsidian PDF viewer backed by Android's built-in [PdfRenderer].
 * Streams PDFs into a private temp file (decrypted on the fly for Vault items) and
 * deletes the temp file immediately when closed.
 */
@Composable
fun PdfViewerScreen(
    target: MediaViewerTarget,
    container: AppContainer,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val renderMutex = remember { Mutex() }

    var rendererHolder by remember(target.fileId) { mutableStateOf<PdfSession?>(null) }
    var pageCount by remember(target.fileId) { mutableIntStateOf(0) }
    var isLoading by remember(target.fileId) { mutableStateOf(true) }
    var errorMessage by remember(target.fileId) { mutableStateOf<String?>(null) }
    var reloadNonce by remember(target.fileId) { mutableIntStateOf(0) }

    LaunchedEffect(target.fileId, reloadNonce) {
        isLoading = true
        errorMessage = null
        val previewDir = File(context.cacheDir, "pdf_preview").apply { mkdirs() }
        val tempFile = File(previewDir, "${target.fileId}.pdf")
        val result = runCatching {
            withContext(Dispatchers.IO) {
                val engine = container.getEngine().getOrThrow()
                FileOutputStream(tempFile).use { out ->
                    var offset = 0L
                    val total = target.sizeBytes
                    while (total <= 0L || offset < total) {
                        val want = if (total <= 0L) {
                            PDF_STREAM_CHUNK_BYTES
                        } else {
                            (total - offset).coerceAtMost(PDF_STREAM_CHUNK_BYTES.toLong()).toInt()
                        }
                        val chunk = engine.readMediaStreamRange(
                            fileId = target.fileId,
                            offset = offset.toULong(),
                            length = want.toUInt(),
                        )
                        if (chunk.isEmpty()) break
                        out.write(chunk)
                        offset += chunk.size.toLong()
                    }
                    out.flush()
                }
                val pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                PdfSession(tempFile, pfd, renderer)
            }
        }
        result.onSuccess { session ->
            rendererHolder = session
            pageCount = session.renderer.pageCount
            isLoading = false
        }.onFailure { err ->
            tempFile.delete()
            errorMessage = err.message ?: "Failed to open PDF"
            isLoading = false
        }
    }

    DisposableEffect(rendererHolder) {
        val current = rendererHolder
        onDispose {
            current?.close()
        }
    }

    BackHandler { onClose() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBase)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(InteractiveSurface)
                    .border(1.dp, HairlineBorder, CircleShape),
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = TextPrimary)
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
                        text = if (pageCount > 0) "$pageCount pages" else "Loading document…",
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                        color = TextSecondary,
                    )
                    if (target.isEncrypted) {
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

        when {
            isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = ElectricCyan, strokeWidth = 2.5.dp)
                }
            }

            errorMessage != null -> {
                Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ErrorStateCard(
                        title = "Unable to render PDF",
                        message = errorMessage ?: "Unknown error",
                        onRetry = { reloadNonce++ },
                    )
                }
            }

            rendererHolder != null -> {
                val session = rendererHolder!!
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(count = pageCount, key = { "pdf-${target.fileId}-$it" }) { index ->
                        PdfPageCard(
                            session = session,
                            pageIndex = index,
                            renderMutex = renderMutex,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPageCard(
    session: PdfSession,
    pageIndex: Int,
    renderMutex: Mutex,
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, session, pageIndex) {
        value = withContext(Dispatchers.IO) {
            renderMutex.withLock {
                runCatching {
                    session.renderer.openPage(pageIndex).use { page ->
                        val targetWidth = 1080
                        val scale = targetWidth.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val targetHeight = (page.height * scale).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }.getOrNull()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ElevatedCard)
            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val rendered = bitmap
        if (rendered != null) {
            Image(
                bitmap = rendered.asImageBitmap(),
                contentDescription = "Page ${pageIndex + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .background(Color.White.copy(alpha = 0.04f)),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    color = ElectricCyan,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

private class PdfSession(
    val file: File,
    val descriptor: ParcelFileDescriptor,
    val renderer: PdfRenderer,
) {
    fun close() {
        runCatching { renderer.close() }
        runCatching { descriptor.close() }
        runCatching { file.delete() }
    }
}
