package com.autopilot.app.tools

import android.util.Base64
import com.autopilot.app.ai.LlmClient
import com.autopilot.app.data.ToolResult
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

object TextTools {

    private suspend fun ai(
        ctx: ToolContext, instruction: String, input: String,
        maxTokens: Int = 1024
    ): ToolResult {
        return try {
            val out = ctx.llm(listOf(
                LlmClient.Msg("system", "你是自动化助手中的文本处理引擎。严格遵循用户指令，只输出处理结果，不要解释、不要前缀。"),
                LlmClient.Msg("user", "$instruction\n\n【输入】\n${input.take(8000)}")
            ))
            ToolResult.ok(out.trim())
        } catch (e: Exception) {
            ToolResult.fail(e.message ?: "AI 调用失败")
        }
    }

    private fun aiTool(
        id: String, name: String, instruction: String,
        hasInput: Boolean = true, inputLabel: String = "输入文本", inputPlaceholder: String = ""
    ): Tool = object : Tool {
        override val id = id
        override val name = name
        override val category = "文本处理"
        override val desc = instruction
        override val params = buildList {
            add(ToolParam("prompt", "指令补充", ParamType.TEXT, "可选，追加到系统指令", required = false))
            if (hasInput) add(ToolParam("input", inputLabel, ParamType.TEXTAREA, inputPlaceholder, required = true))
        }
        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
            val extra = p.optStr("prompt")
            val input = p.optStr("input", ctx.vars["last_output"] ?: "")
            val ins = instruction + (if (extra.isNotBlank()) "\n附加要求：$extra" else "")
            return ai(ctx, ins, input)
        }
    }

    fun registerAll() {
        ToolRegistry.register(aiTool(
            "text.generate", "文本生成",
            "根据下面的描述生成文本（若输入为空则直接按描述创作；若提供输入，则基于输入改写/续写）。", true, "输入或描述"
        ))
        ToolRegistry.register(aiTool(
            "text.translate", "文本翻译",
            "将输入文本翻译为目标语言（默认中文，可在指令补充里指定目标语言）。"
        ))
        ToolRegistry.register(aiTool(
            "text.summary", "文本摘要",
            "对输入文本生成简洁的中文摘要，保留关键信息，控制在 3-5 句话。"
        ))
        ToolRegistry.register(aiTool(
            "text.sentiment", "情感分析",
            "分析输入文本的情感倾向，输出格式：正面/负面/中性，并给一句简短理由。"
        ))
        ToolRegistry.register(aiTool(
            "text.keywords", "关键词提取",
            "从输入文本中提取 5-10 个关键词或标签，用逗号分隔输出。"
        ))
        ToolRegistry.register(aiTool(
            "text.classify", "文本分类",
            "将输入文本归入最合适的类别，直接输出类别名。"
        ))
        ToolRegistry.register(aiTool(
            "text.polish", "文本润色",
            "改进输入文本的表达、语法与风格，使其更流畅专业，保持原意。"
        ))
        ToolRegistry.register(aiTool(
            "text.codegen", "代码生成",
            "根据描述生成代码片段，标注语言，只输出代码。", true, "代码需求描述"
        ))
        ToolRegistry.register(aiTool(
            "text.codexplain", "代码解释",
            "解释输入代码的功能、逻辑与关键点，用中文通俗说明。"
        ))
        ToolRegistry.register(aiTool(
            "text.regexgen", "生成正则表达式",
            "根据自然语言描述生成对应的正则表达式，只输出表达式本身。", true, "正则需求描述"
        ))

        ToolRegistry.register(object : Tool {
            override val id = "text.regex_run"
            override val name = "正则表达式处理"
            override val category = "文本处理"
            override val desc = "对文本执行正则匹配，可提取匹配结果或做替换"
            override val params = listOf(
                ToolParam("input", "文本", ParamType.TEXTAREA, "待处理文本", required = true),
                ToolParam("pattern", "正则表达式", ParamType.TEXT, "", required = true),
                ToolParam("mode", "模式", ParamType.SELECT, "extract=提取 / replace=替换", options = listOf("extract", "replace")),
                ToolParam("replacement", "替换为", ParamType.TEXT, "replace 模式下的替换串")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val input = ctx.substitute(p.optStr("input"))
                    val pattern = ctx.substitute(p.optStr("pattern"))
                    val mode = p.optStr("mode", "extract")

                    val result = kotlinx.coroutines.withTimeoutOrNull(2000L) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            val re = Regex(pattern)
                            val matches = re.findAll(input).toList()
                            val out = if (mode == "replace") {
                                re.replace(input, ctx.substitute(p.optStr("replacement")))
                            } else {
                                matches.joinToString("\n") { it.value }
                            }
                            out to matches.size
                        }
                    }
                    if (result == null) return ToolResult.fail("正则执行超时（可能为灾难性回溯，已中止）：pattern=$pattern")
                    ToolResult.ok(result.first, mapOf("match_count" to result.second.toString()))
                } catch (e: Exception) { ToolResult.fail("正则错误: ${e.message}") }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "text.json_get"
            override val name = "JSON 提取字段"
            override val category = "文本处理"
            override val desc = "解析 JSON 字符串并提取指定字段值"
            override val params = listOf(
                ToolParam("input", "JSON 字符串", ParamType.TEXTAREA, "", required = true),
                ToolParam("path", "字段路径", ParamType.TEXT, "如 a.b.c 或 arr.0.name", required = true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = try {
                var cur: Any? = JSONObject(ctx.substitute(p.optStr("input")))
                for (seg in ctx.substitute(p.optStr("path")).trim().split(".")) {
                    cur = when (cur) {
                        is JSONObject -> if (cur.has(seg)) cur.get(seg) else throw RuntimeException("字段不存在: $seg")
                        is org.json.JSONArray -> cur.get(seg.toInt())
                        else -> throw RuntimeException("无法继续解析: $seg")
                    }
                }
                ToolResult.ok(cur?.toString() ?: "")
            } catch (e: Exception) { ToolResult.fail(e.message ?: "解析失败") }
        })

        ToolRegistry.register(object : Tool {
            override val id = "text.base64"
            override val name = "Base64 编解码"
            override val category = "文本处理"
            override val desc = "对文本进行 Base64 编码或解码"
            override val params = listOf(
                ToolParam("input", "文本", ParamType.TEXTAREA, "", required = true),
                ToolParam("mode", "方向", ParamType.SELECT, "encode / decode", options = listOf("encode", "decode"))
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = try {
                val input = ctx.substitute(p.optStr("input"))
                val out = if (p.optStr("mode", "encode") == "encode")
                    Base64.encodeToString(input.toByteArray(), Base64.NO_WRAP)
                else
                    String(Base64.decode(input, Base64.NO_WRAP))
                ToolResult.ok(out)
            } catch (e: Exception) { ToolResult.fail("Base64 错误: ${e.message}") }
        })

        ToolRegistry.register(object : Tool {
            override val id = "text.urlcode"
            override val name = "URL 编解码"
            override val category = "文本处理"
            override val desc = "对文本进行 URL 编码或解码"
            override val params = listOf(
                ToolParam("input", "文本", ParamType.TEXTAREA, "", required = true),
                ToolParam("mode", "方向", ParamType.SELECT, "encode / decode", options = listOf("encode", "decode"))
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = try {
                val input = ctx.substitute(p.optStr("input"))
                val out = if (p.optStr("mode", "encode") == "encode")
                    java.net.URLEncoder.encode(input, "UTF-8")
                else
                    java.net.URLDecoder.decode(input, "UTF-8")
                ToolResult.ok(out)
            } catch (e: Exception) { ToolResult.fail(e.message ?: "错误") }
        })

        ToolRegistry.register(object : Tool {
            override val id = "text.hash"
            override val name = "哈希计算"
            override val category = "文本处理"
            override val desc = "计算文本的 MD5 / SHA-1 / SHA-256"
            override val params = listOf(
                ToolParam("input", "文本", ParamType.TEXTAREA, "", required = true),
                ToolParam("algo", "算法", ParamType.SELECT, "md5 / sha1 / sha256", options = listOf("md5", "sha1", "sha256"))
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = try {
                val input = ctx.substitute(p.optStr("input"))
                val algo = p.optStr("algo", "md5")
                val md = MessageDigest.getInstance(if (algo == "md5") "MD5" else algo.uppercase(Locale.US))
                val hex = md.digest(input.toByteArray()).joinToString("") { String.format("%02x", it) }
                ToolResult.ok(hex)
            } catch (e: Exception) { ToolResult.fail(e.message ?: "错误") }
        })

        ToolRegistry.register(object : Tool {
            override val id = "text.concat"
            override val name = "文本拼接与格式化"
            override val category = "文本处理"
            override val desc = "将多个变量/文本按模板拼接（支持变量替换）"
            override val params = listOf(
                ToolParam("template", "模板", ParamType.TEXTAREA, "支持 ${'$'}var、${'{'}var}、{{var}} 变量", required = true),
                ToolParam("var1", "变量1", ParamType.TEXT, "name=value 形式，可多个用换行分隔")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val template = p.optStr("template")
                val varsBlock = p.optStr("var1")
                for (line in varsBlock.split("\n")) {
                    val idx = line.indexOf("=")
                    if (idx > 0) ctx.setVar(line.substring(0, idx).trim(), ctx.substitute(line.substring(idx + 1).trim()))
                }
                return ToolResult.ok(ctx.substitute(template))
            }
        })
    }
}
