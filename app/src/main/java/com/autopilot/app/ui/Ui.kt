package com.autopilot.app.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

object Ui {
    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun card(ctx: Context, padding: Int = 16): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, padding), dp(ctx, padding), dp(ctx, padding), dp(ctx, padding))
            val bg = GradientDrawable()
            bg.cornerRadius = dp(ctx, 16).toFloat()
            bg.setColor(cardColor(ctx))
            background = bg
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(dp(ctx, 16), dp(ctx, 8), dp(ctx, 16), dp(ctx, 8))
            layoutParams = lp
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
