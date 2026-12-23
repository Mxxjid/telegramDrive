package com.mxxjid.telegramdrive.feature.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import uniffi.drive_ffi.DriveEngine
import java.io.IOException

/**
 * Zero-download Media3 [DataSource] streaming directly from Rust's unified
 * `readMediaStreamRange` (supporting standard Telegram files, >2 GiB manifests,
 * and decrypted `TDV1` Vault streams) with a single fixed 1 MiB read-ahead buffer.
 */
@OptIn(UnstableApi::class)
class TelegramMediaDataSource(
    private val fileId: String,
    private val totalSizeBytes: Long,
    private val engineProvider: suspend () -> Result<DriveEngine>,
    readAheadBytes: Int = ReadAheadWindow.DEFAULT_READ_AHEAD_BYTES,
) : BaseDataSource(/* isNetwork = */ true) {

    private val window = ReadAheadWindow(readAheadBytes)
    private var uri: Uri? = null
    private var position: Long = 0L
    private var bytesRemaining: Long = 0L
    private var opened: Boolean = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)

        if (dataSpec.position < 0L) {
            throw IOException("Invalid negative seek position: ${dataSpec.position}")
        }
        position = dataSpec.position

        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            totalSizeBytes > 0L -> (totalSizeBytes - position).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }

        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        if (totalSizeBytes > 0L && position >= totalSizeBytes) return C.RESULT_END_OF_INPUT

        val maxToRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            length.toLong().coerceAtMost(bytesRemaining).toInt()
        }

        if (!window.isHit(position)) {
            val fetchLen = window.computeFetchLength(position, totalSizeBytes)
            if (fetchLen <= 0) return C.RESULT_END_OF_INPUT

            val chunk = try {
                runBlocking(Dispatchers.IO) {
                    val engine = engineProvider().getOrThrow()
                    engine.readMediaStreamRange(
                        fileId = fileId,
                        offset = position.toULong(),
                        length = fetchLen.toUInt(),
                    )
                }
            } catch (t: Throwable) {
                throw IOException("Stream read failed at offset $position: ${t.message}", t)
            }

            if (chunk.isEmpty()) {
                return C.RESULT_END_OF_INPUT
            }
            window.replace(position, chunk)
        }

        val copied = window.readInto(position, buffer, offset, maxToRead)
        if (copied <= 0) return C.RESULT_END_OF_INPUT

        position += copied.toLong()
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining = (bytesRemaining - copied.toLong()).coerceAtLeast(0L)
        }
        bytesTransferred(copied)
        return copied
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        window.clear()
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    class Factory(
        private val fileId: String,
        private val totalSizeBytes: Long,
        private val engineProvider: suspend () -> Result<DriveEngine>,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = TelegramMediaDataSource(
            fileId = fileId,
            totalSizeBytes = totalSizeBytes,
            engineProvider = engineProvider,
        )
    }

    companion object {
        fun streamUriFor(fileId: String): Uri = Uri.parse("tgdrive://stream/$fileId")
    }
}
