package neth.iecal.curbox.data.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The TikTok and Likee block is an ordinary app group, so the only things worth pinning down are the
 * shape the app blocker needs and the promise that it never appears twice.
 */
class ShortFormVideoGroupTest {

    @Test
    fun theGroupBlocksBothAppsOnOpenAllDay() {
        val group = shortFormVideoGroup("TikTok and Likee")

        assertEquals(SHORT_FORM_VIDEO_GROUP_ID, group.id)
        assertTrue(group.isActive)
        assertTrue(group.warningScreenConfig.isOnOpenConfig)
        assertEquals(listOf("com.zhiliaoapp.musically", "video.like"), group.selectedPackages)

        val config = group.config ?: error("the app blocker needs a config")
        // All day, written as an interval rather than an empty list.
        assertEquals(1, config.schedule.everydayIntervals.size)
        val interval = config.schedule.everydayIntervals.first()
        assertEquals(0, interval.startHour)
        assertEquals(0, interval.startMinute)
        assertEquals(24, interval.endHour)
        assertEquals(0, interval.endMinute)
        // On open, so the usage limit plays no part.
        assertEquals(0L, config.usage.uniformLimit)
    }

    @Test
    fun aFreshListGainsOneGroup() {
        val merged = mergeShortFormVideoGroup(emptyList(), "TikTok and Likee")

        assertEquals(1, merged.size)
        assertEquals(SHORT_FORM_VIDEO_GROUP_ID, merged.first().id)
    }

    @Test
    fun anExistingGroupThatHoldsOneAppGainsTheOtherAndNoSecondGroup() {
        val mine = AppGroup(
            id = "mine",
            name = "Social",
            selectedPackages = listOf("com.zhiliaoapp.musically", "com.instagram.android"),
            config = AppGroupConfig(schedule = AppTimeConfig.allDay(), usage = AppUsageConfig(uniformLimit = 30)),
            isActive = true
        )

        val merged = mergeShortFormVideoGroup(listOf(mine), "TikTok and Likee")

        assertEquals(1, merged.size)
        assertEquals("mine", merged.first().id)
        assertEquals(
            listOf("com.zhiliaoapp.musically", "com.instagram.android", "video.like"),
            merged.first().selectedPackages
        )
        // His own group keeps its schedule and its limit.
        assertEquals(30L, merged.first().config?.usage?.uniformLimit)
    }

    @Test
    fun aGroupThatAlreadyHoldsBothAppsIsLeftAlone() {
        val mine = AppGroup(
            id = "mine",
            name = "Video",
            selectedPackages = SHORT_FORM_VIDEO_PACKAGES,
            config = AppGroupConfig(schedule = AppTimeConfig.allDay(), usage = AppUsageConfig(uniformLimit = 0)),
            isActive = false
        )

        val merged = mergeShortFormVideoGroup(listOf(mine), "TikTok and Likee")

        assertEquals(listOf(mine), merged)
    }
}
