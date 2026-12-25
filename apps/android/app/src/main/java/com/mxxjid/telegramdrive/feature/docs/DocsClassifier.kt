package com.mxxjid.telegramdrive.feature.docs

import androidx.compose.runtime.Immutable
import java.util.Locale

@Immutable
enum class DocsFilter(val label: String) {
    All("All"),
    Pdf("PDF"),
    Archives("Archives"),
    Apps("Apps"),
    Other("Other"),
}

@Immutable
enum class DocKind {
    Pdf,
    Office,
    Text,
    Code,
    Archive,
    Apk,
    Other,
}

/**
 * Pure Kotlin classifier backing the Docs tab and JVM unit tests.
 *
 * Strictly excludes encrypted Vault items and photo/video/audio media already shown in Media.
 */
object DocsClassifier {
    private val PHOTO_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bmp")
    private val VIDEO_EXT = setOf("mp4", "mkv", "mov", "webm", "avi", "m4v", "3gp")
    private val AUDIO_EXT = setOf("mp3", "flac", "m4a", "ogg", "opus", "wav", "aac")
    private val ARCHIVE_EXT = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")
    private val APK_EXT = setOf("apk", "apks", "xapk", "aab")
    private val OFFICE_EXT = setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "rtf", "csv", "epub")
    private val CODE_EXT = setOf(
        "kt", "java", "rs", "py", "js", "ts", "tsx", "jsx", "c", "cpp", "h", "hpp",
        "go", "swift", "json", "xml", "yaml", "yml", "toml", "sql", "sh", "html", "htm", "css",
    )
    private val TEXT_EXT = setOf("txt", "md", "log", "ini", "cfg")

    fun classify(name: String, mimeType: String, isEncrypted: Boolean): DocKind? {
        if (isEncrypted) return null

        val mime = mimeType.trim().lowercase(Locale.US)
        val ext = name.substringAfterLast('.', "").trim().lowercase(Locale.US)

        if (mime.startsWith("image/") || ext in PHOTO_EXT) return null
        if (mime.startsWith("video/") || ext in VIDEO_EXT) return null
        if (mime.startsWith("audio/") || ext in AUDIO_EXT) return null

        return when {
            mime == "application/pdf" || ext == "pdf" -> DocKind.Pdf
            mime == "application/vnd.android.package-archive" || ext in APK_EXT -> DocKind.Apk
            ext in ARCHIVE_EXT ||
                mime.contains("zip") ||
                mime.contains("compressed") ||
                mime.contains("archive") ||
                mime.contains("x-rar") ||
                mime.contains("x-7z") ||
                mime.contains("x-tar") -> DocKind.Archive
            ext in OFFICE_EXT ||
                mime.contains("word") ||
                mime.contains("excel") ||
                mime.contains("powerpoint") ||
                mime.contains("officedocument") ||
                mime.contains("opendocument") ||
                mime.contains("epub") -> DocKind.Office
            ext in CODE_EXT -> DocKind.Code
            ext in TEXT_EXT || mime.startsWith("text/") -> DocKind.Text
            else -> DocKind.Other
        }
    }

    fun matchesFilter(kind: DocKind, filter: DocsFilter): Boolean = when (filter) {
        DocsFilter.All -> true
        DocsFilter.Pdf -> kind == DocKind.Pdf
        DocsFilter.Archives -> kind == DocKind.Archive
        DocsFilter.Apps -> kind == DocKind.Apk
        DocsFilter.Other -> kind == DocKind.Office ||
            kind == DocKind.Text ||
            kind == DocKind.Code ||
            kind == DocKind.Other
    }
}
