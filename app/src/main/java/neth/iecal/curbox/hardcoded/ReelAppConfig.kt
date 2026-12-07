package neth.iecal.curbox.hardcoded

import android.view.accessibility.AccessibilityEvent
import neth.iecal.curbox.data.models.ReelAppData

class ReelAppConfig {
    companion object {
        const val INSTAGRAM_PACKAGE = "com.instagram.android"
        const val INSTAGRAM_DM_REEL_MARKER = "\u001Fcurbox:instagram_dm_inbox:\u001F"

        /** Marks the script report line that carries the reel position, such as a recycler row. */
        const val REEL_POSITION_MARKER = "\u001Fcurbox:reel_position:\u001F"

        /**
         * Marks a row index that is recorded and reported but never counted on.
         *
         * The Facebook page's row index is the one per-item signal that could tell two identical
         * reels apart, and nobody knows yet whether Facebook sets it. Emitting it as a position
         * would switch the counter onto a signal that has never been seen on a device, so it
         * travels under its own marker: the report shows it, and the count does not read it.
         */
        const val REEL_ROW_MARKER = "\u001Fcurbox:reel_row:\u001F"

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
                for node in findAll(class="androidx.viewpager.widget.ViewPager") {
                    if isOnScreen(node) and node.w >= screen.width * 0.95 and node.h >= screen.height * 0.85 {
                        feed = node
                    }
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

            # One item at a time means the item is as tall as the pager that holds it. A timeline
            # post sits in a list with a header and buttons above and below it, so it is shorter than
            # its own list and fails this. Measuring against the pager rather than the screen is what
            # makes the rule the same on every phone size.
            first = feed.child(0)
            if first == null or first.h < feed.h * 0.9 { return null }
            if first.h < screen.height * 0.8 { return null }

            # A story has a reply field under the video and a reel does not, which is the one marker
            # that separates the two without reading a name or a word.
            editor = find(class="android.widget.EditText")
            if editor != null and isOnScreen(editor) { return null }

            return feed.subtreeText(8, 4000)
        """.trimIndent()
        }

        /**
         * The shape rule on its own, with no name anywhere in it.
         *
         * Every watched app gets this as its second attempt: the app's own detector runs first,
         * because an id that exists is more precise than any shape, and when it reads nothing this
         * runs on the same tree. That is what makes the ids corroboration instead of a requirement,
         * and it is why an app whose ids moved in an update can still count.
         */
        fun structuralScript(): String = feedScript(
            packageName = "",
            idNamespace = null,
            positiveIds = emptyList(),
            negativeIds = emptyList()
        )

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
         * Three paths, tried in this order. The first is the labelled viewer: the reel surface
         * carries the brand word on the viewer itself, and the viewer is the node whose bounds are
         * the pager's. His own capture (Arabic UI, a reel playing, 10:32:06) holds exactly that:
         * `Button [51,93][1023,2091] desc="مقطع ريلز"` with the RecyclerView's own bounds.
         *
         * The label is load-bearing here and I will not pretend otherwise: a full-bleed feed video
         * fills the pager exactly the way a reel does, so the bounds alone cannot separate them,
         * and the word is what does. It is matched in the forms his phone actually prints plus the
         * English brand word, never as a translated sentence, and the size test keeps every chip,
         * tab and action bar out of it.
         *
         * The words come in as the `fbLabels` global, which the runner fills from
         * [FacebookSignature]: the built-in words always, plus anything a signature file added. The
         * list is never empty and the fetch can only add to it, so this path reads the same screen
         * whether or not the phone has ever been online. If Facebook renames the surface in a
         * language we have not seen, this path goes quiet rather than counting a feed video as a
         * reel, which is the failure direction to want.
         *
         * The second path is Lite, where there is no such label. It is a chain taken from
         * Scrolless (GPL-3) and their published FacebookLiteDetectionTest, whose node chains were
         * collected from Facebook Lite 535 on a Pixel 8 Pro and a Pixel 9 Pro Fold: a full-height
         * scrollable list, then a page container, then a player container that is not clickable,
         * then the video_view player filling it. A feed video's player sits in a clickable row at
         * about half the screen height instead. We have no Lite capture of our own, so it is
         * written to that rule and NOT verified against his phone.
         *
         * The third path is what this detector was before: the FbShorts composer marker plus the
         * action rail. It stays as the fallback for the builds where the label is missing or the
         * viewer reports no bounds, and it is the only path his capture was ever verified against.
         *
         * What the earlier detector got wrong, kept here as a warning: it required a SurfaceView or
         * TextureView inside the viewer, and his capture holds neither, so it returned null on all
         * 456 attempts in his device report. Facebook does not put the video surface in the
         * accessibility tree.
         *
         * The identity returned to the counter is the author on the first line, then the sound and
         * the window's own text: caption, interaction counts and comment count, which is what tells
         * two reels by the same author apart.
         */
        private fun facebookScript() = """
            ${isOnScreenFunction()}

            # "<author> · <sound>" is one string, and "·" is the app's own separator, so this needs
            # no translated word. With [within] given, only lines inside those bounds count, which
            # ties the author to the viewer rather than to some other post on the page.
            fn authorLine(within) {
                author = null
                sound = ""
                widest = -1
                for node in findAll(descContains="·") {
                    if not isOnScreen(node) { continue }
                    inside = true
                    if within == null {
                        inside = true
                    } else {
                        if node.left < within.left { inside = false }
                        if node.right > within.right { inside = false }
                        if node.top < within.top { inside = false }
                        if node.bottom > within.bottom { inside = false }
                    }
                    if not inside { continue }
                    desc = node.desc
                    if desc == null { continue }
                    parts = split(desc, "·")
                    if len(parts) < 2 { continue }
                    name = trim(parts[0])
                    if name == "" { continue }
                    if node.w > widest {
                        widest = node.w
                        author = name
                        sound = trim(parts[1])
                    }
                }
                if author == null { return null }
                return author + "\n" + sound
            }

            # 1. The labelled viewer. The word is the brand word as his phone prints it, and the
            # bounds test is what keeps chips, tabs and action bars out of it. The list is built-in
            # first and can only be extended from outside, never replaced.
            labels = fbLabels
            viewer = null
            viewerArea = 0
            for node in findAll() {
                if not isOnScreen(node) { continue }
                desc = node.desc
                if desc == null { continue }
                label = lower(trim(desc))
                match = false
                for known in labels {
                    if label == known { match = true }
                }
                if not match { continue }
                if node.w < screen.width * 0.9 { continue }
                if node.h < screen.height * 0.6 { continue }
                area = node.w * node.h
                if area > viewerArea {
                    viewerArea = area
                    viewer = node
                }
            }
            if viewer != null {
                line = authorLine(viewer)
                if line != null {
                    # The page's own row index, the way the YouTube detector reads it: the one
                    # per-item signal that could tell two identical reels apart. Where the app does
                    # not set it the field is null, and the report then shows no position at all,
                    # which is itself the answer to whether this app can separate two reels.
                    row = viewer.rowIndex
                    if row == null { return line + "\n" + root().subtreeText(32, 4000) }
                    return "$REEL_ROW_MARKER" + str(row) + "\n" + line + "\n" + root().subtreeText(32, 4000)
                }
            }

            # 2. Facebook Lite. The rule is Scrolless's, GPL-3, taken from their
            # core/domain/src/test/.../FacebookLiteDetectionTest.kt, whose node chains are views
            # collected from Facebook Lite 535 on a Pixel 8 Pro (Android 14) and a Pixel 9 Pro Fold
            # inner screen (Android 16). It is a chain, not a size test:
            #
            #   reel:  full-height scrollable list > page container > player container that is NOT
            #          clickable > the player, com.facebook.lite:id/video_view, full width and about
            #          0.8 of the screen tall.
            #   feed:  list > row container (about 0.59) > CLICKABLE row content > player at about
            #          0.49 of the screen.
            #
            # What our earlier rule got wrong in both directions: it demanded the player fill its
            # parent at 90% on both axes, which the capture-backed reel at 0.8 fails, so it could
            # miss real reels, and it never looked at the clickable row above, so a feed video that
            # did fill a full-screen group could count. The clickable row and the page-sized
            # non-clickable container are what separate the two.
            #
            # Verified against a published capture, not against his phone: no Lite tree of his
            # exists yet, so this is written to the rule and stays unverified until one does.
            if app == "com.facebook.lite" {
                for node in findAll() {
                    if not isOnScreen(node) { continue }
                    id = node.id
                    if id == null { continue }
                    if indexOf(lower(id), "video_view") < 0 { continue }
                    if node.w < screen.width * 0.9 { continue }
                    if node.h < screen.height * 0.7 { continue }
                    page = node.parent()
                    if page == null { continue }
                    if page.clickable { continue }
                    if page.h < screen.height * 0.7 { continue }
                    list = page.parent()
                    if list == null { continue }
                    if not list.scrollable { continue }
                    if list.h < screen.height * 0.8 { continue }
                    row = node.rowIndex
                    if row == null { return "lite\n" + root().subtreeText(32, 4000) }
                    return "$REEL_ROW_MARKER" + str(row) + "\n" + "lite\n" + root().subtreeText(32, 4000)
                }
            }

            # 3. The surface marker and the rail, unchanged: the fallback for the builds where the
            # label is missing or the viewer reports no bounds.
            marker = null
            for node in findAll(descContains="FbShortsComposerAttachmentComponentSpec_STICKER") {
                if isOnScreen(node) { marker = node }
            }
            if marker == null { return null }

            rail = false
            for side in ["left", "right"] {
                bands = 0
                top = -1
                bottom = -1
                covered = 0
                for node in findAll() {
                    if not isOnScreen(node) { continue }
                    if node.w > screen.width * 0.15 { continue }
                    if side == "left" {
                        if node.left > screen.width * 0.1 { continue }
                    } else {
                        if node.right < screen.width * 0.9 { continue }
                    }
                    bands = bands + 1
                    covered = covered + node.h
                    if top < 0 or node.top < top { top = node.top }
                    if node.bottom > bottom { bottom = node.bottom }
                }
                if bands >= 4 {
                    span = bottom - top
                    if span >= screen.height * 0.25 and covered >= span * 0.8 { rail = true }
                }
            }
            if not rail { return null }

            line = authorLine(null)
            if line == null { return null }
            return line + "\n" + root().subtreeText(32, 4000)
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

                    # spotlight_container is the Spotlight viewer itself. The text used to be read
                    # from opera_viewer, which is the Stories viewer: on Spotlight that node is not
                    # there, the read came back empty, and every Spotlight page was dropped. Reading
                    # the viewer's own subtree is the only part of the tree we know is present.
                    # UNVERIFIED: no capture from a phone has shown where the account and caption sit
                    # inside Spotlight, so this reads the whole viewer rather than a named child.
                    viewer = find(id="com.snapchat.android:id/spotlight_container")
                    if not isOnScreen(viewer) { return null }
                    return viewer.subtreeText(32, 20000)
                """.trimIndent(),
                eventType = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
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
            // Facebook Lite runs the same detector: it is the same code base, so the shorts
            // composer spec is expected to be there too, and every anchor it uses is either that
            // spec name or a bound. UNVERIFIED on Lite: his capture is the full app, and no build
            // has yet reported a Lite reel counted.
            "com.facebook.lite" to ReelAppData(
                scriptSource = facebookScript(),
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

        /**
         * Apps the counter watches and the blocker must never act on.
         *
         * Likee and TikTok are blocked as whole apps, so their reels are not blocked one at a time.
         * Their detectors live here, and [watchedData] is the only map that reads them, so the reel
         * blocker cannot reach them: its set is built from [reelData] alone. The counter is a
         * different question. It has to appear and count on every app this build can read a reel in,
         * whatever his block selection or his hours say, so the watched set is not the blocked set.
         */
        val watchOnlyData: Map<String, ReelAppData> = mapOf(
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
            "video.like" to ReelAppData(
                scriptSource = likeeScript(),
                eventType = AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ),
        )

        /**
         * Every app the counter watches: the apps whose reels are blocked one by one, plus the
         * watch-only ones. The counter and the detector runner read this map and nothing else, so
         * neither moves when his block selection or his active hours change.
         */
        val watchedData: Map<String, ReelAppData> = reelData + watchOnlyData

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
