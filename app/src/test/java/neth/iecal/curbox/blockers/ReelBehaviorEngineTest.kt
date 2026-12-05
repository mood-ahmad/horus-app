package neth.iecal.curbox.blockers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReelBehaviorEngineTest {

    private fun obs(
        t: Long,
        words: String,
        scroll: Boolean = true,
        vertical: Boolean = true,
        fullScreen: Boolean = true,
        pager: Boolean = true,
        index: Int = -1
    ) = ReelBehaviorEngine.Observation(
        nowMs = t,
        isScrollEvent = scroll,
        isVertical = vertical,
        fullScreen = fullScreen,
        pagerVisible = pager,
        words = words.split(" ").filter { it.isNotBlank() }.toSet(),
        index = index
    )

    @Test
    fun confirmsAfterThreeDistinctPagesAndCountsEach() {
        val e = ReelBehaviorEngine()
        e.observe(obs(0, "alpha beta gamma delta", scroll = false))
        assertFalse(e.observe(obs(1000, "one two three four")).active)
        assertFalse(e.observe(obs(2000, "five six seven eight")).active)
        val third = e.observe(obs(3000, "nine ten eleven twelve"))
        assertTrue(third.active)
        assertTrue(third.justConfirmed)
        assertEquals("page:1:3", third.comparator)
        assertEquals(3, third.pagesBeforeConfirm)
        assertEquals("page:1:4", e.observe(obs(4000, "red green blue pink")).comparator)
    }

    @Test
    fun watchingOneLongReelThenSwipingStillCounts() {
        val e = ReelBehaviorEngine()
        e.observe(obs(0, "a b c d", scroll = false))
        assertFalse(e.observe(obs(120_000, "e f g h")).active)
        assertFalse(e.observe(obs(240_000, "i j k l")).active)
        assertTrue(e.observe(obs(360_000, "m n o p")).active)
    }

    @Test
    fun indexMoveWithoutAScrollCountsAsAPage() {
        val e = ReelBehaviorEngine()
        e.observe(obs(0, "", scroll = false, index = 0))
        assertFalse(e.observe(obs(1000, "", scroll = false, index = 1)).active)
        assertFalse(e.observe(obs(2000, "", scroll = false, index = 2)).active)
        assertTrue(e.observe(obs(3000, "", scroll = false, index = 3)).active)
    }

    @Test
    fun tokenIsUniqueAcrossSessionsSoDedupeCannotSwallowTheNextOne() {
        val e = ReelBehaviorEngine()
        e.observe(obs(0, "a b c d", scroll = false))
        e.observe(obs(1000, "e f g h")); e.observe(obs(2000, "i j k l"))
        val first = e.observe(obs(3000, "m n o p")).comparator
        e.observe(obs(4000, "m n o p", fullScreen = false))
        e.observe(obs(5000, "q r s t", scroll = false))
        e.observe(obs(6000, "u v w x")); e.observe(obs(7000, "y z aa bb"))
        val second = e.observe(obs(8000, "cc dd ee ff")).comparator
        assertTrue(first != null && second != null)
        assertTrue(first != second)
    }

    @Test
    fun oneFullScreenPhotoDoesNotTrip() {
        val e = ReelBehaviorEngine()
        e.observe(obs(0, "photo caption", scroll = false))
        assertNull(e.observe(obs(1000, "photo caption", scroll = false)).comparator)
        assertNull(e.observe(obs(2000, "photo caption")).comparator)
    }

    @Test
    fun sameContentScrollingDoesNotCountAsPages() {
        val e = ReelBehaviorEngine()
        e.observe(obs(0, "a b c d", scroll = false))
        repeat(6) { assertFalse(e.observe(obs(1000L * (it + 1), "a b c d")).active) }
    }

    @Test
    fun horizontalPagingIsIgnored() {
        val e = ReelBehaviorEngine()
        e.observe(obs(0, "a b c d", scroll = false))
        repeat(6) { i ->
            assertFalse(e.observe(obs(1000L * (i + 1), "w$i x$i y$i z$i", vertical = false)).active)
        }
    }

    @Test
    fun leavingFullScreenResets() {
        val e = ReelBehaviorEngine()
        e.observe(obs(0, "a b c d", scroll = false))
        e.observe(obs(1000, "e f g h")); e.observe(obs(2000, "i j k l")); e.observe(obs(3000, "m n o p"))
        assertTrue(e.isActive)
        assertFalse(e.observe(obs(4000, "m n o p", fullScreen = false)).active)
        assertFalse(e.isActive)
    }

    @Test
    fun learnedSignatureConfirmsOnFirstPage() {
        val e = ReelBehaviorEngine()
        e.learnedMatch = true
        e.observe(obs(0, "a b c d", scroll = false))
        assertTrue(e.observe(obs(1000, "e f g h")).active)
    }

    @Test
    fun pagesWithoutTextUseTheScrollIndex() {
        val e = ReelBehaviorEngine()
        e.observe(obs(0, "", scroll = false, index = 0))
        e.observe(obs(1000, "", index = 1)); e.observe(obs(2000, "", index = 2))
        assertTrue(e.observe(obs(3000, "", index = 3)).active)
    }

    @Test
    fun rapidEventsInsideOneSwipeCountOnce() {
        val e = ReelBehaviorEngine()
        e.observe(obs(0, "a b c d", scroll = false))
        e.observe(obs(1000, "e f g h"))
        e.observe(obs(1100, "i j k l")) // inside the 350 ms gap? no: 100 ms after, so ignored
        assertFalse(e.isActive)
        assertEquals(0.0, ReelBehaviorEngine.distance(setOf("a"), setOf("a")), 0.0)
    }
}
