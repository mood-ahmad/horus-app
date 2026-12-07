package neth.iecal.curbox.hardcoded

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The signature list is the one thing the Facebook detector leans on, so what may enter it and what
 * happens when a signature file is missing, broken or hostile is decided here rather than hoped for.
 */
class FacebookSignatureTest {

    @Test
    fun theShippedWordsAreAlreadyInTheFormTheScriptCompares() {
        // The script lower-cases the screen's own word and compares it whole, so the shipped list
        // has to arrive in exactly that form or the built-in path would match nothing.
        assertEquals(
            FacebookSignature.BUILT_IN,
            FacebookSignature.merge(FacebookSignature.BUILT_IN, emptyList())
        )
    }

    @Test
    fun aSignatureFileCanOnlyAddToTheShippedWords() {
        val merged = FacebookSignature.merge(
            FacebookSignature.BUILT_IN,
            listOf("Reels", "مقاطع", "reel", "ريلز")
        )
        assertEquals(
            "shipped words first, new ones after, and no word twice",
            listOf("مقطع ريلز", "ريلز", "reels", "reel", "مقاطع"),
            merged
        )
    }

    @Test
    fun nothingInASignatureFileCanRemoveAShippedWord() {
        // Every shape of "the file replaces the list" is a no-op: only additions survive.
        val merged = FacebookSignature.merge(FacebookSignature.BUILT_IN, listOf("", "   ", "\n"))
        assertEquals(FacebookSignature.BUILT_IN, merged)
    }

    @Test
    fun aMissingOrBrokenAnswerReadsAsNoAnswer() {
        for (body in listOf(
            "",
            "not json",
            "{}",
            """{"labels": "reels"}""",
            """{"other": ["reels"]}""",
            """[{"labels": ["reels"]}]""",
            """{"labels": [1, true, null]}""",
            """{"labels": """
        )) {
            assertTrue(
                "this body had to read as no answer: $body",
                FacebookSignature.parse(body).isEmpty()
            )
        }
    }

    @Test
    fun oneEntryCannotPoseAsSeveral() {
        // A newline inside a label would let a single entry stand in for a whole list.
        assertTrue(FacebookSignature.parse("""{"labels": ["reels\nfeed"]}""").isEmpty())
        assertTrue(FacebookSignature.parse("""{"labels": ["reels\tfeed"]}""").isEmpty())
    }

    @Test
    fun theFileIsReadInTheShapeItIsWritten() {
        val parsed = FacebookSignature.parse("""{"labels": ["  مقطع ريلز ", "REELS", "ريلز", ""]}""")
        assertEquals(listOf("مقطع ريلز", "reels", "ريلز"), parsed)
    }

    @Test
    fun anOverlongAnswerOrAnOverlongWordIsIgnored() {
        val many = (1..100).joinToString(",") { "\"word$it\"" }
        assertEquals(40, FacebookSignature.parse("""{"labels": [$many]}""").size)
        assertTrue(FacebookSignature.parse("""{"labels": ["${"x".repeat(65)}"]}""").isEmpty())
        assertTrue(FacebookSignature.parse("x".repeat(9000)).isEmpty())
    }
}
