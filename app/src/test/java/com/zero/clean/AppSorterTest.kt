package com.zero.clean

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSorterTest {
    private fun app(
        name: String,
        packageName: String = name,
        usageMs: Long = 0L,
        lastUsedMs: Long = 0L,
        storage: Long? = null,
        appBytes: Long? = null,
        dataBytes: Long? = null,
        cacheBytes: Long? = null,
        usageAvailable: Boolean = true
    ) = AppUsage(
        packageName = packageName,
        label = name,
        isSystem = false,
        usageTimeMs = usageMs,
        lastUsedMs = lastUsedMs,
        storageBytes = storage,
        appBytes = appBytes,
        dataBytes = dataBytes,
        cacheBytes = cacheBytes,
        usageAvailable = usageAvailable,
        storageAvailable = storage != null
    )

    @Test
    fun sortsUsageHighAndLow() {
        val apps = listOf(
            app("Low", usageMs = 100),
            app("High", usageMs = 900),
            app("Mid", usageMs = 500)
        )
        assertEquals(
            listOf("High", "Mid", "Low"),
            AppSorter.sort(apps, SortField.USAGE, SortDirection.DESC).map { it.label }
        )
        assertEquals(
            listOf("Low", "Mid", "High"),
            AppSorter.sort(apps, SortField.USAGE, SortDirection.ASC).map { it.label }
        )
    }

    @Test
    fun sortsLastUsedAndStorage() {
        val apps = listOf(
            app("A", lastUsedMs = 100, storage = 100),
            app("B", lastUsedMs = 900, storage = 500),
            app("C", lastUsedMs = 400, storage = 250)
        )
        assertEquals(
            listOf("B", "C", "A"),
            AppSorter.sort(apps, SortField.LAST_USED, SortDirection.DESC).map { it.label }
        )
        assertEquals(
            listOf("A", "C", "B"),
            AppSorter.sort(apps, SortField.STORAGE, SortDirection.ASC).map { it.label }
        )
    }

    @Test
    fun unknownStatsAndStorageStayLastInBothDirections() {
        val apps = listOf(
            app("Known low", usageMs = 1, lastUsedMs = 1, storage = 1),
            app("Unknown", usageAvailable = false),
            app("Known high", usageMs = 9, lastUsedMs = 9, storage = 9)
        )
        for (direction in SortDirection.values()) {
            val usageSorted = AppSorter.sort(apps, SortField.USAGE, direction)
            val lastUsedSorted = AppSorter.sort(apps, SortField.LAST_USED, direction)
            val storageSorted = AppSorter.sort(apps, SortField.STORAGE, direction)
            assertEquals("Unknown", usageSorted.last().label)
            assertEquals("Unknown", lastUsedSorted.last().label)
            assertEquals("Unknown", storageSorted.last().label)
        }
    }

    @Test
    fun sortsNamesAndUsesStableTieBreakers() {
        val apps = listOf(
            app("beta", packageName = "b"),
            app("Alpha", packageName = "z"),
            app("alpha", packageName = "a")
        )
        assertEquals(
            listOf("alpha", "Alpha", "beta"),
            AppSorter.sort(apps, SortField.NAME, SortDirection.ASC).map { it.label }
        )
        val tied = AppSorter.sort(
            listOf(
                app("Same", packageName = "b", usageMs = 10),
                app("Same", packageName = "a", usageMs = 10)
            ),
            SortField.USAGE,
            SortDirection.DESC
        )
        assertEquals(listOf("a", "b"), tied.map { it.packageName })
        assertTrue(tied.all { it.usageAvailable })
    }

    @Test
    fun sortsAppDataAnnotationsUsingNonCacheData() {
        val apps = listOf(
            app("A", appBytes = 100, dataBytes = 100, cacheBytes = 90),
            app("B", appBytes = 200, dataBytes = 90, cacheBytes = 0),
            app("C", appBytes = 300, dataBytes = 200, cacheBytes = 50)
        )
        assertEquals(
            listOf("C", "B", "A"),
            AppSorter.sort(apps, SortField.APP_SIZE, SortDirection.DESC).map { it.label }
        )
        assertEquals(
            listOf("A", "B", "C"),
            AppSorter.sort(apps, SortField.DATA_SIZE, SortDirection.ASC).map { it.label }
        )
        assertEquals(
            listOf("A", "C", "B"),
            AppSorter.sort(apps, SortField.CACHE_SIZE, SortDirection.DESC).map { it.label }
        )
    }
}