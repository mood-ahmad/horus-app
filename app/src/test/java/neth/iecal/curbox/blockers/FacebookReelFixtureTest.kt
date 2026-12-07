package neth.iecal.curbox.blockers

import neth.iecal.curbox.blockers.uihider.script.Budget
import neth.iecal.curbox.blockers.uihider.script.Builtins
import neth.iecal.curbox.blockers.uihider.script.Interpreter
import neth.iecal.curbox.blockers.uihider.script.Parser
import neth.iecal.curbox.blockers.uihider.script.RuntimeApi
import neth.iecal.curbox.blockers.uihider.script.ScriptError
import neth.iecal.curbox.blockers.uihider.script.ScriptNode
import neth.iecal.curbox.blockers.uihider.script.Values
import neth.iecal.curbox.hardcoded.FacebookSignature
import neth.iecal.curbox.hardcoded.ReelAppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One node of a captured tree, standing in for an AccessibilityNodeInfo.
 *
 * The fixture is his own phone: the view tree the app captured at 10:32:06 on 2026-12-07 while a
 * reel was playing, Arabic UI and all, copied out of the device report byte for byte. That tree is
 * why this test exists: the detector before this one could not have fired on it in any language,
 * and 456 attempts said so in the report without saying why.
 *
 * What this does not prove: that Facebook still puts the shorts marker on screen in a build we have
 * not seen. It proves the detector reads the screen he actually has.
 */
internal class FakeNode(
    val className: String,
    val id: String?,
    val desc: String?,
    val text: String?,
    val visible: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    /** The dump's own " click" marker, written by ReelTreeSnapshot. */
    val clicked: Boolean = false,
    /** The dump's own " longclick" marker. */
    val longClicked: Boolean = false
) : ScriptNode {

    val children = ArrayList<FakeNode>()
    var parent: FakeNode? = null

    val w: Int get() = right - left
    val h: Int get() = bottom - top

    fun contains(other: FakeNode): Boolean =
        left <= other.left && top <= other.top && right >= other.right && bottom >= other.bottom

    override fun prop(name: String): Any? = when (name) {
        "id" -> id
        "text" -> text
        "desc" -> desc
        "class" -> className
        "x", "left" -> left.toDouble()
        "y", "top" -> top.toDouble()
        "right" -> right.toDouble()
        "bottom" -> bottom.toDouble()
        "w", "width" -> w.toDouble()
        "h", "height" -> h.toDouble()
        "cx" -> (left + right) / 2.0
        "cy" -> (top + bottom) / 2.0
        "childCount" -> children.size.toDouble()
        // The printed tree carries no collection info, so the app exposes no row index here.
        "rowIndex", "rowSpan", "columnIndex" -> null
        // The dump's marker when it has one, and the old class-name reading otherwise.
        "clickable" -> clicked || className.endsWith("Button")
        "longClickable" -> longClicked
        "scrollable" -> className.contains("Recycler") || className.contains("ViewPager")
        "checked", "selected", "focused" -> false
        "enabled" -> true
        "visible" -> visible
        "path" -> path()
        else -> throw ScriptError("unknown node property '$name'")
    }

    override fun call(name: String, args: List<Any?>, named: Map<String, Any?>): Any? = when (name) {
        "find" -> select(this, named).firstOrNull()
        "findAll" -> select(this, named)
        "child" -> children.getOrNull(Values.asInt(args.firstOrNull() ?: 0.0, 0))
        "children" -> children.toList()
        "parent" -> parent
        "subtreeText" -> subtreeText(
            Values.asInt(args.getOrNull(0) ?: 8.0, 0),
            Values.asInt(args.getOrNull(1) ?: 4000.0, 0)
        )
        else -> throw ScriptError("unknown node method '$name'")
    }

    private fun path(): String {
        val parts = ArrayList<String>()
        var cursor: FakeNode? = this
        while (cursor != null) {
            val current = cursor
            val cls = current.className.substringAfterLast('.')
            val before = current.parent?.children?.takeWhile { it !== current } ?: emptyList()
            parts.add("$cls[" + before.count { it.className == current.className } + "]")
            cursor = current.parent
        }
        return parts.asReversed().joinToString("/")
    }

    /** The same walk as the runtime: this node's text, then its description, then children. */
    fun subtreeText(maxDepth: Int, maxChars: Int): String {
        val out = StringBuilder()
        fun append(part: String?) {
            val trimmed = part?.trim().orEmpty()
            if (trimmed.isEmpty() || out.length >= maxChars) return
            if (out.isNotEmpty()) out.append('\n')
            val room = maxChars - out.length
            if (room > 0) out.append(trimmed, 0, minOf(trimmed.length, room))
        }
        fun visit(node: FakeNode, depth: Int) {
            if (depth > maxDepth || out.length >= maxChars) return
            for (child in node.children) {
                append(child.text)
                if (child.desc != child.text) append(child.desc)
                visit(child, depth + 1)
            }
        }
        append(text)
        if (desc != text) append(desc)
        visit(this, 1)
        return out.toString()
    }
}

