package neth.iecal.curbox.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import androidx.core.view.doOnLayout
import com.google.android.material.color.MaterialColors
import neth.iecal.curbox.R

/**
 * Soft fade at the top of the screen, like the ChatGPT app: scrolling content
 * goes under the status bar and fades out instead of being cut with a hard
 * edge.
 *
 * Two parts:
 *  - [FadeView] paints a gradient in the screen's own surface colour (true
 *    black in the dark theme, off-white in the light theme) over the status
 *    bar and a few dp below it. It takes no touches.
 *  - [applyTopInset] moves the status bar inset from the activity root to the
 *    screen content. A scroller that starts at the top of its screen keeps the
 *    inset as top padding with clipToPadding off, so the list begins below the
 *    status bar but scrolls under it. Any other screen (pinned header, plain
 *    stacked views) keeps the inset as padding on its root, which is exactly
 *    how it looked before.
 *
 * The inset comes from the real window insets, so it follows any status bar
 * height, display cutout and orientation.
 */
object TopFade {

    /** Tag key used to remember the top inset already applied to a view. */
    private val appliedKey = R.id.fragment_holder

    private const val FADE_EXTRA_DP = 10

    class FadeView(context: Context) : View(context) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var insetPx = 0
        private val extraPx = (FADE_EXTRA_DP * resources.displayMetrics.density).toInt()
        private val surface = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurface,
            Color.BLACK
        )

        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = GONE
        }

        fun setInset(px: Int) {
            if (px == insetPx) return
            insetPx = px
            visibility = if (px > 0) VISIBLE else GONE
            val lp = layoutParams
            if (lp != null) {
                lp.height = px + extraPx
                layoutParams = lp
            }
            rebuild()
        }

        fun heightFor(px: Int): Int = px + extraPx

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rebuild()
        }

        private fun rebuild() {
            val h = height
            if (h <= 0) return
            // Opaque only behind the status bar icons, then a long smooth
            // ease-out so a card scrolling up dissolves instead of being
            // cut by a visible dark band.
            val solidEnd = (insetPx * 0.55f / h).coerceIn(0f, 0.9f)
            val steps = 10
            val colors = IntArray(steps + 2)
            val stops = FloatArray(steps + 2)
            val rgb = surface and 0x00FFFFFF
            colors[0] = rgb or (0xFF shl 24)
            stops[0] = 0f
            for (k in 0..steps) {
                val t = k / steps.toFloat()
                val eased = 1f - t * t * (3f - 2f * t)
                colors[k + 1] = rgb or ((eased * 255f).toInt().coerceIn(0, 255) shl 24)
                stops[k + 1] = solidEnd + (1f - solidEnd) * t
            }
            stops[0] = 0f
            if (stops[1] <= stops[0]) stops[1] = stops[0] + 0.0001f
            paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), colors, stops, Shader.TileMode.CLAMP)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }
    }

    /** The first AppBarLayout anywhere under [root], or null. */
    fun findAppBar(root: View): View? {
        if (root is com.google.android.material.appbar.AppBarLayout) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findAppBar(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    /**
     * Applies [inset] (the status bar height) to the view that owns the screen's title,
     * once that view's layout is known. Safe to call again when the inset changes or
     * when it is applied twice for the same view: the amount applied before is removed
     * first, so a repeated dispatch cannot push the title down twice.
     */
    fun applyTopInset(root: View, inset: Int) {
        if (root !is ViewGroup) return
        root.doOnLayout { applyNow(root, inset) }
    }

    /**
     * The inset goes to whichever view owns the screen's title, and only there.
     *
     * An AppBarLayout never insets itself in this app: no layout sets
     * fitsSystemWindows and nothing listens on the app bar, so skipping screens that
     * have one left the toolbar under the status bar. Padding the root instead pushed
     * the list down while the title row, which is a sibling of the scroller, stayed
     * where it was. So: app bar -> the app bar; title inside the scroller -> the
     * scroller (content keeps running under the status bar, as intended); title row
     * outside the scroller -> the root.
     */
    private fun applyNow(root: ViewGroup, inset: Int) {
        if (inset <= 0) return
        val appBar = findAppBar(root)
        if (appBar != null) {
            padTop(appBar, inset, clipToPadding = false)
            clearTop(root, appBar)
            return
        }
        val first = firstChild(root)
        val target: View =
            if (isScroller(root)) root
            else if (first != null && isScroller(first)) first
            else root
        padTop(target, inset, clipToPadding = isScroller(target))
        clearTop(root, target)
    }

    /** The first child that is not a decorative overlay. */
    private fun firstChild(root: ViewGroup): View? {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child.visibility == View.GONE) continue
            return child
        }
        return null
    }

    private fun padTop(view: View, inset: Int, clipToPadding: Boolean) {
        val applied = view.getTag(appliedKey) as? Int ?: 0
        val base = view.paddingTop - applied
        if (clipToPadding) (view as? ViewGroup)?.clipToPadding = false
        val before = view.paddingTop
        view.setPadding(view.paddingLeft, base + inset, view.paddingRight, view.paddingBottom)
        view.setTag(appliedKey, inset)
        // This runs from inside a layout pass (doOnLayout), and a padding change requested there
        // can be swallowed by the pass that is already running: the screen keeps its old geometry
        // while its padding reads correct. Asking again on the next frame guarantees one pass that
        // sees the new padding, which is exactly what the inset test measures.
        if (view.paddingTop != before) view.post { view.requestLayout() }
    }

    /** Removes an inset this function applied to [root] before, when the inset now belongs elsewhere. */
    private fun clearTop(root: View, except: View) {
        if (root === except) return
        val applied = root.getTag(appliedKey) as? Int ?: 0
        if (applied == 0) return
        root.setPadding(root.paddingLeft, root.paddingTop - applied, root.paddingRight, root.paddingBottom)
        root.setTag(appliedKey, 0)
    }

    private fun isScroller(v: View): Boolean =
        v is androidx.core.widget.NestedScrollView ||
            v is android.widget.ScrollView ||
            v is androidx.recyclerview.widget.RecyclerView ||
            v is android.widget.ListView
}

