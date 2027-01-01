package com.autopilot.app.ai

import com.autopilot.app.data.InteractionMode
import com.autopilot.app.data.Store
import com.autopilot.app.tools.ToolContext
import com.autopilot.app.tools.ToolRegistry
import org.json.JSONObject
import java.io.File

object ToolPolicy {

    private val CHAT_BASE = setOf(
        "memory.save", "memory.read", "memory.delete", "memory.temp", "memory.search_chats",
        "sys.list_available_tools", "sys.compress_history",
        "ui.table", "ui.chart", "ui.view", "user.ask"
    )

    private val CHAT_WEB = setOf("web.search", "paid_search", "web.fetch", "net.get")

    private val WORK_FILE_READ = setOf("file.read", "file.info", "file.search", "file.glob", "file.grep")
    private val WORK_FILE_WRITE = setOf("file.write", "file.edit", "file.copy", "file.move", "file.delete", "file.mkdir", "file.zip", "file.unzip")
    private val WORK_FILE_ALL = WORK_FILE_READ + WORK_FILE_WRITE + "file.present"

    private val WORK_ALLOWED = setOf(
        // 文件（工作区读写 + 外部只读）
        "file.read", "file.write", "file.edit", "file.copy", "file.move", "file.delete", "file.mkdir",
        "file.zip", "file.unzip", "file.info", "file.search", "file.glob", "file.grep", "file.present",
        // 联网只读
        "web.search", "paid_search", "web.fetch", "net.get",
        // 文本与数据处理
        "text.base64", "text.concat", "text.hash", "text.json_get", "text.regex_run", "text.urlcode",
        "text.classify", "text.codegen", "text.codexplain", "text.generate", "text.keywords", "text.polish",
        "text.regexgen", "text.sentiment", "text.summary", "text.translate",
        // 记忆、日记、待办、目标、会话检索
        "memory.save", "memory.read", "memory.delete", "memory.temp", "memory.search_chats",
        "diary.write", "diary.list", "diary.read", "diary.update", "diary.delete", "diary.clear",
        "todo.write", "goal.create", "goal.get", "goal.update",
        "chat.event_read", "chat.event_search", "chat.event_trace",
        // 可视化、追问、模型协作、技能
        "ui.table", "ui.chart", "ui.view", "user.ask", "ai.ask_model", "ocr.scan", "skill.load",
        // 基础流程
        "logic.log", "logic.setvar", "logic.throw", "logic.varop", "logic.wait",
        "info.time", "info.random",
        "sys.list_available_tools", "sys.compress_history"
    )

    fun allowedIds(mode: InteractionMode = Store.interactionMode()): Set<String> = when (mode) {
        InteractionMode.CHAT -> {
            val s = LinkedHashSet<String>(CHAT_BASE)
            if (Store.isChatOnlyAdv()) s.addAll(Store.chatOnlyTools())
            if (Store.webSearchOn()) s.addAll(CHAT_WEB)
            s
        }
        InteractionMode.WORK -> WORK_ALLOWED
        InteractionMode.FULL -> {
            ToolRegistry.init()
            ToolRegistry.all().map { it.id }.toSet()
        }
    }

    fun isAllowed(id: String, mode: InteractionMode = Store.interactionMode()): Boolean =
        id in allowedIds(mode)

    fun denyMessage(mode: InteractionMode, id: String): String = when (mode) {
        InteractionMode.CHAT ->
            "工具 $id 在「对话模式」不可用。对话模式只开放聊天、记忆、可视化卡片；开启联网搜索后开放搜索与网页读取。如确需此能力，请让用户点击输入框上方的模式胶囊，切换到「工作模式」或「完全模式」。"
        InteractionMode.WORK ->
            "工具 $id 在「工作模式」不可用。工作模式只能在指定工作区内读写/修改文件；可使用联网只读、文本处理、记忆、日记、待办与可视化；无障碍、Shizuku、Shell、Termux、JS 脚本、子智能体、工作流、定时任务、设备与系统设置已禁用。如确需使用，请让用户切换到「完全模式」。"
        InteractionMode.FULL -> ""
    }

