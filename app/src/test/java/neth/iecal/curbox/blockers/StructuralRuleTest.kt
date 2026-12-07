package neth.iecal.curbox.blockers

import neth.iecal.curbox.blockers.uihider.script.Budget
import neth.iecal.curbox.blockers.uihider.script.Interpreter
import neth.iecal.curbox.blockers.uihider.script.Parser
import neth.iecal.curbox.hardcoded.ReelAppConfig
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shape rule on its own, against trees written here rather than captured from a phone.
 *
 * This is the part of detection that has no name in it, so it can be proved without his device and
 * without an app version: a fullscreen pager holding one item at a time is a reel surface, a list
 * whose items are shorter than the list is a timeline, and a surface with a reply field under the
 * video is a story. The trees below are what those three look like, at his screen's size.
 *
 * What this proves: the rule reads the shape and not a name, and it rejects the two surfaces that
 * look like reels and are not. What it does not prove: that any particular app draws that shape. That
 * is what the not-firing line in the report is for.
 */
class StructuralRuleTest {

    private val width = 1080
    private val height = 2400

    private fun node(
        className: String,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        text: String? = null,
        visible: Boolean = true
    ) = FakeNode(
        className = className,
        id = null,
        desc = null,
        text = text,
        visible = visible,
        left = left,
        top = top,
        right = right,
        bottom = bottom
    )

    private fun tree(vararg nodes: FakeNode): FakeNode {
        val root = node("android.widget.FrameLayout", 0, 0, width, height)
        for (child in nodes) {
            root.children.add(child)
            child.parent = root
        }
        return root
    }

    private fun run(tree: FakeNode): String? {
        val budget = Budget()
        return Interpreter(
            FixtureApi(tree, budget, "com.example.unknown"),
            budget
        ).run(Parser.parse(ReelAppConfig.structuralScript())) as? String
    }

    private fun pagerWithPage(pagerClass: String, pageText: String, withReplyField: Boolean = false): FakeNode {
        val pager = node(pagerClass, 0, 0, width, height)
        val page = node("android.widget.FrameLayout", 0, 0, width, 2300)
        page.children.add(node("android.widget.TextView", 0, 1800, width, 1900, text = pageText))
        if (withReplyField) {
            page.children.add(node("android.widget.EditText", 0, 2100, width, 2250, text = "Send message"))
        }
        page.children.forEach { it.parent = page }
        pager.children.add(page)
        page.parent = pager
        return tree(pager)
    }

    @Test
    fun aFullscreenPagerHoldingOneItemIsAReelSurface() {
        val result = run(pagerWithPage("androidx.viewpager2.widget.ViewPager2", "a caption"))
        assertNotNull("a fullscreen pager with one item filling it is a reel surface", result)
        assertTrue("the page's own words are the identity", result!!.contains("a caption"))
    }

    @Test
    fun theOlderPagerCountsToo() {
        assertNotNull(
            "the older pager is still a pager",
            run(pagerWithPage("androidx.viewpager.widget.ViewPager", "older pager caption"))
        )
    }

    @Test
    fun aTimelineDoesNotCount() {
        val list = node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, height)
        // A post with a header above it: shorter than the list that holds it, which is the whole
        // difference between a feed and a viewer.
        val post = node("android.widget.LinearLayout", 0, 300, width, 1500)
        post.children.add(node("android.widget.TextView", 0, 1300, width, 1400, text = "a post"))
        post.children.forEach { it.parent = post }
        list.children.add(post)
        post.parent = list

        assertNull("a timeline is not a reel surface", run(tree(list)))
    }

    @Test
    fun aStoryIsNotAReel() {
        assertNull(
            "a story has a reply field, so it is not a reel",
            run(pagerWithPage("androidx.viewpager2.widget.ViewPager2", "a story caption", withReplyField = true))
        )
    }

    @Test
    fun aPagerThatDoesNotFillTheScreenIsNotAReel() {
        // A video inside a page that keeps a header and a tab bar: a feed video, not a viewer.
        val pager = node("androidx.viewpager2.widget.ViewPager2", 0, 300, width, 1600)
        val page = node("android.widget.FrameLayout", 0, 300, width, 1550)
        page.children.add(node("android.widget.TextView", 0, 1200, width, 1300, text = "a feed video"))
        page.children.forEach { it.parent = page }
        pager.children.add(page)
        page.parent = pager

        assertNull("a pager that leaves the screen around it is not a reel viewer", run(tree(pager)))
    }
}
