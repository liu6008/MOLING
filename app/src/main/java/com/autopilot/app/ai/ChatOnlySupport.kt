package com.autopilot.app.ai

import com.autopilot.app.data.Store
import com.autopilot.app.tools.ParamType
import com.autopilot.app.tools.Tool
import com.autopilot.app.tools.ToolRegistry
import org.json.JSONArray
import org.json.JSONObject

object ChatOnlySupport {

    val memoryToolIds = setOf("memory.save", "memory.read", "memory.delete", "memory.temp", "memory.search_chats")

    val alwaysToolIds = setOf("sys.list_available_tools", "sys.compress_history")

    fun allowedIds(): Set<String> = ToolPolicy.allowedIds(com.autopilot.app.data.InteractionMode.CHAT)

    fun allowedTools(): List<Tool> = allowedIds().mapNotNull { ToolRegistry.get(it) }

    fun prompt(historySummary: String = ""): String {
        val sb = StringBuilder(Store.chatOnlyPrompt())
        val tools = allowedTools()
        if (tools.isNotEmpty()) {
            val lines = tools.map {
                "${PromptManager.encodeToolId(it.id)}（${com.autopilot.app.core.AppRuntimeStatus.decorateToolName(it.id, it.name)}）：${
                    com.autopilot.app.core.AppRuntimeStatus.decorateToolDesc(it.id, it.desc)
                }"
            }
            sb.append("\n\n【你可用的工具】\n").append(lines.joinToString("\n"))
            sb.append("\n（只在用户明确要求时才使用工具，否则保持纯粹聊天。）")
            if (Store.webSearchOn()) {
                sb.append("\n当前已开启联网搜索：可以调用 web__search 搜索网页、net__get/web__fetch 读取网页内容。")
            }
        }
        if (historySummary.isNotBlank()) sb.append("\n\n").append(historySummary)
        return sb.toString()
    }

    fun toolsJson(): JSONArray {
        val arr = JSONArray()
        for (t in allowedTools()) {
            val fn = JSONObject()
            fn.put("name", PromptManager.encodeToolId(t.id))
            fn.put("description", com.autopilot.app.core.AppRuntimeStatus.decorateToolDesc(t.id, t.desc))
            val props = JSONObject()
            val required = JSONArray()
            for (p in t.params) {
                val prop = JSONObject()
                prop.put("type", when (p.type) {
                    ParamType.NUMBER -> "number"
                    ParamType.BOOLEAN -> "boolean"
                    else -> "string"
                })
                prop.put("description", p.label + if (p.placeholder.isNotEmpty()) "（${p.placeholder}）" else "")
                props.put(p.key, prop)
                if (p.required) required.put(p.key)
            }
            val params = JSONObject()
            params.put("type", "object")
            params.put("properties", props)
            if (required.length() > 0) params.put("required", required)
            fn.put("parameters", params)
            val tool = JSONObject()
            tool.put("type", "function")
            tool.put("function", fn)
            arr.put(tool)
        }
        return arr
    }
}
