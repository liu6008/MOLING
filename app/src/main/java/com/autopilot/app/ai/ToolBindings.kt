package com.autopilot.app.ai

import com.autopilot.app.tools.Tool

object ToolBindings {

    private const val MAX_COMPANIONS = 4

    private val explicitPairs: List<Pair<String, String>> = listOf(

        "tts.speak" to "tts.stop",
        "tts.speak" to "tts.switch",
        "tts.speak" to "tts.status",
        "sys.tts" to "tts.switch",
        "sys.tts" to "tts.status",

        "image.ocr" to "ocr.scan",

        "sys.screenshot" to "sys.vision_click",

        "tools.js_exec" to "sys.js_engine",

        "sys.compress_history" to "sys.list_available_tools"
    )

    private val explicit: Map<String, List<String>> = buildMap {
        for ((a, b) in explicitPairs) {
            put(a, (get(a) ?: emptyList()) + b)
            put(b, (get(b) ?: emptyList()) + a)
        }
    }

    fun companionsOf(toolId: String, pool: List<Tool>): List<Tool> {
        val byId = pool.associateBy { it.id }
        val me = byId[toolId] ?: return emptyList()
        val out = LinkedHashSet<String>()
        explicit[toolId]?.forEach { if (it != toolId && byId.containsKey(it)) out.add(it) }
        val g = ToolTaxonomy.groupOf(me)
        if (g.ids.size > 1) {
            g.ids.forEach { if (it != toolId && byId.containsKey(it)) out.add(it) }
        }
        return out.take(MAX_COMPANIONS).mapNotNull { byId[it] }
    }

    fun companionIds(toolId: String, pool: List<Tool>): List<String> =
        companionsOf(toolId, pool).map { it.id }
}
