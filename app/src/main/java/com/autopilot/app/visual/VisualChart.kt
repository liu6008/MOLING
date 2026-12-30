package com.autopilot.app.visual

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.view.View
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 聊天内图表：原生 Canvas 绘制，不引入 WebView / 图表库。
 * 支持折线、面积、柱状、堆叠柱、横向柱、饼图、环形图、散点、雷达。
 * 浅色/深色自动配色；数据点用标准 labels + series 结构，AI 生成成本低。
 */
class VisualChartView(
    context: Context,
    private val spec: ChartSpec,
    private val theme: VisualTheme,
    private val viewportWidth: Int
) : View(context) {

    val preferredHeight: Int = when (spec.type) {
        "hbar" -> max(theme.dp(180), spec.labels.size * theme.dp(30) + theme.dp(54))
        "radar" -> theme.dp(268)
        "pie", "donut" -> theme.dp(218)
        "scatter" -> theme.dp(252)
        else -> theme.dp(226)
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.chartGrid
        strokeWidth = max(1f, theme.dp(0.8f))
        style = Paint.Style.STROKE
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.chartAxis
        strokeWidth = max(1.2f, theme.dp(1f))
        style = Paint.Style.STROKE
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.chartText
        textSize = theme.sp(10.2f)
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val xLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.chartText
        textSize = theme.sp(10.2f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textMuted
        textSize = theme.sp(10f)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textSecondary
        textSize = theme.sp(9.8f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val centerBigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textPrimary
        textSize = theme.sp(17f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val centerSmallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textMuted
        textSize = theme.sp(10f)
        textAlign = Paint.Align.CENTER
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val radarLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textSecondary
        textSize = theme.sp(10.5f)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val path = Path()
    private val rect = RectF()
    private val oval = RectF()

    init {
        contentDescription = buildString {
            append("图表")
            if (spec.title.isNotBlank()) append("：").append(spec.title)
            append("，").append(typeLabel(spec.type)).append("，").append(spec.series.size).append(" 个数据系列")
        }
    }

    private fun typeLabel(t: String): String = when (t) {
        "line" -> "折线图"
        "area" -> "面积图"
        "bar" -> "柱状图"
        "stacked_bar" -> "堆叠柱状图"
        "hbar" -> "横向柱状图"
        "pie" -> "饼图"
        "donut" -> "环形图"
        "scatter" -> "散点图"
        "radar" -> "雷达图"
        else -> t
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(widthMeasureSpec)
        } else viewportWidth.coerceAtLeast(theme.dp(200))
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val h = if (hMode == MeasureSpec.EXACTLY) MeasureSpec.getSize(heightMeasureSpec) else preferredHeight
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return
        when (spec.type) {
            "line", "area" -> drawStandard(canvas, w, h, bars = false, stacked = false)
            "bar" -> drawStandard(canvas, w, h, bars = true, stacked = false)
            "stacked_bar" -> drawStandard(canvas, w, h, bars = true, stacked = true)
            "hbar" -> drawHorizontalBars(canvas, w, h)
            "pie", "donut" -> drawPie(canvas, w, h, spec.type == "donut")
            "scatter" -> drawScatter(canvas, w, h)
            "radar" -> drawRadar(canvas, w, h)
            else -> drawEmpty(canvas, w, h)
        }
    }

    private fun drawEmpty(canvas: Canvas, w: Float, h: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.textMuted
            textSize = theme.sp(12f)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("暂无数据", w / 2f, h / 2f + p.textSize * 0.35f, p)
    }

    private fun textY(centerY: Float, paint: Paint): Float = centerY + paint.textSize * 0.35f

    private fun truncate(text: String, paint: Paint, maxWidth: Float): String {
        if (text.isEmpty() || paint.measureText(text) <= maxWidth) return text
        val ell = "…"
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + ell) > maxWidth) end--
        return text.substring(0, end) + ell
    }

    private fun colorOf(index: Int): Int = theme.paletteColor(index)

    private fun compact(v: Double, withUnit: Boolean = false): String =
        VisualJson.compact(v, if (withUnit) spec.unit else "")

    // ───────────── 折线 / 面积 / 柱状 / 堆叠柱 ─────────────

    private fun drawStandard(canvas: Canvas, w: Float, h: Float, bars: Boolean, stacked: Boolean) {
        val labels = spec.labels
        val n = labels.size
        val series = spec.series
        if (n == 0 || series.isEmpty()) { drawEmpty(canvas, w, h); return }

        var dataMin = Double.MAX_VALUE
        var dataMax = -Double.MAX_VALUE
        var hasValue = false
        if (stacked) {
            var minSum = 0.0
            var maxSum = 0.0
            for (i in 0 until n) {
                var pos = 0.0
                var neg = 0.0
                for (s in series) {
                    val v = s.values.getOrNull(i) ?: continue
                    if (v >= 0) pos += v else neg += v
                }
                maxSum = max(maxSum, pos)
                minSum = min(minSum, neg)
                if (pos != 0.0 || neg != 0.0) hasValue = true
            }
            dataMin = minSum
            dataMax = maxSum
        } else {
            for (s in series) for (v in s.values) {
                if (v == null) continue
                hasValue = true
                dataMin = min(dataMin, v)
                dataMax = max(dataMax, v)
            }
            if (!hasValue) { drawEmpty(canvas, w, h); return }
            if (bars || spec.type == "area") {
                dataMin = min(dataMin, 0.0)
                dataMax = max(dataMax, 0.0)
            }
        }
        if (!hasValue) { drawEmpty(canvas, w, h); return }

        val scale = VisualJson.niceScale(dataMin, dataMax, 4)
        val niceMin = scale[0]
        val niceMax = scale[1]
        val step = scale[2]
        val ticks = VisualJson.tickValues(niceMin, niceMax, step)
        val range = (niceMax - niceMin).takeIf { it > 1e-12 } ?: 1.0

        tickPaint.textAlign = Paint.Align.RIGHT
        var maxTickW = 0f
        for (t in ticks) maxTickW = max(maxTickW, tickPaint.measureText(compact(t)))
        val left = max(theme.dp(32f), maxTickW + theme.dp(10f))
        val right = theme.dp(10f)
        val top = if (spec.showValues) theme.dp(26f) else theme.dp(14f)
        val hasXCaption = spec.xLabel.isNotBlank()
        val bottom = theme.dp(24f) + if (hasXCaption) theme.dp(13f) else 0f
        val plotLeft = left
        val plotRight = w - right
        val plotTop = top
        val plotBottom = h - bottom
        val plotW = plotRight - plotLeft
        val plotH = plotBottom - plotTop
        if (plotW <= 4f || plotH <= 4f) return

        fun yOf(v: Double): Float = plotBottom - ((v - niceMin) / range * plotH).toFloat()

        // 顶部单位/轴说明
        captionPaint.textAlign = Paint.Align.LEFT
        val caption = buildString {
            if (spec.yLabel.isNotBlank()) append(spec.yLabel)
            if (spec.unit.isNotBlank()) {
                if (isNotEmpty()) append("（").append(spec.unit).append("）") else append("单位：").append(spec.unit)
            }
        }
        if (caption.isNotBlank()) {
            canvas.drawText(truncate(caption, captionPaint, w - theme.dp(16f)), theme.dp(2f), theme.dp(11f), captionPaint)
        }

        // 网格 + Y 轴刻度
        for (t in ticks) {
            val y = yOf(t)
            if (y < plotTop - 0.5f || y > plotBottom + 0.5f) continue
            canvas.drawLine(plotLeft, y, plotRight, y, if (t == 0.0) axisPaint else gridPaint)
            canvas.drawText(compact(t), plotLeft - theme.dp(6f), textY(y, tickPaint), tickPaint)
        }
        // X 轴基线
        canvas.drawLine(plotLeft, plotBottom, plotRight, plotBottom, axisPaint)
        canvas.drawLine(plotLeft, plotTop, plotLeft, plotBottom, axisPaint)

        val slot = plotW / n
        fun xCenter(i: Int): Float = plotLeft + slot * (i + 0.5f)
        val zeroY = yOf(0.0).coerceIn(plotTop, plotBottom)

        // X 轴标签（自动抽稀，避免拥挤）
        val maxLabelTicks = max(2, (plotW / theme.dp(46f)).toInt())
        val labelStep = max(1, ceil(n.toFloat() / maxLabelTicks).toInt())
        xLabelPaint.textAlign = Paint.Align.CENTER
        for (i in 0 until n step labelStep) {
            var cx = xCenter(i)
            val text = truncate(labels[i], xLabelPaint, max(slot * labelStep - theme.dp(4f), theme.dp(28f)))
            val tw = xLabelPaint.measureText(text)
            if (cx - tw / 2f < theme.dp(2f)) cx = theme.dp(2f) + tw / 2f
            if (cx + tw / 2f > w - theme.dp(2f)) cx = w - theme.dp(2f) - tw / 2f
            canvas.drawText(text, cx, plotBottom + theme.dp(15f), xLabelPaint)
        }
        if (hasXCaption) {
            captionPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(truncate(spec.xLabel, captionPaint, plotW), plotRight, h - theme.dp(3f), captionPaint)
        }

        val valueLimit = when {
            bars -> n * series.size <= 24
            else -> n * series.size <= 24
        }

        if (!bars) {
            // 折线 / 面积逐系列绘制
            for ((si, s) in series.withIndex()) {
                val color = colorOf(si)
                // 连续有效点分段，缺失值自动断线
                var i = 0
                while (i < n) {
                    while (i < n && s.values.getOrNull(i) == null) i++
                    if (i >= n) break
                    var end = i
                    while (end < n && s.values.getOrNull(end) != null) end++
                    if (end - i >= 2) {
                        path.reset()
                        for (k in i until end) {
                            val x = xCenter(k)
                            val y = yOf(s.values[k]!!)
                            if (k == i) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        if (spec.type == "area") {
                            val fill = Path()
                            fill.addPath(path)
                            fill.lineTo(xCenter(end - 1), zeroY)
                            fill.lineTo(xCenter(i), zeroY)
                            fill.close()
                            fillPaint.color = theme.alpha(color, if (theme.isDark) 0.20f else 0.14f)
                            fillPaint.style = Paint.Style.FILL
                            canvas.drawPath(fill, fillPaint)
                        }
                        strokePaint.color = color
                        strokePaint.strokeWidth = theme.dp(2.2f)
                        canvas.drawPath(path, strokePaint)
                    }
                    i = end
                }
                // 数据点圆点 + 数值标签
                val dense = n > 36
                for (k in 0 until n) {
                    val v = s.values.getOrNull(k) ?: continue
                    val x = xCenter(k)
                    val y = yOf(v)
                    fillPaint.color = color
                    fillPaint.style = Paint.Style.FILL
                    canvas.drawCircle(x, y, theme.dp(if (series.size > 2) 2.5f else 3.1f), fillPaint)
                    if (spec.showValues && valueLimit && !dense) {
                        valuePaint.color = theme.textSecondary
                        valuePaint.textAlign = Paint.Align.CENTER
                        val label = compact(v, true)
                        val lx = x.coerceIn(
                            valuePaint.measureText(label) / 2f + theme.dp(1f),
                            w - valuePaint.measureText(label) / 2f - theme.dp(1f)
                        )
                        canvas.drawText(label, lx, max(y - theme.dp(7f), theme.dp(10f)), valuePaint)
                    }
                }
            }
        } else if (!stacked) {
            // 分组柱状图
            val groupW = slot * 0.66f
            val barW = groupW / series.size
            for ((si, s) in series.withIndex()) {
                val color = colorOf(si)
                fillPaint.color = theme.alpha(color, 0.94f)
                fillPaint.style = Paint.Style.FILL
                for (i in 0 until n) {
                    val v = s.values.getOrNull(i) ?: continue
                    val topY = yOf(v)
                    val leftX = plotLeft + i * slot + (slot - groupW) / 2f + si * barW
                    val drawW = max(theme.dp(1.2f), barW - if (barW > theme.dp(4f)) theme.dp(1.2f) else 0f)
                    rect.set(leftX, min(topY, zeroY), leftX + drawW, max(topY, zeroY))
                    if (rect.height() < theme.dp(1f)) rect.bottom = rect.top + theme.dp(1f)
                    val r = min(theme.dp(4f), min(drawW / 2f, rect.height() / 2f))
                    canvas.drawRoundRect(rect, r, r, fillPaint)
                    if (spec.showValues && valueLimit) {
                        valuePaint.color = theme.textSecondary
                        valuePaint.textAlign = Paint.Align.CENTER
                        val label = compact(v, true)
                        val cx = leftX + drawW / 2f
                        val lx = cx.coerceIn(
                            valuePaint.measureText(label) / 2f + theme.dp(1f),
                            w - valuePaint.measureText(label) / 2f - theme.dp(1f)
                        )
                        val ly = if (v >= 0) topY - theme.dp(5f) else topY + theme.dp(13f)
                        canvas.drawText(label, lx, ly.coerceAtLeast(theme.dp(11f)), valuePaint)
                    }
                }
            }
        } else {
            // 堆叠柱状图
            val groupW = slot * 0.58f
            for (i in 0 until n) {
                var posBase = 0.0
                var negBase = 0.0
                val leftX = plotLeft + i * slot + (slot - groupW) / 2f
                for ((si, s) in series.withIndex()) {
                    val v = s.values.getOrNull(i) ?: continue
                    if (v == 0.0) continue
                    val base = if (v >= 0) posBase else negBase
                    val end = base + v
                    if (v >= 0) posBase = end else negBase = end
                    val y1 = yOf(base)
                    val y2 = yOf(end)
                    rect.set(leftX, min(y1, y2), leftX + groupW, max(y1, y2))
                    if (rect.height() < theme.dp(1f)) rect.bottom = rect.top + theme.dp(1f)
                    fillPaint.color = theme.alpha(colorOf(si), 0.94f)
                    fillPaint.style = Paint.Style.FILL
                    val r = min(theme.dp(3f), min(groupW / 2f, rect.height() / 2f))
                    canvas.drawRoundRect(rect, r, r, fillPaint)
                }
                if (spec.showValues && n <= 24) {
                    val total = if (posBase != 0.0) posBase else negBase
                    if (total != 0.0) {
                        valuePaint.color = theme.textSecondary
                        valuePaint.textAlign = Paint.Align.CENTER
                        val label = compact(total, true)
                        val cx = leftX + groupW / 2f
                        val lx = cx.coerceIn(
                            valuePaint.measureText(label) / 2f + theme.dp(1f),
                            w - valuePaint.measureText(label) / 2f - theme.dp(1f)
                        )
                        val y = if (total >= 0) yOf(total) - theme.dp(6f) else yOf(total) + theme.dp(13f)
                        canvas.drawText(label, lx, y.coerceAtLeast(theme.dp(11f)), valuePaint)
                    }
                }
            }
        }
    }

    // ───────────── 横向柱状图 ─────────────

    private fun drawHorizontalBars(canvas: Canvas, w: Float, h: Float) {
        val labels = spec.labels
        val n = labels.size
        val series = spec.series
        if (n == 0 || series.isEmpty()) { drawEmpty(canvas, w, h); return }

        var dataMin = 0.0
        var dataMax = 0.0
        var hasValue = false
        for (s in series) for (v in s.values) {
            if (v == null) continue
            hasValue = true
            dataMin = min(dataMin, v)
            dataMax = max(dataMax, v)
        }
        if (!hasValue) { drawEmpty(canvas, w, h); return }
        val scale = VisualJson.niceScale(dataMin, dataMax, 4)
        val niceMin = scale[0]
        val niceMax = scale[1]
        val step = scale[2]
        val range = (niceMax - niceMin).takeIf { it > 1e-12 } ?: 1.0
        val ticks = VisualJson.tickValues(niceMin, niceMax, step)

        tickPaint.textAlign = Paint.Align.RIGHT
        var maxLabelW = 0f
        for (l in labels) maxLabelW = max(maxLabelW, tickPaint.measureText(l))
        val labelCap = min(maxLabelW, theme.dp(92f))
        val left = labelCap + theme.dp(14f)
        val showVals = spec.showValues && n * series.size <= 20
        val right = if (showVals) theme.dp(46f) else theme.dp(14f)
        val top = theme.dp(14f)
        val bottom = theme.dp(22f) + if (spec.xLabel.isNotBlank()) theme.dp(12f) else 0f
        val plotLeft = left
        val plotRight = w - right
        val plotTop = top
        val plotBottom = h - bottom
        val plotW = plotRight - plotLeft
        val plotH = plotBottom - plotTop
        if (plotW <= 4f || plotH <= 4f) return

        fun xOf(v: Double): Float = plotLeft + ((v - niceMin) / range * plotW).toFloat()

        captionPaint.textAlign = Paint.Align.LEFT
        val caption = buildString {
            if (spec.xLabel.isNotBlank()) append(spec.xLabel)
            if (spec.unit.isNotBlank()) {
                if (isNotEmpty()) append("（").append(spec.unit).append("）") else append("单位：").append(spec.unit)
            }
        }
        if (caption.isNotBlank()) {
            canvas.drawText(truncate(caption, captionPaint, plotW), theme.dp(2f), theme.dp(11f), captionPaint)
        }

        // 纵向网格 + 数值刻度
        for (t in ticks) {
            val x = xOf(t)
            if (x < plotLeft - 0.5f || x > plotRight + 0.5f) continue
            canvas.drawLine(x, plotTop, x, plotBottom, if (t == 0.0) axisPaint else gridPaint)
            xLabelPaint.textAlign = Paint.Align.CENTER
            val txt = compact(t)
            val tw = xLabelPaint.measureText(txt)
            val tx = x.coerceIn(plotLeft + tw / 2f, w - tw / 2f - theme.dp(1f))
            canvas.drawText(txt, tx, plotBottom + theme.dp(14f), xLabelPaint)
        }
        val zeroX = xOf(0.0).coerceIn(plotLeft, plotRight)

        val slotH = plotH / n
        val groupH = slotH * 0.62f
        val barH = groupH / series.size
        for (i in 0 until n) {
            val cy = plotTop + slotH * (i + 0.5f)
            tickPaint.textAlign = Paint.Align.RIGHT
            val label = truncate(labels[i], tickPaint, maxLabelW.coerceAtMost(theme.dp(92f)) + 0.1f)
            canvas.drawText(label, plotLeft - theme.dp(8f), textY(cy, tickPaint), tickPaint)
            for ((si, s) in series.withIndex()) {
                val v = s.values.getOrNull(i) ?: continue
                val x2 = xOf(v)
                val topY = cy - groupH / 2f + si * barH
                val drawH = max(theme.dp(1.2f), barH - if (barH > theme.dp(4f)) theme.dp(1.2f) else 0f)
                rect.set(min(zeroX, x2), topY, max(zeroX, x2), topY + drawH)
                if (rect.width() < theme.dp(1f)) rect.right = rect.left + theme.dp(1f)
                fillPaint.color = theme.alpha(colorOf(si), 0.94f)
                fillPaint.style = Paint.Style.FILL
                val r = min(theme.dp(4f), min(drawH / 2f, rect.width() / 2f))
                canvas.drawRoundRect(rect, r, r, fillPaint)
                if (showVals) {
                    valuePaint.color = theme.textSecondary
                    val text = compact(v, true)
                    val tw = valuePaint.measureText(text)
                    if (v >= 0) {
                        valuePaint.textAlign = Paint.Align.LEFT
                        val lx = (x2 + theme.dp(4f)).coerceAtMost(w - tw - theme.dp(1f))
                        canvas.drawText(text, lx, textY(topY + drawH / 2f, valuePaint), valuePaint)
                    } else {
                        valuePaint.textAlign = Paint.Align.RIGHT
                        val lx = (x2 - theme.dp(4f)).coerceAtLeast(tw + theme.dp(1f))
                        canvas.drawText(text, lx, textY(topY + drawH / 2f, valuePaint), valuePaint)
                    }
                }
            }
        }
        if (spec.xLabel.isNotBlank()) {
            captionPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(truncate(spec.xLabel, captionPaint, plotW), plotRight, h - theme.dp(3f), captionPaint)
        }
    }

    // ───────────── 饼图 / 环形图 ─────────────

    private fun drawPie(canvas: Canvas, w: Float, h: Float, donut: Boolean) {
        val s = spec.series.firstOrNull() ?: run { drawEmpty(canvas, w, h); return }
        val labels = spec.labels
        val values = s.values
        val total = values.sumOf { it ?: 0.0 }
        if (total <= 0.0) { drawEmpty(canvas, w, h); return }
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) * if (donut) 0.41f else 0.38f
        oval.set(cx - r, cy - r, cx + r, cy + r)
        val positiveCount = values.count { (it ?: 0.0) > 0.0 }
        val gap = if (positiveCount > 1) 1.4f else 0f
        var start = -90f
        fillPaint.style = Paint.Style.FILL
        for (i in values.indices) {
            val v = values[i] ?: 0.0
            if (v <= 0.0) continue
            val sweep = (v / total * 360.0).toFloat()
            fillPaint.color = colorOf(i)
            canvas.drawArc(oval, start + gap / 2f, max(0.5f, sweep - gap), true, fillPaint)
            start += sweep
        }
        if (donut) {
            fillPaint.color = theme.card
            canvas.drawCircle(cx, cy, r * 0.57f, fillPaint)
            centerSmallPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("总计", cx, cy - theme.dp(11f), centerSmallPaint)
            centerBigPaint.textAlign = Paint.Align.CENTER
            var totalText = compact(total, false)
            while (totalText.length > 2 && centerBigPaint.measureText(totalText) > r * 1.02f) {
                totalText = totalText.dropLast(2) + "…"
            }
            canvas.drawText(totalText, cx, cy + theme.dp(9f), centerBigPaint)
            if (spec.unit.isNotBlank()) {
                centerSmallPaint.textAlign = Paint.Align.CENTER
                canvas.drawText(spec.unit, cx, cy + theme.dp(23f), centerSmallPaint)
            }
        }
    }

    // ───────────── 散点图 ─────────────

    private fun drawScatter(canvas: Canvas, w: Float, h: Float) {
        val all = spec.series.flatMap { it.points }
        if (all.isEmpty()) { drawEmpty(canvas, w, h); return }
        var xMin = Double.MAX_VALUE; var xMax = -Double.MAX_VALUE
        var yMin = Double.MAX_VALUE; var yMax = -Double.MAX_VALUE
        for (p in all) {
            xMin = min(xMin, p.x); xMax = max(xMax, p.x)
            yMin = min(yMin, p.y); yMax = max(yMax, p.y)
        }
        val xs = VisualJson.niceScale(xMin, xMax, 4)
        val ys = VisualJson.niceScale(yMin, yMax, 4)
        val xTicks = VisualJson.tickValues(xs[0], xs[1], xs[2])
        val yTicks = VisualJson.tickValues(ys[0], ys[1], ys[2])
        val xRange = (xs[1] - xs[0]).takeIf { it > 1e-12 } ?: 1.0
        val yRange = (ys[1] - ys[0]).takeIf { it > 1e-12 } ?: 1.0

        tickPaint.textAlign = Paint.Align.RIGHT
        var maxTickW = 0f
        for (t in yTicks) maxTickW = max(maxTickW, tickPaint.measureText(compact(t)))
        val left = max(theme.dp(34f), maxTickW + theme.dp(10f))
        val right = theme.dp(12f)
        val top = theme.dp(18f)
        val bottom = theme.dp(24f) + if (spec.xLabel.isNotBlank()) theme.dp(12f) else 0f
        val plotLeft = left; val plotRight = w - right
        val plotTop = top; val plotBottom = h - bottom
        val plotW = plotRight - plotLeft; val plotH = plotBottom - plotTop
        if (plotW <= 4f || plotH <= 4f) return

        fun xOf(v: Double): Float = plotLeft + ((v - xs[0]) / xRange * plotW).toFloat()
        fun yOf(v: Double): Float = plotBottom - ((v - ys[0]) / yRange * plotH).toFloat()

        captionPaint.textAlign = Paint.Align.LEFT
        val capY = buildString {
            if (spec.yLabel.isNotBlank()) append(spec.yLabel)
            if (spec.unit.isNotBlank()) { if (isNotEmpty()) append("（").append(spec.unit).append("）") }
        }
        if (capY.isNotBlank()) canvas.drawText(truncate(capY, captionPaint, w - theme.dp(12f)), theme.dp(2f), theme.dp(11f), captionPaint)

        for (t in yTicks) {
            val y = yOf(t)
            if (y < plotTop - 0.5f || y > plotBottom + 0.5f) continue
            canvas.drawLine(plotLeft, y, plotRight, y, if (t == 0.0) axisPaint else gridPaint)
            canvas.drawText(compact(t), plotLeft - theme.dp(6f), textY(y, tickPaint), tickPaint)
        }
        xLabelPaint.textAlign = Paint.Align.CENTER
        val xStep = max(1, ceil(xTicks.size / max(2, (plotW / theme.dp(52f)).toInt()).toFloat()).toInt())
        for (i in xTicks.indices step xStep) {
            val x = xOf(xTicks[i])
            if (x < plotLeft - 0.5f || x > plotRight + 0.5f) continue
            canvas.drawLine(x, plotTop, x, plotBottom, if (xTicks[i] == 0.0) axisPaint else gridPaint)
            val txt = compact(xTicks[i])
            val tw = xLabelPaint.measureText(txt)
            val tx = x.coerceIn(tw / 2f + theme.dp(1f), w - tw / 2f - theme.dp(1f))
            canvas.drawText(txt, tx, plotBottom + theme.dp(15f), xLabelPaint)
        }
        canvas.drawLine(plotLeft, plotBottom, plotRight, plotBottom, axisPaint)
        canvas.drawLine(plotLeft, plotTop, plotLeft, plotBottom, axisPaint)
        if (spec.xLabel.isNotBlank()) {
            captionPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(truncate(spec.xLabel, captionPaint, plotW), plotRight, h - theme.dp(3f), captionPaint)
        }

        fillPaint.style = Paint.Style.FILL
        for ((si, s) in spec.series.withIndex()) {
            fillPaint.color = theme.alpha(colorOf(si), 0.86f)
            for (p in s.points) {
                val x = xOf(p.x).coerceIn(plotLeft, plotRight)
                val y = yOf(p.y).coerceIn(plotTop, plotBottom)
                canvas.drawCircle(x, y, theme.dp(4f), fillPaint)
            }
        }
    }

    // ───────────── 雷达图 ─────────────

    private fun drawRadar(canvas: Canvas, w: Float, h: Float) {
        val labels = spec.labels
        val n = labels.size
        val series = spec.series
        if (n < 3 || series.isEmpty()) { drawEmpty(canvas, w, h); return }
        var maxVal = 0.0
        for (s in series) for (v in s.values) if (v != null) maxVal = max(maxVal, v)
        if (maxVal <= 0.0) maxVal = 1.0
        val niceMax = VisualJson.niceScale(0.0, maxVal, 4)[1].takeIf { it > 0.0 } ?: 1.0

        captionPaint.textAlign = Paint.Align.LEFT
        val cap = buildString {
            if (spec.unit.isNotBlank()) append("单位：").append(spec.unit)
        }
        if (cap.isNotBlank()) canvas.drawText(cap, theme.dp(2f), theme.dp(11f), captionPaint)

        val cx = w / 2f
        val cy = h / 2f + theme.dp(2f)
        val radius = min(w * 0.33f, h * 0.34f)
        val rings = 4
        fun angleOf(i: Int): Double = (-90.0 + 360.0 * i / n) * Math.PI / 180.0
        fun pointAt(i: Int, ratio: Float): Pair<Float, Float> {
            val a = angleOf(i)
            return Pair(cx + (cos(a) * radius * ratio).toFloat(), cy + (sin(a) * radius * ratio).toFloat())
        }

        // 网格：同心多边形 + 轴线
        for (ring in 1..rings) {
            val ratio = ring.toFloat() / rings
            path.reset()
            for (i in 0 until n) {
                val (x, y) = pointAt(i, ratio)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            canvas.drawPath(path, if (ring == rings) axisPaint else gridPaint)
        }
        for (i in 0 until n) {
            val (x, y) = pointAt(i, 1f)
            canvas.drawLine(cx, cy, x, y, gridPaint)
        }

        // 数据多边形
        for ((si, s) in series.withIndex()) {
            val color = colorOf(si)
            path.reset()
            for (i in 0 until n) {
                val v = (s.values.getOrNull(i) ?: 0.0).coerceAtLeast(0.0)
                val ratio = (v / niceMax).toFloat().coerceIn(0f, 1f)
                val (x, y) = pointAt(i, ratio)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            fillPaint.color = theme.alpha(color, if (theme.isDark) 0.22f else 0.16f)
            fillPaint.style = Paint.Style.FILL
            canvas.drawPath(path, fillPaint)
            strokePaint.color = color
            strokePaint.strokeWidth = theme.dp(2.2f)
            canvas.drawPath(path, strokePaint)
            fillPaint.color = color
            fillPaint.style = Paint.Style.FILL
            for (i in 0 until n) {
                val v = (s.values.getOrNull(i) ?: 0.0).coerceAtLeast(0.0)
                val ratio = (v / niceMax).toFloat().coerceIn(0f, 1f)
                val (x, y) = pointAt(i, ratio)
                canvas.drawCircle(x, y, theme.dp(2.8f), fillPaint)
            }
        }

        // 维度标签
        val maxLabelW = min(theme.dp(76f), w * 0.28f)
        for (i in 0 until n) {
            val a = angleOf(i)
            val lx = cx + (cos(a) * (radius + theme.dp(14f))).toFloat()
            val ly = cy + (sin(a) * (radius + theme.dp(14f))).toFloat()
            val text = truncate(labels[i], radarLabelPaint, maxLabelW)
            val tw = radarLabelPaint.measureText(text)
            val dx = cos(a)
            radarLabelPaint.textAlign = when {
                dx > 0.25 -> Paint.Align.LEFT
                dx < -0.25 -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            var drawX = lx
            when (radarLabelPaint.textAlign) {
                Paint.Align.LEFT -> drawX = lx.coerceAtMost(w - tw - theme.dp(2f))
                Paint.Align.RIGHT -> drawX = lx.coerceAtLeast(tw + theme.dp(2f))
                else -> drawX = lx.coerceIn(tw / 2f + theme.dp(2f), w - tw / 2f - theme.dp(2f))
            }
            val dy = when {
                abs(dx) <= 0.25 && sin(a) < 0 -> ly - theme.dp(2f)
                abs(dx) <= 0.25 -> ly + theme.dp(10f)
                else -> textY(ly, radarLabelPaint)
            }
            canvas.drawText(text, drawX, dy.coerceIn(theme.dp(11f), h - theme.dp(3f)), radarLabelPaint)
        }
    }
}
