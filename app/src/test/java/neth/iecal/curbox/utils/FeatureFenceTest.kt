package neth.iecal.curbox.utils

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The Nudges port hangs off the reel counter. These tests pin the isolation the port is allowed to
 * rely on: a Nudges failure is swallowed, and the reel count, the stored counter and the blocking
 * decision built on top of it keep working exactly as before.
 */
class FeatureFenceTest {

    private val logged = mutableListOf<String>()

    @Before
    fun setUp() {
        logged.clear()
        FeatureFence.logger = { name, _ -> logged.add(name) }
    }

    @After
    fun tearDown() {
        FeatureFence.logger = { _, _ -> }
    }

    @Test
    fun aFencedFailureIsSwallowedAndNamed() {
        val result = FeatureFence.fence("nudges.test") { throw IllegalStateException("boom") }

        assertNull(result)
        assertEquals(listOf("nudges.test"), logged)
    }

    @Test
    fun aFencedFailureSwallowsErrorsToo() {
        val result = FeatureFence.fence("nudges.test") { throw StackOverflowError("boom") }

        assertNull(result)
        assertEquals(listOf("nudges.test"), logged)
    }

    @Test
    fun aThrowingNudgesDoesNotStopTheReelCount() {
        val counted = mutableListOf<String>()
        val callback = reelCountedCallback(
            count = { counted.add(it) },
            nudge = { throw IllegalStateException("nudges blew up") },
        )

        callback("com.instagram.android")
        callback("com.facebook.katana")

        assertEquals(listOf("com.instagram.android", "com.facebook.katana"), counted)
        assertEquals(2, logged.size)
    }

    @Test
    fun aThrowingNudgesLeavesTheCounterAndTheBlockingDecisionIntact() {
        var reels = 0
        var blocked = false
        val limit = 3
        val callback = reelCountedCallback(
            count = {
                reels++
                // The decision the reel blocker makes from the count, unchanged by the port.
                blocked = reels >= limit
            },
            nudge = { throw RuntimeException("nudges blew up") },
        )

        repeat(limit) { callback("com.instagram.android") }

        assertEquals(limit, reels)
        assertTrue(blocked)
    }

    @Test
    fun aWorkingNudgesHookStillRuns() {
        var nudges = 0
        val callback = reelCountedCallback(
            count = { },
            nudge = { nudges++ },
        )

        callback("com.instagram.android")

        assertEquals(1, nudges)
        assertTrue(logged.isEmpty())
    }
}
