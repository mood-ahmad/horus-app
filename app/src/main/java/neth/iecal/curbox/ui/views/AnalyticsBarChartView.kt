package neth.iecal.curbox.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import kotlin.math.log10
import kotlin.math.pow

/**
 * A bar chart that carries its own scale, the way a phone's battery screen does: a labelled y-axis
 * in the caller's units, a dashed average line with a chip naming it, the x labels under the bars,
 * the current bar marked, and a legend dot underneath.
 *
 * Every number is drawn from [setData]: the axis labels come from [axisFormat], the average chip
 * from [averageText], and the legend from [legend]. Nothing here computes a figure of its own, so
 * the chart cannot disagree with the rows beside it.
 *
 * Only every [labelEvery] label is drawn so a 24 hour or 90 day chart stays readable, and a bar
 * that rounds to nothing still gets a visible minimum so an empty day reads as an empty day rather
 * than a gap.
 */
class AnalyticsBarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var values: List<Float> = emptyList()
    private var labels: List<String> = emptyList()
    private var labelEvery = 1
    private var selectedIndex = -1
    private var emphasisIndex = -1
    private var average = -1f
    private var averageText: String? = null
    private var legendText: String? = null
    private var axisFormat: ((Float) -> String)? = null
    private var onBarSelected: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private var labelBaseColor: Int = 0

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectedBarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val emptyBarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val averagePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val legendDotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barRect = RectF()
    private val chipRect = RectF()

    private val labelArea = 24f * density
    private val legendArea = 22f * density
    private val plotTop = 12f * density
    private val minBar = 4f * density

    init {
        isClickable = true
        isFocusable = true
        resolveColors()
    }

    /**
     * [average] is the dashed line in the same units as [values]; [emphasis] marks the bar the user
     * is living in right now (today, this hour) so it reads apart from the selection.
     */
    fun setData(
        values: List<Float>,
        labels: List<String>,
        labelEvery: Int = 1,
        selected: Int = -1,
        average: Float = -1f,
        averageText: String? = null,
        emphasis: Int = -1,
        legend: String? = null,
        axisFormat: ((Float) -> String)? = null
    ) {
        this.values = values
        this.labels = labels
        this.labelEvery = labelEvery.coerceAtLeast(1)
        selectedIndex = selected
        emphasisIndex = emphasis
        this.average = average
        this.averageText = averageText
        legendText = legend
        this.axisFormat = axisFormat
        resolveColors()
        requestLayout()
        invalidate()
    }

    fun setOnBarSelectedListener(listener: (Int) -> Unit) {
        onBarSelected = listener
    }

    private fun resolveColors() {
        val primary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary)
        val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
        val variant = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)
        val track = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHighest)
        val container = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHigh)

        barPaint.color = ColorUtils.setAlphaComponent(primary, 120)
        selectedBarPaint.color = primary
        emptyBarPaint.color = track
        averagePaint.color = ColorUtils.setAlphaComponent(variant, 150)
        averagePaint.strokeWidth = 1.2f * density
        averagePaint.pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
        labelBaseColor = variant
        labelPaint.color = variant
        labelPaint.textSize = 11f * density
        axisPaint.color = ColorUtils.setAlphaComponent(variant, 200)
        axisPaint.textSize = 10f * density
        chipPaint.color = container
        chipTextPaint.color = variant
        chipTextPaint.textSize = 10f * density
        legendPaint.color = variant
        legendPaint.textSize = 11f * density
        legendDotPaint.color = primary
        markPaint.color = ColorUtils.setAlphaComponent(onSurface, 30)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        resolveColors()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desired = (188 * density).toInt()
        super.onMeasure(
            widthMeasureSpec,
            MeasureSpec.makeMeasureSpec(resolveSize(desired, heightMeasureSpec), MeasureSpec.EXACTLY)
        )
    }

    private val isRtl: Boolean
        get() = layoutDirection == LAYOUT_DIRECTION_RTL

    private fun axisMax(): Float {
        val peak = (values.maxOrNull() ?: 0f).coerceAtLeast(average.coerceAtLeast(0f))
        if (peak <= 0f) return 1f
        val exponent = log10(peak.toDouble()).toInt()
        val base = 10.0.pow(exponent).toFloat()
        val scaled = peak / base
        val step = when {
            scaled <= 1f -> 1f
            scaled <= 2f -> 2f
            scaled <= 5f -> 5f
            else -> 10f
        }
        return step * base
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty()) return

        val axisTexts = listOf(0f, axisMax() / 2f, axisMax()).map { axisFormat?.invoke(it) ?: "" }
        val axisWidth = (axisTexts.maxOfOrNull { axisPaint.measureText(it) } ?: 0f) + 8f * density
        val plotLeft = if (isRtl) paddingStart.toFloat() else paddingStart + axisWidth
        val plotRight = if (isRtl) width - paddingEnd - axisWidth else width - paddingEnd.toFloat()
        val legendHeight = if (legendText != null) legendArea else 0f
        val plotBottom = height - paddingBottom - labelArea - legendHeight
        val plotHeight = plotBottom - plotTop
        if (plotHeight <= 0f || plotRight <= plotLeft) return

        val max = axisMax()
        val slot = (plotRight - plotLeft) / values.size
        val barWidth = (slot * 0.58f).coerceAtMost(26f * density)
        val radius = (barWidth / 2f).coerceAtMost(5f * density)

        // The axis: three numbers at the edge, and a hairline under zero so the floor reads.
        val axisX = if (isRtl) plotRight + 6f * density else plotLeft - 6f * density
        axisPaint.textAlign = if (isRtl) Paint.Align.LEFT else Paint.Align.RIGHT
        axisTexts.forEachIndexed { index, text ->
            val fraction = index / 2f
            val y = plotBottom - plotHeight * fraction
            canvas.drawText(text, axisX, y + 3.5f * density, axisPaint)
        }

        values.forEachIndexed { index, value ->
            val cx = plotLeft + slot * index + slot / 2f
            val paint = when {
                value <= 0f -> emptyBarPaint
                index == selectedIndex || index == emphasisIndex -> selectedBarPaint
                else -> barPaint
            }
            val barHeight = (plotHeight * (value / max)).coerceAtLeast(minBar)
            barRect.set(cx - barWidth / 2f, plotBottom - barHeight, cx + barWidth / 2f, plotBottom)
            canvas.drawRoundRect(barRect, radius, radius, paint)

            val isMarked = index == selectedIndex || index == emphasisIndex
            if ((index % labelEvery == 0 || isMarked) && index < labels.size) {
                val labelY = plotBottom + labelArea * 0.62f
                if (index == emphasisIndex) {
                    canvas.drawCircle(cx, labelY - 3.5f * density, 9f * density, markPaint)
                }
                labelPaint.isFakeBoldText = isMarked
                labelPaint.color = if (isMarked) selectedBarPaint.color else labelBaseColor
                canvas.drawText(labels[index], cx, labelY, labelPaint)
            }
        }

        // The average, drawn over the bars so it cannot be mistaken for one of them.
        if (average > 0f) {
            val y = plotBottom - plotHeight * (average / max)
            canvas.drawLine(plotLeft, y, plotRight, y, averagePaint)
            val chip = averageText
            if (!chip.isNullOrEmpty()) {
                val textWidth = chipTextPaint.measureText(chip)
                val chipWidth = textWidth + 12f * density
                val chipHeight = 16f * density
                // The chip sits at the end away from the axis, so it never covers an axis number.
                val chipLeft = if (isRtl) plotLeft + 2f * density else plotRight - chipWidth - 2f * density
                chipRect.set(chipLeft, y - chipHeight / 2f, chipLeft + chipWidth, y + chipHeight / 2f)
                canvas.drawRoundRect(chipRect, chipHeight / 2f, chipHeight / 2f, chipPaint)
                canvas.drawText(chip, chipRect.centerX(), y + 3.5f * density, chipTextPaint)
            }
        }

        // The legend: one dot and the series name, the same restraint the battery screen uses.
        legendText?.let { text ->
            val y = height - paddingBottom - legendArea / 2f + 3f * density
            val dotX = if (isRtl) width - paddingEnd - 4f * density else paddingStart + 4f * density
            canvas.drawCircle(dotX, y - 3.5f * density, 3.5f * density, legendDotPaint)
            legendPaint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
            val textX = if (isRtl) dotX - 10f * density else dotX + 10f * density
            canvas.drawText(text, textX, y, legendPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (values.isEmpty()) return super.onTouchEvent(event)
        if (event.action == MotionEvent.ACTION_UP) {
            val axisWidth = 40f * density
            val plotLeft = if (isRtl) paddingStart.toFloat() else paddingStart + axisWidth
            val plotRight = if (isRtl) width - paddingEnd - axisWidth else width - paddingEnd.toFloat()
            val slot = (plotRight - plotLeft) / values.size
            if (slot <= 0f) return true
            val index = ((event.x - plotLeft) / slot).toInt().coerceIn(0, values.lastIndex)
            selectedIndex = index
            invalidate()
            onBarSelected?.invoke(index)
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
