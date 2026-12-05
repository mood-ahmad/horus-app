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

        ignoredpackages = listOf(getCurrentKeyboardPackageName(service) ?: "com.google.android.inputmethod.latin",
            service.packageName,
            "com.android.systemui",
            "com.google.android.apps.wellbeing")
        scope.launch {
            service.dataStoreManager.settings.collectLatest { settings ->
                config = settings.mindfulMessageConfig
                appGroups = settings.blockedAppGroups
            }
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

    fun onEvent(event: AccessibilityEvent?) {
        if (event == null || (event.eventType and TARGET_EVENTS_MASK) == 0) return

        val pkg = event.packageName?.toString() ?: return

        if(ignoredpackages.contains(event.packageName.toString()) || currentPkg == event.packageName.toString()) return

        activeIntents.entries.removeIf { System.currentTimeMillis() > it.value.second }

        val activeIntent = activeIntents[pkg]
        val shouldShowOverlay = activeIntent != null || (config.isActive && config.effectiveSelectedApps(::installedSupported).contains(pkg))

        if (!shouldShowOverlay) {
            if (currentPkg != null) {
                scheduleJob?.cancel()
                currentPkg = null
                mainScope.launch { overlayManager.removeOverlay() }
            }
            return
        }
        if (pkg == currentPkg) return

        // Entering a targeted app. Leaving one cancels its pending appearance, so only time spent
        // inside a targeted app counts toward the next gap.
        scheduleJob?.cancel()
        currentPkg = pkg
        if (activeIntent != null) {
            val displayConfig = config.copy(messages = neth.iecal.curbox.utils.LocalizedContext.forApp(service).getString(neth.iecal.curbox.R.string.mindful_intent_overlay, activeIntent.first))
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
                    delay(
                        if (firstInVisit) {
                            MindfulMessageSchedule.OPEN_DELAY_MS
                        } else {
                            MindfulMessageSchedule.nextGapMs(dayCounter.count())
                        }
                    )
                    firstInVisit = false
                    if (!Settings.canDrawOverlays(service)) continue
                    dayCounter.increment()
                    overlayManager.startDisplaying(pkg, config, appGroups)
                    delay(MindfulMessageSchedule.displayMs())
                    overlayManager.removeOverlay()
                }
            }
        }
    }

    fun onDestroy() {
        try {
            service.unregisterReceiver(intentReceiver)
        } catch(e: Exception) {}
        scheduleJob?.cancel()
        overlayManager.removeOverlay()
    }
}
