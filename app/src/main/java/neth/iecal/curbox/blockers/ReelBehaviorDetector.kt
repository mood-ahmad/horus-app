package neth.iecal.curbox.blockers

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlin.math.abs

/**
 * What the detector remembers, on this device only, about a package's reel pager after the behaviour
 * engine confirmed it without any matching rule. Nothing here leaves the device.
 */
data class LearnedReelSignature(
    val classChain: String = "",
    val widthRatio: Float = 0f,
    val heightRatio: Float = 0f,
    val eventTypes: String = "",
    val pageGapBucketSec: Int = 0
)

/** Local store for [LearnedReelSignature]. Kept out of Settings so it is never synced or gated. */
class LearnedReelSignatureStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("reel_learning", Context.MODE_PRIVATE)
    private val gson = Gson()

    private fun load(): MutableMap<String, LearnedReelSignature> {
        val json = prefs.getString("signatures", null) ?: return mutableMapOf()
        return try {
            gson.fromJson<MutableMap<String, LearnedReelSignature>>(
                json, object : TypeToken<MutableMap<String, LearnedReelSignature>>() {}.type
            ) ?: mutableMapOf()
        } catch (_: Exception) {
            mutableMapOf()
        }
    }

    fun get(pkg: String): LearnedReelSignature? = load()[pkg]

    fun save(pkg: String, signature: LearnedReelSignature) {
        val all = load()
        all[pkg] = signature
        prefs.edit().putString("signatures", gson.toJson(all)).apply()
    }

    fun clear() = prefs.edit().remove("signatures").apply()
}

/**
 * Behaviour based reel detection, used when an app's resource id rule does not match. Runs on the
 * background event worker, never inside onAccessibilityEvent. Walks are bounded and re-checks are
 * throttled so it stays cheap and event driven.
 */
class ReelBehaviorDetector(context: Context) {

    private val store = LearnedReelSignatureStore(context)
    private val engines = HashMap<String, ReelBehaviorEngine>()
    private val lastCheckAt = HashMap<String, Long>()
    private val lastOutput = HashMap<String, ReelBehaviorEngine.Output>()
    private val seenEventTypes = HashMap<String, MutableSet<Int>>()
    private val lastIndexSeen = HashMap<String, Int>()
    private val metrics = context.resources.displayMetrics

    fun detect(event: AccessibilityEvent, root: AccessibilityNodeInfo, pkg: String): ReelDetection? {
        if (pkg in IGNORED_PACKAGES) return null
        val now = System.currentTimeMillis()
        val engine = engines.getOrPut(pkg) { ReelBehaviorEngine() }
        val isScroll = event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED
        seenEventTypes.getOrPut(pkg) { HashSet() }.add(event.eventType)

        // Throttle: content changes between pages only need an occasional re-check. A moved page
        // index is never throttled, because that is the one signal that is certainly a new page.
        val last = lastCheckAt[pkg] ?: 0L
        val cached = lastOutput[pkg]
        val indexMoved = event.fromIndex >= 0 && lastIndexSeen[pkg] != null && event.fromIndex != lastIndexSeen[pkg]
        if (!isScroll && !indexMoved && cached != null && now - last < RECHECK_MS) {
            return cached.toDetection()
        }
        lastCheckAt[pkg] = now
        if (event.fromIndex >= 0) lastIndexSeen[pkg] = event.fromIndex

        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val rootBounds = Rect().also { root.getBoundsInScreen(it) }
        val fullScreen = rootBounds.width() >= width * 0.98 && rootBounds.height() >= height * 0.9

        var pager: AccessibilityNodeInfo? = null
        var chain = ""
        if (fullScreen) {
            val found = findPager(root, width, height)
            pager = found?.first
            chain = found?.second ?: ""
        }

        val words = pager?.let { collectWords(it) } ?: emptySet()
        val learned = store.get(pkg)
        if (pager != null) {
            val b = Rect().also { pager.getBoundsInScreen(it) }
            engine.learnedMatch = learned != null && learned.classChain == chain &&
                abs(learned.widthRatio - b.width().toFloat() / width) < 0.1f &&
                abs(learned.heightRatio - b.height().toFloat() / height) < 0.1f
        }

        val output = engine.observe(
            ReelBehaviorEngine.Observation(
                nowMs = now,
                isScrollEvent = isScroll,
                isVertical = isVerticalOrUnknown(event),
                fullScreen = fullScreen,
                pagerVisible = pager != null,
                words = words,
                index = event.fromIndex,
                scrollDeltaY = scrollDeltaYOrZero(event)
            )
        )

        if (output.justConfirmed && pager != null && learned == null) {
            val b = Rect().also { pager.getBoundsInScreen(it) }
            store.save(
                pkg,
                LearnedReelSignature(
                    classChain = chain,
                    widthRatio = b.width().toFloat() / width,
                    heightRatio = b.height().toFloat() / height,
                    eventTypes = seenEventTypes[pkg].orEmpty().sorted().joinToString(","),
                    pageGapBucketSec = 0
                )
            )
        }
        lastOutput[pkg] = output
        return output.toDetection()
    }

