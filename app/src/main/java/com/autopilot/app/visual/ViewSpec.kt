package com.autopilot.app.visual

import org.json.JSONArray
import org.json.JSONObject

data class MetricItem(
    val label: String, val value: String, val unit: String = "", val delta: String = "",
    val trend: String = "flat", val hint: String = "", val color: String = ""
)
data class ProgressItem(
    val label: String, val value: Double, val max: Double, val unit: String = "",
    val note: String = "", val color: String = ""
)
data class StepItem(val title: String, val desc: String = "", val status: String = "todo")
data class TimelineItem(
    val time: String = "", val title: String, val desc: String = "",
    val tag: String = "", val tone: String = "neutral"
)
data class ComparePoint(val text: String, val tone: String = "neutral")
data class CompareSide(
    val title: String, val subtitle: String = "", val badge: String = "",
    val score: String = "", val points: List<ComparePoint> = emptyList()
)
data class FlowNode(
    val id: String, val text: String, val next: List<String> = emptyList(), val tone: String = ""
)
data class MindNode(val text: String, val children: List<MindNode> = emptyList())

data class ViewSpec(
    val type: String,
    val title: String,
    val subtitle: String,
    val metrics: List<MetricItem> = emptyList(),
    val progress: List<ProgressItem> = emptyList(),
    val steps: List<StepItem> = emptyList(),
    val timeline: List<TimelineItem> = emptyList(),
    val compare: List<CompareSide> = emptyList(),
    val flow: List<FlowNode> = emptyList(),
    val mindRoot: MindNode? = null
) {
    fun typeLabel(): String = when (type) {
        "metric" -> "指标卡"
        "progress" -> "进度"
        "steps" -> "步骤"
        "timeline" -> "时间线"
        "compare" -> "对比"
        "flow" -> "流程图"
        "mindmap" -> "思维导图"
        else -> "视图"
    }

    fun summary(): String = when (type) {
        "metric" -> "${metrics.size} 个指标"
        "progress" -> "${progress.size} 项进度"
        "steps" -> "${steps.size} 个步骤"
        "timeline" -> "${timeline.size} 个节点"
        "compare" -> "2 组对比、共 ${compare.sumOf { it.points.size }} 个要点"
        "flow" -> "${flow.size} 个节点"
        "mindmap" -> "${countMind(mindRoot)} 个节点"
        else -> ""
    }

    private fun countMind(n: MindNode?): Int = if (n == null) 0 else 1 + n.children.sumOf { countMind(it) }

    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("kind", "view")
        o.put("type", type)
        o.put("title", title)
        o.put("subtitle", subtitle)
        when (type) {
            "metric" -> {
                val a = JSONArray()
                for (m in metrics) a.put(JSONObject().apply {
                    put("label", m.label); put("value", m.value); put("unit", m.unit)
                    put("delta", m.delta); put("trend", m.trend); put("hint", m.hint); put("color", m.color)
                })
                o.put("items", a)
            }
            "progress" -> {
                val a = JSONArray()
                for (p in progress) a.put(JSONObject().apply {
                    put("label", p.label); put("value", p.value); put("max", p.max)
                    put("unit", p.unit); put("note", p.note); put("color", p.color)
                })
                o.put("items", a)
            }
            "steps" -> {
                val a = JSONArray()
                for (s in steps) a.put(JSONObject().apply {
                    put("title", s.title); put("desc", s.desc); put("status", s.status)
                })
                o.put("items", a)
            }
            "timeline" -> {
                val a = JSONArray()
                for (t in timeline) a.put(JSONObject().apply {
                    put("time", t.time); put("title", t.title); put("desc", t.desc)
                    put("tag", t.tag); put("tone", t.tone)
                })
                o.put("items", a)
            }
            "compare" -> {
                val a = JSONArray()
                for (side in compare) a.put(JSONObject().apply {
                    put("title", side.title); put("subtitle", side.subtitle)
                    put("badge", side.badge); put("score", side.score)
                    val pa = JSONArray()
                    for (p in side.points) pa.put(JSONObject().put("text", p.text).put("tone", p.tone))
                    put("points", pa)
                })
                o.put("items", a)
            }
            "flow" -> {
                val a = JSONArray()
                for (n in flow) a.put(JSONObject().apply {
                    put("id", n.id); put("text", n.text)
                    put("next", JSONArray(n.next)); put("tone", n.tone)
                })
                o.put("items", a)
            }
            "mindmap" -> {
                o.put("items", mindToJson(mindRoot))
            }
        }
        return o
    }

    private fun mindToJson(n: MindNode?): JSONObject {
        val o = JSONObject()
        if (n == null) return o
        o.put("text", n.text)
        if (n.children.isNotEmpty()) {
            val a = JSONArray()
            for (c in n.children) a.put(mindToJson(c))
            o.put("children", a)
        }
        return o
    }

    companion object {
        val TYPES = listOf("metric", "progress", "steps", "timeline", "compare", "flow", "mindmap")

        fun normalizeType(raw: String): String {
            val t = raw.trim().lowercase().replace("-", "_").replace(" ", "")
            return when (t) {
                "metric", "metrics", "metric_card", "kpi", "stat", "stats", "指标卡", "指标", "数据卡", "数据卡片" -> "metric"
                "progress", "progress_bar", "progressbar", "bar", "进度", "进度条" -> "progress"
                "steps", "step", "stepper", "流程步骤", "步骤条", "步骤" -> "steps"
                "timeline", "time_line", "时间线", "时间轴" -> "timeline"
                "compare", "comparison", "vs", "对比卡", "对比", "比较" -> "compare"
                "flow", "flowchart", "flow_chart", "diagram", "流程图" -> "flow"
                "mindmap", "mind_map", "tree", "思维导图", "脑图", "树状图" -> "mindmap"
                else -> throw VisualException("不支持的视图类型「$raw」，可选：metric（指标卡）/ progress（进度条）/ steps（步骤条）/ timeline（时间线）/ compare（对比卡）/ flow（流程图）/ mindmap（思维导图）")
            }
        }

        private fun tone(raw: String, allowNeutral: Boolean = true): String {
            val t = raw.trim().lowercase()
            return when (t) {
                "good", "success", "ok", "positive", "up", "完成", "成功", "好", "优点", "正向" -> "good"
                "bad", "danger", "error", "negative", "down", "失败", "风险", "差", "缺点", "负向" -> "bad"
                "warn", "warning", "caution", "警告", "注意", "提醒" -> "warn"
                "info", "blue", "accent", "primary", "start", "进行中", "信息" -> "info"
                "purple", "violet" -> "purple"
                "cyan", "teal" -> "cyan"
                "neutral", "default", "none", "普通", "默认" -> "neutral"
                else -> if (allowNeutral) "neutral" else ""
            }
        }

        private fun trendOf(delta: String, explicit: String): String {
            val e = explicit.trim().lowercase()
            when (e) {
                "up", "rise", "increase", "positive", "上升", "上涨", "增", "增长" -> return "up"
                "down", "fall", "decrease", "negative", "下降", "下跌", "减", "减少" -> return "down"
                "flat", "neutral", "same", "持平", "不变" -> return "flat"
            }
            val d = delta.trim()
            if (d.isEmpty()) return "flat"
            if (d.startsWith("+") || d.startsWith("↑") || d.startsWith("▲")) return "up"
            if (d.startsWith("-") || d.startsWith("−") || d.startsWith("↓") || d.startsWith("▼")) return "down"
            if (d.contains("增长") || d.contains("上升") || d.contains("增加") || d.contains("提升")) return "up"
            if (d.contains("下降") || d.contains("减少") || d.contains("降低") || d.contains("下滑")) return "down"
            return "flat"
        }

        private fun parseMetrics(arr: JSONArray): List<MetricItem> {
            if (arr.length() == 0) throw VisualException("items 不能为空，至少需要一个指标")
            if (arr.length() > 12) throw VisualException("指标太多（${arr.length()} 个，最多 12 个），可拆成两块")
            val out = ArrayList<MetricItem>()
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: throw VisualException("第 ${i + 1} 个指标需要是对象，例如 {\"label\":\"销量\",\"value\":\"12万\"}")
                val label = VisualJson.string(it, "label", "", 40).ifBlank { "指标${i + 1}" }
                val rawVal = VisualJson.raw(it, "value") ?: ""
                val value = VisualJson.cellText(rawVal).ifBlank { "—" }
                val unit = VisualJson.string(it, "unit", "", 16)
                val delta = VisualJson.string(it, "delta", "", 30)
                val hint = VisualJson.string(it, "hint", "", 60)
                val color = VisualJson.hexColor(VisualJson.string(it, "color", "", 16))
                val trend = trendOf(delta, VisualJson.string(it, "trend", "", 20))
                out.add(MetricItem(label, value, unit, delta, trend, hint, color))
            }
            return out
        }

        private fun parseProgress(arr: JSONArray): List<ProgressItem> {
            if (arr.length() == 0) throw VisualException("items 不能为空，至少需要一项进度")
            if (arr.length() > 15) throw VisualException("进度项太多（${arr.length()} 项，最多 15 项），可拆成两块")
            val out = ArrayList<ProgressItem>()
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: throw VisualException("第 ${i + 1} 项进度需要是对象，例如 {\"label\":\"进度\",\"value\":72}")
                val label = VisualJson.string(it, "label", "", 60).ifBlank { "进度${i + 1}" }
                val value = VisualJson.number(VisualJson.raw(it, "value"), "第 ${i + 1} 项进度的 value")
                if (value < 0) throw VisualException("第 ${i + 1} 项进度的 value 不能为负数")
                val max = VisualJson.numberOrNull(VisualJson.raw(it, "max")) ?: 100.0
                if (max <= 0) throw VisualException("第 ${i + 1} 项进度的 max 必须大于 0")
                val unit = VisualJson.string(it, "unit", "", 16)
                val note = VisualJson.string(it, "note", "", 80)
                val color = VisualJson.hexColor(VisualJson.string(it, "color", "", 16))
                out.add(ProgressItem(label, value, max, unit, note, color))
            }
            return out
        }

        private fun parseSteps(arr: JSONArray): List<StepItem> {
            if (arr.length() == 0) throw VisualException("items 不能为空，至少需要一个步骤")
            if (arr.length() > 30) throw VisualException("步骤太多（${arr.length()} 个，最多 30 个），可拆成多块")
            val out = ArrayList<StepItem>()
            var anyExplicit = false
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                when (item) {
                    is String -> out.add(StepItem(item.trim().ifBlank { "步骤${i + 1}" }, "", "todo"))
                    is JSONObject -> {
                        val title = VisualJson.string(item, "title", "", 80)
                            .ifBlank { VisualJson.string(item, "text", "", 80) }
                            .ifBlank { "步骤${i + 1}" }
                        val desc = VisualJson.string(item, "desc", "", 240)
                            .ifBlank { VisualJson.string(item, "description", "", 240) }
                        val rawStatus = VisualJson.string(item, "status", "", 20).trim().lowercase()
                        val status = when (rawStatus) {
                            "" -> "todo"
                            "done", "complete", "completed", "success", "finish", "finished", "完成", "已完成" -> { anyExplicit = true; "done" }
                            "current", "active", "doing", "in_progress", "进行中", "当前", "正在" -> { anyExplicit = true; "current" }
                            "todo", "pending", "wait", "waiting", "未开始", "待办", "待处理" -> { anyExplicit = true; "todo" }
                            else -> "todo"
                        }
                        out.add(StepItem(title, desc, status))
                    }
                    else -> throw VisualException("第 ${i + 1} 个步骤格式不对，需要对象或字符串")
                }
            }
            if (!anyExplicit && out.isNotEmpty()) {
                out[0] = out[0].copy(status = "current")
            }
            return out
        }

        private fun parseTimeline(arr: JSONArray): List<TimelineItem> {
            if (arr.length() == 0) throw VisualException("items 不能为空，至少需要一个时间节点")
            if (arr.length() > 40) throw VisualException("时间线节点太多（${arr.length()} 个，最多 40 个），可拆成多块")
            val out = ArrayList<TimelineItem>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                if (item is String) {
                    out.add(TimelineItem("", item.trim().ifBlank { "节点${i + 1}" }))
                    continue
                }
                val it = item as? JSONObject ?: throw VisualException("第 ${i + 1} 个时间节点需要是对象，例如 {\"time\":\"09:00\",\"title\":\"评审\"}")
                val title = VisualJson.string(it, "title", "", 80).ifBlank { "节点${i + 1}" }
                val time = VisualJson.string(it, "time", "", 30)
                val desc = VisualJson.string(it, "desc", "", 240).ifBlank { VisualJson.string(it, "description", "", 240) }
                val tag = VisualJson.string(it, "tag", "", 16)
                val t = tone(VisualJson.string(it, "tone", "", 20))
                out.add(TimelineItem(time, title, desc, tag, t))
            }
            return out
        }

        private fun parseCompare(arr: JSONArray): List<CompareSide> {
            if (arr.length() != 2) throw VisualException("对比卡需要恰好 2 项（items 长度为 2），当前 ${arr.length()} 项")
            val out = ArrayList<CompareSide>()
            for (i in 0 until 2) {
                val it = arr.optJSONObject(i) ?: throw VisualException("对比卡第 ${i + 1} 项需要是对象")
                val title = VisualJson.string(it, "title", "", 40).ifBlank { if (i == 0) "方案 A" else "方案 B" }
                val subtitle = VisualJson.string(it, "subtitle", "", 80)
                val badge = VisualJson.string(it, "badge", "", 16)
                val rawScore = VisualJson.raw(it, "score")
                val score = if (rawScore == null) "" else VisualJson.cellText(rawScore).take(20)
                val pa = VisualJson.asArray(it, "points")
                    ?: VisualJson.asArray(it, "items")
                    ?: throw VisualException("对比卡「$title」缺少 points（要点数组）")
                if (pa.length() == 0) throw VisualException("对比卡「$title」至少需要一个要点")
                if (pa.length() > 12) throw VisualException("对比卡「$title」要点太多（${pa.length()} 个，最多 12 个）")
                val points = ArrayList<ComparePoint>()
                for (j in 0 until pa.length()) {
                    when (val p = pa.opt(j)) {
                        is String -> points.add(ComparePoint(p.trim()))
                        is JSONObject -> {
                            val text = VisualJson.string(p, "text", "", 160)
                                .ifBlank { VisualJson.string(p, "label", "", 160) }
                            if (text.isNotBlank()) {
                                points.add(ComparePoint(text, tone(VisualJson.string(p, "tone", "", 20))))
                            }
                        }
                    }
                }
                if (points.isEmpty()) throw VisualException("对比卡「$title」没有有效要点")
                out.add(CompareSide(title, subtitle, badge, score, points))
            }
            return out
        }

        private fun parseFlow(arr: JSONArray): List<FlowNode> {
            if (arr.length() == 0) throw VisualException("items 不能为空，至少需要一个流程节点")
            if (arr.length() > 30) throw VisualException("流程节点太多（${arr.length()} 个，最多 30 个），可拆成多块")
            val nodes = ArrayList<FlowNode>()
            val ids = HashSet<String>()
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: throw VisualException("第 ${i + 1} 个流程节点需要是对象，例如 {\"id\":\"a\",\"text\":\"开始\",\"next\":[\"b\"]}")
                var id = VisualJson.string(it, "id", "", 20).replace(Regex("\\s+"), "_")
                if (id.isEmpty()) id = "n${i + 1}"
                if (!ids.add(id)) throw VisualException("流程节点 id 重复：$id")
                val text = VisualJson.string(it, "text", "", 160)
                    .ifBlank { VisualJson.string(it, "title", "", 160) }
                    .ifBlank { VisualJson.string(it, "label", "", 160) }
                if (text.isBlank()) throw VisualException("第 ${i + 1} 个流程节点缺少 text")
                val nextArr = VisualJson.asArray(it, "next") ?: VisualJson.asArray(it, "children")
                val next = ArrayList<String>()
                if (nextArr != null) {
                    for (j in 0 until nextArr.length()) {
                        val target = nextArr.opt(j)?.toString()?.trim().orEmpty().replace(Regex("\\s+"), "_")
                        if (target.isNotEmpty() && target !in next) next.add(target)
                    }
                }
                val rawTone = VisualJson.string(it, "tone", "", 20)
                val ntone = when (rawTone.trim().lowercase()) {
                    "accent", "start", "primary", "blue", "开始", "强调" -> "accent"
                    "good", "done", "success", "end", "finish", "完成", "结束", "成功" -> "good"
                    "warn", "warning", "注意", "警告" -> "warn"
                    "bad", "danger", "error", "失败", "风险" -> "bad"
                    "purple", "violet" -> "purple"
                    "cyan", "teal" -> "cyan"
                    else -> ""
                }
                nodes.add(FlowNode(id, text, next, ntone))
            }
            val byId = nodes.associateBy { it.id }
            for (n in nodes) for (t in n.next) {
                if (t !in byId) throw VisualException("流程节点「${n.id}」的 next 指向了不存在的节点「$t」")
            }
            // 环检测 + 层级计算
            val indeg = HashMap<String, Int>()
            for (n in nodes) indeg[n.id] = 0
            for (n in nodes) for (t in n.next) indeg[t] = (indeg[t] ?: 0) + 1
            val q = ArrayDeque<String>()
            for (n in nodes) if ((indeg[n.id] ?: 0) == 0) q.add(n.id)
            var seen = 0
            while (q.isNotEmpty()) {
                val cur = q.removeFirst()
                seen++
                for (t in byId[cur]?.next ?: emptyList()) {
                    val d = (indeg[t] ?: 0) - 1
                    indeg[t] = d
                    if (d == 0) q.add(t)
                }
            }
            if (seen != nodes.size) throw VisualException("流程图存在环路（节点互相指向），无法排版；请改成单向流程或无环分支")
            return nodes
        }

        private fun parseMindNode(item: Any?, depth: Int, counter: IntArray): MindNode {
            if (depth > 5) throw VisualException("思维导图层级太深（最多 6 层）")
            val it = item as? JSONObject ?: throw VisualException("思维导图节点需要是对象，例如 {\"text\":\"主题\",\"children\":[...]}")
            counter[0]++
            if (counter[0] > 80) throw VisualException("思维导图节点太多（最多 80 个），可拆成两张图")
            val text = VisualJson.string(it, "text", "", 120)
                .ifBlank { VisualJson.string(it, "title", "", 120) }
                .ifBlank { VisualJson.string(it, "name", "", 120) }
                .ifBlank { VisualJson.string(it, "label", "", 120) }
            if (text.isBlank()) throw VisualException("思维导图存在没有文字的节点")
            val ca = VisualJson.asArray(it, "children") ?: VisualJson.asArray(it, "items")
            val children = ArrayList<MindNode>()
            if (ca != null) for (i in 0 until ca.length()) {
                children.add(parseMindNode(ca.opt(i), depth + 1, counter))
            }
            return MindNode(text, children)
        }

        private fun parseMind(obj: JSONObject, title: String): MindNode {
            val v = VisualJson.jsonValue(obj, "items") ?: throw VisualException("缺少 items（思维导图根节点）")
            val counter = intArrayOf(0)
            val root: MindNode = when (v) {
                is JSONObject -> parseMindNode(v, 0, counter)
                is JSONArray -> {
                    if (v.length() == 0) throw VisualException("items 不能为空")
                    if (v.length() == 1) parseMindNode(v.opt(0), 0, counter)
                    else {
                        // 多个并列节点：自动加一个汇总根
                        counter[0]++
                        val children = ArrayList<MindNode>()
                        for (i in 0 until v.length()) children.add(parseMindNode(v.opt(i), 1, counter))
                        MindNode(title.ifBlank { "思维导图" }, children)
                    }
                }
                else -> throw VisualException("items 需要是思维导图根节点对象或数组")
            }
            return root
        }

        fun parse(obj: JSONObject): ViewSpec {
            val type = normalizeType(VisualJson.string(obj, "type", "", 40))
            val title = VisualJson.string(obj, "title", "", 120)
            val subtitle = VisualJson.string(obj, "subtitle", "", 200)
            var metrics: List<MetricItem> = emptyList()
            var progress: List<ProgressItem> = emptyList()
            var steps: List<StepItem> = emptyList()
            var timeline: List<TimelineItem> = emptyList()
            var compare: List<CompareSide> = emptyList()
            var flow: List<FlowNode> = emptyList()
            var mind: MindNode? = null
            when (type) {
                "metric" -> metrics = parseMetrics(VisualJson.asArray(obj, "items", required = true)!!)
                "progress" -> progress = parseProgress(VisualJson.asArray(obj, "items", required = true)!!)
                "steps" -> steps = parseSteps(VisualJson.asArray(obj, "items", required = true)!!)
                "timeline" -> timeline = parseTimeline(VisualJson.asArray(obj, "items", required = true)!!)
                "compare" -> compare = parseCompare(VisualJson.asArray(obj, "items", required = true)!!)
                "flow" -> flow = parseFlow(VisualJson.asArray(obj, "items", required = true)!!)
                "mindmap" -> mind = parseMind(obj, title)
            }
            val spec = ViewSpec(type, title, subtitle, metrics, progress, steps, timeline, compare, flow, mind)
            VisualJson.checkSize(spec.toJson())
            return spec
        }
    }
}