/** The runtime's selector vocabulary, over the fixture instead of a live tree. */
internal fun select(start: FakeNode, named: Map<String, Any?>): List<FakeNode> {
    val checks: List<(FakeNode) -> Boolean> = named.map { (key, value) ->
        val s = Values.stringify(value)
        when (key) {
            "id" -> { n: FakeNode -> n.id == s }
            "text" -> { n: FakeNode -> n.text == s }
            "desc" -> { n: FakeNode -> n.desc == s }
            "class" -> { n: FakeNode -> n.className == s }
            "textContains" -> { n: FakeNode -> n.text?.contains(s, true) == true }
            "descContains" -> { n: FakeNode -> n.desc?.contains(s, true) == true }
            "clickable" -> { n: FakeNode -> n.prop("clickable") == Values.isTruthy(value) }
            "longClickable" -> { _: FakeNode -> false }
            "scrollable" -> { n: FakeNode -> n.prop("scrollable") == Values.isTruthy(value) }
            "selected", "checked" -> { _: FakeNode -> !Values.isTruthy(value) }
            else -> throw ScriptError("unknown selector '$key'")
        }
    }
    val out = ArrayList<FakeNode>()
    fun walk(node: FakeNode) {
        if (checks.all { it(node) }) out.add(node)
        node.children.forEach { walk(it) }
    }
    walk(start)
    return out
}

/** The script runtime's host bridge, with the fixture tree behind it. */
internal class FixtureApi(
    private val root: FakeNode,
    private val budget: Budget,
    private val packageName: String = "com.facebook.katana"
) : RuntimeApi {

    private val regexCache = java.util.concurrent.ConcurrentHashMap<String, Regex>()

    override fun provideGlobals(): Map<String, Any?> = mapOf(
        "app" to packageName,
        // The runner's own list, built-in words only: no signature file was ever fetched here.
        "fbLabels" to FacebookSignature.merge(FacebookSignature.BUILT_IN, emptyList()),
        // The phone the tree came from.
        "screen" to mapOf("width" to 1080.0, "height" to 2400.0),
        "event" to mapOf("type" to "content", "package" to "com.facebook.katana")
    )

    override fun callFunction(name: String, args: List<Any?>, named: Map<String, Any?>): Any? = when (name) {
        "root" -> root
        "find" -> select(root, named).firstOrNull()
        "findAll" -> select(root, named)
        "log" -> null
        else -> {
            val result = Builtins.tryCall(name, args, budget, regexCache)
            if (result === Builtins.UNKNOWN) throw ScriptError("unknown function '$name'")
            result
        }
    }
}

class FacebookReelFixtureTest {

    private val katana = "com.facebook.katana"

    private fun fixtureText(name: String = "facebook-katana-reel-20261207.txt"): String =
        javaClass.getResourceAsStream("/fixtures/$name")
            ?.bufferedReader(Charsets.UTF_8)
            ?.use { it.readText() }
            ?: throw AssertionError("the fixture $name is missing from the test resources")

    /**
     * Parses one printed line: `Class id=... [l,t][r,b] desc="..." text="..." hidden`.
     * The app prints `id=-` for a node with no id and `(name removed)` for an obfuscated one.
     */
    private fun parseLine(line: String): FakeNode? {
        val bounds = Regex("""\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""").find(line) ?: return null
        val className = line.substringBefore(' ')
        val id = Regex("""id=(\S+)""").find(line)?.groupValues?.get(1)?.takeIf { it != "-" }
        val desc = Regex("desc=\"([^\"]*)\"").find(line)?.groupValues?.get(1)
        val text = Regex("text=\"([^\"]*)\"").find(line)?.groupValues?.get(1)
        return FakeNode(
            className = className,
            id = id,
            desc = desc,
            text = text,
            visible = !line.endsWith(" hidden"),
            left = bounds.groupValues[1].toInt(),
            top = bounds.groupValues[2].toInt(),
            right = bounds.groupValues[3].toInt(),
            bottom = bounds.groupValues[4].toInt(),
            clicked = line.contains(" click"),
            longClicked = line.contains(" longclick")
        )
    }

    /**
     * Rebuilds the nesting from the bounds, the way a depth-first dump nests them: a node is a
     * child of the last node that contains it, and equal bounds mean the next line is a child of
     * the one above it.
     */
    private fun parseTree(text: String): FakeNode {
        val nodes = text.lineSequence().mapNotNull { parseLine(it) }.toList()
        require(nodes.isNotEmpty()) { "the fixture has no nodes" }
        val root = nodes.first()
        val stack = ArrayList<FakeNode>().apply { add(root) }
        for (node in nodes.drop(1)) {
            while (stack.size > 1 && !stack.last().contains(node)) stack.removeAt(stack.size - 1)
            stack.last().children.add(node)
            node.parent = stack.last()
            stack.add(node)
        }
        return root
    }

    private fun run(tree: FakeNode, lite: Boolean = false): String? {
        val budget = Budget()
        val packageName = if (lite) "com.facebook.lite" else katana
        val source = ReelAppConfig.reelData.getValue(packageName).scriptSource
        return Interpreter(FixtureApi(tree, budget, packageName), budget).run(Parser.parse(source)) as? String
    }

