package com.autopilot.app.tools

import android.content.Context
import com.autopilot.app.core.SkillPackManager
import com.autopilot.app.core.TermuxSessionManager
import com.autopilot.app.core.WorkdirStore
import com.autopilot.app.data.AgentDb
import com.autopilot.app.data.AgentRecord
import com.autopilot.app.data.AgentRepo
import com.autopilot.app.data.ChatStore
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * P2 工具（按手机端只读/轻量原则实现）：
 * skill.load / fs.workdir / chat.event_search,event_read,event_trace / agent.trace /
 * termux.session_open,list,send,read,signal,close
 */
object P2Tools {

    fun registerAll() {
        registerSkillLoad()
        registerFsWorkdir()
        registerChatEventSearch()
        registerChatEventRead()
        registerChatEventTrace()
        registerAgentTrace()
        registerTermuxSessionOpen()
        registerTermuxSessionList()
        registerTermuxSessionSend()
        registerTermuxSessionRead()
        registerTermuxSessionSignal()
        registerTermuxSessionClose()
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

    private fun timeText(ms: Long): String =
        if (ms <= 0) "" else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(ms))

    private fun preview(text: String, max: Int = 200): String =
        text.replace(Regex("\\s+"), " ").trim().let { if (it.length > max) it.take(max) + "…" else it }

    private fun sessionIdOf(ctx: ToolContext, raw: String): String =
        raw.trim().ifBlank { ctx.sessionId?.takeIf { it.isNotBlank() } ?: ChatStore.activeId(ctx.app) }

    private fun parseIndex(raw: String): Int? {
        val s = raw.trim().lowercase().removePrefix("event_").removePrefix("m").removePrefix("#")
        return s.toIntOrNull()?.takeIf { it >= 0 }
    }

    private fun messagePreview(msg: ChatStore.Msg, max: Int = 200): String {
        if (msg.content.isNotBlank()) return preview(msg.content, max)
        if (msg.toolCalls.isNotEmpty()) return preview("调用工具：" + msg.toolCalls.joinToString("、") { it.name }, max)
        return ""
    }

    private fun toolCallNames(msg: ChatStore.Msg): String =
        msg.toolCalls.joinToString(",") { it.name }

    private fun matchMessage(msg: ChatStore.Msg, query: String): Boolean {
        if (query.isBlank()) return true
        if (msg.content.contains(query, ignoreCase = true)) return true
        return msg.toolCalls.any {
            it.name.contains(query, ignoreCase = true) || it.arguments.contains(query, ignoreCase = true)
        }
    }

    // ---------------- skill.load ----------------

    private fun registerSkillLoad() {
        ToolRegistry.register(object : Tool {
            override val id = "skill.load"
            override val name = "加载技能包"
            override val category = "智能体"
            override val desc = "按名称或路径加载本地 Markdown 技能包（操作手册/流程模板），把内容读入当前上下文，后续步骤按技能说明执行。" +
                "技能目录：/sdcard/MOLING/skills/<名称>.md，也支持 <名称>/SKILL.md；只读，不修改文件。"
            override val params = listOf(
                ToolParam("name", "技能名称", ParamType.TEXT, "例如 excel-helper（可省略 .md）", required = false),
                ToolParam("path", "技能文件路径", ParamType.TEXT, "直接指定 .md 文件，可替代 name", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val name = ctx.substitute(p.optStr("name")).trim()
                    val path = ctx.substitute(p.optStr("path")).trim()
                    val (pack, err) = SkillPackManager.load(ctx.app, name, path)
                    if (pack == null) return@withContext ToolResult.fail("E_SKILL_NOT_FOUND：$err")
                    ctx.setVar("skill_name", pack.name)
                    ctx.setVar("skill_path", pack.path)
                    val out = "技能：${pack.name}\n路径：${pack.path}\n\n${pack.content}"
                    ToolResult.ok(out, mapOf("skill_name" to pack.name, "skill_path" to pack.path))
                } catch (e: Exception) {
                    ToolResult.fail("E_SKILL_LOAD：${e.message}")
                }
            }
        })
    }

    // ---------------- fs.workdir ----------------

