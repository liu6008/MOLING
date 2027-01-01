package com.autopilot.app.ai

import android.content.Context
import com.autopilot.app.data.ModelConfig
import com.autopilot.app.data.ToolResult
import com.autopilot.app.tools.ToolContext
import com.autopilot.app.tools.ToolRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

object AgentLoop {

    private const val MAX_ITERATIONS = 20

    private const val FAIL_LIMIT = 8

    private const val MAX_RESULT_LENGTH = 30000

    private const val DEFAULT_TOOL_TIMEOUT_SEC = 300L
    private const val MAX_TOOL_TIMEOUT_SEC = 3600L

    private const val FOLD_MARK = "【上下文已折叠】"

    private val runningFlag = java.util.concurrent.atomic.AtomicBoolean(false)
    var isRunning
        get() = runningFlag.get()
        set(value) { runningFlag.set(value) }
    @Volatile var isPaused = false
        private set
    @Volatile var currentTask = ""

    @Volatile var liveActive = false
    @Volatile var liveTurn = 0
    @Volatile var liveMax = 0
    @Volatile var liveTools = 0
    @Volatile var liveCtxChars = 0
    @Volatile var liveStartMs = 0L

    @Volatile var livePromptTokens = 0
    @Volatile var liveCacheHit = 0
    @Volatile var liveCacheKnown = false
        private set

    @Volatile var compressRequested = false

    data class CompressResult(
        val keep: List<LlmClient.Msg>,
        val summary: String,
        val beforeChars: Int,
        val afterChars: Int,
        val removedCount: Int
    )

    private val stopFlag = AtomicBoolean(false)
    private val pauseLock = Object()
    @Volatile private var runJob: Job? = null
    @Volatile var lastHardStopped = false
        private set

    interface AgentCallback {
        fun onThinking() {}
        fun onReasoning(text: String) {}
        fun onReasoningDelta(delta: String) {}
        fun onDelta(delta: String) {}
        fun onToolCall(toolName: String, args: String, callId: String = "") {}
        fun onToolResult(toolName: String, result: String, success: Boolean, toolCallId: String = "") {}
        fun onMessage(text: String) {}
        fun onError(error: String) {}
        fun onFinished() {}
        fun onPaused() {}
        fun onResumed() {}

        fun onCompressing() {}
    }

    fun pause() {
        if (isRunning && !isPaused) {
            isPaused = true
        }
    }

    fun resume() {
        if (isPaused) {
            isPaused = false
            synchronized(pauseLock) { pauseLock.notifyAll() }
        }
    }

    fun stop() {
        stopFlag.set(true)
        LlmClient.cancelCurrent()
        if (isPaused) {
            isPaused = false
            synchronized(pauseLock) { pauseLock.notifyAll() }
        }
    }

    /** 硬终止：取消当前协程、当前工具调用和所有挂起的 LLM 请求。 */
    fun abort() {
        lastHardStopped = true
        stopFlag.set(true)
        try { LlmClient.cancelAll() } catch (_: Exception) { try { LlmClient.cancelCurrent() } catch (_: Exception) {} }
        if (isPaused) {
            isPaused = false
            synchronized(pauseLock) { pauseLock.notifyAll() }
        }
        runJob?.cancel()
    }

    @Suppress("UNUSED_PARAMETER")
    private suspend fun slideHistory(
        history: List<LlmClient.Msg>,
        maxRounds: Int,
        model: ModelConfig,
        ctx: Context,
        callback: AgentCallback
    ): Pair<List<LlmClient.Msg>, String> {
        if (history.isEmpty()) return history to ""

        if (com.autopilot.app.data.Store.compressOff()) return history to ""

        val forceCompress = AgentLoop.compressRequested
        AgentLoop.compressRequested = false
        val r = doCompress(history, maxRounds, model, forceCompress)

        if (r == null) return history to ""
        withContext(Dispatchers.Main) { callback.onCompressing() }
        return r.keep to r.summary
    }

    private suspend fun doCompress(
        history: List<LlmClient.Msg>,
        maxRounds: Int,
        model: ModelConfig,
        force: Boolean
    ): CompressResult? {
        if (history.isEmpty()) {
            com.autopilot.app.core.AppLogger.log("Agent", "自动压缩未触发：历史为空")
            return null
        }
        if (com.autopilot.app.data.Store.compressOff()) {
            com.autopilot.app.core.AppLogger.log("Agent", "自动压缩未触发：压缩总开关已关闭")
            return null
        }

        var rounds = 0
        var cut = -1
        for (i in history.indices.reversed()) {
            if (history[i].role == "user") {
                rounds++
                if (rounds > maxRounds) { cut = i + 1; break }
            }
        }

        if (cut <= 0 && force) {
            if (history.size <= 1) {
                com.autopilot.app.core.AppLogger.log("Agent", "压缩未触发：历史仅剩 1 条，强制压缩也回绝")
                return null
            }
            val totalChars = history.sumOf { fullText(it).length }
            if (totalChars <= 0) {
                com.autopilot.app.core.AppLogger.log("Agent", "压缩未触发：历史无文本内容")
                return null
            }
            var acc = 0
            var i = 0
            while (i < history.size && acc < totalChars / 2) { acc += fullText(history[i]).length; i++ }
            cut = i.coerceIn(1, history.size - 1)
        }
        if (cut <= 0) {
            com.autopilot.app.core.AppLogger.log("Agent", "压缩未触发：历史在窗口内（切分点≤0）")
            return null
        }

        cut = safeCut(history, cut)
        if (cut <= 0) {
            com.autopilot.app.core.AppLogger.log("Agent", "压缩跳过：配对保护后切分点为 0")
            return null
        }
        val old = history.subList(0, cut)

        val oldText = old.filter { !it.isSummary && !it.content.startsWith(FOLD_MARK) }
            .joinToString(" ") { fullText(it) }
        val threshold = com.autopilot.app.data.Store.compressThreshold()
        if (!force && oldText.length < threshold) {

            com.autopilot.app.core.AppLogger.log("Agent", "自动压缩未触发：旧历史 ${oldText.length} 字符 < 阈值 $threshold 字符")
            return null
        }

        if (oldText.length < 100) {
            com.autopilot.app.core.AppLogger.log("Agent", "压缩跳过：切出内容不足 100 字符（${oldText.length}），避免空摘要")
            return null
        }
        val keep = history.subList(cut, history.size).toList()
        val afterText = keep.joinToString(" ") { fullText(it) }

        com.autopilot.app.core.AppLogger.log("Agent",
            "压缩前备份（可回滚）：删除 ${old.size} 条消息，原文片段=${oldText.take(200)}")
        val summary = if (com.autopilot.app.data.Store.gentleCompress()) {
            try {
                val sum = compressWithApi(old, model)
                if (sum.isNotBlank()) sum
                else buildHistorySummary(old)
            } catch (e: Exception) {
                com.autopilot.app.core.AppLogger.log("Agent", "温柔压缩失败，回退本地规则压缩: ${e.message}")
                buildHistorySummary(old)
            }
        } else buildHistorySummary(old)
        return CompressResult(
            keep = keep,
            summary = summary,
            beforeChars = oldText.length,
            afterChars = afterText.length,
            removedCount = old.size
        )
    }

