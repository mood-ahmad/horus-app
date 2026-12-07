package neth.iecal.curbox.data.models

/** The app group that blocks the two short-video apps no reel detector covers. */
const val SHORT_FORM_VIDEO_GROUP_ID = "horus-short-form-video"

/** TikTok and Likee: video-only apps, blocked whole rather than by detecting a reel inside a feed. */
val SHORT_FORM_VIDEO_PACKAGES = listOf("com.zhiliaoapp.musically", "video.like")

/**
 * A whole-app block for TikTok and Likee, built the same way the app-blocker screen builds a group
 * the user makes himself: an ordinary [AppGroup] in `settings.blockedAppGroups`, with a name, an
 * on/off switch, a schedule and a warning screen, all editable in that screen.
 *
 * Blocked on open, so opening either app shows the warning every time. The schedule is written as
 * the explicit all-day interval rather than an empty list: an empty list reads as "no hours", which
 * is the reading that made the reel schedule ambiguous in the first place.
 */
fun shortFormVideoGroup(name: String): AppGroup = AppGroup(
    id = SHORT_FORM_VIDEO_GROUP_ID,
    name = name,
    selectedPackages = SHORT_FORM_VIDEO_PACKAGES,
    config = AppGroupConfig(
        schedule = AppTimeConfig.allDay(),
        usage = AppUsageConfig(uniformLimit = 0)
    ),
    isActive = true,
    warningScreenConfig = AppBlockerWarningScreenConfig(isOnOpenConfig = true)
)

/**
 * The group list with the short-form block in it, and never a duplicate.
 *
 * If a group already holds either package, the other one is added to that group instead of a second
 * group appearing with the same apps in it. The list is otherwise untouched, so a group the user
 * made, renamed, switched off or reshaped is never rewritten.
 */
fun mergeShortFormVideoGroup(groups: List<AppGroup>, name: String): List<AppGroup> {
    val holdsEither = groups.any { group -> SHORT_FORM_VIDEO_PACKAGES.any { it in group.selectedPackages } }
    if (!holdsEither) return groups + shortFormVideoGroup(name)
    return groups.map { group ->
        val missing = SHORT_FORM_VIDEO_PACKAGES.filter { it !in group.selectedPackages }
        if (missing.isNotEmpty() && SHORT_FORM_VIDEO_PACKAGES.any { it in group.selectedPackages }) {
            group.copy(selectedPackages = group.selectedPackages + missing)
        } else {
            group
        }
    }
}
