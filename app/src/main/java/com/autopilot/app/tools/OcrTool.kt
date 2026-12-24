package com.autopilot.app.tools

import com.autopilot.app.core.AppLogger
import com.autopilot.app.data.ApiSkills
import com.autopilot.app.data.SkillStore
import com.autopilot.app.data.ToolResult
import com.autopilot.app.tts.TtsHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

object OcrTool {

    private val client by lazy {
        TtsHttp.client.newBuilder()
            .readTimeout(300, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .build()
    }

    fun register() {
        ToolRegistry.register(object : Tool {
            override val id = "ocr.scan"
            override val name = "文档识别"
            override val category = "文本与数据处理"
            override val desc = "识别 PDF、Word、PowerPoint 或图片中的文字，逐页返回结果。" +
                    "支持 text_recognition（纯文本提取）与 rich_layout_recognition（逐页版面解析）两种模式。" +
                    "适合读取扫描件、截图、长文档。需要在「设置 → API 技能管理中心 → 文档识别」里配置密钥。"
            override val params = listOf(
                ToolParam("file", "文件路径", ParamType.FILE, "/sdcard/Download/xxx.pdf", true),
                ToolParam(
                    "purpose", "识别模式", ParamType.SELECT,
                    "text_recognition=纯文本 / rich_layout_recognition=版面解析",
                    false,
                    options = listOf("text_recognition", "rich_layout_recognition")
                )
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult =
                withContext(Dispatchers.IO) {
                    val path = ctx.substitute(p.optStr("file")).trim()
                    if (path.isBlank()) return@withContext ToolResult.fail("请指定要识别的文件路径。")

                    val f = File(if (path.startsWith("file://")) path.removePrefix("file://") else path)
                    if (!f.exists() || !f.isFile) return@withContext ToolResult.fail("文件不存在：$path")
                    if (f.length() > 100L * 1024 * 1024) {
                        return@withContext ToolResult.fail("文件超过 100 MiB 上限，请先压缩或拆分。")
                    }

                    val key = SkillStore.plainKey(ctx.app, ApiSkills.OCR)
                    if (key.isBlank()) {
                        return@withContext ToolResult.fail(
                            "未配置文档识别密钥，请前往 设置 → API 技能管理中心 → 文档识别 填写。"
                        )
                    }
                    val base = SkillStore.baseUrl(ctx.app, ApiSkills.OCR)

                    val cfg = SkillStore.active(ctx.app, ApiSkills.OCR)
                    val extra = cfg?.extraJson() ?: JSONObject()
                    val purpose = p.optStr("purpose").trim().ifBlank {
                        extra.optString("purpose", "text_recognition")
                    }.let { if (it.startsWith("rich")) "rich_layout_recognition" else "text_recognition" }

                    val mime = guessMime(f.name)
                    val body = MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart("purpose", purpose)
                        .addFormDataPart("file", f.name, f.asRequestBody(mime.toMediaTypeOrNull()))
                        .build()

                    val req = Request.Builder()
                        .url("$base/v1/tools/ocr")
                        .header("Authorization", "Bearer $key")
                        .post(body)
                        .build()

                    try {
                        val resp = client.newCall(req).execute()
                        val raw = resp.body?.string().orEmpty()
                        when {
                            resp.code == 401 -> return@withContext ToolResult.fail("密钥无效（401）。")
                            resp.code == 402 -> return@withContext ToolResult.fail("账号余额不足（402），请先充值。")
                            resp.code == 413 -> return@withContext ToolResult.fail("文件太大（413）。")
                            resp.code == 429 -> return@withContext ToolResult.fail("请求过于频繁（429），稍后重试。")
                            resp.code != 200 -> return@withContext ToolResult.fail(
                                "识别失败 HTTP ${resp.code}：${errMsg(raw)}"
                            )
                        }

                        val j = JSONObject(raw)
                        val pages = j.optJSONArray("pages") ?: return@withContext ToolResult.fail("返回格式异常。")
                        val sb = StringBuilder()
                        sb.append("识别完成：${j.optInt("page_count", pages.length())} 页，模式 $purpose\n\n")
                        var truncated = false
                        for (i in 0 until pages.length()) {
                            val pg = pages.optJSONObject(i) ?: continue
                            val text = pg.optString("text").trim()
                            val cut = pg.optString("finish_reason") == "length"
                            sb.append("── 第 ${pg.optInt("index", i) + 1} 页")
                            if (cut) sb.append("（本页输出达到上限，文本不完整）")
                            sb.append(" ──\n")
                            sb.append(text.ifBlank { "（本页无文字）" })
                            sb.append("\n\n")
                            if (sb.length > 18000) { truncated = true; break }
                        }
                        if (truncated) sb.append("...(内容较长，已截断，可指定更小的文件分段识别)")
                        ToolResult.ok(sb.toString().trim())
                    } catch (e: Exception) {
                        AppLogger.log("Ocr", "识别失败: ${e.message}")
                        ToolResult.fail("识别失败：${e.message}")
                    }
                }
        })
    }

    private fun errMsg(raw: String): String = try {
        JSONObject(raw).optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
            ?: raw.take(200)
    } catch (_: Exception) { raw.take(200) }

    private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "doc" -> "application/msword"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "ppt" -> "application/vnd.ms-powerpoint"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        else -> "application/octet-stream"
    }
}
