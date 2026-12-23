package com.mxxjid.telegramdrive.feature.player

/**
 * Fixed-capacity read-ahead window (default 1 MiB) backing [TelegramMediaDataSource].
 *
 * Isolates byte-window hit/miss and slicing logic so ExoPlayer's small sequential reads
 * hit memory without repeated Rust/MTProto round-trips and can be unit-tested on JVM.
 */
class ReadAheadWindow(
    val capacityBytes: Int = DEFAULT_READ_AHEAD_BYTES,
) {
    private var buffer: ByteArray? = null
    private var windowStart: Long = 0L
    private var windowLength: Int = 0

    val startOffset: Long get() = windowStart
    val length: Int get() = windowLength
    val endOffsetExclusive: Long get() = windowStart + windowLength

    fun isHit(position: Long): Boolean {
        return buffer != null &&
            windowLength > 0 &&
            position >= windowStart &&
            position < endOffsetExclusive
    }

    fun computeFetchLength(position: Long, totalSizeBytes: Long): Int {
        if (capacityBytes <= 0) return 0
        if (totalSizeBytes <= 0L) return capacityBytes
        val remaining = (totalSizeBytes - position).coerceAtLeast(0L)
        return remaining.coerceAtMost(capacityBytes.toLong()).toInt()
    }

    fun replace(start: Long, data: ByteArray) {
        val slice = if (data.size <= capacityBytes) data else data.copyOf(capacityBytes)
        buffer = slice
        windowStart = start
        windowLength = slice.size
    }

    fun readInto(position: Long, destination: ByteArray, destOffset: Int, maxLength: Int): Int {
        val buf = buffer ?: return 0
        if (!isHit(position) || maxLength <= 0) return 0
        val relativeOffset = (position - windowStart).toInt()
        val available = windowLength - relativeOffset
        val copyLen = available.coerceAtMost(maxLength)
        System.arraycopy(buf, relativeOffset, destination, destOffset, copyLen)
        return copyLen
    }

    fun clear() {
        buffer?.fill(0)
        buffer = null
        windowStart = 0L
        windowLength = 0
    }

    companion object {
        const val DEFAULT_READ_AHEAD_BYTES: Int = 1024 * 1024
    }
}
