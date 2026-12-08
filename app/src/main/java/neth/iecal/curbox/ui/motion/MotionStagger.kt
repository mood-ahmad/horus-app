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

    /** The list a screen's items live in: the first scroll container, else the root itself. */
    private fun contentContainer(root: View): ViewGroup? {
        val scroll = firstScrollable(root)
        if (scroll != null) {
            val inner = scroll.getChildAt(0)
            if (inner is ViewGroup && inner.childCount > 0) return inner
        }
        return root as? ViewGroup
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
