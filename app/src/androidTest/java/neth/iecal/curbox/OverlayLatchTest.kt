package neth.iecal.curbox

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import neth.iecal.curbox.data.models.ReelCounterOverlayConfig
import neth.iecal.curbox.ui.overlay.ReelsOverlayManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The counter disappearing, on a real Android runtime.
 *
 * The overlay used to mark itself up before addView. One throw from addView then left the flag true,
 * and the guard in startDisplaying refused every later show for the rest of the session: the counter
 * was gone with nothing on screen and nothing in the log to say why. A plain app context cannot add an
 * accessibility overlay window, so this reproduces that failure honestly rather than simulating it.
 *
 * What it proves: the first add throws, nothing stays marked as up, and a second show is allowed to
 * try again. If the flag had latched, the second call would return at the guard without throwing.
 */
@RunWith(AndroidJUnit4::class)
class OverlayLatchTest {

    @Test
    fun aFailedAddLeavesNothingMarkedUpAndTheNextShowIsAllowed() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val manager = ReelsOverlayManager(instrumentation.targetContext)

        // On the main thread, so the manager's hop runs the add inline and its failure lands here
        // instead of on a looper nothing is watching.
        val first = runCatching {
            instrumentation.runOnMainSync {
                manager.startDisplaying(ReelCounterOverlayConfig(), isVisible = true)
            }
        }
        assertTrue(
            "an app context cannot add an accessibility overlay window, so this add must fail",
            first.isFailure
        )
        assertFalse(
            "a failed add must not leave the overlay marked as up",
            manager.isOverlayVisible
        )

        val second = runCatching {
            instrumentation.runOnMainSync {
                manager.startDisplaying(ReelCounterOverlayConfig(), isVisible = true)
            }
        }
        assertTrue(
            "the second show must reach addView again instead of being refused by the guard",
            second.isFailure
        )
        assertFalse(manager.isOverlayVisible)
    }
}
