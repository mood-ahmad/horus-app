package neth.iecal.curbox.ui.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.R
import neth.iecal.curbox.anti_stimulants.MindfulMessageVariableValues
import neth.iecal.curbox.anti_stimulants.MindfulMessageVariables
import neth.iecal.curbox.data.models.ReelCounterOverlayConfig
import neth.iecal.curbox.hardcoded.MindfulMessageDefaults
import neth.iecal.curbox.hardcoded.ReelAppConfig
import neth.iecal.curbox.utils.MainThread
import neth.iecal.curbox.utils.TimeTools
import neth.iecal.curbox.utils.UsageStatsHelper
import neth.iecal.curbox.databinding.OverlayUsageStatBinding
import neth.iecal.curbox.ui.motion.HorusMotion
import java.util.Locale

class ReelsOverlayManager(
    private val context: Context,
    private val main: MainThread = MainThread.android()
) {

    private var overlayView: View? = null
    var binding: OverlayUsageStatBinding? = null
    var isOverlayVisible = false
        private set

    /**
     * Whether the pill is actually drawn in the window. The window can be up with the pill faded out,
     * which is how a checkpoint hides it, so the two are kept apart: the guard that refuses a second
     * window asks [isOverlayVisible], and whether to draw the pill asks this.
     */
    var isCounterShown = false
        private set
    private var windowManager: WindowManager? = null

    var reelsScrolledThisSession = 0

    /** The package the counter is counting right now; the panel reads its time for the day. */
    var watchedPackage: String? = null

    /** Wall clock of the moment this counter window went up, 0 while none is up. */
    private var sessionStartedAtMs = 0L

    /** The phrase shown last, so the next open cannot repeat it. */
    private var lastPhrase = ""

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val usageHelper = UsageStatsHelper(context)

    /**
     * @param anchoredToTop puts the drawing under the status bar, centred, whatever position the
     * settings carry. The reel counter is the app's Now Bar, and it has one place on the screen.
     */
    fun startDisplaying(
        config: ReelCounterOverlayConfig = ReelCounterOverlayConfig(),
        isVisible: Boolean = true,
        anchoredToTop: Boolean = false
    ) {
        if (overlayView != null || isOverlayVisible) return
        // Building and adding the view happens on the main thread, always: addView builds a ViewRootImpl
        // and its Handler, which throws from a worker thread.
        main.run {
            display(config, isVisible, anchoredToTop)
        }
    }

    /** Whether the drawing is grown to the expanded state, see [toggleExpanded]. */
    var isExpanded = false
        private set

    /**
     * Opens the count into the panel on a tap and closes it on the next one. The window is never
     * re-added and its position never moves: the pill is hidden and the panel drawn in the same
     * wrap_content window, so the app underneath keeps every touch that misses the panel.
     */
    fun toggleExpanded() {
        if (isExpanded) collapsePanel() else expandPanel()
    }

    private fun expandPanel() {
        val b = binding ?: return
        isExpanded = true
        b.reelCounter.visibility = View.GONE
        b.timeElapsedTxt.visibility = View.GONE
        b.counterPanel.visibility = View.VISIBLE
        b.counterPanel.alpha = 0f
        b.counterPanel.animate().alpha(1f).setDuration(HorusMotion.FAST).start()
        b.panelCount.text = reelsScrolledThisSession.toString()
        b.panelWatchTime.text = ""
        b.panelSessionTime.visibility = View.GONE
        b.panelPhrase.text = ""
        loadPanelData()
    }

    private fun collapsePanel() {
        isExpanded = false
        val b = binding ?: return
        b.counterPanel.visibility = View.GONE
        b.reelCounter.visibility = View.VISIBLE
    }

    private data class PanelData(
        val appName: String,
        val watchMs: Long,
        val yesterdayMs: Long,
        val opens: Int,
        val screenTodayMs: Long,
        val screenYesterdayMs: Long,
        val todayByPackage: Map<String, Long>,
        val yesterdayByPackage: Map<String, Long>
    )

    /**
     * Fills the panel from the same source the Mindful Messages overlay uses: the per-app foreground
     * time the tracker already records in app_usage_stats, plus the live session if one is running.
     * Nothing here is estimated: a missing row reads as zero.
     */
    private fun loadPanelData() {
        val pkg = watchedPackage
        val sessionMs = if (sessionStartedAtMs > 0L) {
            (System.currentTimeMillis() - sessionStartedAtMs).coerceAtLeast(0L)
        } else {
            0L
        }
        scope.launch {
            val data = withContext(Dispatchers.IO) {
                runCatching {
                    val today = usageHelper.getForegroundStatsByRelativeDay(0)
                    val yesterday = usageHelper.getForegroundStatsByRelativeDay(1)
                    val reelKeys = ReelAppConfig.reelData.keys
                    val watchMs = if (pkg != null) {
                        today.firstOrNull { it.packageName == pkg }?.totalTime ?: 0L
                    } else {
                        today.filter { it.packageName in reelKeys }.sumOf { it.totalTime }
                    }
                    val yesterdayMs = if (pkg != null) {
                        yesterday.firstOrNull { it.packageName == pkg }?.totalTime ?: 0L
                    } else {
                        yesterday.filter { it.packageName in reelKeys }.sumOf { it.totalTime }
                    }
                    val opens = if (pkg != null) {
                        today.firstOrNull { it.packageName == pkg }?.sessions ?: 0
                    } else {
                        0
                    }
                    PanelData(
                        appName = if (pkg != null) appLabel(pkg)
                        else context.getString(R.string.reel_counter_panel_reel_apps),
                        watchMs = watchMs,
                        yesterdayMs = yesterdayMs,
                        opens = opens,
                        screenTodayMs = today.sumOf { it.totalTime },
                        screenYesterdayMs = yesterday.sumOf { it.totalTime },
                        todayByPackage = today.associate { it.packageName to it.totalTime },
                        yesterdayByPackage = yesterday.associate { it.packageName to it.totalTime }
                    )
                }.getOrNull()
            }
            val b = binding ?: return@launch
            if (!isExpanded) return@launch
            val filled = data ?: PanelData(
                appName = context.getString(R.string.reel_counter_panel_reel_apps),
                watchMs = 0L,
                yesterdayMs = 0L,
                opens = 0,
                screenTodayMs = 0L,
                screenYesterdayMs = 0L,
                todayByPackage = emptyMap(),
                yesterdayByPackage = emptyMap()
            )
            b.panelWatchTime.text = context.getString(
                R.string.reel_counter_panel_watch_time,
                filled.appName,
                TimeTools.formatTime(filled.watchMs.coerceAtLeast(0L), false)
            )
            if (sessionMs > 0L) {
                b.panelSessionTime.visibility = View.VISIBLE
                b.panelSessionTime.text = context.getString(
                    R.string.reel_counter_panel_session,
                    TimeTools.formatTime(sessionMs, false)
                )
            } else {
                b.panelSessionTime.visibility = View.GONE
            }
            b.panelPhrase.text = MindfulMessageVariables.format(
                template = nextPhraseTemplate(),
                values = MindfulMessageVariableValues(
                    appName = filled.appName,
                    appUsageTodayMs = filled.watchMs,
                    appUsageYesterdayMs = filled.yesterdayMs,
                    appOpensToday = filled.opens,
                    screenTimeTodayMs = filled.screenTodayMs,
                    screenTimeYesterdayMs = filled.screenYesterdayMs,
                    liveSessionMs = sessionMs,
                    reelCount = reelsScrolledThisSession,
                    todayUsageByPackage = filled.todayByPackage,
                    yesterdayUsageByPackage = filled.yesterdayByPackage
                ),
                mindfulApps = emptyList(),
                appGroups = emptyList()
            )
        }
    }

    /** One of the built in phrases, never the one shown last time. Tokens are resolved by the caller. */
    private fun nextPhraseTemplate(): String {
        val pool = MindfulMessageDefaults.messagesFor(Locale.getDefault().language)
        if (pool.isEmpty()) return ""
        var picked = pool.random()
        if (pool.size > 1) {
            while (picked == lastPhrase) picked = pool.random()
        }
        lastPhrase = picked
        return picked
    }

    private fun appLabel(pkg: String): String = runCatching {
        val info = context.packageManager.getApplicationInfo(pkg, 0)
        context.packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(pkg)

    // The cutout flag below is API 28 and the app still runs on 26: inlined as a constant it is
    // harmless on the older releases, which ignore it. The suppression has to sit on the function
    // that writes it, which is this one after the main-thread split.
    @SuppressLint("InlinedApi")
    private fun display(config: ReelCounterOverlayConfig, isVisible: Boolean, anchoredToTop: Boolean) {
        binding = OverlayUsageStatBinding.inflate(LayoutInflater.from(context))
        // The window is not up until addView returns. Marking it up here is what latched the counter
        // off for good: a throw from addView left the flag true, and every later show was refused.
        overlayView = binding?.root

        val r = (config.bgColor shr 16) and 0xFF
        val g = (config.bgColor shr 8) and 0xFF
        val b = config.bgColor and 0xFF
        val alpha = (config.bgOpacity * 255 / 100)

        binding?.root?.setBackgroundColor(Color.argb(alpha, r, g, b))
        binding?.reelCounter?.apply {
            visibility = View.VISIBLE
            text = reelsScrolledThisSession.toString()
            textSize = config.textSize
            setTextColor(Color.rgb(
                (config.textColor shr 16) and 0xFF,
                (config.textColor shr 8) and 0xFF,
                config.textColor and 0xFF
            ))
            this.alpha = config.textOpacity / 100f
        }
        binding?.timeElapsedTxt?.visibility = View.GONE
        setCounterVisible(isVisible)

        val dm = context.resources.displayMetrics
        val screenWidth = dm.widthPixels
        val screenHeight = dm.heightPixels

        // A tap has to reach the drawing, so the window is touchable. It is wrap_content, so the
        // area it takes away from the app below is the pill itself and nothing else.
        val flags = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN
        val layoutParams = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (anchoredToTop) {
                // Under the status bar, centred: the place a Now Bar lives. Measured from the
                // status bar's own height, so it is the same distance from the top on every phone
                // and never sits under the clock or the notch.
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = 0
                y = statusBarHeight() + (6 * context.resources.displayMetrics.density).toInt()
            } else {
                gravity = Gravity.TOP or Gravity.START
                x = (screenWidth * config.positionX).toInt()
                // Where he picked in the settings is where the drawing goes, and the picker draws
                // this same widget, so what he sets is what he gets. The one correction is the
                // status bar: nothing may land under the clock or the notch.
                y = (screenHeight * config.positionY).toInt().coerceAtLeast(topInset())
            }
            // The field is API 28 and the app runs on 26. Writing it unguarded threw
            // NoSuchFieldError before addView on 8.0 and 8.1, so the counter never appeared there.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        try {
            main.run {
                windowManager?.addView(overlayView, layoutParams)
            }
        } catch (error: Throwable) {
            // Nothing is on screen, so nothing may stay marked as up, and the next show has to be
            // allowed to try again. Rethrowing leaves the logging exactly where it was.
            isOverlayVisible = false
            isCounterShown = false
            overlayView = null
            binding = null
            throw error
        }
        isOverlayVisible = true
        isCounterShown = isVisible
        sessionStartedAtMs = System.currentTimeMillis()

        overlayView?.setOnClickListener { toggleExpanded() }

        // Anchored to the top there is nothing to measure: the window manager centres it, so the
        // listener that re-centres a dragged pill is not needed.
        if (anchoredToTop) return

        overlayView?.viewTreeObserver?.addOnGlobalLayoutListener(object :
            ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                overlayView?.viewTreeObserver?.removeOnGlobalLayoutListener(this)
                val vw = overlayView?.width ?: 0
                val vh = overlayView?.height ?: 0
                layoutParams.x = ((screenWidth * config.positionX) - vw / 2f)
                    .toInt().coerceIn(0, (screenWidth - vw).coerceAtLeast(0))
                layoutParams.y = ((screenHeight * config.positionY) - vh / 2f)
                    .toInt().coerceIn(topInset(), (screenHeight - vh).coerceAtLeast(0))
                try {
                    main.run {
                        windowManager?.updateViewLayout(overlayView, layoutParams)
                    }
                } catch (_: Exception) {}
            }
        })
    }

    /** The first y a drawing may use: under the status bar, on every phone. */
    private fun topInset(): Int =
        statusBarHeight() + (6 * context.resources.displayMetrics.density).toInt()

    /** The status bar's height, so the drawing sits under it on every phone. */
    private fun statusBarHeight(): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val fromResources = if (id > 0) {
            runCatching { context.resources.getDimensionPixelSize(id) }.getOrDefault(0)
        } else 0
        return if (fromResources > 0) fromResources
        else (24 * context.resources.displayMetrics.density).toInt()
    }

    fun setCounterVisible(isVisible: Boolean) {
        // A hidden counter cannot keep a panel open behind the app's back.
        if (!isVisible && isExpanded) collapsePanel()
        binding?.root?.alpha = if (isVisible) 1f else 0f
        isCounterShown = isVisible
    }

    fun removeOverlay() {
        main.run {
            hide()
        }
    }

    private fun hide() {
        if (overlayView != null && windowManager != null) {
            try {
                main.run {
                    windowManager?.removeView(overlayView)
                }
            } catch (_: Exception) {
                // The window can already be gone when the service is being torn down or its token
                // died with it, and removeView then throws. The state below has to reset either
                // way: leaving it up is what makes the counter refuse to come back.
            }
            overlayView = null
            binding = null
            isOverlayVisible = false
            isCounterShown = false
            isExpanded = false
            sessionStartedAtMs = 0L
        }
    }
}
