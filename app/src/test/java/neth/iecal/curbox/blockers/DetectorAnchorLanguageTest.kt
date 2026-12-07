package neth.iecal.curbox.blockers

import neth.iecal.curbox.hardcoded.ReelAppConfig
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * No shipped detector may anchor on UI copy.
 *
 * He has been bitten by this twice. The YouTube detector first read the English description
 * "Go to channel", so on his Arabic phone every Short was the same Short. The Facebook detector
 * looked for English words and a video surface that is not in the accessibility tree, and 456
 * attempts returned nothing while the report said "text=0". Both are the same mistake: an anchor
 * that only exists in one language.
 *
 * So the rule is enforced here rather than remembered. Every string a detector hands to a
 * text-matching selector (text, textContains, desc, descContains) has to be structural:
 *
 *  - an id, a path, or a component spec name from the app's own code, which carry "_", ".", ":",
 *    "/" or "-" and are not copy, or
 *  - punctuation the app itself uses as a separator, such as the "·" between a Facebook reel's
 *    author and its sound.
 *
 * What fails: anything with a space, anything with letters outside ASCII (Arabic copy), and a bare
 * English word that reads like a label.
 *
 * The limit, stated plainly: this cannot catch an invented English word with no space and no
 * separator, such as "ReelsTabDetails". It catches the two shapes that have actually cost him a
 * night, and it stops the next person from quietly reintroducing either.
 */
class DetectorAnchorLanguageTest {

    /** Every literal handed to a text-matching selector, across every shipped detector. */
    private val anchor = Regex("(text|textContains|desc|descContains)\\s*=\\s*\"([^\"]*)\"")

    /** Words that read as UI copy rather than as an identifier. */
    private val uiCopy = setOf(
        "reel", "reels", "shorts", "short", "like", "likes", "comment", "comments",
        "follow", "following", "share", "shares", "save", "saved", "saves",
        "video", "videos", "watch", "play", "pause", "tap", "show", "hide",
        "audio", "sound", "channel", "profile", "home", "search", "next", "back",
        "close", "more", "original", "sticker", "send", "post"
    )

    private fun looksLikeUiCopy(literal: String): Boolean {
        if (literal.isEmpty()) return true
        if (literal.any { it.isWhitespace() }) return true
        // Letters outside ASCII are a translated string, which is exactly what broke YouTube.
        if (literal.any { it.code > 127 } && literal.any { it.isLetter() }) return true
        // An identifier or a spec name: it carries the app's own separator.
        if (literal.any { it in "_.:/-" }) return false
        val words = literal.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        return words.any { it in uiCopy }
    }

    @Test
    fun everyDetectorAnchorIsLanguageIndependent() {
        val offenders = ArrayList<String>()
        var scannedApps = 0
        for ((packageName, data) in ReelAppConfig.watchedData) {
            scannedApps++
            for (match in anchor.findAll(data.scriptSource)) {
                val selector = match.groupValues[1]
                val literal = match.groupValues[2]
                if (looksLikeUiCopy(literal)) {
                    offenders.add(packageName + ": " + selector + "=\"" + literal + "\"")
                }
            }
        }
        // A build where no detector anchors on copy at all scans nothing, and that is the goal, not a
        // failure: the Facebook script that used to anchor on English words is gone. What still has to
        // hold is that the scan looked at the shipped detectors, because an empty watched set would
        // make this test prove nothing.
        assertTrue(
            "no detector was scanned, so this test proves nothing",
            scannedApps > 0
        )
        assertTrue(
            "these detectors anchor on UI copy, which only matches in one language: " +
                offenders.joinToString("; "),
            offenders.isEmpty()
        )
    }

    @Test
    fun theRuleItselfRejectsTheTwoAnchorsThatCostHimANight() {
        // The YouTube one.
        assertTrue(looksLikeUiCopy("Go to channel"))
        // The Facebook one, in his own language.
        assertTrue(looksLikeUiCopy("مقطع ريلز"))
        assertTrue(looksLikeUiCopy("Reels"))
        // And it keeps what is structural.
        assertTrue(!looksLikeUiCopy("FbShortsComposerAttachmentComponentSpec_STICKER"))
        assertTrue(!looksLikeUiCopy("com.facebook.katana:id/reels_screen"))
        assertTrue(!looksLikeUiCopy("·"))
        assertTrue(!looksLikeUiCopy("position:"))
    }
}
