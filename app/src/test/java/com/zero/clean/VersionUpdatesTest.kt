package com.zero.clean

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionUpdatesTest {
    @Test
    fun hasTenOrderedUpdates() {
        assertEquals(10, VersionUpdates.UPDATE_COUNT)
        assertEquals(10, VersionUpdates.entries.size)
        assertEquals("1.1.0", VersionUpdates.entries.first().version)
        assertEquals("1.0.1", VersionUpdates.entries.last().version)
        assertEquals(10, VersionUpdates.entries.map { it.version }.toSet().size)
    }

    @Test
    fun onlyLatestIsMarkedLatest() {
        val latest = VersionUpdates.entries.filter { it.isLatest }
        assertEquals(1, latest.size)
        assertEquals("1.1.0", latest.first().version)
        assertTrue(VersionUpdates.entries.all { it.version.isNotBlank() })
        assertTrue(VersionUpdates.entries.all { it.title.isNotBlank() })
        assertTrue(VersionUpdates.entries.all { it.summary.isNotBlank() })
    }

    @Test
    fun lookupAndDashRules() {
        assertEquals("Settings, version history & about", VersionUpdates.byVersion("1.1.0")?.title)
        assertNull(VersionUpdates.byVersion("9.9.9"))
        assertFalse(VersionUpdates.entries.any { '\u2014' in it.summary || '\u2013' in it.summary })
    }
}