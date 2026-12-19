package com.zero.clean

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.max
import kotlin.math.min

class UsageGraphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val tealColor = context.getColor(R.color.teal)
    private val tealDarkColor = context.getColor(R.color.teal_dark)
    private val accentSoftColor = context.getColor(R.color.accent_soft)
    private val surfaceAltColor = context.getColor(R.color.surface_alt)
    private val strokeColor = context.getColor(R.color.stroke)
    private val textPrimaryColor = context.getColor(R.color.text_primary)
    private val textSecondaryColor = context.getColor(R.color.text_secondary)

    private val gradientTopColor = blend(tealColor, Color.WHITE, 0.28f)
    private val gradientMidColor = tealColor
    private val gradientBottomColor = tealDarkColor
    private val selectedGradientTopColor = blend(tealColor, Color.WHITE, 0.12f)
    private val selectedGradientMidColor = blend(tealColor, tealDarkColor, 0.35f)
    private val selectedGradientBottomColor = blend(tealDarkColor, Color.BLACK, 0.18f)
    private val barGradientColors = intArrayOf(
        gradientBottomColor,
        gradientMidColor,
        gradientTopColor
    )
    private val selectedBarGradientColors = intArrayOf(
        selectedGradientBottomColor,
        selectedGradientMidColor,
        selectedGradientTopColor
    )
    private val gradientPositions = floatArrayOf(0f, 0.55f, 1f)

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tealColor
        style = Paint.Style.FILL
    }
    private val selectedBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tealDarkColor
        style = Paint.Style.FILL
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = surfaceAltColor
        style = Paint.Style.FILL
    }
    private val selectedTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentSoftColor
        alpha = 150
        style = Paint.Style.FILL
    }
    private val unavailableTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondaryColor
        alpha = 24
        style = Paint.Style.FILL
    }
    private val unavailableOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondaryColor
        alpha = 120
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(3f)), 0f)
    }
    private val unavailableMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondaryColor
        alpha = 170
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        strokeCap = Paint.Cap.ROUND
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = strokeColor
        alpha = 150
        strokeWidth = dp(1f)
    }
    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondaryColor
        alpha = 150
        strokeWidth = dp(1f)
    }
    private val axisTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondaryColor
        alpha = 175
        textSize = 9f * scaledDensity
        textAlign = Paint.Align.RIGHT
    }
    private val averagePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tealDarkColor
        alpha = 180
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f)
    }
    private val averageLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tealDarkColor
        textSize = 9f * scaledDensity
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.LEFT
    }
    private val averageLabelBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = surfaceAltColor
        alpha = 238
        style = Paint.Style.FILL
    }
    private val dayTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondaryColor
        textSize = 11f * scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val readoutLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textPrimaryColor
        textSize = 12f * scaledDensity
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.LEFT
    }
    private val readoutValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tealDarkColor
        textSize = 14f * scaledDensity
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.RIGHT
    }
    private val summaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondaryColor
        textSize = 11f * scaledDensity
        textAlign = Paint.Align.LEFT
    }
    private val summaryCenterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondaryColor
        textSize = 11f * scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val summaryEndPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondaryColor
        textSize = 11f * scaledDensity
        textAlign = Paint.Align.RIGHT
    }

    private val readoutLabelMetrics = readoutLabelPaint.fontMetrics
    private val readoutValueMetrics = readoutValuePaint.fontMetrics
    private val summaryMetrics = summaryPaint.fontMetrics
    private val axisMetrics = axisTextPaint.fontMetrics
    private val averageLabelMetrics = averageLabelPaint.fontMetrics
    private var dayMetrics = dayTextPaint.fontMetrics
    private var dayMetricsTextSize = dayTextPaint.textSize

    private val barRect = RectF()
    private val averageLabelRect = RectF()
    private var values: List<Long> = emptyList()
    private var labels: List<String> = emptyList()
    private var available: List<Boolean> = emptyList()
    private var selectedIndex = -1
    private var pressedIndex = -1

    private var plotLeft = 0f
    private var plotRight = 0f
    private var plotTop = 0f
    private var plotBottom = 0f
    private var plotSlot = 0f

    private var hasAvailableData = false
    private var chartMaxValue = 0L
    private var chartAverageValue = 0L
    private var chartMinimumValue = 0L
    private var barScaleMax = 1L
    private var selectedLabelText = ""
    private var selectedValueText = ""
    private var summaryAverageText = ""
    private var summaryMaximumText = ""
    private var summaryMinimumText = ""
    private var averageLineText = ""
    private var maxAxisLabel = ""
    private var midAxisLabel = ""
    private var zeroAxisLabel = ""

    private var animationProgress = 1f
    private var lastAnimationFrameMs = 0L
    private val barAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 280L
        interpolator = DecelerateInterpolator()
        addUpdateListener { animator ->
            val frameTime = SystemClock.uptimeMillis()
            val fraction = animator.animatedFraction
            if (fraction >= 1f || frameTime - lastAnimationFrameMs >= 16L) {
                lastAnimationFrameMs = frameTime
                animationProgress = animator.animatedValue as Float
                postInvalidateOnAnimation()
            }
        }
    }

    private var shaderTop = Float.NaN
    private var shaderBottom = Float.NaN
    private var cachedLabelStride = 0
    private var cachedLabelStrideSlot = -1f
    private var cachedLabelStrideTextSize = -1f

    init {
        isClickable = true
    }

    fun setData(values: List<Long>, labels: List<String>, available: List<Boolean>) {
        val previousLabel = this.labels.getOrNull(selectedIndex)
        this.values = values
        this.labels = labels
        this.available = available
        updateStats()

        selectedIndex = when {
            values.isEmpty() -> -1
            selectedIndex in values.indices && labels.getOrNull(selectedIndex) == previousLabel ->
                selectedIndex
            else -> values.indices.lastOrNull(::isAvailable) ?: values.lastIndex
        }
        updateSelectedReadout()
        updateContentDescription()
        cachedLabelStride = 0
        restartBarAnimation()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val left = paddingLeft.toFloat()
        val right = width - paddingRight.toFloat()
        val top = paddingTop.toFloat()
        val bottom = height - paddingBottom.toFloat()
        val contentWidth = right - left
        val contentHeight = bottom - top
        if (contentWidth <= 0f || contentHeight <= 0f) return

        if (values.isEmpty()) {
            drawEmptyReadout(canvas, left, top)
            return
        }

        val axisWidth = when {
            contentWidth >= dp(200f) -> dp(42f)
            contentWidth >= dp(140f) -> dp(34f)
            else -> 0f
        }
        plotLeft = left + axisWidth
        plotRight = right
        plotSlot = (plotRight - plotLeft) / values.size
        if (plotSlot <= 0f) return

        val slotTextSize = when {
            plotSlot >= dp(30f) -> 11f
            plotSlot >= dp(23f) -> 10f
            else -> 9f
        }
        dayTextPaint.textSize = slotTextSize * scaledDensity
        syncDayMetrics()

        val readoutLineHeight = readoutValueMetrics.bottom - readoutValueMetrics.top
        val readoutHeight = min(max(dp(18f), readoutLineHeight), contentHeight)
        val showDayLabels = contentHeight >= dp(42f)
        val summaryHeight = if (shouldShowSummary(contentWidth, contentHeight)) {
            max(dp(14f), summaryMetrics.bottom - summaryMetrics.top)
        } else {
            0f
        }
        val labelHeight = if (showDayLabels) {
            max(dp(18f), dayMetrics.bottom - dayMetrics.top + dp(2f))
        } else {
            0f
        }
        val summaryTop = top + readoutHeight + dp(1f)
        val chartTop = summaryTop + summaryHeight + if (summaryHeight > 0f) dp(4f) else 0f
        val chartBottom = bottom - labelHeight - dp(2f)
        val chartHeight = (chartBottom - chartTop).coerceAtLeast(0f)

        plotTop = chartTop
        plotBottom = chartBottom
        updateBarShaders(chartTop, chartBottom)

        drawReadout(canvas, left, right, top, readoutHeight)
        if (summaryHeight > 0f) {
            drawSummary(canvas, left, right, summaryTop)
        }

        if (chartHeight > 1f) {
            drawGrid(canvas, chartTop, chartBottom)
            drawBars(canvas, chartTop, chartBottom)
            canvas.drawLine(plotLeft, chartBottom, right, chartBottom, baselinePaint)
            drawAverageLine(canvas, chartTop, chartBottom)
        }
        if (showDayLabels) {
            drawDayLabels(canvas, bottom)
        }
    }

    private fun drawEmptyReadout(canvas: Canvas, left: Float, top: Float) {
        val baseline = top - readoutLabelMetrics.top
        canvas.drawText("No usage data", left, baseline, readoutLabelPaint)
    }

    private fun drawReadout(
        canvas: Canvas,
        left: Float,
        right: Float,
        top: Float,
        rowHeight: Float
    ) {
        val index = selectedIndex
        if (index !in values.indices) return

        val gap = dp(8f)
        val valueWidth = (right - left) * 0.48f
        val fittedValue = fitText(selectedValueText, readoutValuePaint, valueWidth)
        val measuredValue = readoutValuePaint.measureText(fittedValue)
        val fittedLabel = fitText(
            selectedLabelText,
            readoutLabelPaint,
            right - left - measuredValue - gap
        )
        val baseline = top + rowHeight - max(
            readoutLabelMetrics.bottom,
            readoutValueMetrics.bottom
        ) - dp(1f)

        canvas.drawText(fittedLabel, left, baseline, readoutLabelPaint)
        canvas.drawText(fittedValue, right, baseline, readoutValuePaint)
    }

    private fun drawSummary(canvas: Canvas, left: Float, right: Float, top: Float) {
        val baseline = top - summaryMetrics.top
        val contentWidth = right - left
        val gap = dp(6f)
        val columnWidth = (contentWidth - gap * 2f) / 3f

        if (!hasAvailableData) {
            canvas.drawText(
                fitText("No usage data", summaryPaint, contentWidth),
                left,
                baseline,
                summaryPaint
            )
            return
        }
        if (columnWidth <= 0f) return

        val centerColumnX = left + columnWidth + gap + columnWidth / 2f

        canvas.drawText(
            fitText(summaryAverageText, summaryPaint, columnWidth),
            left,
            baseline,
            summaryPaint
        )
        canvas.drawText(
            fitText(summaryMaximumText, summaryCenterPaint, columnWidth),
            centerColumnX,
            baseline,
            summaryCenterPaint
        )
        canvas.drawText(
            fitText(summaryMinimumText, summaryEndPaint, columnWidth),
            right,
            baseline,
            summaryEndPaint
        )
    }

    private fun drawGrid(canvas: Canvas, top: Float, bottom: Float) {
        val chartHeight = bottom - top
        val middle = top + chartHeight * 0.5f
        canvas.drawLine(plotLeft, top, plotRight, top, gridPaint)
        if (chartHeight >= dp(44f)) {
            canvas.drawLine(plotLeft, middle, plotRight, middle, gridPaint)
        }

        val labelRight = plotLeft - dp(5f)
        if (labelRight <= paddingLeft || chartHeight < dp(28f)) return

        drawAxisLabel(canvas, maxAxisLabel, top - axisMetrics.top, labelRight)
        if (chartHeight >= dp(56f)) {
            val middleBaseline = middle - (axisMetrics.ascent + axisMetrics.descent) / 2f
            drawAxisLabel(canvas, midAxisLabel, middleBaseline, labelRight)
        }
        drawAxisLabel(canvas, zeroAxisLabel, bottom - axisMetrics.bottom, labelRight)
    }

    private fun drawAxisLabel(canvas: Canvas, text: String, baseline: Float, right: Float) {
        if (text.isEmpty()) return
        val fitted = fitText(text, axisTextPaint, right - paddingLeft)
        if (fitted.isEmpty()) return
        canvas.drawText(fitted, right, baseline, axisTextPaint)
    }

    private fun drawBars(canvas: Canvas, top: Float, bottom: Float) {
        val chartHeight = bottom - top
        if (chartHeight <= 0f) return
        val barWidth = (plotSlot * 0.56f).coerceAtMost(dp(28f))
        if (barWidth <= 0f) return
        val radius = barWidth / 2f
        val minBarHeight = min(dp(2f), chartHeight)
        val scale = barScaleMax.toFloat()
        val progress = animationProgress.coerceIn(0f, 1f)

        values.forEachIndexed { index, rawValue ->
            val centerX = plotLeft + plotSlot * index + plotSlot / 2f
            val rectLeft = centerX - barWidth / 2f
            val rectRight = centerX + barWidth / 2f
            val isSelected = index == selectedIndex

            barRect.set(rectLeft, top, rectRight, bottom)
            canvas.drawRoundRect(
                barRect,
                radius,
                radius,
                if (isSelected) selectedTrackPaint else trackPaint
            )

            if (!isAvailable(index)) {
                drawUnavailableMark(canvas, centerX, barWidth, radius, bottom, chartHeight)
                return@forEachIndexed
            }

            val value = rawValue.coerceAtLeast(0L)
            if (value == 0L || progress <= 0f) return@forEachIndexed

            val scaledHeight = chartHeight * (value.toFloat() / scale)
            val targetHeight = max(minBarHeight, scaledHeight).coerceAtMost(chartHeight)
            val barHeight = targetHeight * progress
            if (barHeight < 0.5f) return@forEachIndexed

            barRect.set(rectLeft, bottom - barHeight, rectRight, bottom)
            canvas.drawRoundRect(
                barRect,
                radius,
                radius,
                if (isSelected) selectedBarPaint else barPaint
            )
        }
    }

    private fun drawUnavailableMark(
        canvas: Canvas,
        centerX: Float,
        barWidth: Float,
        radius: Float,
        baseline: Float,
        chartHeight: Float
    ) {
        val markerHeight = min(dp(8f), chartHeight)
        barRect.set(
            centerX - barWidth / 2f,
            baseline - markerHeight,
            centerX + barWidth / 2f,
            baseline
        )
        canvas.drawRoundRect(barRect, radius, radius, unavailableTrackPaint)
        canvas.drawRoundRect(barRect, radius, radius, unavailableOutlinePaint)
        val markY = baseline - markerHeight / 2f
        val markHalfWidth = barWidth * 0.18f
        canvas.drawLine(
            centerX - markHalfWidth,
            markY,
            centerX + markHalfWidth,
            markY,
            unavailableMarkPaint
        )
    }

    private fun drawAverageLine(canvas: Canvas, top: Float, bottom: Float) {
        if (!hasAvailableData || averageLineText.isEmpty()) return
        val chartHeight = bottom - top
        if (chartHeight <= 0f) return

        val averageFraction = (chartAverageValue.toFloat() / barScaleMax.toFloat())
            .coerceIn(0f, 1f)
        val lineY = bottom - chartHeight * averageFraction
        canvas.drawLine(plotLeft, lineY, plotRight, lineY, averagePaint)
        drawAverageLabel(canvas, lineY, top, bottom)
    }

    private fun drawAverageLabel(canvas: Canvas, lineY: Float, top: Float, bottom: Float) {
        val plotWidth = plotRight - plotLeft
        val maxWidth = min(dp(92f), plotWidth * 0.58f)
        if (maxWidth <= dp(24f)) return
        val fitted = fitText(averageLineText, averageLabelPaint, maxWidth)
        if (fitted.isEmpty()) return

        val horizontalPadding = dp(5f)
        val labelHeight = averageLabelMetrics.bottom - averageLabelMetrics.top
        val labelWidth = averageLabelPaint.measureText(fitted) + horizontalPadding * 2f
        val labelLeft = (plotRight - labelWidth - dp(3f)).coerceAtLeast(plotLeft)
        val aboveTop = lineY - dp(3f) - labelHeight
        val belowTop = lineY + dp(3f)
        val labelTop = when {
            aboveTop >= top -> aboveTop
            belowTop + labelHeight <= bottom -> belowTop
            else -> (lineY - labelHeight / 2f).coerceIn(top, max(top, bottom - labelHeight))
        }
        val baseline = labelTop - averageLabelMetrics.top

        averageLabelRect.set(labelLeft, labelTop, labelLeft + labelWidth, labelTop + labelHeight)
        canvas.drawRoundRect(
            averageLabelRect,
            labelHeight / 2f,
            labelHeight / 2f,
            averageLabelBackgroundPaint
        )
        canvas.drawText(
            fitted,
            labelLeft + horizontalPadding,
            baseline,
            averageLabelPaint
        )
    }

    private fun drawDayLabels(canvas: Canvas, bottom: Float) {
        if (plotSlot <= 0f || values.isEmpty()) return

        val gap = dp(6f)
        val stride = labelStride(gap)
        val maxLabelWidth = (plotSlot * stride - gap).coerceAtLeast(0f)
        val labelBaseline = bottom - dayMetrics.bottom

        for (index in 0 until values.size step stride) {
            val isSelected = index == selectedIndex
            dayTextPaint.color = if (isSelected) textPrimaryColor else textSecondaryColor
            dayTextPaint.typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            val label = fitText(labels.getOrNull(index).orEmpty(), dayTextPaint, maxLabelWidth)
            if (label.isEmpty()) continue

            val centerX = plotLeft + plotSlot * index + plotSlot / 2f
            val halfWidth = dayTextPaint.measureText(label) / 2f
            if (centerX - halfWidth < plotLeft || centerX + halfWidth > plotRight) continue
            canvas.drawText(label, centerX, labelBaseline, dayTextPaint)
        }
    }

    private fun labelStride(gap: Float): Int {
        if (values.size <= 1) return 1

        val textSize = dayTextPaint.textSize
        if (
            cachedLabelStride > 0 &&
            cachedLabelStrideSlot == plotSlot &&
            cachedLabelStrideTextSize == textSize
        ) {
            return cachedLabelStride
        }

        val previousTypeface = dayTextPaint.typeface
        var widestLabel = 0f
        values.indices.forEach { index ->
            val label = labels.getOrNull(index).orEmpty()
            if (label.isNotEmpty()) {
                dayTextPaint.typeface = Typeface.DEFAULT
                widestLabel = max(widestLabel, dayTextPaint.measureText(label))
                dayTextPaint.typeface = Typeface.DEFAULT_BOLD
                widestLabel = max(widestLabel, dayTextPaint.measureText(label))
            }
        }
        dayTextPaint.typeface = previousTypeface

        var stride = 1
        if (widestLabel > 0f) {
            while (stride < values.size && widestLabel + gap > plotSlot * stride) {
                stride++
            }
        }

        val maxLabels = when {
            values.size >= 24 -> 8
            values.size >= 14 -> 10
            else -> values.size
        }
        stride = max(stride, (values.size + maxLabels - 1) / maxLabels)
        cachedLabelStride = stride
        cachedLabelStrideSlot = plotSlot
        cachedLabelStrideTextSize = textSize
        return stride
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (values.isEmpty() || plotSlot <= 0f) return super.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val index = indexAt(event.x)
                if (index >= 0 && event.y >= plotTop && event.y <= height - paddingBottom) {
                    pressedIndex = index
                    isPressed = true
                    selectDay(index)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (pressedIndex >= 0) {
                    val index = indexAt(event.x)
                    if (index >= 0) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        if (index != selectedIndex) {
                            pressedIndex = index
                            selectDay(index)
                        }
                    }
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (pressedIndex >= 0) {
                    val index = indexAt(event.x)
                    if (index >= 0) {
                        pressedIndex = index
                        selectDay(index)
                    }
                    pressedIndex = -1
                    isPressed = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    announceForAccessibility(selectedDayDescription())
                    performClick()
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                pressedIndex = -1
                isPressed = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        barAnimator.cancel()
        animationProgress = 1f
        super.onDetachedFromWindow()
    }

    private fun selectDay(index: Int) {
        if (index !in values.indices) return
        selectedIndex = index
        updateSelectedReadout()
        updateContentDescription()
        invalidate()
    }

    private fun indexAt(x: Float): Int {
        if (plotSlot <= 0f || x < plotLeft || x >= plotRight) return -1
        return ((x - plotLeft) / plotSlot).toInt().coerceIn(0, values.lastIndex)
    }

    private fun isAvailable(index: Int): Boolean = available.getOrNull(index) != false

    private fun updateStats() {
        var count = 0
        var sum = 0L
        var maximum = 0L
        var minimum = Long.MAX_VALUE
        values.indices.forEach { index ->
            if (isAvailable(index)) {
                val value = values[index].coerceAtLeast(0L)
                count++
                sum += value
                maximum = max(maximum, value)
                minimum = min(minimum, value)
            }
        }

        hasAvailableData = count > 0
        chartMaxValue = if (hasAvailableData) maximum else 0L
        chartAverageValue = if (hasAvailableData) sum / count else 0L
        chartMinimumValue = if (hasAvailableData) minimum else 0L
        barScaleMax = chartMaxValue.coerceAtLeast(1L)
        summaryAverageText = if (hasAvailableData) {
            "Avg ${Formatters.usageDuration(chartAverageValue)}"
        } else {
            ""
        }
        summaryMaximumText = if (hasAvailableData) {
            "Max ${Formatters.usageDuration(chartMaxValue)}"
        } else {
            ""
        }
        summaryMinimumText = if (hasAvailableData) {
            "Min ${Formatters.usageDuration(chartMinimumValue)}"
        } else {
            ""
        }
        averageLineText = summaryAverageText
        maxAxisLabel = Formatters.usageDuration(chartMaxValue)
        midAxisLabel = Formatters.usageDuration(chartMaxValue / 2L)
        zeroAxisLabel = Formatters.usageDuration(0L)
    }

    private fun updateSelectedReadout() {
        val index = selectedIndex
        if (index !in values.indices) {
            selectedLabelText = ""
            selectedValueText = ""
            return
        }
        val isAvailable = isAvailable(index)
        selectedLabelText = labels.getOrNull(index)?.takeIf { it.isNotBlank() }
            ?: "Day ${index + 1}"
        selectedValueText = if (isAvailable) {
            Formatters.usageDuration(values[index])
        } else {
            "No data"
        }
        readoutValuePaint.color = if (isAvailable) tealDarkColor else textSecondaryColor
    }

    private fun restartBarAnimation() {
        barAnimator.cancel()
        if (values.isEmpty() || !isAttachedToWindow || !isLaidOut || isInEditMode) {
            animationProgress = 1f
            return
        }
        animationProgress = 0f
        lastAnimationFrameMs = 0L
        barAnimator.start()
    }

    private fun updateBarShaders(top: Float, bottom: Float) {
        if (top == shaderTop && bottom == shaderBottom) return
        shaderTop = top
        shaderBottom = bottom
        if (bottom - top < 1f) {
            barPaint.shader = null
            selectedBarPaint.shader = null
            return
        }
        barPaint.shader = LinearGradient(
            0f,
            bottom,
            0f,
            top,
            barGradientColors,
            gradientPositions,
            Shader.TileMode.CLAMP
        )
        selectedBarPaint.shader = LinearGradient(
            0f,
            bottom,
            0f,
            top,
            selectedBarGradientColors,
            gradientPositions,
            Shader.TileMode.CLAMP
        )
    }

    private fun syncDayMetrics() {
        val textSize = dayTextPaint.textSize
        if (textSize == dayMetricsTextSize) return
        dayMetricsTextSize = textSize
        dayMetrics = dayTextPaint.fontMetrics
    }

    private fun selectedDayDescription(): String {
        val index = selectedIndex
        if (index !in values.indices) return "No usage data"
        val label = labels.getOrNull(index)?.takeIf { it.isNotBlank() } ?: "Day ${index + 1}"
        val value = if (isAvailable(index)) {
            Formatters.usageDuration(values[index])
        } else {
            "no data"
        }
        return "$label: $value"
    }

    private fun updateContentDescription() {
        contentDescription = if (values.isEmpty()) {
            "No usage data"
        } else if (!hasAvailableData) {
            "${selectedDayDescription()}. Usage data is unavailable."
        } else {
            val average = Formatters.usageDuration(chartAverageValue)
            val maximum = Formatters.usageDuration(chartMaxValue)
            val minimum = Formatters.usageDuration(chartMinimumValue)
            "${selectedDayDescription()}. Average $average, maximum $maximum, " +
                "minimum $minimum. Tap or drag to inspect."
        }
    }

    private fun shouldShowSummary(contentWidth: Float, contentHeight: Float): Boolean {
        return contentWidth >= dp(150f) && contentHeight >= dp(90f)
    }

    private fun fitText(text: String, paint: Paint, maxWidth: Float): String {
        if (maxWidth <= 0f || text.isEmpty()) return ""
        if (paint.measureText(text) <= maxWidth) return text

        val ellipsis = "…"
        if (paint.measureText(ellipsis) > maxWidth) return ""

        var low = 0
        var high = text.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (paint.measureText(text.substring(0, mid) + ellipsis) <= maxWidth) {
                low = mid
            } else {
                high = mid - 1
            }
        }
        return text.substring(0, low).trimEnd() + ellipsis
    }

    private fun blend(color: Int, target: Int, amount: Float): Int {
        val fraction = amount.coerceIn(0f, 1f)
        val inverse = 1f - fraction
        return Color.rgb(
            (Color.red(color) * inverse + Color.red(target) * fraction).toInt(),
            (Color.green(color) * inverse + Color.green(target) * fraction).toInt(),
            (Color.blue(color) * inverse + Color.blue(target) * fraction).toInt()
        )
    }

    private fun dp(value: Float): Float = value * density
}