    private fun applyToolResultWindow(messages: MutableList<LlmClient.Msg>, keep: Int) {

        if (keep <= 0) return
        val toolIdx = messages.indices.filter { messages[it].role == "tool" }
        if (toolIdx.size <= keep) return
        val expire = toolIdx.dropLast(keep)
        var folded = 0
        for (i in expire) {
            val m = messages[i]
            if (m.content.startsWith(FOLD_MARK)) continue
            if (m.content.length <= 60) continue
            messages[i] = m.copy(
                content = FOLD_MARK + "该工具结果已过期，原始输出 ${m.content.length} 字符已从上下文移除；" +
                        "如需最新内容请重新调用对应工具。"
            )
            folded++
        }
        if (folded > 0) {
            com.autopilot.app.core.AppLogger.log("Agent", "工具结果滑动窗口：折叠 $folded 条过期结果，保留最近 $keep 条")
        }
    }

    private fun meterLine(
        messages: List<LlmClient.Msg>,
        turn: Int,
        max: Int,
        startMs: Long
    ): String {
        val chars = ctxChars(messages)
        val tokens = chars / 2
        val sec = ((System.currentTimeMillis() - startMs) / 1000).coerceAtLeast(0)
        val time = if (sec >= 60) "${sec / 60} 分 ${sec % 60} 秒" else "${sec} 秒"
        val thr = com.autopilot.app.data.Store.compressThreshold()
        return "\n\n[状态] 第 $turn/$max 回合 · 上下文 $chars 字符（约 $tokens tokens，压缩阈值 $thr）· 已用 $time"
    }

    private fun ctxChars(msgs: List<LlmClient.Msg>): Int {
        var n = 0
        for (m in msgs) {
            n += m.content.length
            for (tc in m.toolCalls) n += tc.name.length + tc.arguments.length
        }
        return n
    }

    private fun fullText(m: LlmClient.Msg): String = buildString {
        append(m.content)
        m.toolCalls.forEach { tc ->
            append(" ")
            append(tc.name)
            append(" ")
            append(tc.arguments)
        }
    }.replace(Regex("\\s+"), " ")

    private fun safeCut(history: List<LlmClient.Msg>, rawCut: Int): Int {
        var cut = rawCut.coerceIn(0, history.size)

        while (cut < history.size && history[cut].role == "tool") cut++

        while (cut > 0 && cut <= history.size && history[cut - 1].role == "tool") cut--

        while (cut < history.size && history[cut].role == "tool") cut++
        return cut
    }

    suspend fun compressNow(ctx: Context): String {
        try {
            val conv = com.autopilot.app.data.ChatStore.loadActive(ctx)
            if (conv.messages.isEmpty()) return "当前没有可压缩的历史对话。"
            val all = com.autopilot.app.data.Store.getModels()
            val model = all.firstOrNull { it.id == com.autopilot.app.data.Store.defaultModelId() } ?: all.firstOrNull()
                ?: return "未配置任何模型，无法压缩。"
            val msgs = conv.messages.map {
                LlmClient.Msg(
                    role = it.role, content = it.content, toolCalls = it.toolCalls,
                    toolCallId = it.toolCallId, isSummary = it.isSummary
                )
            }
            val r = doCompress(msgs, com.autopilot.app.data.Store.maxRounds(), model, force = true)
            if (r == null) return "压缩未触发：历史已在窗口内，无需压缩。"

            val totalBefore = conv.messages.sumOf { chatText(it).length }

            val newList = mutableListOf<com.autopilot.app.data.ChatStore.Msg>()

            if (r.summary.isNotBlank()) {
                newList.add(com.autopilot.app.data.ChatStore.Msg(
                    role = "assistant", content = r.summary, isSummary = true
                ))
            }

            for (m in r.keep) {
                if (m.isSummary) continue
                newList.add(com.autopilot.app.data.ChatStore.Msg(m.role, m.content, m.toolCallId, m.toolCalls))
            }
            val totalAfter = newList.sumOf { chatText(it).length }

            val oldCount = conv.messages.size
            val newCount = newList.size
            if (newCount >= oldCount) {
                com.autopilot.app.core.AppLogger.log("Agent", "压缩自检未通过：条数未减少（$oldCount → $newCount），放弃本次压缩")
                return "压缩失败：自检未通过（压缩后条数未减少），已放弃，未改动任何数据。"
            }
            if (totalAfter >= totalBefore) {
                com.autopilot.app.core.AppLogger.log("Agent", "压缩自检未通过：体积未减小（$totalBefore → $totalAfter），放弃本次压缩")
                return "压缩失败：体积未减小（总字符 $totalBefore → $totalAfter），已放弃，未改动任何数据。"
            }
            conv.messages.clear()
            conv.messages.addAll(newList)
            com.autopilot.app.data.ChatStore.save(ctx, conv)

            val verified = com.autopilot.app.data.ChatStore.loadActive(ctx)
            val effective = verified.messages.size < oldCount
            com.autopilot.app.core.AppLogger.log("Agent",
                "压缩完成：总字符 $totalBefore → $totalAfter（上下文副本 ${r.beforeChars} → ${r.afterChars}），删除 ${r.removedCount} 条，落盘后 ${verified.messages.size} 条，自检${if (effective) "通过" else "未通过"}")

            return "已压缩：总字符 $totalBefore → $totalAfter，删除 ${r.removedCount} 条消息，自检${if (effective) "通过" else "未通过"}。摘要已存入上下文。"
        } catch (e: Exception) {
            com.autopilot.app.core.AppLogger.log("Agent", "立即压缩失败: ${e.message}")
            return "压缩失败：${e.message}"
        }
    }

