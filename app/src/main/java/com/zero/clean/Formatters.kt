package com.zero.clean

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Formatters {
    private val kolkataZone: ZoneId = ZoneId.of("Asia/Kolkata")
    private val exactDateTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd MMM yyyy, h:mm:ss a 'IST'", Locale.US)
            .withZone(kolkataZone)
    private const val MINUTE_MS = 60_000L
    private const val HOUR_MS = 60L * MINUTE_MS

    fun bytes(value: Long?): String {
        if (value == null || value < 0) return "—"
        if (value < 1024) return "$value B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var size = value.toDouble()
        var unit = -1
        do {
            size /= 1024.0
            unit++
        } while (size >= 1024.0 && unit < units.lastIndex)
        return String.format(Locale.US, "%.1f %s", size, units[unit])
    }

    fun kilobytes(value: Long): String {
        if (value <= 0) return "—"
        return bytes(value * 1024)
    }

    fun percent(value: Double, available: Boolean = true): String {
        if (!available) return "—"
        return String.format(Locale.US, "%.1f%%", value)
    }

    fun duration(milliseconds: Long): String {
        if (milliseconds < 1_000) return "$milliseconds ms"
        return String.format(Locale.US, "%.2f s", milliseconds / 1_000.0)
    }

    fun usageDuration(milliseconds: Long?): String {
        if (milliseconds == null || milliseconds < 0) return "—"
        if (milliseconds == 0L) return "0m"
        if (milliseconds < 60_000L) return "<1m"
        val totalMinutes = milliseconds / 60_000L
        val days = totalMinutes / (24L * 60L)
        val hours = (totalMinutes % (24L * 60L)) / 60L
        val minutes = totalMinutes % 60L
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes}m"
            else -> "${minutes}m"
        }
    }

    fun exactDateTime(timestamp: Long): String {
        if (timestamp <= 0L) return "—"
        return exactDateTimeFormatter.format(Instant.ofEpochMilli(timestamp))
    }

    fun relativeTime(timestamp: Long, now: Long = System.currentTimeMillis()): String {
        if (timestamp <= 0L) return "—"
        val isFuture = timestamp > now
        val elapsed = if (isFuture) timestamp - now else now - timestamp
        val direction = if (isFuture) "from now" else "ago"
        return when {
            elapsed < MINUTE_MS -> if (isFuture) "soon" else "just now"
            elapsed < HOUR_MS -> "${elapsed / MINUTE_MS}m $direction"
            elapsed < UsagePeriod.DAY_MS -> "${elapsed / HOUR_MS}h $direction"
            else -> "${elapsed / UsagePeriod.DAY_MS}d $direction"
        }
    }
}