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
 * Size was tried and it does not discriminate. Mohamad's own reel measures 0.833 of the screen tall
 * and 0.90 wide; a real Instagram home feed measures 0.842 tall and 1.00 wide, so the reel is the
 * shorter and the narrower of the two. What decides is structure: a player that fills the nearest
 * scrolling container above it, wrapped by a container that hugs its bounds, with no tappable wrapper
 * between the two. The fraction of that container survives only as a floor at 0.8, because the highest
 * non-reel we hold fills its list at 0.711 and the lowest reel at 0.848.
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
        longClick: Boolean = false,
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
        clicked = click,
        longClicked = longClick
    )

    private fun tree(vararg nodes: FakeNode): FakeNode {
        val root = node("android.widget.FrameLayout", 0, 0, width, height)
        for (child in nodes) {
            root.children.add(child)
            child.parent = root
        }
        return root
    }

    /** Parents each node to the one before it, so a tree reads top down like a dump. */
    private fun chain(vararg nodes: FakeNode): FakeNode {
        for (index in 1 until nodes.size) {
            nodes[index - 1].children.add(nodes[index])
            nodes[index].parent = nodes[index - 1]
        }
        return nodes.first()
    }

    private fun run(tree: FakeNode): String? {
        val budget = Budget()
        return Interpreter(
            FixtureApi(tree, budget, "com.example.unknown"),
            budget
        ).run(Parser.parse(ReelAppConfig.structuralScript())) as? String
    }

    @Test
    fun hisOwnReelCounts() {
        // The one real capture we own, his phone, Arabic UI, 1080x2400: one RecyclerView [51,93][1023,2091]
        // whose children are six at exactly the list's bounds, one at 0.865 and one at 0.162. The player
        // fills its nearest list at 0.848, and this is the reference case for the rule.
        val fixture = File("src/test/resources/fixtures/facebook-katana-reel-20261207.txt")
            .takeIf { it.isFile }
            ?: File("app/src/test/resources/fixtures/facebook-katana-reel-20261207.txt")
        assertTrue("his own reel capture is missing from the fixtures", fixture.isFile)
        val result = run(FixtureTree.parse(fixture.readText(Charsets.UTF_8)))
        assertNotNull("his own reel must count: it is the reference case", result)
    }

    @Test
    fun anItemThatFillsItsListIsAReel() {
        // The Lite Reels tab shape: list 2112, page 2112, player container 1920 hugging a player at
        // 1920. The player is 0.909 of its list.
        val player = node("android.widget.FrameLayout", 0, 0, width, 1920, id = "com.facebook.lite:id/video_view")
        val author = node("android.widget.TextView", 60, 1900, 900, 1960, desc = "some author")
        player.children.add(author)
        author.parent = player
        val pager = chain(
            node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2112),
            node("android.view.ViewGroup", 0, 0, width, 2112),
            node("android.view.ViewGroup", 0, 0, width, 1920),
            player
        )

        val result = run(tree(pager))
        assertNotNull("an item that fills its list, at 0.909, is a reel", result)
        assertTrue("the page's own words are the identity", result!!.contains("some author"))
    }

    @Test
    fun aFeedItemThatDoesNotFillItsListIsNotAReel() {
        // The Lite home feed: list 2000, tappable row 1416, video 1176, which is 0.588 of the list.
        val item = node("android.view.ViewGroup", 0, 0, width, 1416, click = true)
        val video = node("android.widget.FrameLayout", 0, 0, width, 1176, id = "com.facebook.lite:id/video_view")
        item.children.add(video)
        video.parent = item
        val pager = chain(
            node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2000),
            item
        )
        assertNull("a feed video at 0.588 of its list is not a reel", run(tree(pager)))
    }

    @Test
    fun aProfileVideoIsNotAReel() {
        // The Lite profile video: list 2000, item 600, 0.30 of the list and under the screen floor.
        val item = node("android.view.ViewGroup", 0, 0, width, 600)
        val video = node("android.widget.FrameLayout", 0, 0, width, 600, id = "com.facebook.lite:id/video_view")
        item.children.add(video)
        video.parent = item
        val pager = chain(
            node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2000),
            item
        )
        assertNull("a profile video is not a reel", run(tree(pager)))
    }

    @Test
    fun aTabPagerOverAFeedIsNotAReel() {
        // The Instagram home shape: a tab pager over a pass-through wrapper, then the feed list with a
        // gap binder at 0.085, a story tray at 0.209 and the post at 0.706. Nothing here is a player in
        // a container that hugs it.
        val post = node("android.widget.FrameLayout", 0, 588, width, 2000, click = true)
        val media = node("android.widget.FrameLayout", 0, 588, width, 2000, id = "media")
        post.children.add(media)
        media.parent = post
        val feed = node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2000)
        for (child in listOf(
            node("android.view.View", 0, 0, width, 170, id = "gap"),
            node("android.widget.LinearLayout", 0, 170, width, 588, id = "tray"),
            post
        )) {
            feed.children.add(child)
            child.parent = feed
        }
        val pager = chain(
            node("android.view.ViewPager", 0, 0, width, 2000),
            node("android.widget.FrameLayout", 0, 0, width, 2000),
            feed
        )
        assertNull("a home feed under a tab pager is not a reel", run(tree(pager)))
    }

    @Test
    fun aSingleVideoWithNoPagerIsNotAReel() {
        val root = node("android.widget.FrameLayout", 0, 0, width, height)
        val player = node("android.widget.FrameLayout", 0, 97, width, 2160, id = "player_view")
        root.children.add(player)
        player.parent = root
        assertNull("a video with no scrolling ancestor is a story or a single video", run(root))
    }

    @Test
    fun aStoryWithAReplyBarAndAProgressRowIsNotAReel() {
        // A story fills the pager, so the shape alone is not enough: the reply affordance and the
        // progress row at the top are what refuse it.
        val pager = chain(
            node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, height),
            node("android.view.ViewGroup", 0, 0, width, height),
            node("android.view.ViewGroup", 0, 0, width, height),
            node("android.widget.FrameLayout", 0, 0, width, height)
        )
        val reply = node("android.widget.EditText", 0, 2180, width, 2320, text = "Send message", click = true)
        val barOne = node("android.view.View", 0, 10, 300, 16)
        val barTwo = node("android.view.View", 320, 10, 620, 16)
        for (child in listOf(reply, barOne, barTwo)) {
            pager.children.add(child)
            child.parent = pager
        }
        assertNull("a story is a reply bar and a progress row", run(tree(pager)))
    }

    @Test
    fun aSharedReelWithAReplyBarOverItStillCounts() {
        // A reel opened from a direct message carries a reply bar over the video and no progress row.
        // It is a reel, so it must count: a reply bar alone is not a veto.
        val pager = chain(
            node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, height),
            node("android.view.ViewGroup", 0, 0, width, height),
            node("android.view.ViewGroup", 0, 0, width, height),
            node("android.widget.FrameLayout", 0, 0, width, height)
        )
        val caption = node("android.widget.TextView", 60, 1900, 900, 1960, desc = "a shared reel")
        val reply = node(
            "android.widget.AutoCompleteTextView", 60, 2180, 1020, 2300, text = "Send message", click = true
        )
        for (child in listOf(caption, reply)) {
            pager.children.add(child)
            child.parent = pager
        }
        val result = run(tree(pager))
        assertNotNull("a shared reel with a reply bar over it is still a reel", result)
    }

    @Test
    fun aDirectMessageWithAReplyBarBelowThePlayerIsNotAReel() {
        val pager = chain(
            node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2000),
            node("android.view.ViewGroup", 0, 0, width, 2000),
            node("android.view.ViewGroup", 0, 0, width, 1900),
            node("android.widget.FrameLayout", 0, 0, width, 1900)
        )
        val reply = node(
            "android.widget.EditText", 147, 2100, 652, 2216, text = "Enviar mensagem...", click = true
        )
        pager.children.add(reply)
        reply.parent = pager
        assertNull("a reply bar under the player is a direct message", run(tree(pager)))
    }

    @Test
    fun aReelWithItsCaptionSheetOpenStillCounts() {
        // The caption sheet is laid over the reel, not part of its page: the comment composer sits in a
        // sheet of its own beside the page, below the video. A reply-shaped bar there is not a direct
        // message and not a story, so the reel must still count while he is reading the comments.
        // Before the narrowing this shape was refused twice, once as a message and once as a story.
        val pager = chain(
            node("androidx.recyclerview.widget.RecyclerView", 0, 132, width, 2179),
            node("android.view.ViewGroup", 0, 132, width, 2179),
            node("android.view.ViewGroup", 0, 132, width, 2179),
            node("android.widget.FrameLayout", 0, 132, width, 2179)
        )
        val sheet = node("android.view.ViewGroup", 0, 1014, width, 2337)
        val composer = node(
            "android.widget.AutoCompleteTextView", 148, 2232, 833, 2327,
            text = "Rejoindre la conversation...", click = true
        )
        sheet.children.add(composer)
        composer.parent = sheet
        val result = run(tree(pager, sheet))
        assertNotNull("a reel with its caption sheet open is still a reel", result)
    }

    @Test
    fun aTappableContainerHuggingThePlayerIsCountedAndThatIsTheKnownRisk() {
        // The shape another project refuses because its player sits inside a tappable row, and we
        // cannot refuse it: in our own capture the player is itself tappable and carries a full-size
        // overlay child, so a rule that refused a tappable container would lose the one real reel we
        // hold. This test pins the decision and names it rather than leaving it implicit. If a capture
        // ever shows a reel whose player is not tappable, the refusal can be added back with evidence.
        val pager = chain(
            node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 1920),
            node("android.view.ViewGroup", 0, 0, width, 1920),
            node("android.view.ViewGroup", 0, 0, width, 1920, click = true),
            node("android.widget.FrameLayout", 0, 0, width, 1920, id = "com.facebook.lite:id/video_view")
        )
        assertNotNull(
            "a tappable container over a full-height player is counted: this is the known false positive",
            run(tree(pager))
        )
    }

    @Test
    fun theFractionUsesTheNearestListNotTheOutermost() {
        // A viewer inside a tab pager: the player is 1.000 of the list that scrolls it and 0.500 of
        // the pager above. Measured against the pager it would be refused, and that is the bug this
        // test holds shut.
        val pager = chain(
            node("android.view.ViewPager", 0, 0, width, height),
            node("android.widget.FrameLayout", 0, 0, width, 1200),
            node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 1200),
            node("android.view.ViewGroup", 0, 0, width, 1200),
            node("android.view.ViewGroup", 0, 0, width, 1200),
            node("android.widget.FrameLayout", 0, 0, width, 1200)
        )
        assertNotNull("the nearest list decides the fraction, not the outermost", run(tree(pager)))
    }

    @Test
    fun aLongClickableWrapperDoesNotRefuseAReel() {
        // The published Lite capture separates its reel from its feed cases exactly here: the reel
        // opened from the feed has a player container that is long-clickable only, while the feed rows
        // are clickable. Refusing on long-clickable would lose that reel, so this test holds the rule
        // to clickable only. It fails if anyone makes the wrapper condition read longClickable.
        val pager = chain(
            node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2232),
            node("android.view.ViewGroup", 0, 0, width, 2232),
            node("android.view.ViewGroup", 0, 0, width, 1920, longClick = true),
            node("android.widget.FrameLayout", 0, 0, width, 1920, id = "com.facebook.lite:id/video_view")
        )
        assertNotNull("a long-clickable wrapper is a reel opened from the feed, not a feed row", run(tree(pager)))
    }

    @Test
    fun aThumbnailIsNotAPlayer() {
        // The sanity floor: a small video in a tall list is not a viewer, however it is nested.
        val item = node("android.view.ViewGroup", 0, 0, width, 300)
        val thumb = node("android.widget.FrameLayout", 0, 0, width, 300, id = "thumb")
        item.children.add(thumb)
        thumb.parent = item
        val pager = chain(
            node("androidx.recyclerview.widget.RecyclerView", 0, 0, width, 2000),
            item
        )
        assertNull("a thumbnail is not a player", run(tree(pager)))
    }
}
