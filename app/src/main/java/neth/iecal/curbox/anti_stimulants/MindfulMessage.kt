package neth.iecal.curbox.anti_stimulants

import android.annotation.SuppressLint
import android.content.Context.RECEIVER_EXPORTED
import android.content.IntentFilter
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.MindfulMessageConfig
import neth.iecal.curbox.services.BaseBlockingService
import neth.iecal.curbox.ui.overlay.MindfulMessageOverlayManager
import neth.iecal.curbox.utils.getCurrentKeyboardPackageName

class MindfulMessage {

    companion object {
        /**
         * must be provided packagename, duration to display and intent text
         */
        const val ADD_NEW_INTENT = "neth.iecal.curbox.ACTION_NEW_INTENT"
        private const val TARGET_EVENTS_MASK = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED

        /** The ignore list is rebuilt at most this often while window changes arrive. */
        private const val IGNORE_LIST_REFRESH_MS = 1_000L

        /** The status file is rewritten at most this often, so a busy screen cannot thrash the disk. */
        private const val STATUS_PUBLISH_MS = 500L

        /** ...and at least this often while window events keep arriving, so it is never stale. */
        private const val STATUS_HEARTBEAT_MS = 15_000L

        /**
         * Packages that can post window events while he sits in an app without him having opened
         * anything: the Samsung side gesture pad, the Google search box, the assistant.
         */
        private val NOISE_PACKAGES = listOf(
            "android",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.samsung.android.sidegesturepad",
            "com.samsung.android.app.sbrowseredge",
            "com.samsung.android.service.peoplestripe",
            "com.google.android.googlequicksearchbox",
            "com.google.android.apps.googleassistant",
            "com.google.android.googlequicksearchbox.nga",
            "com.google.android.apps.search.assistant",
            "com.google.android.apps.search.assistant.surfaces.voice"
        )
    }
    private lateinit var service: BaseBlockingService
    private lateinit var overlayManager: MindfulMessageOverlayManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var config = MindfulMessageConfig()
    private var appGroups = emptyList<AppGroup>()
    private var currentPkg: String? = null
    private var scheduleJob: kotlinx.coroutines.Job? = null
    private lateinit var dayCounter: MindfulMessageDayCounter
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var ignoredpackages = listOf<String>()
    private var homePkgs = listOf<String>()

    // Everything below is only ever read back through MindfulDiagnostics.
    private var setupAtMs = 0L
    private var setupError: String? = null
    private var ignoredComputedAtMs = 0L
    private var lastPublishMs = 0L
    private var lastEventPkg: String? = null
    private var lastEventType: String? = null
    private var lastEventAtMs = 0L
    private var waitingPkg: String? = null
    private var waitingUntilMs = 0L
    private var lastDrawnAtMs = 0L
    private var drawCount = 0

    private val activeIntents = mutableMapOf<String, Pair<String, Long>>()
    private val intentReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
            if (intent.action == ADD_NEW_INTENT) {
                val pkg = intent.getStringExtra("package_name") ?: return
                val text = intent.getStringExtra("intent_text") ?: return
                val duration = intent.getLongExtra("duration_ms", 0)
                activeIntents[pkg] = Pair(text, System.currentTimeMillis() + duration)
                Log.d("active intent", activeIntents.toString())
            }
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun setup(service: BaseBlockingService) {
        this.service = service
        MindfulDiagnostics.init(service)
        setupAtMs = System.currentTimeMillis()
        setupError = null
        MindfulDiagnostics.record(service.packageName, "setup", "service setup started")

        try {
            this.overlayManager = MindfulMessageOverlayManager(service)
            this.dayCounter = MindfulMessageDayCounter(service)

            val filter = IntentFilter().apply {
                addAction(ADD_NEW_INTENT)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                service.registerReceiver(intentReceiver, filter, RECEIVER_EXPORTED)
            } else {
                service.registerReceiver(intentReceiver, filter)
            }

            ignoredpackages = computeIgnoredPackages()
            homePkgs = computeHomePackages()
            ignoredComputedAtMs = System.currentTimeMillis()

            scope.launch {
                service.dataStoreManager.settings.collectLatest { settings ->
                    config = settings.mindfulMessageConfig
                    appGroups = settings.blockedAppGroups
                    publishStatus()
                }
            }
            MindfulDiagnostics.record(service.packageName, "setup", "service setup finished")
            publishStatus(force = true)
        } catch (t: Throwable) {
            // Left uninitialised, this is the silent-death path: the service keeps running, the
            // counter keeps drawing, and the phrase can never appear. Say so where it can be read.
            setupError = t.javaClass.simpleName + " " + (t.message ?: "")
            MindfulDiagnostics.record(service.packageName, "setup", "SETUP FAILED: $setupError")
            publishStatus(force = true)
            throw t
        }
    }

    private var installedCache: List<String>? = null
    private var installedCachedAt = 0L

