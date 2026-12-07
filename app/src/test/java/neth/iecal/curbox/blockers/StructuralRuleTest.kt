package neth.iecal.curbox.blockers

import neth.iecal.curbox.blockers.uihider.script.Budget
import neth.iecal.curbox.blockers.uihider.script.Interpreter
import neth.iecal.curbox.blockers.uihider.script.Parser
import neth.iecal.curbox.hardcoded.ReelAppConfig
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The shape rule on its own: the second attempt that reads a screen with no id and no word in it.
 *
 * The rule is the one the trees point at. A reel is a player under a scrolling pager whose items fill
 * it, one whole page at a time. Screen size separates nothing: Mohamad's own reel measures 0.833 of the
 * screen tall and 0.90 wide, and a real Instagram home feed measures 0.842 tall and 1.00 wide, so the
 * reel is the shorter and narrower of the two. What separates them is the fraction of the scrolling
 * container that the item fills: his reel fills its list at 1.000, the Instagram post fills its list at
 * 0.706, and a Lite feed video fills its list at 0.71.
 *
 * What this proves: the rule reads the shape, and it refuses the surfaces that look like reels and are
 * not. What it does not prove: that any app draws that shape on his phone, and nothing at all about the
 * apps whose trees carry no class attribute. That is what the fixture directory and the diagnostics are
 * for.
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

    private fun list(vararg items: FakeNode): FakeNode {
        val pager = node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2000)
        for (item in items) {
            pager.children.add(item)
            item.parent = pager
        }
        return tree(pager)
    }

    @Test
    fun hisOwnReelCounts() {
        // The one real capture we own, his phone, Arabic UI, 1080x2400: one RecyclerView [51,93][1023,2091]
        // whose children are six at exactly the list's bounds, one at 0.865 and one at 0.162. It fills
        // its list at 1.000, which is the reference case for this rule.
        val fixture = File("src/test/resources/fixtures/facebook-katana-reel-20261207.txt")
            .takeIf { it.isFile }
            ?: File("app/src/test/resources/fixtures/facebook-katana-reel-20261207.txt")
        assertTrue("his own reel capture is missing from the fixtures", fixture.isFile)
        val result = run(FixtureTree.parse(fixture.readText(Charsets.UTF_8)))
        assertNotNull("his own reel must count: it is the reference case", result)
    }

    @Test
    fun anItemThatFillsItsListIsAReel() {
        // The Lite Reels tab shape: list 2112, item 2112, player 1920 inside it, 0.909 of the list.
        val item = node("android.view.ViewGroup", 0, 0, width, 2112)
        val player = node("android.widget.FrameLayout", 0, 0, width, 1920, id = "com.facebook.lite:id/video_view")
        player.children.add(node("android.widget.TextView", 60, 1900, 900, 1960, desc = "some author"))
        player.children.forEach { it.parent = player }
        item.children.add(player)
        player.parent = item
        val pager = node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2112)
        pager.children.add(item)
        item.parent = pager

        val result = run(tree(pager))
        assertNotNull("an item that fills its list, at 0.909, is a reel", result)
        assertTrue("the page's own words are the identity", result!!.contains("some author"))
    }

    @Test
    fun aFeedItemThatDoesNotFillItsListIsNotAReel() {
        // The Lite home feed: list 1992, item 1416, 0.71 of the list.
        val item = node("android.view.ViewGroup", 0, 0, width, 1416, click = true)
        item.children.add(node("android.widget.FrameLayout", 0, 0, width, 1176, id = "com.facebook.lite:id/video_view"))
        item.children.forEach { it.parent = item }
        assertNull("a feed video at 0.71 of its list is not a reel", run(list(item)))
    }

    @Test
    fun aProfileVideoIsNotAReel() {
        // The Lite profile video: list 2088, item 600, 0.29 of the list.
        val item = node("android.view.ViewGroup", 0, 0, width, 600)
        item.children.add(node("android.widget.FrameLayout", 0, 0, width, 600, id = "com.facebook.lite:id/video_view"))
        item.children.forEach { it.parent = item }
        assertNull("a profile video is not a reel", run(list(item)))
    }

    @Test
    fun aTabPagerOverAFeedIsNotAReel() {
        // The Instagram home shape: a tab ViewPager whose child is a pass-through wrapper chain of
        // identical bounds, then a list whose first item is 0.085 of it, then a story tray at 0.209 and
        // the post at 0.706. Nothing here is a player under a pager.
        val tabPager = node("android.view.ViewPager", 0, 0, width, 2000)
        val navList = node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2000)
        val sticky = node("android.widget.FrameLayout", 0, 0, width, 2000)
        val feed = node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2000)
        feed.children.add(node("android.view.View", 0, 0, width, 170, id = "gap"))
        feed.children.add(node("android.widget.LinearLayout", 0, 170, width, 588, id = "tray"))
        val post = node("android.widget.FrameLayout", 0, 588, width, 2000, id = "post")
        post.children.add(node("android.widget.FrameLayout", 0, 588, width, 2000, id = "video_container"))
        post.children.forEach { it.parent = post }
        feed.children.add(post)
        feed.children.forEach { it.parent = feed }
        sticky.children.add(feed)
        feed.parent = sticky
        navList.children.add(sticky)
        sticky.parent = navList
        tabPager.children.add(navList)
        navList.parent = tabPager

        assertNull("a home feed under a tab pager is not a reel", run(tree(tabPager)))
    }

    @Test
    fun aSingleVideoWithNoPagerIsNotAReel() {
        val root = node("android.widget.FrameLayout", 0, 0, width, height)
        root.children.add(node("android.widget.FrameLayout", 0, 97, width, 2160, id = "player_view"))
        root.children.forEach { it.parent = root }
        assertNull("a video with no scrolling ancestor is a story or a single video", run(root))
    }

    @Test
    fun aStoryWithAReplyBarAndAProgressRowIsNotAReel() {
        val item = node("android.view.ViewGroup", 0, 0, width, height)
        val reply = node("android.widget.EditText", 0, 2180, width, 2320, text = "Send message", click = true)
        item.children.add(reply)
        item.children.add(node("android.view.View", 0, 10, 300, 16))
        item.children.add(node("android.view.View", 320, 10, 620, 16))
        item.children.forEach { it.parent = item }
        assertNull("a story is a reply bar and a progress row", run(list(item)))
    }

    @Test
    fun aSharedReelWithAReplyBarOverItStillCounts() {
        // A reel opened from a direct message carries a reply bar over the video and no progress row.
        // It is a reel, so it must count: a reply bar alone is not a veto.
        val item = node("android.view.ViewGroup", 0, 0, width, height)
        item.children.add(node("android.widget.TextView", 60, 1900, 900, 1960, desc = "a shared reel"))
        item.children.add(
            node("android.widget.AutoCompleteTextView", 60, 2180, 1020, 2300, text = "Send message", click = true)
        )
        item.children.forEach { it.parent = item }
        val result = run(list(item))
        assertNotNull("a shared reel with a reply bar over it is still a reel", result)
    }

    @Test
    fun aDirectMessageWithAReplyBarBelowThePlayerIsNotAReel() {
        val item = node("android.view.ViewGroup", 0, 0, width, 2000)
        val reply = node("android.widget.EditText", 147, 2100, 652, 2216, text = "Enviar mensagem...", click = true)
        item.children.add(reply)
        item.children.forEach { it.parent = item }
        assertNull("a reply bar under the player is a direct message", run(list(item)))
    }

    @Test
    fun aThumbnailIsNotAPlayer() {
        // The sanity floor: a list whose item is a small video in a tall list is not a viewer, however
        // the item is nested.
        val item = node("android.view.ViewGroup", 0, 0, width, 300)
        item.children.add(node("android.widget.FrameLayout", 0, 0, width, 300, id = "thumb"))
        item.children.forEach { it.parent = item }
        assertNull("a thumbnail is not a player", run(list(item)))
    }
}
