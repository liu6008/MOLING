package com.autopilot.app.visual

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

/** 指标卡、进度条、步骤条、时间线、对比卡的渲染。前两者用原生布局，后三者用 Canvas 精确排版。 */
object VisualSmallViews {

    private fun rounded(color: Int, radiusPx: Float, strokeColor: Int = 0, strokePx: Float = 0f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = radiusPx
            if (strokePx > 0f && strokeColor != 0) setStroke(max(1, strokePx.toInt()), strokeColor)
        }

    private fun lp(
        w: Int, h: Int, weight: Float = 0f,
        left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0
    ): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h, weight).apply {
        setMargins(left, top, right, bottom)
    }

    // ───────────── 指标卡 ─────────────

    fun buildMetrics(ctx: Context, spec: ViewSpec, theme: VisualTheme): View {
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val items = spec.metrics
        var i = 0
        while (i < items.size) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
                layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, bottom = if (i + 2 < items.size) theme.dp(8) else 0)
            }
            val pair = items.subList(i, min(i + 2, items.size))
            pair.forEachIndexed { idx, item ->
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(theme.dp(11), theme.dp(10), theme.dp(11), theme.dp(10))
                    background = rounded(theme.subtle, theme.dp(12).toFloat(), theme.subtleBorder, theme.dp(0.8f).toFloat())
                }
                val cardLp = if (pair.size == 1) {
                    lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                } else {
                    lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                        left = if (idx == 0) 0 else theme.dp(4),
                        right = if (idx == 0) theme.dp(4) else 0)
                }
                card.layoutParams = cardLp
                card.addView(TextView(ctx).apply {
                    text = item.label
                    textSize = 12f
                    setTextColor(theme.textSecondary)
                    maxLines = 2
                    includeFontPadding = false
                })
                val valueRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.BOTTOM
                    layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = theme.dp(4))
                }
                val itemColor = if (item.color.isNotBlank()) android.graphics.Color.parseColor(item.color) else theme.textPrimary
                valueRow.addView(TextView(ctx).apply {
                    text = item.value
                    textSize = 22f
                    setTextColor(itemColor)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    includeFontPadding = false
                    maxLines = 2
                })
                if (item.unit.isNotBlank()) {
                    valueRow.addView(TextView(ctx).apply {
                        text = item.unit
                        textSize = 11.5f
                        setTextColor(theme.textSecondary)
                        includeFontPadding = false
                        layoutParams = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, left = theme.dp(3), bottom = theme.dp(2))
                    })
                }
                card.addView(valueRow)
                if (item.delta.isNotBlank() || item.hint.isNotBlank()) {
                    val deltaRow = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = theme.dp(5))
                    }
                    if (item.delta.isNotBlank()) {
                        val dColor = when (item.trend) {
                            "up" -> theme.good
                            "down" -> theme.bad
                            else -> theme.textMuted
                        }
                        val arrow = when (item.trend) {
                            "up" -> "▲ "
                            "down" -> "▼ "
                            else -> ""
                        }
                        deltaRow.addView(TextView(ctx).apply {
                            text = arrow + item.delta
                            textSize = 11f
                            setTextColor(dColor)
                            typeface = Typeface.DEFAULT_BOLD
                            includeFontPadding = false
                            isSingleLine = true
                        })
                    }
                    if (item.hint.isNotBlank()) {
                        deltaRow.addView(TextView(ctx).apply {
                            text = if (item.delta.isNotBlank()) "  " + item.hint else item.hint
                            textSize = 10.5f
                            setTextColor(theme.textMuted)
                            includeFontPadding = false
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        })
                    }
                    card.addView(deltaRow)
                }
                row.addView(card)
            }
            root.addView(row)
            i += 2
        }
        return root
    }

    // ───────────── 进度条 ─────────────

    fun buildProgress(ctx: Context, spec: ViewSpec, theme: VisualTheme): View {
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val items = spec.progress
        items.forEachIndexed { idx, item ->
            val block = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    bottom = if (idx < items.lastIndex) theme.dp(13) else 0)
            }
            val pct = (item.value / item.max).toFloat().coerceIn(0f, 1f)
            val barColor = if (item.color.isNotBlank()) android.graphics.Color.parseColor(item.color) else theme.accent
            val top = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, bottom = theme.dp(6))
            }
            top.addView(TextView(ctx).apply {
                text = item.label
                textSize = 13f
                setTextColor(theme.textPrimary)
                includeFontPadding = false
                maxLines = 2
                layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, right = theme.dp(8))
            })
            top.addView(TextView(ctx).apply {
                text = progressValueText(item)
                textSize = 12.5f
                setTextColor(if (item.color.isNotBlank()) barColor else theme.accentText)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                includeFontPadding = false
                isSingleLine = true
            })
            block.addView(top)
            val bar = ProgressBarView(ctx, theme, barColor, pct)
            block.addView(bar, lp(ViewGroup.LayoutParams.MATCH_PARENT, theme.dp(10)))
            if (item.note.isNotBlank()) {
                block.addView(TextView(ctx).apply {
                    text = item.note
                    textSize = 11f
                    setTextColor(theme.textMuted)
                    includeFontPadding = false
                    layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = theme.dp(5))
                })
            }
            root.addView(block)
        }
        return root
    }

    private fun progressValueText(p: ProgressItem): String {
        val v = VisualJson.trimZeros(p.value)
        val m = VisualJson.trimZeros(p.max)
        return when {
            p.unit == "%" && kotlin.math.abs(p.max - 100.0) < 1e-6 -> "$v%"
            p.unit.isNotBlank() && kotlin.math.abs(p.max - 100.0) < 1e-6 && p.max == 100.0 && p.value <= 100.0 && p.unit == "%" -> "$v%"
            p.unit.isNotBlank() && p.unit != "%" -> {
                if (kotlin.math.abs(p.max - 100.0) < 1e-6) "$v${p.unit}" else "$v${p.unit} / $m${p.unit}"
            }
            p.unit == "%" -> if (kotlin.math.abs(p.max - 100.0) < 1e-6) "$v%" else "$v% / $m%"
            kotlin.math.abs(p.max - 100.0) < 1e-6 -> "$v%"
            else -> "$v / $m"
        }
    }

    private class ProgressBarView(
        context: Context,
        private val theme: VisualTheme,
        private val barColor: Int,
        private val target: Float
    ) : View(context) {
        private var fraction = 0f
        private var anim: ValueAnimator? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rect = RectF()

        init {
            isClickable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            anim?.cancel()
            anim = ValueAnimator.ofFloat(0f, target).apply {
                duration = 420L
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener {
                    fraction = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            anim?.cancel()
            anim = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cy = h / 2f
            val barH = min(h, theme.dp(9f))
            val r = barH / 2f
            paint.color = theme.track
            rect.set(0f, cy - barH / 2f, w, cy + barH / 2f)
            canvas.drawRoundRect(rect, r, r, paint)
            val fw = (w * fraction.coerceIn(0f, 1f))
            if (fw > 0.5f) {
                paint.color = barColor
                rect.set(0f, cy - barH / 2f, max(fw, barH), cy + barH / 2f)
                canvas.drawRoundRect(rect, r, r, paint)
            }
        }
    }

    // ───────────── 步骤条 ─────────────

    fun buildSteps(ctx: Context, spec: ViewSpec, theme: VisualTheme): View = StepsView(ctx, spec.steps, theme)

    private class StepsView(
        context: Context,
        private val steps: List<StepItem>,
        private val theme: VisualTheme
    ) : View(context) {
        private val circleR = theme.dp(11f)
        private val textX = theme.dp(36f)
        private val topPad = theme.dp(4f)
        private val bottomGap = theme.dp(15f)
        private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = theme.sp(13f)
            color = theme.textPrimary
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val descPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = theme.sp(12f)
            color = theme.textSecondary
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private class Row(
            val top: Float, val height: Float, val circleY: Float,
            val title: StaticLayout, val desc: StaticLayout?
        )
        private var rows: List<Row> = emptyList()
        private var measuredW = -1
        private var fullH = 0

        private fun build(width: Int) {
            measuredW = width
            val textW = max(1f, width.toFloat() - textX - theme.dp(2f)).toInt()
            val out = ArrayList<Row>()
            var y = topPad
            for (s in steps) {
                val title = StaticLayout.Builder.obtain(s.title, 0, s.title.length, titlePaint, textW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .setLineSpacing(theme.dp(1.5f), 1.1f)
                    .build()
                val desc = if (s.desc.isNotBlank()) {
                    StaticLayout.Builder.obtain(s.desc, 0, s.desc.length, descPaint, textW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setIncludePad(false)
                        .setLineSpacing(theme.dp(2f), 1.12f)
                        .build()
                } else null
                val contentH = title.height.toFloat() + (if (desc != null) theme.dp(3f) + desc.height else 0f)
                val firstLineHalf = title.getLineBottom(0) / 2f
                val circleY = y + max(circleR, firstLineHalf)
                val rowH = max(contentH + bottomGap, circleR * 2 + theme.dp(8f) + bottomGap)
                out.add(Row(y, rowH, circleY, title, desc))
                y += rowH
            }
            rows = out
            fullH = (y + theme.dp(2f)).toInt()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
                MeasureSpec.getSize(widthMeasureSpec)
            } else theme.dp(260)
            if (w != measuredW) build(w)
            setMeasuredDimension(w, fullH)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val cx = theme.dp(12f)
            // 连接线
            for (i in 0 until rows.size - 1) {
                val r = rows[i]
                val nr = rows[i + 1]
                linePaint.color = if (steps[i].status == "done") theme.good else theme.divider
                linePaint.strokeWidth = theme.dp(2f)
                val startY = r.circleY + circleR + theme.dp(2.5f)
                val endY = max(startY + 1f, nr.circleY - circleR - theme.dp(2.5f))
                canvas.drawLine(cx, startY, cx, endY, linePaint)
            }
            // 节点与文字
            for ((i, r) in rows.withIndex()) {
                val step = steps[i]
                val status = step.status
                val circleColor: Int
                val fg: Int
                when (status) {
                    "done" -> { circleColor = theme.good; fg = 0xFFFFFFFF.toInt() }
                    "current" -> { circleColor = theme.accent; fg = 0xFFFFFFFF.toInt() }
                    else -> { circleColor = if (theme.isDark) theme.subtleBorder else theme.track; fg = theme.textMuted }
                }
                fillPaint.color = circleColor
                canvas.drawCircle(cx, r.circleY, circleR, fillPaint)
                if (status == "done") {
                    linePaint.color = fg
                    linePaint.strokeWidth = theme.dp(1.9f)
                    canvas.save()
                    canvas.translate(cx, r.circleY)
                    canvas.drawLine(-circleR * 0.40f, 0f, -circleR * 0.08f, circleR * 0.30f, linePaint)
                    canvas.drawLine(-circleR * 0.08f, circleR * 0.30f, circleR * 0.42f, -circleR * 0.32f, linePaint)
                    canvas.restore()
                } else {
                    numPaint.color = fg
                    numPaint.textSize = theme.sp(11f)
                    canvas.drawText((i + 1).toString(), cx, r.circleY + numPaint.textSize * 0.35f, numPaint)
                }
                canvas.save()
                canvas.translate(textX, r.top)
                r.title.draw(canvas)
                if (r.desc != null) {
                    canvas.translate(0f, (r.title.height + theme.dp(3f)).toFloat())
                    r.desc.draw(canvas)
                }
                canvas.restore()
                if (w < 0f) break
            }
        }

        init {
            contentDescription = "步骤条，共 ${steps.size} 步"
        }
    }

    // ───────────── 时间线 ─────────────

    fun buildTimeline(ctx: Context, spec: ViewSpec, theme: VisualTheme): View = TimelineView(ctx, spec.timeline, theme)

    private class TimelineView(
        context: Context,
        private val items: List<TimelineItem>,
        private val theme: VisualTheme
    ) : View(context) {
        private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = theme.sp(11f)
            color = theme.textMuted
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = theme.sp(13f)
            color = theme.textPrimary
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val descPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = theme.sp(12f)
            color = theme.textSecondary
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = theme.sp(10f)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = theme.dp(1.8f)
        }
        private val rect = RectF()

        private class Row(
            val top: Float, val height: Float, val dotY: Float,
            val time: String, val tag: String, val tagW: Float, val tagColor: Int, val tone: String,
            val title: StaticLayout, val desc: StaticLayout?
        )
        private var rows: List<Row> = emptyList()
        private var measuredW = -1
        private var fullH = 0
        private var leftW = 0f
        private var dotX = 0f
        private var contentX = 0f

        private fun build(width: Int) {
            measuredW = width
            var maxTime = 0f
            for (it in items) if (it.time.isNotBlank()) maxTime = max(maxTime, timePaint.measureText(it.time))
            leftW = if (maxTime > 0f) min(maxTime + theme.dp(2f), theme.dp(62f)) else 0f
            dotX = leftW + theme.dp(12f)
            contentX = dotX + theme.dp(13f)
            val contentW = max(1f, width.toFloat() - contentX - theme.dp(2f)).toInt()
            val out = ArrayList<Row>()
            var y = theme.dp(4f)
            for (it in items) {
                var tag = it.tag
                var tagW = 0f
                if (tag.isNotBlank()) {
                    val maxTagW = contentW * 0.42f
                    if (tagPaint.measureText(tag) + theme.dp(12f) > maxTagW) {
                        var end = tag.length
                        while (end > 1 && tagPaint.measureText(tag.substring(0, end)) + theme.dp(15f) > maxTagW) end--
                        tag = tag.substring(0, end) + "…"
                    }
                    tagW = tagPaint.measureText(tag) + theme.dp(12f)
                }
                val titleW = max(1, (contentW.toFloat() - if (tagW > 0f) tagW + theme.dp(6f) else 0f).toInt())
                val title = StaticLayout.Builder.obtain(it.title, 0, it.title.length, titlePaint, titleW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .setLineSpacing(theme.dp(1.5f), 1.1f)
                    .build()
                val desc = if (it.desc.isNotBlank()) {
                    StaticLayout.Builder.obtain(it.desc, 0, it.desc.length, descPaint, contentW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setIncludePad(false)
                        .setLineSpacing(theme.dp(2f), 1.12f)
                        .build()
                } else null
                val firstLineHalf = title.getLineBottom(0) / 2f
                val dotY = y + max(theme.dp(8f), firstLineHalf)
                val contentH = title.height.toFloat() + (if (desc != null) theme.dp(3f) + desc.height else 0f)
                val rowH = max(contentH + theme.dp(16f), theme.dp(34f))
                out.add(Row(y, rowH, dotY, it.time, tag, tagW, theme.toneColor(it.tone, fallback = theme.accent), it.tone, title, desc))
                y += rowH
            }
            rows = out
            fullH = (y + theme.dp(2f)).toInt()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
                MeasureSpec.getSize(widthMeasureSpec)
            } else theme.dp(260)
            if (w != measuredW) build(w)
            setMeasuredDimension(w, fullH)
        }

        override fun onDraw(canvas: Canvas) {
            if (rows.isEmpty()) return
            // 贯穿线
            linePaint.color = theme.divider
            canvas.drawLine(dotX, rows.first().dotY, dotX, rows.last().dotY, linePaint)
            for (r in rows) {
                // 时间
                if (r.time.isNotBlank()) {
                    val t = if (timePaint.measureText(r.time) > leftW) {
                        var s = r.time
                        while (s.length > 1 && timePaint.measureText(s + "…") > leftW) s = s.substring(0, s.length - 1)
                        s + "…"
                    } else r.time
                    canvas.drawText(t, 0f, r.dotY + timePaint.textSize * 0.35f, timePaint)
                }
                // 圆点（外圈浅色 + 内圈实色）
                fillPaint.color = theme.toneSoft(r.tone, fallback = theme.accentSoft)
                canvas.drawCircle(dotX, r.dotY, theme.dp(6.5f), fillPaint)
                fillPaint.color = r.tagColor
                canvas.drawCircle(dotX, r.dotY, theme.dp(3.6f), fillPaint)
                // 标题
                canvas.save()
                canvas.translate(contentX, r.top)
                r.title.draw(canvas)
                canvas.restore()
                // 标签
                if (r.tag.isNotBlank()) {
                    val tagLeft = contentX + width - contentX - theme.dp(2f) - r.tagW
                    val tagTop = r.top - theme.dp(1f)
                    val tagH = theme.dp(19f)
                    rect.set(tagLeft, tagTop, tagLeft + r.tagW, tagTop + tagH)
                    fillPaint.color = theme.toneSoft(r.tone, fallback = theme.accentSoft)
                    canvas.drawRoundRect(rect, theme.dp(7f).toFloat(), theme.dp(7f).toFloat(), fillPaint)
                    tagPaint.color = r.tagColor
                    canvas.drawText(r.tag, rect.centerX(), rect.centerY() + tagPaint.textSize * 0.35f, tagPaint)
                }
                if (r.desc != null) {
                    canvas.save()
                    canvas.translate(contentX, r.top + r.title.height + theme.dp(3f))
                    r.desc.draw(canvas)
                    canvas.restore()
                }
            }
        }

        init {
            contentDescription = "时间线，共 ${items.size} 个节点"
        }
    }

    // ───────────── 对比卡 ─────────────

    fun buildCompare(ctx: Context, spec: ViewSpec, theme: VisualTheme): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        spec.compare.forEachIndexed { idx, side ->
            val sideCard = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(theme.dp(11), theme.dp(11), theme.dp(11), theme.dp(11))
                background = rounded(theme.subtle, theme.dp(13).toFloat(), theme.subtleBorder, theme.dp(0.8f).toFloat())
                layoutParams = lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f,
                    left = if (idx == 0) 0 else theme.dp(4),
                    right = if (idx == 0) theme.dp(4) else 0)
            }
            val accent = theme.paletteColor(if (idx == 0) 0 else 1)
            val header = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(TextView(ctx).apply {
                text = side.title
                textSize = 14f
                setTextColor(accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                includeFontPadding = false
                maxLines = 2
                layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, right = theme.dp(4))
            })
            if (side.badge.isNotBlank()) {
                header.addView(TextView(ctx).apply {
                    text = side.badge
                    textSize = 10f
                    setTextColor(theme.accentText)
                    typeface = Typeface.DEFAULT_BOLD
                    includeFontPadding = false
                    setPadding(theme.dp(7), theme.dp(2), theme.dp(7), theme.dp(2))
                    background = rounded(theme.accentSoft, theme.dp(8).toFloat())
                    maxLines = 1
                })
            }
            sideCard.addView(header)
            val sub = buildString {
                if (side.subtitle.isNotBlank()) append(side.subtitle)
                if (side.score.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append("评分 ").append(side.score)
                }
            }
            if (sub.isNotBlank()) {
                sideCard.addView(TextView(ctx).apply {
                    text = sub
                    textSize = 11f
                    setTextColor(theme.textMuted)
                    includeFontPadding = false
                    maxLines = 3
                    layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = theme.dp(3))
                })
            }
            if (side.points.isNotEmpty()) {
                sideCard.addView(View(ctx).apply {
                    setBackgroundColor(theme.divider)
                    layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, max(1, theme.dp(0.8f).toInt()), top = theme.dp(8), bottom = theme.dp(7))
                })
            }
            side.points.forEach { p ->
                val pr = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, bottom = theme.dp(6))
                }
                val iconColor: Int
                val icon: String
                when (p.tone) {
                    "good" -> { iconColor = theme.good; icon = "✓" }
                    "bad" -> { iconColor = theme.bad; icon = "✕" }
                    else -> { iconColor = theme.textMuted; icon = "•" }
                }
                pr.addView(TextView(ctx).apply {
                    text = icon
                    textSize = 12f
                    setTextColor(iconColor)
                    typeface = Typeface.DEFAULT_BOLD
                    includeFontPadding = false
                    gravity = Gravity.TOP
                    layoutParams = lp(theme.dp(16), ViewGroup.LayoutParams.WRAP_CONTENT)
                })
                pr.addView(TextView(ctx).apply {
                    text = p.text
                    textSize = 12f
                    setTextColor(theme.textSecondary)
                    includeFontPadding = false
                    setLineSpacing(theme.dp(1.5f), 1f)
                    layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                sideCard.addView(pr)
            }
            row.addView(sideCard)
        }
        return row
    }
}
