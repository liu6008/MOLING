package com.autopilot.app.ui

import android.content.Context
import android.graphics.DashPathEffect
import android.graphics.drawable.GradientDrawable

object Mono {
    const val BG = 0xFFFFFFFF.toInt()
    const val FG = 0xFF000000.toInt()
    const val GREY = 0xFF999999.toInt()
    const val GREY_MID = 0xFF666666.toInt()
    const val LINE = 0xFFE5E5E5.toInt()
    const val PRESS = 0xFFF0F0F0.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    fun dp(ctx: Context, v: Int): Int = (ctx.resources.displayMetrics.density * v).toInt()

    fun box(
        ctx: Context,
        fill: Int = BG,
        radiusDp: Int = 6,
        borderColor: Int = FG,
        borderDp: Int = 1,
        dashed: Boolean = false
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(ctx, radiusDp).toFloat()
        if (borderDp > 0) {
            if (dashed) setStroke(
                dp(ctx, borderDp), borderColor,
                dp(ctx, 4).toFloat(), dp(ctx, 4).toFloat()
            ) else setStroke(dp(ctx, borderDp), borderColor)
        }
    }

    fun solid(ctx: Context, fill: Int, radiusDp: Int = 6): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(ctx, radiusDp).toFloat()
        }

    fun dividerView(ctx: Context, insetStartDp: Int = 0): android.view.View =
        android.view.View(ctx).apply {
            setBackgroundColor(LINE)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 1)
            ).apply { marginStart = dp(ctx, insetStartDp) }
        }
}
