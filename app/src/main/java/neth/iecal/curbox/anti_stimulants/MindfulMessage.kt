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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.MindfulMessageConfig
import neth.iecal.curbox.hardcoded.MindfulMessageDefaults
import neth.iecal.curbox.services.BaseBlockingService
import neth.iecal.curbox.ui.overlay.MindfulMessageOverlayManager
import neth.iecal.curbox.utils.getCurrentKeyboardPackageName
import java.util.Locale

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
    private var ignoredpackages = listOf<String>()

    /** The app whose session is running, so one schedule runs at a time. */
    private var sessionPkg: String? = null
    private var sessionJob: Job? = null
    private var lastMessage: String? = null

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
                // Enabled by default: every supported app that is actually installed here.
                if (config.selectedApps.isEmpty()) {
                    val installed = MindfulMessageDefaults.installedSupportedApps(service)
                    if (installed.isNotEmpty()) {
                        config = config.copy(selectedApps = installed)
                        service.dataStoreManager.updateMindfulMessageConfig(config)
                    }
                }
            }
        }
    }

    fun onEvent(event: AccessibilityEvent?) {
        if (event == null || (event.eventType and TARGET_EVENTS_MASK) == 0) return

        val pkg = event.packageName?.toString() ?: return
        if (ignoredpackages.contains(pkg)) return

        activeIntents.entries.removeIf { System.currentTimeMillis() > it.value.second }
        val activeIntent = activeIntents[pkg]

        // An intent the user set from elsewhere shows at once, as before, and holds no schedule.
        if (activeIntent != null) {
            stopSession()
            val displayConfig = config.copy(
                messages = "Your Intent:\n${activeIntent.first}\n\nTime used today: {app_usage_today}"
            )
            if (Settings.canDrawOverlays(service)) {
                overlayManager.startDisplaying(pkg, displayConfig, appGroups)
            }
            return
        }

        val isTarget = config.isActive && config.selectedApps.contains(pkg)
        if (!isTarget) {
            if (sessionPkg != null || overlayManager.isOverlayVisible) stopSession()
            return
        }
        if (sessionPkg != pkg) startSession(pkg)
    }

    /**
     * Runs one app's message schedule. The first message comes five minutes after the app is opened.
     * After that the gap walks down to 30 seconds, back up to five minutes, and keeps oscillating,
     * for as long as the app stays open.
     */
    private fun startSession(pkg: String) {
        stopSession()
        sessionPkg = pkg
        sessionJob = scope.launch {
            delay(MindfulMessageDefaults.FIRST_MESSAGE_DELAY_MS)
            var gap = MindfulMessageDefaults.LONGEST_GAP_MS
            var shrinking = true
            while (isActive) {
                if (!Settings.canDrawOverlays(service)) return@launch
                val message = nextMessage()
                if (overlayManager.isOverlayVisible) {
                    overlayManager.setTemplate(message)
                } else {
                    overlayManager.startDisplaying(pkg, config.copy(messages = message), appGroups)
                }

                delay(gap)
                gap = if (shrinking) {
                    val next = (gap - MindfulMessageDefaults.GAP_STEP_MS)
                        .coerceAtLeast(MindfulMessageDefaults.SHORTEST_GAP_MS)
                    if (next == MindfulMessageDefaults.SHORTEST_GAP_MS) shrinking = false
                    next
                } else {
                    val next = (gap + MindfulMessageDefaults.GAP_STEP_MS)
                        .coerceAtMost(MindfulMessageDefaults.LONGEST_GAP_MS)
                    if (next == MindfulMessageDefaults.LONGEST_GAP_MS) shrinking = true
                    next
                }
            }
        }
    }

    private fun nextMessage(): String {
        // A text the user typed always wins over the built in set.
        if (config.messages.isNotBlank()) return config.messages

        val pool = MindfulMessageDefaults.messagesFor(Locale.getDefault().language)
        if (pool.isEmpty()) return ""
        var picked = pool.random()
        if (pool.size > 1) {
            // Avoid showing the same message twice in a row.
            while (picked == lastMessage) picked = pool.random()
        }
        lastMessage = picked
        return picked
    }

    private fun stopSession() {
        sessionJob?.cancel()
        sessionJob = null
        sessionPkg = null
        if (overlayManager.isOverlayVisible) overlayManager.removeOverlay()
    }

    fun onDestroy() {
        try {
            service.unregisterReceiver(intentReceiver)
        } catch(e: Exception) {}
        stopSession()
    }
}