    private fun chatText(m: com.autopilot.app.data.ChatStore.Msg): String = buildString {
        append(m.content)
        m.toolCalls.forEach { tc ->
            append(" "); append(tc.name); append(" "); append(tc.arguments)
        }
    }.replace(Regex("\\s+"), " ")

    private suspend fun compressWithApi(old: List<LlmClient.Msg>, curModel: ModelConfig): String {
        val prompt = com.autopilot.app.data.Store.compressPrompt()
            .ifBlank { com.autopilot.app.data.Store.DEFAULT_COMPRESS_PROMPT }
        val modelId = com.autopilot.app.data.Store.compressModelId()
        val cfg = if (modelId.isNotBlank()) {
            com.autopilot.app.data.Store.getModels().firstOrNull { it.id == modelId } ?: curModel
        } else curModel

        val text = old.filter { isCompressible(it) }
            .joinToString("\n") { m ->
                val who = when (m.role) {
                    "user" -> "用户"
                    "assistant" -> "助手"
                    else -> m.role
                }
                "$who：${m.content.trim()}"
            }
            .let { if (it.length > 24000) it.take(24000) + "…" else it }
        val msgs = listOf(
            LlmClient.Msg("system", prompt),
            LlmClient.Msg("user", "以下是历史对话：\n\n$text")
        )
        return try {
            val out = LlmClient.chat(cfg, msgs).trim()

            if (out.isBlank()) "" else out.take(500)
        } catch (_: Exception) { "" }
    }

    private fun isCompressible(m: LlmClient.Msg): Boolean {
        if (m.isSummary) return false
        val c = m.content
        if (c.startsWith(FOLD_MARK)) return false
        if (m.role == "assistant" && c.startsWith("[思考]")) return false
        return m.role == "user" || m.role == "assistant"
    }

    private fun buildHistorySummary(old: List<LlmClient.Msg>): String {
        val parts = mutableListOf<String>()

        val perMsg = com.autopilot.app.data.Store.summaryCharsPerMsg()
        val maxMsgs = com.autopilot.app.data.Store.summaryMaxMsgs()
        for (m in old) {
            if (!isCompressible(m)) continue
            val t = m.content.replace(Regex("\\s+"), " ").trim()
            if (t.isBlank()) continue

            val who = if (m.role == "user") "用户" else "助手"
            val body = if (t.length > perMsg) t.take(perMsg) + "…" else t
            parts.add("$who：$body")
            if (parts.size >= maxMsgs) break
        }

        return if (parts.isEmpty()) "" else com.autopilot.app.data.ChatStore.SUMMARY_MARK + parts.joinToString("；") + "。"
    }

