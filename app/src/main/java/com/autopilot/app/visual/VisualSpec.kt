package com.autopilot.app.visual

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

class VisualException(message: String) : Exception(message)

/** 表格、图表、视图共用的解析与规范化入口；工具校验和界面渲染都走这里，保证口径一致。 */
object VisualJson {
    const val MAX_BLOCK_CHARS = 160_000

    fun raw(obj: JSONObject, key: String): Any? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.opt(key)
    }

    fun string(obj: JSONObject, key: String, def: String = "", maxLen: Int = 500): String {
        val v = raw(obj, key) ?: return def
        val s = when (v) {
            is String -> v.trim()
            else -> v.toString()
        }
        if (s.length > maxLen) throw VisualException("参数 $key 太长（最多 $maxLen 字符）")
        return s
    }

    /** 读取可能是 JSON 字符串、JSONArray、JSONObject 的字段。不以 [ 或 { 开头的普通字符串原样返回。 */
    fun jsonValue(obj: JSONObject, key: String): Any? {
        val v = raw(obj, key) ?: return null
        if (v is String) {
            val t = v.trim()
            if (t.startsWith("[") || t.startsWith("{")) {
                return try {
                    if (t.startsWith("[")) JSONArray(t) else JSONObject(t)
                } catch (e: Exception) {
                    throw VisualException("参数 $key 不是合法 JSON：${e.message}")
                }
            }
        }
        return v
    }

    fun asArray(obj: JSONObject, key: String, required: Boolean = false): JSONArray? {
        val v = jsonValue(obj, key)
        if (v == null) {
            if (required) throw VisualException("缺少参数 $key")
            return null
        }
        return when (v) {
            is JSONArray -> v
            is String -> {
                val t = v.trim()
                if (t.isEmpty() && !required) return null
                try {
                    JSONArray(t)
                } catch (e: Exception) {
                    throw VisualException("参数 $key 需要是 JSON 数组：${e.message}")
                }
            }
            else -> throw VisualException("参数 $key 需要是 JSON 数组")
        }
    }

    fun asObject(obj: JSONObject, key: String, required: Boolean = false): JSONObject? {
        val v = jsonValue(obj, key)
        if (v == null) {
            if (required) throw VisualException("缺少参数 $key")
            return null
        }
        return when (v) {
            is JSONObject -> v
            is String -> {
                val t = v.trim()
                try {
                    JSONObject(t)
                } catch (e: Exception) {
                    throw VisualException("参数 $key 需要是 JSON 对象：${e.message}")
                }
            }
            else -> throw VisualException("参数 $key 需要是 JSON 对象")
        }
    }

    fun bool(obj: JSONObject, key: String, def: Boolean): Boolean {
        val v = raw(obj, key) ?: return def
        return when (v) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            is String -> when (v.trim().lowercase()) {
                "true", "1", "yes", "是", "on" -> true
                "false", "0", "no", "否", "off" -> false
                else -> def
            }
            else -> def
        }
    }

    fun numberOrNull(v: Any?): Double? {
        return when (v) {
            null, JSONObject.NULL -> null
            is Number -> v.toDouble()
            is String -> {
                val t = v.trim().replace(",", "").removeSuffix("%").removePrefix("¥")
                    .removePrefix("￥").removePrefix("$").trim()
                if (t.isEmpty()) null else t.toDoubleOrNull()
            }
            else -> null
        }
    }

    fun number(v: Any?, what: String): Double {
        val d = numberOrNull(v) ?: throw VisualException("$what 需要是数字")
        if (d.isNaN() || d.isInfinite()) throw VisualException("$what 不是有效数字")
        return d
    }

    fun cellText(v: Any?): String {
        val s = when (v) {
            null, JSONObject.NULL -> ""
            is String -> v.trim()
            is Boolean -> if (v) "是" else "否"
            is Number -> {
                val d = v.toDouble()
                if (d.isNaN() || d.isInfinite()) "" else plainNumber(d)
            }
            is JSONArray -> v.toString()
            is JSONObject -> v.toString()
            else -> v.toString().trim()
        }
        if (s.length > 500) throw VisualException("单元格内容太长（单格最多 500 字）")
        return s
    }

    fun plainNumber(d: Double): String {
        if (d.isNaN() || d.isInfinite()) return ""
        if (abs(d) < 1e15 && d == floor(d)) return d.toLong().toString()
        return try {
            BigDecimal.valueOf(d).stripTrailingZeros().toPlainString()
        } catch (_: Exception) {
            d.toString()
        }
    }

    fun hexColor(s: String?): String {
        val t = (s ?: "").trim()
        return if (Regex("^#[0-9a-fA-F]{6}$").matches(t)) t.uppercase() else ""
    }

    /** 紧凑数字：坐标轴/数值标签用，中文万/亿，最多两位小数。 */
    fun compact(d: Double, unit: String = ""): String {
        if (d.isNaN() || d.isInfinite()) return ""
        val a = abs(d)
        val body = when {
            a >= 1e8 -> trimZeros(d / 1e8) + "亿"
            a >= 1e4 -> trimZeros(d / 1e4) + "万"
            a >= 100 -> trimZeros(d)
            a >= 1 -> trimZeros(d)
            a == 0.0 -> "0"
            a >= 0.01 -> trimZeros(d)
            else -> {
                val s = String.format(java.util.Locale.US, "%.3g", d)
                s
            }
        }
        return body + unit
    }

    fun trimZeros(d: Double): String {
        val r = Math.round(d * 100.0) / 100.0
        if (r == floor(r)) return r.toLong().toString()
        return BigDecimal.valueOf(r).stripTrailingZeros().toPlainString()
    }

    /** 坐标轴“漂亮刻度”。返回 [min, max, step]。 */
    fun niceScale(minIn: Double, maxIn: Double, targetTicks: Int = 4): DoubleArray {
        var min = minIn
        var max = maxIn
        if (min.isNaN() || max.isNaN() || min.isInfinite() || max.isInfinite()) return doubleArrayOf(0.0, 1.0, 0.5)
        if (min > max) { val t = min; min = max; max = t }
        if (max - min < 1e-12) {
            if (abs(max) < 1e-12) { min = 0.0; max = 1.0 }
            else { val pad = abs(max) * 0.1; min -= pad; max += pad }
        }
        val range = max - min
        val rough = range / targetTicks.coerceAtLeast(1)
        val exp = floor(log10(rough))
        val pow = 10.0.pow(exp)
        val frac = rough / pow
        val niceFrac = when {
            frac <= 1.0 -> 1.0
            frac <= 2.0 -> 2.0
            frac <= 2.5 -> 2.5
            frac <= 5.0 -> 5.0
            else -> 10.0
        }
        val step = niceFrac * pow
        if (step <= 0.0 || step.isNaN() || step.isInfinite()) return doubleArrayOf(0.0, 1.0, 0.5)
        val niceMin = floor(min / step + 1e-9) * step
        val niceMax = (kotlin.math.ceil(max / step - 1e-9) * step)
        return doubleArrayOf(cleanZero(niceMin), cleanZero(niceMax), step)
    }

    fun cleanZero(v: Double): Double = if (abs(v) < 1e-12) 0.0 else v

    fun tickValues(min: Double, max: Double, step: Double): List<Double> {
        if (step <= 0) return listOf(min, max)
        val out = ArrayList<Double>()
        var v = min
        var guard = 0
        while (v <= max + step * 1e-6 && guard < 40) {
            out.add(cleanZero(v))
            v += step
            guard++
        }
        return out
    }

    /** 工具参数里各类字段的公共规范化辅助。 */
    fun normalizeList(obj: JSONObject, key: String): List<String>? {
        val arr = asArray(obj, key) ?: return null
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val v = arr.opt(i)
            out.add(when (v) {
                null, JSONObject.NULL -> ""
                is String -> v.trim()
                else -> cellText(v)
            })
        }
        return out
    }

    fun wrapKind(kind: String, title: String, subtitle: String, payload: JSONObject): JSONObject {
        val o = JSONObject()
        o.put("kind", kind)
        o.put("title", title)
        o.put("subtitle", subtitle)
        val it = payload.keys()
        while (it.hasNext()) {
            val k = it.next()
            o.put(k, payload.opt(k))
        }
        return o
    }

    fun checkSize(o: JSONObject) {
        if (o.toString().length > MAX_BLOCK_CHARS) {
            throw VisualException("内容过大（上限约 ${MAX_BLOCK_CHARS / 1000}K 字符），请精简文字或拆成多块")
        }
    }
}

