package neth.iecal.curbox.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The overlay crash: addView builds a ViewRootImpl and its Handler, which throws on a thread with no
 * Looper, so a session start from Dispatchers.IO killed the app every time. The hop is what stops it,
 * and this proves the hop's own behaviour: a caller on a background thread must not run the block
 * itself, and the block must end up on whichever thread drains the queue.
 */
class MainThreadTest {

    @Test
    fun aCallAlreadyOnTheMainThreadRunsInline() {
        var posted = 0
        val main = MainThread(onMain = { true }, post = { posted++ })

        var ran = false
        main.run { ran = true }

        assertTrue("the block runs straight away on the main thread", ran)
        assertEquals("nothing is posted when the caller is already there", 0, posted)
    }

    @Test
    fun aCallFromABackgroundThreadIsPostedAndNotRunThere() {
        val queue = ArrayList<() -> Unit>()
        val main = MainThread(onMain = { false }, post = { queue.add(it) })

        var ranOnCaller = false
        main.run { ranOnCaller = true }

        assertFalse("the caller must not run overlay work on its own thread", ranOnCaller)
        assertEquals(1, queue.size)
        queue[0]()
        assertTrue("the posted block runs when the main thread drains it", ranOnCaller)
    }

    @Test
    fun workPostedFromABackgroundThreadRunsOnTheThreadThatDrainsIt() {
        val queue = LinkedBlockingQueue<() -> Unit>()
        val drained = CountDownLatch(1)
        val ranOn = arrayOfNulls<Thread>(1)
        val main = MainThread(
            onMain = { Thread.currentThread().name == "fake-main" },
            post = { block -> queue.put(block) }
        )
        val mainThread = Thread({
            val block = queue.take()
            block()
            drained.countDown()
        }, "fake-main")
        mainThread.start()

        val caller = Thread({
            main.run {
                ranOn[0] = Thread.currentThread()
            }
        }, "worker")
        caller.start()
        caller.join()

        assertTrue("the posted work was drained", drained.await(5, TimeUnit.SECONDS))
        assertEquals("fake-main", ranOn[0]?.name)
    }
}
