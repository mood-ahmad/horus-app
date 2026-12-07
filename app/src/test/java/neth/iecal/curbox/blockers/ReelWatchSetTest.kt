package neth.iecal.curbox.blockers

import neth.iecal.curbox.data.models.ReelBlocker
import neth.iecal.curbox.data.models.effectiveBlockedPackages
import neth.iecal.curbox.hardcoded.ReelAppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The counter and the blocker act on two different sets.
 *
 * The counter watches every app this build can read a reel in, whatever his block selection says, so a
 * reel is counted in an app whose shorts blocking is off. The blocker acts only on the apps he
 * selected, and only out of the apps whose reels are blocked one at a time. One map used to serve
 * both, and taking Likee and TikTok out of it for the whole-app block took the counter away with
 * them; these tests pin the split so that cannot happen again.
 */
class ReelWatchSetTest {

    private val likee = "video.like"
    private val tiktok = "com.zhiliaoapp.musically"
    private val instagram = "com.instagram.android"

    @Test
    fun theCounterWatchesEveryAppTheBlockerCanActOn() {
        val missing = ReelAppConfig.reelData.keys - ReelAppConfig.watchedData.keys

        assertTrue("these apps can be blocked but are not watched: $missing", missing.isEmpty())
    }

    @Test
    fun theCounterWatchesTheWholeAppBlockedAppsToo() {
        assertTrue(likee, ReelAppConfig.watchedData.containsKey(likee))
        assertTrue(tiktok, ReelAppConfig.watchedData.containsKey(tiktok))
    }

    @Test
    fun everyWatchedAppCarriesADetector() {
        for ((packageName, data) in ReelAppConfig.watchedData) {
            assertTrue("$packageName is watched with no detector script", data.scriptSource.isNotBlank())
        }
    }

    @Test
    fun aWatchOnlyAppNeverEntersTheBlockedSet() {
        val installed = setOf(likee, tiktok, instagram)
        // His saved selection names all three, which is what the phone held when the counter went
        // missing on Likee and TikTok.
        val config = ReelBlocker(
            isActive = true,
            blockedPackages = listOf(likee, tiktok, instagram)
        )

        assertEquals(setOf(instagram), config.effectiveBlockedPackages(installed))
    }
}