// ───────────────────────────── 表格 ─────────────────────────────

data class TableSpec(
    val title: String,
    val subtitle: String,
    val columns: List<String>,
    val rows: List<List<String>>,
    val aligns: List<String>,
    val highlightRows: Set<Int>,
    val footer: String
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("kind", "table")
        o.put("title", title)
        o.put("subtitle", subtitle)
        o.put("columns", JSONArray(columns))
        val ra = JSONArray()
        for (r in rows) ra.put(JSONArray(r))
        o.put("rows", ra)
        o.put("align", JSONArray(aligns))
        val ha = JSONArray()
        for (i in highlightRows.sorted()) ha.put(i)
        o.put("highlight_rows", ha)
        o.put("footer", footer)
        return o
    }

    companion object {
        const val MAX_COLS = 12
        const val MAX_ROWS = 150

        private fun columnList(obj: JSONObject): List<String> {
            val v = VisualJson.jsonValue(obj, "columns")
                ?: throw VisualException("缺少 columns（列名 JSON 数组），例如 [\"月份\",\"销量\"]")
            val arr = when (v) {
                is JSONArray -> v
                is String -> {
                    val t = v.trim()
                    if (t.startsWith("[")) {
                        try { JSONArray(t) } catch (e: Exception) {
                            throw VisualException("columns 不是合法 JSON 数组：${e.message}")
                        }
                    } else {
                        // 容错：允许逗号/换行/制表符分隔
                        val parts = t.split(Regex("[,，\\n\\t]+")).map { it.trim() }.filter { it.isNotEmpty() }
                        JSONArray(parts)
                    }
                }
                else -> throw VisualException("columns 需要是字符串数组")
            }
            if (arr.length() == 0) throw VisualException("columns 不能为空")
            if (arr.length() > MAX_COLS) throw VisualException("列数太多（${arr.length()} 列，最多 $MAX_COLS 列）")
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                var s = VisualJson.cellText(arr.opt(i)).replace(Regex("[\\r\\n]+"), " ").trim()
                if (s.isEmpty()) s = "列${i + 1}"
                if (s.length > 80) throw VisualException("第 ${i + 1} 列列名太长（最多 80 字）")
                out.add(s)
            }
            return out
        }

        private fun rowList(obj: JSONObject, cols: List<String>): List<List<String>> {
            val arr = VisualJson.asArray(obj, "rows", required = true)!!
            if (arr.length() == 0) throw VisualException("rows 不能为空，至少需要一行数据")
            if (arr.length() > MAX_ROWS) throw VisualException("行数太多（${arr.length()} 行，单表最多 $MAX_ROWS 行），请拆成多张表")
            val out = ArrayList<List<String>>()
            for (i in 0 until arr.length()) {
                val rowVal = arr.opt(i)
                val cells = ArrayList<String>()
                when (rowVal) {
                    is JSONArray -> {
                        if (rowVal.length() > cols.size) {
                            throw VisualException("第 ${i + 1} 行有 ${rowVal.length()} 个单元格，多于表头的 ${cols.size} 列")
                        }
                        for (c in 0 until cols.size) {
                            cells.add(if (c < rowVal.length()) VisualJson.cellText(rowVal.opt(c)) else "")
                        }
                    }
                    is JSONObject -> {
                        for (c in cols) cells.add(VisualJson.cellText(rowVal.opt(c)))
                        // 如果对象的 key 与表头完全对不上，按对象自有 key 顺序兜底，避免整行空白
                        if (cells.all { it.isEmpty() }) {
                            val it = rowVal.keys()
                            var idx = 0
                            cells.clear()
                            while (it.hasNext() && idx < cols.size) {
                                cells.add(VisualJson.cellText(rowVal.opt(it.next())))
                                idx++
                            }
                            while (cells.size < cols.size) cells.add("")
                        }
                    }
                    is String -> {
                        // 容错：单行用逗号/制表符分隔
                        val parts = rowVal.split(Regex("[,，\\t]"))
                        if (parts.size == 1 && cols.size > 1) {
                            throw VisualException("第 ${i + 1} 行不是数组；rows 需要二维 JSON 数组，例如 [[\"1月\",120]]")
                        }
                        for (c in 0 until cols.size) cells.add(parts.getOrNull(c)?.trim() ?: "")
                    }
                    else -> throw VisualException("第 ${i + 1} 行格式不对，需要字符串数组")
                }
                out.add(cells)
            }
            return out
        }

        private fun numericLike(s: String): Boolean {
            val t = s.trim().replace(",", "").replace(" ", "")
            if (t.isEmpty()) return false
            return Regex("^[+-]?[¥$€£]?\\d+(?:\\.\\d+)?%?$").matches(t) ||
                Regex("^[+-]?\\d+(?:\\.\\d+)?[万亿%]?$").matches(t)
        }

        private fun parseAligns(obj: JSONObject, columns: List<String>, rows: List<List<String>>): List<String> {
            fun norm(s: String): String = when (s.trim().lowercase()) {
                "left", "l", "左", "左对齐", "start" -> "left"
                "center", "c", "中", "居中", "centre" -> "center"
                "right", "r", "右", "右对齐", "end" -> "right"
                else -> ""
            }
            val v = VisualJson.jsonValue(obj, "align")
            val explicit = ArrayList<String>()
            if (v != null) {
                when (v) {
                    is JSONArray -> for (i in 0 until v.length()) explicit.add(norm(v.opt(i)?.toString() ?: ""))
                    is String -> {
                        val parts = v.split(Regex("[,，\\s]+")).map { norm(it) }.filter { it.isNotEmpty() }
                        if (parts.size == 1) repeat(columns.size) { explicit.add(parts[0]) }
                        else explicit.addAll(parts)
                    }
                }
            }
            val out = ArrayList<String>()
            for (c in columns.indices) {
                var a = explicit.getOrNull(c) ?: ""
                if (a.isEmpty()) {
                    val vals = rows.mapIndexedNotNull { _, r -> r.getOrNull(c)?.trim()?.takeIf { it.isNotEmpty() } }
                    a = if (vals.isNotEmpty() && vals.all { numericLike(it) }) "right" else "left"
                }
                out.add(a)
            }
            return out
        }

        private fun parseHighlights(obj: JSONObject): Set<Int> {
            val v = VisualJson.jsonValue(obj, "highlight_rows") ?: return emptySet()
            val out = HashSet<Int>()
            fun add(vv: Any?) {
                val n = VisualJson.numberOrNull(vv)?.toInt() ?: return
                if (n >= 0) out.add(n)
            }
            when (v) {
                is JSONArray -> for (i in 0 until v.length()) add(v.opt(i))
                is Number -> add(v)
                is String -> v.split(Regex("[,，\\s]+")).forEach { add(it) }
            }
            return out
        }

        fun parse(obj: JSONObject): TableSpec {
            val title = VisualJson.string(obj, "title", "", 120)
            val subtitle = VisualJson.string(obj, "subtitle", "", 200)
            val footer = VisualJson.string(obj, "footer", "", 300)
            val columns = columnList(obj)
            val rows = rowList(obj, columns)
            val aligns = parseAligns(obj, columns, rows)
            val highlights = parseHighlights(obj).filter { it in rows.indices }.toSet()
            val spec = TableSpec(title, subtitle, columns, rows, aligns, highlights, footer)
            VisualJson.checkSize(spec.toJson())
            return spec
        }
    }
}

