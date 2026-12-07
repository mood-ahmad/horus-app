package neth.iecal.curbox.hardcoded

import android.view.accessibility.AccessibilityEvent
import neth.iecal.curbox.data.models.ReelAppData

class ReelAppConfig {
    companion object {
        const val INSTAGRAM_PACKAGE = "com.instagram.android"
        const val INSTAGRAM_DM_REEL_MARKER = "\u001Fcurbox:instagram_dm_inbox:\u001F"

        /** Marks the script report line that carries the reel position, such as a recycler row. */
        const val REEL_POSITION_MARKER = "\u001Fcurbox:reel_position:\u001F"

        private fun isOnScreenFunction() = """
            fn isOnScreen(node) {
                if node == null or not node.visible { return false }
                return node.right > 0 and node.left < screen.width and
                    node.bottom > 0 and node.top < screen.height
            }
        """.trimIndent()

        private fun instagramScript(packageName: String) = """
            ${isOnScreenFunction()}

            # Hidden copies stay in the tree, such as the Reels tab under a reel opened from Explore.
            fn findOnScreen(viewId) {
                for node in findAll(id="$packageName:id/" + viewId) {
                    if isOnScreen(node) { return node }
                }
                return null
            }

            # Searching inside a reel page misses its children, so match window wide nodes by bounds.
            fn findInPage(page, viewId) {
                for node in findAll(id="$packageName:id/" + viewId) {
                    # Ad controls can overflow the page a little, so match by centre.
                    if isOnScreen(node) and node.cy >= page.top and node.cy <= page.bottom {
                        return node
                    }
                }
                return null
            }

            # The pager keeps its neighbours attached, so only the page that fills it is current.
            fn findFullPage(viewer) {
                for overlay in findAll(id="$packageName:id/clips_item_overlay_component") {
                    if overlay.visible and overlay.h >= viewer.h * 0.99 { return overlay }
                }
                return null
            }

            viewer = findOnScreen("clips_viewer_view_pager")
            if viewer == null { return null }

            prefix = ""
            if findOnScreen("reply_bar_container_scroll_view") != null { prefix = "$INSTAGRAM_DM_REEL_MARKER" }

            # A blank result keeps the reel screen active while a swipe is in progress.
            page = findFullPage(viewer)
            if page == null { return prefix }
            if findInPage(page, "clips_ufi_component") == null { return null }

            # The first line must stay the author because the counter dedupes by it.
            author = findInPage(page, "clips_author_username")
            if author == null or author.text == null { return prefix }
            comparator = author.text
            caption = findInPage(page, "clips_caption_component")
            if caption != null { comparator = comparator + "\n" + caption.subtreeText(4, 4000) }
            for countId in ["comment_count", "repost_count", "save_count"] {
                count = findInPage(page, countId)
                if count != null and count.text != null { comparator = comparator + "\n" + count.text }
            }

            # Each lookup is a separate read, so a swipe that started meanwhile can mix two reels.
            if findFullPage(viewer) == null { return prefix }
            return prefix + comparator
        """.trimIndent()

        private fun instagramData(packageName: String) = ReelAppData(
            scriptSource = instagramScript(packageName),
            // Seekbar updates keep content events flowing, so a dropped scroll event cannot hide a reel.
            eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            pagerClassName = "androidx.viewpager.widget.ViewPager"
        )

        private fun youtubeScript(packageName: String) = """
            ${isOnScreenFunction()}

            # The recycler keeps its neighbours attached while scrolling, so only the page that fills it is current.
            fn findFullPage(viewer) {
                for page in viewer.children() {
                    if page.visible and page.h >= viewer.h * 0.99 { return page }
                }
                return null
            }

            viewer = find(id="$packageName:id/reel_recycler")
            if not isOnScreen(viewer) { return null }

            page = findFullPage(viewer)
            if page == null { return "" }

            # The first line must stay the author because the counter dedupes by it.
            channel = page.find(descContains="Go to channel")
            author = "?"
            if channel != null and channel.desc != null { author = channel.desc }

            # Scroll events carry no item index, but YouTube stores the reel row on each page.
            row = page.rowIndex
            content = page.find(id="$packageName:id/reel_player_page_content")
            if content == null { content = page }
            text = content.subtreeText(32, 20000)
            if row == null { return author + "\n" + text }
            return "$REEL_POSITION_MARKER" + str(row) + "\n" + author + "\n" + text
        """.trimIndent()

        /**
         * Structural detector for a short-video feed: one item filling the screen inside a vertical
         * pager. A normal timeline, a chat list or a settings list shows several short rows instead,
         * so it fails the "first child fills the screen" check.
         *
         * [positiveIds] and [negativeIds] are view ids taken from the apps' published code. An id
         * that exists is more precise than any shape, so it is checked first. No id is required:
         * several of these surfaces are drawn in Compose, where view ids mostly do not exist, so a
         * screen with no matching id falls through to the structural check instead of being
         * reported as an ordinary screen.
         *
         * UNVERIFIED against the live apps: the structural part is written from the app's shape and
         * the ids come from published code, not from a captured node tree. Treat both as a best
         * guess until they are seen firing on a device.
         */
        private fun feedScript(
            packageName: String,
            idNamespace: String? = packageName,
            positiveIds: List<String> = emptyList(),
            negativeIds: List<String> = emptyList(),
            positiveNeedsFullScreen: Boolean = false,
            negativeFirst: Boolean = false
        ): String {
            val idPrefix = if (idNamespace == null) "" else "$idNamespace:id/"
            return """
            fn isOnScreen(node) {
                if node == null or not node.visible { return false }
                return node.right > 0 and node.left < screen.width and
                    node.bottom > 0 and node.top < screen.height
            }

            fn fillsScreen(node) {
                if node == null or not node.visible { return false }
                return node.w >= screen.width * 0.9 and node.h >= screen.height * 0.75
            }

            # An empty prefix means the app exposes a bare tag, such as a Compose test tag.
            fn onScreenId(viewId) {
                for node in findAll(id="$idPrefix" + viewId) {
                    if isOnScreen(node) { return node }
                }
                return null
            }

            ${idCheckLines(positiveIds, negativeIds, positiveNeedsFullScreen, negativeFirst)}

            feed = find(class="androidx.viewpager2.widget.ViewPager2")
            if feed == null { feed = find(class="androidx.recyclerview.widget.RecyclerView") }
            if not isOnScreen(feed) { return null }
            if feed.w < screen.width * 0.95 or feed.h < screen.height * 0.85 { return null }

            first = feed.child(0)
            if first == null or first.h < screen.height * 0.8 { return null }

            editor = find(class="android.widget.EditText")
            if editor != null and isOnScreen(editor) { return null }

            return feed.subtreeText(8, 4000)
        """.trimIndent()
        }

        /**
         * Builds the id checks that run before the structural rule. A positive id marks a
         * short-video surface, so it wins. A negative id means this screen is definitely not one,
         * so it stops the fallback too. With [positiveNeedsFullScreen] the positive id only counts
         * when it fills the screen, which is how a video in a timeline differs from a reel.
         */
        private fun idCheckLines(
            positiveIds: List<String>,
            negativeIds: List<String>,
            positiveNeedsFullScreen: Boolean,
            negativeFirst: Boolean
        ): String {
            val positives = positiveIds.joinToString("\n") { id ->
                if (positiveNeedsFullScreen) {
                    "candidate = onScreenId(\"$id\")\n" +
                        "if candidate != null {\n" +
                        "    if fillsScreen(candidate) { return candidate.subtreeText(16, 4000) }\n" +
                        "    return null\n" +
                        "}"
                } else {
                    "candidate = onScreenId(\"$id\")\n" +
                        "if candidate != null { return candidate.subtreeText(16, 4000) }"
                }
            }
            val negatives = negativeIds.joinToString("\n") { id ->
                "if onScreenId(\"$id\") != null { return null }"
            }
            val ordered = if (negativeFirst) listOf(negatives, positives) else listOf(positives, negatives)
            return ordered.filter { it.isNotEmpty() }.joinToString("\n\n")
        }

        /**
         * Facebook reels. The app's own label check runs first, because it is the most precise when
         * Facebook runs in English. A structural rule backs it up, so an Arabic UI still detects
         * reels without reading any label.
         *
         * The structural rule is from Mohamad's research: a full screen vertical pager whose first
         * page holds a video surface and a long-pressable action button. A gallery, a photo viewer,
         * a profile grid or an inline feed preview fails one of those checks.
         *
         * UNVERIFIED against the live app: it is written from the app's shape, not from a captured
         * node tree. Treat it as a best guess until it is seen firing on a device.
         */
        private fun facebookScript() = """
            ${isOnScreenFunction()}

            # The app's own label, which only exists while Facebook itself runs in English. The tab
            # bar carries the same label on every screen, so this needs a playing video surface too;
            # otherwise the home feed would read as a reel and count on its own text changes.
            reel = find(desc="Reels tab details")
            if isOnScreen(reel) {
                playing = false
                for node in findAll(class="android.view.SurfaceView") {
                    if isOnScreen(node) { playing = true }
                }
                if playing {
                    comparator = reel.parent()
                    if comparator == null { return "" }
                    return comparator.subtreeText(16, 4000)
                }
            }

            fn fillsScreen(node) {
                if node == null or not node.visible { return false }
                return node.w >= screen.width * 0.9 and node.h >= screen.height * 0.75
            }

            # Photo viewers, galleries and carousels also fill the screen, so they are vetoed.
            for label in ["photo viewer", "image viewer", "gallery", "carousel"] {
                if find(descContains=label) != null { return null }
                if find(textContains=label) != null { return null }
            }

            feed = find(class="androidx.recyclerview.widget.RecyclerView")
            if feed == null { feed = find(class="androidx.viewpager2.widget.ViewPager2") }
            if not fillsScreen(feed) { return null }

            # A normal timeline or a profile grid shows several short rows, not one full page.
            first = feed.child(0)
            if first == null or first.h < screen.height * 0.75 { return null }

            # A short video page holds a video surface; a photo page does not.
            surface = null
            for node in feed.findAll(class="android.view.SurfaceView") {
                if isOnScreen(node) { surface = node }
            }
            if surface == null { return null }

            # The reel's action rail answers a long press; a feed preview has none. Its node class
            # differs between app versions, so any long-pressable node inside the feed counts.
            action = null
            for node in feed.findAll(longClickable=true) {
                if isOnScreen(node) { action = node }
            }
            if action == null { return null }

            return feed.subtreeText(8, 4000)
        """.trimIndent()

        /**
         * Likee. These ids come from a uiautomator dump of a real video page (video.like, video
         * paused), not from published code: detail_full_root_rl is the full screen root of the open
         * video and detail_slide is the vertical pager between videos. Both are required, because
         * Likee keeps its home tab strip and bottom bar in the same window, so a single id would
         * over-block. long_video_bold_seek_bar corroborates a playing video but is not required,
         * since it can be missing before the video draws.
         *
         * The structural rule stays as the fallback, but it will not fire for Likee: the dump holds
         * no SurfaceView and no TextureView anywhere, and that rule requires one.
         */
        private fun likeeScript() = """
            fn isOnScreen(node) {
                if node == null or not node.visible { return false }
                return node.right > 0 and node.left < screen.width and
                    node.bottom > 0 and node.top < screen.height
            }

            fn onScreenId(viewId) {
                for node in findAll(id="video.like:id/" + viewId) {
                    if isOnScreen(node) { return node }
                }
                return null
            }

            root = onScreenId("detail_full_root_rl")
            pager = onScreenId("detail_slide")
            if root != null and pager != null {
                return root.subtreeText(8, 4000)
            }

            # Home chrome means Likee is on its own feed, a tab or the drawer, never inside a video.
            if onScreenId("main_page_home_tab_layout") != null { return null }
            if onScreenId("home_bottom_navigate") != null { return null }

            # Fallback for a build that draws the video page without these ids. Expected not to
            # match on Likee today, since it exposes no video surface to anchor to.
            feed = find(class="androidx.viewpager.widget.ViewPager")
            if not isOnScreen(feed) { return null }
            if feed.w < screen.width * 0.95 or feed.h < screen.height * 0.85 { return null }
            first = feed.child(0)
            if first == null or first.h < screen.height * 0.8 { return null }
            return feed.subtreeText(8, 4000)
        """.trimIndent()

        val reelData: Map<String, ReelAppData> = mapOf(
            INSTAGRAM_PACKAGE to instagramData(INSTAGRAM_PACKAGE),
            "com.myinsta.android" to instagramData("com.myinsta.android"),

            "com.instagram.lite" to ReelAppData(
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

            "com.google.android.youtube" to ReelAppData(
                scriptSource = youtubeScript("com.google.android.youtube"),
                comparisonResultCleanser = ::cleanYouTubeComparator,
                eventType = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                    AccessibilityEvent.TYPE_VIEW_SCROLLED,
                positionMarker = REEL_POSITION_MARKER
            ),
            "app.revanced.android.youtube" to ReelAppData(
                scriptSource = youtubeScript("app.revanced.android.youtube"),
                comparisonResultCleanser = ::cleanYouTubeComparator,
                eventType = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                    AccessibilityEvent.TYPE_VIEW_SCROLLED,
                positionMarker = REEL_POSITION_MARKER
            ),
            "app.morphe.android.youtube" to ReelAppData(
                scriptSource = youtubeScript("app.morphe.android.youtube"),
                comparisonResultCleanser = ::cleanYouTubeComparator,
                eventType = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                    AccessibilityEvent.TYPE_VIEW_SCROLLED,
                positionMarker = REEL_POSITION_MARKER
            ),

            "com.facebook.katana" to ReelAppData(
                scriptSource = facebookScript(),
                eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ),

            "com.snapchat.android" to ReelAppData(
                scriptSource = """
                    ${isOnScreenFunction()}

                    viewer = find(id="com.snapchat.android:id/spotlight_container")
                    if not isOnScreen(viewer) { return null }

                    comparator = find(id="com.snapchat.android:id/opera_viewer")
                    if comparator == null { return "" }
                    return comparator.subtreeText(32, 20000)
                """.trimIndent(),
                eventType = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            ),

            "com.zhiliaoapp.musically" to ReelAppData(
                scriptSource = """
                    ${isOnScreenFunction()}

                    viewer = find(id="com.zhiliaoapp.musically:id/view_pager_layout_wrapper")
                    video = find(id="com.zhiliaoapp.musically:id/long_press_layout")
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
                    author = find(id="com.zhiliaoapp.musically:id/title")
                    if isOnScreen(author) {
                        comparator = comparator + author.subtreeText(2, 1000)
                    }

                    sound = find(id="com.zhiliaoapp.musically:id/p89")
                    if isOnScreen(sound) {
                        comparator = comparator + sound.subtreeText(4, 2000)
                    }
                    return comparator
                """.trimIndent(),
                eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ),
            // Short-form video apps added on Mohamad's request. Kwai, Reddit and Likee use ids from
            // shipped code or a phone capture; the rest are structural. None of these has been seen
            // firing on a device yet.
            // Kwai publishes its feed pager in a separate resource namespace. Kwai's own home feed
            // check also wants the selected bottom tab, but the pager is the part that matters here.
            "com.kwai.video" to ReelAppData(
                scriptSource = feedScript(
                    "com.kwai.video",
                    idNamespace = "com.kwai.video.basis",
                    positiveIds = listOf("slide_play_view_pager")
                ),
                eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ),
            "video.like" to ReelAppData(
                scriptSource = likeeScript(),
                eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ),
            // Real ids from Facebook Lite's shipped code. video_view is deliberately not used: it
            // covers ordinary feed video too, which is why the first attempt over-blocked.
            // Facebook Lite obfuscates its ids, so this is an inverse rule: a reel is the only place
            // where video_view appears without the four inline playback controls. The control ids are
            // checked first, which is what keeps an ordinary feed video from being counted.
            "com.facebook.lite" to ReelAppData(
                scriptSource = feedScript(
                    "com.facebook.lite",
                    positiveIds = listOf(
                        "video_view",
                        "reels_screen",
                        "reels_player",
                        "video_player_reels",
                        "watch_screen"
                    ),
                    negativeIds = listOf(
                        "video_player_controls",
                        "inline_progress_bar_layout",
                        "video_play_icon",
                        "inline_progress_bar",
                        "feed_list",
                        "composer"
                    ),
                    negativeFirst = true
                ),
                eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ),
            // X has no short-video id. tweet_auto_playable_content_parent is on every single video,
            // so it only counts together with the full screen gate, and there is no structural
            // fallback for X: a timeline video must never be read as a short-video feed.
            // X is Compose now, and its only surviving signal is a bare tag under android:id/content,
            // so the id is matched without a package prefix. The structural rule still runs for the
            // View based builds, where a timeline row cannot pass the full screen checks anyway.
            "com.twitter.android" to ReelAppData(
                scriptSource = feedScript(
                    "com.twitter.android",
                    idNamespace = null,
                    positiveIds = listOf("VideoTab")
                ),
                eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ),
            // Reddit's watch feed is its own fragment, so watch_feed_fragment is the strongest of the
            // three ids that shipped code carries for it.
            "com.reddit.frontpage" to ReelAppData(
                scriptSource = feedScript(
                    "com.reddit.frontpage",
                    positiveIds = listOf(
                        "watch_feed_fragment",
                        "video_feed_container",
                        "video_player_container"
                    )
                ),
                eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ),
            // Pinterest has no public reels id, so this stays structural, with the Pin closeup
            // action bar as a veto so a photo closeup is never counted as a reel.
            "com.pinterest" to ReelAppData(
                scriptSource = feedScript(
                    "com.pinterest",
                    negativeIds = listOf("pin_closeup_action_button_module")
                ),
                eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ),
            // LinkedIn's vertical video viewer, from its shipped code. The negatives are the feed,
            // the composer and the notifications tab, none of which is a short-video surface.
            "com.linkedin.android" to ReelAppData(
                scriptSource = feedScript(
                    "com.linkedin.android",
                    positiveIds = listOf("media_viewer_social_actions_vertical_presenter"),
                    negativeIds = listOf(
                        "feed_item_update_card",
                        "sdui_compose_view",
                        "tab_notifications"
                    )
                ),
                eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ),
        )

        private fun cleanYouTubeComparator(value: String): String {
            val compact = value.replace("\n", "")
            if (compact.contains("PostPostPostlike") || compact.length <= 15) return ""
            return compact.replace("Video Progress", "")
                .replace("Tap to watch live", "")
                .replace("Go to channel", "")
                .replace("soundVideo ProgressSearchMoreHomeHomeShortsShortsCreateSubscriptions", "")
                .replace("soundSearchMoreHomeHomeShortsShortsCreateSubscriptions", "")
        }
    }
}