/**
 * Thin soft fade at the very bottom, in the gap around the floating nav pill.
 * Content scrolling under the pill dissolves into the surface colour instead
 * of showing through. It is short on purpose: opaque only below the pill, then
 * a smooth run of [RAMP_DP] above the pill's bottom edge. It never reaches the
 * cards above the pill.
 */
class BottomFadeView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private var gapPx = 0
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

    /** [gap] = space between the pill's bottom edge and the screen bottom. */
    fun setGap(gap: Int) {
        gapPx = gap
        val h = heightFor(gap)
        val lp = layoutParams
        if (lp != null && lp.height != h) {
            lp.height = h
            layoutParams = lp
        }
        rebuild()
    }

    fun heightFor(gap: Int): Int = gap + (RAMP_DP * density).toInt()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuild()
    }

    private fun rebuild() {
        val h = height
        if (h <= 0) return
        val rgb = surface and 0x00FFFFFF
        // Fully transparent at the top, easing in to solid at the pill's
        // bottom edge, solid below it.
        val solidStart = ((h - gapPx).toFloat() / h).coerceIn(0.05f, 1f)
        val steps = 8
        val colors = IntArray(steps + 2)
        val stops = FloatArray(steps + 2)
        for (k in 0..steps) {
            val t = k / steps.toFloat()
            val eased = t * t * (3f - 2f * t)
            colors[k] = rgb or ((eased * 235f).toInt().coerceIn(0, 255) shl 24)
            stops[k] = solidStart * t
        }
        colors[steps + 1] = rgb or (235 shl 24)
        stops[steps + 1] = 1f
        paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), colors, stops, Shader.TileMode.CLAMP)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    companion object {
        const val RAMP_DP = 22
    }
}