    private fun registerFsWorkdir() {
        ToolRegistry.register(object : Tool {
            override val id = "fs.workdir"
            override val name = "默认工作目录"
            override val category = "文件操作"
            override val desc = "读取、设置或重置文件和 Termux 工具的默认工作目录。设置后 file.glob、file.grep 未指定 path 时从该目录查找；termux.run 与持久会话未指定 workdir 时使用该目录。不传 path=读取当前设置。"
            override val params = listOf(
                ToolParam("path", "目录路径", ParamType.TEXT, "例如 /sdcard/Download；留空=读取", required = false),
                ToolParam("reset", "重置为默认", ParamType.BOOLEAN, "true 清除自定义默认目录", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val reset = optBool(p, "reset", false)
                    val path = ctx.substitute(p.optStr("path")).trim()
                    if (reset) {
                        WorkdirStore.clear(ctx.app)
                        return@withContext ToolResult.ok("已清除自定义默认目录。\n文件工具默认：${WorkdirStore.DEFAULT_FILE_DIR}\nTermux 默认：${WorkdirStore.DEFAULT_TERMUX_DIR}",
                            mapOf("workdir" to ""))
                    }
                    if (path.isNotEmpty()) {
                        if (!WorkdirStore.dirExists(path)) {
                            return@withContext ToolResult.fail("E_DIR_NOT_FOUND：目录不存在或不可访问：$path")
                        }
                        WorkdirStore.set(ctx.app, path)
                    }
                    val cur = WorkdirStore.get(ctx.app)
                    val fileDir = WorkdirStore.fileDefault(ctx.app)
                    val termuxDir = WorkdirStore.termuxDefault(ctx.app)
                    val out = if (cur == null) {
                        "当前未设置自定义默认目录。\n文件工具默认：$fileDir\nTermux 默认：$termuxDir"
                    } else {
                        "默认工作目录：$cur\n文件工具默认：$fileDir\nTermux 默认：$termuxDir"
                    }
                    ctx.setVar("workdir", cur ?: "")
                    ToolResult.ok(out, mapOf("workdir" to (cur ?: ""), "file_default" to fileDir, "termux_default" to termuxDir))
                } catch (e: Exception) {
                    ToolResult.fail("E_WORKDIR：${e.message}")
                }
            }
        })
    }

    // ---------------- chat.event_search ----------------

    private fun registerChatEventSearch() {
        ToolRegistry.register(object : Tool {
            override val id = "chat.event_search"
            override val name = "检索会话事件"
            override val category = "记忆与日记"
            override val desc = "只读检索当前或指定会话的消息事件，可按关键词、角色筛选；返回带 event_id（如 m12）的摘要列表，供 chat.event_read / chat.event_trace 继续查看。"
            override val params = listOf(
                ToolParam("query", "关键词", ParamType.TEXT, "不区分大小写；留空按时间倒序列出最近事件", required = false),
                ToolParam("session_id", "会话 ID", ParamType.TEXT, "留空=当前会话", required = false),
                ToolParam("role", "角色", ParamType.SELECT, "all", required = false, options = listOf("all", "user", "assistant", "tool", "system")),
                ToolParam("all_sessions", "检索全部会话", ParamType.BOOLEAN, "false", required = false),
                ToolParam("limit", "返回条数", ParamType.NUMBER, "20，最多 100", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val query = p.optStr("query").trim()
                    val role = p.optStr("role").trim().lowercase().ifBlank { "all" }
                    val allSessions = optBool(p, "all_sessions", false)
                    val limit = (optInt(p, "limit") ?: 20).coerceIn(1, 100)
                    val hits = JSONArray()
                    val convs: List<ChatStore.Conversation> = if (allSessions) {
                        ChatStore.list(ctx.app).take(30).mapNotNull { ChatStore.load(ctx.app, it.id) }
                    } else {
                        val sid = sessionIdOf(ctx, p.optStr("session_id"))
                        listOfNotNull(ChatStore.load(ctx.app, sid))
                    }
                    outer@ for (conv in convs) {
                        for (i in conv.messages.indices.reversed()) {
                            if (hits.length() >= limit) break@outer
                            val msg = conv.messages[i]
                            if (role != "all" && msg.role.lowercase() != role) continue
                            if (!matchMessage(msg, query)) continue
                            val o = JSONObject()
                                .put("event_id", "m$i").put("index", i).put("session_id", conv.id)
                                .put("session_title", conv.title).put("role", msg.role)
                                .put("time", timeText(msg.time)).put("preview", messagePreview(msg))
                            if (msg.toolCalls.isNotEmpty()) {
                                o.put("tool_calls", toolCallNames(msg))
                                o.put("tool_call_ids", msg.toolCalls.joinToString(",") { it.id })
                            }
                            if (msg.toolCallId.isNotBlank()) o.put("tool_call_id", msg.toolCallId)
                            if (msg.isSummary) o.put("is_summary", true)
                            hits.put(o)
                        }
                    }
                    val result = JSONObject().put("count", hits.length()).put("limit", limit)
                        .put("query", query).put("role", role)
                        .put("scope", if (allSessions) "all_sessions" else "current")
                        .put("hits", hits)
                    ctx.setVar("event_count", hits.length().toString())
                    ToolResult.ok(result.toString(), mapOf("event_count" to hits.length().toString()))
                } catch (e: Exception) {
                    ToolResult.fail("E_EVENT_SEARCH：${e.message}")
                }
            }
        })
    }

