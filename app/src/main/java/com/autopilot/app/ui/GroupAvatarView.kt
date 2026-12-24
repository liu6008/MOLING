package com.autopilot.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

class GroupAvatarView(ctx: Context) : View(ctx) {

    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Mono.FG
        strokeWidth = Mono.dp(ctx, 1).toFloat()
    }
    private val cellFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Mono.FG
    }
    private val emptyFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Mono.LINE
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Mono.WHITE
        textAlign = Paint.Align.CENTER
    }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Mono.BG
    }

    private var names: List<String> = emptyList()
    private var fallback: String = ""

    fun setMembers(list: List<String>, fallback: String = "") {
        names = list
        this.fallback = fallback
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = Mono.dp(context, 6).toFloat()
        canvas.drawRoundRect(RectF(0f, 0f, w, h), r, r, bg)
        canvas.drawRoundRect(RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f), r, r, border)

        val n = names.size
        val pad = Mono.dp(context, 2).toFloat()
        val gap = Mono.dp(context, 1).toFloat()
        val left = pad
        val top = pad
        val right = w - pad
        val bottom = h - pad
        val cw = (right - left - gap) / 2f
        val ch = (bottom - top - gap) / 2f
        text.textSize = Mono.dp(context, 9).toFloat()

        fun cell(rect: RectF, label: String, filled: Boolean = true) {
            val rr = Mono.dp(context, 2).toFloat()
            canvas.drawRoundRect(rect, rr, rr, if (filled) cellFill else emptyFill)
            if (label.isNotBlank()) {
                val cy = rect.centerY() - (text.descent() + text.ascent()) / 2f
                canvas.drawText(label, rect.centerX(), cy, text)
            }
        }

        if (n == 0) {
            if (fallback.isNotBlank()) cell(RectF(left, top, right, bottom), fallback.take(1), filled = false)
            return
        }
        when (n) {
            1 -> cell(RectF(left, top, right, bottom), names[0].take(1))
            2 -> {
                cell(RectF(left, top, left + cw, bottom), names[0].take(1))
                cell(RectF(left + cw + gap, top, right, bottom), names[1].take(1))
            }
            3 -> {
                cell(RectF(left, top, left + cw, top + ch), names[0].take(1))
                cell(RectF(left + cw + gap, top, right, top + ch), names[1].take(1))
                cell(RectF(left, top + ch + gap, right, bottom), names[2].take(1))
            }
            else -> {
                cell(RectF(left, top, left + cw, top + ch), names[0].take(1))
                cell(RectF(left + cw + gap, top, right, top + ch), names[1].take(1))
                cell(RectF(left, top + ch + gap, left + cw, bottom), names[2].take(1))
                val label = if (n > 4) "+${n - 3}" else names[3].take(1)
                cell(RectF(left + cw + gap, top + ch + gap, right, bottom), label)
            }
        }
    }
}
