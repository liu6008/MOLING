package com.autopilot.app.ai

import com.autopilot.app.data.ModelConfig
import com.autopilot.app.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object LlmClient {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var currentCall: okhttp3.Call? = null

    private val keyedCalls = java.util.concurrent.ConcurrentHashMap<String, okhttp3.Call>()

    fun cancelKeyed(key: String) {
        try { keyedCalls.remove(key)?.cancel() } catch (_: Exception) {}
    }

    fun cancelCurrent() {
        currentCall?.cancel()
        currentCall = null
    }

    fun cancelAll() {
        try { currentCall?.cancel() } catch (_: Exception) {}
        currentCall = null
        try {
            for (k in keyedCalls.keys.toList()) keyedCalls.remove(k)?.cancel()
        } catch (_: Exception) {}
    }

    private fun sanitizeError(text: String): String =
        text.replace(Regex("(?i)Bearer\\s+[A-Za-z0-9._~+/=_-]{8,}"), "Bearer ***")

    private inline fun <T> trackedCall(call: okhttp3.Call, block: (okhttp3.Response) -> T): T {
        currentCall = call
        try {
            return block(call.execute())
        } finally {
            currentCall = null
        }
    }

    private fun client(timeoutSec: Long = 60): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

    data class Msg(
        val role: String,
        val content: String,
        val toolCalls: List<ToolCall> = emptyList(),
        val toolCallId: String = "",
        val imageB64: String? = null,
        val imageB64s: List<String> = emptyList(),

        val isSummary: Boolean = false
    )

    fun chatEndpoint(cfg: ModelConfig): String {
        val base = cfg.baseUrl.trim().trimEnd('/')
        val path = cfg.customPath.trim().ifEmpty { "/chat/completions" }
        return if (path.startsWith("http")) path else base + (if (path.startsWith("/")) path else "/$path")
    }

    private fun applyMaxTokens(body: JSONObject, cfg: ModelConfig, override: Int? = null) {
        val limit = override ?: cfg.maxTokens
        if (limit > 0) body.put("max_tokens", limit) else body.remove("max_tokens")
    }

    suspend fun chat(
        cfg: ModelConfig,
        messages: List<Msg>,
        temperature: Double? = null,
        maxTokens: Int? = null,
        topP: Double? = null
    ): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
        body.put("model", cfg.model)
        val arr = JSONArray()
        for (m in messages) {
            val o = JSONObject()
            o.put("role", m.role)
            o.put("content", m.content)
            arr.put(o)
        }
        body.put("messages", arr)
        body.put("temperature", temperature ?: cfg.temperature)
        applyMaxTokens(body, cfg, maxTokens)
        body.put("top_p", topP ?: cfg.topP)

        val reqBuilder = Request.Builder().url(chatEndpoint(cfg))
        val key = Store.decryptKey(cfg)
        if (key.isNotBlank()) reqBuilder.header("Authorization", "Bearer $key")

        try {
            val hdrs = JSONObject(cfg.extraHeaders)
            val it = hdrs.keys()
            while (it.hasNext()) { val k = it.next(); reqBuilder.header(k, hdrs.getString(k)) }
        } catch (e: Exception) { }

        val resp = trackedCall(client().newCall(
            reqBuilder.post(body.toString().toRequestBody(jsonType)).build()
        )) { it }
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}: ${sanitizeError(text.take(300))}")
        parseContent(text)
    }

    suspend fun chatVision(cfg: ModelConfig, prompt: String, imageB64Data: String, mimeType: String = "image/png"): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
        body.put("model", cfg.model)
        val content = JSONArray()
        content.put(JSONObject().put("type", "text").put("text", prompt))
        val imgUrl = JSONObject().put("url", "data:$mimeType;base64,$imageB64Data")
        content.put(JSONObject().put("type", "image_url").put("image_url", imgUrl))
        val msg = JSONObject().put("role", "user").put("content", content)
        body.put("messages", JSONArray().put(msg))
        body.put("temperature", cfg.temperature)
        applyMaxTokens(body, cfg)

        val reqBuilder = Request.Builder().url(chatEndpoint(cfg))
        val key = Store.decryptKey(cfg)
        if (key.isNotBlank()) reqBuilder.header("Authorization", "Bearer $key")
        try {
            val hdrs = JSONObject(cfg.extraHeaders)
            val it = hdrs.keys()
            while (it.hasNext()) { val k = it.next(); reqBuilder.header(k, hdrs.getString(k)) }
        } catch (e: Exception) { }

        val resp = trackedCall(client(120).newCall(reqBuilder.post(body.toString().toRequestBody(jsonType)).build())) { it }
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}: ${sanitizeError(text.take(300))}")
        parseContent(text)
    }

    private fun buildContent(m: Msg): Any {
        val imgs = mutableListOf<String>()
        if (!m.imageB64.isNullOrBlank()) imgs.add(m.imageB64)
        for (b in m.imageB64s) if (b.isNotBlank()) imgs.add(b)
        if (imgs.isEmpty()) return m.content
        val arr = JSONArray()
        val text = m.content.ifBlank { "请查看这些图片。" }
        arr.put(JSONObject().put("type", "text").put("text", text))
        for (img in imgs) {
            val imgUrl = JSONObject().put("url", "data:image/jpeg;base64,$img")
            arr.put(JSONObject().put("type", "image_url").put("image_url", imgUrl))
        }
        return arr
    }

    private fun applyDeepSeekThinking(
        body: JSONObject,
        model: String,
        deepThinking: Boolean,
        reasoningEffort: String = "medium"
    ) {
        if (!model.contains("deepseek", ignoreCase = true)) return
        try {
            body.put("thinking", JSONObject().put("type", if (deepThinking) "enabled" else "disabled"))
            if (deepThinking) {
                // DeepSeek 官方取值：low / high / max（极低与低→low，中与高→high，极高→max）
                val dsEffort = when (reasoningEffort.trim().lowercase()) {
                    "minimal", "low" -> "low"
                    "medium", "high" -> "high"
                    "xhigh" -> "max"
                    else -> "high"
                }
                body.put("reasoning_effort", dsEffort)
            } else {
                body.remove("reasoning_effort")
            }
        } catch (_: Exception) {}
    }

    private fun parseContent(json: String): String {
        val root = JSONObject(json)
        val choices = root.optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            val error = root.optJSONObject("error")?.optString("message") ?: "无内容返回"
            throw RuntimeException(error)
        }
        val c = choices.getJSONObject(0)
        val msg = c.optJSONObject("message")
        msg?.let {
            val content = it.opt("content")
            if (content is String) return content
            if (content is JSONArray) {
                val sb = StringBuilder()
                for (i in 0 until content.length()) {
                    val part = content.getJSONObject(i)
                    part.optString("text", "").let { t -> if (t.isNotEmpty()) sb.append(t) }
                }
                return sb.toString()
            }
        }
        c.optString("text", "").let { if (it.isNotEmpty()) return it }
        return json
    }

    suspend fun testConnection(cfg: ModelConfig): Pair<Boolean, String> = try {
        val r = chat(cfg, listOf(Msg("user", "ping，请只回复 pong")))
        Pair(true, r.take(120))
    } catch (e: Exception) {
        Pair(false, e.message ?: "未知错误")
    }

    data class ToolCall(val id: String, val name: String, val arguments: String)
    data class ChatResponse(
        val content: String,
        val toolCalls: List<ToolCall> = emptyList(),
        val reasoningContent: String = "",

        val finishReason: String = "",

        val promptTokens: Int = 0,
        val completionTokens: Int = 0,
        val cacheHitTokens: Int = -1
    )

    suspend fun chatWithTools(
        cfg: ModelConfig,
        messages: List<Msg>,
        tools: JSONArray? = null,
        temperature: Double? = null,
        maxTokens: Int? = null,
        deepThinking: Boolean = false,
        reasoningEffort: String = "medium"
    ): ChatResponse = withContext(Dispatchers.IO) {
        val body = JSONObject()
        body.put("model", cfg.model)
        val arr = JSONArray()
        for (m in messages) {
            val o = JSONObject()
            o.put("role", m.role)
            o.put("content", buildContent(m))
            if (m.toolCalls.isNotEmpty()) {
                val tcs = JSONArray()
                for (tc in m.toolCalls) {
                    val tcObj = JSONObject()
                    tcObj.put("id", tc.id)
                    tcObj.put("type", "function")
                    val fn = JSONObject()
                    fn.put("name", tc.name)
                    fn.put("arguments", tc.arguments)
                    tcObj.put("function", fn)
                    tcs.put(tcObj)
                }
                o.put("tool_calls", tcs)
            }
            if (m.toolCallId.isNotEmpty()) {
                o.put("tool_call_id", m.toolCallId)
            }
            arr.put(o)
        }
        body.put("messages", arr)
        body.put("temperature", temperature ?: cfg.temperature)
        applyMaxTokens(body, cfg, maxTokens)
        if (tools != null && tools.length() > 0) {
            body.put("tools", tools)
            body.put("tool_choice", "auto")
        }
        applyDeepSeekThinking(body, cfg.model, deepThinking, reasoningEffort)
        val reqBuilder = Request.Builder().url(chatEndpoint(cfg))
        val key = Store.decryptKey(cfg)
        if (key.isNotBlank()) reqBuilder.header("Authorization", "Bearer $key")
        try {
            val hdrs = JSONObject(cfg.extraHeaders)
            val it = hdrs.keys()
            while (it.hasNext()) { val k = it.next(); reqBuilder.header(k, hdrs.getString(k)) }
        } catch (e: Exception) { }
        val resp = trackedCall(client(120).newCall(
            reqBuilder.post(body.toString().toRequestBody(jsonType)).build()
        )) { it }
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}: ${sanitizeError(text.take(300))}")
        parseToolResponse(text)
    }

    suspend fun chatStream(
        cfg: ModelConfig,
        messages: List<Msg>,
        tools: JSONArray? = null,
        deepThinking: Boolean = false,
        onDelta: (String) -> Unit,
        onReasoningDelta: (String) -> Unit = {},
        cancelKey: String? = null,
        reasoningEffort: String = "medium"
    ): ChatResponse = withContext(Dispatchers.IO) {
        val body = JSONObject()
        body.put("model", cfg.model)
        val arr = JSONArray()
        for (m in messages) {
            val o = JSONObject()
            o.put("role", m.role)
            o.put("content", buildContent(m))
            if (m.toolCalls.isNotEmpty()) {
                val tcs = JSONArray()
                for (tc in m.toolCalls) {
                    val tcObj = JSONObject()
                    tcObj.put("id", tc.id)
                    tcObj.put("type", "function")
                    val fn = JSONObject()
                    fn.put("name", tc.name)
                    fn.put("arguments", tc.arguments)
                    tcObj.put("function", fn)
                    tcs.put(tcObj)
                }
                o.put("tool_calls", tcs)
            }
            if (m.toolCallId.isNotEmpty()) o.put("tool_call_id", m.toolCallId)
            arr.put(o)
        }
        body.put("messages", arr)
        body.put("temperature", cfg.temperature)
        applyMaxTokens(body, cfg)
        val streamMode = Store.streamOutput()
        body.put("stream", streamMode)

        if (streamMode && chatEndpoint(cfg).contains("api.deepseek.com")) {
            body.put("stream_options", JSONObject().put("include_usage", true))
        }
        if (tools != null && tools.length() > 0) {
            body.put("tools", tools)
            body.put("tool_choice", "auto")
        }

        applyDeepSeekThinking(body, cfg.model, deepThinking, reasoningEffort)

        val reqBuilder = Request.Builder().url(chatEndpoint(cfg))
        val key = Store.decryptKey(cfg)
        if (key.isNotBlank()) reqBuilder.header("Authorization", "Bearer $key")
        try {
            val hdrs = JSONObject(cfg.extraHeaders)
            val it = hdrs.keys()
            while (it.hasNext()) { val k = it.next(); reqBuilder.header(k, hdrs.getString(k)) }
        } catch (_: Exception) { }

        com.autopilot.app.core.AppLogger.log("Llm", "请求 model=${cfg.model} url=${chatEndpoint(cfg)} 模式=${if (streamMode) "流式" else "完整输出"} 消息数=${messages.size} 工具数=${tools?.length()?:0} 输出上限=${if (cfg.maxTokens > 0) cfg.maxTokens.toString() else "不限"} 思考=$deepThinking 强度=$reasoningEffort")
        val call = client(120).newCall(reqBuilder.post(body.toString().toRequestBody(jsonType)).build())
        if (cancelKey != null) keyedCalls[cancelKey] = call
        val resp = try { trackedCall(call) { it } } finally {
            if (cancelKey != null) keyedCalls.remove(cancelKey)
        }

        if (!resp.isSuccessful) {
            val errText = resp.body?.string().orEmpty()
            com.autopilot.app.core.AppLogger.log("Llm", "HTTP 错误 ${resp.code}: ${sanitizeError(errText.take(500))}")
            throw RuntimeException("HTTP ${resp.code}: ${sanitizeError(errText.take(300))}")
        }

        // 完整输出模式：服务器整段生成完再返回，一次性交给界面和工具解析，不受流式半截/末尾重复影响。
        if (!streamMode) {
            val text = resp.body?.string().orEmpty()
            val parsed = try {
                parseToolResponse(text)
            } catch (e: Exception) {
                throw RuntimeException("完整输出解析失败: ${e.message}")
            }
            val fixedCalls = parsed.toolCalls.map { tc ->
                val fixed = repairToolArgs(listOf(tc.arguments), tc.arguments)
                if (fixed != tc.arguments) {
                    com.autopilot.app.core.AppLogger.log("Llm",
                        "修复完整输出工具参数：${tc.name} 原长=${tc.arguments.length} 修复后=${fixed.length}")
                }
                tc.copy(arguments = fixed)
            }.filter { it.name.isNotEmpty() }
            val out = parsed.copy(toolCalls = fixedCalls)
            if (out.content.isNotEmpty()) mainHandler.post { onDelta(out.content) }
            if (deepThinking && out.reasoningContent.isNotEmpty()) {
                mainHandler.post { onReasoningDelta(out.reasoningContent) }
            }
            return@withContext out
        }

        val fullContent = StringBuilder()
        val fullReasoning = StringBuilder()
        val toolCallMap = mutableMapOf<Int, ToolCall>()
        val toolCallOrder = mutableListOf<Int>()
        val argChunks = mutableMapOf<Int, MutableList<String>>()
        var finishReason = ""

        var promptTokens = 0
        var completionTokens = 0
        var cacheHitTokens = -1

        resp.body?.byteStream()?.bufferedReader()?.use { reader ->
            var line: String?
            var parseErrors = 0
            var lastContentDelta = ""
            val lastArgDelta = mutableMapOf<Int, String>()

            var sseDataBuf = StringBuilder()
            val handleFrame: (String) -> Unit = handleFrame@{ payload ->
                try {
                    val root = JSONObject(payload)

                    root.optJSONObject("usage")?.let { u ->
                        val pt = u.optInt("prompt_tokens", 0)
                        if (pt > 0) promptTokens = pt
                        val ct = u.optInt("completion_tokens", 0)
                        if (ct > 0) completionTokens = ct
                        val hit = when {
                            u.has("prompt_cache_hit_tokens") -> u.optInt("prompt_cache_hit_tokens", -1)
                            u.optJSONObject("prompt_tokens_details") != null ->
                                u.optJSONObject("prompt_tokens_details")!!.optInt("cached_tokens", -1)
                            else -> -1
                        }
                        if (hit >= 0) cacheHitTokens = hit
                    }
                    val choices = root.optJSONArray("choices") ?: return@handleFrame
                    if (choices.length() == 0) return@handleFrame
                    val choice = choices.getJSONObject(0)

                    if (choice.has("finish_reason") && !choice.isNull("finish_reason")) {
                        choice.optString("finish_reason", "").let { if (it.isNotBlank()) finishReason = it }
                    }
                    val delta = choice.optJSONObject("delta") ?: return@handleFrame

                    val content = if (delta.isNull("content")) "" else delta.optString("content", "")
                    if (content.isNotEmpty()) {

                        if (content != lastContentDelta) {
                            fullContent.append(content)
                            lastContentDelta = content
                            mainHandler.post { onDelta(content) }
                        }
                    }

                    val reasoning = if (delta.isNull("reasoning_content")) "" else delta.optString("reasoning_content", "")
                    if (reasoning.isNotEmpty()) {
                        fullReasoning.append(reasoning)

                        if (deepThinking) mainHandler.post { onReasoningDelta(reasoning) }
                    }

                    val tcs = delta.optJSONArray("tool_calls")
                    if (tcs != null) {
                        for (i in 0 until tcs.length()) {
                            val tc = tcs.getJSONObject(i)
                            val idx = tc.optInt("index", 0)
                            val existing = toolCallMap[idx]
                            if (existing == null) {
                                val fn = tc.optJSONObject("function")
                                val newTc = ToolCall(
                                    id = if (tc.isNull("id")) "call_$idx" else tc.optString("id", "call_$idx"),
                                    name = if (fn == null || fn.isNull("name")) "" else fn.optString("name", ""),
                                    arguments = if (fn == null || fn.isNull("arguments")) "" else fn.optString("arguments", "")
                                )
                                toolCallMap[idx] = newTc
                                toolCallOrder.add(idx)
                                if (newTc.arguments.isNotEmpty()) {
                                    lastArgDelta[idx] = newTc.arguments
                                    argChunks.getOrPut(idx) { mutableListOf() }.add(newTc.arguments)
                                }
                            } else {
                                val fn = tc.optJSONObject("function")
                                val argDelta = if (fn == null || fn.isNull("arguments")) "" else fn.optString("arguments", "")
                                val idDelta = if (tc.isNull("id")) "" else tc.optString("id", "")
                                val nameDelta = if (fn == null || fn.isNull("name")) "" else fn.optString("name", "")

                                val dupArg = argDelta.isNotEmpty() && argDelta == lastArgDelta[idx]
                                if (argDelta.isNotEmpty()) {
                                    lastArgDelta[idx] = argDelta
                                    argChunks.getOrPut(idx) { mutableListOf() }.add(argDelta)
                                }
                                toolCallMap[idx] = existing.copy(
                                    id = existing.id.ifEmpty { idDelta },
                                    name = existing.name.ifEmpty { nameDelta },
                                    arguments = if (dupArg) existing.arguments else existing.arguments + argDelta
                                )
                            }
                        }
                    }
                } catch (_: Exception) {

                    parseErrors++
                    if (parseErrors > 5) {
                        throw RuntimeException("SSE 流解析异常过多，连接可能已被服务端中断（请检查模型服务或网络）")
                    }
                }
            }

            while (reader.readLine().also { line = it } != null) {
                val raw = line ?: continue
                if (raw.startsWith("data:")) {
                    sseDataBuf.append(raw.removePrefix("data:")).append("\n")
                    continue
                }
                if (raw.isBlank() && sseDataBuf.isNotEmpty()) {
                    val payload = sseDataBuf.toString().trim()
                    sseDataBuf = StringBuilder()
                    if (payload == "[DONE]") break
                    if (payload.isBlank()) continue
                    handleFrame(payload)
                }
            }

            val tail = sseDataBuf.toString().trim()
            if (tail.isNotEmpty() && tail != "[DONE]") handleFrame(tail)
        }

        val toolCalls = toolCallOrder.mapNotNull { idx ->
            val tc = toolCallMap[idx] ?: return@mapNotNull null
            val fixed = repairToolArgs(argChunks[idx].orEmpty(), tc.arguments)
            if (fixed != tc.arguments) {
                com.autopilot.app.core.AppLogger.log("Llm",
                    "修复流式工具参数：${tc.name} 原长=${tc.arguments.length} 修复后=${fixed.length}")
            }
            tc.copy(arguments = fixed)
        }.filter { it.name.isNotEmpty() }
        ChatResponse(
            fullContent.toString(), toolCalls, fullReasoning.toString(), finishReason,
            promptTokens, completionTokens, cacheHitTokens
        )
    }

    private fun isValidArgsJson(s: String): Boolean {
        val t = s.trim()
        if (t.isEmpty()) return false
        return try { JSONObject(t); true } catch (_: Exception) { false }
    }

    /**
     * 流式工具参数收尾修复：兼容部分中转/模型末尾把片段发两遍（第一遍不完整、第二遍完整）的毛病。
     * 只有在原始拼接不是合法 JSON 时才尝试替换/去重，正常流不受影响。
     */
    private fun repairToolArgs(chunks: List<String>, current: String): String {
        if (isValidArgsJson(current) || chunks.isEmpty()) return current

        // 方案一：如果新片段完整包含上一段（上一段是不完整的重发），用新片段替换上一段。
        val stack = ArrayList<String>()
        for (c in chunks) {
            if (c.isEmpty()) continue
            if (stack.isNotEmpty()) {
                val prev = stack[stack.size - 1]
                if (c == prev) continue
                if (c.length > prev.length && c.startsWith(prev)) {
                    stack[stack.size - 1] = c
                    continue
                }
            }
            stack.add(c)
        }
        val completed = stack.joinToString("")
        if (isValidArgsJson(completed)) return completed

        // 方案二：按“已有内容尾部 = 新片段头部”的最长重叠合并，兼容整段尾部重发。
        val sb = StringBuilder()
        for (c in chunks) {
            if (c.isEmpty()) continue
            if (sb.isEmpty()) { sb.append(c); continue }
            val maxK = minOf(sb.length, c.length, 400)
            var k = maxK
            while (k > 0 && !sb.endsWith(c.substring(0, k))) k--
            if (k == c.length) continue
            sb.append(c.substring(k))
        }
        val overlap = sb.toString()
        if (isValidArgsJson(overlap)) return overlap
        return if (completed.length > current.length) completed else current
    }

    private fun parseToolResponse(json: String): ChatResponse {
        val root = JSONObject(json)
        val choices = root.optJSONArray("choices")
            ?: throw RuntimeException(root.optJSONObject("error")?.optString("message") ?: "无内容返回")
        if (choices.length() == 0) return ChatResponse("")
        val c = choices.getJSONObject(0)
        val msg = c.optJSONObject("message") ?: return ChatResponse(c.optString("text", ""))
        val content = if (msg.isNull("content")) "" else msg.optString("content", "")
        val reasoning = if (msg.isNull("reasoning_content")) "" else msg.optString("reasoning_content", "")
        val toolCalls = mutableListOf<ToolCall>()
        val tcs = msg.optJSONArray("tool_calls")
        if (tcs != null) {
            for (i in 0 until tcs.length()) {
                val tc = tcs.getJSONObject(i)
                val fn = tc.optJSONObject("function")
                if (fn != null) {
                    toolCalls.add(ToolCall(
                        id = tc.optString("id", "call_$i"),
                        name = fn.optString("name", ""),
                        arguments = fn.optString("arguments", "{}")
                    ))
                }
            }
        }

        val legacy = msg.optJSONObject("function_call")
        if (legacy != null && toolCalls.isEmpty()) {
            toolCalls.add(ToolCall(
                id = "call_0",
                name = legacy.optString("name", ""),
                arguments = legacy.optString("arguments", "{}")
            ))
        }
        return ChatResponse(
            content, toolCalls, reasoning, c.optString("finish_reason", ""),
            promptTokens = usageTokens(root, "prompt_tokens"),
            completionTokens = usageTokens(root, "completion_tokens"),
            cacheHitTokens = usageCacheHit(root)
        )
    }

    private fun usageTokens(root: JSONObject, field: String): Int =
        root.optJSONObject("usage")?.optInt(field, 0) ?: 0

    private fun usageCacheHit(root: JSONObject): Int {
        val u = root.optJSONObject("usage") ?: return -1
        if (u.has("prompt_cache_hit_tokens")) return u.optInt("prompt_cache_hit_tokens", -1)
        return u.optJSONObject("prompt_tokens_details")?.optInt("cached_tokens", -1) ?: -1
    }
}
