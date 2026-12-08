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
import neth.iecal.curbox.data.models.ReelCounterOverlayConfig
import neth.iecal.curbox.utils.MainThread
import neth.iecal.curbox.databinding.OverlayUsageStatBinding
import neth.iecal.curbox.ui.motion.HorusMotion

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
     * Grows the count on a tap and shrinks it on the next one. The same window, the same number:
     * the expansion is a scale on the view, so nothing is re-added and the position never moves.
     */
    fun toggleExpanded() {
        isExpanded = !isExpanded
        val view = binding?.reelCounter ?: return
        val scale = if (isExpanded) EXPANDED_SCALE else 1f
        view.animate().scaleX(scale).scaleY(scale)
            .setDuration(HorusMotion.FAST)
            .setInterpolator(HorusMotion.standard)
            .start()
    }

    private companion object {
        const val EXPANDED_SCALE = 1.6f
    }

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
        }
    }
}
