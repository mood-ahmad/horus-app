package neth.iecal.curbox.trackers

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Context.RECEIVER_EXPORTED
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.blockers.ReelDetection
import neth.iecal.curbox.blockers.ReelDiagnostics
import neth.iecal.curbox.data.db.AppDatabase
import neth.iecal.curbox.data.db.ReelStatsDao
import neth.iecal.curbox.data.db.ReelStatsEntity
import neth.iecal.curbox.data.models.ReelCounterOverlayConfig
import neth.iecal.curbox.hardcoded.SupportedReelApps.reelData
import neth.iecal.curbox.services.BaseBlockingService
import neth.iecal.curbox.ui.overlay.ReelsOverlayManager
import neth.iecal.curbox.utils.TimeTools

/**
 * Counts one swipe as one reel and flashes the counter for three seconds.
 *
 * The page decision is not made here: [ReelDetection.pageAdvanced] comes from the shared behaviour
 * engine, which every supported app feeds, so a script token and a Facebook geometry page arrive the
 * same way. This class only decides whether that page counts (cooldown), keeps today's total, and
 * shows the counter.
 */
class ReelsCountTracker {

    companion object {
        const val INTENT_ACTION_REFRESH_REEL_COUNTER = "neth.iecal.curbox.refresh.reel_counter"

        /** Floor between two counted pages, so one swipe settling twice cannot count twice. */
        private const val COUNT_COOLDOWN_MS = 300L

        /**
         * How long the same detected page stays recognised as the same page. Two event types report
         * one swipe about a second apart, which is well past the cooldown, so the guard is the page's
         * own identity for a couple of seconds rather than a shorter timer.
         */
        private const val SAME_PAGE_WINDOW_MS = 2_500L

        /** How often the system's promotion state is re-read while it is showing the counter. */
        private const val PROMOTION_CHECK_MS = 2_000L
    }

    private lateinit var service: BaseBlockingService
    private lateinit var overlayManager: ReelsOverlayManager
    private lateinit var reelStatsDao: ReelStatsDao
    private lateinit var crashLogger: CrashLogger

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var isOnDisplayCounter = true
    private var overlayConfig = ReelCounterOverlayConfig()
    private var todayCount = 0
    // What the counter shows: one session, one app. Starts at 1 on the first forward swipe after the
    // app is opened and is thrown away when he leaves. todayCount stays the day's record.
    private var sessionCount = 0
    private var lastDateStr = TimeTools.getCurrentDate()
    private var reelCountedCallback: (String) -> Unit = {}

    private val lastCountAtMs = mutableMapOf<String, Long>()

    /** The last counted page per package: index, words and distance, so one page counts once. */
    private val lastCountedPage = mutableMapOf<String, String>()
    private val lastCountedPageAtMs = mutableMapOf<String, Long>()
    private val lastCountedSerial = mutableMapOf<String, Int>()
    private var ignored = listOf<String>()

    // Which surface is showing the counter. Exactly one at a time: the system surface while it is
    // promoted, our own overlay otherwise, never both.
    private var sessionPkg: String? = null
    private var systemSurfaceActive = false
    private var liveUpdateBlocked = false
    private var lastPromotionCheckMs = 0L
    // Cached so the diagnostics can report it without a binder call on every event.
    private var lastLiveUpdateState = ReelLiveUpdate.State.ABSENT

    /** The status bar chip probe, off unless he switched it on in the counter settings. */
    private var statusChipProbe = false
    private var notificationPosted = false
    private var canPostPromotedNote = "unknown"

    // Diagnostics only.
    private var lastDecisionText = "none"
    private var lastCountAtMsAny = 0L
    private var pathNote = "overlay"

