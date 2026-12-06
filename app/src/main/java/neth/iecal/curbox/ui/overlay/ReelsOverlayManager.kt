package neth.iecal.curbox.ui.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import neth.iecal.curbox.data.models.ReelCounterOverlayConfig
import neth.iecal.curbox.databinding.OverlayUsageStatBinding

/**
 * The short-form video counter.
 *
 * The view is attached once and kept attached while he is in a supported app, and it does not hide on
 * a timer: [showPersistent] brings it up and it stays up until he leaves the app. It sits on the line
 * directly under the status bar, clear of the camera cutout, or at the position he dragged it to when
 * he has turned that placement off, and a position he set himself always wins.
 */
class ReelsOverlayManager(private val context: Context) {

    private var overlayView: View? = null
    var binding: OverlayUsageStatBinding? = null
    var isOverlayVisible = false
        private set
    private var windowManager: WindowManager? = null

    var reelsScrolledThisSession = 0

    /** Where the counter ended up and why, for the diagnostics screen. */
    var placementNote = "not placed yet"
        private set
    private var placeFailure = ""
    private var screenWidthPx = 0
    private var screenHeightPx = 0

    @SuppressLint("InlinedApi")
    fun startDisplaying(
        config: ReelCounterOverlayConfig = ReelCounterOverlayConfig(),
        isVisible: Boolean = false
    ) {
        if (overlayView != null || isOverlayVisible) return

        val inflated = OverlayUsageStatBinding.inflate(LayoutInflater.from(context))
        val root = inflated.root

        val r = (config.bgColor shr 16) and 0xFF
        val g = (config.bgColor shr 8) and 0xFF
        val b = config.bgColor and 0xFF
        val alpha = (config.bgOpacity * 255 / 100)

        root.setBackgroundColor(Color.argb(alpha, r, g, b))
        inflated.reelCounter.apply {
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
        inflated.timeElapsedTxt.visibility = View.GONE

        val dm = context.resources.displayMetrics
        val screenWidth = dm.widthPixels
        val screenHeight = dm.heightPixels
        screenWidthPx = screenWidth
        screenHeightPx = screenHeight

        val layoutParams = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or
                    LayoutParams.FLAG_NOT_TOUCHABLE or
                    LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidth * config.positionX).toInt()
            y = (screenHeight * config.positionY).toInt()
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        val manager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (manager == null) return
        windowManager = manager

        // State is only ever set after the window is really there. Setting it first was what left a
        // failed add blocking every later attempt for the rest of the service run.
        try {
            manager.addView(root, layoutParams)
        } catch (_: Throwable) {
            overlayView = null
            binding = null
            isOverlayVisible = false
            windowManager = null
            return
        }
        overlayView = root
        binding = inflated
        isOverlayVisible = true
        setCounterVisible(isVisible)

        root.viewTreeObserver?.addOnGlobalLayoutListener(object :
            ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                root.viewTreeObserver?.removeOnGlobalLayoutListener(this)
                applyPlacement(root, layoutParams, config)
            }
        })
    }

    /**
     * Puts the counter where the config says, and keeps the reason for the diagnostics.
     *
     * This runs when the window is first laid out and again on every settings change, because the
     * placement is a decision about the config: changing the switch while the counter is attached
     * has to move it then, not on the next time he enters the app.
     */
    private fun applyPlacement(root: View, params: LayoutParams, config: ReelCounterOverlayConfig) {
        val vw = root.width
        val vh = root.height
        val useStrip = config.useStatusBarPlacement()
        if (useStrip && placeBelowStatusBar(root, params, vw, vh)) {
            placementNote = "under the status bar (strip " + params.y + "px)"
        } else {
            params.x = ((screenWidthPx * config.positionX) - vw / 2f)
                .toInt().coerceIn(0, (screenWidthPx - vw).coerceAtLeast(0))
            params.y = ((screenHeightPx * config.positionY) - vh / 2f)
                .toInt().coerceIn(0, (screenHeightPx - vh).coerceAtLeast(0))
            placementNote = when {
                !useStrip && config.statusBarPlacement == false ->
                    "stored position (the switch is off)"
                !useStrip ->
                    "stored position (switch never set and this position was moved by hand)"
                else ->
                    "stored position (placement abandoned: " + placeFailure + ")"
            }
        }
        try {
            windowManager?.updateViewLayout(root, params)
        } catch (_: Exception) {}
    }

    /** Re-place the attached counter after a settings change. */
    fun reposition(config: ReelCounterOverlayConfig) {
        val root = overlayView ?: return
        val params = root.layoutParams as? LayoutParams ?: return
        applyPlacement(root, params, config)
    }

    /**
     * Bring the counter up and leave it up. While he is inside a supported app it stays visible; the
     * only things that hide it are leaving the app, the switch being off, or a checkpoint interval.
     */
    fun showPersistent() {
        if (!isOverlayVisible) return
        setCounterVisible(true)
    }

    /**
     * Puts the counter on the same level as the status bar without overlapping anything: one line
     * below the strip, centred, and clear of the camera cutout.
     *
     * Why below the strip and not inside it: the clock and the notification icons are drawn by
     * SystemUI in its own window. An accessibility service can only see that window with
     * FLAG_RETRIEVE_INTERACTIVE_WINDOWS plus a walk of SystemUI's node tree, and even then only nodes
     * carrying text or a content description are visible, so it could never prove the gap between
     * them is free. Covering the clock is worse than sitting one line lower, so this uses the two
     * numbers the system does report exactly - the strip height and the cutout - and takes the safe
     * line under it, the same rule on every device.
     */
    private fun placeBelowStatusBar(root: View, params: LayoutParams, vw: Int, vh: Int): Boolean {
        val dm = context.resources.displayMetrics
        val insets = root.rootWindowInsets
        var stripHeight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && insets != null) {
            insets.getInsets(WindowInsets.Type.statusBars()).top
        } else {
            0
        }
        // An overlay window sometimes reports no insets at all, so the system's own dimension is the
        // second read rather than the fallback for old releases only.
        if (stripHeight <= 0) stripHeight = statusBarHeightPx()
        // A sane strip is a thin band at the top; anything else means we cannot measure it here.
        if (stripHeight <= 0) {
            placeFailure = "no status bar height"
            return false
        }
        if (stripHeight > dm.heightPixels / 4) {
            placeFailure = "status bar height " + stripHeight + "px is not a strip"
            return false
        }

        val y = stripHeight + (2 * dm.density).toInt()
        if (y + vh > dm.heightPixels) {
            placeFailure = "no room below a " + stripHeight + "px strip"
            return false
        }
        if (vw <= 0 || vh <= 0) {
            placeFailure = "counter has no measured size yet"
            return false
        }
        var left = 0
        var right = dm.widthPixels
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && insets != null) {
            val cutout = insets.displayCutout
            if (cutout != null) {
                // A notch can reach below the strip, so a hole that reaches our line still matters.
                val hole = cutout.boundingRects.firstOrNull { it.width() > 0 && it.bottom > y }
                if (hole != null) {
                    if (right - hole.right >= hole.left - left) left = hole.right else right = hole.left
                }
                left = maxOf(left, cutout.safeInsetLeft)
                right = minOf(right, dm.widthPixels - cutout.safeInsetRight)
            }
        }
        val span = (right - left).coerceAtLeast(vw)
        params.x = (left + (span - vw) / 2).coerceAtLeast(0)
        params.y = y
        return true
    }

    private fun statusBarHeightPx(): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) {
            try {
                context.resources.getDimensionPixelSize(id)
            } catch (_: Throwable) {
                0
            }
        } else {
            0
        }
    }

    fun hideNow() {
        setCounterVisible(false)
    }

    fun setCounterVisible(isVisible: Boolean) {
        binding?.root?.alpha = if (isVisible) 1f else 0f
    }

    fun removeOverlay() {
        val view = overlayView
        try {
            if (view != null && windowManager != null) windowManager?.removeView(view)
        } catch (_: Throwable) {
        } finally {
            overlayView = null
            binding = null
            isOverlayVisible = false
        }
    }
}
