package neth.iecal.curbox.hardcoded

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.os.Process
import android.view.accessibility.AccessibilityEvent
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.ReelAppData

/**
 * One supported short-video app. [reel] is null for an app that is only an onboarding target and has
 * no reel detector yet (Reddit).
 *
 * [onboardingKey] is the name the onboarding target chips use, so the onboarding app limit can find
 * the package without a second list.
 *
 * [detection] documents, in order, which signals the detector uses. Resource ids come first, then
 * window or activity class, then geometry or behaviour. Visible labels are only ever a last resort
 * and only as a set of candidates, never a single English string.
 */
data class SupportedReelApp(
    val packageName: String,
    val displayName: String,
    val reel: ReelAppData? = null,
    val onboardingKey: String? = null,
    val detection: String = "",
    /** Localised app name resource. When null, [displayName] is the fallback. */
    val labelRes: Int? = null
) {
    /** The app name in the current app locale. */
    fun label(context: android.content.Context): String =
        labelRes?.let { context.getString(it) } ?: displayName
}

/**
 * Single source of truth for every app Horus knows how to recognise. Reel blocking, reel counting,
 * reel usage tracking, the Allowed apps picker, the onboarding target and the "target every installed
 * social app" defaults all read from [apps]. Add or change an app here and nowhere else.
 */
object SupportedReelApps {

    const val INSTAGRAM_PACKAGE = "com.instagram.android"
    const val INSTAGRAM_DM_REEL_MARKER = "\u001Fcurbox:instagram_dm_inbox:\u001F"

    const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    const val SNAPCHAT_PACKAGE = "com.snapchat.android"
    const val FACEBOOK_PACKAGE = "com.facebook.katana"
    const val FACEBOOK_LITE_PACKAGE = "com.facebook.lite"

    private fun isOnScreenFunction() = """
        fn isOnScreen(node) {
            if node == null or not node.visible { return false }
            return node.right > 0 and node.left < screen.width and
                node.bottom > 0 and node.top < screen.height
        }
    """.trimIndent()

    private fun instagramScript(packageName: String) = """
        ${isOnScreenFunction()}

        viewer = find(id="$packageName:id/clips_viewer_view_pager")
        controls = find(id="$packageName:id/clips_ufi_component")
        if not isOnScreen(viewer) or not isOnScreen(controls) { return null }

        dmReplyBar = find(id="$packageName:id/reply_bar_container_scroll_view")
        openedFromDmInbox = isOnScreen(dmReplyBar)

        comparator = ""
        caption = find(id="$packageName:id/clips_captions_component")
        author = find(id="$packageName:id/clips_author_username")
        if caption != null { comparator = comparator + caption.subtreeText(32, 20000) }
        if author != null { comparator = comparator + author.subtreeText(32, 20000) }
        if openedFromDmInbox {
            return "$INSTAGRAM_DM_REEL_MARKER" + comparator
        }
        return comparator
    """.trimIndent()

    private fun youtubeScript(packageName: String) = """
        ${isOnScreenFunction()}

        viewer = find(id="$packageName:id/reel_recycler")
        if not isOnScreen(viewer) { return null }

        comparator = find(id="$packageName:id/reel_player_page_content")
        if comparator == null { return "" }
        return comparator.subtreeText(32, 20000)
    """.trimIndent()

    private fun youtubeData(packageName: String) = ReelAppData(
        scriptSource = youtubeScript(packageName),
        comparisonResultCleanser = ::cleanYouTubeComparator,
        eventType = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
    )

    private fun instagramData(packageName: String) = ReelAppData(
        scriptSource = instagramScript(packageName)
    )

    private fun tiktokScript(packageName: String) = """
        ${isOnScreenFunction()}

        viewer = find(id="$packageName:id/view_pager_layout_wrapper")
        video = find(id="$packageName:id/long_press_layout")
        # TikTok reports the video node as hidden even while its full screen viewer is visible.
        if not isOnScreen(viewer) or video == null { return null }
        if viewer.w < screen.width * 0.9 or viewer.h < screen.height * 0.75 {
            return null
        }

        commentEditor = find(class="android.widget.EditText")
        if isOnScreen(commentEditor) and commentEditor.top > screen.height * 0.6 {
            return null
        }

        comparator = ""
        author = find(id="$packageName:id/title")
        if isOnScreen(author) {
            comparator = comparator + author.subtreeText(2, 1000)
        }

        sound = find(id="$packageName:id/p89")
        if isOnScreen(sound) {
            comparator = comparator + sound.subtreeText(4, 2000)
        }
        return comparator
    """.trimIndent()

