package com.autopilot.app.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

object Ui {
    const val ACCENT = 0xFF4F6BFF.toInt()
    const val SOFT_BLUE = 0xFFEEF2FF.toInt()
    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()
    fun dpf(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    fun card(ctx: Context, padding: Int = 16, elevationDp: Float = 0f): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, padding), dp(ctx, padding), dp(ctx, padding), dp(ctx, padding))
            background = rounded(ctx, cardColor(ctx), 16, 0x14000000, 1)
            if (elevationDp > 0f) elevation = dpf(ctx, elevationDp).toFloat()
            clipToPadding = false
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(dp(ctx, 16), dp(ctx, 5), dp(ctx, 16), dp(ctx, 5))
            layoutParams = lp
        }

    fun rounded(ctx: Context, color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (strokeDp > 0 && strokeColor != 0) setStroke(dp(ctx, strokeDp).coerceAtLeast(1), strokeColor)
        }

    fun softPill(ctx: Context, text: String, fg: Int = ACCENT, bg: Int = SOFT_BLUE): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = 11f
            setTextColor(fg)
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 9), dp(ctx, 3), dp(ctx, 9), dp(ctx, 3))
            background = rounded(ctx, bg, 12)
        }

    /** 轻微果冻回弹：点击/触摸时缩小，抬手后回弹；不拦截正常点击事件。 */
    fun jelly(view: View) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate().scaleX(0.94f).scaleY(0.94f).alpha(0.92f)
                        .setDuration(90).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(260)
                        .setInterpolator(OvershootInterpolator(2.6f))
                        .start()
                }
            }
            false
        }
    }

    fun clickable(view: View, action: () -> Unit) {
        view.setOnClickListener { action() }
        jelly(view)
    }

    fun cardColor(ctx: Context): Int {
        val isDark = (ctx.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        return if (isDark) 0xFF1F2128.toInt() else 0xFFFFFFFF.toInt()
    }

    fun bgColor(ctx: Context): Int {
        val isDark = (ctx.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        return if (isDark) 0xFF141519.toInt() else 0xFFF4F4F6.toInt()
    }

    fun textColor(ctx: Context, secondary: Boolean = false): Int {
        val isDark = (ctx.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        return when {
            isDark && secondary -> 0xFF8A8F9C.toInt()
            isDark -> 0xFFECEFF4.toInt()
            secondary -> 0xFF555A66.toInt()
            else -> 0xFF1A1C25.toInt()
        }
    }

    fun text(ctx: Context, s: String, size: Int = 14, color: Int? = null, bold: Boolean = false): TextView =
        TextView(ctx).apply {
            text = s
            textSize = size.toFloat()
            setTextColor(color ?: textColor(ctx))
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

    fun hRow(ctx: Context, gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            this.gravity = gravity
        }

    fun vRow(ctx: Context): LinearLayout =
        LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    fun sectionTitle(ctx: Context, s: String): TextView =
        TextView(ctx).apply {
            text = s
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF1A1C25.toInt())
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(dp(ctx, 20), dp(ctx, 20), dp(ctx, 20), dp(ctx, 4))
            layoutParams = lp
        }

    fun pill(ctx: Context, s: String, bg: Int): TextView =
        TextView(ctx).apply {
            text = s
            textSize = 12f
            setTextColor(Color.WHITE)
            setPadding(dp(ctx, 10), dp(ctx, 3), dp(ctx, 10), dp(ctx, 3))
            val g = GradientDrawable()
            g.cornerRadius = dp(ctx, 20).toFloat()
            g.setColor(bg)
            background = g
        }

    fun spinner(ctx: Context, items: Array<String>, selected: String): androidx.appcompat.widget.AppCompatSpinner {
        val sp = androidx.appcompat.widget.AppCompatSpinner(ctx)
        val adapter = android.widget.ArrayAdapter(
            ctx, android.R.layout.simple_spinner_dropdown_item, items)
        sp.adapter = adapter
        val idx = items.indexOf(selected).coerceAtLeast(0)
        sp.setSelection(idx)
        return sp
    }
}