// ───────────────────────────── 图表 ─────────────────────────────

data class ChartPoint(val x: Double, val y: Double)

data class ChartSeries(
    val name: String,
    val values: List<Double?>,
    val points: List<ChartPoint> = emptyList()
)

data class ChartSpec(
    val type: String,
    val title: String,
    val subtitle: String,
    val labels: List<String>,
    val series: List<ChartSeries>,
    val xLabel: String,
    val yLabel: String,
    val unit: String,
    val showValues: Boolean,
    val showLegend: Boolean
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("kind", "chart")
        o.put("type", type)
        o.put("title", title)
        o.put("subtitle", subtitle)
        o.put("labels", JSONArray(labels))
        val sa = JSONArray()
        for (s in series) {
            val so = JSONObject()
            so.put("name", s.name)
            if (type == "scatter") {
                val pa = JSONArray()
                for (p in s.points) pa.put(JSONArray().put(p.x).put(p.y))
                so.put("points", pa)
            } else {
                val va = JSONArray()
                for (v in s.values) va.put(v ?: JSONObject.NULL)
                so.put("values", va)
            }
            sa.put(so)
        }
        o.put("series", sa)
        o.put("x_label", xLabel)
        o.put("y_label", yLabel)
        o.put("unit", unit)
        o.put("show_values", showValues)
        o.put("show_legend", showLegend)
        return o
    }

    companion object {
        const val MAX_LABELS = 60
        const val MAX_SERIES = 10
        const val MAX_POINTS = 240

        val TYPES = listOf("line", "area", "bar", "stacked_bar", "hbar", "pie", "donut", "scatter", "radar")

        fun normalizeType(raw: String): String {
            val t = raw.trim().lowercase().replace("-", "_").replace(" ", "")
            return when (t) {
                "line", "line_chart", "折线图", "折线" -> "line"
                "area", "area_chart", "面积图", "面积" -> "area"
                "bar", "bar_chart", "column", "柱状图", "柱形图", "条形图" -> "bar"
                "stacked_bar", "stackedbar", "stack", "stacked_column", "堆叠柱状图", "堆叠柱图", "堆叠图" -> "stacked_bar"
                "hbar", "horizontal_bar", "barh", "horizontalbar", "横向柱状图", "横向柱图", "水平柱状图" -> "hbar"
                "pie", "pie_chart", "饼图" -> "pie"
                "donut", "doughnut", "donut_chart", "ring", "环形图", "甜甜圈图" -> "donut"
                "scatter", "scatter_plot", "scatterplot", "散点图" -> "scatter"
                "radar", "radar_chart", "spider", "雷达图" -> "radar"
                else -> throw VisualException("不支持的图表类型「$raw」，可选：${TYPES.joinToString(" / ")}")
            }
        }

        private fun parseLabels(obj: JSONObject): List<String> {
            val arr = VisualJson.asArray(obj, "labels") ?: return emptyList()
            if (arr.length() > MAX_LABELS) throw VisualException("分类/标签太多（${arr.length()} 个，最多 $MAX_LABELS 个）")
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val s = when (val v = arr.opt(i)) {
                    null, JSONObject.NULL -> ""
                    is String -> v.trim()
                    else -> VisualJson.cellText(v)
                }.replace(Regex("[\\r\\n]+"), " ")
                if (s.length > 40) throw VisualException("第 ${i + 1} 个标签太长（最多 40 字）")
                out.add(s)
            }
            return out
        }

        private fun valuesOf(arr: JSONArray, seriesName: String): List<Double?> {
            if (arr.length() > MAX_POINTS) throw VisualException("系列「$seriesName」数据点太多（${arr.length()} 个，最多 $MAX_POINTS 个）")
            val out = ArrayList<Double?>()
            for (i in 0 until arr.length()) {
                val v = arr.opt(i)
                if (v == null || v == JSONObject.NULL) { out.add(null); continue }
                val d = VisualJson.numberOrNull(v)
                    ?: throw VisualException("系列「$seriesName」第 ${i + 1} 个值不是数字：${v.toString().take(30)}")
                if (d.isNaN() || d.isInfinite()) throw VisualException("系列「$seriesName」第 ${i + 1} 个值无效")
                out.add(d)
            }
            return out
        }

        private fun pointsOf(arr: JSONArray, seriesName: String): List<ChartPoint> {
            if (arr.length() > MAX_POINTS) throw VisualException("系列「$seriesName」数据点太多（${arr.length()} 个，最多 $MAX_POINTS 个）")
            val out = ArrayList<ChartPoint>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                val x: Double?
                val y: Double?
                when (item) {
                    is JSONArray -> {
                        if (item.length() < 2) throw VisualException("散点图「$seriesName」第 ${i + 1} 个点需要 [x, y]")
                        x = VisualJson.numberOrNull(item.opt(0))
                        y = VisualJson.numberOrNull(item.opt(1))
                    }
                    is JSONObject -> {
                        x = VisualJson.numberOrNull(item.opt("x"))
                        y = VisualJson.numberOrNull(item.opt("y"))
                    }
                    else -> throw VisualException("散点图「$seriesName」第 ${i + 1} 个点需要 [x, y] 或 {x,y}")
                }
                if (x == null || y == null || x.isNaN() || y.isNaN() || x.isInfinite() || y.isInfinite()) {
                    throw VisualException("散点图「$seriesName」第 ${i + 1} 个点坐标不是有效数字")
                }
                out.add(ChartPoint(x, y))
            }
            return out
        }

        private fun parseSeries(obj: JSONObject, type: String, labels: List<String>): List<ChartSeries> {
            val raw = VisualJson.jsonValue(obj, "series")
            var arr: JSONArray? = null
            when (raw) {
                is JSONArray -> arr = raw
                is JSONObject -> arr = JSONArray().put(raw)
                is String -> {
                    val t = raw.trim()
                    if (t.startsWith("[")) {
                        try { arr = JSONArray(t) } catch (e: Exception) {
                            throw VisualException("series 不是合法 JSON 数组：${e.message}")
                        }
                    } else if (t.isNotEmpty()) {
                        throw VisualException("series 需要是 JSON 数组，例如 [{\"name\":\"销量\",\"values\":[1,2,3]}]")
                    }
                }
            }
            // 容错：饼图/环形图允许省略 series，直接传 values
            if (arr == null || arr.length() == 0) {
                val topValues = VisualJson.asArray(obj, "values")
                if ((type == "pie" || type == "donut") && topValues != null) {
                    arr = JSONArray().put(JSONObject().put("name", "数值").put("values", topValues))
                }
            }
            if (arr == null || arr.length() == 0) {
                throw VisualException("缺少 series（数据系列），例如 [{\"name\":\"销量\",\"values\":[12,15,9]}]")
            }
            if (arr.length() > MAX_SERIES) throw VisualException("数据系列太多（${arr.length()} 个，最多 $MAX_SERIES 个）")
            val out = ArrayList<ChartSeries>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                val so = when (item) {
                    is JSONObject -> item
                    is JSONArray -> JSONObject().put("name", "系列${i + 1}").put(if (type == "scatter") "points" else "values", item)
                    else -> throw VisualException("series 第 ${i + 1} 项需要是对象，例如 {\"name\":\"销量\",\"values\":[...]}")
                }
                val name = VisualJson.string(so, "name", "系列${i + 1}", 40).ifBlank { "系列${i + 1}" }
                if (type == "scatter") {
                    val pa = VisualJson.asArray(so, "points") ?: VisualJson.asArray(so, "data")
                        ?: VisualJson.asArray(so, "values")
                        ?: throw VisualException("散点图系列「$name」缺少 points（[[x,y], ...]）")
                    val pts = pointsOf(pa, name)
                    if (pts.isEmpty()) throw VisualException("散点图系列「$name」没有数据点")
                    out.add(ChartSeries(name, emptyList(), pts))
                } else {
                    val va = VisualJson.asArray(so, "values") ?: VisualJson.asArray(so, "data")
                        ?: throw VisualException("系列「$name」缺少 values 数组")
                    val vals = valuesOf(va, name)
                    if (type != "radar" && labels.isNotEmpty() && vals.size != labels.size) {
                        throw VisualException("系列「$name」有 ${vals.size} 个值，但 labels 有 ${labels.size} 个，数量必须一致")
                    }
                    if (type == "radar" && vals.isEmpty()) throw VisualException("雷达图系列「$name」没有数据")
                    out.add(ChartSeries(name, vals))
                }
            }
            return out
        }

        fun parse(obj: JSONObject): ChartSpec {
            var type = normalizeType(VisualJson.string(obj, "type", "bar", 40))
            if (VisualJson.bool(obj, "stacked", false) && type == "bar") type = "stacked_bar"
            val title = VisualJson.string(obj, "title", "", 120)
            val subtitle = VisualJson.string(obj, "subtitle", "", 200)
            val labels = parseLabels(obj)
            val series = parseSeries(obj, type, labels)
            val xLabel = VisualJson.string(obj, "x_label", "", 40)
            val yLabel = VisualJson.string(obj, "y_label", "", 40)
            val unit = VisualJson.string(obj, "unit", "", 16)
            val showValues = VisualJson.bool(obj, "show_values", true)
            val showLegend = VisualJson.bool(obj, "show_legend", true)

            when (type) {
                "scatter" -> {
                    if (series.isEmpty()) throw VisualException("散点图至少需要一个数据系列")
                }
                "radar" -> {
                    if (labels.size < 3) throw VisualException("雷达图 labels（维度名）至少需要 3 个")
                    if (labels.size > 10) throw VisualException("雷达图维度最多 10 个")
                    if (series.size > 6) throw VisualException("雷达图系列最多 6 个")
                    for (s in series) {
                        if (s.values.size != labels.size) {
                            throw VisualException("雷达图系列「${s.name}」有 ${s.values.size} 个值，但维度有 ${labels.size} 个")
                        }
                        if (s.values.any { it == null || it < 0 }) throw VisualException("雷达图系列「${s.name}」不能包含空值或负数")
                    }
                }
                "pie", "donut" -> {
                    if (series.size != 1) throw VisualException("饼图/环形图只支持一个数据系列，当前有 ${series.size} 个")
                    if (labels.isEmpty()) throw VisualException("饼图/环形图需要 labels（分类名）")
                    val vals = series[0].values
                    if (vals.size != labels.size) throw VisualException("饼图数据有 ${vals.size} 个值，但 labels 有 ${labels.size} 个，数量必须一致")
                    if (vals.any { it != null && it < 0 }) throw VisualException("饼图/环形图不能包含负数")
                    val total = vals.sumOf { it ?: 0.0 }
                    if (total <= 0.0) throw VisualException("饼图/环形图的数值总和必须大于 0")
                }
                else -> {
                    if (labels.isEmpty()) throw VisualException("缺少 labels（分类/X 轴标签 JSON 数组），例如 [\"1月\",\"2月\",\"3月\"]")
                    if (series.any { s -> s.values.all { it == null } }) {
                        throw VisualException("存在没有任何有效数值的数据系列")
                    }
                }
            }
            val spec = ChartSpec(type, title, subtitle, labels, series, xLabel, yLabel, unit, showValues, showLegend)
            VisualJson.checkSize(spec.toJson())
            return spec
        }
    }
}
