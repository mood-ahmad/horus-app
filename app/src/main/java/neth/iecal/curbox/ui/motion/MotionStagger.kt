package neth.iecal.curbox.ui.motion

import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import androidx.core.widget.NestedScrollView
import android.widget.ScrollView

/**
 * Content entrance: the cards and rows of a screen fade in and rise a little, one after the next
 * rather than all at once. The first [HorusMotion.STAGGER_MAX_STEPS] items carry the wave; the
 * rest arrive with the last step so a long list does not queue for a second.
 */
object MotionStagger {

    fun play(root: View) {
        val context = root.context
        if (HorusMotion.reduceMotion(context)) return
        val container = contentContainer(root) ?: return
        root.post {
            var step = 0
            container.children.forEach { child ->
                if (child.visibility != View.VISIBLE) return@forEach
                if (step > HorusMotion.STAGGER_MAX_STEPS) {
                    child.alpha = 1f
                    child.translationY = 0f
                    return@forEach
                }
                child.alpha = 0f
                child.translationY = HorusMotion.px(context, HorusMotion.RISE_DP)
                child.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(step * HorusMotion.STAGGER)
                    .setDuration(HorusMotion.BASE)
                    .setInterpolator(HorusMotion.standard)
                    .start()
                step++
            }
        }
    }

    /**
     * The list a screen's items live in, or null when the screen has no list to stagger.
     *
     * It must never fall back to the screen root: the root's own children are the screen's
     * chrome - the title row, the empty state, the floating action button - and a title that
     * starts at zero alpha and twelve dp low, waiting its turn in the wave, is the title being
     * drawn in the wrong place. Only real list items move.
     */
    private fun contentContainer(root: View): ViewGroup? {
        val scroll = firstScrollable(root) ?: return null
        val inner = scroll.getChildAt(0)
        return if (inner is ViewGroup && inner.childCount > 0) inner else null
    }

    private fun firstScrollable(view: View): ViewGroup? {
        // Two separate checks, not one: Kotlin does not narrow `is A || is B` to a common
        // supertype, so the combined condition left the return type as View.
        if (view is NestedScrollView) return view
        if (view is ScrollView) return view
        if (view is ViewGroup) {
            for (child in view.children) {
                firstScrollable(child)?.let { return it }
            }
        }
        return null
    }
}
