package com.autopilot.app.ai

import com.autopilot.app.tools.Tool
import kotlin.math.ln

object ToolSearch {

    data class Hit(val tool: Tool, val score: Double)

    const val DEFAULT_LIMIT = 5
    const val MAX_LIMIT = 8

    fun search(
        query: String,
        category: String? = null,
        limit: Int = DEFAULT_LIMIT,
        pool: List<Tool>
    ): List<Hit> {
        val q = query.trim()
        val cat = category?.trim().orEmpty()
        val n = limit.coerceIn(1, MAX_LIMIT)

        val candidates = if (cat.isEmpty()) pool else pool.filter {
            ToolTaxonomy.matches(it, cat)
        }
        if (candidates.isEmpty()) return emptyList()
        if (q.isEmpty()) {

            return candidates.take(n).map { Hit(it, 0.0) }
        }

        val qTokens = tokenize(q).distinct()
        if (qTokens.isEmpty()) return emptyList()

        val docs = candidates.map { it to weightedTerms(it) }
        val total = docs.size.toDouble()
        val df = qTokens.associateWith { token -> docs.count { it.second.containsKey(token) } }

        val scored = docs.map { (tool, terms) ->
            var score = 0.0
            for (token in qTokens) {
                val tf = terms[token] ?: 0.0
                if (tf <= 0.0) continue

                val idf = ln((total + 1.0) / ((df[token] ?: 0) + 1.0)) + 1.0
                score += idf * tf
            }

            val normQuery = q.lowercase()
            val idNorm = tool.id.lowercase()
            val nameNorm = tool.name.lowercase()
            if (idNorm == normQuery || idNorm.replace('.', '_') == normQuery) score += 20.0
            if (nameNorm == normQuery) score += 10.0
            if (idNorm.endsWith("." + normQuery) || nameNorm.contains(normQuery)) score += 4.0
            if (cat.isNotEmpty() && ToolTaxonomy.matches(tool, cat)) score += 2.0
            Hit(tool, score)
        }.filter { it.score > 0.0 }

        return scored.sortedWith(
            compareByDescending<Hit> { it.score }
                .thenBy { it.tool.category }
                .thenBy { it.tool.id }
        ).take(n)
    }

    fun brief(tool: Tool): String {
        val ps = tool.params.joinToString("，") { p ->
            p.key + if (p.required) "(必填)" else ""
        }
        val group = ToolTaxonomy.fullName(tool)
        val displayName = com.autopilot.app.core.AppRuntimeStatus.decorateToolName(tool.id, tool.name)
        val displayDesc = com.autopilot.app.core.AppRuntimeStatus.decorateToolDesc(tool.id, tool.desc)
        return if (ps.isBlank()) {
            "- [$group] ${PromptManager.encodeToolId(tool.id)} $displayName：$displayDesc（无参数）"
        } else {
            "- [$group] ${PromptManager.encodeToolId(tool.id)} $displayName：$displayDesc（参数：$ps）"
        }
    }

    private fun weightedTerms(tool: Tool): Map<String, Double> {
        val out = HashMap<String, Double>()
        fun add(text: String, weight: Double) {
            for (token in tokenize(text)) out[token] = (out[token] ?: 0.0) + weight
        }
        add(tool.id.replace('.', ' '), 4.0)
        add(tool.name, 3.0)

        add(ToolTaxonomy.searchText(tool), 3.0)
        add(tool.category, 1.5)
        add(tool.desc, 1.0)
        for (p in tool.params) {
            add("${p.key} ${p.label} ${p.placeholder}", 0.5)
        }
        return out
    }

    private fun tokenize(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<String>()
        val lower = text.lowercase()
        Regex("[a-z0-9]+").findAll(lower).forEach { m ->
            val w = m.value
            if (w.isNotBlank()) out.add(w)
        }
        Regex("[\\u4e00-\\u9fff]+").findAll(text).forEach { m ->
            val s = m.value
            for (i in s.indices) {
                out.add(s[i].toString())
                if (i + 1 < s.length) out.add(s.substring(i, i + 2))
                if (i + 2 < s.length) out.add(s.substring(i, i + 3))
            }
        }
        return out
    }
}
