package com.mxxjid.telegramdrive.ui.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Formatters {
    private val BYTE_UNITS = arrayOf("B", "KB", "MB", "GB", "TB", "PB")
    private val SHORT_DATE_FMT = DateTimeFormatter.ofPattern("MMM d", Locale.US)
    private val SHORT_DATE_YEAR_FMT = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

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

    private val UUID_PREFIX_REGEX = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}[_-]+",
    )

    fun cleanDisplayName(rawName: String): String {
        val cleaned = UUID_PREFIX_REGEX.replace(rawName.trim(), "")
        return cleaned.ifBlank { rawName }
    }

    fun formatShortDate(epochSec: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        if (epochSec <= 0L) return ""
        val date = Instant.ofEpochSecond(epochSec).atZone(zoneId).toLocalDate()
        val currentYear = LocalDate.now(zoneId).year
        return if (date.year == currentYear) {
            date.format(SHORT_DATE_FMT)
        } else {
            date.format(SHORT_DATE_YEAR_FMT)
        }
    }
}
