package com.autopilot.app.tools

import com.autopilot.app.core.AppLogger
import com.autopilot.app.data.ApiSkills
import com.autopilot.app.data.SkillStore
import com.autopilot.app.data.ToolResult
import com.autopilot.app.tts.TtsHttp
import com.autopilot.app.ui.SearchApiStore
import kotlinx.coroutines.delay
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

object PaidSearchTool {

    private const val DEFAULT_BASE = "https://api.deepseek.com"

    fun register() {
        ToolRegistry.register(object : Tool {
            override val id = "paid_search"
            override val name = "增强联网搜索"
            override val category = "联网搜索"
            override val desc = "使用 DeepSeek 官方付费搜索 API 联网搜索或抓取网页（配置取自 设置 → API 技能管理中心 的「联网搜索」与「网页抓取」两份技能配置）。相比免费搜索，它能返回带发布时间、权威度评分（authority 0~4，-1 表示未知）、相关性排序（rerank_score 0~3，≥1.5 为优质）的结果，并可直接获取网页 Markdown 全文。支持高级搜索语法（site:、-site:、-\"短语\"、\"精确短语\"、lang:、after:、before:）。适合查询时效性强的信息（新闻、新版本发布、最新资料）或需要精确答案的场景。注意：此接口按请求次数计费（Search/Fetch 各 5 元/千次，当前暂未计费，官方公告称北京时间 2026-11-01 00:00 起收费），请勿滥用；无结果或失败的请求不计费。"
            override val params = listOf(
                ToolParam("action", "动作", ParamType.SELECT, "search=搜索 / fetch=抓取网页正文", true, options = listOf("search", "fetch")),
                ToolParam("query", "搜索词", ParamType.TEXT, "action=search 时必填，1~128 字符，支持搜索语法", false),
                ToolParam("url", "网页地址", ParamType.TEXT, "action=fetch 时必填，HTTP/HTTPS，≤8192 字符", false),
                ToolParam("count", "返回条数", ParamType.NUMBER, "可选，1~50，默认 10", false),
                ToolParam("need_content", "是否返回正文", ParamType.BOOLEAN, "可选，默认 false；需要全文时传 true", false),
                ToolParam("ori_question", "原始问题", ParamType.TEXT, "可选，触发搜索的用户原始问题，仅 search 有效", false)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val action = ctx.substitute(p.optStr("action")).trim().ifBlank { "search" }

                val skillId = if (action == "fetch") ApiSkills.FETCH else ApiSkills.SEARCH
                var cfg = SkillStore.active(ctx.app, skillId)
                var key = cfg?.let { SkillStore.decrypt(it.apiKey) } ?: ""
                var baseRaw = cfg?.baseUrl ?: ""

                if (key.isBlank() && skillId == ApiSkills.FETCH) {
                    cfg = SkillStore.active(ctx.app, ApiSkills.SEARCH)
                    key = cfg?.let { SkillStore.decrypt(it.apiKey) } ?: ""
                    baseRaw = cfg?.baseUrl ?: ""
                }

                if (key.isBlank()) key = SearchApiStore.legacyKeyPlain(ctx.app)
                if (baseRaw.isBlank()) baseRaw = SearchApiStore.legacyBase(ctx.app)
                if (key.isBlank()) {
                    return ToolResult.fail(
                        "未配置 ${if (action == "fetch") "网页抓取" else "联网搜索"} 的密钥，" +
                                "请前往 设置 → 功能与扩展 → API 技能管理中心 填写。"
                    )
                }
                val base = SkillStore.normalizeBase(baseRaw).ifBlank { DEFAULT_BASE }
                return try {
                    if (action == "fetch") {
                        val url = ctx.substitute(p.optStr("url")).trim()
                        if (url.isBlank() || (!url.startsWith("http://") && !url.startsWith("https://"))) {
                            return ToolResult.fail("fetch 需要合法的 http(s) 网页地址。")
                        }
                        if (url.length > 8192) return ToolResult.fail("url 长度超过 8192 字符。")
                        fetch(base, key, url)
                    } else {
                        val query = ctx.substitute(p.optStr("query")).trim()
                        if (query.isBlank() || query.length > 128) {
                            return ToolResult.fail("search 需要 1~128 字符的搜索词。")
                        }
                        val extra = SkillStore.active(ctx.app, ApiSkills.SEARCH)?.extraJson()
                        val defCount = extra?.optInt("count", SearchApiStore.count(ctx.app))
                            ?: SearchApiStore.count(ctx.app)
                        val defNeed = extra?.optBoolean("need_content", SearchApiStore.needContent(ctx.app))
                            ?: SearchApiStore.needContent(ctx.app)
                        val count = p.optInt("count", defCount).coerceIn(1, 50)
                        val needContent = p.optBoolean("need_content", defNeed)
                        val ori = ctx.substitute(p.optStr("ori_question")).trim()
                        search(base, key, query, count, needContent, ori.ifBlank { null })
                    }
                } catch (e: Exception) {
                    AppLogger.log("PaidSearch", "调用失败: ${e.message}")
                    ToolResult.fail("搜索失败：${e.message}")
                }
            }
        })
    }

