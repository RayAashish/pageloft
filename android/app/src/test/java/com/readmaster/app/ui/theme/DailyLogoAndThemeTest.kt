package com.readmaster.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class DailyLogoAndThemeTest {

    @Test
    fun dailyVariantForEpochDay_rotatesThroughAllFourLogosEachDay() {
        val base = 20_000L
        val d0 = DailyLogoManager.dailyVariantForEpochDay(base)
        val d1 = DailyLogoManager.dailyVariantForEpochDay(base + 1)
        val d2 = DailyLogoManager.dailyVariantForEpochDay(base + 2)
        val d3 = DailyLogoManager.dailyVariantForEpochDay(base + 3)
        val d4 = DailyLogoManager.dailyVariantForEpochDay(base + 4)

        assertEquals(4, listOf(d0, d1, d2, d3).distinct().size)
        assertEquals(d0, d4)
    }

    @Test
    fun appThemeMode_cyclesLightDarkReading() {
        assertEquals(AppThemeMode.DARK, AppThemeMode.LIGHT.next())
        assertEquals(AppThemeMode.READING, AppThemeMode.DARK.next())
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.READING.next())
        assertEquals(AppThemeMode.READING, AppThemeMode.fromId("reading"))
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromId("unknown"))
    }
}
