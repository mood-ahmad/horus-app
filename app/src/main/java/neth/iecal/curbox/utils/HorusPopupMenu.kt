package neth.iecal.curbox.utils

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.AnimationUtils
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import neth.iecal.curbox.R

/**
 * The app's menus, drawn as an overlay inside the activity's own window.
 *
 * They used to be a Dialog, which bought a real Window and with it the only public way to ask the
 * platform to blur what is behind a card. That request does nothing on his phone: cross-window blur
 * reports itself enabled, the window is created with FLAG_BLUR_BEHIND and a radius, and no blur is
 * composited. So the blur is not asked for any more. The overlay draws it itself, the same way the
 * floating nav pill does: the content behind is recorded into a RenderNode, the node is given a
 * RenderEffect blur, and the card sits on top of it with a light scrim between them. That is an
 * app-side draw on a canvas the app owns, so there is nothing left for the platform to decline.
 *
 * Below API 31 there is no RenderEffect, so the card falls back to its opaque fill and the scrim:
 * the menu is legible without a blur, and the blur is only ever an improvement on top.
 *
 * The card is sized and positioned before the overlay is attached, so the first frame it is drawn
 * in is the right one. A window that was shown at the default top-start corner and moved afterwards
 * was visible travelling across the screen, which is what his recording caught.
 */
object HorusPopupMenu {

    /** Blur behind the card: the text behind has to be unreadable while the shapes still read. */
    private const val BLUR_RADIUS_DP = 26
    private const val EDGE_MARGIN_DP = 8
    private const val ANCHOR_GAP_DP = 4
    private const val MAX_WIDTH_DP = 280
    private const val MAX_HEIGHT_FRACTION = 0.6f
    private const val CORNER_DP = 20

    /** Light scrim: enough to separate the menu from the page, not enough to black it out. */
    private const val SCRIM_COLOR = 0x33000000

    private const val ENTER_MS = 160L
    private const val EXIT_MS = 110L

    fun show(anchor: View, menu: Menu, onItemClick: (MenuItem) -> Boolean) {
        val context = anchor.context
        val activity = context.findActivity() ?: return
        val decor = activity.window?.decorView as? ViewGroup ?: return
        val content = decor.findViewById<View>(android.R.id.content) ?: return
        val component = activity as? ComponentActivity
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val items = ArrayList<MenuItem>(menu.size())
        for (index in 0 until menu.size()) {
            val item = menu.getItem(index)
            if (item.isVisible) items.add(item)
        }
        if (items.isEmpty()) return

        val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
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
            rows.addView(row)
        }

        // Measured once, unattached, so the card can be narrower than a dialog default and a long
        // list (the category menu) gets a scrolling cap instead of running off screen.
        val maxWidth = dp(MAX_WIDTH_DP)
        rows.measure(
            View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val cardWidth = rows.measuredWidth.coerceIn(minOf(dp(120), maxWidth), maxWidth)
        val maxHeight = (content.height * MAX_HEIGHT_FRACTION).toInt()
        val cappedHeight = if (maxHeight > 0 && rows.measuredHeight > maxHeight) maxHeight else -1
        val cardHeight = if (cappedHeight > 0) cappedHeight else rows.measuredHeight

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

        val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val card = FrameLayout(context).apply {
            background = ContextCompat.getDrawable(
                context,
                if (canBlur) R.drawable.bg_popup_card else R.drawable.bg_popup_card_solid
            )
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
            isClickable = true
            setOnClickListener { }
        }

        val overlay = FrameLayout(context).apply {
            isClickable = true
            isFocusable = false
        }

        // The blurred backdrop sits under everything else in the overlay. It is created only where
        // RenderEffect exists; below that the card's opaque fill and the scrim carry the menu.
        val backdrop: View? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            blurBackdrop(context, content, dp(BLUR_RADIUS_DP))
        } else {
            null
        }
        if (backdrop != null) {
            overlay.addView(backdrop, FrameLayout.LayoutParams(MATCH, MATCH))
        }