    fun setup(
        service: BaseBlockingService,
        overlayManager: ReelsOverlayManager,
        onReelCounted: (String) -> Unit
    ) {
        this.service = service
        this.overlayManager = overlayManager
        crashLogger = CrashLogger(service)
        reelCountedCallback = onReelCounted
        ReelDiagnostics.init(service)
        canPostPromotedNote = neth.iecal.curbox.utils.DeviceFacts.canPostPromoted(service)

        ignored = listOf("com.android.systemui",
            service.packageName,
            "com.google.android.apps.wellbeing")
        val db = AppDatabase.getInstance(service)
        this.reelStatsDao = db.reelStatsDao()

        scope.launch {
            service.dataStoreManager.settings.collectLatest { settings ->
                isOnDisplayCounter = settings.isReelCounterOn
                statusChipProbe = settings.reelStatusChip
                overlayConfig = settings.reelCounterOverlayConfig
                postOverlayUpdate {
                    overlayManager.reposition(overlayConfig)
                    overlayManager.reelsScrolledThisSession = sessionCount
                    overlayManager.binding?.reelCounter?.text = sessionCount.toString()
                    if (!shouldShowCounter()) overlayManager.hideNow()
                }
                publishStatus()
            }
        }

        scope.launch {
            try {
                lastDateStr = TimeTools.getCurrentDate()
                todayCount = reelStatsDao.getCount(lastDateStr) ?: 0
            } catch (_: Exception) {
                todayCount = 0
            }
            publishStatus()
        }
    }

    fun onEvent(event: AccessibilityEvent?, reelDetection: ReelDetection?) {
        try {
            val ev = event ?: return
            val pkg = ev.packageName?.toString() ?: return
            if (ignored.contains(pkg)) return

            val data = reelData[pkg]
            if (data == null) {
                leaveSupportedApp()
                return
            }

            enterSupportedApp(pkg)

            val detection = reelDetection
            if (detection == null || !detection.pagerFound) {
                // In the app but not on a reel surface. The counter stays where it is: while he is
                // inside a supported app it does not hide.
                record(
                    pkg,
                    ev,
                    ReelDiagnostics.Decision(
                        counted = false,
                        amount = 0,
                        signal = "none",
                        index = detection?.index ?: -1,
                        words = detection?.wordCount ?: 0,
                        distance = detection?.wordDistance ?: 0.0,
                        streak = detection?.streak ?: 0,
                        pageSerial = detection?.pageSerial ?: 0,
                        fullScreen = detection?.fullScreen ?: false,
                        pagerFound = false,
                        scrollDeltaY = detection?.scrollDeltaY ?: 0,
                        reason = "not on a reel pager"
                    )
                )
                return
            }

            showCounter()
            val decision = countIfPageAdvanced(pkg, detection)
            record(pkg, ev, decision)
        } catch (error: Exception) {
            crashLogger.logNonFatalError(error)
        }
    }

    /**
     * One page, one count. No retro-crediting: the engine reports every page as it happens, so the
     * counter never has to make up for the pages it waited through.
     */
    private fun countIfPageAdvanced(pkg: String, detection: ReelDetection): ReelDiagnostics.Decision {
        val signal = (if (detection.fromScript) "script-" else "behaviour-") + detection.signal
        fun decision(counted: Boolean, amount: Int, reason: String) = ReelDiagnostics.Decision(
            counted = counted,
            amount = amount,
            signal = signal,
            index = detection.index,
            words = detection.wordCount,
            distance = detection.wordDistance,
            streak = detection.streak,
            pageSerial = detection.pageSerial,
            fullScreen = detection.fullScreen,
            pagerFound = detection.pagerFound,
            scrollDeltaY = detection.scrollDeltaY,
            reason = reason
        )

        if (!detection.pageAdvanced) return decision(false, 0, "no page advance")

        val page = pageIdentity(detection)

        // A page that did not move on screen was not watched: a content change or a script tick with
        // no scroll distance is a phantom, not a swipe. The only exception is a page the app's own
        // script reports as new, with a different identity, because there the page index is read
        // rather than inferred from movement.
        val moved = detection.scrollDeltaY != 0
        val scriptSaysNewPage = detection.fromScript &&
            detection.pageSerial != (lastCountedSerial[pkg] ?: -1) &&
            page != lastCountedPage[pkg]
        if (!moved && !scriptSaysNewPage) {
            return decision(false, 0, "no movement (dy 0, serial " + detection.pageSerial + ")")
        }

        val now = System.currentTimeMillis()
        val samePage = page == lastCountedPage[pkg] &&
            now - (lastCountedPageAtMs[pkg] ?: 0L) < SAME_PAGE_WINDOW_MS
        if (samePage) {
            return decision(false, 0, "same page already counted " + (now - (lastCountedPageAtMs[pkg] ?: now)) + "ms ago")
        }

        val last = lastCountAtMs[pkg] ?: 0L
        if (now - last < COUNT_COOLDOWN_MS) {
            return decision(false, 0, "cooldown " + (now - last) + "ms")
        }
        lastCountAtMs[pkg] = now
        lastCountedPage[pkg] = page
        lastCountedPageAtMs[pkg] = now
        lastCountedSerial[pkg] = detection.pageSerial
        onReelCounted(pkg, 1)
        return decision(true, 1, "page advanced")
    }

