package neth.iecal.curbox.utils

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Material's alert dialog with the card hairline on its surface.
 *
 * Material builds the dialog background itself - a MaterialShapeDrawable set on the window, with
 * no stroke attribute in the style system - so the stroke goes on once that surface exists, right
 * after the dialog is created and before it is shown. Everything else is the Material builder,
 * unchanged: same surface, same fill, same radius, same insets.
 */
class HorusAlertDialogBuilder : MaterialAlertDialogBuilder {

    constructor(context: Context) : super(context)

    constructor(context: Context, overrideThemeResId: Int) : super(context, overrideThemeResId)

    override fun create(): AlertDialog {
        val dialog = super.create()
        // The builder holds the MaterialShapeDrawable it just put on the window.
        CardStroke.on(dialog.context, getBackground())
        return dialog
    }
}
