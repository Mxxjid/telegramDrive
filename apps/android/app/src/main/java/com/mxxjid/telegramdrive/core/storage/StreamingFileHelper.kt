package com.mxxjid.telegramdrive.core.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

private const val STREAM_BUFFER_BYTES = 512 * 1024

data class StagedFile(
    val file: File,
    val displayName: String,
    val sizeBytes: Long,
)

/**
 * Bounded 512 KiB streaming helpers for Android SAF uploads and MediaStore.Downloads exports.
 * Never buffers entire files in memory.
 */
object StreamingFileHelper {
    fun stageUriToFile(context: Context, uri: Uri, stagingDir: File): StagedFile {
        if (!stagingDir.exists() && !stagingDir.mkdirs()) {
            throw IOException("Failed to create staging directory")
        }

        val displayName = resolveDisplayName(context, uri)
        val safeName = ensureExtension(sanitizeFileName(displayName), context.contentResolver.getType(uri))
        // Put each staged file inside its own UUID directory so the uploaded filename stays clean.
        val jobDir = File(stagingDir, UUID.randomUUID().toString()).apply { mkdirs() }
        val destFile = File(jobDir, safeName)
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var total = 0L

        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open selected file stream")

        try {
            inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        total += read
                    }
                    output.flush()
                }
            }
        } catch (t: Throwable) {
            destFile.delete()
            jobDir.delete()
            throw t
        }

        return StagedFile(file = destFile, displayName = safeName, sizeBytes = total)
    }

    fun exportToDownloads(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
    ): Result<String> = runCatching {
        if (!sourceFile.exists()) {
            throw IOException("Downloaded file missing from internal storage")
        }
        val safeName = sanitizeFileName(displayName)
        val resolvedMime = mimeType.ifBlank { "application/octet-stream" }
        val buffer = ByteArray(STREAM_BUFFER_BYTES)

        val savedLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/TelegramDrive",
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("MediaStore failed to allocate download entry")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                        }
                        out.flush()
                    }
                } ?: throw IOException("Failed to open MediaStore output stream")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                "Downloads/TelegramDrive/$safeName"
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "TelegramDrive",
            )
            if (!downloadsDir.exists() && !downloadsDir.mkdirs()) {
                throw IOException("Unable to create Downloads/TelegramDrive directory")
            }
            val target = uniqueFile(downloadsDir, safeName)
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(target).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
            target.absolutePath
        }

        sourceFile.delete()
        savedLocation
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (col >= 0 && cursor.moveToFirst()) {
                    val value = cursor.getString(col)
                    if (!value.isNullOrBlank()) return value
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "upload_${System.currentTimeMillis()}.bin"
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
        return cleaned.ifBlank { "file.bin" }
    }

    private fun ensureExtension(name: String, mimeType: String?): String {
        if (name.contains('.') && name.substringAfterLast('.').length in 1..6) {
            return name
        }
        val ext = mimeType?.takeIf { it.isNotBlank() }?.let {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(it)
        }
        return if (!ext.isNullOrBlank()) "$name.$ext" else name
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($counter)$ext")
            counter++
        }
        return candidate
    }
}
