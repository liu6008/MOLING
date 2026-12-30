package com.autopilot.app.tools

import android.content.Context
import android.graphics.Bitmap
import com.autopilot.app.ai.LlmClient
import com.autopilot.app.core.AutomationService
import com.autopilot.app.core.ShizukuManager
import com.autopilot.app.core.ShellResult
import com.autopilot.app.data.ModelConfig
import com.autopilot.app.data.Store
import com.autopilot.app.data.ToolResult
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ToolParam(
    val key: String,
    val label: String,
    val type: ParamType = ParamType.TEXT,
    val placeholder: String = "",
    val required: Boolean = false,
    val options: List<String> = emptyList(),
    val isVar: Boolean = true
)
enum class ParamType { TEXT, NUMBER, BOOLEAN, TEXTAREA, SELECT, FILE }

class ToolContext(
    val app: Context,
    val vars: MutableMap<String, String>,
    val log: (String) -> Unit,
    val modelId: String? = null,

    val agentId: String? = null,
    val sessionId: String? = null,
    val depth: Int = 0
) {

    fun substitute(text: String): String {
        if (text.isBlank()) return text
        var s = text
        s = Regex("\\{\\{([A-Za-z0-9_.]+)\\}\\}").replace(s) { m ->
            vars[m.groupValues[1]] ?: m.value
        }
        s = Regex("\\$\\{([A-Za-z0-9_.]+)\\}").replace(s) { m ->
            vars[m.groupValues[1]] ?: m.value
        }
        s = Regex("\\$([A-Za-z_][A-Za-z0-9_]*)").replace(s) { m ->
            vars[m.groupValues[1]] ?: m.value
        }
        return s
    }

    fun setVar(k: String, v: String) { vars[k.trim()] = v }

    fun getModel(): ModelConfig? {
        if (modelId != null) Store.getModel(modelId)?.let { return it }
        Store.defaultModelId()?.let { return Store.getModel(it) }
        return Store.getModels().firstOrNull()
    }

    suspend fun llm(messages: List<LlmClient.Msg>): String {
        val cfg = getModel() ?: throw RuntimeException("未配置任何 AI 模型，请先在“模型”页添加")
        return LlmClient.chat(cfg, messages)
    }

    fun accessibility() = AutomationService

    fun shell(cmd: String, timeout: Long? = null): ShellResult {

        return ShizukuManager.exec(cmd, timeout)
    }

    fun takeScreenshot(dir: File): String? {
        val saveDir = File(app.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        val file = File(saveDir, "shot_${System.currentTimeMillis()}.png")

        try {
            val r = ShizukuManager.exec("screencap -p ${file.absolutePath}", 20)
            if (r.ok && file.exists() && file.length() > 0) return file.absolutePath
        } catch (_: Exception) {}

        return try {
            val bmp = AutomationService.takeScreenshotBitmap() ?: return null
            java.io.FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            if (file.exists() && file.length() > 0) file.absolutePath else null
        } catch (_: Exception) { null }
    }

    fun nowStamp(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
}

interface Tool {
    val id: String
    val name: String
    val category: String
    val desc: String
    val params: List<ToolParam>
    suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult
}

object ToolRegistry {
    private val tools = mutableListOf<Tool>()

    fun register(t: Tool) { tools.add(t) }
    fun all(): List<Tool> = tools.sortedBy { it.category }
    fun get(id: String): Tool? = tools.firstOrNull { it.id == id }
    fun categories(): List<String> = tools.map { it.category }.distinct()

    private val pluginToolOwners = HashMap<String, String>()

    fun registerPluginTools(pluginId: String, list: List<Tool>): String? {
        unregisterPluginTools(pluginId)
        for (t in list) {
            val id = t.id.trim()
            if (!id.matches(Regex("[a-z][a-z0-9_.]*")))
                return "插件「$pluginId」工具 id 非法：$id（仅允许小写字母/数字/点/下划线）"
            val existing = tools.firstOrNull { it.id == id }
            if (existing != null)
                return "插件「$pluginId」工具 id 与已有工具冲突：$id（${existing.name}），请在插件里改名后重试"
            val keys = HashSet<String>()
            for (pr in t.params) {
                if (pr.key.isBlank()) return "插件工具 $id 存在空参数 key"
                if (!keys.add(pr.key)) return "插件工具 $id 参数重复：${pr.key}"
            }
        }
        for (t in list) { tools.add(t); pluginToolOwners[t.id] = pluginId }
        return null
    }

    fun unregisterPluginTools(pluginId: String) {
        val ids = pluginToolOwners.filterValues { it == pluginId }.keys.toList()
        tools.removeAll { it.id in ids }
        ids.forEach { pluginToolOwners.remove(it) }
    }

    fun isPluginTool(id: String): Boolean = pluginToolOwners.containsKey(id)

    fun pluginToolIds(pluginId: String): List<String> =
        pluginToolOwners.filterValues { it == pluginId }.keys.toList()

    fun verify() {
        val seen = HashMap<String, String>()
        for (t in tools) {
            val id = t.id.trim()
            require(id.isNotEmpty()) { "工具注册表异常：存在空 id（name=${t.name}）" }
            require(id.matches(Regex("[a-z][a-z0-9_.]*"))) { "工具 id 非法: $id（仅允许小写字母/数字/点/下划线）" }
            val prev = seen.put(id, t.name)
            require(prev == null) { "工具 id 重复: $id（${prev} 与 ${t.name}）" }
            val keys = HashSet<String>()
            for (pr in t.params) {
                require(pr.key.isNotBlank()) { "工具 $id 存在空参数 key" }
                require(keys.add(pr.key)) { "工具 $id 参数重复: ${pr.key}" }
            }
        }
    }

    fun init() {
        if (tools.isNotEmpty()) return
        TextTools.registerAll()
        SystemTools.registerAll()
        InfoTools.registerAll()
        NetworkTools.registerAll()
        FileTools.registerAll()
        LogicTools.registerAll()
        JsTools.register()
        MemoryTools.registerAll()
        AiTools.registerAll()
        EngineTools.registerOnce()
        ContextTools.registerAll()
        TtsTools.registerAll()
        PaidSearchTool.register()
        DiaryTools.registerAll()
        DeviceTools.registerAll()
        PermissionFeatures.registerAll()
        TermuxTools.registerAll()
        ManagerTools.registerAll()
        OcrTool.register()
        UiTools.registerAll()
        AgentTools.registerAll()
        GroupTools.registerAll()

        com.autopilot.app.enhance.EnhanceTools.registerAll()
        P0Tools.registerAll()
        P1Tools.registerAll()
        P2Tools.registerAll()
        P3Tools.registerAll()
    }
}

fun JSONObject.optStr(key: String, def: String = ""): String =
    if (has(key) && !isNull(key)) optString(key, def) else def
