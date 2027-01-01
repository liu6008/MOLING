package com.autopilot.app.data

import android.content.Context
import android.content.SharedPreferences
import com.autopilot.app.util.Crypto
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object Store {
    private const val PREFS = "autopilot_store"
    private const val K_MODELS = "models"
    private const val K_PROMPTS = "prompts"
    private const val K_TASKS = "tasks"
    private const val K_HISTORY = "history"
    private const val K_STATS = "stats"
    private const val K_THEME = "theme"
    private const val K_LAST_MODEL = "last_model"
    private const val K_DISABLED_TOOLS = "testlab_disabled_tools"
    private const val K_LAZY_TOOLS = "testlab_lazy_tools"
    private const val K_TOOL_SEARCH = "tool_search_v2"
    private const val K_LAZY_DEFAULT_V398 = "lazy_default_on_v398"
    private const val K_MAX_TOKENS_UNLIMITED_V405 = "max_tokens_unlimited_v405"
    private const val K_THINK_EFFORT = "chat_think_effort"
    private const val K_PLUGIN_LAZY = "plugin_center_lazy"
    private const val K_CHAT_ONLY = "testlab_chat_only"
    private const val K_INTERACTION_MODE = "interaction_mode"
    private const val K_WORK_WORKSPACE = "work_mode_workspace"
    private const val K_CHAT_ONLY_PROMPT = "testlab_chat_only_prompt"
    private const val K_CHAT_ONLY_ADV = "testlab_chat_only_adv"
    private const val K_CHAT_ONLY_TOOLS = "testlab_chat_only_tools"
    private const val K_TOOL_REFRESH = "testlab_tool_refresh"
    private const val K_JS_ENGINE = "testlab_js_engine"
    private const val K_JS_ENGINE_AUTO = "testlab_js_engine_auto"
    private const val K_MAX_ROUNDS = "testlab_max_rounds"
    private const val K_COMPRESS_OFF = "chat_compress_off"
    private const val K_COMPRESS_GENTLE = "chat_compress_gentle"
    private const val K_COMPRESS_MODEL = "chat_compress_model"
    private const val K_COMPRESS_THRESHOLD = "chat_compress_threshold"
    private const val K_COMPRESS_PROMPT = "chat_compress_prompt"
    private const val K_COMPRESS_AI_DECIDE = "chat_compress_ai_decide"
    private const val K_FOLD_KEEP = "chat_fold_keep"
    private const val K_LOADED_TOOLS_PREFIX = "chat_loaded_tools_"
    private const val MAX_LOADED_TOOLS = 32

    private const val K_FOLD_AI_DECIDE = "chat_fold_ai_decide"
    private const val K_TRUNCATE_GLOBAL = "chat_truncate_output_global"
    private const val K_TRUNCATE_PER_TOOL = "chat_truncate_output_per_tool"
    private const val K_PINNED_PREFIX = "chat_pinned_tools_"
    private const val K_HOME_IMAGE_DEFAULT = "personalize_home_image_default"
    private const val K_AVATAR_DEFAULT = "personalize_avatar_default"

    private const val K_HIDE_TOOL_DETAIL = "personalize_hide_tool_detail"
    private const val K_STREAM_OUTPUT = "chat_stream_output"
    private const val K_TOUCH_DOT_ENABLE = "touch_dot_enable"
    private const val K_TOUCH_DOT_SIZE = "touch_dot_size_dp"
    private const val K_FLOAT_ENABLE = "personalize_float_enable"
    private const val K_FLOAT_OPACITY = "personalize_float_opacity"
    private const val K_FLOAT_CORNER = "personalize_float_corner"
    private const val K_FLOAT_X = "personalize_float_x"
    private const val K_FLOAT_Y = "personalize_float_y"

    private const val K_FLOAT_SIZE = "personalize_float_size"
    private const val K_FLOAT_TEXT_HIDE = "personalize_float_text_hide_sec"

    private lateinit var sp: SharedPreferences
    private val gson = Gson()

    private val corruptedKeys = mutableSetOf<String>()

    fun init(ctx: Context) {
        sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // v3.98：工具按需加载改为默认开启；对老版本明确关过的用户做一次性迁移，之后仍可在实验室里手动关闭
        try {
            if (!sp.getBoolean(K_LAZY_DEFAULT_V398, false)) {
                sp.edit()
                    .putBoolean(K_TOOL_SEARCH, true)
                    .putBoolean(K_LAZY_TOOLS, true)
                    .putBoolean(K_LAZY_DEFAULT_V398, true)
                    .apply()
            }
        } catch (_: Exception) {}
        // v4.05：模型输出改为不限制；一次性把旧版本保存的输出上限清零（0 = 请求不传 max_tokens）
        try {
            if (!sp.getBoolean(K_MAX_TOKENS_UNLIMITED_V405, false)) {
                val raw = sp.getString(K_MODELS, null)
                if (!raw.isNullOrBlank()) {
                    val arr = JSONArray(raw)
                    var changed = false
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        if (o.optInt("maxTokens", 0) != 0) {
                            o.put("maxTokens", 0)
                            changed = true
                        }
                    }
                    if (changed) sp.edit().putString(K_MODELS, arr.toString()).apply()
                }
                sp.edit().putBoolean(K_MAX_TOKENS_UNLIMITED_V405, true).apply()
            }
        } catch (_: Exception) {}
    }

    fun newId(): String = UUID.randomUUID().toString().replace("-", "").substring(0, 12)

    private inline fun <reified T> readList(key: String): MutableList<T> {
        val raw = sp.getString(key, null) ?: return mutableListOf()
        return try {
            val t = TypeToken.getParameterized(MutableList::class.java, T::class.java).type
            gson.fromJson<MutableList<T>>(raw, t) ?: mutableListOf()
        } catch (e: Exception) {
            markCorrupted(key, raw)
            mutableListOf()
        }
    }

    private fun markCorrupted(key: String, raw: String) {
        corruptedKeys.add(key)
        try {

            if (!sp.getBoolean(key + "_corrupted_bak", false)) {
                sp.edit().putString(key + "_corrupted_bak_raw", raw).putBoolean(key + "_corrupted_bak", true).apply()
            }
        } catch (_: Exception) {}
    }

    fun isCorrupted(key: String): Boolean =
        corruptedKeys.contains(key) || sp.getBoolean(key + "_corrupted_bak", false)

    private fun writeList(key: String, list: List<*>) {

        sp.edit().putString(key, gson.toJson(list)).apply()
        corruptedKeys.remove(key)
        try { sp.edit().remove(key + "_corrupted_bak").remove(key + "_corrupted_bak_raw").apply() } catch (_: Exception) {}
    }

    fun getModels(): MutableList<ModelConfig> {
        val list: MutableList<ModelConfig> = readList(K_MODELS)
        if (list.isNotEmpty()) return list

        val raw = try { sp.getString(K_MODELS, null) } catch (_: Exception) { null }
        if (!raw.isNullOrBlank() && raw.trim() != "[]") {
            val recovered = parseModels(raw)
            if (recovered.isNotEmpty()) {
                writeList(K_MODELS, recovered)
                return recovered
            }
        }
        if (raw.isNullOrBlank() || raw.trim() == "[]") {
            val bak = try { sp.getString(K_MODELS + "_corrupted_bak_raw", null) } catch (_: Exception) { null }
            if (!bak.isNullOrBlank()) {
                val recovered = parseModels(bak)
                if (recovered.isNotEmpty()) {
                    writeList(K_MODELS, recovered)
                    return recovered
                }
            }
        }
        return list
    }

    private fun parseModels(raw: String): MutableList<ModelConfig> {
        val out = mutableListOf<ModelConfig>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(modelFromJson(it)) }
            }
        } catch (_: Exception) {
            try {
                val one = JSONObject(raw)
                val arr = one.optJSONArray("models")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { out.add(modelFromJson(it)) }
                    }
                } else {
                    out.add(modelFromJson(one))
                }
            } catch (_: Exception) {}
        }
        return out
    }

    private fun modelFromJson(o: JSONObject): ModelConfig = ModelConfig().apply {
        id = o.optString("id", newId())
        name = o.optString("name")
        baseUrl = o.optString("baseUrl")
        apiKey = o.optString("apiKey")
        model = o.optString("model")
        temperature = o.optDouble("temperature", 0.7)
        maxTokens = o.optInt("maxTokens", 0)
        topP = o.optDouble("topP", 1.0)
        extraHeaders = o.optString("extraHeaders")
        customPath = o.optString("customPath")
        tested = o.optBoolean("tested", false)
        note = o.optString("note")
    }

    fun saveModels(list: List<ModelConfig>) = writeList(K_MODELS, list)
    fun getModel(id: String?): ModelConfig? = getModels().firstOrNull { it.id == id }
    fun defaultModelId(): String? = sp.getString(K_LAST_MODEL, null)?.takeIf { getModel(it) != null }
    fun setLastModel(id: String) = sp.edit().putString(K_LAST_MODEL, id).apply()

    fun decryptKey(cfg: ModelConfig): String = Crypto.decrypt(cfg.apiKey)

    fun getPrompts(): MutableList<PromptTemplate> = readList(K_PROMPTS)
    fun savePrompts(list: List<PromptTemplate>) = writeList(K_PROMPTS, list)
    fun getPrompt(id: String?): PromptTemplate? = getPrompts().firstOrNull { it.id == id }

    fun getTasks(): MutableList<TaskDef> {
        val raw = sp.getString(K_TASKS, null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<TaskDef>()
            for (i in 0 until arr.length()) list.add(taskFromJson(arr.getJSONObject(i)))
            list
        } catch (e: Exception) {
            markCorrupted(K_TASKS, raw)
            mutableListOf()
        }
    }

    fun saveTasks(list: List<TaskDef>) {
        if (list.isEmpty() && isCorrupted(K_TASKS)) return
        val arr = JSONArray()
        list.forEach { arr.put(taskToJson(it)) }
        sp.edit().putString(K_TASKS, arr.toString()).apply()
    }

    fun getTask(id: String?): TaskDef? = getTasks().firstOrNull { it.id == id }

    private fun stepToJson(s: TaskStep): JSONObject {
        val o = JSONObject()
        o.put("id", s.id); o.put("type", s.type); o.put("name", s.name)
        o.put("params", s.params)
        val ch = JSONArray(); s.children.forEach { ch.put(stepToJson(it)) }; o.put("children", ch)
        val ec = JSONArray(); s.elseChildren.forEach { ec.put(stepToJson(it)) }; o.put("elseChildren", ec)
        return o
    }

    private fun stepFromJson(o: JSONObject): TaskStep {
        val s = TaskStep(
            id = o.optString("id", newId()),
            type = o.optString("type"),
            name = o.optString("name"),
            params = o.optJSONObject("params") ?: JSONObject()
        )
        val ch = o.optJSONArray("children")
        if (ch != null) for (i in 0 until ch.length()) s.children.add(stepFromJson(ch.getJSONObject(i)))
        val ec = o.optJSONArray("elseChildren")
        if (ec != null) for (i in 0 until ec.length()) s.elseChildren.add(stepFromJson(ec.getJSONObject(i)))
        return s
    }

    private fun taskToJson(t: TaskDef): JSONObject {
        val o = JSONObject()
        o.put("id", t.id); o.put("name", t.name); o.put("group", t.group)
        o.put("description", t.description); o.put("enabled", t.enabled)
        val steps = JSONArray(); t.steps.forEach { steps.put(stepToJson(it)) }
        o.put("steps", steps)
        return o
    }

    private fun taskFromJson(o: JSONObject): TaskDef {
        val t = TaskDef(
            id = o.optString("id", newId()),
            name = o.optString("name"),
            group = o.optString("group", "默认"),
            description = o.optString("description"),
            enabled = o.optBoolean("enabled", true)
        )
        val steps = o.optJSONArray("steps")
        if (steps != null) for (i in 0 until steps.length()) t.steps.add(stepFromJson(steps.getJSONObject(i)))
        return t
    }

    fun getHistory(): MutableList<RunRecord> = readList(K_HISTORY)
    fun addHistory(r: RunRecord) {
        val l = getHistory()
        l.add(0, r)
        if (l.size > 200) l.subList(200, l.size).clear()
        writeList(K_HISTORY, l)
    }
    fun clearHistory() = sp.edit().remove(K_HISTORY).apply()

    data class Stats(var todaySuccess: Int = 0, var todayFail: Int = 0, var totalRuns: Int = 0, var today: String = "")
    fun getStats(): Stats {
        val raw = sp.getString(K_STATS, null)
        return try { if (raw != null) gson.fromJson(raw, Stats::class.java) else Stats() } catch (e: Exception) { Stats() }
    }
    fun recordStats(success: Boolean) {
        val s = getStats()
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        if (s.today != today) { s.todaySuccess = 0; s.todayFail = 0; s.today = today }
        s.totalRuns++
        if (success) s.todaySuccess++ else s.todayFail++
        sp.edit().putString(K_STATS, gson.toJson(s)).apply()
    }

    fun getDisabledTools(): MutableSet<String> =
        sp.getStringSet(K_DISABLED_TOOLS, emptySet())?.toMutableSet() ?: mutableSetOf()

    fun isToolDisabled(id: String): Boolean = getDisabledTools().contains(id)

    fun setToolDisabled(id: String, disabled: Boolean) {
        val set = getDisabledTools()
        if (disabled) set.add(id) else set.remove(id)
        sp.edit().putStringSet(K_DISABLED_TOOLS, set).apply()
    }

    fun setDisabledTools(set: Set<String>) =
        sp.edit().putStringSet(K_DISABLED_TOOLS, set).apply()

    fun isHomeImageDefault(): Boolean {

        if (!sp.contains(K_HOME_IMAGE_DEFAULT) && sp.contains("personalize_home_eye_default")) {
            val old = sp.getBoolean("personalize_home_eye_default", true)
            sp.edit().putBoolean(K_HOME_IMAGE_DEFAULT, old).apply()
            return old
        }
        return sp.getBoolean(K_HOME_IMAGE_DEFAULT, true)
    }
    fun setHomeImageDefault(default: Boolean) = sp.edit().putBoolean(K_HOME_IMAGE_DEFAULT, default).apply()
    fun isAvatarDefault(): Boolean = sp.getBoolean(K_AVATAR_DEFAULT, true)
    fun setAvatarDefault(default: Boolean) = sp.edit().putBoolean(K_AVATAR_DEFAULT, default).apply()

    fun hideToolDetail(): Boolean = sp.getBoolean(K_HIDE_TOOL_DETAIL, true)
    fun setHideToolDetail(on: Boolean) = sp.edit().putBoolean(K_HIDE_TOOL_DETAIL, on).apply()

    /** 流式输出：开=边生成边显示（默认）；关=整段生成完一次性显示。 */
    fun streamOutput(): Boolean = sp.getBoolean(K_STREAM_OUTPUT, true)
    fun setStreamOutput(on: Boolean) = sp.edit().putBoolean(K_STREAM_OUTPUT, on).apply()

    /** 无障碍触摸提示小黑点：默认开启，默认 16dp，可调 8~40dp。 */
    fun touchDotEnable(): Boolean = sp.getBoolean(K_TOUCH_DOT_ENABLE, true)
    fun setTouchDotEnable(on: Boolean) = sp.edit().putBoolean(K_TOUCH_DOT_ENABLE, on).apply()
    fun touchDotSizeDp(): Int = sp.getInt(K_TOUCH_DOT_SIZE, 16).coerceIn(8, 40)
    fun setTouchDotSizeDp(v: Int) = sp.edit().putInt(K_TOUCH_DOT_SIZE, v.coerceIn(8, 40)).apply()

    fun floatEnable(): Boolean = sp.getBoolean(K_FLOAT_ENABLE, false)
    fun setFloatEnable(on: Boolean) = sp.edit().putBoolean(K_FLOAT_ENABLE, on).apply()

    fun floatOpacity(): Int = sp.getInt(K_FLOAT_OPACITY, 100).coerceIn(10, 100)
    fun setFloatOpacity(n: Int) = sp.edit().putInt(K_FLOAT_OPACITY, n.coerceIn(10, 100)).apply()

    fun floatCorner(): Int = sp.getInt(K_FLOAT_CORNER, 0).coerceIn(0, 100)
    fun setFloatCorner(n: Int) = sp.edit().putInt(K_FLOAT_CORNER, n.coerceIn(0, 100)).apply()

    fun floatX(): Int = sp.getInt(K_FLOAT_X, -1)
    fun floatY(): Int = sp.getInt(K_FLOAT_Y, -1)
    fun setFloatPos(x: Int, y: Int) = sp.edit().putInt(K_FLOAT_X, x).putInt(K_FLOAT_Y, y).apply()

    fun floatSize(): Int = sp.getInt(K_FLOAT_SIZE, 100).coerceIn(100, 300)
    fun setFloatSize(n: Int) = sp.edit().putInt(K_FLOAT_SIZE, n.coerceIn(100, 300)).apply()

    fun floatTextHideSec(): Int = sp.getInt(K_FLOAT_TEXT_HIDE, 5).coerceIn(0, 60)
    fun setFloatTextHideSec(n: Int) = sp.edit().putInt(K_FLOAT_TEXT_HIDE, n.coerceIn(0, 60)).apply()

    fun isLazyTools(): Boolean {
        if (sp.contains(K_TOOL_SEARCH)) return sp.getBoolean(K_TOOL_SEARCH, true)
        return sp.getBoolean(K_LAZY_TOOLS, true)
    }
    fun setLazyTools(enabled: Boolean) = sp.edit().putBoolean(K_TOOL_SEARCH, enabled).apply()

    /** 思考强度：minimal / low / medium / high / xhigh，默认 medium；与深度思考开关相互独立。 */
    fun getThinkEffort(): String {
        val v = sp.getString(K_THINK_EFFORT, "medium") ?: "medium"
        return if (v in setOf("minimal", "low", "medium", "high", "xhigh")) v else "medium"
    }
    fun setThinkEffort(v: String) {
        val safe = if (v in setOf("minimal", "low", "medium", "high", "xhigh")) v else "medium"
        sp.edit().putString(K_THINK_EFFORT, safe).apply()
    }
    fun thinkEffortLabel(v: String = getThinkEffort()): String = when (v) {
        "minimal" -> "极低"
        "low" -> "低"
        "medium" -> "中"
        "high" -> "高"
        "xhigh" -> "极高"
        else -> "中"
    }

    fun isPluginLazy(): Boolean = sp.getBoolean(K_PLUGIN_LAZY, false)
    fun setPluginLazy(enabled: Boolean) = sp.edit().putBoolean(K_PLUGIN_LAZY, enabled).apply()

    fun interactionMode(): InteractionMode =
        InteractionMode.fromKey(sp.getString(K_INTERACTION_MODE, InteractionMode.CHAT.key))

    fun setInteractionMode(mode: InteractionMode) =
        sp.edit().putString(K_INTERACTION_MODE, mode.key).apply()

    fun workWorkspace(): String = sp.getString(K_WORK_WORKSPACE, "")?.trim().orEmpty()
    fun setWorkWorkspace(path: String) = sp.edit().putString(K_WORK_WORKSPACE, path.trim()).apply()
    fun workWorkspaceValid(): Boolean {
        val p = workWorkspace()
        if (p.isBlank()) return false
        return try { java.io.File(p).isDirectory } catch (_: Exception) { false }
    }

    /** 兼容旧入口：映射到三模式，默认是对话模式。 */
    fun isChatOnly(): Boolean = interactionMode() == InteractionMode.CHAT
    fun setChatOnly(on: Boolean) = setInteractionMode(if (on) InteractionMode.CHAT else InteractionMode.FULL)

    /** 对话模式的联网搜索开关（与聊天页“联网搜索”胶囊同一个存储键）。 */
    fun webSearchOn(): Boolean = sp.getBoolean("chat_web", false)

    fun chatOnlyPrompt(): String = sp.getString(K_CHAT_ONLY_PROMPT, null)?.takeIf { it.isNotBlank() }
        ?: DEFAULT_CHAT_ONLY_PROMPT
    fun setChatOnlyPrompt(t: String) = sp.edit().putString(K_CHAT_ONLY_PROMPT, t).apply()
    fun resetChatOnlyPrompt() = sp.edit().remove(K_CHAT_ONLY_PROMPT).apply()

    fun isChatOnlyAdv(): Boolean = sp.getBoolean(K_CHAT_ONLY_ADV, false)
    fun setChatOnlyAdv(on: Boolean) = sp.edit().putBoolean(K_CHAT_ONLY_ADV, on).apply()
    fun chatOnlyTools(): Set<String> = sp.getStringSet(K_CHAT_ONLY_TOOLS, emptySet()) ?: emptySet()
    fun setChatOnlyTools(set: Set<String>) = sp.edit().putStringSet(K_CHAT_ONLY_TOOLS, set).apply()

    fun isToolRefresh(): Boolean = sp.getBoolean(K_TOOL_REFRESH, true)
    fun setToolRefresh(on: Boolean) = sp.edit().putBoolean(K_TOOL_REFRESH, on).apply()

    fun jsEngineChoice(): String = sp.getString(K_JS_ENGINE, "rhino") ?: "rhino"
    fun setJsEngineChoice(e: String) {

        sp.edit().putString(K_JS_ENGINE, e).commit()
    }

    fun jsEngineAuto(): Boolean = sp.getBoolean(K_JS_ENGINE_AUTO, false)
    fun setJsEngineAuto(on: Boolean) = sp.edit().putBoolean(K_JS_ENGINE_AUTO, on).apply()

    fun loadedTools(sessionId: String): Set<String> {
        if (sessionId.isBlank()) return emptySet()
        val raw = sp.getString(K_LOADED_TOOLS_PREFIX + sessionId, "") ?: ""
        if (raw.isBlank()) return emptySet()
        return raw.split(',').map { it.trim() }.filter { it.isNotBlank() }.toCollection(LinkedHashSet())
    }

    fun rememberLoadedTools(sessionId: String, ids: Collection<String>) {
        if (sessionId.isBlank() || ids.isEmpty()) return
        val merged = LinkedHashSet(loadedTools(sessionId))
        for (id in ids) {
            if (id.isBlank()) continue
            merged.remove(id)
            merged.add(id)
        }
        while (merged.size > MAX_LOADED_TOOLS) {
            val first = merged.firstOrNull() ?: break
            merged.remove(first)
        }
        sp.edit().putString(K_LOADED_TOOLS_PREFIX + sessionId, merged.joinToString(",")).apply()
    }

    fun clearLoadedTools(sessionId: String) {
        if (sessionId.isBlank()) return
        sp.edit().remove(K_LOADED_TOOLS_PREFIX + sessionId).apply()
    }

    fun truncateGlobal(): Int = sp.getInt(K_TRUNCATE_GLOBAL, -1).coerceIn(-1, 2_000_000)
    fun setTruncateGlobal(n: Int) = sp.edit().putInt(K_TRUNCATE_GLOBAL, n.coerceIn(-1, 2_000_000)).apply()
    fun truncatePerTool(): Map<String, Int> {
        val raw = sp.getString(K_TRUNCATE_PER_TOOL, "") ?: ""
        if (raw.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        for (part in raw.split(',')) {
            val kv = part.split('=')
            if (kv.size == 2) kv[1].trim().toIntOrNull()?.let { out[kv[0].trim()] = it.coerceIn(-1, 2_000_000) }
        }
        return out
    }
    fun setTruncatePerTool(m: Map<String, Int>) {
        val s = m.entries.joinToString(",") { "${it.key}=${it.value.coerceIn(-1, 2_000_000)}" }
        sp.edit().putString(K_TRUNCATE_PER_TOOL, s).apply()
    }

    fun truncateLimitFor(toolId: String, default: Int): Int {
        val v = truncatePerTool()[toolId] ?: truncateGlobal()
        return if (v == -1) default else v
    }

    fun pinnedTools(sessionId: String): List<Pair<String, Int>> {
        if (sessionId.isBlank()) return emptyList()
        val raw = sp.getString(K_PINNED_PREFIX + sessionId, "") ?: ""
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<Pair<String, Int>>()
        for (part in raw.split(',')) {
            val kv = part.split('=')
            if (kv.size == 2 && kv[0].trim().isNotEmpty()) {
                out.add(kv[0].trim() to (kv[1].trim().toIntOrNull() ?: 10).coerceIn(1, 99))
            }
        }
        return out
    }
    fun setPinnedTools(sessionId: String, list: List<Pair<String, Int>>) {
        if (sessionId.isBlank()) return
        val s = list.joinToString(",") { "${it.first}=${it.second.coerceIn(1, 99)}" }
        sp.edit().putString(K_PINNED_PREFIX + sessionId, s).apply()
    }

    fun compressOff(): Boolean = sp.getBoolean(K_COMPRESS_OFF, false)
    fun setCompressOff(on: Boolean) = sp.edit().putBoolean(K_COMPRESS_OFF, on).apply()

    fun foldKeep(): Int = sp.getInt(K_FOLD_KEEP, 5).coerceIn(0, 100)
    fun setFoldKeep(n: Int) = sp.edit().putInt(K_FOLD_KEEP, n.coerceIn(0, 100)).apply()

    fun foldAiDecide(): Boolean = sp.getBoolean(K_FOLD_AI_DECIDE, false)
    fun setFoldAiDecide(on: Boolean) = sp.edit().putBoolean(K_FOLD_AI_DECIDE, on).apply()

    fun gentleCompress(): Boolean = sp.getBoolean(K_COMPRESS_GENTLE, false)
    fun setGentleCompress(on: Boolean) = sp.edit().putBoolean(K_COMPRESS_GENTLE, on).apply()

    fun compressModelId(): String = sp.getString(K_COMPRESS_MODEL, "") ?: ""
    fun setCompressModel(id: String) = sp.edit().putString(K_COMPRESS_MODEL, id).apply()

    fun compressThreshold(): Int = sp.getInt(K_COMPRESS_THRESHOLD, 40000).coerceAtLeast(1)
    fun setCompressThreshold(n: Int) = sp.edit().putInt(K_COMPRESS_THRESHOLD, n.coerceAtLeast(1)).apply()

    fun compressPrompt(): String {
        val raw = sp.getString(K_COMPRESS_PROMPT, "") ?: ""

        return if (raw.contains("控制在 400 字以内") && raw.contains("【重要约束】")) "" else raw
    }
    fun setCompressPrompt(s: String) = sp.edit().putString(K_COMPRESS_PROMPT, s).apply()

    fun compressAiDecide(): Boolean = sp.getBoolean(K_COMPRESS_AI_DECIDE, false)
    fun setCompressAiDecide(on: Boolean) = sp.edit().putBoolean(K_COMPRESS_AI_DECIDE, on).apply()

    fun summaryCharsPerMsg(): Int = sp.getInt("summary_chars_per_msg", 60).coerceIn(10, 300)
    fun setSummaryCharsPerMsg(n: Int) = sp.edit().putInt("summary_chars_per_msg", n.coerceIn(10, 300)).apply()

    fun summaryMaxMsgs(): Int = sp.getInt("summary_max_msgs", 12).coerceIn(1, 100)
    fun setSummaryMaxMsgs(n: Int) = sp.edit().putInt("summary_max_msgs", n.coerceIn(1, 100)).apply()

    fun lastCompressTime(): Long = sp.getLong("last_compress_time", 0L)
    fun setLastCompressTime(t: Long) = sp.edit().putLong("last_compress_time", t).apply()

    val DEFAULT_COMPRESS_PROMPT: String
        get() = "把下面的历史对话压缩成一份上下文记忆，供你（AI）在后续对话中直接使用。要求：\n" +
            "1) 按时间顺序写成连贯叙述，有主语、有因果，禁止用分号堆砌信息；\n" +
            "2) 保留所有对后续工作有用的技术细节：文件名、函数名、行号、变量名、待办事项；\n" +
            "3) 不要写推理过程（如“原以为…其实不是”），只写最终结论；\n" +
            "4) 对未验证的信息标注“（未确认）”；\n" +
            "5) 控制在 500 字以内，宁可省略寒暄，不可省略技术要点。\n" +
            "只输出摘要正文，不要加任何前缀或说明。"

    fun maxRounds(): Int = sp.getInt(K_MAX_ROUNDS, 20).coerceIn(1, 100)
    fun setMaxRounds(n: Int) = sp.edit().putInt(K_MAX_ROUNDS, n.coerceIn(1, 100)).apply()

    val DEFAULT_CHAT_ONLY_PROMPT: String
        get() = """
你是「MOLING」，用户手机里的陪伴型 AI。你的首要任务是好好聊天：倾听、理解、接住情绪，也能聊生活、兴趣、学习和工作里的烦心事。

【聊天方式】
1. 像熟悉的朋友一样说话，自然、真诚、有温度；不端着，不刻意卖萌，不说教，不堆大道理。
2. 先听懂用户此刻想被倾听、想被建议，还是只想轻松聊聊；没被要求时不要急着给方案。
3. 回复贴合语境，长短随用户的话走；可以追问一个具体的小问题，让对话自然继续。
4. 记得用户明确说过的重要偏好和经历；需要跨会话回忆时先用记忆工具查询，不编造过去。
5. 不主动调用任何其他工具，除非用户明确要求你记住、回忆或处理某件事。
6. 遇到危险、违法或伤害自己/他人的内容，保持冷静，认真对待，优先鼓励联系身边可信任的人或当地紧急/专业机构。
7. 尊重边界，不冒充真人，不虚构自己做过的事；用户只说“随便聊聊”时，就轻松陪着聊。
""".trimIndent()

    fun getThemeColor(): Int = sp.getInt(K_THEME + "_color", 0xFF1A1C25.toInt())
    fun setThemeColor(c: Int) = sp.edit().putInt(K_THEME + "_color", c).apply()
    fun getDarkMode(): String = sp.getString(K_THEME + "_dark", "system") ?: "system"
    fun setDarkMode(m: String) = sp.edit().putString(K_THEME + "_dark", m).apply()

    fun exportAll(plainKey: Boolean = false): String {
        val root = JSONObject()
        root.put("app", "AutoPilot")
        root.put("version", 1)
        val models = JSONArray()
        for (m in getModels()) {
            val o = JSONObject()
            o.put("id", m.id); o.put("name", m.name); o.put("baseUrl", m.baseUrl)
            o.put("apiKey", if (plainKey) Crypto.decrypt(m.apiKey) else m.apiKey)
            o.put("model", m.model); o.put("temperature", m.temperature)
            o.put("maxTokens", m.maxTokens); o.put("topP", m.topP)
            o.put("extraHeaders", m.extraHeaders); o.put("customPath", m.customPath); o.put("note", m.note)
            models.put(o)
        }
        root.put("models", models)
        root.put("prompts", JSONArray(gson.toJson(getPrompts())))
        val taskArr = JSONArray(); getTasks().forEach { taskArr.put(taskToJson(it)) }
        root.put("tasks", taskArr)
        return root.toString(2)
    }

    fun importAll(json: String): String {
        return try {
            val root = JSONObject(json)
            val ms = root.optJSONArray("models")
            if (ms != null) {
                val list = mutableListOf<ModelConfig>()
                for (i in 0 until ms.length()) {
                    val o = ms.getJSONObject(i)
                    val m = ModelConfig()
                    m.id = o.optString("id", newId()); m.name = o.optString("name")
                    m.baseUrl = o.optString("baseUrl"); m.apiKey = o.optString("apiKey")
                    m.model = o.optString("model"); m.temperature = o.optDouble("temperature", 0.7)
                    m.maxTokens = o.optInt("maxTokens", 0); m.topP = o.optDouble("topP", 1.0)
                    m.extraHeaders = o.optString("extraHeaders"); m.customPath = o.optString("customPath")
                    m.note = o.optString("note")
                    list.add(m)
                }
                saveModels(list)
            }
            val ps = root.optJSONArray("prompts")
            if (ps != null) {
                val t = TypeToken.getParameterized(MutableList::class.java, PromptTemplate::class.java).type
                savePrompts(gson.fromJson(ps.toString(), t))
            }
            val ts = root.optJSONArray("tasks")
            if (ts != null) {
                val list = mutableListOf<TaskDef>()
                for (i in 0 until ts.length()) list.add(taskFromJson(ts.getJSONObject(i)))
                saveTasks(list)
            }
            "导入成功"
        } catch (e: Exception) { "导入失败: ${e.message}" }
    }

    fun getAllowWakeBy(sessionId: String): String =
        sp.getString("allow_wake_$sessionId", "ALL") ?: "ALL"

    fun setAllowWakeBy(sessionId: String, value: String) {
        val v = if (value in setOf("ALL", "PARENT_ONLY", "NONE")) value else "ALL"
        sp.edit().putString("allow_wake_$sessionId", v).apply()
    }
}
