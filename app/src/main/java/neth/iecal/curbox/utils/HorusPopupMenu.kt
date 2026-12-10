package neth.iecal.curbox.utils

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import neth.iecal.curbox.R

/**
 * The app's menus, as a real window instead of a PopupWindow.
 *
 * PopupWindow has no blur API at all, and the only public call that blurs what is behind a
 * card without blurring the whole screen is Window.setBackgroundBlurRadius, which needs a
 * Window. A Dialog gives us one, so the menu can carry a live background blur on Android 12+
 * while keeping the same items, order, click handlers and dismiss behaviour as before.
 *
 * On a device where cross-window blur is off or unsupported, the window is drawn exactly as
 * before: the same fill, sheen and hairline, no blur.
 */
object HorusPopupMenu {

    private const val BLUR_RADIUS_DP = 24
    private const val EDGE_MARGIN_DP = 8
    private const val ANCHOR_GAP_DP = 4
    private const val MAX_WIDTH_DP = 280
    private const val MAX_HEIGHT_FRACTION = 0.6f
    private const val CORNER_DP = 20

    fun show(anchor: View, menu: Menu, onItemClick: (MenuItem) -> Boolean) {
        val context = anchor.context
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val items = ArrayList<MenuItem>(menu.size())
        for (index in 0 until menu.size()) {
            val item = menu.getItem(index)
            if (item.isVisible) items.add(item)
        }
        if (items.isEmpty()) return

        val dialog = Dialog(context, R.style.Theme_Horus_PopupMenu)

        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val check = tintedCheck(context)
        items.forEach { item ->
            val row = LayoutInflater.from(context)
                .inflate(R.layout.view_popup_menu_item, rows, false) as TextView
            row.text = item.title
            if (item.isCheckable && item.isChecked) {
                row.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, check, null)
            }
            if (!item.isEnabled) {
                row.isEnabled = false
                row.alpha = 0.45f
            }
            row.setOnClickListener {
                dialog.dismiss()
                onItemClick(item)
            }
            rows.addView(row)
        }

        // Measured once, unattached, so the card can be narrower than the dialog default and
        // a long list (the category menu) gets a scrolling cap instead of running off screen.
        val maxWidth = dp(MAX_WIDTH_DP)
        rows.measure(
            View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val cardWidth = rows.measuredWidth.coerceIn(minOf(dp(120), maxWidth), maxWidth)
        val availableHeight = anchor.rootView.height
        val maxHeight = (availableHeight * MAX_HEIGHT_FRACTION).toInt()
        val cappedHeight = if (maxHeight > 0 && rows.measuredHeight > maxHeight) maxHeight else -1

        val scroll = ScrollView(context).apply {
            isFillViewport = false
            addView(
                rows,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val card = FrameLayout(context).apply {
            background = ContextCompat.getDrawable(context, R.drawable.bg_popup_card)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(CORNER_DP).toFloat())
                }
            }
            addView(
                scroll,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    if (cappedHeight > 0) cappedHeight else ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        dialog.setContentView(
            card,
            ViewGroup.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        dialog.setCanceledOnTouchOutside(true)

        val window = dialog.window ?: return
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setDimAmount(0f)
        applyBlur(window)

        dialog.show()
        window.setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        val params = window.attributes
        params.gravity = Gravity.TOP or Gravity.START
        window.attributes = params

        card.post {
            if (card.width <= 0 || card.height <= 0) return@post
            val anchorPosition = IntArray(2)
            anchor.getLocationOnScreen(anchorPosition)
            val root = anchor.rootView
            val rootPosition = IntArray(2)
            root.getLocationOnScreen(rootPosition)
            val leftBound = rootPosition[0] + dp(EDGE_MARGIN_DP)
            val rightBound = rootPosition[0] + root.width - dp(EDGE_MARGIN_DP)
            val topBound = rootPosition[1] + dp(EDGE_MARGIN_DP)
            val bottomBound = rootPosition[1] + root.height - dp(EDGE_MARGIN_DP)

            // Right edge of the menu on the right edge of the button: every one of these
            // anchors is a three-dot button at the end of a row.
            val highestX = (rightBound - card.width).coerceAtLeast(leftBound)
            val x = (anchorPosition[0] + anchor.width - card.width).coerceIn(leftBound, highestX)

            var y = anchorPosition[1] + anchor.height + dp(ANCHOR_GAP_DP)
            if (y + card.height > bottomBound) {
                val above = anchorPosition[1] - card.height - dp(ANCHOR_GAP_DP)
                y = if (above >= topBound) above else (bottomBound - card.height).coerceAtLeast(topBound)
            }

            // Window coordinates for a TOP|START gravity window start at the visible frame,
            // not at the display, so the screen position has to be shifted by the frame origin.
            val frame = Rect()
            window.decorView.getWindowVisibleDisplayFrame(frame)
            val updated = window.attributes
            updated.gravity = Gravity.TOP or Gravity.START
            updated.x = x - frame.left
            updated.y = y - frame.top
            window.attributes = updated
        }
    }

    private fun applyBlur(window: Window) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val manager = window.context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        if (!manager.isCrossWindowBlurEnabled) return
        val radius = (BLUR_RADIUS_DP * window.context.resources.displayMetrics.density).toInt()
        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply { blurBehindRadius = radius }
        window.setBackgroundBlurRadius(radius)
    }

    private fun tintedCheck(context: Context): Drawable? {
        val drawable = ContextCompat.getDrawable(context, R.drawable.ic_ui_check)?.mutate() ?: return null
        val value = TypedValue()
        val color = if (context.theme.resolveAttribute(
                com.google.android.material.R.attr.colorPrimary,
                value,
                true
            )
        ) {
            value.data
        } else {
            Color.WHITE
        }
        DrawableCompat.setTint(drawable, color)
        return drawable
    }
}
