package neth.iecal.curbox.anti_stimulants

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reads the preset resource files directly, so every locale is checked without an emulator. */
class MindfulMessagePresetsTest {

    private val resDir = listOf(File("src/main/res"), File("app/src/main/res")).first { it.exists() }
    private val allowedTokens = setOf(
        "app_name", "app_usage_today", "app_usage_yesterday", "app_opens_today",
        "screentime_today", "screentime_yesterday", "mindful_apps_usage_today",
        "live_session_duration", "reel_count"
    )
    private val locales = listOf("", "-ar", "-de", "-es", "-it", "-ja", "-pt-rBR", "-ru", "-tr", "-vi", "-zh-rCN")

    private fun items(locale: String): List<String> {
        val text = File(resDir, "values$locale/strings_mindful_presets.xml").readText()
        val array = Regex("<string-array name=\"mindful_message_presets\">(.*?)</string-array>", RegexOption.DOT_MATCHES_ALL)
            .find(text)!!.groupValues[1]
        return Regex("<item>(.*?)</item>").findAll(array).map { it.groupValues[1] }.toList()
    }

    @Test
    fun sourceLocalesHaveAllHundredAndOthersAtLeastTheFirstTwelve() {
        assertEquals(100, items("").size)
        assertEquals(100, items("-ar").size)
        locales.drop(2).forEach { assertTrue(it, items(it).size >= 12) }
    }

    @Test
    fun englishPresetsHaveNoExclamationMarks() {
        items("").forEach { assertTrue(it, !it.contains("!")) }
    }

    @Test
    fun presetTokensAllResolve() {
        locales.forEach { locale ->
            items(locale).forEach { item ->
                Regex("\\{([^{}]+)\\}").findAll(item).forEach { m ->
                    assertTrue("$locale: ${m.value}", m.groupValues[1] in allowedTokens)
                }
            }
        }
    }

    @Test
    fun tokensMatchTheEnglishSourcePerPhrase() {
        val english = items("").map { Regex("\\{[^{}]+\\}").findAll(it).map { m -> m.value }.sorted().toList() }
        locales.drop(1).forEach { locale ->
            items(locale).forEachIndexed { i, item ->
                if (i >= english.size) return@forEachIndexed
                val tokens = Regex("\\{[^{}]+\\}").findAll(item).map { it.value }.sorted().toList()
                assertEquals("$locale #${i + 1}", english[i], tokens)
            }
        }
    }

    @Test
    fun localisedUnitsApplyToUsageAndSession() {
        val de = MindfulMessageUnits(
            hours = "%1\$d Std.", minutes = "%1\$d Min.", sessionMinSec = "%1\$d Min. %2\$d Sek.",
            sessionSec = "%1\$d Sek.", zeroUsage = "0 Min."
        )
        val values = MindfulMessageVariableValues(appName = "A", appUsageTodayMs = 0L, liveSessionMs = 65_000L)
        val out = MindfulMessageVariables.format(
            "{app_usage_today}|{live_session_duration}", values, emptyList(), emptyList(), de
        )
        assertEquals("0 Min.|1 Min. 5 Sek.", out)
    }
}