    data class Prepared(val allowed: Boolean, val params: JSONObject, val error: String = "")

    private fun deny(msg: String) = Prepared(false, JSONObject(), msg)

    private fun canonical(f: File): File? = try { f.canonicalFile } catch (_: Exception) { null }

    private fun inside(root: File, target: File): Boolean {
        val r = root.path.trimEnd(File.separatorChar)
        val t = target.path.trimEnd(File.separatorChar)
        return t == r || t.startsWith(r + File.separator)
    }

    private fun resolve(root: File, raw: String): File {
        val s = raw.trim()
        val f = File(s)
        return if (f.isAbsolute) f else File(root, s)
    }

    private fun setPath(out: JSONObject, key: String, f: File) {
        out.put(key, f.path)
    }

    /**
     * 工作模式参数规范化与工作区路径守卫：
     * - 相对路径一律解析到工作区根；
     * - 文件修改类工具的目标必须在工作区内（canonical 后判断，防 ../ 与软链接逃逸）；
     * - 读取类允许读取工作区外文件，但若是相对路径也按工作区解析。
     */
    fun prepareArgs(mode: InteractionMode, realId: String, params: JSONObject, ctx: ToolContext): Prepared {
        if (mode != InteractionMode.WORK) return Prepared(true, params)
        if (realId !in WORK_FILE_ALL) return Prepared(true, params)

        val wsRaw = Store.workWorkspace()
        val root = if (wsRaw.isBlank()) null else canonical(File(wsRaw))
        if (root == null || !root.isDirectory) {
            return deny("工作模式的工作区未设置或已不存在（当前：${wsRaw.ifBlank { "未设置" }}）。请让用户在输入框上方重新选择「工作模式」并挑选工作区，或在 设置 → 工作区 中设置。")
        }

        val out = JSONObject(params.toString())

        if (realId == "file.present") {
            val raw = ctx.substitute(params.optString("paths", ""))
            val lines = raw.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
            val resolved = ArrayList<String>()
            for (line in lines) {
                val f = canonical(resolve(root, line)) ?: return deny("路径无法解析：$line")
                if (!inside(root, f)) {
                    return deny("工作模式只能交付工作区内的文件，已拒绝外部路径：$line。工作区：${root.path}")
                }
                resolved.add(f.path)
            }
            out.put("paths", resolved.joinToString("\n"))
            return Prepared(true, out)
        }

        fun single(key: String, mustInside: Boolean, defaultToRoot: Boolean = false): String? {
            val raw = ctx.substitute(params.optString(key, "")).trim()
            if (raw.isEmpty() && defaultToRoot) {
                out.put(key, root.path)
                return null
            }
            if (raw.isEmpty()) return null
            val f = canonical(resolve(root, raw)) ?: return "路径无法解析：$raw"
            if (mustInside && !inside(root, f)) {
                return "工作模式禁止在工作区外执行写入/修改/删除/移动操作：$raw\n当前工作区：${root.path}\n（读取外部文件可以只读；修改请把文件放入工作区，或让用户切到「完全模式」）"
            }
            out.put(key, f.path)
            return null
        }

        when (realId) {
            "file.read", "file.info" -> {
                single("path", mustInside = false)
            }
            "file.write", "file.edit", "file.delete", "file.mkdir" -> {
                single("path", mustInside = true)?.let { return deny(it) }
            }
            "file.search", "file.glob", "file.grep" -> {
                single("dir", mustInside = false, defaultToRoot = true)?.let { return deny(it) }
            }
            "file.copy" -> {
                single("src", mustInside = false)?.let { return deny(it) }
                single("dst", mustInside = true)?.let { return deny(it) }
            }
            "file.move" -> {
                single("src", mustInside = true)?.let { return deny(it) }
                single("dst", mustInside = true)?.let { return deny(it) }
            }
            "file.zip", "file.unzip" -> {
                single("src", mustInside = false)?.let { return deny(it) }
                single("dst", mustInside = true)?.let { return deny(it) }
            }
        }
        return Prepared(true, out)
    }
}