    private fun tiktokData(packageName: String) = ReelAppData(
        scriptSource = tiktokScript(packageName),
        eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
    )

    /**
     * Facebook has no resource id we have confirmed, and its screens differ by version and country.
     * So the registry only keeps the one known label as a fast path that is allowed to raise
     * confidence. Recognition itself comes from the behaviour detector (ReelBehaviorEngine), which
     * does not depend on any label, id or language. This script is never the only signal.
     */
    private fun facebookScript() = """
        ${isOnScreenFunction()}

        legacy = find(desc="Reels tab details")
        if not isOnScreen(legacy) { return null }
        holder = legacy.parent()
        if holder == null { return "" }
        return holder.subtreeText(16, 4000)
    """.trimIndent()

    /**
     * Event types the behaviour detector needs: scrolls to see paging, content changes to see the
     * page content get replaced.
     */
    private val behaviourEvents = AccessibilityEvent.TYPE_VIEW_SCROLLED or
        AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED

    private fun facebookData() = ReelAppData(
        scriptSource = facebookScript(),
        eventType = behaviourEvents
    )

    val apps: List<SupportedReelApp> = listOf(
        SupportedReelApp(
            INSTAGRAM_PACKAGE, "Instagram", instagramData(INSTAGRAM_PACKAGE), "Instagram",
            "resource ids (clips_viewer_view_pager, clips_ufi_component)",
            labelRes = neth.iecal.curbox.R.string.instagram
        ),
        SupportedReelApp(
            "com.myinsta.android", "Instagram (MyInsta)", instagramData("com.myinsta.android"),
            detection = "resource ids, same as Instagram"
        ),
        SupportedReelApp(
            "com.instagram.android.clone", "Instagram (clone)",
            instagramData("com.instagram.android.clone"),
            detection = "resource ids templated from the clone package, not confirmed on a device"
        ),
        SupportedReelApp(
            "com.instagram.lite", "Instagram Lite",
            ReelAppData(
                scriptSource = """
                    ${isOnScreenFunction()}

                    reel = find(path="android.widget.FrameLayout[0]>androidx.recyclerview.widget.RecyclerView[0]>android.view.ViewGroup[0]>android.view.ViewGroup[0]")
                    if not isOnScreen(reel) or reel.h < screen.height * 0.8 { return null }

                    if event.fromIndex < 0 { return "" }
                    return "position:" + str(event.fromIndex)
                """.trimIndent(),
                eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
                deduplicateComparators = false,
                initialComparator = "position:0"
            ),
            detection = "view hierarchy path plus full height geometry"
        ),

        SupportedReelApp(
            "com.google.android.youtube", "YouTube", youtubeData("com.google.android.youtube"),
            "YouTube", "resource ids (reel_recycler, reel_player_page_content)",
            labelRes = neth.iecal.curbox.R.string.youtube
        ),
        SupportedReelApp(
            "app.revanced.android.youtube", "YouTube (ReVanced)",
            youtubeData("app.revanced.android.youtube"), detection = "resource ids, same as YouTube"
        ),
        SupportedReelApp(
            "app.rvx.android.youtube", "YouTube (ReVanced Extended)",
            youtubeData("app.rvx.android.youtube"),
            detection = "resource ids templated from the package, not confirmed on a device"
        ),
        SupportedReelApp(
            "app.morphe.android.youtube", "YouTube (Morphe)",
            youtubeData("app.morphe.android.youtube"), detection = "resource ids, same as YouTube"
        ),

        SupportedReelApp(
            FACEBOOK_PACKAGE, "Facebook", facebookData(), "Facebook",
            "behaviour (full screen pager, sustained vertical paging, content replaced) plus one known label as a fast path",
            labelRes = neth.iecal.curbox.R.string.facebook
        ),
        SupportedReelApp(
            FACEBOOK_LITE_PACKAGE, "Facebook Lite", facebookData(),
            labelRes = null,
            detection = "same behaviour detector as Facebook"
        ),

        SupportedReelApp(
            "com.snapchat.android", "Snapchat",
            ReelAppData(
                scriptSource = """
                    ${isOnScreenFunction()}

                    viewer = find(id="com.snapchat.android:id/spotlight_container")
                    if not isOnScreen(viewer) { return null }

                    comparator = find(id="com.snapchat.android:id/opera_viewer")
                    if comparator == null { return "" }
                    return comparator.subtreeText(32, 20000)
                """.trimIndent(),
                eventType = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ),
            detection = "resource ids (spotlight_container, opera_viewer)"
        ),

        SupportedReelApp(
            "com.zhiliaoapp.musically", "TikTok", tiktokData("com.zhiliaoapp.musically"), "TikTok",
            "resource ids plus full screen geometry",
            labelRes = neth.iecal.curbox.R.string.tiktok
        ),
        SupportedReelApp(
            "com.ss.android.ugc.trill", "TikTok (regional)", tiktokData("com.ss.android.ugc.trill"),
            detection = "resource ids templated from the package, not confirmed on a device"
        ),
        SupportedReelApp(
            "com.zhiliaoapp.musically.go", "TikTok Lite", tiktokData("com.zhiliaoapp.musically.go"),
            detection = "resource ids templated from the package, not confirmed on a device"
        ),

        SupportedReelApp(
            "com.reddit.frontpage", "Reddit", null, "Reddit",
            labelRes = neth.iecal.curbox.R.string.reddit
        )
    )

