package com.autopilot.app.tools

import com.autopilot.app.data.ToolResult
import com.autopilot.app.tts.TtsEngine
import com.autopilot.app.tts.TtsStore
import com.autopilot.app.tts.TtsPlayer
import org.json.JSONObject

object TtsTools {

    fun registerAll() {
        ToolRegistry.register(object : Tool {
            override val id = "tts.speak"
            override val name = "语音合成"
            override val category = "多媒体"
            override val desc = "把文本合成为语音并在应用内播放（多服务商：微软 Edge / DeepSeek / 讯飞 / 小米 MiMo / OpenAI 兼容）。只朗读最终面向用户的回复，严禁朗读深度思考/推理过程。edge 无需 API Key，但属于第三方非官方通道，仅供个人低频体验，请勿商用、批量或高频调用；其可用性由第三方决定，可能随时失效。pitch/rate/volume 三个数值参数仅 edge 原生支持（-50~+50，默认 0）。可用 provider 参数在本次朗读临时切换服务商。"
            override val params = listOf(
                ToolParam("text", "要朗读的文本", ParamType.TEXTAREA, "最终回复内容（不含思考过程）", true),
                ToolParam("provider", "服务商", ParamType.TEXT, "可选：edge / deepseek / xunfei / mimo / openai（不传则用设置里的当前服务商）"),
                ToolParam("voice", "音色", ParamType.TEXT, "可选：AI 自选模式下可指定（如 冰糖/茉莉/Mia 或 edge 的 zh-CN-XiaoxiaoNeural）"),
                ToolParam("style", "风格", ParamType.TEXT, "可选：AI 自选模式下可指定（如 语速快一点）"),
                ToolParam("pitch", "音调", ParamType.NUMBER, "可选：-50 ~ +50，正数偏高音，默认 0（仅 edge 生效）"),
                ToolParam("rate", "语速", ParamType.NUMBER, "可选：-50 ~ +50，正数偏快，默认 0（仅 edge 生效）"),
                ToolParam("volume", "音量", ParamType.NUMBER, "可选：-50 ~ +50，默认 0（仅 edge 生效）")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val text = ctx.substitute(p.optStr("text")).trim()
                if (text.isBlank()) return ToolResult.fail("没有可朗读的文本。")
                val provider = ctx.substitute(p.optStr("provider")).trim()
                val voice = ctx.substitute(p.optStr("voice")).trim()
                val style = ctx.substitute(p.optStr("style")).trim()
                val pitch = ctx.substitute(p.optStr("pitch")).trim().toIntOrNull() ?: 0
                val rate = ctx.substitute(p.optStr("rate")).trim().toIntOrNull() ?: 0
                val volume = ctx.substitute(p.optStr("volume")).trim().toIntOrNull() ?: 0
                val r = TtsEngine.speak(
                    ctx.app, text, voice.ifBlank { null }, style.ifBlank { null },
                    pitch, rate, volume, provider.ifBlank { null }
                )
                return if (r.startsWith("已合成")) ToolResult.ok(r) else ToolResult.fail(r)
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "tts.switch"
            override val name = "切换语音引擎"
            override val category = "多媒体"
            override val desc = "切换语音合成的服务商/音色/风格，并可选是否允许 AI 自选音色。用户可以让你换一个声音说话时使用。provider：edge（微软免Key）/ deepseek / xunfei / mimo（小米）/ openai。切换后立即对新朗读生效。"
            override val params = listOf(
                ToolParam("provider", "服务商", ParamType.TEXT, "edge / deepseek / xunfei / mimo / openai"),
                ToolParam("voice", "音色", ParamType.TEXT, "可选：该服务商支持的音色名（edge 如 zh-CN-YunxiNeural）"),
                ToolParam("style", "风格", ParamType.TEXT, "可选：风格描述"),
                ToolParam("ai_decide", "允许AI自选音色", ParamType.BOOLEAN, "可选：true=AI 每次朗读可自选音色；false=固定用当前音色")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val app = ctx.app
                val provider = ctx.substitute(p.optStr("provider")).trim().lowercase()
                val voice = ctx.substitute(p.optStr("voice")).trim()
                val style = ctx.substitute(p.optStr("style")).trim()
                if (provider.isNotBlank() && provider !in setOf("edge", "deepseek", "xunfei", "mimo", "openai")) {
                    return ToolResult.fail("provider 不合法，可选：edge / deepseek / xunfei / mimo / openai")
                }
                val oldP = TtsStore.provider(app)
                val oldKey = TtsStore.apiKey(app, oldP)
                if (oldKey.isNotBlank()) TtsStore.setApiKey(app, oldKey, oldP)
                val target = provider.ifBlank { oldP }
                val key = if (target == oldP) oldKey else TtsStore.apiKey(app, target)
                val targetVoice = voice.ifBlank {
                    TtsStore.voice(app, target).ifBlank { TtsStore.voices(target).firstOrNull()?.first ?: "" }
                }
                val targetStyle = style.ifBlank { TtsStore.style(app, target) }
                val aiDecide = if (p.has("ai_decide")) p.optBoolean("ai_decide", false) else TtsStore.aiDecide(app)
                TtsStore.saveUnified(
                    ctx = app,
                    provider = target,
                    apiKey = key,
                    baseUrl = TtsStore.baseUrl(app, target),
                    model = TtsStore.model(app, target),
                    voice = targetVoice,
                    style = targetStyle,
                    format = if (target == "edge" || target == "mimo") "mp3" else "wav",
                    stream = TtsStore.stream(app, target),
                    autoPlay = TtsStore.autoPlay(app),
                    aiDecide = aiDecide,
                    enabled = TtsStore.enabled(app),
                    keepDays = TtsStore.keepDays(app)
                )
                val cur = TtsStore.provider(app)
                val curVoice = TtsStore.voice(app, cur).ifBlank { "默认音色" }
                return ToolResult.ok("已切换语音：服务商=$cur，音色=$curVoice，AI自选音色=${TtsStore.aiDecide(app)}")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "tts.status"
            override val name = "获取语音配置"
            override val category = "多媒体"
            override val desc = "查询当前语音合成用的是哪个服务商、哪个音色、哪个模型、是否开启、是否自动播放。想知道「我现在是什么声音」时用它，不需要先合成一段。"
            override val params: List<ToolParam> = emptyList()
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val provider = TtsStore.provider(ctx.app)
                val providerName = when (provider) {
                    "edge" -> "微软 Edge（第三方免费通道，免密钥）"
                    "deepseek" -> "DeepSeek 官方"
                    "mimo" -> "小米 MiMo"
                    "openai" -> "OpenAI 兼容"
                    "xunfei" -> "讯飞开放平台"
                    else -> provider
                }
                val voiceId = TtsStore.voice(ctx.app, provider)
                val voiceName = TtsStore.voices(provider).firstOrNull { it.first == voiceId }?.second
                    ?: voiceId.ifBlank { "默认" }
                val cfgName = runCatching {
                    com.autopilot.app.data.SkillStore.displayName(ctx.app, com.autopilot.app.data.ApiSkills.TTS)
                }.getOrDefault("未配置")
                return ToolResult.ok(
                    "当前语音：服务商=$providerName（$provider）\n" +
                            "音色=$voiceName（$voiceId）\n" +
                            "模型=${TtsStore.model(ctx.app, provider).ifBlank { "服务商默认" }}\n" +
                            "总开关=${if (TtsStore.enabled(ctx.app)) "开" else "关"}，自动播放=${if (TtsStore.autoPlay(ctx.app)) "是" else "否"}，流式输出=${if (TtsStore.stream(ctx.app, provider)) "开" else "关"}\n" +
                            "配置快照=$cfgName"
                )
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "tts.stop"
            override val name = "停止朗读"
            override val category = "多媒体"
            override val desc = "立即停止当前语音合成播放并清空播放队列。"
            override val params: List<ToolParam> = emptyList()
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                TtsPlayer.stop()
                return ToolResult.ok("已停止朗读。")
            }
        })
    }
}