    // ---------------- chat.event_read ----------------

    private fun registerChatEventRead() {
        ToolRegistry.register(object : Tool {
            override val id = "chat.event_read"
            override val name = "读取会话事件"
            override val category = "记忆与日记"
            override val desc = "读取指定会话事件的完整内容，包括正文、时间、角色和工具调用参数（过长会截断）；event_id 来自 chat.event_search。"
            override val params = listOf(
                ToolParam("event_id", "事件 ID", ParamType.TEXT, "例如 m12", required = true),
                ToolParam("session_id", "会话 ID", ParamType.TEXT, "留空=当前会话", required = false),
                ToolParam("max_chars", "最大字符数", ParamType.NUMBER, "默认 12000，最多 30000", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val sid = sessionIdOf(ctx, p.optStr("session_id"))
                    val conv = ChatStore.load(ctx.app, sid)
                        ?: return@withContext ToolResult.fail("E_SESSION_NOT_FOUND：会话不存在或无消息：$sid")
                    val idx = parseIndex(p.optStr("event_id"))
                        ?: return@withContext ToolResult.fail("E_INVALID_EVENT_ID：event_id 应类似 m12")
                    val msg = conv.messages.getOrNull(idx)
                        ?: return@withContext ToolResult.fail("E_EVENT_NOT_FOUND：事件 m$idx 不存在（共 ${conv.messages.size} 条）")
                    val maxChars = (optInt(p, "max_chars") ?: 12000).coerceIn(500, 30000)
                    val content = if (msg.content.length > maxChars) {
                        msg.content.take(maxChars) + "\n…（已截断，原文共 ${msg.content.length} 字符）"
                    } else msg.content
                    val o = JSONObject().put("session_id", sid).put("session_title", conv.title)
                        .put("event_id", "m$idx").put("index", idx).put("role", msg.role)
                        .put("time", timeText(msg.time)).put("content", content)
                    if (msg.isSummary) o.put("is_summary", true)
                    if (msg.toolCallId.isNotBlank()) o.put("tool_call_id", msg.toolCallId)
                    if (msg.toolCalls.isNotEmpty()) {
                        val arr = JSONArray()
                        for (tc in msg.toolCalls) {
                            val args = if (tc.arguments.length > 4000) tc.arguments.take(4000) + "…" else tc.arguments
                            arr.put(JSONObject().put("id", tc.id).put("name", tc.name).put("arguments", args))
                        }
                        o.put("tool_calls", arr)
                    }
                    ctx.setVar("event_id", "m$idx")
                    ctx.setVar("event_role", msg.role)
                    ToolResult.ok(o.toString(), mapOf("session_id" to sid, "event_id" to "m$idx", "role" to msg.role))
                } catch (e: Exception) {
                    ToolResult.fail("E_EVENT_READ：${e.message}")
                }
            }
        })
    }