    /** Supported apps present on the device. Cached briefly so window events stay cheap. */
    private fun installedSupported(): List<String> {
        val now = System.currentTimeMillis()
        val cached = installedCache
        if (cached != null && now - installedCachedAt < 60_000L) return cached
        val fresh = neth.iecal.curbox.hardcoded.SupportedReelApps.installedPackages(service)
        installedCache = fresh
        installedCachedAt = now
        return fresh
    }

    /**
     * The keyboard can be switched while the service runs, and the package that must be ignored is
     * whichever keyboard is current now, not the one that was current at service start.
     *
     * The rest sit on top of whatever app he is in: the gesture pad along the screen edge, the search
     * box behind the home gesture, the assistant. They post window events while he stays in the app
     * and none of them means he opened another one.
     */
    private fun computeIgnoredPackages(): List<String> = listOf(
        getCurrentKeyboardPackageName(service) ?: "com.google.android.inputmethod.latin",
        service.packageName,
        "com.android.systemui",
        "com.google.android.apps.wellbeing"
    ) + NOISE_PACKAGES

    /**
     * Whatever launcher this phone has, resolved rather than hardcoded so One UI Home, Pixel and a
     * third party launcher are all covered. A launcher is never a target, so it can never start a
     * wait, and its content changes are background noise like any other package's. A real press of
     * home is different: that is a genuine foreground change and does end the visit.
     */
    private fun computeHomePackages(): List<String> = try {
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_HOME)
        service.packageManager.queryIntentActivities(intent, 0)
            .mapNotNull { it.activityInfo?.packageName }
            .distinct()
    } catch (_: Throwable) {
        emptyList()
    }

    private fun refreshIgnoredPackages() {
        val now = System.currentTimeMillis()
        if (now - ignoredComputedAtMs < IGNORE_LIST_REFRESH_MS) return
        ignoredComputedAtMs = now
        homePkgs = computeHomePackages()
        val fresh = computeIgnoredPackages()
        if (fresh == ignoredpackages) return
        ignoredpackages = fresh
        MindfulDiagnostics.record(
            service.packageName,
            "ignore-list",
            "rebuilt: " + fresh.joinToString(",")
        )
        publishStatus(force = true)
    }

    fun onEvent(event: AccessibilityEvent?) {
        if (event == null || (event.eventType and TARGET_EVENTS_MASK) == 0) return

        val pkg = event.packageName?.toString() ?: return
        val eventType = eventTypeName(event.eventType)
        // Only a window state change means a different window came to the front. A content change is
        // a redraw inside a window that is already there, and a package that is not the app in front
        // can post one at any time: the launcher, the gesture pad, the search box, a keyboard.
        val isStateChange = (event.eventType and AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) != 0

        // A window change is the moment the ignore list can have moved: a different keyboard, the
        // system UI coming up, another profile. Rebuild it before the decision, not once at startup.
        if (isStateChange) {
            refreshIgnoredPackages()
        }

        lastEventPkg = pkg
        lastEventType = eventType
        lastEventAtMs = System.currentTimeMillis()
        // Keep the snapshot's "last window event" fresh without writing on every content change.
        publishStatusIfStale(STATUS_HEARTBEAT_MS)

        if (ignoredpackages.contains(pkg)) {
            MindfulDiagnostics.record(
                pkg,
                eventType,
                "ignored package (keyboard, system UI, gesture pad, search box or Horus)"
            )
            return
        }
        if (currentPkg == pkg) return

        activeIntents.entries.removeIf { System.currentTimeMillis() > it.value.second }

        val activeIntent = activeIntents[pkg]
        val targets = config.effectiveSelectedApps(::installedSupported)
        val shouldShowOverlay = activeIntent != null || (config.isActive && targets.contains(pkg))

        if (!shouldShowOverlay) {
            if (currentPkg != null) {
                // Only a genuine foreground change ends a visit. A content change from a package that
                // is not the app in front is noise, and letting it end the visit is what restarted
                // the five minutes over and over, so the phrase never got to appear at all.
                if (!isStateChange) {
                    MindfulDiagnostics.record(
                        pkg,
                        eventType,
                        "background noise: content change from a package that is not in front; wait kept"
                    )
                    return
                }
                val left = currentPkg
                scheduleJob?.cancel()
                clearWaiting()
                currentPkg = null
                MindfulDiagnostics.record(
                    pkg,
                    eventType,
                    if (homePkgs.contains(pkg)) {
                        "wait cancelled: left $left for the home screen"
                    } else {
                        "wait cancelled: left $left for $pkg, which is not a target"
                    }
                )
                mainScope.launch { overlayManager.removeOverlay() }
            } else {
                MindfulDiagnostics.record(
                    pkg,
                    eventType,
                    if (!config.isActive) "skipped: Mindful Messages is off" else "skipped: not a target app"
                )
            }
            publishStatus()
            return
        }

        // Entering a targeted app. Leaving one cancels its pending appearance, so only time spent
        // inside a targeted app counts toward the next gap.
        scheduleJob?.cancel()
        currentPkg = pkg
        if (activeIntent != null) {
            val displayConfig = config.copy(messages = neth.iecal.curbox.utils.LocalizedContext.forApp(service).getString(neth.iecal.curbox.R.string.mindful_intent_overlay, activeIntent.first))
            MindfulDiagnostics.record(pkg, eventType, "intent overlay: $currentPkg")
            mainScope.launch {
                overlayManager.removeOverlay()
                if (Settings.canDrawOverlays(service)) overlayManager.startDisplaying(pkg, displayConfig, appGroups)
            }
        } else {
            mainScope.launch { overlayManager.removeOverlay() }
            scheduleJob = mainScope.launch {
                var firstInVisit = true
                while (true) {
                    // Opening a supported app always brings the first message after exactly five
                    // minutes, whatever the person is doing in it. Only the later gaps are drawn
                    // from the narrowing band.
                    val waitMs = if (firstInVisit) {
                        MindfulMessageSchedule.OPEN_DELAY_MS
                    } else {
                        MindfulMessageSchedule.nextGapMs(dayCounter.count())
                    }
                    firstInVisit = false
                    waitingPkg = pkg
                    waitingUntilMs = System.currentTimeMillis() + waitMs
                    MindfulDiagnostics.record(pkg, "timer", "waiting " + (waitMs / 1000L) + "s for the next message")
                    publishStatus(force = true)
                    delay(waitMs)
                    clearWaiting()
                    if (!Settings.canDrawOverlays(service)) {
                        MindfulDiagnostics.record(pkg, "draw", "not drawn: Display over other apps is off")
                        publishStatus(force = true)
                        continue
                    }
                    dayCounter.increment()
                    overlayManager.startDisplaying(pkg, config, appGroups)
                    drawCount += 1
                    lastDrawnAtMs = System.currentTimeMillis()
                    val shownMs = MindfulMessageSchedule.displayMs()
                    MindfulDiagnostics.record(pkg, "draw", "drawn for " + (shownMs / 1000L) + "s")
                    publishStatus(force = true)
                    delay(shownMs)
                    overlayManager.removeOverlay()
                }
            }
        }
        publishStatus()
    }

    private fun clearWaiting() {
        waitingPkg = null
        waitingUntilMs = 0L
    }

    private fun eventTypeName(eventType: Int): String = when {
        (eventType and AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) != 0 -> "WINDOW_STATE_CHANGED"
        (eventType and AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) != 0 -> "WINDOW_CONTENT_CHANGED"
        else -> "type=" + eventType
    }

    private fun publishStatusIfStale(intervalMs: Long) {
        if (System.currentTimeMillis() - lastPublishMs < intervalMs) return
        publishStatus(force = true)
    }

    /**
     * Everything the diagnostics screen shows about the service side. Rewritten whenever the state
     * that matters changes, throttled so a busy app cannot turn it into a write loop.
     */
    private fun publishStatus(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPublishMs < STATUS_PUBLISH_MS) return
        lastPublishMs = now
        val targets = config.effectiveSelectedApps(::installedSupported)
        val canDraw = try {
            Settings.canDrawOverlays(service)
        } catch (_: Throwable) {
            false
        }
        MindfulDiagnostics.writeStatus(
            linkedMapOf(
                "updatedAtMs" to now.toString(),
                "setupAtMs" to setupAtMs.toString(),
                "setupError" to (setupError ?: "none"),
                "overlayReady" to ::overlayManager.isInitialized.toString(),
                "dayCounterReady" to ::dayCounter.isInitialized.toString(),
                "isActive" to config.isActive.toString(),
                "targets" to targets.joinToString(","),
                "currentPkg" to (currentPkg ?: "none"),
                "waitingPkg" to (waitingPkg ?: "none"),
                "waitingUntilMs" to waitingUntilMs.toString(),
                "lastEventPkg" to (lastEventPkg ?: "none"),
                "lastEventType" to (lastEventType ?: "none"),
                "lastEventAtMs" to lastEventAtMs.toString(),
                "lastDrawnAtMs" to lastDrawnAtMs.toString(),
                "drawCount" to drawCount.toString(),
                "canDrawOverlays" to canDraw.toString(),
                "ignoredPackages" to ignoredpackages.joinToString(","),
                "homePackages" to homePkgs.joinToString(",")
            )
        )
    }

    fun onDestroy() {
        try {
            service.unregisterReceiver(intentReceiver)
        } catch(e: Exception) {}
        scheduleJob?.cancel()
        clearWaiting()
        currentPkg = null
        try {
            overlayManager.removeOverlay()
        } catch (_: Throwable) {
        }
    }
}
