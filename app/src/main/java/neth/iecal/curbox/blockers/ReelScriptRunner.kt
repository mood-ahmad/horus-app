package neth.iecal.curbox.blockers

import android.util.Log
import android.view.accessibility.AccessibilityEvent
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.blockers.uihider.UiHiderRuntime
import neth.iecal.curbox.blockers.uihider.script.Budget
import neth.iecal.curbox.blockers.uihider.script.Interpreter
import neth.iecal.curbox.blockers.uihider.script.Parser
import neth.iecal.curbox.blockers.uihider.script.ScriptError
import neth.iecal.curbox.blockers.uihider.script.Stmt
import neth.iecal.curbox.hardcoded.SupportedReelApps.INSTAGRAM_DM_REEL_MARKER
import neth.iecal.curbox.hardcoded.SupportedReelApps.reelData
import neth.iecal.curbox.services.BaseBlockingService

data class ReelDetection(
    /**
     * The page token. Null while the behaviour engine is on a pager it has not confirmed yet, so the
     * blocker never acts on an unconfirmed one. The counter does not read this any more; it reads
     * [pageAdvanced].
     */
    val comparator: String?,
    val isInstagramReelOpenedFromDmInbox: Boolean = false,
    /** Pages the engine paged through before it confirmed. Diagnostics only. */
    val pagesBeforeConfirm: Int = 0,
    /** True when a shipped resource id rule matched, so the script decided, not the geometry. */
    val fromScript: Boolean = false,
    /** Diagnostics carried through for the in-app report. */
    val fullScreen: Boolean = false,
    val pagerFound: Boolean = false,
    val wordCount: Int = 0,
    val streak: Int = 0,
    /** True when this event moved the pager to a new page. One swipe, one page. */
    val pageAdvanced: Boolean = false,
    /** Which signal decided the page: index, scroll+text or none. */
    val signal: String = "none",
    /** Page index this event reported, -1 when the app did not say. */
    val index: Int = -1,
    /** Word distance between the last page and this one, 0 to 1. */
    val wordDistance: Double = 0.0,
    /** Monotonic page number inside the current session. */
    val pageSerial: Int = 0,
    /** True once the engine trusts this pager. The blocker only acts on a confirmed one. */
    val confirmed: Boolean = false,
    /**
     * Signed vertical scroll this event reported, 0 when the app did not say. Carried only so the
     * diagnostics can show whether a pager with no page index gives us direction at all.
     */
    val scrollDeltaY: Int = 0
)

// not the cleanest way but okay ig
internal fun reelDetectionFromScriptResult(
    result: String,
    comparisonResultCleanser: (String) -> String
): ReelDetection {
    val openedFromDmInbox = result.startsWith(INSTAGRAM_DM_REEL_MARKER)
    val comparator = if (openedFromDmInbox) {
        result.removePrefix(INSTAGRAM_DM_REEL_MARKER)
    } else {
        result
    }
    return ReelDetection(
        comparator = comparisonResultCleanser(comparator),
        isInstagramReelOpenedFromDmInbox = openedFromDmInbox,
        fromScript = true
    )
}

/** Runs the shipped reel detectors with the same node API and safety budget as UI Hider scripts. */
class ReelScriptRunner {

    private lateinit var service: BaseBlockingService
    private lateinit var crashLogger: CrashLogger
    private var programs: Map<String, List<Stmt>> = emptyMap()
    private var screen: Map<String, Any?> = emptyMap()

    fun setup(service: BaseBlockingService) {
        this.service = service
        crashLogger = CrashLogger(service)
        behaviour = ReelBehaviorDetector(service)
        val metrics = service.resources.displayMetrics
        screen = mapOf(
            "width" to metrics.widthPixels.toDouble(),
            "height" to metrics.heightPixels.toDouble()
        )
        programs = buildMap {
            for ((packageName, data) in reelData) {
                try {
                    put(packageName, Parser.parse(data.scriptSource))
                } catch (error: ScriptError) {
                    Log.w(TAG, "Compile error in reel detector for $packageName: ${error.message}")
                    crashLogger.logNonFatalError(error)
                }
            }
        }
    }

    private lateinit var behaviour: ReelBehaviorDetector

    /**
     * Single detection path for the blocker, the counter and the usage tracker. A matching resource id
     * rule is the fast path. When it does not match, the behaviour detector decides.
     * Returns reel screen details, including an empty comparator while its content loads.
     */
    fun detect(event: AccessibilityEvent): ReelDetection? {
        val packageName = event.packageName?.toString() ?: return null
        val data = reelData[packageName] ?: return null
        val root = service.rootInActiveWindow ?: return null
        return try {
            val program = programs[packageName]
            val scripted = if (program != null) runScript(event, packageName, data, program, root) else null
            if (scripted != null) {
                // The script found the reel surface. The same behaviour engine then decides whether
                // this event moved to a new page, so every app answers the counter the same way.
                val output = behaviour.observeScripted(event, packageName, scripted.comparator ?: "")
                scripted.copy(
                    pageAdvanced = output.pageAdvanced,
                    signal = output.signal,
                    index = output.index,
                    wordDistance = output.distance,
                    pageSerial = output.pageSerial,
                    pagesBeforeConfirm = output.pagesBeforeConfirm,
                    streak = output.streak,
                    fullScreen = true,
                    pagerFound = true,
                    wordCount = output.wordCount,
                    confirmed = output.active
                )
            } else {
                behaviour.detect(event, root, packageName)
            }
        } catch (error: Exception) {
            Log.w(TAG, "Behaviour detector failed for $packageName: ${error.message}")
            crashLogger.logNonFatalError(error)
            null
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }
    }

    private fun runScript(
        event: AccessibilityEvent,
        packageName: String,
        data: neth.iecal.curbox.data.models.ReelAppData,
        program: List<Stmt>,
        root: android.view.accessibility.AccessibilityNodeInfo
    ): ReelDetection? {
        val budget = Budget()
        val runtime = UiHiderRuntime(
            service = service,
            root = root,
            budget = budget,
            globals = mapOf(
                "app" to packageName,
                "screen" to screen,
                "event" to mapOf(
                    "type" to eventTypeName(event.eventType),
                    "package" to packageName,
                    "text" to event.text.joinToString(" ").takeIf { it.isNotEmpty() },
                    "class" to event.className?.toString(),
                    "fromIndex" to event.fromIndex.toDouble(),
                    "toIndex" to event.toIndex.toDouble(),
                    "itemCount" to event.itemCount.toDouble()
                )
            ),
            scriptId = "reel::$packageName",
            store = null
        )

        return try {
            val result = Interpreter(runtime, budget).run(program) as? String ?: return null
            reelDetectionFromScriptResult(result, data.comparisonResultCleanser)
        } catch (error: ScriptError) {
            Log.w(TAG, "Runtime error in reel detector for $packageName: ${error.message}")
            crashLogger.logNonFatalError(error)
            null
        } finally {
            runtime.finish()
        }
    }

    private fun eventTypeName(type: Int): String = when (type) {
        AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> "window_state"
        AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> "content"
        AccessibilityEvent.TYPE_VIEW_SCROLLED -> "scrolled"
        AccessibilityEvent.TYPE_VIEW_CLICKED -> "clicked"
        AccessibilityEvent.TYPE_VIEW_SELECTED -> "selected"
        else -> "other"
    }

    private companion object {
        const val TAG = "ReelScriptRunner"
    }
}