    // ---------------- chat.event_trace ----------------

    private fun registerChatEventTrace() {
        ToolRegistry.register(object : Tool {
            override val id = "chat.event_trace"
            override val name = "查看事件关联"
            override val category = "记忆与日记"
            override val desc = "查看某条会话事件的前后消息与工具调用/工具结果关联，用于排查“模型为什么这样回复/工具返回了什么”。手机端只读简版，不还原被摘要压缩的早期事件或替代分支。"
            override val params = listOf(
                ToolParam("event_id", "事件 ID", ParamType.TEXT, "例如 m12；留空则用 query 查找最近匹配", required = false),
                ToolParam("query", "关键词", ParamType.TEXT, "未提供 event_id 时，按关键词查找最近一条匹配消息", required = false),
                ToolParam("session_id", "会话 ID", ParamType.TEXT, "留空=当前会话", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val sid = sessionIdOf(ctx, p.optStr("session_id"))
                    val conv = ChatStore.load(ctx.app, sid)
                        ?: return@withContext ToolResult.fail("E_SESSION_NOT_FOUND：会话不存在或无消息：$sid")
                    val msgs = conv.messages
                    val rawId = p.optStr("event_id").trim()
                    val query = p.optStr("query").trim()
                    val idx: Int = when {
                        rawId.isNotEmpty() -> parseIndex(rawId)
                            ?: return@withContext ToolResult.fail("E_INVALID_EVENT_ID：event_id 应类似 m12")
                        query.isNotEmpty() -> msgs.indexOfLast { matchMessage(it, query) }.also {
                            if (it < 0) return@withContext ToolResult.fail("E_EVENT_NOT_FOUND：未找到包含「$query」的事件")
                        }
                        else -> return@withContext ToolResult.fail("E_INVALID_ARGS：请提供 event_id 或 query")
                    }
                    val target = msgs.getOrNull(idx)
                        ?: return@withContext ToolResult.fail("E_EVENT_NOT_FOUND：事件 m$idx 不存在（共 ${msgs.size} 条）")
                    val relations = JSONArray()
                    val seen = HashSet<String>()
                    fun addRel(kind: String, i: Int, extra: JSONObject.() -> Unit = {}) {
                        if (i !in msgs.indices) return
                        val key = "$kind:$i"
                        if (!seen.add(key)) return
                        val m = msgs[i]
                        val o = JSONObject().put("relation", kind).put("event_id", "m$i").put("index", i)
                            .put("role", m.role).put("time", timeText(m.time)).put("preview", messagePreview(m, 260))
                        o.extra()
                        if (relations.length() < 30) relations.put(o)
                    }
                    addRel("previous", idx - 1)
                    addRel("next", idx + 1)

                    if (target.role == "assistant" && target.toolCalls.isNotEmpty()) {
                        for (tc in target.toolCalls) {
                            var found = false
                            for (j in msgs.indices) {
                                val m = msgs[j]
                                if (m.role == "tool" && m.toolCallId == tc.id) {
                                    found = true
                                    addRel("tool_result", j) {
                                        put("tool_call_id", tc.id); put("tool_name", tc.name)
                                    }
                                }
                            }
                            if (!found) {
                                relations.put(JSONObject().put("relation", "tool_result_missing")
                                    .put("tool_call_id", tc.id).put("tool_name", tc.name)
                                    .put("note", "该工具调用在当前会话记录中没有对应结果（可能已被摘要压缩或未执行完）"))
                            }
                        }
                    }
                    if (target.role == "tool" && target.toolCallId.isNotBlank()) {
                        for (j in idx - 1 downTo 0) {
                            val m = msgs[j]
                            if (m.role == "assistant" && m.toolCalls.any { it.id == target.toolCallId }) {
                                val tc = m.toolCalls.first { it.id == target.toolCallId }
                                addRel("tool_call", j) {
                                    put("tool_call_id", tc.id); put("tool_name", tc.name)
                                    put("arguments_preview", preview(tc.arguments, 400))
                                }
                                break
                            }
                        }
                    }
                    if (target.role == "user") {
                        val ai = (idx + 1 until msgs.size).firstOrNull { msgs[it].role == "assistant" }
                        if (ai != null && ai != idx + 1) addRel("response", ai)
                    }

                    val targetObj = JSONObject().put("event_id", "m$idx").put("index", idx)
                        .put("role", target.role).put("time", timeText(target.time))
                        .put("preview", messagePreview(target, 400))
                    if (target.toolCalls.isNotEmpty()) targetObj.put("tool_calls", toolCallNames(target))
                    if (target.toolCallId.isNotBlank()) targetObj.put("tool_call_id", target.toolCallId)
                    val out = JSONObject().put("session_id", sid).put("session_title", conv.title)
                        .put("target", targetObj).put("relations", relations)
                        .put("note", "只读简版：展示相邻消息与工具调用/结果的直接关联，不还原摘要压缩前的历史或替代分支。")
                    ToolResult.ok(out.toString(), mapOf("session_id" to sid, "event_id" to "m$idx"))
                } catch (e: Exception) {
                    ToolResult.fail("E_EVENT_TRACE：${e.message}")
                }
            }
        })
    }

