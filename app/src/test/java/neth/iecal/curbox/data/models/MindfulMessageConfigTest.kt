package neth.iecal.curbox.data.models

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MindfulMessageConfigTest {

    @Test
    fun legacyJsonUsesDefaultTextColor() {
        val config = Gson().fromJson(
            """{"bgColor":1193046,"textOpacity":75}""",
            MindfulMessageConfig::class.java
        )

        assertEquals(0xFFFFFF, config.textColor)
        assertEquals(0x123456, config.bgColor)
        assertEquals(75, config.textOpacity)
    }

    @Test
    fun newInstallUsesPresetsAndDefaults() {
        val config = MindfulMessageConfig()
        assertTrue(config.usesPresets())
        assertEquals(17f, config.textSize)
        assertEquals(37, config.bgOpacity)
        assertEquals(100, config.textOpacity)
    }

    @Test
    fun legacyDefaultTextCountsAsNotWrittenByUser() {
        assertTrue(MindfulMessageConfig(messages = MindfulMessageConfig.LEGACY_DEFAULT_MESSAGE).usesPresets())
    }

    @Test
    fun usersOwnMessageIsKept() {
        assertFalse(MindfulMessageConfig(messages = "Breathe.").usesPresets())
    }

    @Test
    fun savedChoicesSurviveOldJson() {
        val old = """{"isActive":true,"selectedApps":["a.b"],"messages":"mine","textSize":14.0,"positionY":0.05}"""
        val config = Gson().fromJson(old, MindfulMessageConfig::class.java)
        assertEquals(listOf("a.b"), config.effectiveSelectedApps { listOf("x") })
        assertEquals("mine", config.messages)
        assertEquals(14f, config.textSize)
        assertEquals(0.05f, config.positionY)
    }

    @Test
    fun emptySelectionFallsBackToInstalledAppsUnlessChosen() {
        assertEquals(listOf("x"), MindfulMessageConfig().effectiveSelectedApps { listOf("x") })
        val chosenNone = MindfulMessageConfig(selectedAppsChosen = true)
        assertEquals(emptyList<String>(), chosenNone.effectiveSelectedApps { listOf("x") })
    }
}