    suspend fun run(
        userInput: String,
        history: List<LlmClient.Msg>,
        model: ModelConfig,
        ctx: Context,
        callback: AgentCallback,
        deepThinking: Boolean = false,
        reasoningEffort: String = "medium",
        webSearch: Boolean = false,
        userImageB64: String? = null,
        userImageB64s: List<String> = emptyList()
    ): List<LlmClient.Msg> = withContext(Dispatchers.IO) {

        var waitCount = 0
        while (isRunning && waitCount < 40) {
            stopFlag.set(true)
            if (isPaused) {
                isPaused = false
                synchronized(pauseLock) { pauseLock.notifyAll() }
            }
            try { Thread.sleep(50) } catch (_: Exception) {}
            waitCount++
        }
        if (isRunning) {

            withContext(Dispatchers.Main) { callback.onError("上一个任务仍在执行，请稍后再试") }
            return@withContext emptyList()
        }

        if (!runningFlag.compareAndSet(false, true)) {
            withContext(Dispatchers.Main) { callback.onError("上一个任务仍在执行，请稍后再试") }
            return@withContext emptyList()
        }
        isPaused = false
        stopFlag.set(false)
        lastHardStopped = false
        runJob = currentCoroutineContext()[Job]
        currentTask = userInput.take(40)

        ToolRegistry.init()

        try { ToolRegistry.verify() } catch (e: Exception) {
            withContext(Dispatchers.Main) { callback.onError("工具注册表异常: ${e.message}") }
            return@withContext emptyList()
        }

        try { com.autopilot.app.plugins.PluginManager.ensureLoaded(ctx) } catch (e: Exception) {
            com.autopilot.app.core.AppLogger.log("Agent", "插件加载异常(忽略，不影响内置工具): ${e.message}")
        }
        val messages = mutableListOf<LlmClient.Msg>()

        val maxRounds = com.autopilot.app.data.Store.maxRounds()

        val liveHistory = try {
            val disk = com.autopilot.app.data.ChatStore.loadActive(ctx.applicationContext).messages
            val mapped = disk.map {

                val stamped = if (it.role == "user" && it.time > 0) {
                    "[${com.autopilot.app.core.TimeTag.full(it.time)}] ${it.content}"
                } else it.content
                LlmClient.Msg(
                    role = it.role, content = stamped, toolCalls = it.toolCalls,
                    toolCallId = it.toolCallId, isSummary = it.isSummary
                )
            }
            if (mapped.isNotEmpty() && mapped.last().role == "user") mapped.dropLast(1) else mapped
        } catch (e: Exception) {
            com.autopilot.app.core.AppLogger.log("Agent", "实时读取历史失败，回退入参快照: ${e.message}")
            history
        }
        val (historyWin, historySummary) = slideHistory(liveHistory, maxRounds, model, ctx.applicationContext, callback)

        if (historyWin.isEmpty()) com.autopilot.app.plugins.PluginManager.resetBootstrapCounter()

        val showBootstrapLesson = historyWin.isEmpty() && !com.autopilot.app.data.Store.isPluginLazy()

        val mode = com.autopilot.app.data.Store.interactionMode()
        val allowedIds = com.autopilot.app.ai.ToolPolicy.allowedIds(mode)
        val chatOnlyOn = mode == com.autopilot.app.data.InteractionMode.CHAT

        val searchMode = !chatOnlyOn && com.autopilot.app.data.Store.isLazyTools()

        var sysPrompt = if (chatOnlyOn) {
            com.autopilot.app.ai.ChatOnlySupport.prompt(historySummary)
        } else PromptManager.systemPrompt(ctx, historySummary, bootstrapLesson = showBootstrapLesson, mode = mode, allowed = allowedIds)
        if (webSearch && "web.search" in allowedIds) {
            sysPrompt += "\n\n【联网模式已开启】你可以使用 web__search 工具搜索网页获取最新信息，也可以用 net__get 获取指定网页内容。需要实时信息（天气、新闻、价格等）时主动搜索。"
        }
        if (deepThinking) {
            val effortLabel = com.autopilot.app.data.Store.thinkEffortLabel(reasoningEffort)
            sysPrompt += "\n\n【深度思考已开启 · 思考强度：${effortLabel}】请仔细分析问题，分步推理，不要急于下结论；" +
                "思考强度为极低/低时尽量简洁，为高/极高时进行更全面、更深入的分析。"
        }

        if (com.autopilot.app.data.Store.jsEngineAuto() && "sys.js_engine" in allowedIds) {
            val cur = if (com.autopilot.app.data.Store.jsEngineChoice() == "quickjs") "QuickJS（现代）" else "Rhino（标准）"
            sysPrompt += "\n\n【引擎自选已开启】当前 JS 执行引擎为 $cur。你可以调用 sys.js_engine 工具自行切换（rhino/quickjs），下次执行 JS 脚本自动生效。"
        }

        if (com.autopilot.app.data.Store.compressAiDecide() && "sys.compress_history" in allowedIds) {
            sysPrompt += "\n\n【记忆压缩已授权】当对话历史很长时，你可以调用 sys.compress_history 压缩旧对话记忆以节省字符/上下文；压缩后旧对话原文会被摘要替换（摘要放在更早对话位置），之后你还可以用 sys.list_available_tools 查看当前可用工具。"
        }

        val foldAiOn = com.autopilot.app.data.Store.foldAiDecide()
        if (foldAiOn) {
            val curKeep = com.autopilot.app.data.Store.foldKeep()
            sysPrompt += "\n\n【折叠参数可调】你可以调用 tool__fold 调整上下文滑动窗口（工具结果保留最近多少条全文，更早的折叠成占位）。" +
                "当前保留最近 $curKeep 条（keep=0 表示不折叠，-1 恢复默认 5）；可随时查看、修改。"
        }

        if (historyWin.isNotEmpty() && !searchMode) {
            val toolNames = if (chatOnlyOn) {
                com.autopilot.app.ai.ChatOnlySupport.allowedTools()
                    .map { PromptManager.encodeToolId(it.id) }
            } else if (com.autopilot.app.data.Store.isToolRefresh()) {
                PromptManager.agentTools(allowedIds).map { PromptManager.encodeToolId(it.id) }
            } else null
            if (toolNames != null && toolNames.isNotEmpty()) {
                sysPrompt += "\n\n【当前可用工具】" + toolNames.joinToString("、")
            }
        }
        messages.add(LlmClient.Msg("system", sysPrompt))

        val sessionId = com.autopilot.app.data.ChatStore.activeId(ctx.applicationContext)
        val pinnedTools = ArrayList<Pair<String, Int>>(
            com.autopilot.app.data.Store.pinnedTools(sessionId).filter { it.first in allowedIds }
        )
        if (pinnedTools.isNotEmpty() && !chatOnlyOn) {
            sysPrompt += "\n\n【优先工具（你自己固定的，按优先级）】" +
                pinnedTools.sortedWith(compareBy({ it.second }, { it.first }))
                    .joinToString("、") { "${PromptManager.encodeToolId(it.first)}(优先级${it.second})" } +
                "\n它们已排在工具列表最前面并始终注入；可用 tool__pin 调整。"
            messages[0] = LlmClient.Msg("system", sysPrompt)
        }

        val cleanHistory = historyWin.filter { m ->
            !(m.role == "assistant" && m.content.startsWith("[思考]"))
        }
        messages.addAll(cleanHistory)

        val stampedUserInput = "[${com.autopilot.app.core.TimeTag.full()}] $userInput"
        messages.add(LlmClient.Msg("user", stampedUserInput, imageB64 = userImageB64, imageB64s = userImageB64s))

        val turnUserIdx = messages.size - 1

        val loadedTools = HashSet<String>(PromptManager.CORE_TOOL_IDS)
        if (sessionId.isNotBlank()) {
            loadedTools.addAll(com.autopilot.app.data.Store.loadedTools(sessionId))
        }

        loadedTools.retainAll(allowedIds)
        pinnedTools.forEach { loadedTools.add(it.first) }
        var tools: JSONArray = when {
            chatOnlyOn -> com.autopilot.app.ai.ChatOnlySupport.toolsJson()
            searchMode -> PromptManager.searchToolsJson(allowedIds, loadedTools, pinnedTools)
            else -> PromptManager.toolsJson(allowedIds)
        }
        val vars = mutableMapOf<String, String>()
        val toolCtx = ToolContext(
            app = ctx.applicationContext,
            vars = vars,
            log = { },
            modelId = model.id,

            agentId = null,
            sessionId = sessionId,
            depth = 0
        )

        var iteration = 0

        val runStartMs = System.currentTimeMillis()

        val toolFailCounts = HashMap<String, Int>()

        val pluginLazyOn = com.autopilot.app.data.Store.isPluginLazy()

        val maxIterations = com.autopilot.app.data.Store.maxRounds()

        liveTurn = 0
        liveMax = maxIterations
        liveTools = 0
        liveCtxChars = 0
        liveStartMs = runStartMs
        livePromptTokens = 0
        liveCacheHit = 0
        liveCacheKnown = false
        liveActive = true
        try {
            while (iteration < maxIterations) {
                if (stopFlag.get()) {
                    withContext(Dispatchers.Main) { callback.onMessage("（任务已停止）") }
                    break
                }

                if (isPaused) {
                    withContext(Dispatchers.Main) { callback.onPaused() }
                    synchronized(pauseLock) {
                        while (isPaused && !stopFlag.get()) {
                            try { pauseLock.wait(500) } catch (_: Exception) {}
                        }
                    }
                    if (stopFlag.get()) break
                    withContext(Dispatchers.Main) { callback.onResumed() }
                }

                iteration++
                liveTurn = iteration

                applyToolResultWindow(messages, com.autopilot.app.data.Store.foldKeep())

                liveCtxChars = ctxChars(messages)
                withContext(Dispatchers.Main) { callback.onThinking() }

                val resp = try {
                    LlmClient.chatStream(
                        model, messages, tools,
                        deepThinking = deepThinking,
                        reasoningEffort = reasoningEffort,
                        onDelta = { delta ->
                            callback.onDelta(delta)
                        },
                        onReasoningDelta = { delta ->
                            callback.onReasoningDelta(delta)
                        }
                    )
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) { callback.onError("AI 调用失败: ${e.message}") }
                    break
                }

                messages.add(LlmClient.Msg("assistant", resp.content, resp.toolCalls))

                if (resp.promptTokens > 0) livePromptTokens += resp.promptTokens
                if (resp.cacheHitTokens >= 0) {
                    liveCacheHit += resp.cacheHitTokens
                    liveCacheKnown = true
                }

                if (resp.toolCalls.isEmpty()) {

                    var fullText = resp.content
                    var finish = resp.finishReason
                    var cont = 0
                    while (finish == "length" && cont < 3 && !stopFlag.get()) {
                        cont++
                        withContext(Dispatchers.Main) {
                            callback.onMessage("（回答达到单次长度上限，正在自动续写第 $cont 段…）")
                        }
                        val contMessages = ArrayList(messages)
                        contMessages.add(LlmClient.Msg("user", "继续，从断点接着写，不要重复上文，不要重新开头，不要加说明。"))
                        val seg = StringBuilder()
                        val contResp = try {
                            LlmClient.chatStream(
                                model, contMessages, tools,
                                deepThinking = deepThinking,
                                reasoningEffort = reasoningEffort,
                                onDelta = { delta -> seg.append(delta) },
                                onReasoningDelta = { }
                            )
                        } catch (e: Exception) {
                            com.autopilot.app.core.AppLogger.log("Agent", "续写失败（保留已生成内容）: ${e.message}")
                            break
                        }
                        // 续写可能从开头重写或从断点重叠：合并重复前缀，只把真正新增的部分追加到当前气泡
                        val segText = seg.toString().ifEmpty { contResp.content }
                        val merged = mergeContinuation(fullText, segText)
                        if (merged.length > fullText.length && merged.startsWith(fullText)) {
                            val add = merged.substring(fullText.length)
                            withContext(Dispatchers.Main) { callback.onDelta(add) }
                        }
                        com.autopilot.app.core.AppLogger.log("Agent",
                            "自动续写第 $cont 段：原长=${fullText.length} 新段=${segText.length} 合并后=${merged.length}")
                        fullText = merged
                        finish = contResp.finishReason
                        if (contResp.toolCalls.isNotEmpty()) break
                    }
                    break
                }

                for (tc in resp.toolCalls) {
                    if (stopFlag.get()) break
                    withContext(Dispatchers.Main) { callback.onToolCall(tc.name, tc.arguments, tc.id) }
                    com.autopilot.app.core.AppLogger.log("Agent", "调用工具 ${tc.name} 参数=${tc.arguments.take(500)}")
                    val realToolId = PromptManager.decodeToolId(tc.name)
                    val result = when {

                        searchMode && tc.name == "tool__search" -> {
                            val args = try { JSONObject(tc.arguments) } catch (_: Exception) { JSONObject() }
                            val query = args.optString("query").trim()
                            val category = args.optString("category").trim().ifBlank { null }
                            val limit = args.optInt("limit", ToolSearch.DEFAULT_LIMIT)
                            val pool = PromptManager.agentTools(allowedIds)
                            val hits = ToolSearch.search(
                                query = query,
                                category = category,
                                limit = limit,
                                pool = pool
                            )
                            if (hits.isEmpty()) {
                                ToolResult.ok(
                                    "【Tool Search】没有找到与 \"$query\" 匹配的工具。请换更短的动作+对象重试，" +
                                        "例如“截图”“读取文件”“发送消息”；也可以 query 留空并指定 category 浏览分类。"
                                )
                            } else {
                                hits.forEach { loadedTools.add(it.tool.id) }

                                val bonus = LinkedHashSet<String>()
                                for (h in hits) {
                                    for (c in ToolBindings.companionsOf(h.tool.id, pool)) {
                                        if (c.id !in loadedTools) { loadedTools.add(c.id); bonus.add(c.id) }
                                    }
                                }
                                com.autopilot.app.data.Store.rememberLoadedTools(sessionId, loadedTools)

                                tools = PromptManager.searchToolsJson(allowedIds, loadedTools, pinnedTools)
                                val sb = StringBuilder()
                                sb.append("【Tool Search：\"$query\"】命中 ${hits.size} 个，完整参数定义已加入下一轮：\n")
                                hits.forEach { sb.append(ToolSearch.brief(it.tool)).append("\n") }
                                if (bonus.isNotEmpty()) {
                                    sb.append("【附赠·与命中工具绑定的配套工具（已一并加入下一轮，可直接调用）】\n")
                                    bonus.forEach { id -> pool.firstOrNull { it.id == id }?.let { c ->
                                        sb.append(ToolSearch.brief(c)).append("\n") } }
                                }
                                sb.append("下一步直接调用其中最适合的一个；参数以已注入的 Schema 为准，不要重复检索。")
                                ToolResult.ok(sb.toString())
                            }
                        }

                        (searchMode || pluginLazyOn) && tc.name == "tool__load" -> {
                            val args = try { JSONObject(tc.arguments) } catch (_: Exception) { JSONObject() }
                            val names = ArrayList<String>()
                            args.optString("name").trim().takeIf { it.isNotBlank() }?.let { names.add(it) }
                            args.optJSONArray("names")?.let { arr ->
                                for (i in 0 until arr.length()) {
                                    arr.optString(i).trim().takeIf { it.isNotBlank() }?.let { names.add(it) }
                                }
                            }
                            if (names.isEmpty()) {
                                ToolResult.ok("tool__load 需要一个工具名：参数 name=\"sys__click\"，或 names=[\"sys__click\",\"sys__swipe\"]。")
                            } else {
                                val sb = StringBuilder()
                                var okCount = 0

                                val pool = PromptManager.agentTools(allowedIds)
                                val bonus = LinkedHashSet<String>()
                                for (raw in names.distinct()) {
                                    val rid = PromptManager.decodeToolId(raw)
                                    if (rid !in allowedIds || pool.none { it.id == rid }) {
                                        sb.append("工具 \"$raw\" 在当前「${mode.label}」不可用。\n")
                                        continue
                                    }
                                    val manual = PromptManager.toolManual(raw)
                                    if (manual == null) {
                                        sb.append("未找到工具 \"$raw\"。\n")
                                    } else {
                                        loadedTools.add(rid)
                                        okCount++
                                        if (searchMode) {
                                            for (c in ToolBindings.companionsOf(rid, pool)) {
                                                if (c.id !in loadedTools) { loadedTools.add(c.id); bonus.add(c.id) }
                                            }
                                        }
                                        sb.append(manual).append("\n\n")
                                    }
                                }
                                if (okCount > 0 && bonus.isNotEmpty()) {
                                    sb.append("【附赠·与加载工具绑定的配套工具（已一并注入完整 Schema，可直接调用）】\n")
                                    bonus.forEach { id -> pool.firstOrNull { it.id == id }?.let { c ->
                                        sb.append("- ${PromptManager.encodeToolId(c.id)} ${
                                            com.autopilot.app.core.AppRuntimeStatus.decorateToolName(c.id, c.name)
                                        }：${com.autopilot.app.core.AppRuntimeStatus.decorateToolDesc(c.id, c.desc)}\n") } }
                                }
                                if (okCount > 0) {
                                    com.autopilot.app.data.Store.rememberLoadedTools(sessionId, loadedTools)
                                }
                                if (searchMode) tools = PromptManager.searchToolsJson(allowedIds, loadedTools, pinnedTools)
                                if (okCount == 0) {
                                    ToolResult.ok(sb.toString().ifBlank { "没有找到指定工具，请先 tool__search。" })
                                } else {
                                    ToolResult.ok(sb.toString().trim())
                                }
                            }
                        }

                        tc.name == "tool__fold" -> {
                            if (!foldAiOn) {
                                ToolResult.fail("用户未开启「允许模型自定义折叠参数」，不能改滑动窗口参数。如确需调整，请让用户在 设置 → 聊天与记忆 → 关于上下文 打开该开关。")
                            } else {
                                val args = try { JSONObject(tc.arguments) } catch (_: Exception) { JSONObject() }
                                val action = args.optString("action").trim().lowercase()
                                    .ifBlank { if (args.has("keep")) "set" else "show" }
                                val st = com.autopilot.app.data.Store
                                val cur = st.foldKeep()
                                val sb = StringBuilder()
                                fun desc(v: Int) = if (v == 0) "不折叠（保留全部工具结果）" else "保留最近 $v 条工具结果全文"
                                when (action) {
                                    "show", "get" -> sb.append("当前滚动窗口：${desc(cur)}；更早的会被折叠成占位。范围 0~100，默认 5。")
                                    "reset", "default" -> {
                                        st.setFoldKeep(5)
                                        sb.append("已恢复默认：${desc(5)}，下一回合起生效。")
                                    }
                                    else -> {
                                        if (!args.has("keep")) {
                                            sb.append("tool__fold 需要 keep 参数（0~100；0=不折叠；-1=恢复默认 5）。当前：${desc(cur)}")
                                        } else {
                                            val raw = args.optInt("keep", 5)
                                            val v = if (raw == -1) 5 else raw.coerceIn(0, 100)
                                            st.setFoldKeep(v)
                                            sb.append("已设置：${desc(v)}，下一回合起生效。")
                                        }
                                    }
                                }
                                ToolResult.ok(sb.toString().trim())
                            }
                        }

                        searchMode && tc.name == "tool__pin" -> {
                            val args = try { JSONObject(tc.arguments) } catch (_: Exception) { JSONObject() }
                            val action = args.optString("action").trim().lowercase().ifBlank { "list" }
                            val rawName = args.optString("name").trim()
                            val wantId = if (rawName.isBlank()) "" else PromptManager.decodeToolId(rawName)
                            val pool = PromptManager.agentTools(allowedIds)
                            val exists = wantId.isNotEmpty() && pool.any { it.id == wantId }
                            val sb = StringBuilder()
                            when (action) {
                                "add", "set", "pin" -> {
                                    if (wantId.isEmpty()) {
                                        sb.append("tool__pin 需要 name 参数（如 sys__shell）。")
                                    } else if (!exists) {
                                        sb.append("未找到工具 \"$rawName\"，请先用 tool__search 确认工具英文名。")
                                    } else {
                                        val pr = args.optInt("priority", 10).coerceIn(1, 99)
                                        pinnedTools.removeAll { it.first == wantId }
                                        pinnedTools.add(wantId to pr)
                                        loadedTools.add(wantId)
                                        com.autopilot.app.data.Store.rememberLoadedTools(sessionId, loadedTools)
                                        com.autopilot.app.data.Store.setPinnedTools(sessionId, pinnedTools)
                                        tools = PromptManager.searchToolsJson(allowedIds, loadedTools, pinnedTools)
                                        sb.append("已固定 ${PromptManager.encodeToolId(wantId)}（优先级 $pr）。它现在排在工具列表最前并始终注入。")
                                    }
                                }
                                "remove", "unpin", "del", "delete" -> {
                                    if (wantId.isEmpty()) {
                                        sb.append("tool__pin remove 需要 name 参数。")
                                    } else {
                                        val had = pinnedTools.removeAll { it.first == wantId }
                                        if (had) {
                                            if (wantId !in PromptManager.CORE_TOOL_IDS) loadedTools.remove(wantId)
                                            com.autopilot.app.data.Store.setPinnedTools(sessionId, pinnedTools)
                                            com.autopilot.app.data.Store.rememberLoadedTools(sessionId, loadedTools)
                                            tools = PromptManager.searchToolsJson(allowedIds, loadedTools, pinnedTools)
                                            sb.append("已取消固定 ${PromptManager.encodeToolId(wantId)}。")
                                        } else {
                                            sb.append("${PromptManager.encodeToolId(wantId)} 当前不在优先工具列表里。")
                                        }
                                    }
                                }
                                else -> {  }
                            }
                            if (action == "list" || action !in setOf("add", "set", "pin", "remove", "unpin", "del", "delete")) {
                                val sorted = pinnedTools.sortedWith(compareBy({ it.second }, { it.first }))
                                if (sorted.isEmpty()) sb.append("当前没有固定的优先工具。用 tool__pin action=add name=工具名 priority=1~99 添加。")
                                else sb.append("当前优先工具（数字越小越靠前）：\n").append(
                                    sorted.joinToString("\n") { "- ${PromptManager.encodeToolId(it.first)} 优先级 ${it.second}" })
                            }
                            ToolResult.ok(sb.toString().trim())
                        }

                        searchMode && tc.name == "tool__limit" -> {
                            val args = try { JSONObject(tc.arguments) } catch (_: Exception) { JSONObject() }
                            val action = args.optString("action").trim().lowercase().ifBlank { "set" }
                            val rawTool = args.optString("tool").trim()
                            val tid = if (rawTool.isBlank()) "" else PromptManager.decodeToolId(rawTool)
                            val store = com.autopilot.app.data.Store
                            val sb = StringBuilder()
                            fun describe() {
                                val g = store.truncateGlobal()
                                val per = store.truncatePerTool()
                                sb.append("当前截断设置：全局=")
                                sb.append(if (g == -1) "默认(${MAX_RESULT_LENGTH})" else if (g == 0) "不截断" else "$g 字符")
                                if (per.isNotEmpty()) sb.append("；单工具=").append(
                                    per.entries.joinToString("、") { "${PromptManager.encodeToolId(it.key)}=${if (it.value == 0) "不截断" else "${it.value}字符"}" })
                                sb.append("。")
                            }
                            when (action) {
                                "show", "get" -> describe()
                                "clear", "reset" -> {
                                    if (tid.isEmpty()) {
                                        store.setTruncateGlobal(-1)
                                        sb.append("已把全局截断恢复为默认（${MAX_RESULT_LENGTH} 字符）。")
                                    } else {
                                        val per = LinkedHashMap(store.truncatePerTool()); per.remove(tid)
                                        store.setTruncatePerTool(per)
                                        sb.append("已取消 ${PromptManager.encodeToolId(tid)} 的单独截断设置。")
                                    }
                                    describe()
                                }
                                else -> {
                                    if (!args.has("max_output")) {
                                        sb.append("tool__limit 需要 max_output（字符数；0=不截断；-1=默认）。")
                                        describe()
                                    } else {
                                        val v = args.optInt("max_output", -1).coerceIn(-1, 2_000_000)
                                        if (tid.isEmpty()) {
                                            store.setTruncateGlobal(v)
                                            sb.append("已设置全局工具输出截断=").append(if (v == -1) "默认(${MAX_RESULT_LENGTH})" else if (v == 0) "不截断" else "$v 字符").append("，下一回合的工具结果生效。")
                                        } else {
                                            val per = LinkedHashMap(store.truncatePerTool()); per[tid] = v
                                            store.setTruncatePerTool(per)
                                            sb.append("已设置 ${PromptManager.encodeToolId(tid)} 的输出截断=").append(if (v == -1) "默认(${MAX_RESULT_LENGTH})" else if (v == 0) "不截断" else "$v 字符").append("，下一回合生效。")
                                        }
                                    }
                                }
                            }
                            ToolResult.ok(sb.toString().trim())
                        }

                        searchMode && ToolRegistry.get(realToolId) != null && realToolId in allowedIds && realToolId !in loadedTools ->
                            ToolResult.ok("工具 ${tc.name} 尚未加载到本轮上下文。请先 tool__search 检索能力（或 tool__load 精确加载），命中后系统会注入参数定义，再调用。")

                        else -> executeTool(tc.name, tc.arguments, toolCtx, mode, allowedIds)
                    }
                    val resultText = if (result.success) {
                        result.output.ifBlank { "执行成功（无输出）" }
                    } else {
                        "执行失败: ${result.error}"
                    }

                    val outLimit = com.autopilot.app.data.Store.truncateLimitFor(realToolId, MAX_RESULT_LENGTH)
                    var truncated = if (outLimit > 0 && resultText.length > outLimit)
                        resultText.take(outLimit) +
                            "\n...（结果已截断，共 ${resultText.length} 字符，上限 $outLimit；可用 tool__limit 调整，或建议用 shell 重定向到文件后分页读取）"
                    else resultText

                    if (!result.success) {
                        val errSig = result.error.trim().take(40)
                        val failKey = "$realToolId\n$errSig"
                        val n = (toolFailCounts[failKey] ?: 0) + 1
                        toolFailCounts[failKey] = n
                        if (n >= FAIL_LIMIT) {
                            val warn = "【系统警告】你已连续 $n 次调用该工具失败，已达到最高上限（$FAIL_LIMIT 次）。请立即停止尝试此工具，尝试其他替代方案，或直接向用户说明失败原因。"
                            withContext(Dispatchers.Main) {
                                callback.onError("${tc.name} 连续失败 $n 次（同一种错误），已注入系统警告，由 AI 决定下一步")
                            }
                            truncated = warn + "\n\n" + truncated
                        }
                    } else {

                        toolFailCounts.keys.removeAll { it.startsWith(realToolId + "\n") }
                    }
                    com.autopilot.app.core.AppLogger.log("Agent", "工具 ${tc.name} 结果 success=${result.success} ${if(result.success) "输出="+result.output.take(300) else "错误="+result.error}")
                    withContext(Dispatchers.Main) {
                        callback.onToolResult(tc.name, truncated, result.success, tc.id)
                    }
                    liveTools++
                    liveCtxChars = ctxChars(messages) + truncated.length
                    messages.add(LlmClient.Msg("tool", truncated + meterLine(messages, iteration + 1, maxIterations, runStartMs), toolCallId = tc.id))

                    if (result.success && realToolId == "sys.compress_history") {
                        try {
                            val convNow = com.autopilot.app.data.ChatStore.loadActive(ctx)
                            if (convNow.messages.isNotEmpty()) {
                                val rebuilt = ArrayList<LlmClient.Msg>(convNow.messages.size + 8)
                                rebuilt.add(messages[0])
                                convNow.messages.forEach { m ->
                                    rebuilt.add(LlmClient.Msg(
                                        role = m.role, content = m.content, toolCalls = m.toolCalls,
                                        toolCallId = m.toolCallId, isSummary = m.isSummary
                                    ))
                                }

                                if (convNow.messages.none { it.role == "user" && it.content == userInput }) {
                                    rebuilt.add(messages[turnUserIdx])
                                }

                                if (turnUserIdx in 0 until messages.size - 1) {
                                    rebuilt.addAll(messages.subList(turnUserIdx + 1, messages.size))
                                }
                                messages.clear()
                                messages.addAll(rebuilt)
                                liveCtxChars = ctxChars(messages)
                                com.autopilot.app.core.AppLogger.log("Agent",
                                    "压缩后内存上下文已刷新：${messages.size} 条 / ${liveCtxChars} 字符")
                            }
                        } catch (e: Exception) {
                            com.autopilot.app.core.AppLogger.log("Agent", "压缩后刷新内存上下文失败: ${e.message}")
                        }
                    }
                }
            }
            if (iteration >= maxIterations && !stopFlag.get()) {
                withContext(Dispatchers.Main) {
                    callback.onMessage("（已达到最大执行回合 $maxIterations 步，任务可能未完全完成；可在设置中调大回合数）")
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {

            throw e
        } catch (e: Exception) {
            com.autopilot.app.core.AppLogger.log("Agent", e)
            withContext(Dispatchers.Main) { callback.onError("Agent 执行异常: ${e.message}") }
        } finally {

            if (runJob === currentCoroutineContext()[Job]) runJob = null
            runningFlag.set(false)
            isPaused = false
            currentTask = ""
            liveActive = false
            try {
                withContext(kotlinx.coroutines.NonCancellable) {
                    withContext(Dispatchers.Main) { callback.onFinished() }
                }
            } catch (_: Exception) {}
        }

        messages
    }

    /** 把自动续写的新段接到已有正文上：优先去掉重复开头/尾部重叠，避免整段发两遍。 */
    private fun mergeContinuation(base: String, cont: String): String {
        if (cont.isEmpty()) return base
        if (base.isEmpty()) return cont
        if (cont.startsWith(base)) return cont
        if (base.startsWith(cont)) return base
        val maxK = minOf(base.length, cont.length, 2000)
        var k = maxK
        while (k > 0 && !base.endsWith(cont.substring(0, k))) k--
        return if (k > 0) base + cont.substring(k) else base + cont
    }

    private suspend fun executeTool(
        toolId: String,
        argsJson: String,
        ctx: ToolContext,
        mode: com.autopilot.app.data.InteractionMode,
        allowedIds: Set<String>
    ): ToolResult {
        val realId = PromptManager.decodeToolId(toolId)
        if (realId !in allowedIds) {
            com.autopilot.app.core.AppLogger.log("Agent", "模式 ${mode.label} 下工具 $realId 未开放，拒绝执行")
            return ToolResult.fail(com.autopilot.app.ai.ToolPolicy.denyMessage(mode, realId))
        }
        // 用户可能在任务执行中途切换了模式：每次真正执行前按当前模式再查一次。
        val liveMode = com.autopilot.app.data.Store.interactionMode()
        if (liveMode != mode && realId !in com.autopilot.app.ai.ToolPolicy.allowedIds(liveMode)) {
            com.autopilot.app.core.AppLogger.log("Agent", "模式已切到 ${liveMode.label}，工具 $realId 现在不可用，拒绝执行")
            return ToolResult.fail(com.autopilot.app.ai.ToolPolicy.denyMessage(liveMode, realId))
        }
        val tool = ToolRegistry.get(realId)
            ?: run {
                val r = ToolResult.fail("未知工具: $toolId (解码后: $realId)")
                return r
            }

        val disabled = com.autopilot.app.data.Store.isToolDisabled(realId)
        val chatOnlyMemExempt = mode == com.autopilot.app.data.InteractionMode.CHAT &&
            realId in com.autopilot.app.ai.ChatOnlySupport.memoryToolIds
        if (disabled && !chatOnlyMemExempt) {
            com.autopilot.app.core.AppLogger.log("Agent", "工具 $realId 已被用户禁用，拒绝执行")
            return ToolResult.fail("工具 $realId 已被你在「设置-实验室-工具启用管理」中禁用，无法调用；如需使用请重新开启。")
        }
        val params = try {
            if (argsJson.isBlank()) JSONObject() else JSONObject(argsJson)
        } catch (e: Exception) {

            return ToolResult.fail(
                "E_BAD_TOOL_ARGS: 工具参数不是合法 JSON（可能被输出长度截断或流式末尾重复）。已阻止执行该工具，半截参数没有传给工具。" +
                    "请缩短单次参数、减少嵌套/条目，或拆成多次工具调用分别生成。（解析错误: ${e.message}）"
            )
        }
        val prepared = com.autopilot.app.ai.ToolPolicy.prepareArgs(liveMode, realId, params, ctx)
        if (!prepared.allowed) {
            com.autopilot.app.core.AppLogger.log("Agent", "工作区守卫拒绝 $realId：${prepared.error}")
            return ToolResult.fail(prepared.error)
        }
        val runParams = prepared.params
        val result = try {

            if (realId == "logic.wait" || realId == "logic.wait_text" ||
                realId == "sys.write_plugin" || realId == "sys.reload_plugins") {
                tool.run(ctx, runParams)
            } else {

                val timeoutSec = runParams.optLong("timeout", DEFAULT_TOOL_TIMEOUT_SEC)
                    .coerceIn(10L, MAX_TOOL_TIMEOUT_SEC)
                kotlinx.coroutines.withTimeoutOrNull(timeoutSec * 1000L) {
                    tool.run(ctx, runParams)
                } ?: ToolResult.fail("工具执行超时（超过 ${timeoutSec} 秒）已中止，建议缩小输出范围或分页读取")
            }
        } catch (e: Exception) {
            ToolResult.fail("工具执行异常: ${e.message}")
        }
        return result
    }
}
