package com.autopilot.app.agent

import android.content.Context
import android.util.Log
import com.autopilot.app.data.AgentRepo
import com.autopilot.app.data.GroupRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

object GroupMessenger {

    const val MAIN_ID = "main"
    const val MAIN_NAME = "母智能体"

    private const val TAG = "GroupMsg"
    private const val MAX_WAKE = 12
    private const val AGENT_WAKE_MAX = 6
    private const val AGENT_WAKE_WINDOW_MS = 60_000L

    private val agentWakes = ConcurrentHashMap<String, MutableList<Long>>()

    data class Result(
        val ok: Boolean,
        val error: String = "",
        val msgType: String = "",
        val mentionNames: List<String> = emptyList(),
        val targetIds: List<String> = emptyList(),
        val woke: Int = 0,
        val wakeFailed: Int = 0
    )

    fun parseMentions(ctx: Context, groupId: String, content: String): List<Pair<String, String>> {
        val members = GroupRepo.members(ctx, groupId)
        if (members.isEmpty()) return emptyList()
        val names = members.map { it.second }.filter { it.isNotBlank() }.sortedByDescending { it.length }
        val out = mutableListOf<Pair<String, String>>()
        var i = 0
        while (i < content.length) {
            val c = content[i]
            if (c != '@' && c != '＠') { i++; continue }
            val rest = content.substring(i + 1)
            val hit = names.firstOrNull { rest.startsWith(it) }
            if (hit != null) {

                for (m in members.filter { it.second == hit }) {
                    if (out.none { it.first == m.first }) out.add(m.first to m.second)
                }
                i += 1 + hit.length
            } else {
                i++
            }
        }
        return out
    }

    suspend fun send(
        ctx: Context,
        groupId: String,
        senderId: String,
        senderType: String,
        content: String,
        asReport: Boolean = false,
        senderSession: String? = null,
        extraMentionIds: List<String> = emptyList(),
        filePath: String? = null,
        wake: Boolean = true
    ): Result = withContext(Dispatchers.IO) {
        val text = content.trim()
        if (text.isEmpty()) return@withContext Result(false, "E_EMPTY: 内容不能为空")
        if (groupId.isBlank()) return@withContext Result(false, "E_BAD_GROUP: 缺少 group_id")

        val members = GroupRepo.members(ctx, groupId)
        if (members.isEmpty()) return@withContext Result(false, "E_BAD_GROUP: 群不存在或没有成员")

        val isMain = senderId == MAIN_ID
        val isAgent = senderType == "AGENT" && !isMain

        if (isAgent) {
            if (members.none { it.first == senderId })
                return@withContext Result(false, "E_GROUP_DENIED: 你不在这个群里")
            if (GroupRepo.isMuted(ctx, groupId, senderId))
                return@withContext Result(false, "E_GROUP_MUTED: 你已被群主禁言，不能发言")
        }

        val mentions = parseMentions(ctx, groupId, text)
        val extra = extraMentionIds.filter { id -> members.any { it.first == id } }
        val mentionIds = (mentions.map { it.first } + extra).distinct()

        val type = when {
            asReport -> "REPORT"
            filePath != null -> "FILE"
            else -> "BROADCAST"
        }
        Log.d(TAG, "[IN] gid=$groupId type=$type from=$senderId/$senderType mentions=${mentions.map { it.second }}")

        val saved = GroupRepo.send(ctx, groupId, senderId, if (isMain) "AGENT" else senderType,
            text, type, mentionIds, filePath)
        if (!saved) return@withContext Result(false, "E_GROUP_DENIED: 群不存在或发送失败")

        val others = members.map { it.first }.filter { it != senderId }
        val targets = when {
            !wake -> emptyList()
            type == "REPORT" -> emptyList()
            mentionIds.isNotEmpty() -> mentionIds.filter { it != senderId }
            senderType == "USER" || isMain -> others
            else -> emptyList()
        }.distinct().take(MAX_WAKE)

        var shouldWake = targets.isNotEmpty() && type != "REPORT"
        if (shouldWake && senderType == "AGENT" && !isMain) {

            shouldWake = allowAgentWake(groupId)
            if (!shouldWake) Log.d(TAG, "[WAKE] 智能体唤醒超出每分钟限额，仅入库不唤醒")
        }

        var woke = 0
        var failed = 0
        if (shouldWake) {
            val senderName = when {
                isMain -> MAIN_NAME
                senderType == "USER" -> "用户"
                else -> AgentRepo.findById(ctx, senderId)?.name ?: senderId
            }
            val groupName = GroupRepo.groupName(ctx, groupId)
            val chain = if (senderType == "USER") listOf("user")
                else listOfNotNull(senderSession?.takeIf { it.isNotBlank() } ?: senderId)
            val wakeText = buildString {
                append("[群聊] 群「$groupName」($groupId) 里 $senderName 说：\n")
                append(text)
                append("\n\n")
                if (mentionIds.isNotEmpty()) append("你被点名了。")
                append("请只回复一次。回复时必须调用 group.send(group_id=\"$groupId\", content=\"你的回复\") 把话发到群里，")
                append("不要只在私聊里回答；需要点名其他人时，直接在正文里写 @名字 即可。")
            }
            for (id in targets) {
                try {
                    val roleTask = GroupRepo.memberTask(ctx, groupId, id)
                    val personal = if (roleTask.isNullOrBlank()) wakeText else buildString {
                        append(wakeText)
                        append("\n你在本群的分工：")
                        append(roleTask)
                        append("\n请结合分工回答，不要重复其他人的内容。")
                    }
                    AgentRuntime.wake(ctx, id, personal, chain, senderType == "AGENT" && !isMain)
                    woke++
                    Log.d(TAG, "[WAKE] ok agent=$id type=$type")
                } catch (e: Exception) {
                    failed++
                    Log.w(TAG, "[WAKE] fail agent=$id err=${e.message}")
                }
            }
        }

        Log.d(TAG, "[OUT] gid=$groupId type=$type mentions=${mentionIds.size} targets=${targets.size} woke=$woke failed=$failed")
        Result(true, msgType = type, mentionNames = mentions.map { it.second },
            targetIds = targets, woke = woke, wakeFailed = failed)
    }

    private fun allowAgentWake(groupId: String): Boolean = synchronized(agentWakes) {
        val now = System.currentTimeMillis()
        val list = agentWakes.getOrPut(groupId) { mutableListOf() }
        list.removeAll { now - it > AGENT_WAKE_WINDOW_MS }
        if (list.size >= AGENT_WAKE_MAX) false
        else { list.add(now); true }
    }

    fun describe(r: Result): String = when {
        !r.ok -> r.error
        r.msgType == "REPORT" -> "已提交汇报（全群可见）"
        r.targetIds.isEmpty() -> "已发送（${r.msgType}，未点名，未打扰其他人）"
        r.woke > 0 -> "已发送（${r.msgType}，点名 ${r.mentionNames.size} 人，唤醒 ${r.woke} 人）"
        r.wakeFailed > 0 -> "已发送（${r.msgType}），但 ${r.wakeFailed} 人唤醒失败（检查其唤醒策略/暂停状态）"
        else -> "已发送（${r.msgType}）"
    }
}
