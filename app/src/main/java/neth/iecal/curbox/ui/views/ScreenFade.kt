package neth.iecal.curbox.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.doOnLayout
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import java.util.Collections
import java.util.WeakHashMap

/**
 * Soft edges for a scrolling screen.
 *
 * A scrolling view is clipped at its own bounds, so where its edge meets the app bar (or the
 * bottom of the screen) the content stops on a hard line. This paints a gradient in the screen's
 * own surface colour over that edge, so the content dissolves into the background instead of
 * being sliced.
 *
 * Opt-in per screen and per edge: a screen asks for [top] and/or [bottom] for the edge it actually
 * shows a hard cut on, and nothing else is touched. The fade sits above the content and below the
 * app bar, takes no touches and is never focusable.
 */
object ScreenFade {

    private const val TOP_RAMP_DP = 18
    private const val BOTTOM_RAMP_DP = 26

    /** Above the content. */
    private const val FADE_LIFT = 1f

    /** Above the fade, so a title is never tinted by it. */
    private const val BAR_LIFT = 2f

    private val topApplied: MutableSet<View> =
        Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val bottomApplied: MutableSet<View> =
        Collections.newSetFromMap(WeakHashMap<View, Boolean>())

    /**
     * Fades the top edge of [screen] under its app bar, so scrolled content dissolves instead of
     * being cut on a line. Safe to call twice; a no-op on a screen with no app bar.
     */
    fun top(screen: View) {
        val host = findHost(screen) ?: return
        val appBar = TopFade.findAppBar(host) ?: return
        if (!topApplied.add(host)) return
        attachTop(host, appBar)
    }

    /** Fades the bottom edge of [screen], where the content runs off the bottom of the screen. */
    fun bottom(screen: View) {
        val host = findHost(screen) ?: return
        if (!bottomApplied.add(host)) return
        attachBottom(host)
    }

    /** The first CoordinatorLayout under [root], which is the stacking parent these screens use. */
    private fun findHost(root: View): CoordinatorLayout? {
        if (root is CoordinatorLayout) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                findHost(root.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun findScroller(root: View): View? {
        if (root is androidx.core.widget.NestedScrollView ||
            root is android.widget.ScrollView ||
            root is RecyclerView ||
            root is android.widget.ListView
        ) {
            return root
        }
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                findScroller(root.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    /** [view]'s bottom edge, measured in [host]'s coordinates. */
    private fun bottomInHost(host: View, view: View): Int {
        var y = view.bottom
        var current: View = view
        while (current !== host) {
            val parent = current.parent as? View ?: break
            if (parent === host) break
            y += parent.top
            current = parent
        }
        return y
    }

    private fun attachTop(host: CoordinatorLayout, appBar: View) {
        val density = host.resources.displayMetrics.density
        val ramp = (TOP_RAMP_DP * density).toInt()
        val fade = FadeView(host.context, fromTop = true)
        fade.setRamp(ramp)
        fade.translationZ = FADE_LIFT
        host.addView(
            fade,
            CoordinatorLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ramp
            ).apply { gravity = Gravity.TOP }
        )
        // The title must stay above the fade even though the fade is lifted over the content.
        appBar.translationZ = maxOf(appBar.translationZ, BAR_LIFT)

        val resize = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val params = fade.layoutParams ?: return@OnLayoutChangeListener
            val height = bottomInHost(host, appBar) + ramp
            if (params.height != height) {
                params.height = height
                fade.layoutParams = params
            }
        }
        appBar.addOnLayoutChangeListener(resize)
        appBar.doOnLayout {
            val params = fade.layoutParams ?: return@doOnLayout
            params.height = bottomInHost(host, appBar) + ramp
            fade.layoutParams = params
        }
    }

    private fun attachBottom(host: CoordinatorLayout) {
        val density = host.resources.displayMetrics.density
        val ramp = (BOTTOM_RAMP_DP * density).toInt()
        val fade = FadeView(host.context, fromTop = false)
        fade.setRamp(ramp)
        fade.translationZ = FADE_LIFT
        host.addView(
            fade,
            CoordinatorLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ramp
            ).apply { gravity = Gravity.BOTTOM }
        )
    }

    /**
     * One gradient edge. [fromTop] paints solid at the top edge and eases out downwards, for a
     * screen cut by its app bar; otherwise it eases in towards the bottom edge.
     */
    private class FadeView(context: Context, private val fromTop: Boolean) : View(context) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var rampPx = 0
        private val surface = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurface,
            Color.BLACK
        )

        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun setRamp(px: Int) {
            if (px == rampPx) return
            rampPx = px
            rebuild()
        }

        override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
            super.onSizeChanged(width, height, oldWidth, oldHeight)
            rebuild()
        }

        private fun rebuild() {
            val h = height
            if (h <= 0) return
            val ramp = rampPx.coerceIn(1, h)
            val rgb = surface and 0x00FFFFFF

            // Everything on the far side of the ramp is solid: behind the app bar at the top, or
            // the last few dp at the bottom. The ramp itself is a smoothstep, so the content fades
            // out instead of ending on a line.
            val solid = ((h - ramp).toFloat() / h).coerceIn(0f, 0.98f)
            val rampLength = 1f - solid

            val samples = 12
            val colors = IntArray(samples + 1)
            val stops = FloatArray(samples + 1)
            for (i in 0..samples) {
                val position = i / samples.toFloat()
                val eased = if (fromTop) {
                    if (position <= solid) {
                        1f
                    } else {
                        val t = (position - solid) / rampLength
                        1f - t * t * (3f - 2f * t)
                    }
                } else {
                    if (position >= solid) {
                        1f
                    } else {
                        val t = position / rampLength
                        t * t * (3f - 2f * t)
                    }
                }
                colors[i] = rgb or ((eased * 255f).toInt().coerceIn(0, 255) shl 24)
                stops[i] = position
            }
            paint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(), colors, stops, Shader.TileMode.CLAMP
            )
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }
    }
}
