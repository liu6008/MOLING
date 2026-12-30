package com.autopilot.app.visual

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.autopilot.app.ui.Ui
import org.json.JSONObject
import kotlin.math.max

/** 把规范化后的可视化 JSON 渲染成聊天卡片；任何解析/构建异常都吞掉并返回 null，避免影响正常聊天。 */
object VisualRenderer {

    private const val TAG = "VisualRenderer"

    fun build(ctx: Context, json: String): View? {
        if (json.isBlank()) return null
        return try {
            val o = JSONObject(json)
            when (val kind = o.optString("kind")) {
                "table" -> buildTable(ctx, o)
                "chart" -> buildChart(ctx, o)
                "view" -> buildView(ctx, o)
                else -> {
                    Log.w(TAG, "未知可视化类型：$kind")
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "可视化渲染失败：${e.message}")
            null
        }
    }

    private fun innerWidth(ctx: Context, theme: VisualTheme): Int {
        val screen = ctx.resources.displayMetrics.widthPixels
        val containerPad = theme.dp(24)      // ChatActivity 消息容器左右各 12dp
        val rowStart = theme.dp(40)          // 与 AI 气泡头像对齐：头像 32 + 间距 8
        val rowEnd = theme.dp(12)
        val cardPad = theme.dp(24)           // 卡片内左右各 12dp
        return (screen - containerPad - rowStart - rowEnd - cardPad).coerceAtLeast(theme.dp(170))
    }

    private fun wrapRow(ctx: Context, theme: VisualTheme, cardHost: View): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, theme.dp(4), 0, theme.dp(6)) }
        }
        row.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(theme.dp(40), 1)
        })
        cardHost.layoutParams = LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginEnd = theme.dp(12) }
        row.addView(cardHost)
        return row
    }

    private fun cardHost(
        ctx: Context, theme: VisualTheme, title: String, subtitle: String,
        kindLabel: String, content: View
    ): View {
        return VisualCardHost(ctx, theme, title, subtitle, kindLabel, content)
    }

    // ───────────── 表格 ─────────────

    private fun buildTable(ctx: Context, o: JSONObject): View? {
        val spec = TableSpec.parse(o)
        val theme = VisualTheme.of(ctx)
        val innerW = innerWidth(ctx, theme)
        val table = VisualTableView(ctx, spec, theme, innerW)
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        if (table.overflows) {
            val hsv = HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = true
                overScrollMode = View.OVER_SCROLL_NEVER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            hsv.addView(table, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            content.addView(hsv)
            content.addView(TextView(ctx).apply {
                text = "左右滑动查看完整表格"
                textSize = 10.5f
                setTextColor(theme.textMuted)
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = theme.dp(4) }
            })
        } else {
            content.addView(table, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        if (spec.footer.isNotBlank()) {
            content.addView(TextView(ctx).apply {
                text = spec.footer
                textSize = 11f
                setTextColor(theme.textMuted)
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = theme.dp(7) }
            })
        }
        return wrapRow(ctx, theme, cardHost(ctx, theme, spec.title, spec.subtitle, "表格", content))
    }

    // ───────────── 图表 ─────────────

    private fun buildChart(ctx: Context, o: JSONObject): View? {
        val spec = ChartSpec.parse(o)
        val theme = VisualTheme.of(ctx)
        val innerW = innerWidth(ctx, theme)
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        if (spec.showLegend) {
            val chips = ArrayList<Pair<Int, String>>()
            if (spec.type == "pie" || spec.type == "donut") {
                val values = spec.series.firstOrNull()?.values ?: emptyList()
                val total = values.sumOf { it ?: 0.0 }
                for (i in spec.labels.indices) {
                    val v = values.getOrNull(i) ?: 0.0
                    val pct = if (total > 0.0) Math.round(v / total * 100.0) else 0L
                    val label = spec.labels[i].ifBlank { "项${i + 1}" }
                    chips.add(theme.paletteColor(i) to "$label  ${VisualJson.compact(v, spec.unit)} · $pct%")
                }
            } else if (spec.type == "radar" || spec.series.size > 1) {
                for ((i, s) in spec.series.withIndex()) {
                    chips.add(theme.paletteColor(i) to s.name)
                }
            } else if (spec.series.size == 1) {
                chips.add(theme.paletteColor(0) to spec.series[0].name)
            }
            if (chips.isNotEmpty()) {
                val legend = buildLegend(ctx, theme, chips)
                legend.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = theme.dp(7) }
                content.addView(legend)
            }
        }

        val chart = VisualChartView(ctx, spec, theme, innerW)
        content.addView(chart, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, chart.preferredHeight
        ))
        return wrapRow(ctx, theme, cardHost(ctx, theme, spec.title, spec.subtitle, "图表", content))
    }

    private fun buildLegend(ctx: Context, theme: VisualTheme, chips: List<Pair<Int, String>>): View {
        val flow = FlowLayout(ctx, theme.dp(12), theme.dp(4))
        for ((color, text) in chips) {
            val chip = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, 0)
            }
            val dot = View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                }
                layoutParams = LinearLayout.LayoutParams(theme.dp(8), theme.dp(8)).apply {
                    rightMargin = theme.dp(5)
                }
            }
            chip.addView(dot)
            chip.addView(TextView(ctx).apply {
                this.text = text
                textSize = 11.5f
                setTextColor(theme.textSecondary)
                includeFontPadding = false
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            flow.addView(chip, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        return flow
    }

    // ───────────── 视图 ─────────────

    private fun buildView(ctx: Context, o: JSONObject): View? {
        val spec = ViewSpec.parse(o)
        val theme = VisualTheme.of(ctx)
        val innerW = innerWidth(ctx, theme)
        val content: View = when (spec.type) {
            "metric" -> VisualSmallViews.buildMetrics(ctx, spec, theme)
            "progress" -> VisualSmallViews.buildProgress(ctx, spec, theme)
            "steps" -> VisualSmallViews.buildSteps(ctx, spec, theme)
            "timeline" -> VisualSmallViews.buildTimeline(ctx, spec, theme)
            "compare" -> VisualSmallViews.buildCompare(ctx, spec, theme)
            "flow" -> scrollable(ctx, theme, VisualDiagrams.buildFlow(ctx, spec, theme, innerW))
            "mindmap" -> scrollable(ctx, theme, VisualDiagrams.buildMindmap(ctx, spec, theme, innerW))
            else -> return null
        }
        if (content.layoutParams == null) {
            content.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        return wrapRow(ctx, theme, cardHost(ctx, theme, spec.title, spec.subtitle, spec.typeLabel(), content))
    }

    private fun scrollable(ctx: Context, theme: VisualTheme, child: View): View {
        val hsv = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        hsv.addView(child, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return hsv
    }

    // ───────────── 自动换行的流式布局（图例用） ─────────────

    private class FlowLayout(
        context: Context,
        private val hGap: Int,
        private val vGap: Int
    ) : ViewGroup(context) {

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val specW = MeasureSpec.getSize(widthMeasureSpec)
            val availW = max(1, specW - paddingLeft - paddingRight)
            val widthMode = MeasureSpec.getMode(widthMeasureSpec)
            var x = 0
            var y = 0
            var rowH = 0
            var maxRowW = 0
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility == GONE) continue
                child.measure(
                    MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                )
                val cw = child.measuredWidth
                val ch = child.measuredHeight
                if (x > 0 && x + cw > availW) {
                    x = 0
                    y += rowH + vGap
                    rowH = 0
                }
                x += cw + hGap
                rowH = max(rowH, ch)
                maxRowW = max(maxRowW, x - hGap)
            }
            val totalH = y + rowH + paddingTop + paddingBottom
            val measuredW = if (widthMode == MeasureSpec.UNSPECIFIED) maxRowW + paddingLeft + paddingRight else specW
            setMeasuredDimension(measuredW, totalH)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val availW = max(1, width - paddingLeft - paddingRight)
            var x = 0
            var y = paddingTop
            var rowH = 0
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility == GONE) continue
                val cw = child.measuredWidth
                val ch = child.measuredHeight
                if (x > 0 && x + cw > availW) {
                    x = 0
                    y += rowH + vGap
                    rowH = 0
                }
                child.layout(paddingLeft + x, y, paddingLeft + x + cw, y + ch)
                x += cw + hGap
                rowH = max(rowH, ch)
            }
        }
    }
}
