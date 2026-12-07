package neth.iecal.curbox

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import neth.iecal.curbox.data.models.ReelCounterOverlayConfig
import neth.iecal.curbox.ui.overlay.ReelsOverlayManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The counter disappearing, on a real Android runtime.
 *
 * The overlay used to mark itself up before addView. One throw from addView then left the flag true,
 * and the guard in startDisplaying refused every later show for the rest of the session: the counter
 * was gone with nothing on screen and nothing in the log to say why.
 *
 * Whether an app context can add an accessibility overlay window is not the same on every Android
 * version: from 9 it is refused, and on 8.0 it is not. So this test asserts the invariant that holds
 * on all of them, which is what the bug was about: the flag must say what actually happened, and a
 * failed add must leave the next show allowed to try again. The first version of this test asserted
 * the API 34 behaviour and failed on 8.0 for that reason alone.
 */
@RunWith(AndroidJUnit4::class)
class OverlayLatchTest {

    @Test
    fun theFlagSaysWhatHappenedAndAFailedAddDoesNotLatch() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val manager = ReelsOverlayManager(instrumentation.targetContext)

        // On the main thread, so the manager's hop runs the add inline and its failure lands here
        // instead of on a looper nothing is watching.
        val first = runCatching {
            instrumentation.runOnMainSync {
                manager.startDisplaying(ReelCounterOverlayConfig(), isVisible = true)
            }
        }

        assertEquals(
            "the overlay must report itself up exactly when the add succeeded",
            first.isSuccess,
            manager.isOverlayVisible
        )

        if (first.isFailure) {
            // Nothing is on screen, so nothing may stay marked as up, and the next show has to reach
            // addView again instead of returning at the guard. That is the latch this test is for.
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
        } else {
            // This platform allowed the add, so the window is up: a second show must be refused, and
            // taking the window down must clear the flag so a later show is allowed again.
            instrumentation.runOnMainSync {
                manager.startDisplaying(ReelCounterOverlayConfig(), isVisible = true)
            }
            assertTrue("the window is up, as it just said", manager.isOverlayVisible)
            instrumentation.runOnMainSync { manager.removeOverlay() }
            assertFalse("taking the window down must clear the flag", manager.isOverlayVisible)
        }
    }
}
