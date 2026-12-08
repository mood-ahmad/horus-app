package neth.iecal.curbox.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.google.android.material.color.MaterialColors

/**
 * One horizontal bar split into coloured segments, in the shape a phone's storage screen uses to
 * show what takes the share. The bar carries no text of its own: the legend rows beside it say the
 * names, the values and the colours, so a value never appears twice and never disagrees.
 */
class ShareBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class Segment(val value: Float, val color: Int)

    private var segments: List<Segment> = emptyList()
    private val density = resources.displayMetrics.density
    private val segmentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    init {
        resolveColors()
    }

    fun setSegments(segments: List<Segment>) {
        this.segments = segments.filter { it.value > 0f }
        resolveColors()
        invalidate()
    }

    private fun resolveColors() {
        trackPaint.color = MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorSurfaceContainerHighest
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        resolveColors()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desired = (10 * density).toInt()
        super.onMeasure(
            widthMeasureSpec,
            MeasureSpec.makeMeasureSpec(resolveSize(desired, heightMeasureSpec), MeasureSpec.EXACTLY)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = paddingStart.toFloat()
        val right = width - paddingEnd.toFloat()
        val top = paddingTop.toFloat()
        val bottom = height - paddingBottom.toFloat()
        if (right <= left || bottom <= top) return

        val radius = (bottom - top) / 2f
        rect.set(left, top, right, bottom)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)
        if (segments.isEmpty()) return

        val total = segments.sumOf { it.value.toDouble() }.toFloat()
        if (total <= 0f) return
        val gap = 2f * density
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        var cursor = if (rtl) right else left

        segments.forEachIndexed { index, segment ->
            val width = (right - left) * (segment.value / total)
            val isLast = index == segments.lastIndex
            val start = if (rtl) cursor - width else cursor
            val end = if (rtl) cursor else cursor + width
            val gapEnd = when {
                isLast -> end
                rtl -> start + gap
                else -> end - gap
            }
            val segmentLeft = if (rtl) gapEnd else start
            val segmentRight = if (rtl) end else gapEnd
            if (segmentRight - segmentLeft > 0f) {
                segmentPaint.color = segment.color
                rect.set(segmentLeft, top, segmentRight, bottom)
                canvas.drawRoundRect(rect, radius, radius, segmentPaint)
            }
            cursor = if (rtl) start else end
        }
    }
}
