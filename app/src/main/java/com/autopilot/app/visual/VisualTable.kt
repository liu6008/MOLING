package com.autopilot.app.visual

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import kotlin.math.ceil
import kotlin.math.max

/**
 * 聊天内表格：Canvas 自绘，完整展示全部行（不截断）；列多时自动横向滚动。
 * 布局在构造时一次性算好，滑动与重绘都不会重复测量文字。
 */
class VisualTableView(
    context: Context,
    private val spec: TableSpec,
    private val theme: VisualTheme,
    viewportWidth: Int
) : View(context) {

    private val cols = spec.columns.size
    private val rowCount = spec.rows.size
    private val padH = theme.dp(10f)
    private val padV = theme.dp(8f)
    private val minRowH = theme.dp(34f)
    private val headerMinH = theme.dp(36f)
    private val minColW = theme.dp(44f)
    private val maxColW = theme.dp(200f)
    private val corner = theme.dp(10f)
    private val headerH: Float
    private val rowH: FloatArray
    private val rowY: FloatArray
    private val colX: FloatArray
    private val colW: FloatArray
    private val headerLayouts: Array<StaticLayout?>
    private val bodyLayouts: Array<Array<StaticLayout?>>
    private val totalW: Float
    private val totalH: Float

    var overflows: Boolean = false
        private set

    private val headerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.accentSoft; style = Paint.Style.FILL }
    private val rowBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.divider
        strokeWidth = max(1f, theme.dp(0.8f))
        style = Paint.Style.STROKE
    }
    private val headerTextPaint = textPaint(theme.sp(13f), theme.accentText, true)
    private val bodyTextPaint = textPaint(theme.sp(13f), theme.textPrimary, false)
    private val headerPath = Path()
    private val rectTmp = RectF()

    init {
        val vw = if (viewportWidth > 0) viewportWidth else theme.dp(280)
        val desired = FloatArray(cols)
        for (c in 0 until cols) {
            var maxW = measureLines(spec.columns[c], headerTextPaint)
            for (r in 0 until rowCount) maxW = max(maxW, measureLines(spec.rows[r].getOrNull(c) ?: "", bodyTextPaint))
            desired[c] = (maxW + padH * 2 + theme.dp(2f)).coerceIn(minColW, maxColW)
        }
        val sumDesired = desired.sum()
        overflows = sumDesired > vw + 0.5f
        colW = FloatArray(cols)
        if (!overflows) {
            val extra = (vw - sumDesired).coerceAtLeast(0f)
            val weightSum = desired.sum().coerceAtLeast(1f)
            for (c in 0 until cols) colW[c] = desired[c] + extra * (desired[c] / weightSum)
            totalW = vw.toFloat()
        } else {
            for (c in 0 until cols) colW[c] = desired[c]
            totalW = sumDesired
        }
        colX = FloatArray(cols)
        var x = 0f
        for (c in 0 until cols) {
            colX[c] = x
            x += colW[c]
        }

        headerLayouts = arrayOfNulls(cols)
        var maxHeaderTextH = 0f
        for (c in 0 until cols) {
            val align = layoutAlign(spec.aligns.getOrNull(c))
            val layout = buildLayout(spec.columns[c], headerTextPaint, (colW[c] - padH * 2).toInt(), align)
            headerLayouts[c] = layout
            maxHeaderTextH = max(maxHeaderTextH, (layout?.height ?: 0).toFloat())
        }
        headerH = max(headerMinH, maxHeaderTextH + padV * 2)

        rowH = FloatArray(rowCount)
        rowY = FloatArray(rowCount)
        bodyLayouts = Array(rowCount) { arrayOfNulls<StaticLayout>(cols) }
        var y = headerH
        for (r in 0 until rowCount) {
            rowY[r] = y
            var maxCellH = 0f
            val row = spec.rows[r]
            for (c in 0 until cols) {
                val align = layoutAlign(spec.aligns.getOrNull(c))
                val layout = buildLayout(row.getOrNull(c) ?: "", bodyTextPaint, (colW[c] - padH * 2).toInt(), align)
                bodyLayouts[r][c] = layout
                maxCellH = max(maxCellH, (layout?.height ?: 0).toFloat())
            }
            val h = max(minRowH, maxCellH + padV * 2)
            rowH[r] = h
            y += h
        }
        totalH = y + theme.dp(2f)
        headerPath.addRoundRect(
            RectF(0f, 0f, totalW, headerH),
            floatArrayOf(corner, corner, corner, corner, 0f, 0f, 0f, 0f),
            Path.Direction.CW
        )
        contentDescription = buildString {
            append("表格")
            if (spec.title.isNotBlank()) append("：").append(spec.title)
            append("，").append(cols).append(" 列 ").append(rowCount).append(" 行")
        }
    }

    private fun textPaint(size: Float, color: Int, bold: Boolean): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.create("sans-serif", Typeface.NORMAL)
        }

    private fun layoutAlign(align: String?): Layout.Alignment = when (align) {
        "right" -> Layout.Alignment.ALIGN_OPPOSITE
        "center" -> Layout.Alignment.ALIGN_CENTER
        else -> Layout.Alignment.ALIGN_NORMAL
    }

    private fun measureLines(text: String, paint: Paint): Float {
        if (text.isEmpty()) return 0f
        var m = 0f
        for (line in text.split("\r\n", "\n", "\r")) {
            m = max(m, paint.measureText(line))
        }
        return m
    }

    private fun buildLayout(text: String, paint: TextPaint, width: Int, align: Layout.Alignment): StaticLayout? {
        if (text.isEmpty()) return null
        val safeW = max(1, width)
        val t = text.replace("\r\n", "\n").replace('\r', '\n')
        return StaticLayout.Builder.obtain(t, 0, t.length, paint, safeW)
            .setAlignment(align)
            .setIncludePad(false)
            .setLineSpacing(theme.dp(1.5f), 1.12f)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            ceil(totalW).toInt().coerceAtLeast(1),
            ceil(totalH).toInt().coerceAtLeast(1)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        // 行底色：斑马纹 + 高亮行
        for (r in 0 until rowCount) {
            val top = rowY[r]
            val bottom = top + rowH[r]
            when {
                r in spec.highlightRows -> {
                    rowBgPaint.color = theme.alpha(theme.accent, if (theme.isDark) 0.20f else 0.10f)
                    canvas.drawRect(0f, top, w, bottom, rowBgPaint)
                }
                r % 2 == 1 -> {
                    rowBgPaint.color = theme.subtle
                    canvas.drawRect(0f, top, w, bottom, rowBgPaint)
                }
            }
        }
        // 表头圆角底色
        canvas.drawPath(headerPath, headerBgPaint)

        // 行分隔线
        for (r in 0 until rowCount) {
            val lineY = rowY[r] + rowH[r]
            if (lineY < totalH - theme.dp(1f)) {
                canvas.drawLine(0f, lineY, w, lineY, linePaint)
            }
        }

        // 表头文字
        for (c in 0 until cols) {
            val layout = headerLayouts[c] ?: continue
            val ty = (headerH - layout.height) / 2f
            canvas.save()
            canvas.translate(colX[c] + padH, ty)
            layout.draw(canvas)
            canvas.restore()
        }

        // 单元格文字
        for (r in 0 until rowCount) {
            val top = rowY[r]
            val h = rowH[r]
            for (c in 0 until cols) {
                val layout = bodyLayouts[r][c] ?: continue
                val ty = top + (h - layout.height) / 2f
                canvas.save()
                canvas.translate(colX[c] + padH, ty)
                layout.draw(canvas)
                canvas.restore()
            }
        }
        rectTmp.setEmpty()
    }
}
