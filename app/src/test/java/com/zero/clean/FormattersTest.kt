package com.zero.clean

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

class FormattersTest {
    @Test
    fun formatsBytesAndKilobytes() {
        assertEquals("—", Formatters.bytes(null))
        assertEquals("512 B", Formatters.bytes(512))
        assertEquals("1.0 KB", Formatters.bytes(1024))
        assertEquals("1.0 MB", Formatters.kilobytes(1024))
        assertEquals("1.5 GB", Formatters.bytes(1_610_612_736L))
    }

    @Test
    fun formatsPercentAndDuration() {
        assertEquals("—", Formatters.percent(0.0, available = false))
        assertEquals("0.0%", Formatters.percent(0.0, available = true))
        assertEquals("4.8%", Formatters.percent(4.75))
        assertEquals("250 ms", Formatters.duration(250))
        assertEquals("1.50 s", Formatters.duration(1500))
    }

    @Test
    fun formatsExactTimestampInKolkata() {
        val previous = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            assertEquals("01 Jan 1970, 5:30:01 AM IST", Formatters.exactDateTime(1_000))
            assertEquals("—", Formatters.exactDateTime(0))
        } finally {
            TimeZone.setDefault(previous)
        }
    }

    @Test
    fun formatsUsageDurationsAndRelativeTimes() {
        assertEquals("—", Formatters.usageDuration(null))
        assertEquals("0m", Formatters.usageDuration(0))
        assertEquals("<1m", Formatters.usageDuration(30_000))
        assertEquals("1h 5m", Formatters.usageDuration(65 * 60_000L))
        assertEquals("2d 3h", Formatters.usageDuration((2 * 24 * 60 + 3 * 60) * 60_000L))

        val now = 10 * UsagePeriod.DAY_MS
        assertEquals("—", Formatters.relativeTime(0, now))
        assertEquals("just now", Formatters.relativeTime(now - 30_000, now))
        assertEquals("5m ago", Formatters.relativeTime(now - 5 * 60_000L, now))
        assertEquals("3h ago", Formatters.relativeTime(now - 3 * 60 * 60_000L, now))
        assertEquals("2d ago", Formatters.relativeTime(now - 2 * UsagePeriod.DAY_MS, now))
    }
}