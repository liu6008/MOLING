package com.autopilot.app.visual

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** 流程图与思维导图：Canvas 自绘，宽度超出卡片时放进横向滚动容器。 */
object VisualDiagrams {

    fun buildFlow(ctx: Context, spec: ViewSpec, theme: VisualTheme, viewportWidth: Int): View =
        FlowView(ctx, spec.flow, theme, viewportWidth)

    fun buildMindmap(ctx: Context, spec: ViewSpec, theme: VisualTheme, viewportWidth: Int): View =
        MindmapView(ctx, spec.mindRoot ?: MindNode(""), theme, viewportWidth)

    private fun textColorOn(bg: Int): Int {
        val lum = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) / 255.0
        return if (lum > 0.62) 0xFF1A1C25.toInt() else 0xFFFFFFFF.toInt()
    }

    // ───────────── 流程图 ─────────────

    private class FlowView(
        context: Context,
        private val nodes: List<FlowNode>,
        private val theme: VisualTheme,
        private val viewportWidth: Int
    ) : View(context) {

        private val padH = theme.dp(12f)
        private val padV = theme.dp(10f)
        private val layerGap = theme.dp(36f)
        private val nodeGap = theme.dp(18f)
        private val edgeGap = theme.dp(10f)
        private val nodeW: Float
        private val nodeH: FloatArray
        private val layouts: Array<StaticLayout?>
        private val level: IntArray
        private val x: FloatArray
        private val y: FloatArray
        private val contentW: Float
        private val contentH: Float

        private val nodeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = theme.sp(12.2f)
            color = theme.textPrimary
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.LEFT
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = theme.dp(1.7f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()
        private val rect = RectF()

        init {
            val n = nodes.size
            val byId = nodes.withIndex().associate { it.value.id to it.index }
            // 层级：取所有父节点层级最大值 + 1
            level = IntArray(n)
            val indeg = IntArray(n)
            for (nd in nodes) for (t in nd.next) {
                val ti = byId[t] ?: continue
                indeg[ti]++
            }
            val q = ArrayDeque<Int>()
            for (i in 0 until n) if (indeg[i] == 0) q.add(i)
            val order = ArrayList<Int>()
            while (q.isNotEmpty()) {
                val cur = q.removeFirst()
                order.add(cur)
                for (t in nodes[cur].next) {
                    val ti = byId[t] ?: continue
                    level[ti] = max(level[ti], level[cur] + 1)
                    indeg[ti]--
                    if (indeg[ti] == 0) q.add(ti)
                }
            }
            // 计算统一节点宽度：按最长行文字估算，限制在 88~172dp
            var maxLineW = 0f
            for (nd in nodes) {
                for (line in nd.text.split("\r\n", "\n", "\r")) {
                    maxLineW = max(maxLineW, nodeTextPaint.measureText(line))
                }
            }
            nodeW = (maxLineW + padH * 2 + theme.dp(2f)).coerceIn(theme.dp(88f), theme.dp(172f))
            val textW = max(1, (nodeW - padH * 2).toInt())
            layouts = Array(n) { null }
            nodeH = FloatArray(n)
            for (i in 0 until n) {
                val t = nodes[i].text.replace("\r\n", "\n").replace('\r', '\n')
                val sl = StaticLayout.Builder.obtain(t, 0, t.length, nodeTextPaint, textW)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setIncludePad(false)
                    .setLineSpacing(theme.dp(1.5f), 1.12f)
                    .build()
                layouts[i] = sl
                nodeH[i] = max(theme.dp(38f), sl.height + padV * 2)
            }
            val maxLevel = (level.maxOrNull() ?: 0)
            val layers = Array(maxLevel + 1) { ArrayList<Int>() }
            for (i in 0 until n) layers[level[i]].add(i)
            val layerHeights = FloatArray(maxLevel + 1) { l ->
                layers[l].maxOfOrNull { nodeH[it] } ?: 0f
            }
            var maxLayerW = 0f
            for (l in layers.indices) {
                val cnt = layers[l].size
                if (cnt == 0) continue
                val w = cnt * nodeW + (cnt - 1) * nodeGap
                maxLayerW = max(maxLayerW, w)
            }
            contentW = maxLayerW
            var totalH = theme.dp(8f)
            val layerTop = FloatArray(maxLevel + 1)
            for (l in layers.indices) {
                layerTop[l] = totalH
                totalH += layerHeights[l] + if (l < maxLevel) layerGap else 0f
            }
            totalH += theme.dp(10f)
            contentH = totalH
            x = FloatArray(n)
            y = FloatArray(n)
            for (l in layers.indices) {
                val list = layers[l]
                if (list.isEmpty()) continue
                val layerW = list.size * nodeW + (list.size - 1) * nodeGap
                val start = (contentW - layerW) / 2f
                list.forEachIndexed { pos, idx ->
                    x[idx] = start + pos * (nodeW + nodeGap)
                    y[idx] = layerTop[l] + (layerHeights[l] - nodeH[idx]) / 2f
                }
            }
            contentDescription = "流程图，共 $n 个节点"
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val naturalW = (contentW + theme.dp(24f)).toInt().coerceAtLeast(1)
            val w = max(viewportWidth, naturalW)
            setMeasuredDimension(w, (contentH + 0.5f).toInt().coerceAtLeast(1))
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val xOff = (w - contentW) / 2f
            val byId = nodes.withIndex().associate { it.value.id to it.index }

            // 连线 + 箭头
            for ((pi, nd) in nodes.withIndex()) {
                for (t in nd.next) {
                    val ci = byId[t] ?: continue
                    val sx = xOff + x[pi] + nodeW / 2f
                    val sy = y[pi] + nodeH[pi]
                    val ex = xOff + x[ci] + nodeW / 2f
                    val ey = y[ci]
                    val gap = max(theme.dp(14f), ey - sy)
                    val off = gap * 0.5f
                    edgePaint.color = theme.chartAxis
                    path.reset()
                    path.moveTo(sx, sy)
                    path.cubicTo(sx, sy + off, ex, ey - off, ex, ey - edgeGap)
                    canvas.drawPath(path, edgePaint)
                    // 箭头
                    fillPaint.color = theme.chartAxis
                    path.reset()
                    path.moveTo(ex, ey - theme.dp(1f))
                    path.lineTo(ex - theme.dp(4.5f), ey - edgeGap - theme.dp(1f))
                    path.lineTo(ex + theme.dp(4.5f), ey - edgeGap - theme.dp(1f))
                    path.close()
                    canvas.drawPath(path, fillPaint)
                }
            }

            // 节点
            for (i in nodes.indices) {
                val nd = nodes[i]
                val nx = xOff + x[i]
                val ny = y[i]
                val tone = nd.tone
                val fill: Int
                val stroke: Int
                if (tone.isEmpty()) {
                    fill = theme.subtle
                    stroke = theme.subtleBorder
                } else {
                    val c = theme.toneColor(tone)
                    fill = theme.toneSoft(tone)
                    stroke = theme.alpha(c, 0.72f)
                }
                rect.set(nx, ny, nx + nodeW, ny + nodeH[i])
                fillPaint.color = fill
                val r = theme.dp(11f)
                canvas.drawRoundRect(rect, r, r, fillPaint)
                strokePaint.color = stroke
                strokePaint.strokeWidth = theme.dp(1.4f)
                canvas.drawRoundRect(rect, r, r, strokePaint)
                val sl = layouts[i]
                if (sl != null) {
                    canvas.save()
                    canvas.translate(nx + padH, ny + (nodeH[i] - sl.height) / 2f)
                    sl.draw(canvas)
                    canvas.restore()
                }
            }
        }
    }

    // ───────────── 思维导图（左→右树状） ─────────────

    private class MindmapView(
        context: Context,
        private val root: MindNode,
        private val theme: VisualTheme,
        private val viewportWidth: Int
    ) : View(context) {

        private val padH = theme.dp(11f)
        private val padV = theme.dp(8f)
        private val hGap = theme.dp(28f)
        private val vGap = theme.dp(8f)
        private val sidePad = theme.dp(12f)

        private class LayoutNode(
            val node: MindNode, val depth: Int, val branch: Int,
            val relX: Float, val w: Float, val h: Float,
            val layout: StaticLayout
        ) {
            var y: Float = 0f
            val children = ArrayList<LayoutNode>()
        }

        private val paintRoot = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = theme.sp(13f); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); textAlign = Paint.Align.LEFT
        }
        private val paintFirst = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = theme.sp(12.3f); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); textAlign = Paint.Align.LEFT
        }
        private val paintLeaf = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = theme.sp(12f); typeface = Typeface.create("sans-serif", Typeface.NORMAL); textAlign = Paint.Align.LEFT
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = theme.dp(1.3f)
            strokeJoin = Paint.Join.ROUND
        }
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = theme.dp(1.8f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()
        private val rect = RectF()
        private var rootLayout: LayoutNode? = null
        private var allNodes: List<LayoutNode> = emptyList()
        private var contentW = 0f
        private var contentH = 0f
        private var shiftY = 0f
        private var totalNodes = 0

        init {
            // 第一遍：每层统一列宽
            val depthMaxW = ArrayList<Float>()
            fun measureW(n: MindNode, depth: Int): Float {
                while (depthMaxW.size <= depth) depthMaxW.add(0f)
                val paint = when (depth) { 0 -> paintRoot; 1 -> paintFirst; else -> paintLeaf }
                var m = 0f
                for (line in n.text.split("\r\n", "\n", "\r")) m = max(m, paint.measureText(line))
                val w = (m + padH * 2 + theme.dp(2f)).coerceIn(theme.dp(48f), theme.dp(140f))
                depthMaxW[depth] = max(depthMaxW[depth], w)
                for (c in n.children) measureW(c, depth + 1)
                return w
            }
            measureW(root, 0)
            val colX = FloatArray(depthMaxW.size)
            var cx = sidePad
            for (d in depthMaxW.indices) {
                colX[d] = cx
                cx += depthMaxW[d] + hGap
            }
            val wide = (cx - hGap + sidePad).coerceAtLeast(theme.dp(120f))

            // 第二遍：建布局并定位（先按自然坐标，之后整体垂直居中修正）
            var cursor = 0f
            val collector = ArrayList<LayoutNode>()
            fun build(n: MindNode, depth: Int, branch: Int): LayoutNode {
                totalNodes++
                val paint = when (depth) { 0 -> paintRoot; 1 -> paintFirst; else -> paintLeaf }
                var m = 0f
                for (line in n.text.split("\r\n", "\n", "\r")) m = max(m, paint.measureText(line))
                val nodeW = (m + padH * 2 + theme.dp(2f)).coerceIn(theme.dp(48f), theme.dp(140f))
                val textW = max(1, (nodeW - padH * 2).toInt())
                val t = n.text.replace("\r\n", "\n").replace('\r', '\n')
                val sl = StaticLayout.Builder.obtain(t, 0, t.length, paint, textW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .setLineSpacing(theme.dp(1.5f), 1.12f)
                    .build()
                val nodeH = max(theme.dp(36f), sl.height + padV * 2)
                val relX = colX[depth] + (depthMaxW[depth] - nodeW) / 2f
                val ln = LayoutNode(n, depth, branch, relX, nodeW, nodeH, sl)
                collector.add(ln)
                if (n.children.isEmpty()) {
                    ln.y = cursor
                    cursor += nodeH + vGap
                } else {
                    val kids = ArrayList<LayoutNode>()
                    n.children.forEachIndexed { i, ch ->
                        val b = if (depth == 0) i else branch
                        val kl = build(ch, depth + 1, b)
                        kids.add(kl)
                        ln.children.add(kl)
                    }
                    val firstCy = kids.first().y + kids.first().h / 2f
                    val lastCy = kids.last().y + kids.last().h / 2f
                    ln.y = (firstCy + lastCy) / 2f - nodeH / 2f
                }
                return ln
            }
            val rootLn = build(root, 0, 0)
            rootLayout = rootLn
            allNodes = collector
            var minY = Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (n in allNodes) {
                minY = min(minY, n.y)
                maxY = max(maxY, n.y + n.h)
            }
            if (minY == Float.MAX_VALUE) { minY = 0f; maxY = 0f }
            shiftY = theme.dp(8f) - minY
            contentW = wide
            contentH = (maxY - minY) + theme.dp(16f)
            contentDescription = "思维导图，共 $totalNodes 个节点"
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = max(viewportWidth, contentW.toInt().coerceAtLeast(1))
            setMeasuredDimension(w, (contentH + 0.5f).toInt().coerceAtLeast(1))
        }

        private fun branchColor(branch: Int): Int = theme.paletteColor(branch)

        override fun onDraw(canvas: Canvas) {
            // 连线
            for (p in allNodes) {
                for (c in p.children) {
                    val sx = p.relX + p.w
                    val sy = p.y + shiftY + p.h / 2f
                    val ex = c.relX
                    val ey = c.y + shiftY + c.h / 2f
                    val mid = (sx + ex) / 2f
                    val color = branchColor(c.branch)
                    edgePaint.color = theme.alpha(color, 0.72f)
                    edgePaint.strokeWidth = theme.dp(if (c.depth <= 1) 1.9f else 1.5f)
                    path.reset()
                    path.moveTo(sx, sy)
                    path.cubicTo(mid, sy, mid, ey, ex, ey)
                    canvas.drawPath(path, edgePaint)
                }
            }
            // 节点
            for (n in allNodes) {
                val nx = n.relX
                val ny = n.y + shiftY
                val r = theme.dp(if (n.depth == 0) 12f else 10f)
                rect.set(nx, ny, nx + n.w, ny + n.h)
                val textColor: Int
                when (n.depth) {
                    0 -> {
                        fillPaint.color = theme.accent
                        canvas.drawRoundRect(rect, r, r, fillPaint)
                        textColor = textColorOn(theme.accent)
                    }
                    1 -> {
                        val bc = branchColor(n.branch)
                        fillPaint.color = bc
                        canvas.drawRoundRect(rect, r, r, fillPaint)
                        textColor = textColorOn(bc)
                    }
                    else -> {
                        val bc = branchColor(n.branch)
                        fillPaint.color = theme.subtle
                        canvas.drawRoundRect(rect, r, r, fillPaint)
                        strokePaint.color = theme.alpha(bc, 0.55f)
                        canvas.drawRoundRect(rect, r, r, strokePaint)
                        textColor = theme.textPrimary
                    }
                }
                n.layout.paint.color = textColor
                canvas.save()
                canvas.translate(nx + padH, ny + (n.h - n.layout.height) / 2f)
                n.layout.draw(canvas)
                canvas.restore()
            }
        }
    }
}