    /**
     * One detection for one event. Reported whenever a pager is on screen, confirmed or not: the
     * counter needs the first page of a session, while [comparator] stays null until the engine
     * trusts the pager so the blocker cannot act early.
     */
    private fun ReelBehaviorEngine.Output.toDetection(): ReelDetection? {
        if (!fullScreen || !pagerFound) return null
        return ReelDetection(
            comparator = comparator,
            pagesBeforeConfirm = pagesBeforeConfirm,
            fullScreen = fullScreen,
            pagerFound = pagerFound,
            wordCount = wordCount,
            streak = streak,
            pageAdvanced = pageAdvanced,
            signal = signal,
            index = index,
            wordDistance = distance,
            pageSerial = pageSerial,
            confirmed = active,
            scrollDeltaY = scrollDeltaY
        )
    }

    /**
     * The same engine, fed by a shipped script instead of by geometry. The script has already found
     * the reel surface, so the page decision is the index or the words, never the geometry.
     */
    fun observeScripted(event: AccessibilityEvent, pkg: String, comparator: String): ReelBehaviorEngine.Output {
        val engine = engines.getOrPut(pkg) { ReelBehaviorEngine() }
        return engine.observe(
            ReelBehaviorEngine.Observation(
                nowMs = System.currentTimeMillis(),
                isScrollEvent = event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED,
                isVertical = isVerticalOrUnknown(event),
                fullScreen = true,
                pagerVisible = true,
                words = tokenize(comparator),
                index = event.fromIndex,
                scrollDeltaY = scrollDeltaYOrZero(event)
            )
        )
    }

    private fun tokenize(text: String): Set<String> {
        val words = HashSet<String>()
        text.lowercase().split(NON_WORD).forEach { word ->
            if (word.length >= 2 && words.size < MAX_WORDS) words.add(word)
        }
        return words
    }

    private fun isVerticalOrUnknown(event: AccessibilityEvent): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return true
        val dy = abs(event.scrollDeltaY)
        val dx = abs(event.scrollDeltaX)
        if (dx == 0 && dy == 0) return true
        return dy >= dx
    }

    /**
     * The scroll the event reports, with its sign kept. Whether an app fills this in at all is the one
     * thing that could give direction on a pager that reports no page index, so it is carried into the
     * diagnostics to be read off a real device.
     */
    private fun scrollDeltaYOrZero(event: AccessibilityEvent): Int =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) 0 else event.scrollDeltaY

    /** First visible scrollable node that fills the screen, with the class chain down to it. */
    private fun findPager(
        root: AccessibilityNodeInfo,
        width: Int,
        height: Int
    ): Pair<AccessibilityNodeInfo, String>? {
        var visited = 0
        fun walk(node: AccessibilityNodeInfo, chain: List<String>, depth: Int): Pair<AccessibilityNodeInfo, String>? {
            if (visited++ > MAX_NODES || depth > MAX_DEPTH) return null
            val here = chain + (node.className?.toString()?.substringAfterLast('.') ?: "?")
            if (node.isScrollable && node.isVisibleToUser) {
                val b = Rect().also { node.getBoundsInScreen(it) }
                if (b.width() >= width * 0.9 && b.height() >= height * 0.75) {
                    return node to here.takeLast(6).joinToString(">")
                }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, here, depth + 1)?.let { return it }
            }
            return null
        }
        return walk(root, emptyList(), 0)
    }

    private fun collectWords(pager: AccessibilityNodeInfo): Set<String> {
        val words = HashSet<String>()
        var visited = 0
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (visited++ > MAX_TEXT_NODES || depth > MAX_DEPTH || words.size >= MAX_WORDS) return
            if (node.isVisibleToUser) {
                listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).forEach { s ->
                    words.addAll(tokenize(s))
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { walk(it, depth + 1) }
            }
        }
        walk(pager, 0)
        return words
    }

    private companion object {
        const val RECHECK_MS = 700L
        const val MAX_NODES = 600
        const val MAX_TEXT_NODES = 150
        const val MAX_WORDS = 200
        const val MAX_DEPTH = 25
        val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

        /** Never treated as a reel surface, whatever the behaviour looks like. */
        val IGNORED_PACKAGES = setOf(
            "com.android.systemui",
            "com.google.android.apps.wellbeing",
            "android",
            "com.android.launcher3",
            "com.google.android.apps.nexuslauncher",
            "com.sec.android.app.launcher",
            "com.miui.home",
            "com.android.camera",
            "com.android.camera2",
            "com.google.android.GoogleCamera",
            "us.zoom.videomeetings",
            "com.google.android.apps.meetings",
            "com.google.android.apps.tachyon",
            "org.jitsi.meet",
            "neth.iecal.curbox"
        )
    }
}
