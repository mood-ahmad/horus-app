package neth.iecal.curbox.blockers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import neth.iecal.curbox.Constants
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.AppTimeConfig
import neth.iecal.curbox.data.models.ReelBlocker
import neth.iecal.curbox.data.models.ReelTimeConfig
import neth.iecal.curbox.data.models.ReelCountConfig
import neth.iecal.curbox.data.models.upgradeLegacyConfig
import neth.iecal.curbox.data.db.AppDatabase
import neth.iecal.curbox.hardcoded.ReelAppConfig
import neth.iecal.curbox.services.BaseBlockingService
import neth.iecal.curbox.ui.activity.WarningActivity
import neth.iecal.curbox.utils.TimeTools
import neth.iecal.curbox.utils.activeWindow
import neth.iecal.curbox.utils.TimerNotification
import java.util.Calendar
import neth.iecal.curbox.data.models.effectiveBlockedPackages
import neth.iecal.curbox.data.models.migratedBlockedPackages

class ReelBlocker : BaseBlocker() {

    companion object {
        const val INTENT_ACTION_REFRESH_REEL_BLOCKER = "neth.iecal.curbox.refresh.reelblocker"
        const val INTENT_ACTION_REFRESH_REEL_BLOCKER_COOLDOWN =
            "neth.iecal.curbox.refresh.reelblocker.cooldown"


        /**
         * What the blocker will act on, for the device report. The blocker has a gate the counter
         * does not: a package that is not in this set is never blocked, whatever its detector says.
         */
        @Volatile
        var lastSelectedSummary: String = "not set up yet"
            private set

        /** The selection as the report can see it, from whichever process resolved it last. */
        fun selectionFor(context: Context): String {
            val snap = neth.iecal.curbox.utils.DiagFile.latest(context, "selection")
                ?: return lastSelectedSummary
            return snap.third.trim() + " (" + snap.first + " process, " + snap.second + "s ago)"
        }

        /**
         * Why the blocker is or is not acting, as the report can see it. "active=false" alone cannot be
         * read: the master switch, a temporary disable and hours the clock is outside all look the
         * same, and they are fixed in three different places.
         */
        @Volatile
        var lastGateSummary: String = "not resolved yet"
            private set

        fun gateFor(context: Context): String {
            val snap = neth.iecal.curbox.utils.DiagFile.latest(context, "gate")
                ?: return lastGateSummary
            return snap.third.trim() + " (" + snap.first + " process, " + snap.second + "s ago)"
        }

        /** How often the gate is re-written while events keep coming. */
        private const val GATE_REFRESH_MS = 60_000L

        private const val TARGET_EVENTS_MASK = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_FOCUSED

    }
    private lateinit var service : BaseBlockingService

    private var reelBlockerConfig: ReelBlocker = ReelBlocker(isActive = false)

    /** Packages the blocker acts on, resolved from the config. Empty until [setupBlocker] has run. */
    @Volatile
    private var blockedPackages: Set<String> = emptySet()
    @Volatile
    private var installedPackages: Set<String> = emptySet()
    private var blockedPackagesMigrationAttempted = false
    private var timeBAsedConfig : ReelTimeConfig? = null
    private var countBasedConfig : ReelCountConfig? = null
    private var currentDailyCount: Int = 0
    private var currentCountDate: String? = null
    private var settingsJob: Job? = null
    private var countJob: Job? = null
    
    private val cooldownViewIdsList = mutableMapOf<String, Long>()
    private var lastEventTimeStamp = 0L
    private var lastGateAt = 0L

    private lateinit var notificationManager: TimerNotification

