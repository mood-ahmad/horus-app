package neth.iecal.curbox.blockers

import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.KeywordBlocker
import neth.iecal.curbox.data.models.KeywordGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Websites can now live on an app group as well as on a keyword group. These tests pin the
 * additive promise: with no websites on any app group the blocker sees exactly what it saw
 * before, and an app group only ever adds to that.
 */
class WebsiteGroupSourcesTest {

    private fun keywordGroup(id: String, sites: List<String>, isActive: Boolean = true) =
        KeywordGroup(id = id, name = id, selectedKeywords = sites, isActive = isActive)

    private fun appGroup(id: String, sites: List<String>, isActive: Boolean = true) =
        AppGroup(id = id, name = id, selectedPackages = listOf("com.x"), selectedKeywords = sites, isActive = isActive)

    @Test
    fun withNoAppGroupWebsitesNothingChanges() {
        val keyword = KeywordBlocker(isActive = true, keywordGroups = listOf(keywordGroup("k1", listOf("x.com"))))

        val sources = websiteBlockingSources(keyword, listOf(appGroup("a1", emptyList())))

        assertTrue(sources.isOn)
        assertEquals(listOf("k1"), sources.groups.map { it.id })
    }

    @Test
    fun withNoAppGroupWebsitesAndTheSwitchOffNothingBlocks() {
        val keyword = KeywordBlocker(isActive = false, keywordGroups = listOf(keywordGroup("k1", listOf("x.com"))))

        val sources = websiteBlockingSources(keyword, listOf(appGroup("a1", emptyList())))

        assertFalse(sources.isOn)
        assertTrue(sources.groups.isEmpty())
    }

    @Test
    fun anAppGroupWebsiteBlocksEvenWithTheKeywordSwitchOff() {
        val keyword = KeywordBlocker(isActive = false)
        val sources = websiteBlockingSources(keyword, listOf(appGroup("a1", listOf("news.example"))))

        assertTrue(sources.isOn)
        assertEquals(listOf("appgroup:a1"), sources.groups.map { it.id })
        assertEquals(listOf("news.example"), sources.groups.single().selectedKeywords)
    }

    @Test
    fun bothSidesAreEnforcedTogether() {
        val keyword = KeywordBlocker(isActive = true, keywordGroups = listOf(keywordGroup("k1", listOf("x.com"))))
        val sources = websiteBlockingSources(keyword, listOf(appGroup("a1", listOf("y.com"))))

        assertEquals(listOf("k1", "appgroup:a1"), sources.groups.map { it.id })
    }

    @Test
    fun anInactiveOrEmptyAppGroupAddsNothing() {
        val keyword = KeywordBlocker(isActive = true, keywordGroups = listOf(keywordGroup("k1", listOf("x.com"))))
        val sources = websiteBlockingSources(
            keyword,
            listOf(appGroup("a1", listOf("y.com"), isActive = false), appGroup("a2", emptyList())),
        )

        assertEquals(listOf("k1"), sources.groups.map { it.id })
    }

    @Test
    fun idsCannotCollideWithAKeywordGroupOfTheSameName() {
        val keyword = KeywordBlocker(isActive = true, keywordGroups = listOf(keywordGroup("same", listOf("x.com"))))
        val sources = websiteBlockingSources(keyword, listOf(appGroup("same", listOf("y.com"))))

        assertEquals(2, sources.groups.size)
        assertEquals(sources.groups.size, sources.groups.map { it.id }.toSet().size)
    }
}
