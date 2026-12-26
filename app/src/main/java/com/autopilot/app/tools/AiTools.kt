package com.autopilot.app.tools

import android.util.Base64
import com.autopilot.app.ai.LlmClient
import com.autopilot.app.core.AutomationService
import com.autopilot.app.data.ModelConfig
import com.autopilot.app.data.Store
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File

object AiTools {

    fun registerAll() {

        ToolRegistry.register(object : Tool {
            override val id = "ai.ask_model"
            override val name = "调用协作模型"
            override val category = "模型协作"
            override val desc = "调用模型列表中的指定模型协助处理任务（可选高级推理/识图模型），支持传入图片路径或 URL"
            override val params = listOf(
                ToolParam("model", "使用的模型", ParamType.SELECT, "留空使用默认模型", options = Store.getModels().map { it.name }),
                ToolParam("prompt", "任务描述", ParamType.TEXTAREA, "要交给该模型处理的内容/问题", true),
                ToolParam("image_path", "图片路径或URL", ParamType.TEXT, "可选：识图模型时传本地图片路径或 http(s) 图片链接"),
                ToolParam("temperature", "温度", ParamType.NUMBER, "可选，默认用模型自身配置")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val modelName = ctx.substitute(p.optStr("model")).trim()
                val prompt = ctx.substitute(p.optStr("prompt"))
                if (prompt.isBlank()) return ToolResult.fail("任务描述为空")

                val cfg: ModelConfig = if (modelName.isNotBlank()) {
                    Store.getModels().firstOrNull { it.name == modelName }
                        ?: return ToolResult.fail("未找到名为「$modelName」的模型，请先在“模型”页添加")
                } else ctx.getModel() ?: return ToolResult.fail("未配置任何 AI 模型，请先在“模型”页添加")
                val temp = ctx.substitute(p.optStr("temperature")).trim().toDoubleOrNull()

                val imagePath = ctx.substitute(p.optStr("image_path")).trim()
                return try {
                    if (imagePath.isNotBlank()) {

                        val b64 = withContext(Dispatchers.IO) { resolveImageB64(imagePath, ctx.app.cacheDir) }
                            ?: return ToolResult.fail("无法读取图片: $imagePath（Android 10+ 无法直接读 /sdcard 根目录文件，请使用应用内截图生成的路径，或传入 http(s) 图片链接）")
                        val out = LlmClient.chatVision(cfg, prompt, b64)
                        ToolResult.ok(out.trim(), mapOf("model" to cfg.name, "mode" to "vision"))
                    } else {

                        val out = LlmClient.chat(
                            cfg,
                            listOf(LlmClient.Msg("user", prompt)),
                            temperature = temp
                        )
                        ToolResult.ok(out.trim(), mapOf("model" to cfg.name, "mode" to "text"))
                    }
                } catch (e: Exception) {
                    ToolResult.fail("模型「${cfg.name}」调用失败: ${e.message}")
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.read_screen"
            override val name = "读取屏幕内容"
            override val category = "系统操作"
            override val desc = "读取当前屏幕上的所有文字内容（无障碍），AI 无需截图即可知道界面有什么"
            override val params = listOf(
                ToolParam("max_len", "最大字符数", ParamType.NUMBER, "默认 3000")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                if (!AutomationService.isRunning()) {
                    return ToolResult.fail("读取屏幕需要开启无障碍服务")
                }
                val maxLen = ctx.substitute(p.optStr("max_len")).trim().toIntOrNull() ?: 3000
                val text = AutomationService.getScreenText(maxLen.coerceIn(200, 20000))
                if (text.isBlank()) return ToolResult.fail("当前屏幕没有可读取的文字（可能为纯图形界面）")
                return ToolResult.ok(text)
            }
        })
    }

    private fun resolveImageB64(path: String, cacheDir: File): String? {
        return try {
            val file: File = if (path.startsWith("http://") || path.startsWith("https://")) {
                val f = File(cacheDir, "ai_tmp_${System.currentTimeMillis()}.img")
                val client = OkHttpClient.Builder().callTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()
                val resp = client.newCall(Request.Builder().url(path).build()).execute()
                if (!resp.isSuccessful) return null
                resp.body?.byteStream()?.use { input -> f.outputStream().use { input.copyTo(it) } }
                f
            } else File(path)
            if (!file.exists() || file.length() == 0L) null
            else Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        } catch (e: Exception) { null }
    }
}
