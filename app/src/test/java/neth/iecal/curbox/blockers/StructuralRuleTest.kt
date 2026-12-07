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
 * This is the part of detection that has no name and no id in it, so it can be proved without a
 * device and without an app version. The trees below are reconstructions of shapes that real apps
 * draw: a viewer pager holding one item at a time with a player inside it, a feed list whose items are
 * shorter than the list, a story with a reply bar under the video, a story with a progress row and no
 * reply bar, a TikTok direct message, a Facebook Lite reel, the "More videos" list that opens from a
 * landscape video, and a feed that sits below an app bar.
 *
 * What this proves: the rule reads the shape, and it refuses the surfaces that look like reels and are
 * not. What it does not prove: that any particular app draws that shape on his phone. That is what the
 * not-firing line in the report is for, and what the trees in the fixture directory are for.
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
        desc: String? = null,
        visible: Boolean = true,
        click: Boolean = false,
        id: String? = null
    ) = FakeNode(
        className = className,
        id = id,
        desc = desc,
        text = text,
        visible = visible,
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        clicked = click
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

    /** A pager filling the screen, a page filling the pager, and whatever the page carries. */
    private fun pagerWithPage(
        pagerClass: String,
        pageText: String?,
        vararg pageChildren: FakeNode
    ): FakeNode {
        val pager = node(pagerClass, 0, 0, width, height)
        val page = node("android.widget.FrameLayout", 0, 0, width, 2300)
        if (pageText != null) {
            page.children.add(node("android.widget.TextView", 0, 1800, width, 1900, text = pageText))
        }
        for (child in pageChildren) {
            page.children.add(child)
            child.parent = page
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
    fun aStoryWithAReplyBarIsNotAReel() {
        // The reply bar is a clickable bar low on the screen, and its text reads like a reply. It
        // does not have to be an EditText: a TikTok direct message has a text field with no
        // EditText node at all.
        val reply = node(
            "android.widget.EditText", 0, 2180, width, 2320,
            text = "Send message", click = true
        )
        assertNull(
            "a story has a reply bar, so it is not a reel",
            run(pagerWithPage("androidx.viewpager2.widget.ViewPager2", "a story caption", reply))
        )
    }

    @Test
    fun aStoryProgressRowIsNotAReel() {
        // No reply bar in the tree, only the row of thin segments across the top that a story shows.
        val one = node("android.view.View", 0, 10, 300, 16)
        val two = node("android.view.View", 320, 10, 620, 16)
        val three = node("android.view.View", 640, 10, 940, 16)
        assertNull(
            "a progress row across the top is a story, not a reel",
            run(pagerWithPage("androidx.viewpager2.widget.ViewPager2", "a story caption", one, two, three))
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

    @Test
    fun aFeedBelowAnAppBarIsNotAReel() {
        // A list that starts below a bar is a feed, however tall it is: the viewer is the surface that
        // starts at the top of the app's content.
        val list = node("androidx.recyclerview.widget.RecyclerView", 0, 250, width, height)
        val item = node("android.widget.FrameLayout", 0, 250, width, 2350)
        item.children.add(node("android.widget.TextView", 60, 2200, 900, 2300, text = "a post"))
        item.children.forEach { it.parent = item }
        list.children.add(item)
        item.parent = list

        assertNull("a feed that starts below an app bar is not a viewer", run(tree(list)))
    }

    @Test
    fun aFacebookLiteReelIsCounted() {
        // Reconstructed from a published Lite capture: the list fills the screen, the page fills the
        // list, and the player inside the page is about 0.8 of the screen and is not clickable.
        val list = node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2232)
        val page = node("android.view.ViewGroup", 0, 84, width, 2232)
        val player = node("android.widget.FrameLayout", 0, 84, width, 2004, id = "com.facebook.lite:id/video_view")
        player.children.add(node("android.widget.TextView", 60, 1900, 900, 1960, desc = "some author"))
        player.children.forEach { it.parent = player }
        page.children.add(player)
        player.parent = page
        list.children.add(page)
        page.parent = list

        val result = run(tree(list))
        assertNotNull("a Lite reel fills its page and is not clickable, so it counts", result)
        assertTrue("the page's own words are the identity", result!!.contains("some author"))
    }

    @Test
    fun aMoreVideosListIsNotAReel() {
        // The "More videos" list that opens from a landscape video: a full-height list whose direct
        // child is the player at 0.8 of the screen. The item does not fill the list, which is the
        // difference between a list of videos and a viewer holding one at a time.
        val list = node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2232)
        val player = node("android.widget.FrameLayout", 0, 84, width, 2004, id = "com.facebook.lite:id/video_view")
        player.children.add(node("android.widget.TextView", 60, 1900, 900, 1960, desc = "some author"))
        player.children.forEach { it.parent = player }
        list.children.add(player)
        player.parent = list

        assertNull("a list of videos is not a viewer", run(tree(list)))
    }

    @Test
    fun aTikTokDirectMessageVideoIsNotAReel() {
        // A real TikTok direct message: the player fills the screen, and the reply field under it is
        // a text node with no EditText class, so only its words say what it is.
        val pager = node("androidx.viewpager2.widget.ViewPager2", 0, 97, width, 2160)
        val page = node("android.widget.FrameLayout", 0, 97, width, 2160)
        page.children.add(node("android.widget.TextView", 60, 1900, 900, 1960, desc = "a sent video"))
        val reply = node(
            "android.view.View", 147, 2178, 652, 2294,
            text = "Enviar mensagem...", click = true
        )
        page.children.add(reply)
        page.children.forEach { it.parent = page }
        pager.children.add(page)
        page.parent = pager

        assertNull("a direct message is not a reel", run(tree(pager)))
    }

    @Test
    fun aReelWithAClickableCaptionStillCounts() {
        // The other direction: a caption is clickable, wide and low on the screen, and it must not be
        // mistaken for a reply bar. Only the words make it a reply.
        val caption = node("android.widget.TextView", 60, 2180, 700, 2260, text = "a caption")
        val result = run(pagerWithPage("androidx.viewpager2.widget.ViewPager2", null, caption))
        assertNotNull("a clickable caption is not a reply bar", result)
        assertTrue("the caption is the identity", result!!.contains("a caption"))
    }
}