    // ---------------- agent.trace ----------------

    private fun agentJson(a: AgentRecord, withTask: Boolean = true): JSONObject {
        val o = JSONObject().put("id", a.id).put("name", a.name).put("status", a.status)
            .put("depth", a.depth).put("parent_id", a.parentId ?: JSONObject.NULL)
            .put("root_id", a.rootId ?: JSONObject.NULL).put("session_id", a.sessionId)
            .put("model_id", a.modelId).put("used_rounds", a.usedRounds).put("max_rounds", a.maxRounds)
            .put("created_at", timeText(a.createdAt)).put("updated_at", timeText(a.updatedAt))
        if (withTask) o.put("task_preview", preview(a.task, 300))
        return o
    }

    private fun traceLinks(ctx: Context, sessionId: String?): JSONArray {
        val arr = JSONArray()
        try {
            val sql = if (sessionId == null) {
                "SELECT from_session,to_session,kind,created_at,last_active_at FROM agent_links ORDER BY id DESC LIMIT 100"
            } else {
                "SELECT from_session,to_session,kind,created_at,last_active_at FROM agent_links " +
                    "WHERE from_session=? OR to_session=? ORDER BY id DESC LIMIT 30"
            }
            val args = if (sessionId == null) null else arrayOf(sessionId, sessionId)
            AgentDb.db(ctx).rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    val from = c.getString(0)
                    val to = c.getString(1)
                    val kind = c.getString(2) ?: ""
                    val direction = when {
                        sessionId == null -> "edge"
                        from == sessionId -> "out"
                        to == sessionId -> "in"
                        else -> "edge"
                    }
                    val other = if (from == sessionId) to else from
                    val o = JSONObject().put("direction", direction).put("kind", kind)
                        .put("from_session", from).put("to_session", to)
                        .put("other_session", other)
                        .put("created_at", timeText(c.getLong(3)))
                    val otherAgent = AgentRepo.findBySession(ctx, other)
                    if (otherAgent != null) o.put("other_agent", "${otherAgent.name}（${otherAgent.id}）")
                    if (!c.isNull(4)) o.put("last_active_at", timeText(c.getLong(4)))
                    arr.put(o)
                }
            }
        } catch (_: Exception) {}
        return arr
    }

    private fun registerAgentTrace() {
        ToolRegistry.register(object : Tool {
            override val id = "agent.trace"
            override val name = "查看智能体关系链"
            override val category = "智能体"
            override val desc = "查看智能体父子关系、会话唤醒关系和最近消息，用于追踪子代理是谁创建/唤醒的、归属哪个上级。target 留空列出全部智能体与父子边。"
            override val params = listOf(
                ToolParam("target", "目标智能体", ParamType.TEXT, "智能体 id / 名称 / 会话 id；留空=总览", required = false),
                ToolParam("include_messages", "附带最近消息", ParamType.BOOLEAN, "默认 false", required = false),
                ToolParam("message_limit", "消息条数", ParamType.NUMBER, "1~30，默认 10", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    AgentRuntimeInit.ensure(ctx.app)
                    val raw = p.optStr("target").trim()
                    val all = AgentRepo.listAgents(ctx.app)
                    if (raw.isEmpty()) {
                        val nodes = JSONArray()
                        for (a in all) nodes.put(agentJson(a, withTask = false))
                        val edges = JSONArray()
                        for (a in all) {
                            val pid = a.parentId
                            if (!pid.isNullOrBlank()) {
                                edges.put(JSONObject().put("from", pid).put("to", a.id).put("kind", "parent_child"))
                            }
                        }
                        val out = JSONObject().put("count", all.size).put("agents", nodes)
                            .put("parent_edges", edges).put("session_links", traceLinks(ctx.app, null))
                            .put("note", "parent_edges 来自 agents.parent_id；session_links 来自 agent_links 唤醒关系。")
                        return@withContext ToolResult.ok(out.toString(), mapOf("agent_count" to all.size.toString()))
                    }
                    val agent = AgentRepo.findById(ctx.app, raw)
                        ?: AgentRepo.findByName(ctx.app, raw)
                        ?: AgentRepo.findBySession(ctx.app, raw)
                        ?: return@withContext ToolResult.fail("E_AGENT_NOT_FOUND：未找到智能体「$raw」")
                    val ancestors = ArrayList<AgentRecord>()
                    val seen = HashSet<String>()
                    seen.add(agent.id)
                    var parent = agent.parentId?.let { AgentRepo.findById(ctx.app, it) }
                    while (parent != null && seen.add(parent.id) && ancestors.size < 10) {
                        ancestors.add(parent)
                        parent = parent.parentId?.let { AgentRepo.findById(ctx.app, it) }
                    }
                    ancestors.reverse()
                    val ancArr = JSONArray()
                    for (a in ancestors) ancArr.put(agentJson(a, withTask = false))
                    val childArr = JSONArray()
                    for (a in all.filter { it.parentId == agent.id }) childArr.put(agentJson(a, withTask = false))
                    val out = JSONObject().put("agent", agentJson(agent))
                        .put("ancestors", ancArr).put("children", childArr)
                        .put("session_links", traceLinks(ctx.app, agent.sessionId))
                    if (optBool(p, "include_messages", false)) {
                        val limit = (optInt(p, "message_limit") ?: 10).coerceIn(1, 30)
                        val msgs = JSONArray()
                        for ((role, content) in AgentRepo.listMessages(ctx.app, agent.sessionId, limit)) {
                            msgs.put(JSONObject().put("role", role).put("preview", preview(content, 400)))
                        }
                        out.put("recent_messages", msgs)
                    }
                    out.put("note", "ancestors 按根到直接上级排序；session_links 含唤醒/被唤醒关系。")
                    ToolResult.ok(out.toString(), mapOf("agent_id" to agent.id, "session_id" to agent.sessionId))
                } catch (e: Exception) {
                    ToolResult.fail("E_AGENT_TRACE：${e.message}")
                }
            }
        })
    }

    /** 延迟初始化 AgentRuntime，避免与现有智能体工具重复初始化逻辑。 */
    private object AgentRuntimeInit {
        fun ensure(ctx: Context) {
            try { com.autopilot.app.agent.AgentRuntime.init(ctx) } catch (_: Exception) {}
        }
    }

    // ---------------- termux.session_* ----------------

    private fun registerTermuxSessionOpen() {
        ToolRegistry.register(object : Tool {
            override val id = "termux.session_open"
            override val name = "打开持久终端会话"
            override val category = "Termux"
            override val desc = "启动一个 Termux 常驻 bash 会话，保持工作目录和 shell 变量，适合连续执行 cd/export 等命令；返回 session_id。无真实 PTY，vim/top 等全屏交互程序不适用。初始目录取 workdir，未指定则用 fs.workdir，未设置用 Termux home。"
            override val params = listOf(
                ToolParam("workdir", "初始工作目录", ParamType.TEXT, "留空=fs.workdir 或 Termux home", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val wd = ctx.substitute(p.optStr("workdir")).trim()
                    val r = TermuxSessionManager.openSession(ctx.app, wd)
                    if (!r.ok) return@withContext ToolResult.fail("E_TERMUX_SESSION_OPEN：${r.error.ifBlank { "启动失败" }}")
                    val id = r.jobId
                    val rec = TermuxSessionManager.list(ctx.app).firstOrNull { it.id == id }
                    val dir = rec?.workdir ?: wd.ifBlank { WorkdirStore.termuxDefault(ctx.app) }
                    ctx.setVar("session_id", id)
                    ctx.setVar("workdir", dir)
                    ToolResult.ok("已打开持久终端会话。\nsession_id：$id\n工作目录：$dir\n后续用 termux.session_send 发送命令、termux.session_read 读取输出。",
                        mapOf("session_id" to id, "workdir" to dir))
                } catch (e: Exception) {
                    ToolResult.fail("E_TERMUX_SESSION_OPEN：${e.message}")
                }
            }
        })
    }

    private fun registerTermuxSessionList() {
        ToolRegistry.register(object : Tool {
            override val id = "termux.session_list"
            override val name = "列出持久终端会话"
            override val category = "Termux"
            override val desc = "列出本机保存的 Termux 持久会话及实时状态（OPEN/CLOSED/STOPPED）。"
            override val params = emptyList<ToolParam>()

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val recs = TermuxSessionManager.list(ctx.app)
                    if (recs.isEmpty()) return@withContext ToolResult.ok("当前没有持久终端会话。")
                    val (ok, states) = TermuxSessionManager.states(ctx.app, recs.map { it.id })
                    val sb = StringBuilder("持久终端会话（${recs.size}）：\n")
                    for (s in recs) {
                        val st = states[s.id] ?: if (ok) "UNKNOWN" else "UNKNOWN（Termux 不可用）"
                        sb.append("- ").append(s.id).append(" | ").append(st)
                            .append(" | 目录 ").append(s.workdir)
                            .append(" | 打开于 ").append(timeText(s.openedAt)).append('\n')
                    }
                    if (!ok) sb.append("\n注意：无法连接 Termux 查询实时状态，请检查 Termux 安装与 RUN_COMMAND 权限。\n")
                    ToolResult.ok(sb.toString().trimEnd(), mapOf("count" to recs.size.toString()))
                } catch (e: Exception) {
                    ToolResult.fail("E_TERMUX_SESSION_LIST：${e.message}")
                }
            }
        })
    }

    private fun registerTermuxSessionSend() {
        ToolRegistry.register(object : Tool {
            override val id = "termux.session_send"
            override val name = "向持久终端发送输入"
            override val category = "Termux"
            override val desc = "向指定持久会话发送 shell 命令或输入文本；内容按原样发送，不做模板变量替换。命令异步执行，发送后请用 termux.session_read 读取输出。多行文本会按行依次送入。"
            override val params = listOf(
                ToolParam("session_id", "会话 ID", ParamType.TEXT, "来自 termux.session_open / list", required = true),
                ToolParam("input", "输入内容", ParamType.TEXTAREA, "要执行的命令或输入，按原文发送", required = true)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val id = p.optStr("session_id").trim()
                    val input = p.optStr("input")
                    val r = TermuxSessionManager.send(ctx.app, id, input)
                    if (!r.ok) return@withContext ToolResult.fail("E_TERMUX_SESSION_SEND：${r.error.ifBlank { "发送失败" }}")
                    ctx.setVar("session_id", id)
                    ToolResult.ok("已发送到会话 $id。请用 termux.session_read 读取输出。", mapOf("session_id" to id))
                } catch (e: Exception) {
                    ToolResult.fail("E_TERMUX_SESSION_SEND：${e.message}")
                }
            }
        })
    }

    private fun registerTermuxSessionRead() {
        ToolRegistry.register(object : Tool {
            override val id = "termux.session_read"
            override val name = "读取持久终端输出"
            override val category = "Termux"
            override val desc = "增量读取持久会话的新输出（从上次读取位置继续），返回会话状态、输出内容和结束标记；__MOLING_BEGIN__ / __MOLING_END__<退出码> 表示单条命令边界。无新输出时不会重复返回旧内容。"
            override val params = listOf(
                ToolParam("session_id", "会话 ID", ParamType.TEXT, "来自 termux.session_open / list", required = true),
                ToolParam("max_chars", "最大读取量", ParamType.NUMBER, "默认 12000，范围 1024~30000", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val id = p.optStr("session_id").trim()
                    val max = (optInt(p, "max_chars") ?: 12000).coerceIn(1024, 30000)
                    val (r, parsed) = TermuxSessionManager.read(ctx.app, id, max)
                    if (parsed == null) {
                        return@withContext ToolResult.fail("E_TERMUX_SESSION_READ：${r.error.ifBlank { "读取失败" }}")
                    }
                    val body = parsed.output.ifBlank { "（暂无新输出）" }
                    val out = buildString {
                        append("会话 ").append(parsed.id).append(" · 状态：").append(parsed.state)
                        append(" · 已读至 ").append(parsed.offset).append(" / ").append(parsed.size).append(" 字节\n")
                        if (parsed.more) append("提示：还有未读输出，可再次调用 termux.session_read 继续读取。\n")
                        append("--- 输出开始 ---\n").append(body).append("\n--- 输出结束 ---")
                    }
                    ctx.setVar("session_id", id)
                    ctx.setVar("session_state", parsed.state)
                    ctx.setVar("session_offset", parsed.offset.toString())
                    ToolResult.ok(out, mapOf("session_id" to id, "state" to parsed.state, "offset" to parsed.offset.toString()))
                } catch (e: Exception) {
                    ToolResult.fail("E_TERMUX_SESSION_READ：${e.message}")
                }
            }
        })
    }

    private fun registerTermuxSessionSignal() {
        ToolRegistry.register(object : Tool {
            override val id = "termux.session_signal"
            override val name = "发送终端进程信号"
            override val category = "Termux"
            override val desc = "向持久会话中当前正在运行的子进程发送信号，用于中断卡住的命令（如 INT 中断、KILL 强杀）；不会关闭会话本身。"
            override val params = listOf(
                ToolParam("session_id", "会话 ID", ParamType.TEXT, "来自 termux.session_open / list", required = true),
                ToolParam("signal", "信号", ParamType.SELECT, "INT", required = false, options = listOf("INT", "TERM", "KILL", "HUP", "QUIT"))
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val id = p.optStr("session_id").trim()
                    val sig = p.optStr("signal").trim().ifBlank { "INT" }
                    val r = TermuxSessionManager.signal(ctx.app, id, sig)
                    if (!r.ok) return@withContext ToolResult.fail("E_TERMUX_SESSION_SIGNAL：${r.error.ifBlank { "发送信号失败" }}")
                    ToolResult.ok(r.stdout.ifBlank { "已发送信号。" }, mapOf("session_id" to id, "signal" to sig.uppercase()))
                } catch (e: Exception) {
                    ToolResult.fail("E_TERMUX_SESSION_SIGNAL：${e.message}")
                }
            }
        })
    }

    private fun registerTermuxSessionClose() {
        ToolRegistry.register(object : Tool {
            override val id = "termux.session_close"
            override val name = "关闭持久终端会话"
            override val category = "Termux"
            override val desc = "结束指定持久会话并终止其当前子进程。会话记录仍保留在历史列表中，状态变为 CLOSED，之后不能再发送输入。"
            override val params = listOf(
                ToolParam("session_id", "会话 ID", ParamType.TEXT, "来自 termux.session_open / list", required = true)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val id = p.optStr("session_id").trim()
                    val r = TermuxSessionManager.close(ctx.app, id)
                    if (!r.ok) return@withContext ToolResult.fail("E_TERMUX_SESSION_CLOSE：${r.error.ifBlank { "关闭失败" }}")
                    ToolResult.ok("已关闭会话 $id。", mapOf("session_id" to id))
                } catch (e: Exception) {
                    ToolResult.fail("E_TERMUX_SESSION_CLOSE：${e.message}")
                }
            }
        })
    }
}