    /** Apps that have a reel detector, keyed by package. The only map the reel pipeline reads. */
    val reelData: Map<String, ReelAppData> =
        apps.mapNotNull { app -> app.reel?.let { app.packageName to it } }.toMap()

    /** Onboarding target chip name to package. */
    val onboardingPackages: Map<String, String> =
        apps.mapNotNull { app -> app.onboardingKey?.let { it to app.packageName } }.toMap()

    /** Packages shown in the Allowed apps picker. */
    val pickerPackages: List<String> get() = reelData.keys.sorted()

    /**
     * Supported social apps installed in any profile on this device.
     *
     * The plain package lookup only sees the profile Horus runs in, so an app that lives in a work
     * profile, Samsung Dual Messenger or a Secure Folder was invisible to the picker and to the
     * auto-target defaults. LauncherApps can see every profile, so both now read this instead and
     * cannot disagree about what is installed.
     */
    fun installedPackages(context: Context): List<String> {
        val result = apps.map { it.packageName }
            .filter { resolve(context, it).applicationInfo != null }
        lastInstalledSnapshot = result
        return result
    }

    /** Where a supported package was found, or why it was not found. */
    data class AppResolution(
        val packageName: String,
        val applicationInfo: ApplicationInfo?,
        /** Set when the package was found outside the profile Horus runs in. */
        val profileLabel: String? = null,
        /** Exception class name when the package could not be resolved at all. */
        val error: String? = null
    ) {
        val resolved: Boolean get() = applicationInfo != null
    }

    /**
     * Resolves a supported package in this profile first, then in every other profile through
     * LauncherApps. Never throws: an unresolved package comes back with [AppResolution.error] set, so
     * a caller can show it instead of dropping it silently.
     */
    fun resolve(context: Context, packageName: String): AppResolution {
        val packageManager = context.packageManager
        try {
            return AppResolution(packageName, packageManager.getApplicationInfo(packageName, 0))
        } catch (t: Exception) {
            val localError = t.javaClass.simpleName
            val launcherApps =
                context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
                    ?: return AppResolution(packageName, null, error = localError)
            return try {
                val mine = Process.myUserHandle()
                val otherProfileLabel = context.getString(R.string.app_in_other_profile)
                for (profile in launcherApps.profiles) {
                    val info = try {
                        launcherApps.getApplicationInfo(packageName, 0, profile)
                    } catch (_: Exception) {
                        null
                    }
                    if (info != null) {
                        return AppResolution(
                            packageName,
                            info,
                            profileLabel = if (profile == mine) null else otherProfileLabel
                        )
                    }
                }
                AppResolution(packageName, null, error = localError)
            } catch (t: Exception) {
                AppResolution(packageName, null, error = localError)
            }
        }
    }

    /** Most recent result of [installedPackages]. Lets pure code such as the change-delay comparator see it. */
    @Volatile
    var lastInstalledSnapshot: List<String> = emptyList()

    fun cleanYouTubeComparator(value: String): String {
        val compact = value.replace("\n", "")
        if (compact.contains("PostPostPostlike") || compact.length <= 15) return ""
        return compact.replace("Video Progress", "")
            .replace("Tap to watch live", "")
            .replace("Go to channel", "")
            .replace("soundVideo ProgressSearchMoreHomeHomeShortsShortsCreateSubscriptions", "")
            .replace("soundSearchMoreHomeHomeShortsShortsCreateSubscriptions", "")
    }
}
