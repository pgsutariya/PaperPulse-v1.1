package com.example.domain.notifications

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPreferencesTest {

    @Test
    fun masterToggleAndAllCategories_enableAndDisableCleanly() {
        val allOff = NotificationPreferences.DEFAULT.withAllNotifications(false)
        assertFalse(allOff.allNotificationsEnabled)
        assertEquals(0, allOff.enabledCategoryCount)
        NotificationCategory.entries.forEach { cat ->
            assertFalse("Category $cat must be muted when all disabled", allOff.shouldNotify(cat))
        }

        // Turning on a single category automatically re-enables master switch
        val onlyDataDash = allOff.withCategoryEnabled(NotificationCategory.DATA_DASH, true)
        assertTrue(onlyDataDash.allNotificationsEnabled)
        assertTrue(onlyDataDash.shouldNotify(NotificationCategory.DATA_DASH))
        assertFalse(onlyDataDash.shouldNotify(NotificationCategory.SETUPS))
        assertFalse(onlyDataDash.shouldNotify(NotificationCategory.NEW_SIGNALS))

        val allOn = allOff.withAllNotifications(true)
        assertTrue(allOn.allNotificationsEnabled)
        assertEquals(NotificationCategory.entries.size, allOn.enabledCategoryCount)
        NotificationCategory.entries.forEach { cat ->
            assertTrue("Category $cat must notify when all enabled", allOn.shouldNotify(cat))
        }
    }

    @Test
    fun setupAndDataDashNotifications_areIndependentlyControllable_withTierFilter() {
        val prefs = NotificationPreferences.DEFAULT
            .withCategoryEnabled(NotificationCategory.SETUPS, false)
            .withCategoryEnabled(NotificationCategory.DATA_DASH, true)
            .toggleDataDashTier("SCALP") // disable SCALP only

        assertFalse(prefs.shouldNotify(NotificationCategory.SETUPS))
        assertTrue(prefs.shouldNotify(NotificationCategory.DATA_DASH, dataDashTier = "SNIPER"))
        assertTrue(prefs.shouldNotify(NotificationCategory.DATA_DASH, dataDashTier = "TRADE"))
        assertFalse("Disabled SCALP tier must not notify", prefs.shouldNotify(NotificationCategory.DATA_DASH, dataDashTier = "SCALP"))
    }

    @Test
    fun preferenceRanges_filterByWinProbScoreAndActiveHours() {
        val prefs = NotificationPreferences.DEFAULT.copy(
            signalWinProbRangeEnabled = true,
            minSignalWinProbPercent = 60,
            maxSignalWinProbPercent = 85,
            dataDashScoreRangeEnabled = true,
            minDataDashScore = 30,
            maxDataDashScore = 90,
            activeHoursRangeEnabled = true,
            activeStartHourIst = 9,
            activeEndHourIst = 16
        )

        // Win probability range
        assertFalse(prefs.shouldNotify(NotificationCategory.NEW_SIGNALS, winProbabilityPercent = 55, currentHourIst = 11))
        assertTrue(prefs.shouldNotify(NotificationCategory.NEW_SIGNALS, winProbabilityPercent = 72, currentHourIst = 11))
        assertFalse(prefs.shouldNotify(NotificationCategory.NEW_SIGNALS, winProbabilityPercent = 92, currentHourIst = 11))

        // Data Dash & Setup chain score range
        assertFalse(prefs.shouldNotify(NotificationCategory.DATA_DASH, chainScoreAbs = 20, currentHourIst = 11))
        assertTrue(prefs.shouldNotify(NotificationCategory.DATA_DASH, chainScoreAbs = 65, currentHourIst = 11))
        assertFalse(prefs.shouldNotify(NotificationCategory.SETUPS, chainScoreAbs = 95, currentHourIst = 11))

        // Active IST hours range
        assertFalse(prefs.shouldNotify(NotificationCategory.TRADE_ACTIVITY, currentHourIst = 8))
        assertTrue(prefs.shouldNotify(NotificationCategory.TRADE_ACTIVITY, currentHourIst = 9))
        assertTrue(prefs.shouldNotify(NotificationCategory.TRADE_ACTIVITY, currentHourIst = 16))
        assertFalse(prefs.shouldNotify(NotificationCategory.TRADE_ACTIVITY, currentHourIst = 20))

        // Overnight wrap-around hours window (e.g. 21:00 to 06:00)
        assertTrue(NotificationPreferences.isHourWithinRange(22, 21, 6))
        assertTrue(NotificationPreferences.isHourWithinRange(2, 21, 6))
        assertFalse(NotificationPreferences.isHourWithinRange(14, 21, 6))
    }

    @Test
    fun serializationAndSanitization_roundTripCleanly() {
        val dirty = NotificationPreferences(
            minSignalWinProbPercent = 90,
            maxSignalWinProbPercent = 50,
            minDataDashScore = -10,
            maxDataDashScore = 150,
            activeStartHourIst = -1,
            activeEndHourIst = 30
        ).sanitized()
        assertEquals(90, dirty.minSignalWinProbPercent)
        assertEquals(90, dirty.maxSignalWinProbPercent)
        assertEquals(0, dirty.minDataDashScore)
        assertEquals(100, dirty.maxDataDashScore)
        assertEquals(0, dirty.activeStartHourIst)
        assertEquals(23, dirty.activeEndHourIst)

        val json = Json { ignoreUnknownKeys = true }
        val encoded = json.encodeToString(NotificationPreferences.serializer(), dirty)
        val decoded = json.decodeFromString(NotificationPreferences.serializer(), encoded)
        assertEquals(dirty, decoded)
    }

    @Test
    fun notificationTone_defaultsOn_andPersistsCleanly() {
        assertTrue(NotificationPreferences.DEFAULT.notificationToneEnabled)

        val silent = NotificationPreferences.DEFAULT.copy(notificationToneEnabled = false)
        assertFalse(silent.notificationToneEnabled)
        // Turning tone off does not disable delivery of notifications themselves
        assertTrue(silent.shouldNotify(NotificationCategory.TRADE_ACTIVITY))

        val json = Json { ignoreUnknownKeys = true }
        val encoded = json.encodeToString(NotificationPreferences.serializer(), silent)
        val decoded = json.decodeFromString(NotificationPreferences.serializer(), encoded)
        assertFalse(decoded.notificationToneEnabled)

        // Legacy payload missing notificationToneEnabled defaults back to true
        val legacy = json.decodeFromString(NotificationPreferences.serializer(), """{"allNotificationsEnabled":true}""")
        assertTrue(legacy.notificationToneEnabled)
    }
}
