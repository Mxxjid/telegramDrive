package com.mxxjid.telegramdrive.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.mxxjid.telegramdrive.feature.media.TelegramPreviewKey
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
import com.mxxjid.telegramdrive.ui.theme.CategoryVioletDark
import com.mxxjid.telegramdrive.ui.theme.CategoryVioletLight
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import java.util.Locale

@Immutable
enum class FileCategory {
    Image,
    Video,
    Audio,
    Pdf,
    Archive,
    Document,
    Vault,
    Generic,
}

@Immutable
data class FileVisualStyle(
    val category: FileCategory,
    val icon: ImageVector,
    val tint: Color,
    val badge: String,
    val extensionLabel: String,
)

object FileVisuals {
    private val VIDEO_EXT = setOf("mp4", "mkv", "mov", "webm", "avi", "m4v")
    private val AUDIO_EXT = setOf("mp3", "flac", "m4a", "ogg", "opus", "wav", "aac")
    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp")
    private val ARCHIVE_EXT = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")
    private val DOC_EXT = setOf("doc", "docx", "txt", "md", "rtf", "csv", "xls", "xlsx", "ppt", "pptx", "json", "xml")

    fun classify(
        name: String,
        mimeType: String,
        isEncrypted: Boolean,
        isLight: Boolean = false,
    ): FileVisualStyle {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        if (isEncrypted) {
            return FileVisualStyle(
                category = FileCategory.Vault,
                icon = Icons.Rounded.Lock,
                tint = if (isLight) CategoryEmeraldLight else CategoryEmeraldDark,
                badge = "VAULT",
                extensionLabel = "TDV1",
            )
        }
        val lowerMime = mimeType.lowercase(Locale.US)
        return when {
            lowerMime.startsWith("video/") || ext in VIDEO_EXT -> FileVisualStyle(
                category = FileCategory.Video,
                icon = Icons.Rounded.VideoFile,
                tint = if (isLight) CategoryCyanLight else CategoryCyanDark,
                badge = "VIDEO",
                extensionLabel = ext.uppercase(Locale.US).ifBlank { "VID" }.take(4),
            )

            lowerMime.startsWith("audio/") || ext in AUDIO_EXT -> FileVisualStyle(
                category = FileCategory.Audio,
                icon = Icons.Rounded.AudioFile,
                tint = if (isLight) CategoryEmeraldLight else CategoryEmeraldDark,
                badge = "AUDIO",
                extensionLabel = ext.uppercase(Locale.US).ifBlank { "AUD" }.take(4),
            )

            lowerMime.startsWith("image/") || ext in IMAGE_EXT -> FileVisualStyle(
                category = FileCategory.Image,
                icon = Icons.Rounded.Image,
                tint = if (isLight) CategoryVioletLight else CategoryVioletDark,
                badge = "IMAGE",
                extensionLabel = ext.uppercase(Locale.US).ifBlank { "IMG" }.take(4),
            )

            lowerMime == "application/pdf" || ext == "pdf" -> FileVisualStyle(
                category = FileCategory.Pdf,
                icon = Icons.Rounded.PictureAsPdf,
                tint = if (isLight) CategoryRoseLight else CategoryRoseDark,
                badge = "PDF",
                extensionLabel = "PDF",
            )

            ext in ARCHIVE_EXT || lowerMime.contains("zip") || lowerMime.contains("compressed") -> FileVisualStyle(
                category = FileCategory.Archive,
                icon = Icons.Rounded.FolderZip,
                tint = if (isLight) CategoryAmberLight else CategoryAmberDark,
                badge = "ZIP",
                extensionLabel = ext.uppercase(Locale.US).ifBlank { "ZIP" }.take(4),
            )

            lowerMime.startsWith("text/") || ext in DOC_EXT -> FileVisualStyle(
                category = FileCategory.Document,
                icon = Icons.Rounded.Description,
                tint = if (isLight) CategoryBlueLight else CategoryBlueDark,
                badge = "FILE",
                extensionLabel = ext.uppercase(Locale.US).ifBlank { "DOC" }.take(4),
            )

            else -> FileVisualStyle(
                category = FileCategory.Generic,
                icon = Icons.Rounded.Description,
                tint = if (isLight) CategorySlateLight else CategorySlateDark,
                badge = "FILE",
                extensionLabel = ext.uppercase(Locale.US).ifBlank { "FILE" }.take(4),
            )
        }
    }
}