    @Test
    fun theShippedDetectorReadsHisPlayingReel() {
        val result = run(parseTree(fixtureText()))
        assertNotNull("the shipped Facebook detector did not recognise his own reel screen", result)
        val detection = reelDetectionFromScriptResult(result!!, comparisonResultCleanser = { it })
        val lines = detection.comparator.lines().filter { it.isNotBlank() }

        assertEquals(
            "the first line has to be the author: the counter dedupes by it",
            "ركشنات مصطفى",
            lines.first()
        )
        assertTrue(
            "the sound has to be part of the identity: it is what the app prints next to the author",
            detection.comparator.contains("المقطع الصوتي الأصلي")
        )
        assertTrue(
            "the page's own counts have to be in the identity, or two reels by one author collide",
            detection.comparator.contains("1,424 تفاعلًا")
        )
    }

    @Test
    fun theLabelledViewerAloneRecognisesHisReelWithoutTheShortsMarker() {
        // The same screen with the shorts marker gone. The labelled viewer is the first path now, so
        // the reel still has to be recognised: the marker was only ever the fallback signal, and a
        // Facebook build that drops it must not blind the counter.
        val withoutMarker = fixtureText().lineSequence()
            .filterNot { it.contains("FbShortsComposerAttachmentComponentSpec_STICKER") }
            .joinToString("\n")
        val result = run(parseTree(withoutMarker))
        assertNotNull("the labelled viewer path did not fire on his own reel screen", result)
        val detection = reelDetectionFromScriptResult(result!!, comparisonResultCleanser = { it })
        assertEquals(
            "the author has to stay the first line on the labelled path too",
            "ركشنات مصطفى",
            detection.comparator.lines().first { it.isNotBlank() }
        )
    }

    @Test
    fun aReelScreenWithNeitherTheLabelNorTheMarkerIsNotAReel() {
        // Both surface signals gone: no reel word on the viewer and no composer marker. Nothing may
        // be counted on that screen, because nothing on it says this is a reel.
        val bare = fixtureText().lineSequence()
            .filterNot { it.contains("FbShortsComposerAttachmentComponentSpec_STICKER") }
            .map { it.replace("desc=\"مقطع ريلز\"", "desc=\"مقطع فيديو\"") }
            .joinToString("\n")
        assertNull(run(parseTree(bare)))
    }

    @Test
    fun aFullBleedFeedVideoIsNotAReel() {
        // A feed video that fills the pager exactly the way a reel does, with the author and sound
        // line on it and the word "ريلز" in a chip, and no reel label on the viewer itself. This is
        // the false positive Scrolless shipped a fix for on 2026-12-06, and the reason proportions
        // are a gate here and not the decision.
        //
        // Constructed, not captured: no feed-video dump of his exists yet. It encodes the rule, it
        // does not prove what Facebook's feed looks like today.
        assertNull(run(parseTree(fixtureText("facebook-katana-feed-video-synthetic.txt"))))
    }

    @Test
    fun aLiteReelChainIsCounted() {
        // Derived from Scrolless's published FacebookLiteDetectionTest, not captured: list, page,
        // non-clickable player container, player filling it.
        val result = run(parseTree(fixtureText("facebook-lite-reel-scrolless-derived.txt")), lite = true)
        assertNotNull("the capture-backed Lite reel chain did not count a reel", result)
        assertTrue("the Lite path has to say so in its identity", result!!.startsWith("lite"))
    }

    @Test
    fun aLiteFeedVideoIsNotAReel() {
        // The same published test's feed case: the player sits in a clickable row at about half the
        // screen height, so nothing may be counted.
        assertNull(
            "a Lite feed video was counted as a reel",
            run(parseTree(fixtureText("facebook-lite-feed-scrolless-derived.txt")), lite = true)
        )
    }

    @Test
    fun aLiteFullBleedVideoInAClickableContainerIsNotAReel() {
        // The reel chain with one thing changed: the page container is clickable, which is the
        // separation the feed relies on. It must not count even though the player fills the page.
        val clickablePage = fixtureText("facebook-lite-reel-scrolless-derived.txt")
            .replace("ViewGroup [0,84][1080,2004]", "ViewGroup [0,84][1080,2004] click")
        assertNull(run(parseTree(clickablePage), lite = true))
    }

    @Test
    fun twoReelsByTheSameAuthorAreNotTheSameReel() {
        val first = reelDetectionFromScriptResult(run(parseTree(fixtureText()))!!, { it })
        // The next reel by the same author: same surface and author, different caption and counts.
        val next = fixtureText()
            .replace("1,424 تفاعلًا", "2,015 تفاعلًا")
            .replace("42 تعليقًا", "51 تعليقًا")
            .replace("4 مشاركات", "7 مشاركات")
        val second = reelDetectionFromScriptResult(run(parseTree(next))!!, { it })

        assertEquals(
            "both reels are by the same author, so the author line has to match",
            first.comparator.lines().first(),
            second.comparator.lines().first()
        )
        assertTrue(
            "two reels by the same author must not share an identity",
            first.comparator != second.comparator
        )
    }
}
