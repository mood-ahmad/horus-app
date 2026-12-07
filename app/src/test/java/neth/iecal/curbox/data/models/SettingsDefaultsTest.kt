package neth.iecal.curbox.data.models

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * His phone already has a settings file written before any of today's fields existed, and it has to
 * open without losing what is in it. Gson fills a missing field with the class default, so the
 * defaults are the whole compatibility story: a field added with a non-default value or without a
 * default at all is a change he feels on the first launch after an update.
 */
class SettingsDefaultsTest {

    private val gson = Gson()

    /** A settings document as an older version of the app wrote it. */
    private val beforeTheNewFields = """
        {
          "isReelCounterOn": true,
          "isAppUsageTrackingEnabled": true,
          "blockedAppGroups": [],
          "grayscaleGroups": [],
          "settingsChangeDelayConfig2": {"isEnabled": false, "delayMinutes": 0}
        }
    """.trimIndent()

    private fun loaded(): Settings = gson.fromJson(beforeTheNewFields, Settings::class.java)

    @Test
    fun aSettingsFileFromBeforeTheNewFieldsStillOpens() {
        val settings = loaded()
        assertTrue("the old field has to survive the update", settings.isReelCounterOn)
        assertTrue(settings.isAppUsageTrackingEnabled)
    }

    @Test
    fun suspensionStaysOffForAnyoneWhoNeverAskedForIt() {
        assertFalse(
            "suspension must never turn itself on in an update",
            loaded().suspendAppsInFocusMode
        )
    }

    @Test
    fun ghostAppsStartEmptyAndTheTipIsStillOwed() {
        val settings = loaded()
        assertEquals(emptyList<String>(), settings.ghostAppsConfig.ghostApps)
        assertEquals(emptyList<String>(), settings.ghostAppsConfig.dismissedApps)
        assertFalse("nobody has dismissed the tip yet", settings.isGhostAppsTipHidden)
    }

    @Test
    fun urgeSurfingKeepsTheUpstreamDefaults() {
        val config = loaded().urgeSurfConfig
        assertTrue("the block-screen button is on by default upstream", config.isButtonEnabled)
        assertTrue("the offer after repeat unlocks is on by default upstream", config.isAutoOfferEnabled)
    }
}