        val scrim = View(context).apply {
            background = ColorDrawable(SCRIM_COLOR)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        overlay.addView(scrim, FrameLayout.LayoutParams(MATCH, MATCH))

        // Position is known before the overlay is attached: the rows are measured above and the
        // anchor is already laid out because the menu was opened by tapping it.
        val targetLeft = cardLeft(anchor, decor, cardWidth, dp(EDGE_MARGIN_DP))
        val targetTop = cardTop(anchor, decor, cardHeight, dp(EDGE_MARGIN_DP), dp(ANCHOR_GAP_DP))
        overlay.addView(
            card,
            FrameLayout.LayoutParams(cardWidth, cardHeight).apply {
                leftMargin = targetLeft
                topMargin = targetTop
            }
        )

        var dismissed = false
        var dismissAction: () -> Unit = {}

        val back = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                dismissAction()
            }
        }

        fun detach() {
            dismissed = true
            back.isEnabled = false
            component?.onBackPressedDispatcher?.removeCallback(back)
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        }

        dismissAction = {
            if (!dismissed) {
                dismissed = true
                back.isEnabled = false
                component?.onBackPressedDispatcher?.removeCallback(back)
                card.animate()
                    .alpha(0f)
                    .scaleX(0.96f)
                    .scaleY(0.96f)
                    .setDuration(EXIT_MS)
                    .withEndAction { (overlay.parent as? ViewGroup)?.removeView(overlay) }
                    .start()
                scrim.animate().alpha(0f).setDuration(EXIT_MS).start()
            }
        }

        items.forEachIndexed { index, item ->
            rows.getChildAt(index).setOnClickListener {
                // A click is an action, not a dismissal: the overlay goes at once so the action can
                // open whatever it opens without a menu animating out over it.
                detach()
                onItemClick(item)
            }
        }

        overlay.setOnClickListener { dismissAction() }

        decor.addView(overlay, FrameLayout.LayoutParams(MATCH, MATCH))
        component?.onBackPressedDispatcher?.addCallback(component, back)

        // Enter: fades and scales from the button's own corner, which is where the card already is.
        card.alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        card.pivotX = cardWidth.toFloat()
        card.pivotY = 0f
        scrim.alpha = 0f
        val enter = AnimationUtils.loadInterpolator(context, R.interpolator.horus_standard)
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(ENTER_MS)
            .setInterpolator(enter)
            .start()
        scrim.animate().alpha(1f).setDuration(ENTER_MS).setInterpolator(enter).start()

        // If the screen goes away under the overlay, the overlay goes with it.
        overlay.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                back.isEnabled = false
                component?.onBackPressedDispatcher?.removeCallback(back)
            }
        })
    }

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

    /**
     * The blur the platform would not draw: [content] is recorded into a RenderNode, the node gets
     * a RenderEffect blur, and the overlay draws the node. Nothing here asks a window manager for
     * anything, so nothing can be quietly declined.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun blurBackdrop(context: Context, content: View, radius: Int): View =
        BlurBackdrop(context, content, radius.toFloat())

    @RequiresApi(Build.VERSION_CODES.S)
    private class BlurBackdrop(
        context: Context,
        private val content: View,
        private val blurRadius: Float
    ) : View(context) {

        private val node = RenderNode("popup-menu-backdrop")

        init {
            setWillNotDraw(false)
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            if (width <= 0 || height <= 0) return
            if (content.width <= 0 || content.height <= 0) return
            val recording = node.beginRecording(width, height)
            // The content sits at the same place in the window as this view, so the only offset is
            // the difference between the two origins.
            recording.translate((content.left - left).toFloat(), (content.top - top).toFloat())
            content.draw(recording)
            node.endRecording()
            node.setRenderEffect(
                RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP)
            )
            canvas.drawRenderNode(node)
        }
    }

    /**
     * Where the card's left edge goes, in [decor]'s coordinates. Every one of these anchors is a
     * three-dot button at the end of a row, so the card's right edge lines up with the button's
     * right edge and is then clamped inside the visible frame.
     */
    private fun cardLeft(anchor: View, decor: View, width: Int, edge: Int): Int {
        val anchorPosition = IntArray(2)
        anchor.getLocationOnScreen(anchorPosition)
        val origin = IntArray(2)
        decor.getLocationOnScreen(origin)
        val frame = visibleFrame(anchor)
        val leftBound = frame.left + edge
        val rightBound = frame.right - edge
        val highestX = (rightBound - width).coerceAtLeast(leftBound)
        val x = (anchorPosition[0] + anchor.width - width).coerceIn(leftBound, highestX)
        return x - origin[0]
    }

    /**
     * Where the card's top edge goes: under the anchor, or above it when there is no room below,
     * and never outside the visible frame.
     */
    private fun cardTop(anchor: View, decor: View, height: Int, edge: Int, gap: Int): Int {
        val anchorPosition = IntArray(2)
        anchor.getLocationOnScreen(anchorPosition)
        val origin = IntArray(2)
        decor.getLocationOnScreen(origin)
        val frame = visibleFrame(anchor)
        val topBound = frame.top + edge
        val bottomBound = frame.bottom - edge
        var y = anchorPosition[1] + anchor.height + gap
        if (y + height > bottomBound) {
            val above = anchorPosition[1] - height - gap
            y = if (above >= topBound) above else (bottomBound - height).coerceAtLeast(topBound)
        }
        return y - origin[1]
    }

    /** The area the window can be seen in, in screen coordinates. */
    private fun visibleFrame(anchor: View): Rect {
        val frame = Rect()
        anchor.rootView.getWindowVisibleDisplayFrame(frame)
        if (frame.isEmpty) {
            val metrics = anchor.resources.displayMetrics
            frame.set(0, 0, metrics.widthPixels, metrics.heightPixels)
        }
        return frame
    }

    private fun Context.findActivity(): Activity? {
        var current: Context? = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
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
