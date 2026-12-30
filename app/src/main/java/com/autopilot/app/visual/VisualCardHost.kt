package com.autopilot.app.visual

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 聊天内可视化卡片的统一外壳：
 * 圆角卡片 + 标题/副标题/类型标签 + 完整内容区（始终直接展示全部内容，不再折叠）。
 */
class VisualCardHost(
    context: Context,
    private val theme: VisualTheme,
    title: String,
    subtitle: String,
    kindLabel: String,
    content: View
) : LinearLayout(context) {

    init {
        orientation = VERTICAL
        setClipChildren(false)
        val pad = theme.dp(12)

        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(theme.card)
                cornerRadius = theme.dp(16).toFloat()
                setStroke(theme.dp(0.9f).toInt().coerceAtLeast(1), theme.cardBorder)
            }
            clipChildren = false
            clipToPadding = false
        }
        card.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

        if (title.isNotBlank() || subtitle.isNotBlank()) {
            val header = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val bar = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(theme.accent)
                    cornerRadius = theme.dp(2).toFloat()
                }
                layoutParams = LayoutParams(theme.dp(3), if (subtitle.isBlank()) theme.dp(18) else theme.dp(30)).apply {
                    rightMargin = theme.dp(8)
                }
            }
            header.addView(bar)
            val col = LinearLayout(context).apply {
                orientation = VERTICAL
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            }
            if (title.isNotBlank()) {
                col.addView(TextView(context).apply {
                    text = title
                    textSize = 14f
                    setTextColor(theme.textPrimary)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    includeFontPadding = false
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }
            if (subtitle.isNotBlank()) {
                col.addView(TextView(context).apply {
                    text = subtitle
                    textSize = 11.5f
                    setTextColor(theme.textSecondary)
                    includeFontPadding = false
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = if (title.isNotBlank()) theme.dp(3) else 0
                    }
                })
            }
            header.addView(col)
            if (kindLabel.isNotBlank()) {
                val chip = TextView(context).apply {
                    text = kindLabel
                    textSize = 10f
                    setTextColor(theme.accentText)
                    typeface = Typeface.DEFAULT_BOLD
                    includeFontPadding = false
                    setPadding(theme.dp(7), theme.dp(2), theme.dp(7), theme.dp(2))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        setColor(theme.accentSoft)
                        cornerRadius = theme.dp(8).toFloat()
                    }
                    maxLines = 1
                }
                val chipLp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = theme.dp(8)
                }
                header.addView(chip, chipLp)
            }
            card.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = theme.dp(10)
            })
        }

        content.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        card.addView(content)
        addView(card)
    }
}
