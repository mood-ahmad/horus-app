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
import neth.iecal.curbox.hardcoded.FacebookSignature
import neth.iecal.curbox.hardcoded.ReelAppConfig.Companion.INSTAGRAM_DM_REEL_MARKER
import neth.iecal.curbox.hardcoded.ReelAppConfig.Companion.REEL_ROW_MARKER
import neth.iecal.curbox.hardcoded.ReelAppConfig
import neth.iecal.curbox.data.models.ReelAppData
import neth.iecal.curbox.hardcoded.ReelAppConfig.Companion.watchedData
import neth.iecal.curbox.services.BaseBlockingService

data class ReelDetection(
    val comparator: String,
    val isInstagramReelOpenedFromDmInbox: Boolean = false,
    val position: Int? = null,
    /** A row index the page reported, recorded for the report only. Nothing counts on it. */
    val rowIndex: Int? = null
)

// not the cleanest way but okay ig
internal fun reelDetectionFromScriptResult(
    result: String,
    comparisonResultCleanser: (String) -> String,
    positionMarker: String? = null
): ReelDetection {
    val openedFromDmInbox = result.startsWith(INSTAGRAM_DM_REEL_MARKER)
    var comparator = if (openedFromDmInbox) {
        result.removePrefix(INSTAGRAM_DM_REEL_MARKER)
    } else {
        result
    }

    // The position line is bookkeeping, so it is removed before the app cleanser sees the text.
    var position: Int? = null
    if (positionMarker != null && comparator.contains(positionMarker)) {
        val lines = comparator.lines()
        position = lines.firstOrNull { it.startsWith(positionMarker) }
            ?.removePrefix(positionMarker)
            ?.trim()
            ?.toIntOrNull()
        if (position != null) {
            comparator = lines.filterNot { it.startsWith(positionMarker) }.joinToString("\n")
        }
    }

    // The row index is bookkeeping too, and it is stripped before the cleanser sees the text.
    var rowIndex: Int? = null
    var text = comparator
    if (text.contains(REEL_ROW_MARKER)) {
        val lines = text.lines()
        rowIndex = lines.firstOrNull { it.startsWith(REEL_ROW_MARKER) }
            ?.removePrefix(REEL_ROW_MARKER)
            ?.trim()
            ?.toIntOrNull()
        text = lines.filterNot { it.startsWith(REEL_ROW_MARKER) }.joinToString("\n")
    }

    return ReelDetection(
        comparator = comparisonResultCleanser(text),
        isInstagramReelOpenedFromDmInbox = openedFromDmInbox,
        position = position,
        rowIndex = rowIndex
    )
}

/**
 * Runs the shipped reel detectors with the same node API and safety budget as UI Hider scripts.
 *
 * Every exit is recorded, with its reason. A detector that finds nothing, a script that does not
 * compile, a script that runs out of budget and a window whose tree cannot be read all used to end
 * as the same silent null; a report could not tell them apart, and neither could anyone reading it.
 */
class ReelScriptRunner {

    private lateinit var service: BaseBlockingService
    private lateinit var crashLogger: CrashLogger
    private var programs: Map<String, List<Stmt>> = emptyMap()

    /** The shape rule, compiled once, run only when an app's own detector reads nothing. */
    private var structural: List<Stmt>? = null
    private val scriptErrors = HashMap<String, String>()
    private var screen: Map<String, Any?> = emptyMap()

    /**
     * The words a Facebook reel surface can be labelled with, for the `fbLabels` global.
     *
     * Built-in words always, plus anything a signature file added. It is read once at setup and
     * again only if a background refresh brings a new list, and it is never empty: the detector's
     * Facebook path reads this and nothing else, so it cannot be left waiting on a network answer.
     */
    @Volatile
    private var fbLabels: List<String> = FacebookSignature.BUILT_IN

    fun setup(service: BaseBlockingService) {
        this.service = service
        crashLogger = CrashLogger(service)
        // The log lives in the service process; without its context nothing can be published for the
        // report, which is assembled in the app's own process.
        ReelDetectionLog.attach(service)
        val metrics = service.resources.displayMetrics
        screen = mapOf(
            "width" to metrics.widthPixels.toDouble(),
            "height" to metrics.heightPixels.toDouble()
        )
        scriptErrors.clear()
        fbLabels = FacebookSignature.labels(service)
        // Returns at once and does nothing at all unless a signature URL is configured; if one ever
        // is, an answer that arrives later replaces the list for the next detection and a failure
        // changes nothing.
        FacebookSignature.refresh(service) { updated -> fbLabels = updated }
        structural = try {
            Parser.parse(ReelAppConfig.structuralScript())
        } catch (error: ScriptError) {
            // A shape rule that does not compile must not take the app's own detector down with it:
            // it is the fallback, and without it every app keeps the behaviour it had.
            Log.w(TAG, "Compile error in the structural fallback: " + (error.message ?: "parse error"))
            crashLogger.logNonFatalError(error)
            null
        }
        programs = buildMap {
            for ((packageName, data) in watchedData) {
                try {
                    put(packageName, Parser.parse(data.scriptSource))
                    ReelDetectionLog.recordScript(packageName, null)
                } catch (error: ScriptError) {
                    // A script that did not compile is the reason its app never answers, so it is
                    // written down here instead of being lost in a log line.
                    val message = error.message ?: "parse error"
                    scriptErrors[packageName] = message
                    Log.w(TAG, "Compile error in reel detector for $packageName: $message")
                    crashLogger.logNonFatalError(error)
                    ReelDetectionLog.recordScript(packageName, message)
                }
            }
        }
    }