    fun doViewBlockerCheck(
        event: AccessibilityEvent?,
        dynamicComparator: String?,
        isInstagramReelOpenedFromDmInbox: Boolean
    ){
        fun showWarningScreen(viewId: String){
            if(service.isDelayOver(3000)) {
                service.pressBack()

                if (reelBlockerConfig.warningScreenConfig.isWarningDialogHidden) return
                val dialogIntent = Intent(service, WarningActivity::class.java)
                dialogIntent.flags =
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                dialogIntent.putExtra("mode", Constants.WARNING_SCREEN_MODE_VIEW_BLOCKER)
                dialogIntent.putExtra("result_id", viewId)
                dialogIntent.putExtra(
                    "warning_config",
                    Gson().toJson(reelBlockerConfig.warningScreenConfig)
                )
                service.startActivity(dialogIntent)
            }
        }
        // The report has to say why nothing happened, so the gate is written before any of the early
        // returns below, and again whenever the clock crosses into or out of the active hours.
        publishGate(force = false)

        if (event == null || (event.eventType and TARGET_EVENTS_MASK) == 0) return

        if (!reelBlockerConfig.isActive ) {
            return
        }

        val pkg = event.packageName?.toString() ?: return
        if (pkg !in blockedPackages) return
        if (pkg == ReelAppConfig.INSTAGRAM_PACKAGE &&
            isInstagramReelOpenedFromDmInbox &&
            reelBlockerConfig.allowInstagramReelsFromDmInbox
        ) return

        val viewId = pkg

        if (dynamicComparator != null) {
            if (isCooldownActive(viewId)) {
                return
            }

            // The schedule holds the hours the blocker is on. Outside them reels are free; inside
            // them a reel is blocked once a limit is used up, or at once when no limit is set.
            val schedule = timeBAsedConfig ?: return
            if (AppTimeConfig(schedule.isEveryday, schedule.everydayIntervals, schedule.dailyIntervals)
                    .activeWindow() == null
            ) return

            val usageLimit = getDailyReelUsageLimit()
            val countLimit = getDailyReelCountLimit()
            if (usageLimit <= 0 && countLimit <= 0) {
                showWarningScreen(viewId)
                return
            }

            if (usageLimit > 0 && getTodayReelUsageMillis() >= usageLimit * 60_000L) {
                showWarningScreen(viewId)
                return
            }

            ensureCountFlowForToday()
            if (countLimit > 0 && currentDailyCount >= countLimit) {
                showWarningScreen(viewId)
            }
        }
        
        lastEventTimeStamp = SystemClock.uptimeMillis()

    }


    fun applyCooldown(viewId: String, endTime: Long) {
        val now = SystemClock.uptimeMillis()
        // A time that has already passed is not a cooldown; handing it to the timer asks for a
        // negative duration.
        if (endTime <= now) return
        notificationManager.startTimer(totalMillis = endTime - now, timerId = viewId, title = service.getString(R.string.notification_remaining_usage_reels_lockdown))
        cooldownViewIdsList[viewId] = endTime
    }


    fun setupBlocker(service: BaseBlockingService) {
        this.service = service

        notificationManager = TimerNotification(service, 1003, "reel")

        settingsJob?.cancel()
        countJob?.cancel()

        settingsJob = CoroutineScope(Dispatchers.IO).launch {
            service.dataStoreManager.settings.collectLatest { settings ->
                val raw = settings.reelBlockerConfig
                val stored = raw.upgradeLegacyConfig()
                reelBlockerConfig = stored
                if (installedPackages.isEmpty()) {
                    installedPackages = loadInstalledPackages()
                }
                blockedPackages = stored.effectiveBlockedPackages(installedPackages)
                lastSelectedSummary = "active=" + stored.isActive +
                    " selected=" + blockedPackages.size +
                    " of " + installedPackages.size + " installed: " +
                    blockedPackages.sorted().joinToString(", ")
                try {
                    neth.iecal.curbox.utils.DiagFile.write(service, "selection", lastSelectedSummary + "\n")
                } catch (_: Throwable) {
                }
                if (!blockedPackagesMigrationAttempted) {
                    blockedPackagesMigrationAttempted = true
                    // One write carries both migrations: the blocked list, and the schedule's
                    // meaning. Until it lands, every read converts the schedule again, which is
                    // harmless but leaves the stored config saying something the blocker no longer
                    // means.
                    val migrated = stored.migratedBlockedPackages(installedPackages) ?: stored
                    if (migrated != raw) {
                        service.dataStoreManager.updateReelBlockerConfig(migrated)
                    }
                }
                val config = stored.config
                timeBAsedConfig = config?.schedule
                countBasedConfig = config?.reelCount
                publishGate(force = true)
            }
        }

        launchCountFlow(TimeTools.getCurrentDate())
    }

    /**
     * Installed packages, which decide what the migration turns the old exemption list into. If the
     * package manager cannot answer, every supported package counts as installed, so blocking stays
     * on rather than silently turning itself off.
     */
    private fun loadInstalledPackages(): Set<String> = try {
        service.packageManager.getInstalledPackages(0).mapTo(HashSet()) { it.packageName }
    } catch (_: Throwable) {
        ReelAppConfig.reelData.keys
    }

