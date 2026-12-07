package neth.iecal.curbox.utils

import com.google.gson.Gson
import neth.iecal.curbox.data.models.ReelBlocker
import neth.iecal.curbox.data.models.ReelBlockingType
import neth.iecal.curbox.data.models.ReelUsageConfig
import neth.iecal.curbox.data.models.effectiveBlockedPackages
import neth.iecal.curbox.data.models.legacyBlockedPackages
import neth.iecal.curbox.data.models.migratedBlockedPackages
import neth.iecal.curbox.data.models.upgradeLegacyConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReelBlockerRestrictionComparatorTest {

    private val instagram = "com.instagram.android"
    // YouTube stands in for "a second supported app" now that TikTok and Likee are no longer reel
    // apps: they are blocked as whole apps instead, so they must not appear in this set at all.
    private val tiktok = "com.google.android.youtube"

    @Test
    fun oldStoredConfigHasNoBlockedList() {
        val config = Gson().fromJson("""{"isActive":true}""", ReelBlocker::class.java)

        assertNull(config.blockedPackages)
        assertTrue(config.excludedPackages.isEmpty())
        assertFalse(config.allowInstagramReelsFromDmInbox)
    }

    /** An old config with no exemptions meant "block every supported app", and still does. */
    @Test
    fun legacyEmptyExemptionListBlocksEveryInstalledSupportedApp() {
        val legacy = ReelBlocker(isActive = true)

        val blocked = legacy.legacyBlockedPackages(setOf(instagram, tiktok, "com.example.other"))

        assertEquals(setOf(instagram, tiktok), blocked)
    }

    /** An old config with exemptions keeps exactly those apps unblocked. */
    @Test
    fun legacyExemptionsBecomeUnblockedApps() {
        val legacy = ReelBlocker(isActive = true, excludedPackages = listOf(instagram))

        val blocked = legacy.legacyBlockedPackages(setOf(instagram, tiktok))

        assertEquals(setOf(tiktok), blocked)
    }

    @Test
    fun migrationWritesTheBlockedListOnceAndKeepsTheSwitch() {
        val legacy = ReelBlocker(isActive = true, excludedPackages = listOf(instagram))

        val migrated = legacy.migratedBlockedPackages(setOf(instagram, tiktok))!!

        assertEquals(listOf(tiktok), migrated.blockedPackages)
        assertTrue(migrated.excludedPackages.isEmpty())
        assertTrue(migrated.isActive)
        assertNull(migrated.migratedBlockedPackages(setOf(instagram, tiktok)))
        assertEquals(setOf(tiktok), migrated.effectiveBlockedPackages(setOf(instagram, tiktok)))
    }

    @Test
    fun uncheckingAnAppIsWeaker() {
        val old = ReelBlocker(isActive = true, blockedPackages = listOf(instagram, tiktok))
        val new = old.copy(blockedPackages = listOf(tiktok))

        assertFalse(RestrictionComparator.reelBlocker(old, new))
    }

    @Test
    fun checkingAnotherAppIsStricter() {
        val old = ReelBlocker(isActive = true, blockedPackages = listOf(tiktok))
        val new = old.copy(blockedPackages = listOf(tiktok, instagram))

        assertTrue(RestrictionComparator.reelBlocker(old, new))
    }

    @Test
    fun legacyUsageConfigKeepsItsUsageLimitAndAllowsAllHours() {
        val legacy = ReelBlocker(
            blockingType = ReelBlockingType.USAGE,
            settings = Gson().toJson(ReelUsageConfig(uniformLimit = 30))
        )

        val config = legacy.upgradeLegacyConfig().config!!

        assertTrue(config.schedule.everydayIntervals.single().endHour == 24)
        assertTrue(config.usage.uniformLimit == 30L)
    }

    @Test
    fun allowingInstagramReelsFromDmInboxIsWeaker() {
        val old = ReelBlocker(isActive = true)

        assertFalse(
            RestrictionComparator.reelBlocker(
                old,
                old.copy(allowInstagramReelsFromDmInbox = true)
            )
        )
    }

    @Test
    fun disallowingInstagramReelsFromDmInboxIsStricter() {
        val old = ReelBlocker(
            isActive = true,
            allowInstagramReelsFromDmInbox = true
        )

        assertTrue(
            RestrictionComparator.reelBlocker(
                old,
                old.copy(allowInstagramReelsFromDmInbox = false)
            )
        )
    }
}
