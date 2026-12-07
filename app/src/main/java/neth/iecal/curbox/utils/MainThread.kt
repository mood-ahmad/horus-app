package neth.iecal.curbox.utils

import android.os.Handler
import android.os.Looper

/**
 * Runs a block on the main thread, from any thread.
 *
 * This exists because of a crash, not for tidiness. WindowManager.addView builds a ViewRootImpl, which
 * builds a Handler, and a Handler cannot be created on a thread that has not called Looper.prepare():
 * adding an overlay from a coroutine on Dispatchers.IO therefore throws "Can't create handler inside
 * thread ... that has not called Looper.prepare()" on every start. removeView from a worker fails the
 * same way, and there the failure is worse than a crash, because the overlay stays on screen.
 *
 * The two lambdas are injected so the hop itself can be tested off the device: the JVM suite has no
 * Looper, but it can still prove that a caller on a background thread does not run the block itself and
 * that the block runs on whichever thread drains the queue.
 */
class MainThread(
    private val onMain: () -> Boolean,
    private val post: (() -> Unit) -> Unit
) {

    /** Runs [block] now when already on the main thread, and posts it when not. */
    fun run(block: () -> Unit) {
        if (onMain()) block() else post(block)
    }

    companion object {
        /** This phone's main thread. */
        fun android(): MainThread {
            val handler = Handler(Looper.getMainLooper())
            return MainThread(
                onMain = { Looper.myLooper() == Looper.getMainLooper() },
                post = { block -> handler.post(block) }
            )
        }
    }
}
