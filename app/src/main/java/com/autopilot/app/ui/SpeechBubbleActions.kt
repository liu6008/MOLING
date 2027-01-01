package com.autopilot.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/** 极简“两张纸叠放”复制图标，与 Windows 经典复制图标同构。 */
class CopyIconView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.6f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()
    var iconColor: Int = 0xFF1A1C25.toInt()
        set(v) { field = v; invalidate() }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "复制全文"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val s = dp(24f).toInt()
        setMeasuredDimension(resolveSize(s, widthMeasureSpec), resolveSize(s, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.color = iconColor
        // 图标视觉大小缩到原来的约 1/3（14dp），外面保留 24dp 可点区域
        val s = dp(14f)
        val ox = (width - s) / 2f
        val oy = (height - s) / 2f
        paint.strokeWidth = dp(1.15f)
        // 后面那张纸
        rect.set(ox + s * 0.10f, oy + s * 0.10f, ox + s * 0.64f, oy + s * 0.64f)
        canvas.drawRoundRect(rect, dp(1.2f), dp(1.2f), paint)
        // 前面那张纸（错开叠放）
        rect.set(ox + s * 0.36f, oy + s * 0.36f, ox + s * 0.90f, oy + s * 0.90f)
        canvas.drawRoundRect(rect, dp(1.2f), dp(1.2f), paint)
    }
}

/** 极简喇叭图标：默认黑色；朗读中变蓝（由外部 setActive 控制）。 */
class SpeakerIconView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.7f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val body = Path()
    private val arcRect = RectF()
    var iconColor: Int = 0xFF1A1C25.toInt()
        set(v) { field = v; invalidate() }
    var active: Boolean = false
        set(v) { field = v; invalidate() }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "朗读"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val s = dp(24f).toInt()
        setMeasuredDimension(resolveSize(s, widthMeasureSpec), resolveSize(s, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // 图标视觉大小缩到原来的约 1/3（14dp），外面保留 24dp 可点区域
        val s = dp(14f)
        val ox = (width - s) / 2f
        val oy = (height - s) / 2f
        val color = if (active) 0xFF2F6BFF.toInt() else iconColor
        paint.color = color
        paint.strokeWidth = dp(1.15f)
        fill.color = color
        body.reset()
        body.moveTo(ox + s * 0.10f, oy + s * 0.40f)
        body.lineTo(ox + s * 0.28f, oy + s * 0.40f)
        body.lineTo(ox + s * 0.50f, oy + s * 0.20f)
        body.lineTo(ox + s * 0.50f, oy + s * 0.80f)
        body.lineTo(ox + s * 0.28f, oy + s * 0.60f)
        body.lineTo(ox + s * 0.10f, oy + s * 0.60f)
        body.close()
        canvas.drawPath(body, paint)
        // 两道声波
        arcRect.set(ox + s * 0.40f, oy + s * 0.30f, ox + s * 0.72f, oy + s * 0.70f)
        canvas.drawArc(arcRect, -50f, 100f, false, paint)
        arcRect.set(ox + s * 0.40f, oy + s * 0.16f, ox + s * 0.92f, oy + s * 0.84f)
        canvas.drawArc(arcRect, -48f, 96f, false, paint)
    }
}

/** 暂停/继续图标：暂停时显示两条竖线，继续时显示右向三角。 */
class PauseIconView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    var paused: Boolean = false
        set(v) { field = v; invalidate() }
    var iconColor: Int = 0xFF555A66.toInt()
        set(v) { field = v; invalidate() }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "暂停朗读"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val s = dp(30f).toInt()
        setMeasuredDimension(resolveSize(s, widthMeasureSpec), resolveSize(s, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.color = iconColor
        val w = width.toFloat()
        val h = height.toFloat()
        if (paused) {
            path.reset()
            path.moveTo(w * 0.36f, h * 0.28f)
            path.lineTo(w * 0.70f, h * 0.50f)
            path.lineTo(w * 0.36f, h * 0.72f)
            path.close()
            canvas.drawPath(path, paint)
        } else {
            val barW = w * 0.12f
            val l = w * 0.34f
            val r = w * 0.54f
            val top = h * 0.28f
            val bottom = h * 0.72f
            canvas.drawRoundRect(RectF(l, top, l + barW, bottom), dp(1f), dp(1f), paint)
            canvas.drawRoundRect(RectF(r, top, r + barW, bottom), dp(1f), dp(1f), paint)
        }
    }
}

/**
 * 挂在每条 AI 回复气泡下面的朗读控制区：
 * 第一行：复制、喇叭两个极简图标；
 * 第二行：朗读加载/播放进度条 + 状态文字 + 暂停/继续按钮。
 */
class SpeechControlPanel(context: Context) : LinearLayout(context) {

    private val progressBar: ProgressBar
    private val statusView: TextView
    val pauseButton: PauseIconView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    init {
        orientation = VERTICAL
        visibility = GONE
        setPadding(dp(4), dp(2), 0, 0)

        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            isIndeterminate = false
            progressTintList = ColorStateList.valueOf(0xFF2F6BFF.toInt())
            progressBackgroundTintList = ColorStateList.valueOf(0x22000000)
            minimumHeight = dp(6)
        }
        row.addView(progressBar, LayoutParams(0, dp(8), 1f).apply {
            gravity = Gravity.CENTER_VERTICAL
        })
        statusView = TextView(context).apply {
            textSize = 11f
            setTextColor(0xFF7A8090.toInt())
            setPadding(dp(8), 0, dp(4), 0)
            includeFontPadding = false
            maxLines = 1
        }
        row.addView(statusView)
        pauseButton = PauseIconView(context).apply {
            iconColor = 0xFF555A66.toInt()
            visibility = GONE
        }
        row.addView(pauseButton, LayoutParams(dp(30), dp(30)))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, dp(30)))
    }

    fun showLoading(label: String, percent: Int = -1) {
        visibility = VISIBLE
        pauseButton.visibility = GONE
        if (percent in 0..100) {
            progressBar.isIndeterminate = false
            progressBar.progress = percent * 10
        } else {
            progressBar.isIndeterminate = true
        }
        statusView.text = label
    }

    fun showPlaying(positionMs: Int, durationMs: Int, paused: Boolean, streaming: Boolean = false) {
        visibility = VISIBLE
        pauseButton.visibility = VISIBLE
        pauseButton.paused = paused
        if (streaming || durationMs <= 0) {
            progressBar.isIndeterminate = true
            statusView.text = if (paused) "已暂停" else "正在朗读…"
        } else {
            progressBar.isIndeterminate = false
            val p = ((positionMs.toLong() * 1000L) / durationMs.coerceAtLeast(1)).toInt().coerceIn(0, 1000)
            progressBar.progress = p
            statusView.text = (if (paused) "已暂停 " else "朗读中 ") +
                fmt(positionMs) + " / " + fmt(durationMs)
        }
    }

    fun hidePanel() {
        visibility = GONE
        progressBar.isIndeterminate = false
        pauseButton.visibility = GONE
        statusView.text = ""
    }

    private fun fmt(ms: Int): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(total / 60, total % 60)
    }
}
