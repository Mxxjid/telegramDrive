package com.mxxjid.telegramdrive.ui.util

import java.util.Locale

object Formatters {
    private val BYTE_UNITS = arrayOf("B", "KB", "MB", "GB", "TB", "PB")

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe < 1024L) {
            return "$safe B"
        }
        var value = safe.toDouble()
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < BYTE_UNITS.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        val pattern = if (value >= 100.0) "%.0f %s" else if (value >= 10.0) "%.1f %s" else "%.2f %s"
        return String.format(Locale.US, pattern, value, BYTE_UNITS[unitIndex])
    }

    fun formatSpeed(bytesPerSecond: Long): String = "${formatBytes(bytesPerSecond)}/s"

    fun formatDuration(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        val hours = safe / 3600L
        val minutes = (safe % 3600L) / 60L
        val seconds = safe % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
}
