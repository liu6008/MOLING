package com.autopilot.app.visual

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color

/** 可视化卡片统一配色：自动跟随应用的浅色/深色模式，与 MOLING 现有聊天界面保持一致。 */
data class VisualTheme(
    val isDark: Boolean,
    val card: Int,
    val cardBorder: Int,
    val subtle: Int,
    val subtleBorder: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textMuted: Int,
    val accent: Int,
    val accentSoft: Int,
    val accentText: Int,
    val good: Int,
    val goodSoft: Int,
    val bad: Int,
    val badSoft: Int,
    val warn: Int,
    val warnSoft: Int,
    val divider: Int,
    val track: Int,
    val chartGrid: Int,
    val chartAxis: Int,
    val chartText: Int,
    val palette: IntArray,
    val density: Float,
    val scaledDensity: Float
) {
    fun dp(v: Float): Float = v * density
    fun dp(v: Int): Int = (v * density + 0.5f).toInt()
    fun sp(v: Float): Float = v * scaledDensity

    fun paletteColor(index: Int): Int = palette[((index % palette.size) + palette.size) % palette.size]

    fun toneColor(tone: String, fallback: Int = accent): Int = when (tone) {
        "good", "done", "success" -> good
        "bad", "danger", "error" -> bad
        "warn", "warning" -> warn
        "info", "accent", "start", "primary" -> accent
        "purple", "violet" -> paletteColor(1)
        "cyan", "teal" -> paletteColor(5)
        else -> fallback
    }

    fun toneSoft(tone: String, fallback: Int = accentSoft): Int = when (tone) {
        "good", "done", "success" -> goodSoft
        "bad", "danger", "error" -> badSoft
        "warn", "warning" -> warnSoft
        "info", "accent", "start", "primary" -> accentSoft
        "purple", "violet" -> blendCard(paletteColor(1), if (isDark) 0.20f else 0.10f)
        "cyan", "teal" -> blendCard(paletteColor(5), if (isDark) 0.20f else 0.10f)
        else -> fallback
    }

    fun blendCard(color: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(card) * (1 - f) + Color.red(color) * f).toInt(),
            (Color.green(card) * (1 - f) + Color.green(color) * f).toInt(),
            (Color.blue(card) * (1 - f) + Color.blue(color) * f).toInt()
        )
    }

    fun alpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    companion object {
        fun of(ctx: Context): VisualTheme {
            val dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val dm = ctx.resources.displayMetrics
            return if (dark) VisualTheme(
                isDark = true,
                card = 0xFF22252D.toInt(), cardBorder = 0xFF363B47.toInt(),
                subtle = 0xFF2A2E38.toInt(), subtleBorder = 0xFF3B4150.toInt(),
                textPrimary = 0xFFECEFF4.toInt(), textSecondary = 0xFFB4BBC8.toInt(), textMuted = 0xFF8A90A0.toInt(),
                accent = 0xFF6D85FF.toInt(), accentSoft = 0xFF26304F.toInt(), accentText = 0xFF9DB0FF.toInt(),
                good = 0xFF34C38F.toInt(), goodSoft = 0xFF1C3A32.toInt(),
                bad = 0xFFFF6B6E.toInt(), badSoft = 0xFF43262B.toInt(),
                warn = 0xFFF0A020.toInt(), warnSoft = 0xFF43351F.toInt(),
                divider = 0xFF343946.toInt(), track = 0xFF363C4A.toInt(),
                chartGrid = 0xFF343A48.toInt(), chartAxis = 0xFF4B5263.toInt(),
                chartText = 0xFF9AA2B4.toInt(),
                palette = intArrayOf(
                    0xFF6D85FF.toInt(), 0xFFA78BFA.toInt(), 0xFF34C38F.toInt(), 0xFFF5B041.toInt(), 0xFFF472B6.toInt(),
                    0xFF22C1DC.toInt(), 0xFFF87171.toInt(), 0xFFA3D95B.toInt(), 0xFF818CF8.toInt(), 0xFF2DD4BF.toInt()
                ),
                density = dm.density, scaledDensity = dm.scaledDensity
            ) else VisualTheme(
                isDark = false,
                card = 0xFFFFFFFF.toInt(), cardBorder = 0xFFE4E7EE.toInt(),
                subtle = 0xFFF7F8FB.toInt(), subtleBorder = 0xFFEBEDF3.toInt(),
                textPrimary = 0xFF1A1C25.toInt(), textSecondary = 0xFF555A66.toInt(), textMuted = 0xFF8A8F9C.toInt(),
                accent = 0xFF4F6BFF.toInt(), accentSoft = 0xFFEEF2FF.toInt(), accentText = 0xFF3D56E8.toInt(),
                good = 0xFF16A36A.toInt(), goodSoft = 0xFFE7F7EF.toInt(),
                bad = 0xFFE5484D.toInt(), badSoft = 0xFFFDECEC.toInt(),
                warn = 0xFFD97706.toInt(), warnSoft = 0xFFFEF3E2.toInt(),
                divider = 0xFFECEFF3.toInt(), track = 0xFFE9ECF2.toInt(),
                chartGrid = 0xFFE8EBF0.toInt(), chartAxis = 0xFFC9CFDA.toInt(),
                chartText = 0xFF6B7280.toInt(),
                palette = intArrayOf(
                    0xFF4F6BFF.toInt(), 0xFF8B5CF6.toInt(), 0xFF10B981.toInt(), 0xFFF59E0B.toInt(), 0xFFEC4899.toInt(),
                    0xFF06B6D4.toInt(), 0xFFEF4444.toInt(), 0xFF65A30D.toInt(), 0xFF6366F1.toInt(), 0xFF14B8A6.toInt()
                ),
                density = dm.density, scaledDensity = dm.scaledDensity
            )
        }
    }
}
