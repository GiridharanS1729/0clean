package com.zero.clean

import java.util.Calendar

enum class UsagePeriod(val label: String) {
    TODAY("Today"),
    WEEK("7 days"),
    MONTH("30 days");

    fun start(now: Long): Long {
        return when (this) {
            TODAY -> {
                val calendar = Calendar.getInstance()
                calendar.timeInMillis = now
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                calendar.set(Calendar.MILLISECOND, 0)
                calendar.timeInMillis
            }
            WEEK -> now - 7 * DAY_MS
            MONTH -> now - 30 * DAY_MS
        }
    }

    companion object {
        const val DAY_MS = 24L * 60L * 60L * 1_000L
    }
}

data class AppUsage(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val usageTimeMs: Long = 0L,
    val lastUsedMs: Long = 0L,
    val storageBytes: Long? = null,
    val appBytes: Long? = null,
    val dataBytes: Long? = null,
    val cacheBytes: Long? = null,
    val usageAvailable: Boolean = false,
    val storageAvailable: Boolean = false,
    val usageAccessGranted: Boolean = false,
    val usageQuerySucceeded: Boolean = false
) {
    val nonCacheDataBytes: Long?
        get() = dataBytes?.let { data ->
            (data - (cacheBytes ?: 0L)).coerceAtLeast(0L)
        }
}

data class StorageStats(
    val appBytes: Long? = null,
    val dataBytes: Long? = null,
    val cacheBytes: Long? = null
) {
    val totalBytes: Long?
        get() = if (appBytes == null && dataBytes == null) {
            null
        } else {
            (appBytes ?: 0L) + (dataBytes ?: 0L)
        }

    val nonCacheDataBytes: Long?
        get() = dataBytes?.let { data ->
            (data - (cacheBytes ?: 0L)).coerceAtLeast(0L)
        }
}

data class DeviceSnapshot(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val totalStorageBytes: Long,
    val availableStorageBytes: Long,
    val apps: List<AppUsage>,
    val period: UsagePeriod,
    val usageAvailable: Boolean,
    val storageAvailable: Boolean,
    val usageAccessGranted: Boolean,
    val usageQuerySucceeded: Boolean
)