package neth.iecal.curbox.blockers

import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.KeywordBlocker
import neth.iecal.curbox.data.models.KeywordGroup
import neth.iecal.curbox.data.models.upgradeLegacyAppGroupConfigs
import neth.iecal.curbox.data.models.upgradeLegacyKeywordGroupConfigs

/**
 * Where the website blocker gets the groups it enforces.
 *
 * Two places can hold websites: a keyword group, which is where they have always lived, and an
 * app group, which can now carry its own list next to its apps. Both are enforced. The keyword
 * side is returned exactly as it was before this existed, so nothing that blocks today stops
 * blocking, and the app-group side is added on top.
 */
data class WebsiteBlockingSources(
    /** True when anything at all should be enforced, from either side. */
    val isOn: Boolean,
    /** Keyword groups first, then app groups, each in their saved order. */
    val groups: List<KeywordGroup>,
)

fun websiteBlockingSources(
    keywordConfig: KeywordBlocker,
    appGroups: List<AppGroup>,
): WebsiteBlockingSources {
    val keywordGroups = keywordConfig.upgradeLegacyKeywordGroupConfigs()
    val fromKeywordSide = if (keywordConfig.isActive) {
        keywordGroups.keywordGroups.filter { it.isActive }
    } else {
        emptyList()
    }
    val fromAppSide = appGroups.upgradeLegacyAppGroupConfigs().asWebsiteGroups()

    return WebsiteBlockingSources(
        isOn = keywordConfig.isActive || fromAppSide.isNotEmpty(),
        groups = fromKeywordSide + fromAppSide,
    )
}

/**
 * An app group's websites, shaped like a keyword group so they are matched, scheduled and
 * limited by exactly the same code. The id is prefixed: an app group and a keyword group can
 * carry the same id, and the blocker keys its compiled patterns by id.
 */
internal fun List<AppGroup>.asWebsiteGroups(): List<KeywordGroup> =
    filter { it.isActive && it.selectedKeywords.isNotEmpty() }.map { group ->
        KeywordGroup(
            id = "appgroup:${group.id}",
            name = group.name,
            selectedKeywords = group.selectedKeywords,
            config = group.config,
            isActive = true,
            temporarilyDisabledUntilMs = group.temporarilyDisabledUntilMs,
            warningScreenConfig = group.warningScreenConfig,
        )
    }
