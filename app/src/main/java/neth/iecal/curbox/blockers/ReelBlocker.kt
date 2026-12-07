package neth.iecal.curbox.blockers

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Context.RECEIVER_EXPORTED
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import neth.iecal.curbox.Constants
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.ReelBlocker
import neth.iecal.curbox.data.models.ReelTimeConfig
import neth.iecal.curbox.data.models.ReelCountConfig
import neth.iecal.curbox.data.models.upgradeLegacyConfig
import neth.iecal.curbox.data.db.AppDatabase
import neth.iecal.curbox.hardcoded.ReelAppConfig
import neth.iecal.curbox.services.BaseBlockingService
import neth.iecal.curbox.ui.activity.WarningActivity
import neth.iecal.curbox.utils.TimeTools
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

            val endAllowedMillis = getEndTimeInMillis()
            if (endAllowedMillis == null) {
                showWarningScreen(viewId)
                return
            }

            val usageLimit = getDailyReelUsageLimit()
            if (usageLimit > 0 && getTodayReelUsageMillis() >= usageLimit * 60_000L) {
                showWarningScreen(viewId)
                return
            }

            ensureCountFlowForToday()
            val limit = getDailyReelCountLimit()
            if (limit != null && limit > 0 && currentDailyCount >= limit) {
                showWarningScreen(viewId)
            }
        }
        
        lastEventTimeStamp = SystemClock.uptimeMillis()

    }


    fun applyCooldown(viewId: String, endTime: Long) {
        notificationManager.startTimer(totalMillis = endTime - SystemClock.uptimeMillis(), timerId = viewId, title = service.getString(R.string.notification_remaining_usage_reels_lockdown))
        cooldownViewIdsList[viewId] = endTime
    }


    fun setupBlocker(service: BaseBlockingService) {
        this.service = service

        notificationManager = TimerNotification(service)

        settingsJob?.cancel()
        countJob?.cancel()

        settingsJob = CoroutineScope(Dispatchers.IO).launch {
            service.dataStoreManager.settings.collectLatest { settings ->
                val stored = settings.reelBlockerConfig.upgradeLegacyConfig()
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
                    stored.migratedBlockedPackages(installedPackages)
                        ?.let { service.dataStoreManager.updateReelBlockerConfig(it) }
                }
                val config = stored.config
                timeBAsedConfig = config?.schedule
                countBasedConfig = config?.reelCount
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

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun setupReceivers(){
        val filter = IntentFilter().apply {
            addAction(INTENT_ACTION_REFRESH_REEL_BLOCKER)
            addAction(INTENT_ACTION_REFRESH_REEL_BLOCKER_COOLDOWN)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            service.registerReceiver(refreshReceiver, filter, RECEIVER_EXPORTED)
        } else {
            service.registerReceiver(refreshReceiver, filter)
        }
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

    private fun getDailyReelCountLimit(): Int? {
        val config = countBasedConfig ?: return null
        if (config.isDailyUniform) {
            return config.uniformLimit
        } else {
            val calendar = Calendar.getInstance()
            val dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK) - 1 // 0=Sunday, 1=Monday...
            return config.dailyLimits[dayOfWeek]
        }
    }

    private fun getDailyReelUsageLimit(): Long {
        val config = reelBlockerConfig.config?.usage ?: return 0
        if (config.isDailyUniform) return config.uniformLimit
        val dayOfWeek = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1
        return config.dailyLimits[dayOfWeek]
    }

    private fun getTodayReelUsageMillis(): Long = runBlocking {
        AppDatabase.getInstance(service).reelUsageStatsDao()
            .getForDate(TimeTools.getCurrentDate())
            .filter { it.packageName in blockedPackages }
            .sumOf { it.totalTime }
    }

    /**
     * @return null if reels is not currently allowed by time config, or the end time in uptimeMillis if allowed.
     */
    private fun getEndTimeInMillis(): Long? {

        if(timeBAsedConfig==null) return null
        val calendar = Calendar.getInstance()
        val currentHour = calendar.get(Calendar.HOUR_OF_DAY)
        val currentMinute = calendar.get(Calendar.MINUTE)
        val currentMinutes = TimeTools.convertToMinutesFromMidnight(currentHour, currentMinute)

        val dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK) - 1 // 0=Sunday, 1=Monday...

        val intervals = if (timeBAsedConfig!!.isEveryday) {
            timeBAsedConfig!!.everydayIntervals
        } else {
            timeBAsedConfig!!.dailyIntervals[dayOfWeek] ?: emptyList()
        }

        intervals.forEach { interval ->
            val startMinutes = TimeTools.convertToMinutesFromMidnight(interval.startHour, interval.startMinute)
            val endMinutes = TimeTools.convertToMinutesFromMidnight(interval.endHour, interval.endMinute)

            if (startMinutes <= endMinutes) {
                if (currentMinutes in startMinutes until endMinutes) {
                    val remainingMins = endMinutes - currentMinutes
                    return SystemClock.uptimeMillis() + (remainingMins * 60 * 1000L)
                }
            } else {
                // cross midnight
                if (currentMinutes >= startMinutes || currentMinutes < endMinutes) {
                    val remainingMins = if (currentMinutes >= startMinutes) {
                        (1440 - currentMinutes) + endMinutes
                    } else {
                        endMinutes - currentMinutes
                    }
                    return SystemClock.uptimeMillis() + (remainingMins * 60 * 1000L)
                }
            }
        }
        return null
    }

}
