package neth.iecal.curbox.ui.motion

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import com.google.android.material.button.MaterialButton
import neth.iecal.curbox.R

/**
 * iOS press feel: the control shrinks a few percent under the finger and springs back on release.
 * Applied to every filled button in a screen, which is where a ripple reads as a splash on a
 * surface rather than as a press.
 */
object MotionPress {

    fun attach(root: View) {
        if (root is MaterialButton) attachTo(root)
        if (root is ViewGroup) root.children.forEach { attach(it) }
    }

    /**
     * A row or card inside a list. Lighter than a button, because a row is a larger surface and
     * the same percentage would read as a jump, and attached only to the row itself so a switch
     * or button inside the row keeps its own feedback.
     */
    fun attachRow(view: View) {
        if (view.getTag(R.id.motion_wired) != null) return
        if (!view.isClickable && !view.hasOnClickListeners()) return
        view.setTag(R.id.motion_wired, true)
        val context = view.context
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!HorusMotion.reduceMotion(context)) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(HorusMotion.ROW_PRESS_SCALE)
                            .scaleY(HorusMotion.ROW_PRESS_SCALE)
                            .setDuration(HorusMotion.FAST)
                            .setInterpolator(HorusMotion.standard)
                            .start()
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!HorusMotion.reduceMotion(context)) {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(HorusMotion.BASE)
                            .setInterpolator(HorusMotion.spring)
                            .start()
                    }
                }
            }
            false
        }
    }

    /** Every row currently in a list, plus every row it builds later. */
    fun attachRecycler(recycler: androidx.recyclerview.widget.RecyclerView) {
        for (i in 0 until recycler.childCount) attachRow(recycler.getChildAt(i))
        recycler.addOnChildAttachStateChangeListener(
            object : androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) {
                    attachRow(view)
                }

                override fun onChildViewDetachedFromWindow(view: View) = Unit
            }
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTo(button: MaterialButton) {
        if (button.getTag(R.id.motion_wired) != null) return
        button.setTag(R.id.motion_wired, true)
        val context = button.context
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!HorusMotion.reduceMotion(context)) {
                        view.animate().cancel()
                        view.animate()
                            .scaleX(HorusMotion.PRESS_SCALE)
                            .scaleY(HorusMotion.PRESS_SCALE)
                            .setDuration(HorusMotion.FAST)
                            .setInterpolator(HorusMotion.standard)
                            .start()
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!HorusMotion.reduceMotion(context)) {
                        view.animate().cancel()
                        view.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(HorusMotion.BASE)
                            .setInterpolator(HorusMotion.spring)
                            .start()
                    }
                }
            }
            false
        }
    }
}