/**
 * Reusable preview surface for Drive grid cards, Drive list rows, and Vault cards.
 * Renders real Coil thumbnails with crossfade + shimmer for non-encrypted image/video files,
 * falling back gracefully to a harmonious category surface with extension pill.
 */
@Composable
fun FilePreviewTile(
    fileId: String,
    fileName: String,
    mimeType: String,
    isEncrypted: Boolean,
    imageLoader: ImageLoader?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    isCompact: Boolean = false,
    showExtensionPill: Boolean = true,
    hasManifest: Boolean = false,
) {
    val colors = DriveTheme.colors
    val visual = remember(fileName, mimeType, isEncrypted, colors.isLight) {
        FileVisuals.classify(fileName, mimeType, isEncrypted, colors.isLight)
    }
    val supportsPreview = !isEncrypted &&
        imageLoader != null &&
        (visual.category == FileCategory.Image || visual.category == FileCategory.Video)

    val shape = RoundedCornerShape(cornerRadius)
    val bgTop = visual.tint.copy(alpha = if (colors.isLight) 0.14f else 0.18f)
    val bgBottom = visual.tint.copy(alpha = if (colors.isLight) 0.05f else 0.06f)

    var previewLoaded by remember(fileId) { mutableStateOf(false) }
    var previewFailed by remember(fileId) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(colors = listOf(bgTop, bgBottom))),
        contentAlignment = Alignment.Center,
    ) {
        if (supportsPreview && !previewFailed) {
            if (!previewLoaded) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(shimmerBrush()),
                )
            }
            val context = LocalContext.current
            val request = remember(fileId, mimeType, context) {
                ImageRequest.Builder(context)
                    .data(TelegramPreviewKey(fileId = fileId, mimeType = mimeType))
                    .crossfade(220)
                    .build()
            }
            AsyncImage(
                model = request,
                imageLoader = imageLoader!!,
                contentDescription = fileName,
                contentScale = ContentScale.Crop,
                onState = { state ->
                    when (state) {
                        is AsyncImagePainter.State.Success -> {
                            previewLoaded = true
                            previewFailed = false
                        }

                        is AsyncImagePainter.State.Error -> {
                            previewLoaded = false
                            previewFailed = true
                        }

                        else -> Unit
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (visual.category == FileCategory.Video) {
                Box(
                    modifier = Modifier
                        .size(if (isCompact) 22.dp else 36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.56f))
                        .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(if (isCompact) 14.dp else 22.dp),
                    )
                }
            }
        } else {
            Icon(
                imageVector = visual.icon,
                contentDescription = null,
                tint = visual.tint,
                modifier = Modifier.size(if (isCompact) 22.dp else 32.dp),
            )
        }

        // Minimal corner pill (only on non-compact surfaces).
        if (!isCompact && showExtensionPill) {
            val pillLabel = when {
                hasManifest -> "SPLIT"
                !supportsPreview || previewFailed -> visual.extensionLabel
                else -> null
            }
            if (pillLabel != null) {
                val pillBg = if (supportsPreview && previewLoaded) {
                    Color.Black.copy(alpha = 0.62f)
                } else {
                    visual.tint.copy(alpha = if (colors.isLight) 0.14f else 0.18f)
                }
                val pillFg = if (supportsPreview && previewLoaded) Color.White else visual.tint
                Text(
                    text = pillLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = pillFg,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(pillBg)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}
