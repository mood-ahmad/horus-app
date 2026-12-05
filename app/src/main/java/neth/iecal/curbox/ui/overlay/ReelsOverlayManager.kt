package neth.iecal.curbox.ui.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import neth.iecal.curbox.data.models.ReelCounterOverlayConfig
import neth.iecal.curbox.databinding.OverlayUsageStatBinding

/**
 * The short-form video counter.
 *
 * The view is attached once and kept attached; what the person sees is a flash: [showFor] brings it
 * up, hides it again after [FLASH_MS], and nothing else decides visibility. The previous version tied
 * visibility to whether a reel was currently detected, which left it on screen for a whole session
 * and left it permanently invisible whenever the overlay manager got stuck.
 */
class ReelsOverlayManager(private val context: Context) {

    private var overlayView: View? = null
    var binding: OverlayUsageStatBinding? = null
    var isOverlayVisible = false
        private set
    private var windowManager: WindowManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var hideRunnable: Runnable? = null

    var reelsScrolledThisSession = 0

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
                val vw = root.width
                val vh = root.height
                layoutParams.x = ((screenWidth * config.positionX) - vw / 2f)
                    .toInt().coerceIn(0, (screenWidth - vw).coerceAtLeast(0))
                layoutParams.y = ((screenHeight * config.positionY) - vh / 2f)
                    .toInt().coerceIn(0, (screenHeight - vh).coerceAtLeast(0))
                try {
                    windowManager?.updateViewLayout(root, layoutParams)
                } catch (_: Exception) {}
            }
        })
    }

    /** Bring the counter up and hide it again after [durationMs]. One swipe, one flash. */
    fun showFor(durationMs: Long = FLASH_MS) {
        if (!isOverlayVisible) return
        cancelHide()
        setCounterVisible(true)
        val runnable = Runnable { setCounterVisible(false) }
        hideRunnable = runnable
        mainHandler.postDelayed(runnable, durationMs)
    }

    fun hideNow() {
        cancelHide()
        setCounterVisible(false)
    }

    fun setCounterVisible(isVisible: Boolean) {
        binding?.root?.alpha = if (isVisible) 1f else 0f
    }

    private fun cancelHide() {
        hideRunnable?.let { mainHandler.removeCallbacks(it) }
        hideRunnable = null
    }

    fun removeOverlay() {
        cancelHide()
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

    companion object {
        /** How long the counter stays on screen after a swipe. */
        const val FLASH_MS = 3_000L
    }
}
