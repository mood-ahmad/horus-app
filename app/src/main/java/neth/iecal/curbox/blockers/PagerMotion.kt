package neth.iecal.curbox.blockers

import kotlin.math.abs

/**
 * A scroll only advances a vertical pager when it moved vertically.
 *
 * Taken from AwayDoomscrollin's InstagramReelsPagerMotion, whose comment is the whole argument: a
 * pager's reported range is the visible range, not evidence of a swipe. A horizontal scroll on the
 * same surface is a tab change, not a new video, and counting it is one of the ways the counter
 * moved when he had not watched anything.
 */
object PagerMotion {

    /** True when the movement is vertical, which is the only direction a reel pager advances in. */
    fun isVertical(deltaX: Int, deltaY: Int): Boolean = abs(deltaY) >= abs(deltaX)
}