    /** What makes one detected page the same page: its position, its length and its shape. */
    private fun pageIdentity(detection: ReelDetection): String =
        detection.index.toString() + "/" + detection.wordCount + "/" +
            Math.round(detection.wordDistance * 100)

    private fun record(pkg: String, event: AccessibilityEvent, decision: ReelDiagnostics.Decision) {
        lastDecisionText = decision.signal + " " + decision.reason
        if (decision.counted) lastCountAtMsAny = System.currentTimeMillis()
        try {
            ReelDiagnostics.record(
                packageName = pkg,
                eventType = AccessibilityEvent.eventTypeToString(event.eventType),
                decision = decision
            )
        } catch (_: Exception) {
        }
        publishStatus()
    }

    fun getTodayCount(): Int = todayCount

    private fun onReelCounted(packageName: String, amount: Int = 1) {
        if (amount <= 0) return
        val date = TimeTools.getCurrentDate()
        if (date != lastDateStr) {
            todayCount = 0
            lastDateStr = date
        }
        todayCount += amount
        sessionCount += amount
        repeat(amount) { reelCountedCallback(packageName) }
        publishSessionSurface()

        scope.launch {
            try {
                reelStatsDao.upsert(ReelStatsEntity(date = date, count = todayCount))
            } catch (_: Exception) { }
        }

        service.lastBackPressTimeStamp = SystemClock.uptimeMillis()
    }

    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                INTENT_ACTION_REFRESH_REEL_COUNTER -> setup(
                    service,
                    overlayManager,
                    reelCountedCallback
                )
            }
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun setupReceivers() {
        val filter = IntentFilter().apply {
            addAction(INTENT_ACTION_REFRESH_REEL_COUNTER)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            service.registerReceiver(refreshReceiver, filter, RECEIVER_EXPORTED)
        } else {
            service.registerReceiver(refreshReceiver, filter)
        }
    }

    fun onDestroy() {
        ReelLiveUpdate.cancel(service)
        postOverlayUpdate {
            overlayManager.removeOverlay()
            overlayManager.binding = null
        }
        try { service.unregisterReceiver(refreshReceiver) } catch (_: Exception) {}
    }

    /** Attach our own drawing if it is not attached yet. It comes up when the counter is shown. */
    private fun ensureOverlay() {
        if (overlayManager.isOverlayVisible) return
        if (!Settings.canDrawOverlays(service)) return
        postOverlayUpdate {
            if (!overlayManager.isOverlayVisible) {
                overlayManager.reelsScrolledThisSession = sessionCount
                overlayManager.startDisplaying(overlayConfig, false)
            }
        }
    }

    /** A new supported app is a new session: exactly one surface takes the counter, never two. */
    private fun enterSupportedApp(pkg: String) {
        if (sessionPkg == pkg) return
        sessionPkg = pkg
        // A new app is a new session: the count starts over and nothing is on screen until he swipes.
        sessionCount = 0
        notificationPosted = false
        systemSurfaceActive = false
        pathNote = "overlay"
        if (!liveUpdateBlocked && ReelLiveUpdate.canAttempt(service, statusChipProbe)) {
            // The path is decided now so the first swipe does not swap surfaces mid-session.
            systemSurfaceActive = true
            pathNote = if (statusChipProbe) {
                "live-update probe (posted even though the platform refuses promotion), waiting for the first swipe"
            } else {
                "live-update, waiting for the first swipe"
            }
            postOverlayUpdate { overlayManager.removeOverlay() }
        } else {
            pathNote = "overlay (" + ReelLiveUpdate.blockReason(service) + ")"
            ensureOverlay()
        }
        publishStatus(force = true)
    }

    private fun leaveSupportedApp() {
        if (sessionPkg == null && !overlayManager.isOverlayVisible && !systemSurfaceActive) return
        sessionPkg = null
        sessionCount = 0
        notificationPosted = false
        systemSurfaceActive = false
        lastLiveUpdateState = ReelLiveUpdate.State.ABSENT
        ReelLiveUpdate.cancel(service)
        postOverlayUpdate { overlayManager.removeOverlay() }
        publishStatus(force = true)
    }

    /** Bring up whichever surface owns the counter right now, and only that one. */
    private fun showCounter() {
        if (sessionCount <= 0) {
            // Nothing has been watched in this session yet, so there is no number to put up. The
            // chosen path stays chosen; it just has not posted anything.
            postOverlayUpdate { overlayManager.hideNow() }
            return
        }
        if (!shouldShowCounter()) {
            hideCounter()
            return
        }
        if (systemSurfaceActive) {
            refreshSystemSurface()
            return
        }
        ensureOverlay()
        postOverlayUpdate {
            overlayManager.reelsScrolledThisSession = sessionCount
            overlayManager.binding?.reelCounter?.text = sessionCount.toString()
            overlayManager.showPersistent()
        }
    }

    /**
     * Puts the session count on whichever surface owns it. The notification is posted on the first
     * counted swipe, not when the app opens, so an app he opens and leaves without watching anything
     * never puts a permanent line in the shade.
     */
    private fun publishSessionSurface() {
        if (systemSurfaceActive && statusChipProbe) {
            publishProbeSurface()
            return
        }
        if (systemSurfaceActive) {
            lastLiveUpdateState = if (notificationPosted) {
                ReelLiveUpdate.update(service, sessionCount, statusChipProbe)
            } else {
                notificationPosted = ReelLiveUpdate.post(service, sessionCount, statusChipProbe)
                if (notificationPosted) {
                    lastPromotionCheckMs = System.currentTimeMillis()
                    ReelLiveUpdate.State.PROMOTED
                } else {
                    ReelLiveUpdate.State.ABSENT
                }
            }
            if (notificationPosted) {
                // The system is showing it, so our own drawing goes away entirely.
                postOverlayUpdate { overlayManager.removeOverlay() }
            } else {
                fallBackToOwnDrawing("live update could not be posted")
            }
            publishStatus()
            return
        }
        postOverlayUpdate {
            overlayManager.reelsScrolledThisSession = sessionCount
            overlayManager.binding?.reelCounter?.text = sessionCount.toString()
            if (shouldShowCounter()) {
                overlayManager.showPersistent()
            } else {
                overlayManager.hideNow()
            }
        }
    }

    /**
     * The probe surface: post the count, then look at whether the notification exists at all and let
     * that decide the one surface. The promotion flag is not used here, because One UI shows the
     * notification without ever setting it, and treating that as "not promoted" is what made the
     * chip and our own drawing take turns on his phone.
     */
    private fun publishProbeSurface() {
        val posted = if (notificationPosted) {
            ReelLiveUpdate.update(service, sessionCount, true)
            ReelLiveUpdate.isPosted(service)
        } else {
            ReelLiveUpdate.post(service, sessionCount, true)
        }
        notificationPosted = posted
        lastPromotionCheckMs = System.currentTimeMillis()
        if (posted) {
            lastLiveUpdateState = ReelLiveUpdate.state(service)
            pathNote = "live-update probe, notification posted"
            postOverlayUpdate { overlayManager.removeOverlay() }
        } else {
            lastLiveUpdateState = ReelLiveUpdate.State.ABSENT
            pathNote = "overlay (probe notification not on screen, reposting on the next swipe)"
            ensureOverlay()
            postOverlayUpdate {
                overlayManager.reelsScrolledThisSession = sessionCount
                overlayManager.binding?.reelCounter?.text = sessionCount.toString()
                if (shouldShowCounter()) overlayManager.showPersistent() else overlayManager.hideNow()
            }
        }
        publishStatus()
    }

    /**
     * Promotion is the system's to keep or take back, so its state is re-read rather than assumed. If
     * it was demoted or dismissed mid-session we take the counter back without losing the number.
     */
    private fun refreshSystemSurface() {
        if (!notificationPosted) return
        val now = System.currentTimeMillis()
        if (now - lastPromotionCheckMs < PROMOTION_CHECK_MS) return
        lastPromotionCheckMs = now
        if (statusChipProbe) {
            // Probe: the same rule as the post path, so the two never disagree about the owner.
            if (ReelLiveUpdate.isPosted(service)) {
                lastLiveUpdateState = ReelLiveUpdate.state(service)
                pathNote = "live-update probe, notification posted"
                postOverlayUpdate { overlayManager.removeOverlay() }
            } else {
                lastLiveUpdateState = ReelLiveUpdate.State.ABSENT
                notificationPosted = false
                pathNote = "overlay (probe notification gone, reposting on the next swipe)"
                ensureOverlay()
            }
            return
        }
        lastLiveUpdateState = ReelLiveUpdate.state(service)
        when (lastLiveUpdateState) {
            ReelLiveUpdate.State.PROMOTED -> Unit
            ReelLiveUpdate.State.DEMOTED -> fallBackToOwnDrawing("live update demoted by the system")
            ReelLiveUpdate.State.ABSENT -> fallBackToOwnDrawing("live update gone, dismissed")
        }
    }

    private fun fallBackToOwnDrawing(reason: String) {
        if (!systemSurfaceActive) return
        systemSurfaceActive = false
        notificationPosted = false
        lastLiveUpdateState = ReelLiveUpdate.State.ABSENT
        if (reason.contains("dismissed")) liveUpdateBlocked = true
        ReelLiveUpdate.cancel(service)
        pathNote = "overlay after $reason"
        ensureOverlay()
        postOverlayUpdate {
            // The counter shows the session count everywhere; the day total is a record, not a surface.
            overlayManager.reelsScrolledThisSession = sessionCount
            overlayManager.binding?.reelCounter?.text = sessionCount.toString()
            if (shouldShowCounter()) overlayManager.showPersistent() else overlayManager.hideNow()
        }
        publishStatus(force = true)
    }

    private fun hideCounter() {
        if (systemSurfaceActive) {
            systemSurfaceActive = false
            lastLiveUpdateState = ReelLiveUpdate.State.ABSENT
            ReelLiveUpdate.cancel(service)
        }
        postOverlayUpdate { overlayManager.hideNow() }
    }

    private fun shouldShowCounter(): Boolean =
        isOnDisplayCounter && overlayConfig.shouldShowAtCount(sessionCount)

    private fun postOverlayUpdate(block: () -> Unit) {
        mainHandler.post {
            try {
                block()
            } catch (error: Exception) {
                crashLogger.logNonFatalError(error)
            }
        }
    }

    private fun publishStatus(force: Boolean = false) {
        if (force) {
            lastLiveUpdateState = ReelLiveUpdate.state(service)
            canPostPromotedNote = neth.iecal.curbox.utils.DeviceFacts.canPostPromoted(service)
        }
        ReelDiagnostics.writeStatus(
            linkedMapOf(
                "updatedAtMs" to System.currentTimeMillis().toString(),
                "serviceVersionCode" to neth.iecal.curbox.BuildConfig.VERSION_CODE.toString(),
                "serviceVersionName" to neth.iecal.curbox.BuildConfig.VERSION_NAME,
                "sessionCount" to sessionCount.toString(),
                "todayCount" to todayCount.toString(),
                "switchOn" to isOnDisplayCounter.toString(),
                "checkpointsEnabled" to overlayConfig.checkpointsEnabled.toString(),
                "checkpointInterval" to overlayConfig.checkpointInterval.toString(),
                "positionX" to overlayConfig.positionX.toString(),
                "positionY" to overlayConfig.positionY.toString(),
                "displayRule" to "session-per-app",
                "displayPath" to (if (systemSurfaceActive) "live-update" else "overlay"),
                "pathNote" to pathNote,
                "liveUpdateState" to lastLiveUpdateState.name,
                "canPostPromoted" to canPostPromotedNote,
                "placement" to (if (overlayConfig.useStatusBarPlacement()) "under-status-bar" else "stored"),
                "placementNote" to overlayManager.placementNote,
                "overlayAttached" to overlayManager.isOverlayVisible.toString(),
                "ignoredPackages" to ignored.joinToString(","),
                "lastDecision" to lastDecisionText,
                "lastCountAtMs" to lastCountAtMsAny.toString()
            )
        )
    }
}
