package neth.iecal.curbox.ui.motion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible

/**
 * Disclosure rows: the content opens to its measured height and closes back to zero, with the
 * chevron turning in step. Height is animated rather than the view being toggled, so the row
 * below moves with it instead of jumping.
 */
object MotionExpand {

    fun bind(header: View, content: View, chevron: View? = null, expandedDegrees: Float = 180f) {
        header.setOnClickListener { toggle(header, content, chevron, expandedDegrees) }
    }

    fun toggle(header: View, content: View, chevron: View? = null, expandedDegrees: Float = 180f) {
        val context = header.context
        val expanded = content.isVisible
        if (HorusMotion.reduceMotion(context)) {
            content.isVisible = !expanded
            chevron?.rotation = if (expanded) 0f else expandedDegrees
            return
        }
        if (expanded) collapse(content, chevron, expandedDegrees) else expand(content, chevron, expandedDegrees)
    }

    private fun expand(content: View, chevron: View?, expandedDegrees: Float) {
        content.isVisible = true
        val parentWidth = (content.parent as? View)?.width ?: content.width
        content.measure(
            View.MeasureSpec.makeMeasureSpec(parentWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val target = content.measuredHeight
        if (target <= 0) {
            setHeight(content, ViewGroup.LayoutParams.WRAP_CONTENT)
            content.alpha = 1f
            turn(chevron, expandedDegrees)
            return
        }
        setHeight(content, 0)
        content.alpha = 0f
        animateHeight(content, 0, target) {
            setHeight(content, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        content.animate()
            .alpha(1f)
            .setDuration(HorusMotion.BASE)
            .setInterpolator(HorusMotion.standard)
            .start()
        turn(chevron, expandedDegrees)
    }

    private fun collapse(content: View, chevron: View?, expandedDegrees: Float) {
        val from = content.height
        if (from <= 0) {
            content.isVisible = false
            turn(chevron, 0f)
            return
        }
        animateHeight(content, from, 0) {
            content.isVisible = false
            setHeight(content, ViewGroup.LayoutParams.WRAP_CONTENT)
            content.alpha = 1f
        }
        content.animate()
            .alpha(0f)
            .setDuration(HorusMotion.FAST)
            .setInterpolator(HorusMotion.standard)
            .start()
        turn(chevron, 0f)
    }

    private fun animateHeight(view: View, from: Int, to: Int, onEnd: () -> Unit) {
        ValueAnimator.ofInt(from, to).apply {
            duration = HorusMotion.BASE
            // Height is layout, so it takes the settling curve rather than the spring: an
            // overshoot here would clip the content it is opening.
            interpolator = HorusMotion.standard
            addUpdateListener { setHeight(view, it.animatedValue as Int) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = onEnd()
            })
            start()
        }
    }

    private fun setHeight(view: View, height: Int) {
        val params = view.layoutParams ?: return
        params.height = height
        view.layoutParams = params
    }

    private fun turn(chevron: View?, degrees: Float) {
        chevron ?: return
        chevron.animate()
            .rotation(degrees)
            .setDuration(HorusMotion.BASE)
            .setInterpolator(HorusMotion.spring)
            .start()
    }
}
