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
 * A tree printed in this app's own dump format, rebuilt into a fixture tree.
 *
 * The format is one line per node, depth first: `Class id=... [l,t][r,b] desc="..." text="..."` and
 * the markers `click`, `longclick` and `hidden`. Lines starting with `#` are comments. Nesting is
 * rebuilt from the bounds, the way a dump prints it: a node is a child of the last node above it whose
 * bounds contain it, and equal bounds mean the next line is a child of the one above.
 */
internal object FixtureTree {

    private val bounds = Regex("""\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")
    private val idPattern = Regex("""id=(\S+)""")
    private val descPattern = Regex("""desc="([^"]*)"""")
    private val textPattern = Regex("""text="([^"]*)"""")

    fun parse(text: String): FakeNode {
        val nodes = text.lineSequence().mapNotNull { line(it) }.toList()
        require(nodes.isNotEmpty()) { "the tree has no nodes" }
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

    private fun line(line: String): FakeNode? {
        val found = bounds.find(line) ?: return null
        return FakeNode(
            className = line.substringBefore(' '),
            id = idPattern.find(line)?.groupValues?.get(1)?.takeIf { it != "-" },
            desc = descPattern.find(line)?.groupValues?.get(1),
            text = textPattern.find(line)?.groupValues?.get(1),
            visible = !line.endsWith(" hidden"),
            left = found.groupValues[1].toInt(),
            top = found.groupValues[2].toInt(),
            right = found.groupValues[3].toInt(),
            bottom = found.groupValues[4].toInt(),
            clicked = line.contains(" click"),
            longClicked = line.contains(" longclick")
        )
    }
}

/**
 * Every tree in the fixture directory, judged by the name it carries.
 *
 * A file named `...-reel.txt` must be counted by the shape rule and a file named `...-not-reel.txt`
 * must not be. Dropping a file in with the right name is the whole of registering it, which is what
 * makes a tree from another phone or another project usable without touching a test.
 *
 * Nothing here reads the app's name: the rule under test is the one that has no name in it. A tree
 * that disagrees with its own name is the useful one, and the failure message says which way.
 *
 * Every tree carries its provenance class in a `# CLASS:` line, and the pass is reported with it, so a
 * green suite says how much of it rests on a real capture of the app in question: REAL-OURS (a complete
 * capture we made), REAL-THIRD-PARTY (a complete capture from another project), DERIVED (another
 * project's measurements applied to a reference screen, ours written by hand) and CONVERTED-INCOMPLETE
 * (a real dump that lost an attribute the rule needs).
 */
private val CLASSES = listOf("REAL-OURS", "REAL-THIRD-PARTY", "DERIVED", "CONVERTED-INCOMPLETE")

class ReelTreeFixtureTest {

    @Test
    fun everyTreeInTheFixtureDirectoryAgreesWithItsName() {
        val directory = listOf(
            File("src/test/resources/fixtures"),
            File("app/src/test/resources/fixtures")
        ).firstOrNull { it.isDirectory }
        assertNotNull("the fixture directory was not found from ${File(".").absolutePath}", directory)

        val trees = directory!!.listFiles()
            ?.filter { it.isFile && (it.name.endsWith("-reel.txt") || it.name.endsWith("-not-reel.txt")) }
            ?.sortedBy { it.name }
            .orEmpty()
        assertTrue("no tree in the fixture directory carries a verdict in its name", trees.isNotEmpty())

        for (file in trees) {
            val tree = FixtureTree.parse(file.readText(Charsets.UTF_8))
            val result = run(tree)
            val namedAsReel = !file.name.endsWith("-not-reel.txt")
            val from = provenanceOf(file)
            println("[shape rule] ${file.name} ($from): " + if (result != null) "counted" else "refused")
            if (namedAsReel) {
                assertNotNull("${file.name} ($from) is named as a reel and the shape rule refused it", result)
            } else {
                assertNull("${file.name} ($from) is named as not a reel and the shape rule counted it: $result", result)
            }
        }
    }

    @Test
    fun everyTreeSaysWhereItCameFrom() {
        val directory = listOf(
            File("src/test/resources/fixtures"),
            File("app/src/test/resources/fixtures")
        ).firstOrNull { it.isDirectory }
        assertNotNull("the fixture directory was not found from ${File(".").absolutePath}", directory)

        val trees = directory!!.listFiles()?.filter { it.isFile && it.name.endsWith(".txt") }.orEmpty()
        assertTrue("no tree in the fixture directory", trees.isNotEmpty())
        for (file in trees) {
            val from = provenanceOf(file)
            assertTrue(
                "${file.name} does not say where it came from: put a '# CLASS: <one of $CLASSES>' line at the top",
                from in CLASSES
            )
        }
    }

    /** The `# CLASS:` line at the top of a fixture, or empty when it has none. */
    private fun provenanceOf(file: File): String {
        val line = file.useLines { lines ->
            lines.firstOrNull { it.startsWith("# CLASS:") }
        } ?: return ""
        return line.removePrefix("# CLASS:").trim()
    }

    private fun run(tree: FakeNode): String? {
        // The production budget is 40 ms so a rule cannot stall the accessibility thread. This run
        // is a unit test on a shared runner, where a 40 ms wall clock deadline fails a correct
        // script whenever the box is busy, so the fixture run gets its own budget instead.
        val budget = Budget(timeBudgetMs = 2_000L)
        return Interpreter(
            FixtureApi(tree, budget, "com.example.unknown"),
            budget
        ).run(Parser.parse(ReelAppConfig.structuralScript())) as? String
    }
}
