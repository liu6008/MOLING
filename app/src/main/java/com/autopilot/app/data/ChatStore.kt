package com.autopilot.app.data

import android.content.Context
import com.autopilot.app.ai.LlmClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

object ChatStore {

    data class Msg(
        val role: String,
        val content: String,
        val toolCallId: String = "",
        val toolCalls: List<LlmClient.ToolCall> = emptyList(),

        val isSummary: Boolean = false,

        val time: Long = 0L,

        /** 聊天内可视化数据（规范化 JSON）；只挂在 role=tool 的消息上，不进入 LLM 上下文。 */
        val uiBlock: String = ""
    )

    data class Conversation(
        val id: String,
        var title: String,
        var time: Long,
        val messages: MutableList<Msg>,
        var pinned: Boolean = false
    )

    private const val PREFS = "autopilot_store"
    private const val KEY_ACTIVE = "active_conv_id"

    const val SUMMARY_MARK = "【更早对话摘要】"

    private fun dir(ctx: Context): File =
        File(ctx.applicationContext.filesDir, "chat").apply { mkdirs() }

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun newId(): String = UUID.randomUUID().toString().replace("-", "").substring(0, 12)

    fun activeId(ctx: Context): String {
        val cur = sp(ctx).getString(KEY_ACTIVE, null)
        if (!cur.isNullOrBlank()) return cur
        val id = newId()
        sp(ctx).edit().putString(KEY_ACTIVE, id).apply()
        return id
    }

    fun setActive(ctx: Context, id: String) =
        sp(ctx).edit().putString(KEY_ACTIVE, id).apply()

    fun newConversation(ctx: Context): Conversation {
        val conv = Conversation(newId(), "新对话", System.currentTimeMillis(), mutableListOf())
        setActive(ctx, conv.id)
        return conv
    }

    fun fileOf(ctx: Context, id: String) = File(dir(ctx), "conv_$id.json")

    private const val MAX_FILE_BYTES = 1_500_000L

    fun load(ctx: Context, id: String): Conversation? {
        return try {
            val f = fileOf(ctx, id)
            if (!f.exists()) return null
            if (f.length() > MAX_FILE_BYTES) {

                val bak = File(dir(ctx), "conv_$id.bak")
                try { f.renameTo(bak) } catch (_: Exception) { try { f.delete() } catch (_: Exception) {} }
                return null
            }
            parse(f.readText())
        } catch (e: Exception) { null }
    }

    fun loadActive(ctx: Context): Conversation {
        val id = activeId(ctx)
        return load(ctx, id) ?: Conversation(id, "新对话", System.currentTimeMillis(), mutableListOf())
    }

    suspend fun list(ctx: Context): List<Conversation> = withContext(Dispatchers.IO) {
        val files = dir(ctx).listFiles { f -> f.name.startsWith("conv_") && f.name.endsWith(".json") }
            ?: return@withContext emptyList()
        files.mapNotNull { f ->
            try {

                if (f.length() > MAX_FILE_BYTES) return@mapNotNull null
                val raf = java.io.RandomAccessFile(f, "r")
                try {
                    val head = ByteArray(minOf(f.length(), 4096L).toInt())
                    raf.readFully(head)
                    val prefix = String(head, Charsets.UTF_8)
                    val id = extractJsonStr(prefix, "id") ?: f.name.removePrefix("conv_").removeSuffix(".json")
                    val title = extractJsonStr(prefix, "title") ?: "对话"
                    val time = extractJsonLong(prefix, "time") ?: f.lastModified()
                    val pinned = extractJsonBool(prefix, "pinned")
                    Conversation(id, title, time, mutableListOf(), pinned)
                } finally { raf.close() }
            } catch (e: Exception) { null }
        }.sortedByDescending { it.time }
    }

