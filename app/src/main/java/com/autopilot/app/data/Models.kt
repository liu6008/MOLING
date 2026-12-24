package com.autopilot.app.data

import com.google.gson.Gson
import org.json.JSONObject

data class ModelConfig(
    var id: String = "",
    var name: String = "",
    var baseUrl: String = "",
    var apiKey: String = "",
    var model: String = "",
    var temperature: Double = 0.7,
    var maxTokens: Int = 8192,
    var topP: Double = 1.0,
    var extraHeaders: String = "",
    var customPath: String = "",
    var tested: Boolean = false,
    var note: String = ""
)

data class PromptTemplate(
    var id: String = "",
    var name: String = "",
    var category: String = "通用",
    var content: String = "",
    var note: String = "",
    var builtin: Boolean = false
)

data class TaskStep(
    var id: String = "",
    var type: String = "",
    var name: String = "",
    var params: JSONObject = JSONObject(),
    var children: MutableList<TaskStep> = mutableListOf(),
    var elseChildren: MutableList<TaskStep> = mutableListOf()
) {
    fun toJsonString(): String = Gson().toJson(serialize())
    fun serialize(): Map<String, Any> = mapOf(
        "id" to id, "type" to type, "name" to name,
        "params" to params.toString(),
        "children" to children.map { it.serialize() },
        "elseChildren" to elseChildren.map { it.serialize() }
    )
    companion object {
        fun fromJsonObject(o: JSONObject): TaskStep {
            val s = TaskStep(
                id = o.optString("id", ""),
                type = o.optString("type", ""),
                name = o.optString("name", "")
            )
            val p = o.optJSONObject("params")
            s.params = p ?: JSONObject()
            val ch = o.optJSONArray("children")
            if (ch != null) for (i in 0 until ch.length()) s.children.add(fromJsonObject(ch.getJSONObject(i)))
            val ec = o.optJSONArray("elseChildren")
            if (ec != null) for (i in 0 until ec.length()) s.elseChildren.add(fromJsonObject(ec.getJSONObject(i)))
            return s
        }
        fun fromJsonString(json: String): TaskStep? = try {
            fromJsonObject(JSONObject(json))
        } catch (e: Exception) { null }
    }
}

data class TaskDef(
    var id: String = "",
    var name: String = "",
    var group: String = "默认",
    var description: String = "",
    var steps: MutableList<TaskStep> = mutableListOf(),
    var enabled: Boolean = true
)

data class ToolResult(
    var success: Boolean = false,
    var output: String = "",
    var error: String = "",
    var durationMs: Long = 0,
    var outVars: Map<String, String> = emptyMap()
) {
    companion object {
        fun ok(output: String, outVars: Map<String, String> = emptyMap()) =
            ToolResult(true, output, "", 0, outVars)
        fun fail(err: String) = ToolResult(false, "", err, 0)
    }
}

data class RunRecord(
    var id: String = "",
    var taskName: String = "",
    var time: Long = System.currentTimeMillis(),
    var success: Boolean = false,
    var log: String = "",
    var durationMs: Long = 0
)
