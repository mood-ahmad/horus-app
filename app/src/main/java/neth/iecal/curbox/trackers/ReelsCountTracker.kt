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
    private var lastDateStr = TimeTools.getCurrentDate()
    private var reelCountedCallback: (String) -> Unit = {}

    private val lastCountAtMs = mutableMapOf<String, Long>()
    private var ignored = listOf<String>()

    // Diagnostics only.
    private var lastDecisionText = "none"
    private var lastCountAtMsAny = 0L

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

        ignored = listOf("com.android.systemui",
            service.packageName,
            "com.google.android.apps.wellbeing")
        val db = AppDatabase.getInstance(service)
        this.reelStatsDao = db.reelStatsDao()

        scope.launch {
            service.dataStoreManager.settings.collectLatest { settings ->
                isOnDisplayCounter = settings.isReelCounterOn
                overlayConfig = settings.reelCounterOverlayConfig
                postOverlayUpdate {
                    overlayManager.binding?.reelCounter?.text = todayCount.toString()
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
                if (overlayManager.isOverlayVisible) {
                    postOverlayUpdate { overlayManager.removeOverlay() }
                }
                return
            }

            val detection = reelDetection
            if (detection == null || !detection.pagerFound) {
                hideReelCounter()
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

            ensureOverlay()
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

        val now = System.currentTimeMillis()
        val last = lastCountAtMs[pkg] ?: 0L
        if (now - last < COUNT_COOLDOWN_MS) {
            return decision(false, 0, "cooldown " + (now - last) + "ms")
        }
        lastCountAtMs[pkg] = now
        onReelCounted(pkg, 1)
        return decision(true, 1, "page advanced")
    }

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
        repeat(amount) { reelCountedCallback(packageName) }
        overlayManager.reelsScrolledThisSession = todayCount

        postOverlayUpdate {
            overlayManager.binding?.reelCounter?.text = todayCount.toString()
            if (shouldShowCounter()) {
                overlayManager.showFor()
            } else {
                overlayManager.hideNow()
            }
        }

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
        postOverlayUpdate {
            overlayManager.removeOverlay()
            overlayManager.binding = null
        }
        try { service.unregisterReceiver(refreshReceiver) } catch (_: Exception) {}
    }

    /** Attach the counter if it is not attached yet. It starts hidden; the flash brings it up. */
    private fun ensureOverlay() {
        if (overlayManager.isOverlayVisible) return
        if (!Settings.canDrawOverlays(service)) return
        postOverlayUpdate {
            if (!overlayManager.isOverlayVisible) {
                overlayManager.reelsScrolledThisSession = todayCount
                overlayManager.startDisplaying(overlayConfig, false)
            }
        }
    }

    private fun hideReelCounter() {
        postOverlayUpdate { overlayManager.hideNow() }
    }

    private fun shouldShowCounter(): Boolean =
        isOnDisplayCounter && overlayConfig.shouldShowAtCount(todayCount)

    private fun postOverlayUpdate(block: () -> Unit) {
        mainHandler.post {
            try {
                block()
            } catch (error: Exception) {
                crashLogger.logNonFatalError(error)
            }
        }
    }

    private fun publishStatus() {
        ReelDiagnostics.writeStatus(
            linkedMapOf(
                "updatedAtMs" to System.currentTimeMillis().toString(),
                "todayCount" to todayCount.toString(),
                "switchOn" to isOnDisplayCounter.toString(),
                "checkpointsEnabled" to overlayConfig.checkpointsEnabled.toString(),
                "checkpointInterval" to overlayConfig.checkpointInterval.toString(),
                "positionX" to overlayConfig.positionX.toString(),
                "positionY" to overlayConfig.positionY.toString(),
                "flashMs" to ReelsOverlayManager.FLASH_MS.toString(),
                "overlayAttached" to overlayManager.isOverlayVisible.toString(),
                "ignoredPackages" to ignored.joinToString(","),
                "lastDecision" to lastDecisionText,
                "lastCountAtMs" to lastCountAtMsAny.toString()
            )
        )
    }
}