    @Synchronized
    fun save(ctx: Context, conv: Conversation) {
        if (conv.messages.isEmpty()) return
        conv.time = System.currentTimeMillis()

        writeAtomic(fileOf(ctx, conv.id), toJson(conv).toString())
    }

    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        try {
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(f)) { tmp.delete() }
        } catch (_: Exception) {
            try { tmp.delete() } catch (_: Exception) {}
        }
    }

    @Synchronized
    fun append(ctx: Context, id: String, msg: Msg, title: String? = null) {
        val conv = load(ctx, id) ?: Conversation(id, title ?: "新对话", System.currentTimeMillis(), mutableListOf())
        if (title != null && conv.title == "新对话") conv.title = title
        conv.messages.add(msg)
        save(ctx, conv)
    }

    private fun extractJsonStr(prefix: String, key: String): String? {
        val idx = prefix.indexOf("\"$key\"")
        if (idx < 0) return null
        val v = prefix.indexOf('"', idx + key.length + 2)
        if (v < 0) return null
        val e = prefix.indexOf('"', v + 1)
        if (e < 0) return null
        return prefix.substring(v + 1, e)
    }

    private fun extractJsonBool(prefix: String, key: String): Boolean {
        val idx = prefix.indexOf("\"$key\"")
        if (idx < 0) return false

        val rest = prefix.substring(idx + key.length + 3)
        return rest.trimStart().startsWith("true")
    }

    private fun extractJsonLong(prefix: String, key: String): Long? {
        val idx = prefix.indexOf("\"$key\"")
        if (idx < 0) return null
        val rest = prefix.substring(idx + key.length + 2)
        val m = Regex("""[+-]?\d+""").find(rest)
        return m?.value?.toLongOrNull()
    }

    fun delete(ctx: Context, id: String) {

        try { fileOf(ctx, id).delete() } catch (_: Exception) {}
        try { File(dir(ctx), "conv_$id.bak").delete() } catch (_: Exception) {}
        try { File(dir(ctx), "conv_$id.json.tmp").delete() } catch (_: Exception) {}
    }

    @Synchronized
    fun saveMeta(ctx: Context, id: String, title: String? = null, pinned: Boolean? = null) {
        try {
            val f = fileOf(ctx, id)
            if (!f.exists() || f.length() > MAX_FILE_BYTES) return
            var s = f.readText()
            if (title != null) {
                val t = JSONObject.quote(title)
                s = if (Regex("\"title\"\\s*:\\s*\"[^\"]*\"").containsMatchIn(s))
                    s.replace(Regex("\"title\"\\s*:\\s*\"[^\"]*\""), "\"title\":$t")
                else
                    s.replaceFirst("\"messages\"", "\"title\":$t,\"messages\"")
            }
            if (pinned != null) {
                val p = if (pinned) "true" else "false"
                s = if (Regex("\"pinned\"\\s*:\\s*(true|false)").containsMatchIn(s))
                    s.replace(Regex("\"pinned\"\\s*:\\s*(true|false)"), "\"pinned\":$p")
                else

                    s.replaceFirst("\"messages\"", "\"pinned\":$p,\"messages\"")
            }

            writeAtomic(f, s)
        } catch (_: Exception) {}
    }

    private fun parse(text: String): Conversation {
        val o = JSONObject(text)
        val conv = Conversation(o.optString("id"), o.optString("title", "对话"), o.optLong("time"), mutableListOf(), o.optBoolean("pinned", false))
        val arr = o.optJSONArray("messages")
        if (arr != null) for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val tcs = mutableListOf<LlmClient.ToolCall>()
            val tca = m.optJSONArray("tool_calls")
            if (tca != null) for (j in 0 until tca.length()) {
                val tc = tca.getJSONObject(j)
                tcs.add(LlmClient.ToolCall(tc.optString("id"), tc.optString("name"), tc.optString("arguments")))
            }
            val content = m.optString("content")

            val isSummary = m.optBoolean("isSummary", false)
            conv.messages.add(Msg(
                m.optString("role"), content, m.optString("tool_call_id", ""), tcs, isSummary,
                m.optLong("time", 0L), m.optString("ui_block", "")
            ))
        }
        return conv
    }

    private fun toJson(conv: Conversation): JSONObject {
        val o = JSONObject()
        o.put("id", conv.id); o.put("title", conv.title); o.put("time", conv.time); o.put("pinned", conv.pinned)
        val arr = JSONArray()
        for (m in conv.messages) {
            val mo = JSONObject()
            mo.put("role", m.role); mo.put("content", m.content)
            if (m.time > 0) mo.put("time", m.time)
            if (m.isSummary) mo.put("isSummary", true)
            if (m.toolCallId.isNotEmpty()) mo.put("tool_call_id", m.toolCallId)
            if (m.uiBlock.isNotEmpty()) mo.put("ui_block", m.uiBlock)
            if (m.toolCalls.isNotEmpty()) {
                val tcs = JSONArray()
                for (tc in m.toolCalls) {

                    val args = if (tc.arguments.length > 12000)
                        JSONObject().put("_truncated", true)
                            .put("_note", "参数过大，历史记录中已省略，请重新分块生成").toString()
                    else tc.arguments
                    tcs.put(JSONObject().put("id", tc.id).put("name", tc.name).put("arguments", args))
                }
                mo.put("tool_calls", tcs)
            }
            arr.put(mo)
        }
        o.put("messages", arr)
        return o
    }
}
