package neth.iecal.curbox

import android.content.Context
import android.graphics.PixelFormat
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import neth.iecal.curbox.utils.MainThread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The overlay crash, on a real Android runtime.
 *
 * The phone's report was: "Can't create handler inside thread ... that has not called
 * Looper.prepare()", thrown from WindowManagerGlobal.addView while a mindful message session started
 * from a coroutine. The unit suite cannot show that, because a JVM test has no Looper and no
 * WindowManager. This test runs on a device or an emulator and proves the two halves of the argument:
 *
 * 1. addView from a worker thread really does fail with exactly that exception, on this runtime.
 * 2. the main-thread hop the overlay managers use really does move the work onto the main looper.
 *
 * It does not start a mindful message session end to end; that needs the accessibility service
 * enabled and the feature configured, and the honest proof of that path is the phone. What this rules
 * out is the mechanism being something else.
 */
@RunWith(AndroidJUnit4::class)
class OverlayThreadingTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun addingAWindowFromAWorkerThreadFailsWithTheLooperError() {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val view = View(context)
        val params = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )

        val thrown = AtomicReference<Throwable?>(null)
        val finished = CountDownLatch(1)
        Thread({
            try {
                windowManager.addView(view, params)
            } catch (t: Throwable) {
                thrown.set(t)
            } finally {
                finished.countDown()
            }
        }, "overlay-worker").start()

        assertTrue("the worker thread never finished", finished.await(30, TimeUnit.SECONDS))
        val failure = thrown.get()
        assertNotNull(
            "addView from a worker thread must throw; if it did not, this test proves nothing",
            failure
        )

        var messages = failure!!.toString()
        var cause: Throwable? = failure.cause
        while (cause != null) {
            messages += " | " + cause
            cause = cause.cause
        }
        assertTrue(
            "expected the Looper.prepare failure the phone reported, got: " + messages,
            messages.contains("Looper.prepare") ||
                messages.contains("Can't create handler inside thread")
        )
    }

    @Test
    fun theMainThreadHopRunsTheBlockOnTheMainLooper() {
        val ran = CountDownLatch(1)
        val looperItRanOn = AtomicReference<Looper?>(null)
        val callerThread = AtomicReference<Thread?>(null)

        Thread({
            callerThread.set(Thread.currentThread())
            MainThread.android().run {
                looperItRanOn.set(Looper.myLooper())
                ran.countDown()
            }
        }, "hop-caller").start()

        assertTrue("the posted block never ran", ran.await(30, TimeUnit.SECONDS))
        assertEquals(
            "the hop must put the work on the main looper, not leave it on the caller's thread",
            Looper.getMainLooper(),
            looperItRanOn.get()
        )
        assertTrue(
            "the caller was expected to be a background thread",
            callerThread.get() !== Looper.getMainLooper().thread
        )
    }
}
