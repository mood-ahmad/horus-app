package neth.iecal.curbox.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.ContextCompat
import neth.iecal.curbox.R

/**
 * Notification images. Every notification posts the Horus mark: the small icon is the shield and
 * the C from [R.drawable.ic_stat_horus], which the system tints, and the header image is the logo
 * itself. Without a large icon the system draws the app's launcher icon in the shade header
 * instead, and that is not the mark.
 */
object NotifIcons {

    private const val LARGE_DP = 64

    /** The Horus logo at notification header size. */
    fun large(context: Context): Bitmap {
        val density = context.resources.displayMetrics.density
        val size = (LARGE_DP * density).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        ContextCompat.getDrawable(context, R.drawable.logo)?.let { logo ->
            logo.setBounds(0, 0, size, size)
            logo.draw(canvas)
        }
        return bitmap
    }
}
