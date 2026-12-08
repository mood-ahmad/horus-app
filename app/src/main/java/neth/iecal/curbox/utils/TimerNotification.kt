package neth.iecal.curbox.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*


class TimerNotification(
    private val context: Context,
    private val notificationId: Int = 1001,
    /**
     * Which blocker owns this notification. It goes into the log line, so the next dump names the
     * caller instead of only the emitter, and each blocker has its own id so one blocker's stop
     * cannot wipe another blocker's countdown.
     */
    private val owner: String = "timer"
) {

    enum class TimerState { IDLE, RUNNING, FINISHED }

    private val _timerState = MutableStateFlow(TimerState.IDLE)
    val timerState: StateFlow<TimerState> = _timerState.asStateFlow()

    private val _elapsedMillis = MutableStateFlow(0L)
    val elapsedMillis: StateFlow<Long> = _elapsedMillis.asStateFlow()

    companion object {
        private const val TAG = "NotificationTimerMgr"
        private const val CHANNEL_ID = "TimerNotificationChannel"
    }

    private val notificationManager: NotificationManager by lazy {
        context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    private val notificationBuilder by lazy {
        NotificationCompat.Builder(context.applicationContext, CHANNEL_ID)
            .setSmallIcon(neth.iecal.curbox.R.drawable.ic_stat_horus)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setLargeIcon(neth.iecal.curbox.utils.NotifIcons.large(context.applicationContext))
    }

    private val timerDispatcher = Dispatchers.Default
    private val scope = CoroutineScope(SupervisorJob() + timerDispatcher)
    private var timerJob: Job? = null

    private var currentTimerId = ""

    /**
     * True while our notification is actually in the shade. Every cancel is guarded by this: the
     * screen used to cancel on every stopTimer() call, and stopTimer() runs on paths that repeat
     * several times inside one second, so the same id was cancelled dozens of times a second and
     * the shade flickered.
     */
    @Volatile
    private var notificationPosted = false

    /** What the posted notification currently shows, so a post that changes nothing can be skipped. */
    private var currentTitle: CharSequence = ""
    private var postedTitle: CharSequence? = null
    private var postedCountdown: Boolean? = null
    private var postedEndAt = 0L

    init {
        createNotificationChannel()
    }

    fun startTimer(
        totalMillis: Long,
        isCountdown: Boolean = true,
        title: String = "Timer",
        timerId: String = "focusMode",
        onTickCallback: ((Long) -> Unit)? = null,
        onFinishCallback: (() -> Unit)? = null,
    ) {
        require(totalMillis > 0) { "totalMillis must be > 0" }

        // Prevent duplicate timers, but ONLY if the ID is the same AND it's actively running
        if (currentTimerId == timerId && timerJob?.isActive == true) {
            return
        }

        // Ends the old countdown but leaves the posted notification alone: the post below replaces
        // its content in place. Cancelling here is what put a cancel and a post of the same id a
        // couple of milliseconds apart into the log on every count update, and the shade flickered.
        cancelRunningTimer()

        currentTimerId = timerId
        currentTitle = title
        _timerState.value = TimerState.RUNNING

        // Setup the cached notification UI title
        notificationBuilder.setContentTitle(title)

        timerJob = scope.launch {
            try {
                runTimer(totalMillis, isCountdown, onTickCallback)

                // If it finishes naturally (not cancelled):
                _timerState.value = TimerState.FINISHED
                _elapsedMillis.value = if (isCountdown) 0L else totalMillis

                withContext(Dispatchers.Main) {
                    onFinishCallback?.invoke()
                }

            } catch (e: CancellationException) {
                // Normal cancellation via stopTimer() — ignore
            } catch (e: Exception) {
                Log.e(TAG, "Timer '$timerId' crashed", e)
            } finally {
                if (currentTimerId == timerId) {
                    currentTimerId = ""
                    dismissNotification("finished")
                }
            }
        }
    }

    /** Stops the timer. [reason] names the path in the log, so a dump shows what asked for it. */
    fun stopTimer(reason: String = "stop") {
        cancelRunningTimer()
        dismissNotification(reason)
    }

    /**
     * Ends the countdown and clears its state without touching the shade. Every restart goes
     * through here instead of [stopTimer], so one countdown replacing another is a content change
     * on a notification that stays up, never a cancel followed by a post.
     */
    private fun cancelRunningTimer() {
        timerJob?.cancel()
        timerJob = null
        currentTimerId = ""
        _timerState.value = TimerState.IDLE
        _elapsedMillis.value = 0L
    }

    fun release() {
        stopTimer("release")
        scope.cancel()
    }

    private suspend fun runTimer(
        totalMillis: Long,
        isCountdown: Boolean,
        onTickCallback: ((Long) -> Unit)?
    ) {
        val startTimeRealtime = SystemClock.elapsedRealtime()
        val endTimeRealtime = startTimeRealtime + totalMillis

        // Posted once; the system chronometer renders the ticking time. Re-posting every
        // second makes some devices wake the screen or ambient display on each update.
        showNotification(totalMillis, isCountdown)

        while (currentCoroutineContext().isActive) {
            val now = SystemClock.elapsedRealtime()
            val remainingMillis = endTimeRealtime - now

            if (remainingMillis <= 0) break // Timer finished!

            val displayMillis = if (isCountdown) remainingMillis else (totalMillis - remainingMillis)
            _elapsedMillis.value = displayMillis

            onTickCallback?.let { cb ->
                withContext(Dispatchers.Main) { cb(displayMillis) }
            }

            val sleepTime = remainingMillis % 1000
            delay(if (sleepTime > 0) sleepTime else 1000L)
        }
    }

    private fun showNotification(totalMillis: Long, isCountdown: Boolean) {
        runCatching {
            val now = System.currentTimeMillis()
            val endAt = if (isCountdown) now + totalMillis else now

            // The chronometer draws the seconds itself, so a post only earns its place when the
            // shade would look different: another title, another direction, or an end time that
            // moved by a whole second. A new timer id over the same countdown is not a change,
            // which is why a reel counter that re-arms the same cooldown on every count no longer
            // posts. Without this the counter posted several times a second while he scrolled.
            if (notificationPosted &&
                isCountdown == postedCountdown &&
                currentTitle == postedTitle &&
                kotlin.math.abs(endAt - postedEndAt) < 1_000L
            ) {
                return
            }

            val notification = notificationBuilder
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(isCountdown)
                .setWhen(endAt)
                .build()

            neth.iecal.curbox.utils.NotifLog.post(
                context, notificationManager, notificationId, notification,
                "TimerNotification.show[$owner]"
            )
            notificationPosted = true
            postedTitle = currentTitle
            postedCountdown = isCountdown
            postedEndAt = endAt
        }.onFailure { exception ->
            Log.e(TAG, "Failed to show notification: ${exception.message}", exception)
        }
    }

    /** Cancels only when the notification is actually showing, so a stop with nothing up is a no-op. */
    private fun dismissNotification(reason: String) {
        if (!notificationPosted) return
        notificationPosted = false
        postedTitle = null
        postedCountdown = null
        postedEndAt = 0L
        runCatching {
            neth.iecal.curbox.utils.NotifLog.cancel(
                context, notificationManager, notificationId,
                "TimerNotification.dismiss[$owner:$reason]"
            )
        }
    }

    private fun createNotificationChannel() {
        runCatching {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "App Blocker Timers",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active countdowns for blocked apps"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }
}