    /**
     * Re-subscribes currentDailyCount to today's row. Room's flow only emits when the
     * queried row changes, so a subscription bound to yesterday's date never sees today's
     * writes — without this, yesterday's cap keeps blocking after midnight.
     */
    private fun ensureCountFlowForToday() {
        val today = TimeTools.getCurrentDate()
        if (today != currentCountDate) {
            currentDailyCount = 0
            launchCountFlow(today)
        }
    }

    private fun launchCountFlow(date: String) {
        countJob?.cancel()
        currentCountDate = date
        val db = AppDatabase.getInstance(service)
        countJob = CoroutineScope(Dispatchers.IO).launch {
            db.reelStatsDao().getCountFlow(date).collectLatest { count ->
                currentDailyCount = count ?: 0
            }
        }
    }

    fun setupReceivers(){
        val filter = IntentFilter().apply {
            addAction(INTENT_ACTION_REFRESH_REEL_BLOCKER)
            addAction(INTENT_ACTION_REFRESH_REEL_BLOCKER_COOLDOWN)
        }
        // Same app, different process: not exported is enough, and it stops any other app on the
        // phone from refreshing the blocker or setting a cooldown.
        ContextCompat.registerReceiver(
            service, refreshReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    fun removeReceivers(){
        service.unregisterReceiver(refreshReceiver)
        notificationManager.release()
        settingsJob?.cancel()
        countJob?.cancel()
    }

    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            when (intent.action) {
                INTENT_ACTION_REFRESH_REEL_BLOCKER -> setupBlocker(service)

                INTENT_ACTION_REFRESH_REEL_BLOCKER_COOLDOWN -> {
                    val interval = intent.getLongExtra(
                        "selected_time",
                        reelBlockerConfig.warningScreenConfig.timeInterval
                    )
                    if (interval <= 0L) return
                    val currentUptime = SystemClock.uptimeMillis()
                    val endTime = if (interval > Long.MAX_VALUE - currentUptime) {
                        Long.MAX_VALUE
                    } else {
                        currentUptime + interval
                    }
                    applyCooldown(
                        intent.getStringExtra("result_id") ?: "xxxxxxxxxxxxxx",
                        endTime
                    )
                }
            }
        }
    }

    private fun isCooldownActive(viewId: String): Boolean {
        val cooldownEnd = cooldownViewIdsList[viewId] ?: return false
        if (SystemClock.uptimeMillis() > cooldownEnd) {
            cooldownViewIdsList.remove(viewId)
            return false
        }
        return true
    }

    /**
     * Writes the reason the blocker is or is not acting, so the report can print it.
     *
     * Recomputed on every settings change and, at most once a minute, while events come in: "outside
     * its active hours" depends on the clock, not only on what he saved, so a value written once at
     * setup would go stale and mislead exactly when it matters.
     */
    private fun publishGate(force: Boolean) {
        if (!::service.isInitialized) return
        val now = System.currentTimeMillis()
        if (!force && now - lastGateAt < GATE_REFRESH_MS) return
        lastGateAt = now
        val stored = reelBlockerConfig
        val schedule = timeBAsedConfig
        val window = schedule?.let {
            AppTimeConfig(it.isEveryday, it.everydayIntervals, it.dailyIntervals).activeWindow(now)
        }
        val text = describeReelGate(
            isActive = stored.isActive,
            temporarilyDisabledUntilMs = stored.temporarilyDisabledUntilMs,
            nowMs = now,
            scheduleLabel = describeSchedule(schedule),
            windowStartMs = window?.startMs,
            windowEndMs = window?.endMs,
            countLimit = getDailyReelCountLimit(),
            usageLimitMinutes = getDailyReelUsageLimit()
        )
        lastGateSummary = text
        try {
            neth.iecal.curbox.utils.DiagFile.write(service, "gate", text + "\n")
        } catch (_: Throwable) {
        }
    }

    /** Reels allowed today. Zero means no count limit is set. */
    private fun getDailyReelCountLimit(): Int {
        val config = countBasedConfig ?: return 0
        val dayOfWeek = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1 // 0=Sunday
        return config.limitFor(dayOfWeek)
    }

    private fun getDailyReelUsageLimit(): Long {
        val config = reelBlockerConfig.config?.usage ?: return 0
        val dayOfWeek = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1
        return config.limitFor(dayOfWeek)
    }

    private fun getTodayReelUsageMillis(): Long = runBlocking {
        AppDatabase.getInstance(service).reelUsageStatsDao()
            .getForDate(TimeTools.getCurrentDate())
            .filter { it.packageName in blockedPackages }
            .sumOf { it.totalTime }
    }


}
