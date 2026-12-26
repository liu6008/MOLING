package com.autopilot.app.tools

import com.autopilot.app.agent.AgentRuntime
import com.autopilot.app.data.AgentRepo
import com.autopilot.app.data.GroupRepo
import com.autopilot.app.data.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object GroupTools {

    fun registerAll() {
        ToolRegistry.register(create())
        ToolRegistry.register(list())
        ToolRegistry.register(invite())
        ToolRegistry.register(kick())
        ToolRegistry.register(send())
        ToolRegistry.register(report())
        ToolRegistry.register(sendFile())
        ToolRegistry.register(history())
        ToolRegistry.register(dissolve())
        ToolRegistry.register(mute())
        ToolRegistry.register(setTask())
    }

    private fun tool(
        toolId: String, toolName: String, toolDesc: String, toolParams: List<ToolParam>,
        block: suspend (ToolContext, JSONObject) -> ToolResult
    ) = object : Tool {
        override val id = toolId
        override val name = toolName
        override val category = "群聊"
        override val desc = toolDesc
        override val params = toolParams
        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = try {
            com.autopilot.app.agent.AgentRuntime.init(ctx.app)
            block(ctx, p)
        } catch (e: AgentRuntime.AgentError) {
            ToolResult.fail("${e.code}: ${e.detail}")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult.fail("E_INTERNAL: ${e.message}")
        }
    }

    private fun create() = tool(
        "group.create", "创建群聊",
        "创建一个群聊，之后可邀请智能体加入。",
        listOf(ToolParam("name", "群名称", required = true))
    ) { ctx, p ->
        val name = p.optString("name").trim()
        if (name.isBlank()) return@tool ToolResult.fail("E_BAD_NAME: 群名不能为空")
        val id = GroupRepo.createGroup(ctx.app, name)
        ToolResult.ok("已创建群「$name」，group_id=$id")
    }

    private fun list() = tool(
        "group.list", "获取群聊列表",
        "列出全部群（含成员数）。",
        emptyList()
    ) { ctx, _ ->
        val arr = JSONArray()
        for ((id, name, count) in GroupRepo.listGroups(ctx.app)) {
            arr.put(JSONObject().put("group_id", id).put("name", name).put("members", count))
        }
        ToolResult.ok(arr.toString(2))
    }

    private fun invite() = tool(
        "group.invite", "邀请群成员",
        "邀请一个智能体进群；同群不允许同名（返回 false）。",
        listOf(
            ToolParam("group_id", "群 ID", required = true),
            ToolParam("target", "智能体（id/名称）", required = true)
        )
    ) { ctx, p ->
        val agent = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体")
        val ok = GroupRepo.invite(ctx.app, p.optString("group_id"), agent.id)
        if (ok) ToolResult.ok("已邀请 ${agent.name}（${agent.agentNo}）")
        else ToolResult.fail("E_DUPLICATE_NAME: 同群已有同名成员，先改名再邀请")
    }

    private fun kick() = tool(
        "group.kick", "移除群成员",
        "把成员移出群；其会话与私有文件保留。",
        listOf(
            ToolParam("group_id", "群 ID", required = true),
            ToolParam("target", "成员", required = true)
        )
    ) { ctx, p ->
        val agent = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到智能体")
        GroupRepo.kick(ctx.app, p.optString("group_id"), agent.id)
        ToolResult.ok("已移出 ${agent.name}")
    }

    private fun send() = tool(
        "group.send", "发送群聊消息",
        "发群消息（全群可见）。正文里写 @名字 就是点名：@谁就唤醒谁，可一次 @ 多人，成员之间也能互 @；不 @ 则唤醒全体。",
        listOf(
            ToolParam("group_id", "群 ID", required = true),
            ToolParam("content", "内容（@名字 会被自动识别并唤醒对方，可 @ 多人）", ParamType.TEXTAREA, required = true),
            ToolParam("mentions", "额外点名谁（逗号分隔的名字，可省略，正文里的 @ 会自动识别）", required = false),
            ToolParam("private", "（已废弃，忽略；@ 只用于点名唤醒，不再产生私聊）", ParamType.BOOLEAN, required = false)
        )
    ) { ctx, p ->
        val gid = p.optString("group_id")
        val names = p.optString("mentions").split(",", "，").map { it.trim() }.filter { it.isNotBlank() }
        val extraIds = names.mapNotNull { AgentRepo.findByName(ctx.app, it)?.id }
        if (names.isNotEmpty() && extraIds.isEmpty())
            return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 提到的成员都不存在")
        val r = com.autopilot.app.agent.GroupMessenger.send(
            ctx.app, gid, ctx.agentId ?: com.autopilot.app.agent.GroupMessenger.MAIN_ID, "AGENT",
            p.optString("content"),
            asReport = false,
            senderSession = ctx.sessionId,
            extraMentionIds = extraIds
        )
        if (!r.ok) ToolResult.fail(r.error) else ToolResult.ok(com.autopilot.app.agent.GroupMessenger.describe(r))
    }

    private fun report() = tool(
        "group.report", "提交群内汇报",
        "向群里提交汇报：全体成员可见，气泡带左侧粗线与「汇报」标签。不会唤醒其他人。",
        listOf(
            ToolParam("group_id", "群 ID", required = true),
            ToolParam("content", "汇报内容", ParamType.TEXTAREA, required = true)
        )
    ) { ctx, p ->
        val r = com.autopilot.app.agent.GroupMessenger.send(
            ctx.app, p.optString("group_id"),
            ctx.agentId ?: com.autopilot.app.agent.GroupMessenger.MAIN_ID, "AGENT",
            p.optString("content"), asReport = true, senderSession = ctx.sessionId
        )
        if (!r.ok) ToolResult.fail(r.error) else ToolResult.ok(com.autopilot.app.agent.GroupMessenger.describe(r))
    }

    private fun sendFile() = tool(
        "group.send_file", "发送群文件",
        "把本地文件复制到群共享目录并发消息（单文件 ≤20MB，群共享 ≤500MB）。",
        listOf(
            ToolParam("group_id", "群 ID", required = true),
            ToolParam("path", "本地路径", required = true),
            ToolParam("mentions", "提到谁", required = false)
        )
    ) { ctx, p ->
        val src = File(p.optString("path"))
        if (!src.exists() || src.isDirectory) return@tool ToolResult.fail("E_FILE_NOT_FOUND: 文件不存在")
        val gid = p.optString("group_id")
        val me = ctx.agentId
        if (me != null && GroupRepo.isMuted(ctx.app, gid, me))
            return@tool ToolResult.fail("E_GROUP_MUTED: 你已被禁言，不能发文件")
        val shared = com.autopilot.app.agent.AgentWorkspace.sharedDir(ctx.app, gid)
        val used = com.autopilot.app.agent.AgentWorkspace.dirSize(shared)
        if (used + src.length() > com.autopilot.app.agent.AgentWorkspace.GROUP_QUOTA)
            return@tool ToolResult.fail("E_GROUP_QUOTA: 群共享已用 ${used / 1024 / 1024}MB，超过 500MB")
        if (src.length() > com.autopilot.app.agent.AgentWorkspace.FILE_LIMIT)
            return@tool ToolResult.fail("E_FILE_TOO_LARGE: 单文件超过 20MB")
        var dest = File(shared, src.name)
        var i = 1
        while (dest.exists()) {
            val n = src.nameWithoutExtension
            val e = src.extension.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ""
            dest = File(shared, "$n($i)$e"); i++
        }
        src.copyTo(dest, overwrite = false)
        val names = p.optString("mentions").split(",", "，").map { it.trim() }.filter { it.isNotBlank() }
        val extraIds = names.mapNotNull { AgentRepo.findByName(ctx.app, it)?.id }
        val r = com.autopilot.app.agent.GroupMessenger.send(
            ctx.app, gid, ctx.agentId ?: com.autopilot.app.agent.GroupMessenger.MAIN_ID, "AGENT",
            "【文件】${src.name}", asReport = false, senderSession = ctx.sessionId,
            extraMentionIds = extraIds, filePath = dest.absolutePath
        )
        if (!r.ok) return@tool ToolResult.fail(r.error)
        ToolResult.ok("已发送文件：${dest.absolutePath}\n" + com.autopilot.app.agent.GroupMessenger.describe(r))
    }

    private fun history() = tool(
        "group.history", "获取群聊历史",
        "读取群消息。filter=ALL/BROADCAST/DIRECT/FILE/REPORT。",
        listOf(
            ToolParam("group_id", "群 ID", required = true),
            ToolParam("limit", "条数", ParamType.NUMBER, required = false, placeholder = "50"),
            ToolParam("filter", "筛选", ParamType.SELECT, required = false,
                options = listOf("ALL", "BROADCAST", "DIRECT", "FILE", "REPORT"))
        )
    ) { ctx, p ->
        val gid = p.optString("group_id")
        val f = p.optString("filter", "ALL")
        val viewerType = if (ctx.agentId != null) "AGENT" else "USER"
        val all = GroupRepo.history(ctx.app, gid, viewerType, ctx.agentId ?: "user", p.optInt("limit", 50))
        val filtered = if (f == "ALL") all else all.filter { it.optString("msg_type") == f }

        val safe = if (viewerType == "AGENT") filtered.map { m ->
            val copy = JSONObject(m.toString())
            if (copy.optString("sender_id") != ctx.agentId) {
                copy.put("content", AgentRuntime.wrapUntrusted(
                    copy.optString("content"), copy.optString("sender_id")))
            }
            copy
        } else filtered
        ToolResult.ok(JSONArray(safe).toString(2))
    }

    private fun dissolve() = tool(
        "group.dissolve", "解散群聊",
        "解散群：成员 soft stop（会话与文件保留），群消息清除。",
        listOf(ToolParam("group_id", "群 ID", required = true))
    ) { ctx, p ->
        val gid = p.optString("group_id")
        val members = GroupRepo.dissolve(ctx.app, gid)
        for (mid in members) {
            try { AgentRuntime.pause(ctx.app, mid) } catch (_: Exception) {}
        }
        ToolResult.ok("已解散，成员 ${members.size} 个已暂停（会话保留）")
    }

    private fun mute() = tool(
        "group.mute", "设置群内禁言",
        "群主/用户可禁言或解除禁言某个成员。被禁言者不能发言/发文件，但仍能收到 @ 与广播。",
        listOf(
            ToolParam("group_id", "群 ID", required = true),
            ToolParam("target", "成员（id/名称）", required = true),
            ToolParam("muted", "是否禁言", ParamType.BOOLEAN, required = true, placeholder = "true")
        )
    ) { ctx, p ->
        if (ctx.agentId != null) return@tool ToolResult.fail("E_PRIVILEGE_ESCALATION: 只有群主/用户能禁言")
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到成员")
        val gid = p.optString("group_id")
        if (!GroupRepo.setMuted(ctx.app, gid, a.id, p.optBoolean("muted", true)))
            return@tool ToolResult.fail("E_GROUP_DENIED: 该成员不在群里")
        if (p.optBoolean("muted", true)) ToolResult.ok("已禁言 ${a.name}") else ToolResult.ok("已解除 ${a.name} 的禁言")
    }

    private fun setTask() = tool(
        "group.set_task", "设置成员任务",
        "群主/用户给群内成员下达/修改任务（覆盖其原始 task，仅在该群视角生效）。留空=恢复原任务。",
        listOf(
            ToolParam("group_id", "群 ID", required = true),
            ToolParam("target", "成员（id/名称）", required = true),
            ToolParam("task", "新任务", ParamType.TEXTAREA, required = false, placeholder = "留空恢复原任务")
        )
    ) { ctx, p ->
        if (ctx.agentId != null) return@tool ToolResult.fail("E_PRIVILEGE_ESCALATION: 只有群主/用户能改派任务")
        val a = resolve(ctx, p.optString("target"))
            ?: return@tool ToolResult.fail("E_AGENT_NOT_FOUND: 找不到成员")
        val gid = p.optString("group_id")
        val task = p.optString("task").trim()
        if (!GroupRepo.setMemberTask(ctx.app, gid, a.id, task.ifBlank { null }))
            return@tool ToolResult.fail("E_GROUP_DENIED: 该成员不在群里")
        ToolResult.ok(if (task.isBlank()) "已恢复 ${a.name} 的原始任务" else "已把 ${a.name} 的任务改为：$task")
    }

    private fun resolve(ctx: ToolContext, target: String) =
        AgentRepo.findById(ctx.app, target.trim())
            ?: AgentRepo.findByName(ctx.app, target.trim())
            ?: AgentRepo.findBySession(ctx.app, target.trim())
}