    private suspend fun post(base: String, key: String, path: String, body: JSONObject): Pair<Int, String> {
        var lastCode = -1
        var lastBody = ""
        for (attempt in 0..3) {
            val req = Request.Builder()
                .url(base.trimEnd('/') + path)
                .header("Authorization", "Bearer $key")
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            val resp = TtsHttp.client.newCall(req).execute()
            lastCode = resp.code
            lastBody = resp.body?.string().orEmpty()
            val retryable = lastCode == 408 || lastCode == 429 || lastCode >= 500
            if (!retryable || attempt == 3) break
            delay(1000L shl attempt)
        }
        return lastCode to lastBody
    }

    private suspend fun search(
        base: String, key: String, query: String, count: Int, needContent: Boolean, ori: String?
    ): ToolResult {
        val body = JSONObject()
            .put("query", query)
            .put("count", count)
            .put("need_content", needContent)
        if (!ori.isNullOrBlank()) body.put("ori_question", ori)
        val (code, raw) = post(base, key, "/v1/tools/search", body)
        if (code == 401) return ToolResult.fail("API Key 无效（401），请到 设置 → API 技能管理中心 检查密钥。")
        if (code == 402) return ToolResult.fail("账号余额不足（402），请先充值。")
        if (code != 200) return ToolResult.fail("搜索接口 HTTP $code：${errText(raw)}")
        val results: JSONArray = try { JSONObject(raw).optJSONArray("results") ?: JSONArray() } catch (_: Exception) { JSONArray() }
        if (results.length() == 0) return ToolResult.ok("未搜到结果（不计费）。")
        val sb = StringBuilder("搜索结果（${results.length()} 条）：\n")
        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            val auth = if (r.has("authority")) r.optInt("authority", -1) else -1
            val authText = if (auth == -1) "未知" else auth.toString()
            val date = if (r.isNull("date") || !r.has("date")) "未知" else r.optString("date")
            val site = if (r.isNull("site_name")) "" else r.optString("site_name")
            val title = r.optString("title")
            val url = r.optString("url")
            val summary = r.optString("summary").ifBlank { r.optString("snippet") }
            val score = if (r.has("rerank_score")) r.optDouble("rerank_score", 0.0).let { "%.2f".format(it) } else "未知"
            sb.append("${i + 1}. $title\n")
            if (site.isNotBlank()) sb.append("   站点：$site\n")
            sb.append("   链接：$url\n")
            sb.append("   时间：$date｜权威度：$authText｜相关性：$score\n")
            if (summary.isNotBlank()) sb.append("   摘要：${truncate(summary, 800)}\n")
            val content = r.optString("content")
            if (content.isNotBlank()) sb.append("   正文：${truncate(content, 6000)}\n")
        }
        return ToolResult.ok(sb.toString().trim())
    }

    private suspend fun fetch(base: String, key: String, url: String): ToolResult {
        val body = JSONObject().put("url", url)
        val (code, raw) = post(base, key, "/v1/tools/fetch", body)
        if (code == 401) return ToolResult.fail("API Key 无效（401），请到 设置 → API 技能管理中心 检查密钥。")
        if (code == 402) return ToolResult.fail("账号余额不足（402），请先充值。")
        if (code == 404) return ToolResult.fail("无法获取该网页内容（404）。")
        if (code != 200) return ToolResult.fail("抓取接口 HTTP $code：${errText(raw)}")
        val j = try { JSONObject(raw) } catch (_: Exception) { return ToolResult.fail("抓取返回格式异常。") }
        val title = j.optString("title").ifBlank { url }
        val content = j.optString("content")
        return ToolResult.ok("【$title】\n${truncate(content.ifBlank { "（无正文内容）" }, 6000)}${if (content.length > 6000) "\n...(已截断)" else ""}")
    }

    private fun truncate(s: String, n: Int): String = if (s.length <= n) s else s.take(n) + "\n...(已截断)"

    private fun errText(raw: String): String {
        return try {
            val e = JSONObject(raw).optJSONObject("error")
            if (e != null) e.optString("message").take(150) else raw.take(150)
        } catch (_: Exception) { raw.take(150) }
    }
}
