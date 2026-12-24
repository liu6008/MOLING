package com.autopilot.app.tools

import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

object NetworkTools {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun registerAll() {
        ToolRegistry.register(object : Tool {
            override val id = "net.get"
            override val name = "HTTP GET"
            override val category = "网络请求"
            override val desc = "发送 GET 请求并返回响应"
            override val params = listOf(
                ToolParam("url", "URL", ParamType.TEXT, "", true),
                ToolParam("headers", "请求头", ParamType.TEXTAREA, "每行 k=v"),
                ToolParam("timeout", "超时(秒)", ParamType.NUMBER, "默认 30")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = http(ctx, p, "GET", null)
        })

        ToolRegistry.register(object : Tool {
            override val id = "net.post"
            override val name = "HTTP POST"
            override val category = "网络请求"
            override val desc = "发送 POST 请求，支持 JSON / 表单"
            override val params = listOf(
                ToolParam("url", "URL", ParamType.TEXT, "", true),
                ToolParam("body", "请求体", ParamType.TEXTAREA, "JSON 或 k=v&k2=v2"),
                ToolParam("headers", "请求头", ParamType.TEXTAREA, "每行 k=v"),
                ToolParam("content_type", "Content-Type", ParamType.SELECT, "json / form", options = listOf("json", "form")),
                ToolParam("timeout", "超时(秒)", ParamType.NUMBER, "默认 30")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = http(ctx, p, "POST", p.optStr("body"))
        })

        ToolRegistry.register(object : Tool {
            override val id = "net.put"
            override val name = "HTTP PUT"
            override val category = "网络请求"
            override val desc = "发送 PUT 请求"
            override val params = listOf(
                ToolParam("url", "URL", ParamType.TEXT, "", true),
                ToolParam("body", "请求体", ParamType.TEXTAREA, "JSON"),
                ToolParam("headers", "请求头", ParamType.TEXTAREA)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = http(ctx, p, "PUT", p.optStr("body"))
        })

        ToolRegistry.register(object : Tool {
            override val id = "net.delete"
            override val name = "HTTP DELETE"
            override val category = "网络请求"
            override val desc = "发送 DELETE 请求"
            override val params = listOf(
                ToolParam("url", "URL", ParamType.TEXT, "", true),
                ToolParam("headers", "请求头", ParamType.TEXTAREA)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = http(ctx, p, "DELETE", null)
        })

        ToolRegistry.register(object : Tool {
            override val id = "net.download"
            override val name = "下载文件"
            override val category = "网络请求"
            override val desc = "从 URL 下载文件到本地"
            override val params = listOf(
                ToolParam("url", "URL", ParamType.TEXT, "", true),
                ToolParam("path", "保存路径（可选）", ParamType.TEXT, "默认应用私有下载目录")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val url = ctx.substitute(p.optStr("url"))
                    val savePath = ctx.substitute(p.optStr("path")).ifEmpty {
                        val name = url.substringAfterLast('/').substringBefore('?').ifEmpty { "download_${System.currentTimeMillis()}.bin" }
                        val dir = java.io.File(ctx.app.getExternalFilesDir(null), "downloads").apply { mkdirs() }
                        java.io.File(dir, name).absolutePath
                    }
                    val req = Request.Builder().url(url).build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@withContext ToolResult.fail("HTTP ${resp.code}")
                        val body = resp.body ?: return@withContext ToolResult.fail("空响应")
                        val f = File(savePath)
                        f.parentFile?.mkdirs()

                        body.byteStream().use { input -> f.outputStream().use { input.copyTo(it) } }
                        ToolResult.ok("已下载到 $savePath，${f.length()} 字节", mapOf("file_path" to savePath))
                    }
                } catch (e: Exception) { ToolResult.fail("下载失败: ${e.message}") }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "web.search"
            override val name = "网页搜索"
            override val category = "网络请求"
            override val desc = "多引擎免费网页搜索（必应→360→搜狗→神马→百度自动降级），返回标题/链接/摘要。需要实时信息（天气、新闻、最新资料、联网查证）时使用"
            override val params = listOf(
                ToolParam("query", "搜索关键词", ParamType.TEXT, "", true),
                ToolParam("max_results", "最大结果数", ParamType.NUMBER, "默认 8")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val query = ctx.substitute(p.optStr("query"))
                    val max = p.optStr("max_results").toIntOrNull() ?: 8
                    val out = com.autopilot.app.core.MultiSearch.search(query, max)
                    if (!out.ok || out.results.isEmpty()) {
                        return@withContext ToolResult.fail(
                            "联网搜索失败，已依次尝试必应/360/搜狗/神马/百度均无结果。" +
                            "原因：${out.errors.joinToString("；")}。可更换关键词或检查网络后重试。")
                    }
                    val engineName = com.autopilot.app.core.MultiSearch.engineCnName(out.engine)
                    val sb = StringBuilder()
                    sb.append("搜索「$query」结果（来源：$engineName，共 ${out.results.size} 条）：\n\n")
                    out.results.forEachIndexed { i, r ->
                        sb.append("${i + 1}. ${r.title}\n")
                        if (r.url.isNotEmpty()) sb.append("   链接: ${r.url}\n")
                        if (r.snippet.isNotEmpty()) sb.append("   摘要: ${r.snippet}\n")
                        sb.append("\n")
                    }
                    ToolResult.ok(sb.toString().trim())
                } catch (e: Exception) { ToolResult.fail("搜索失败: ${e.message}") }
            }
        })
    }

    private suspend fun http(ctx: ToolContext, p: JSONObject, method: String, bodyRaw: String?): ToolResult =
        withContext(Dispatchers.IO) {
            try {
                val url = ctx.substitute(p.optStr("url"))
                val builder = Request.Builder().url(url)
                p.optStr("headers").split("\n").forEach { line ->
                    val idx = line.indexOf("=")
                    if (idx > 0) builder.header(line.substring(0, idx).trim(), ctx.substitute(line.substring(idx + 1).trim()))
                }
                if (method == "GET" || method == "DELETE") {
                    builder.method(method, null)
                } else {
                    val bodyText = ctx.substitute(bodyRaw.orEmpty())
                    val ct = p.optStr("content_type", "json")
                    val media = if (ct == "form") "application/x-www-form-urlencoded".toMediaType()
                    else "application/json; charset=utf-8".toMediaType()
                    builder.method(method, bodyText.toRequestBody(media))
                }
                val t = ctx.substitute(p.optStr("timeout")).toLongOrNull() ?: 30L

                val c = client.newBuilder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(t.coerceIn(1, 300), TimeUnit.SECONDS)
                    .followRedirects(true).build()
                c.newCall(builder.build()).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) ToolResult.ok(text.take(8000)) else ToolResult.fail("HTTP ${resp.code}: ${text.take(300)}")
                }
            } catch (e: Exception) { ToolResult.fail("请求失败: ${e.message}") }
        }
}
