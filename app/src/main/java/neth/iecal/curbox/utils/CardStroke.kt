package neth.iecal.curbox.utils

import android.app.Dialog
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import androidx.core.content.ContextCompat
import com.google.android.material.shape.MaterialShapeDrawable
import neth.iecal.curbox.R

/**
 * The 1dp card hairline on the surfaces the framework paints itself.
 *
 * A Material alert dialog and a bottom sheet build their background in code as a
 * [MaterialShapeDrawable], which takes a stroke but has no style attribute for one. This puts the
 * same hairline on that surface that every card in the app gets, without replacing the surface,
 * its fill, its shape or its insets.
 */
object CardStroke {

    private const val WIDTH_DP = 1f

    /** A dialog surface: its window background, which Material wraps in an inset. */
    fun on(dialog: Dialog?) {
        val target = dialog ?: return
        val window = target.window ?: return
        val context = target.context
        if (stroke(context, window.background)) return
        stroke(context, window.decorView.background)
    }

    /** A view that paints its own surface, such as the bottom sheet frame. */
    fun on(view: View?) {
        val target = view ?: return
        stroke(target.context, target.background)
    }

    private fun stroke(context: Context, drawable: Drawable?): Boolean {
        when (drawable) {
            is MaterialShapeDrawable -> {
                drawable.setStroke(
                    WIDTH_DP * context.resources.displayMetrics.density,
                    ContextCompat.getColor(context, R.color.card_stroke)
                )
                return true
            }
            is InsetDrawable -> return stroke(context, drawable.drawable)
            is LayerDrawable -> {
                var applied = false
                for (index in 0 until drawable.numberOfLayers) {
                    if (stroke(context, drawable.getDrawable(index))) applied = true
                }
                return applied
            }
        }
        return false
    }
}
