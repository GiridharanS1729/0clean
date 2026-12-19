package com.zero.clean

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class UsagePeriodTest {
    @Test
    fun todayStartsAtLocalMidnight() {
        val now = System.currentTimeMillis()
        val start = UsagePeriod.TODAY.start(now)
        val calendar = Calendar.getInstance().apply { timeInMillis = start }
        assertTrue(start <= now)
        assertTrue(now - start < 2 * UsagePeriod.DAY_MS)
        assertEquals(0, calendar.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, calendar.get(Calendar.MINUTE))
        assertEquals(0, calendar.get(Calendar.SECOND))
        assertEquals(0, calendar.get(Calendar.MILLISECOND))
    }

    @Test
    fun weekAndMonthUseExpectedLookback() {
        val now = 40 * UsagePeriod.DAY_MS
        assertEquals(now - 7 * UsagePeriod.DAY_MS, UsagePeriod.WEEK.start(now))
        assertEquals(now - 30 * UsagePeriod.DAY_MS, UsagePeriod.MONTH.start(now))
    }
}