    /** Returns reel screen details, including an empty comparator while its content loads. */
    fun detect(event: AccessibilityEvent): ReelDetection? {
        val startedNs = System.nanoTime()
        // Window-changed events carry no package at all and there are hundreds of them: they are not
        // an attempt, so nothing is recorded and no detector runs.
        val packageName = event.packageName?.toString() ?: return null

        // Every other app on the phone lands here, so nothing is recorded for it: the log is about
        // the apps this build ships a detector for, blocked one by one or watched only.
        val data = watchedData[packageName] ?: return null

        val program = programs[packageName]
        if (program == null) {
            ReelDetectionLog.record(
                packageName = packageName,
                reason = "no-script",
                eventType = event.eventType,
                position = null,
                text = null,
                eventText = eventText(event),
                elapsedMs = 0,
                nodes = 0,
                error = scriptErrors[packageName]
            )
            return null
        }

        val root = service.rootInActiveWindow
        if (root == null) {
            // The service is bound but has no active window root: the detector was asked and could
            // not look. This used to be the quietest failure of all.
            ReelDetectionLog.record(
                packageName = packageName,
                reason = "no-root",
                eventType = event.eventType,
                position = null,
                text = null,
                eventText = eventText(event),
                elapsedMs = elapsedMs(startedNs),
                nodes = 0
            )
            return null
        }

        val budget = Budget(
            maxOps = REEL_MAX_OPS,
            maxNodes = REEL_MAX_NODES,
            timeBudgetMs = REEL_TIME_BUDGET_MS
        )
        val runtime = UiHiderRuntime(
            service = service,
            root = root,
            budget = budget,
            globals = mapOf(
                "app" to packageName,
                "screen" to screen,
                "fbLabels" to fbLabels,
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
            val raw = Interpreter(runtime, budget).run(program)
            val result = raw as? String
            if (result == null) {
                ReelDetectionLog.record(
                    packageName = packageName,
                    reason = if (raw == null) "null" else "not-string",
                    eventType = event.eventType,
                    position = null,
                    text = null,
                    eventText = eventText(event),
                    elapsedMs = elapsedMs(startedNs),
                    nodes = budget.nodesVisited(),
                    error = if (raw == null) null else "returned " + raw.javaClass.simpleName,
                    overOld = overOldLimits(budget, elapsedMs(startedNs))
                )
                ReelTreeSnapshot.maybeCapture(
                    service,
                    packageName,
                    root,
                    reason = "detector returned null"
                )
                // The app's own detector read nothing. The shape rule gets one attempt on the same
                // tree before the page is written off, which is what keeps a detector whose ids moved
                // in an app update from counting nothing at all.
                runStructural(packageName, data, event, runtime, startedNs)
            } else {
                val detection = reelDetectionFromScriptResult(
                    result,
                    data.comparisonResultCleanser,
                    data.positionMarker
                )
                val reason = if (detection.comparator.isBlank()) "blank" else "text"
                ReelDetectionLog.record(
                    packageName = packageName,
                    reason = reason,
                    eventType = event.eventType,
                    position = detection.position,
                    rowIndex = detection.rowIndex,
                    text = detection.comparator,
                    eventText = eventText(event),
                    elapsedMs = elapsedMs(startedNs),
                    nodes = budget.nodesVisited(),
                    overOld = overOldLimits(budget, elapsedMs(startedNs))
                )
                if (reason != "text") {
                    ReelTreeSnapshot.maybeCapture(
                        service,
                        packageName,
                        root,
                        reason = "detector returned a blank comparator"
                    )
                }
                detection
            }
        } catch (error: ScriptError) {
            val message = error.message ?: "script error"
            Log.w(TAG, "Runtime error in reel detector for $packageName: $message")
            crashLogger.logNonFatalError(error)
            ReelDetectionLog.record(
                packageName = packageName,
                reason = "error",
                eventType = event.eventType,
                position = null,
                text = null,
                eventText = eventText(event),
                elapsedMs = elapsedMs(startedNs),
                nodes = budget.nodesVisited(),
                error = message,
                overOld = overOldLimits(budget, elapsedMs(startedNs))
            )
            ReelTreeSnapshot.maybeCapture(
                service,
                packageName,
                root,
                reason = "detector error: " + message
            )
            null
        } finally {
            runtime.finish()
            @Suppress("DEPRECATION")
            root.recycle()
        }
    }

    /**
     * Runs the shape rule on the tree the app's own detector just read.
     *
     * It runs only on the null path, so a page the app's detector understood costs nothing extra.
     * The budget is fresh: the first program's spend must not decide whether the fallback is allowed
     * to look.
     */
    private fun runStructural(
        packageName: String,
        data: ReelAppData,
        event: AccessibilityEvent,
        runtime: UiHiderRuntime,
        startedNs: Long
    ): ReelDetection? {
        val program = structural ?: return null
        val budget = Budget(
            maxOps = REEL_MAX_OPS,
            maxNodes = REEL_MAX_NODES,
            timeBudgetMs = REEL_TIME_BUDGET_MS
        )
        val raw = try {
            Interpreter(runtime, budget).run(program)
        } catch (error: ScriptError) {
            ReelDetectionLog.record(
                packageName = packageName,
                reason = "structural-error",
                eventType = event.eventType,
                position = null,
                text = null,
                eventText = eventText(event),
                elapsedMs = elapsedMs(startedNs),
                nodes = budget.nodesVisited(),
                error = error.message ?: "script error"
            )
            return null
        }
        val result = raw as? String ?: return null
        val detection = reelDetectionFromScriptResult(
            result,
            data.comparisonResultCleanser,
            data.positionMarker
        )
        if (detection.comparator.isBlank()) return null
        // "structural" in the report is what tells a person reading it that no name was needed for
        // this page, which is the whole point of the fallback.
        ReelDetectionLog.record(
            packageName = packageName,
            reason = "structural",
            eventType = event.eventType,
            position = detection.position,
            rowIndex = detection.rowIndex,
            text = detection.comparator,
            eventText = eventText(event),
            elapsedMs = elapsedMs(startedNs),
            nodes = budget.nodesVisited(),
            overOld = overOldLimits(budget, elapsedMs(startedNs))
        )
        return detection
    }

    /**
     * Whether this run would have been killed by the limits in use before 1.2.1: 40 ms, 300,000
     * operations and 20,000 nodes. It is printed with the attempt so a detector that starts working
     * says whether the budget was what stopped it.
     */
    private fun overOldLimits(budget: Budget, elapsed: Long): Boolean =
        elapsed > OLD_TIME_BUDGET_MS ||
            budget.opsUsed() > OLD_MAX_OPS ||
            budget.nodesVisited() > OLD_MAX_NODES

    private fun elapsedMs(startedNs: Long): Long =
        (System.nanoTime() - startedNs) / 1_000_000L

    private fun eventText(event: AccessibilityEvent): String? =
        event.text.joinToString(" ").takeIf { it.isNotBlank() }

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

        /**
         * What one detection may spend.
         *
         * The 40 ms this started at was reached before the script could finish on a Facebook or
         * Instagram tree, so it went to 200 ms; his own log still shows runs dying on the clock at
         * 200 ms, which means the wall time is being spent on accessibility reads, not on the
         * interpreter's own work. Two things follow. The structural rule now asks its cheap
         * questions before the two tree walks (see the player loop), so a run does far fewer node
         * reads; and the clock is a backstop rather than the guard, because the guards that stop a
         * runaway script are the operation and node caps below, which count work instead of
         * milliseconds on whatever phone this is.
         *
         * Nothing waits on this except the accessibility event channel, and that channel is
         * CONFLATED: a slow run makes the next event newer, it does not build a backlog. The cost
         * of a run that gives up is a reel that is not counted, which is the worse failure.
         *
         * The 500 ms above was still killing real detections on a real phone. His log has 11 of
         * them between 2026-12-09 10:21 and 2026-12-10 04:27, every one on the clock and none on
         * the work: 1024 operations out of 900,000 and 86 to 195 nodes out of 60,000, taking 533
         * to 1449 ms. So the interpreter was not walking too much and the operation budget was not
         * too small; the wall time is the platform's own view-id queries, each one a call into the
         * app, about ten per Instagram detection, and they get slow while the app is decoding a
         * reel. 2000 ms covers the worst run seen (1449 ms) with room to spare and is still a hard
         * abort: a runaway script cannot hold the accessibility callback for more than two
         * seconds, against a five second ANR threshold, and the operation and node caps still fire
         * first for anything that is looping rather than waiting on the app.
         */
        const val REEL_TIME_BUDGET_MS = 2000L
        const val REEL_MAX_OPS = 900_000
        const val REEL_MAX_NODES = 60_000

        /** The limits before 1.2.1, used only to say whether a run would have died at them. */
        const val OLD_TIME_BUDGET_MS = 40L
        const val OLD_MAX_OPS = 300_000
        const val OLD_MAX_NODES = 20_000
    }
}
