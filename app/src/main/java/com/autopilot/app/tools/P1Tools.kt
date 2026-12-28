package com.autopilot.app.tools

import android.content.Context
import com.autopilot.app.agent.AgentRuntime
import com.autopilot.app.core.FilePresenter
import com.autopilot.app.core.UserAskBridge
import com.autopilot.app.core.UserAskResult
import com.autopilot.app.data.AgentRepo
import com.autopilot.app.data.AgentStatus
import com.autopilot.app.data.ChatStore
import com.autopilot.app.data.Store
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * P1 工具：agent.fork / agent.wait / agent.models / goal.create,get,update /
 * file.present / user.ask
 * （termux.job_list / job_output / job_kill 在 TermuxTools 中注册）
 */
object P1Tools {

    private const val PREFS = "autopilot_store"
    private const val KEY_GOALS = "agent_goals"
    private const val TERMINAL_STATUS = "DONE,FAILED,STOPPED,PAUSED"

    fun registerAll() {
        registerAgentFork()
        registerAgentWait()
        registerAgentModels()
        registerGoalCreate()
        registerGoalGet()
        registerGoalUpdate()
        registerFilePresent()
        registerUserAsk()
    }

    private fun optBool(p: JSONObject, key: String, def: Boolean): Boolean {
        if (!p.has(key) || p.isNull(key)) return def
        return when (val v = p.opt(key)) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            else -> when (v?.toString()?.trim()?.lowercase()) {
                "true", "1", "yes", "y", "on" -> true
                "false", "0", "no", "n", "off" -> false
                else -> def
            }
        }
    }

    private fun optInt(p: JSONObject, key: String): Int? {
        if (!p.has(key) || p.isNull(key)) return null
        val raw = p.opt(key)?.toString()?.trim() ?: return null
        return raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt()
    }

    private fun resolveAgent(ctx: ToolContext, target: String) : com.autopilot.app.data.AgentRecord? {
        val t = target.trim()
        if (t.isEmpty()) return null
        return AgentRepo.findById(ctx.app, t)
            ?: AgentRepo.findByName(ctx.app, t)
            ?: AgentRepo.findBySession(ctx.app, t)
    }

    // ---------------- agent.fork ----------------

    private fun registerAgentFork() {
        ToolRegistry.register(object : Tool {
            override val id = "agent.fork"
            override val name = "创建继承上下文的子代理"
            override val category = "智能体"
            override val desc = "创建一个继承当前对话上下文的子代理并执行任务。与 agent.create 的区别：会显式复制最近最多 20 条用户/助手消息作为上下文；最多两层，子代理不能再 fork。"
            override val params = listOf(
                ToolParam("task", "子代理任务", ParamType.TEXTAREA, "要子代理做什么，越具体越好", required = true),
                ToolParam("name", "名称", ParamType.TEXT, "不填自动编号", required = false),
                ToolParam("model", "模型 id", ParamType.TEXT, "不填继承父级/默认模型", required = false),
                ToolParam("max_rounds", "最大回合", ParamType.NUMBER, "1~50，默认 10", required = false),
                ToolParam("tools", "工具白名单", ParamType.TEXTAREA, "逗号分隔，留空=除 agent.* 外全部", required = false),
                ToolParam("inherit_context", "继承当前上下文", ParamType.BOOLEAN, "默认 true", required = false),
                ToolParam("run_now", "立即运行", ParamType.BOOLEAN, "默认 true；false 则只创建不启动", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    AgentRuntime.init(ctx.app)
                    val task = p.optStr("task").trim()
                    if (task.isEmpty()) return ToolResult.fail("task 不能为空")
                    val parent = ctx.agentId?.let { AgentRepo.findById(ctx.app, it) }
                    if (ctx.agentId != null && parent == null) {
                        return ToolResult.fail("E_PARENT_NOT_FOUND: 找不到当前父智能体")
                    }
                    if (parent != null && parent.depth >= 1) {
                        return ToolResult.fail("E_NO_NESTED_SPAWN: 子代理不能再创建子代理（系统最多两层）")
                    }
                    val maxRounds = optInt(p, "max_rounds") ?: 10
                    val tools = p.optStr("tools").split(",", "，").map { it.trim() }.filter { it.isNotBlank() }
                    val a = AgentRuntime.createAgent(
                        ctx.app,
                        p.optStr("name").trim().ifBlank { null },
                        p.optStr("model").trim().ifBlank { null },
                        task,
                        maxRounds,
                        tools.takeIf { it.isNotEmpty() },
                        parent,
                        runNow = false,
                        ownerSessionId = ctx.sessionId ?: ChatStore.activeId(ctx.app)
                    )

                    var inherited = 0
                    if (optBool(p, "inherit_context", true)) {
                        val srcSid = ctx.sessionId?.takeIf { it.isNotBlank() } ?: ChatStore.activeId(ctx.app)
                        val src = if (srcSid.isNotBlank()) ChatStore.load(ctx.app, srcSid) else null
                        if (src != null && src.messages.isNotEmpty()) {
                            val conv = ChatStore.load(ctx.app, a.sessionId)
                                ?: ChatStore.Conversation(a.sessionId, a.name, System.currentTimeMillis(), mutableListOf())
                            if (conv.messages.isEmpty()) {
                                conv.messages.add(ChatStore.Msg("assistant", "【继承自会话「${src.title}」的上下文】"))
                                val tail = src.messages
                                    .filter { (it.role == "user" || it.role == "assistant") && !it.content.startsWith("[调用工具]") }
                                    .takeLast(20)
                                for (m in tail) {
                                    conv.messages.add(ChatStore.Msg(m.role, m.content.take(6000)))
                                    inherited++
                                }
                                ChatStore.save(ctx.app, conv)
                            }
                        }
                    }

                    val runNow = optBool(p, "run_now", true)
                    if (runNow) {
                        AgentRuntime.send(ctx.app, a.id, task, wake = true, callerIsAgent = ctx.agentId != null)
                    }
                    val json = AgentRuntime.statusJson(ctx.app, a).apply {
                        put("session_id", a.sessionId)
                        put("inherited_messages", inherited)
                        put("started", runNow)
                    }
                    ToolResult.ok("已创建继承上下文的子代理：\n${json.toString(2)}", mapOf("agent_id" to a.id, "session_id" to a.sessionId))
                } catch (e: AgentRuntime.AgentError) {
                    ToolResult.fail("${e.code}: ${e.detail}")
                } catch (e: Exception) {
                    ToolResult.fail("agent.fork 失败：${e.message}")
                }
            }
        })
    }

    // ---------------- agent.wait ----------------

    private fun registerAgentWait() {
        ToolRegistry.register(object : Tool {
            override val id = "agent.wait"
            override val name = "等待智能体结果"
            override val category = "智能体"
            override val desc = "等待指定子代理结束（DONE/FAILED/STOPPED/PAUSED）并返回它最后一条回复；不发送新消息。主智能体可等待任意子代理，子代理只能等待自己的直接子级。"
            override val params = listOf(
                ToolParam("target", "目标（id/名称/会话ID）", ParamType.TEXT, "要等待的智能体", required = true),
                ToolParam("timeout_sec", "超时秒数", ParamType.NUMBER, "默认 120，范围 5~280", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    AgentRuntime.init(ctx.app)
                    val a = resolveAgent(ctx, p.optStr("target"))
                        ?: return ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体 ${p.optStr("target")}")
                    if (a.id == ctx.agentId) return ToolResult.fail("E_WAIT_SELF: 不能等待自己")
                    if (ctx.depth >= 1 && a.parentId != ctx.agentId) {
                        return ToolResult.fail("E_WAIT_DENIED: 子代理只能等待自己的直接子级")
                    }
                    val timeoutSec = (optInt(p, "timeout_sec") ?: 120).coerceIn(5, 280)
                    val beforeId = AgentRepo.maxMessageId(ctx.app, a.sessionId)
                    val deadline = System.currentTimeMillis() + timeoutSec * 1000L
                    var status = AgentRepo.findById(ctx.app, a.id)?.status ?: a.status
                    while (status !in TERMINAL_STATUS.split(",") && System.currentTimeMillis() < deadline) {
                        delay(500)
                        status = AgentRepo.findById(ctx.app, a.id)?.status ?: "UNKNOWN"
                    }
                    val terminal = status in TERMINAL_STATUS.split(",")
                    if (!terminal) {
                        return ToolResult.fail("E_WAIT_TIMEOUT: 等待 ${timeoutSec}s 后仍未结束（当前状态=$status）。可稍后再次 agent.wait 或 agent.status 查看。")
                    }
                    val fresh = AgentRepo.findById(ctx.app, a.id)
                    var reply = AgentRepo.assistantAfter(ctx.app, a.sessionId, beforeId)?.second.orEmpty()
                    if (reply.isBlank()) {
                        reply = ChatStore.load(ctx.app, a.sessionId)?.messages
                            ?.lastOrNull { it.role == "assistant" && !it.content.startsWith("[调用工具]") }
                            ?.content.orEmpty()
                    }
                    val json = JSONObject().apply {
                        put("agent_id", a.id)
                        put("name", a.name)
                        put("status", status)
                        put("rounds", fresh?.usedRounds ?: a.usedRounds)
                        put("max_rounds", fresh?.maxRounds ?: a.maxRounds)
                        put("reply", reply.take(20000))
                        put("truncated", reply.length > 20000)
                    }
                    ToolResult.ok(json.toString(2), mapOf("agent_id" to a.id, "status" to status))
                } catch (e: Exception) {
                    ToolResult.fail("agent.wait 失败：${e.message}")
                }
            }
        })
    }

    // ---------------- agent.models ----------------

    private fun registerAgentModels() {
        ToolRegistry.register(object : Tool {
            override val id = "agent.models"
            override val name = "获取子代理可选模型"
            override val category = "智能体"
            override val desc = "列出当前可分配给子代理的模型 ID、显示名称和 API 模型名，并标出默认模型。不返回 API Key。"
            override val params: List<ToolParam> = emptyList()

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val models = Store.getModels()
                    if (models.isEmpty()) return ToolResult.fail("未配置任何 AI 模型，请先到「模型」页添加")
                    val defaultId = Store.defaultModelId()
                    val arr = JSONArray()
                    for (m in models) {
                        arr.put(JSONObject().apply {
                            put("id", m.id)
                            put("name", m.name)
                            put("model", m.model)
                            put("is_default", m.id == defaultId)
                        })
                    }
                    val out = JSONObject().apply {
                        put("default_model_id", defaultId ?: JSONObject.NULL)
                        put("count", models.size)
                        put("models", arr)
                    }
                    ToolResult.ok(out.toString(2), mapOf("count" to models.size.toString()))
                } catch (e: Exception) {
                    ToolResult.fail("获取模型列表失败：${e.message}")
                }
            }
        })
    }

    // ---------------- goal ----------------

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun loadGoals(ctx: Context): JSONArray {
        val raw = prefs(ctx).getString(KEY_GOALS, null) ?: return JSONArray()
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun saveGoals(ctx: Context, arr: JSONArray) {
        prefs(ctx).edit().putString(KEY_GOALS, arr.toString()).apply()
    }

    private fun normalizeGoalStatus(raw: String): String = when (raw.trim().lowercase()) {
        "active", "open", "in_progress", "doing", "进行中", "启动", "开始" -> "active"
        "paused", "pause", "暂停" -> "paused"
        "completed", "complete", "done", "finished", "完成", "已完成" -> "completed"
        "blocked", "block", "阻塞", "卡住" -> "blocked"
        "cancelled", "canceled", "cancel", "取消", "已取消" -> "cancelled"
        else -> ""
    }

    private fun goalJson(o: JSONObject): JSONObject = JSONObject().apply {
        put("id", o.optString("id"))
        put("title", o.optString("title"))
        put("description", o.optString("description"))
        put("status", o.optString("status", "active"))
        put("progress", o.optString("progress"))
        put("note", o.optString("note"))
        put("session_id", o.optString("session_id"))
        put("created_at", o.optLong("created_at"))
        put("updated_at", o.optLong("updated_at"))
    }

    private fun findGoal(ctx: ToolContext, id: String): JSONObject? {
        val arr = loadGoals(ctx.app)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") == id) return o
        }
        return null
    }

    private fun currentGoal(ctx: ToolContext): JSONObject? {
        val arr = loadGoals(ctx.app)
        val sid = ctx.sessionId.orEmpty()
        val candidates = ArrayList<JSONObject>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val gs = o.optString("session_id")
            if (sid.isNotBlank() && gs.isNotBlank() && gs != sid) continue
            candidates.add(o)
        }
        return candidates.lastOrNull { it.optString("status") in listOf("active", "paused", "blocked") }
            ?: candidates.lastOrNull()
    }

    private fun registerGoalCreate() {
        ToolRegistry.register(object : Tool {
            override val id = "goal.create"
            override val name = "创建跨回合目标"
            override val category = "流程控制"
            override val desc = "创建一个跨回合持久目标（保存在本机），可在后续对话中通过 goal.get / goal.update 追踪进度。"
            override val params = listOf(
                ToolParam("title", "目标标题", ParamType.TEXT, "简短明确的目标", required = true),
                ToolParam("description", "目标说明", ParamType.TEXTAREA, "可选，补充完成标准", required = false),
                ToolParam("progress", "初始进度", ParamType.TEXT, "可选，如 0% 或 尚未开始", required = false),
                ToolParam("note", "备注", ParamType.TEXTAREA, "可选", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val title = p.optStr("title").trim()
                    if (title.isEmpty()) return ToolResult.fail("title 不能为空")
                    val arr = loadGoals(ctx.app)
                    val now = System.currentTimeMillis()
                    val o = JSONObject().apply {
                        put("id", "g_" + UUID.randomUUID().toString().replace("-", "").take(10))
                        put("title", title.take(200))
                        put("description", p.optStr("description").trim())
                        put("status", "active")
                        put("progress", p.optStr("progress").trim())
                        put("note", p.optStr("note").trim())
                        put("session_id", ctx.sessionId.orEmpty())
                        put("created_at", now)
                        put("updated_at", now)
                    }
                    arr.put(o)
                    saveGoals(ctx.app, arr)
                    ToolResult.ok("已创建目标：\n${goalJson(o).toString(2)}", mapOf("goal_id" to o.optString("id")))
                } catch (e: Exception) {
                    ToolResult.fail("创建目标失败：${e.message}")
                }
            }
        })
    }

    private fun registerGoalGet() {
        ToolRegistry.register(object : Tool {
            override val id = "goal.get"
            override val name = "获取当前目标"
            override val category = "流程控制"
            override val desc = "按 id 获取目标详情；不传 id 时返回当前会话的活跃目标，若没有则返回当前会话的最近目标。include_finished=true 时返回当前会话全部目标。"
            override val params = listOf(
                ToolParam("id", "目标 ID", ParamType.TEXT, "可选；留空查当前目标", required = false),
                ToolParam("include_finished", "包含已结束目标", ParamType.BOOLEAN, "默认 false", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val id = p.optStr("id").trim()
                    if (id.isNotEmpty()) {
                        val o = findGoal(ctx, id) ?: return ToolResult.fail("未找到目标 id=$id")
                        return ToolResult.ok(goalJson(o).toString(2), mapOf("goal_id" to id))
                    }
                    val all = loadGoals(ctx.app)
                    val sid = ctx.sessionId.orEmpty()
                    val includeFinished = optBool(p, "include_finished", false)
                    val list = ArrayList<JSONObject>()
                    for (i in 0 until all.length()) {
                        val o = all.optJSONObject(i) ?: continue
                        val gs = o.optString("session_id")
                        if (sid.isNotBlank() && gs.isNotBlank() && gs != sid) continue
                        if (!includeFinished && o.optString("status") in listOf("completed", "cancelled")) continue
                        list.add(o)
                    }
                    if (list.isEmpty()) return ToolResult.ok("当前没有目标")
                    val arr = JSONArray()
                    list.forEach { arr.put(goalJson(it)) }
                    if (!includeFinished && list.size > 1) {
                        val active = list.lastOrNull { it.optString("status") in listOf("active", "paused", "blocked") } ?: list.last()
                        return ToolResult.ok(active.toString(2), mapOf("goal_id" to active.optString("id")))
                    }
                    val out = JSONObject().put("count", list.size).put("goals", arr)
                    ToolResult.ok(out.toString(2), mapOf("goal_id" to (list.lastOrNull()?.optString("id") ?: "")))
                } catch (e: Exception) {
                    ToolResult.fail("获取目标失败：${e.message}")
                }
            }
        })
    }

    private fun registerGoalUpdate() {
        ToolRegistry.register(object : Tool {
            override val id = "goal.update"
            override val name = "更新目标状态"
            override val category = "流程控制"
            override val desc = "更新目标的状态、标题、说明、进度或备注；不传 id 时更新当前会话的活跃目标。status 支持 active/paused/completed/blocked/cancelled。"
            override val params = listOf(
                ToolParam("id", "目标 ID", ParamType.TEXT, "可选；留空更新当前目标", required = false),
                ToolParam("status", "新状态", ParamType.SELECT, "active/paused/completed/blocked/cancelled", required = false,
                    options = listOf("active", "paused", "completed", "blocked", "cancelled")),
                ToolParam("title", "新标题", ParamType.TEXT, "可选", required = false),
                ToolParam("description", "新说明", ParamType.TEXTAREA, "可选", required = false),
                ToolParam("progress", "新进度", ParamType.TEXT, "可选", required = false),
                ToolParam("note", "新备注", ParamType.TEXTAREA, "可选", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val id = p.optStr("id").trim()
                    val target = if (id.isNotEmpty()) findGoal(ctx, id)
                        else currentGoal(ctx)
                    val o = target ?: return ToolResult.fail(if (id.isNotEmpty()) "未找到目标 id=$id" else "当前没有可更新的目标")
                    var changed = false
                    if (p.has("status") && !p.isNull("status") && p.optStr("status").isNotBlank()) {
                        val st = normalizeGoalStatus(p.optStr("status"))
                        if (st.isEmpty()) return ToolResult.fail("status 无效，可用 active/paused/completed/blocked/cancelled")
                        o.put("status", st); changed = true
                    }
                    if (p.has("title") && !p.isNull("title")) {
                        val v = p.optStr("title").trim()
                        if (v.isEmpty()) return ToolResult.fail("title 不能为空")
                        o.put("title", v.take(200)); changed = true
                    }
                    if (p.has("description") && !p.isNull("description")) { o.put("description", p.optStr("description").trim()); changed = true }
                    if (p.has("progress") && !p.isNull("progress")) { o.put("progress", p.optStr("progress").trim()); changed = true }
                    if (p.has("note") && !p.isNull("note")) { o.put("note", p.optStr("note").trim()); changed = true }
                    if (!changed) return ToolResult.fail("没有要修改的字段，至少提供 status/title/description/progress/note 之一")
                    o.put("updated_at", System.currentTimeMillis())
                    val arr = loadGoals(ctx.app)
                    var saved = false
                    for (i in 0 until arr.length()) {
                        if (arr.optJSONObject(i)?.optString("id") == o.optString("id")) {
                            arr.put(i, o); saved = true; break
                        }
                    }
                    if (!saved) arr.put(o)
                    saveGoals(ctx.app, arr)
                    ToolResult.ok("已更新目标：\n${goalJson(o).toString(2)}", mapOf("goal_id" to o.optString("id"), "status" to o.optString("status")))
                } catch (e: Exception) {
                    ToolResult.fail("更新目标失败：${e.message}")
                }
            }
        })
    }

    // ---------------- file.present ----------------

    private fun registerFilePresent() {
        ToolRegistry.register(object : Tool {
            override val id = "file.present"
            override val name = "标记交付文件"
            override val category = "文件操作"
            override val desc = "把一个或多个文件标记为最终交付物，并在聊天页弹出打开/分享入口。paths 每行一个文件路径。"
            override val params = listOf(
                ToolParam("paths", "文件路径", ParamType.TEXTAREA, "每行一个绝对路径", required = true)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val raw = p.optStr("paths")
                    val candidates = raw.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
                    if (candidates.isEmpty()) return@withContext ToolResult.fail("paths 不能为空")
                    val existing = ArrayList<File>()
                    val missing = ArrayList<String>()
                    for (c in candidates) {
                        val f = File(c)
                        if (f.exists() && f.isFile) existing.add(f) else missing.add(c)
                    }
                    if (existing.isEmpty()) return@withContext ToolResult.fail("文件都不存在：${missing.joinToString("；")}")
                    val shown = FilePresenter.present(existing)
                    val arr = JSONArray()
                    existing.forEach { arr.put(JSONObject().put("path", it.absolutePath).put("size", it.length())) }
                    val out = JSONObject().apply {
                        put("presented", true)
                        put("dialog_shown", shown)
                        put("files", arr)
                        put("missing", JSONArray(missing))
                    }
                    val tip = if (shown) "已在聊天页弹出打开/分享入口。" else "当前未打开聊天页，已仅记录为交付文件。"
                    ToolResult.ok("已标记 ${existing.size} 个交付文件。$tip\n${out.toString(2)}",
                        mapOf("presented_files" to arr.toString()))
                } catch (e: Exception) {
                    ToolResult.fail("标记交付文件失败：${e.message}")
                }
            }
        })
    }

    // ---------------- user.ask ----------------

    private fun registerUserAsk() {
        ToolRegistry.register(object : Tool {
            override val id = "user.ask"
            override val name = "结构化追问"
            override val category = "流程控制"
            override val desc = "向用户发起结构化追问，支持单选、多选和文本输入；聊天页会弹出卡片，用户提交后返回回答。当前没有聊天页时会失败。"
            override val params = listOf(
                ToolParam("question", "问题", ParamType.TEXTAREA, "要问用户的问题", required = true),
                ToolParam("options", "选项", ParamType.TEXTAREA, "可选，每行一个或竖线分隔；留空=纯文本提问", required = false),
                ToolParam("allow_multiple", "允许多选", ParamType.BOOLEAN, "默认 false（单选）", required = false),
                ToolParam("allow_free_text", "允许补充文本", ParamType.BOOLEAN, "兼容保留；新版提问卡片始终提供可选的自定义补充", required = false),
                ToolParam("timeout_sec", "超时秒数", ParamType.NUMBER, "默认 120，范围 5~280", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val question = p.optStr("question").trim()
                if (question.isEmpty()) return ToolResult.fail("question 不能为空")
                val rawOpt = p.optStr("options").trim()
                val options = if (rawOpt.isEmpty()) emptyList() else {
                    if (rawOpt.contains('\n') || rawOpt.contains('\r')) {
                        rawOpt.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
                    } else if (rawOpt.contains('|')) {
                        rawOpt.split('|').map { it.trim() }.filter { it.isNotEmpty() }
                    } else {
                        listOf(rawOpt)
                    }
                }
                val allowMultiple = optBool(p, "allow_multiple", false)
                val allowFreeText = optBool(p, "allow_free_text", false)
                val timeoutSec = (optInt(p, "timeout_sec") ?: 120).coerceIn(5, 280)
                return when (val r = UserAskBridge.ask(question, options, allowMultiple, allowFreeText, timeoutSec)) {
                    is UserAskResult.Answered -> ToolResult.ok("用户回答：${r.text}", mapOf("answer" to r.text))
                    is UserAskResult.Unavailable -> ToolResult.fail("E_NO_UI: ${r.reason}")
                    is UserAskResult.Timeout -> ToolResult.fail("E_ASK_TIMEOUT: 等待用户回答超时（${timeoutSec}s）")
                }
            }
        })
    }
}