package neth.iecal.curbox

import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import neth.iecal.curbox.data.models.ReelCounterOverlayConfig
import neth.iecal.curbox.ui.overlay.ReelsOverlayManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

/**
 * The counter disappearing, on a real Android runtime.
 *
 * The overlay used to mark itself up before addView. One throw from addView then left the flag true,
 * and the guard in startDisplaying refused every later show for the rest of the session: the counter
 * was gone with nothing on screen and nothing in the log to say why.
 *
 * Whether an app context is allowed to add an accessibility overlay window depends on the Android
 * release, so the failure is forced here instead of hoped for: the manager is handed a WindowManager
 * whose addView always throws. That makes the path this bug lived on the same on every API level, and
 * the assertion is the invariant itself - the flag must say what actually happened, and after a failed
 * add the next show must reach addView again rather than return at the guard.
 */
@RunWith(AndroidJUnit4::class)
class OverlayLatchTest {

    /** A WindowManager that refuses every add and counts how many times it was asked. */
    private class RefusingWindowManager {
        val addViewCalls = AtomicInteger(0)

        val manager: WindowManager = Proxy.newProxyInstance(
            WindowManager::class.java.classLoader,
            arrayOf(WindowManager::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "addView" -> {
                    addViewCalls.incrementAndGet()
                    throw WindowManager.BadTokenException("the platform refused the window")
                }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                "toString" -> "RefusingWindowManager"
                else -> null
            }
        } as WindowManager
    }

    private fun describe(error: Throwable?): String {
        if (error == null) return "no error"
        // The whole chain: an InflateException carries the reason in its cause, and reporting
        // only the outer one hid which layout attribute actually failed.
        return generateSequence(error) { it.cause }
            .take(6)
            .joinToString(" <- ") { e ->
                val frames = e.stackTrace.take(4).joinToString(" ") { "${it.fileName}:${it.lineNumber}" }
                "${e.javaClass.name}: ${e.message} @ $frames"
            }
    }

    @Test
    fun aFailedAddLeavesNothingMarkedUpAndTheNextShowIsAllowed() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val refusing = RefusingWindowManager()
        val context = object : ContextWrapper(instrumentation.targetContext) {
            override fun getSystemService(name: String): Any? =
                if (name == Context.WINDOW_SERVICE) refusing.manager else super.getSystemService(name)
        }
        assertTrue(
            "the wrapper must hand back the refusing manager, not the platform one",
            context.getSystemService(Context.WINDOW_SERVICE) === refusing.manager
        )
        val manager = ReelsOverlayManager(context)

        // On the main thread, so the manager's hop runs the add inline and the throw lands here
        // instead of on a looper nothing is watching.
        val first = runCatching {
            instrumentation.runOnMainSync {
                manager.startDisplaying(ReelCounterOverlayConfig(), isVisible = true)
            }
        }
        assertTrue(
            "the refusing window manager must have made the add fail: ${describe(first.exceptionOrNull())}",
            first.isFailure
        )
        assertEquals(
            "the first show must ask addView once: ${describe(first.exceptionOrNull())}",
            1,
            refusing.addViewCalls.get()
        )
        assertFalse("a failed add must leave the window unmarked", manager.isOverlayVisible)
        assertFalse("and the pill unmarked", manager.isCounterShown)

        val second = runCatching {
            instrumentation.runOnMainSync {
                manager.startDisplaying(ReelCounterOverlayConfig(), isVisible = true)
            }
        }
        assertTrue("the second show must fail the same way the first did", second.isFailure)
        assertEquals(
            "the second show must reach addView again instead of being refused by the guard",
            2,
            refusing.addViewCalls.get()
        )
        assertFalse("still nothing marked up", manager.isOverlayVisible)
        assertFalse("and still no pill", manager.isCounterShown)

        // Taking down a window that never went up must be a no-op, not a throw or a stuck flag.
        instrumentation.runOnMainSync { manager.removeOverlay() }
        assertFalse(manager.isOverlayVisible)
    }
}
