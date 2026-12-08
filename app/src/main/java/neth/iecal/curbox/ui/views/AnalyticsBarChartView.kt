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
 * in the caller's units, a dashed average line, the x labels under the bars, the current bar marked,
 * and a legend that names the series and the average instead of writing on the line.
 *
 * Every number is drawn from [setData]: the axis labels come from [axisFormat], the average from
 * [average], and the legend from [legend] and [averageText]. Nothing here computes a figure of its
 * own, so the chart cannot disagree with the rows beside it.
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
    private var axisFormat: ((Float, Float) -> String)? = null
    private var onBarSelected: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private var labelBaseColor: Int = 0

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectedBarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val emptyBarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val averagePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val legendDotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val averageLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val averageLabelBackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barRect = RectF()
    private val guideRect = RectF()
    private val averageLabelRect = RectF()
    private val markRect = RectF()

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
        axisFormat: ((Float, Float) -> String)? = null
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
        legendPaint.color = variant
        legendPaint.textSize = 11f * density
        legendDotPaint.color = primary
        markPaint.color = ColorUtils.setAlphaComponent(onSurface, 30)
        guidePaint.color = ColorUtils.setAlphaComponent(track, 70)
        averageLabelPaint.color = onSurface
        averageLabelPaint.textSize = 11f * density
        averageLabelBackPaint.color =
            MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainer)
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

    /**
     * Where a bar sits. Arabic reads right to left, so the oldest value starts at the right edge
     * and the newest, the day he is living in, sits at the end of the line on the left.
     */
    private fun barCenter(index: Int, plotLeft: Float, plotRight: Float, slot: Float): Float =
        if (isRtl) plotRight - slot * index - slot / 2f else plotLeft + slot * index + slot / 2f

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

        val max = axisMax()
        val axisTexts = listOf(0f, max / 2f, max).map { axisFormat?.invoke(it, max) ?: "" }
        val axisWidth = (axisTexts.maxOfOrNull { axisPaint.measureText(it) } ?: 0f) + 8f * density
        val plotLeft = if (isRtl) paddingStart.toFloat() else paddingStart + axisWidth
        val plotRight = if (isRtl) width - paddingEnd - axisWidth else width - paddingEnd.toFloat()
        val legendHeight = if (legendText != null) legendArea else 0f
        val plotBottom = height - paddingBottom - labelArea - legendHeight
        val plotHeight = plotBottom - plotTop
        if (plotHeight <= 0f || plotRight <= plotLeft) return

        val slot = (plotRight - plotLeft) / values.size
        val barWidth = (slot * 0.58f).coerceAtMost(26f * density)
        // A full pill, the way the day bars are drawn on the reference chart.
        val radius = barWidth / 2f

        // The axis: three numbers at the edge, and a hairline under zero so the floor reads.
        val axisX = if (isRtl) plotRight + 6f * density else plotLeft - 6f * density
        axisPaint.textAlign = if (isRtl) Paint.Align.LEFT else Paint.Align.RIGHT
        axisTexts.forEachIndexed { index, text ->
            val fraction = index / 2f
            val y = plotBottom - plotHeight * fraction
            canvas.drawText(text, axisX, y + 3.5f * density, axisPaint)
        }

        // A faint column for every slot, so the row reads as a week of days even where nothing was
        // used, and the day that has a value stands out of that row rather than floating on nothing.
        // A 24 hour or 90 day chart is too dense for that: there the guides would be a comb.
        if (values.size <= 14) {
            values.forEachIndexed { index, _ ->
                val cx = barCenter(index, plotLeft, plotRight, slot)
                guideRect.set(cx - barWidth / 2f, plotTop, cx + barWidth / 2f, plotBottom)
                canvas.drawRoundRect(guideRect, radius, radius, guidePaint)
            }
        }

        values.forEachIndexed { index, value ->
            val cx = barCenter(index, plotLeft, plotRight, slot)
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
                val label = labels[index]
                // A weekday name in Arabic is long enough to touch its neighbour, so a label that
                // does not fit its slot is drawn smaller rather than overlapping the next one.
                val baseSize = labelPaint.textSize
                val labelWidth = labelPaint.measureText(label)
                if (labelWidth > slot * 0.94f) {
                    labelPaint.textSize = (baseSize * (slot * 0.94f) / labelWidth).coerceAtLeast(8f * density)
                }
                labelPaint.isFakeBoldText = isMarked
                labelPaint.color = if (isMarked) selectedBarPaint.color else labelBaseColor
                if (index == emphasisIndex) {
                    // The mark follows the label it marks, so a long name stays fully covered.
                    val markWidth = labelPaint.measureText(label) + 10f * density
                    val markHeight = 16f * density
                    markRect.set(
                        cx - markWidth / 2f,
                        labelY - markHeight / 2f - 3.5f * density,
                        cx + markWidth / 2f,
                        labelY + markHeight / 2f - 3.5f * density
                    )
                    canvas.drawRoundRect(markRect, markHeight / 2f, markHeight / 2f, markPaint)
                }
                canvas.drawText(label, cx, labelY, labelPaint)
                labelPaint.textSize = baseSize
            }
        }

        // The average, drawn over the bars so it cannot be mistaken for one of them, with its
        // value written at the axis end of the line instead of a chip in the middle.
        if (average > 0f) {
            val y = plotBottom - plotHeight * (average / max)
            canvas.drawLine(plotLeft, y, plotRight, y, averagePaint)
            val label = averageText
            if (!label.isNullOrEmpty()) {
                averageLabelPaint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
                val labelWidth = averageLabelPaint.measureText(label) + 10f * density
                val labelHeight = 16f * density
                val left = if (isRtl) plotRight - labelWidth else plotLeft
                averageLabelRect.set(left, y - labelHeight / 2f, left + labelWidth, y + labelHeight / 2f)
                canvas.drawRoundRect(averageLabelRect, 5f * density, 5f * density, averageLabelBackPaint)
                val x = if (isRtl) plotRight - 5f * density else plotLeft + 5f * density
                canvas.drawText(label, x, y + 3.5f * density, averageLabelPaint)
            }
        }

        // The legend names the series only; the average is already named on its own line.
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
            val raw = if (isRtl) (plotRight - event.x) / slot else (event.x - plotLeft) / slot
            val index = raw.toInt().coerceIn(0, values.lastIndex)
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
