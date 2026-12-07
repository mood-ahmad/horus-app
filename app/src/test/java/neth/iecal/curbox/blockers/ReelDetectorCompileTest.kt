package neth.iecal.curbox.blockers

import neth.iecal.curbox.blockers.uihider.script.Parser
import neth.iecal.curbox.blockers.uihider.script.ScriptError
import neth.iecal.curbox.hardcoded.ReelAppConfig
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every shipped reel detector has to parse, off the device.
 *
 * A script that does not compile is missing at runtime: its app returns null on every event, which
 * looks exactly like a detector that found nothing. Ten of the eleven apps answering nothing on a
 * phone is what sent us looking, so the build itself answers whether the scripts are the reason.
 * Every watched app is compiled here, including the watch-only ones the counter reads.
 */
class ReelDetectorCompileTest {

    @Test
    fun everyShippedReelScriptCompiles() {
        val failures = ArrayList<String>()
        for ((packageName, data) in ReelAppConfig.watchedData) {
            try {
                Parser.parse(data.scriptSource)
            } catch (error: ScriptError) {
                failures.add(packageName + ": " + (error.message ?: "parse error"))
            }
        }
        assertTrue(
            "these shipped detectors do not parse: " + failures.joinToString("; "),
            failures.isEmpty()
        )
    }
}
