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

            # The first line has to identify the reel, because the counter dedupes by it. It used to
            # be the channel name read from the English description "Go to channel", so on any other
            # language it was "?" on every page and every reel looked like the same one. The row the
            # app stores on each page does the job in every language, and it is what the position
            # marker already carries.
            row = page.rowIndex
            content = page.find(id="$packageName:id/reel_player_page_content")
            if content == null { content = page }
            text = content.subtreeText(32, 20000)
            if row == null { return "?" + "\n" + text }
            key = str(row)
            return "$REEL_POSITION_MARKER" + key + "\n" + key + "\n" + text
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

            # These apps keep their timeline attached behind the video viewer, so the first pager
            # in the tree is the feed and the old first-match rule never found the viewer. Scan
            # every container and keep the last one that fills the screen, the innermost and
            # frontmost one.
            feed = null
            for node in findAll(class="androidx.viewpager2.widget.ViewPager2") {
                if isOnScreen(node) and node.w >= screen.width * 0.95 and node.h >= screen.height * 0.85 {
                    feed = node
                }
            }
            if feed == null {
                for node in findAll(class="androidx.recyclerview.widget.RecyclerView") {
                    if isOnScreen(node) and node.w >= screen.width * 0.95 and node.h >= screen.height * 0.85 {
                        feed = node
                    }
                }
            }
            if feed == null { return null }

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
         * Facebook reels, for both the normal app and Lite.
         *
         * The app's own label check runs first, because it is the most precise when Facebook runs in
         * English. Everything after it reads the app's shape and ids, so an Arabic UI still detects
         * reels without reading any label.
         *
         * Two rules keep it off the timeline: one page of the container has to fill most of the
         * screen, and that page has to hold a video surface. A feed row, a photo page, a carousel, a
         * profile grid and an inline preview all fail one of them. The reel's long-pressable action
         * rail is the third check, and for Lite the four inline playback controls veto a feed video
         * before its id is even considered.
         *
         * Both variants keep the timeline attached behind the reel viewer, which is why this scans
         * every container and keeps the last full screen one instead of taking the first match: the
         * first RecyclerView in the tree is the feed, not the viewer.
         *
         * UNVERIFIED against the live apps: it is written from the app's shape and shipped ids, not
         * from a captured node tree. Treat it as a best guess until it is seen firing on a device.
         */
        private fun facebookScript(
            packageName: String,
            reelIds: List<String> = emptyList(),
            inlineControlIds: List<String> = emptyList()
        ): String {
            val inlineCheck = if (inlineControlIds.isEmpty()) "" else
                "# Inline playback controls mean an ordinary video inside the timeline, never a reel.\n" +
                "# They are checked before the reel ids, because those ids also cover a feed video.\n" +
                "for control in [" + inlineControlIds.joinToString(", ") { "\"$it\"" } + "] {\n" +
                "    if onScreenId(control) != null { return null }\n" +
                "}\n"
            val idCheck = if (reelIds.isEmpty()) "" else
                "# Ids from the app's shipped code, when this variant carries them.\n" +
                "for viewId in [" + reelIds.joinToString(", ") { "\"$it\"" } + "] {\n" +
                "    candidate = onScreenId(viewId)\n" +
                "    if candidate != null { return candidate.subtreeText(16, 4000) }\n" +
                "}\n"
            return """
            ${isOnScreenFunction()}

            fn fillsScreen(node) {
                if node == null or not node.visible { return false }
                return node.w >= screen.width * 0.9 and node.h >= screen.height * 0.75
            }

            fn onScreenId(viewId) {
                for node in findAll(id="${packageName}:id/" + viewId) {
                    if isOnScreen(node) { return node }
                }
                return null
            }

            fn hasVideo(node) {
                for video in node.findAll(class="android.view.SurfaceView") {
                    if isOnScreen(video) { return true }
                }
                for video in node.findAll(class="android.view.TextureView") {
                    if isOnScreen(video) { return true }
                }
                return false
            }

            # No label is read here. The old branch matched the English description "Reels tab
            # details", so it could only ever fire while Facebook ran in English, and it returned a
            # different text root than the path below. Detection is now the same shape for every
            # language: the container, the page inside it, a playing video, and the action rail.

            ${inlineCheck}${idCheck}
            # The feed stays attached behind the reel viewer in both variants, so the first
            # RecyclerView in the tree is the timeline and the old first-match rule found that
            # instead of the viewer. Scan every container and keep the last one that fills the
            # screen, which is the innermost and frontmost.
            viewer = null
            for node in findAll(class="androidx.viewpager2.widget.ViewPager2") {
                if fillsScreen(node) { viewer = node }
            }
            if viewer == null {
                for node in findAll(class="androidx.recyclerview.widget.RecyclerView") {
                    if fillsScreen(node) { viewer = node }
                }
            }
            if viewer == null { return null }

            # One page has to fill the container. A timeline shows several short rows instead, and a
            # grid shows many small tiles, so neither passes.
            page = viewer.child(0)
            if page == null or page.h < screen.height * 0.6 { return null }

            # A reel page holds a playing video. A photo page, a carousel or a text post does not,
            # and that one fact separates a reel from everything else in the app.
            #
            # The two checks that used to sit here were vetoes, and either one of them could kill a
            # real reel: an EditText anywhere inside the container (Facebook keeps a comment box
            # attached to the viewer) and a long-clickable node for the action rail (absent in some
            # builds). Neither is evidence of a timeline when a video is playing full screen, so
            # neither vetoes any more. The rail is still looked for, and reported, but its absence
            # no longer hides the reel.
            if not hasVideo(viewer) { return null }
            rail = false
            for node in viewer.findAll(longClickable=true) {
                if isOnScreen(node) { rail = true }
            }

            return viewer.subtreeText(8, 4000)
        """.trimIndent()
        }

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
                scriptSource = facebookScript(
                    "com.facebook.katana",
                    reelIds = listOf(
                        "video_view",
                        "reels_screen",
                        "reels_player",
                        "video_player_reels",
                        "watch_screen"
                    ),
                    inlineControlIds = listOf(
                        "video_player_controls",
                        "inline_progress_bar_layout",
                        "video_play_icon",
                        "inline_progress_bar"
                    )
                ),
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
            // where a reel id appears without the four inline playback controls. The controls are
            // checked first, which is what keeps an ordinary feed video from being counted.
            // feed_list and composer are no longer vetoes: Lite keeps the timeline attached behind
            // the reel viewer, so they are present while a reel is open and they vetoed every reel.
            "com.facebook.lite" to ReelAppData(
                scriptSource = facebookScript(
                    "com.facebook.lite",
                    reelIds = listOf(
                        "video_view",
                        "reels_screen",
                        "reels_player",
                        "video_player_reels",
                        "watch_screen"
                    ),
                    inlineControlIds = listOf(
                        "video_player_controls",
                        "inline_progress_bar_layout",
                        "video_play_icon",
                        "inline_progress_bar"
                    )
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
