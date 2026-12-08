package neth.iecal.curbox.ui.motion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.children
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.color.MaterialColors
import neth.iecal.curbox.R

/**
 * Segmented selection: the segment that becomes selected pops a hair, and every segment in the
 * group cross-fades its fill between the track and the raised state instead of snapping. The
 * resting colours still come from @color/segment_tint, which is restored when the fade ends.
 */
object MotionSelection {

    fun attach(root: View) {
        if (root is MaterialButtonToggleGroup) attachTo(root)
        if (root is ViewGroup) root.children.forEach { attach(it) }
    }

    private fun attachTo(group: MaterialButtonToggleGroup) {
        if (group.getTag(R.id.motion_wired) != null) return
        group.setTag(R.id.motion_wired, true)
        group.addOnButtonCheckedListener { toggleGroup, checkedId, isChecked ->
            val segment = toggleGroup.findViewById<MaterialButton>(checkedId) ?: return@addOnButtonCheckedListener
            crossFadeFill(segment, isChecked)
            if (isChecked) pop(segment)
        }
    }

    private fun crossFadeFill(button: MaterialButton, checked: Boolean) {
        val context = button.context
        if (HorusMotion.reduceMotion(context)) {
            button.backgroundTintList = AppCompatResources.getColorStateList(context, R.color.segment_tint)
            return
        }
        val target = if (checked) {
            MaterialColors.getColor(
                button,
                com.google.android.material.R.attr.colorSurfaceContainerHighest,
                Color.TRANSPARENT
            )
        } else {
            Color.TRANSPARENT
        }
        val start = if (checked) Color.TRANSPARENT else {
            MaterialColors.getColor(
                button,
                com.google.android.material.R.attr.colorSurfaceContainerHighest,
                Color.TRANSPARENT
            )
        }
        ValueAnimator.ofArgb(start, target).apply {
            duration = HorusMotion.FAST
            interpolator = HorusMotion.standard
            addUpdateListener {
                button.backgroundTintList = ColorStateList.valueOf(it.animatedValue as Int)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    button.backgroundTintList =
                        AppCompatResources.getColorStateList(context, R.color.segment_tint)
                }
            })
            start()
        }
    }

    private fun pop(view: View) {
        if (HorusMotion.reduceMotion(view.context)) return
        view.animate().cancel()
        view.scaleX = 1f
        view.scaleY = 1f
        view.animate()
            .scaleX(HorusMotion.SELECTION_SCALE)
            .scaleY(HorusMotion.SELECTION_SCALE)
            .setDuration(HorusMotion.FAST)
            .setInterpolator(HorusMotion.emphasized)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(HorusMotion.BASE)
                    .setInterpolator(HorusMotion.spring)
                    .start()
            }
            .start()
    }
}
