package neth.iecal.curbox.ui.motion

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import neth.iecal.curbox.R
import neth.iecal.curbox.utils.CardStroke

/**
 * Sheet presentation: the grabber, and the top padding that keeps content clear of it. The slide,
 * the scrim fade, the rounded top corners and drag-to-dismiss come from the sheet theme and the
 * Material behaviour; this only adds the handle that tells the user the sheet can be dragged.
 */
object MotionSheet {

    private const val GRABBER_HEIGHT_DP = 4f
    private const val GRABBER_WIDTH_DP = 36f
    private const val GRABBER_TOP_DP = 8f
    private const val GRABBER_BOTTOM_DP = 8f

    fun decorate(dialog: BottomSheetDialog) {
        val sheet = dialog.findViewById<FrameLayout>(
            com.google.android.material.R.id.design_bottom_sheet
        ) ?: return
        // The sheet paints its own surface, so the card hairline goes on it directly.
        CardStroke.on(sheet)
        if (sheet.getTag(R.id.motion_wired) != null) return
        sheet.setTag(R.id.motion_wired, true)

        val context = sheet.context
        val content = if (sheet.childCount > 0) sheet.getChildAt(0) else null
        content?.setPadding(
            content.paddingLeft,
            content.paddingTop + HorusMotion.px(context, GRABBER_HEIGHT_DP + GRABBER_TOP_DP + GRABBER_BOTTOM_DP).toInt(),
            content.paddingRight,
            content.paddingBottom
        )

        val handleColor = MaterialColors.getColor(
            sheet,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            0x66FFFFFF
        )
        val grabber = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = HorusMotion.px(context, GRABBER_HEIGHT_DP / 2f)
                setColor(handleColor)
                this.alpha = 0x66
            }
            layoutParams = FrameLayout.LayoutParams(
                HorusMotion.px(context, GRABBER_WIDTH_DP).toInt(),
                HorusMotion.px(context, GRABBER_HEIGHT_DP).toInt()
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = HorusMotion.px(context, GRABBER_TOP_DP).toInt()
            }
        }
        sheet.addView(grabber)
    }
}
