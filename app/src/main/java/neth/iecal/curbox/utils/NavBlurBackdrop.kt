package neth.iecal.curbox.utils

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi

/**
 * A live blur of the app content behind the floating nav pill.
 *
 * The pill is an ordinary View inside the activity window, so cross-window blur does not
 * apply to it and Window.setBackgroundBlurRadius cannot reach it. This view records the
 * content that sits under the pill into a RenderNode, blurs that node with a RenderEffect
 * and draws it clipped to the pill's rounded rect. It is added to the layout below the pill,
 * so the pill's own items and the pill's fill stay on top of it.
 *
 * Nothing is drawn when there is no content to record: an empty node contributes no pixels,
 * which leaves the pill's fill showing rather than painting a blob over the items.
 */
@RequiresApi(Build.VERSION_CODES.S)
class NavBlurBackdrop(context: Context) : View(context) {

    private val node = RenderNode("nav-blur-backdrop")
    private var content: View? = null
    private var cornerRadius = 0f
    private var blurRadius = 0f
    private var contentListener: View.OnLayoutChangeListener? = null
    private var observedTree: ViewTreeObserver? = null

    private val onScroll = ViewTreeObserver.OnScrollChangedListener { invalidate() }

    init {
        setWillNotDraw(false)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, cornerRadius)
            }
        }
        clipToOutline = true
    }

    fun bind(contentView: View, cornerRadiusPx: Float, blurRadiusPx: Float) {
        content = contentView
        cornerRadius = cornerRadiusPx
        blurRadius = blurRadiusPx
        if (contentListener == null) {
            val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> invalidate() }
            contentListener = listener
            contentView.addOnLayoutChangeListener(listener)
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val tree = viewTreeObserver
        observedTree = tree
        tree.addOnScrollChangedListener(onScroll)
    }

    /** True when [ancestor] sits somewhere above [view] in the tree. */
    private fun isAncestor(ancestor: View, view: View): Boolean {
        var parent = view.parent
        while (parent != null) {
            if (parent === ancestor) return true
            parent = parent.parent
        }
        return false
    }

    override fun onDetachedFromWindow() {
        observedTree?.removeOnScrollChangedListener(onScroll)
        observedTree = null
        contentListener?.let { content?.removeOnLayoutChangeListener(it) }
        contentListener = null
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val content = content ?: return
        if (width <= 0 || height <= 0) return
        if (content.width <= 0 || content.height <= 0) return
        if (content === this) return
        if (content is ViewGroup && isAncestor(content, this)) return

        val recording = node.beginRecording(width, height)
        recording.translate((content.left - left).toFloat(), (content.top - top).toFloat())
        content.draw(recording)
        node.endRecording()
        node.setRenderEffect(
            RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP)
        )
        canvas.drawRenderNode(node)
    }
}
