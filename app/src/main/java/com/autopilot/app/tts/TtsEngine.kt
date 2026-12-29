package com.autopilot.app.tts

import android.content.Context
import com.autopilot.app.core.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object TtsEngine {

    suspend fun speak(
        ctx: Context,
        text: String,
        voice: String?,
        style: String?,
        pitch: Int = 0,
        rate: Int = 0,
        volume: Int = 0,
        providerOverride: String? = null,
        ignoreEnabled: Boolean = false,
        forcePlay: Boolean = false
    ): String {

        val t = text.trim()
        if (t.isEmpty()) return "没有可朗读的文本。"
        if (t.startsWith("[思考]") || t.startsWith("【思考】") || t.startsWith("<think>")) {
            return "拒绝：不允许朗读深度思考内容，只朗读最终回复。"
        }
        if (!ignoreEnabled && !TtsStore.enabled(ctx)) return "语音合成总开关已关闭。"

        val provider = providerOverride?.trim()?.lowercase()
            ?.takeIf { it in setOf("mimo", "openai", "edge", "deepseek") }
            ?: TtsStore.provider(ctx)
        val key = TtsStore.apiKey(ctx)
        if (provider != "edge" && key.isBlank()) return "未配置 API Key，请前往 设置 → 语音合成 填写。"

        val storedProvider = TtsStore.provider(ctx)
        val effVoice = when {
            !voice.isNullOrBlank() && (TtsStore.aiDecide(ctx) || provider != storedProvider) -> voice
            provider != storedProvider -> TtsStore.voice(ctx, provider)
            else -> TtsStore.voice(ctx, provider)
        }
        val effStyle = if (TtsStore.aiDecide(ctx) && !style.isNullOrBlank()) style else TtsStore.style(ctx, provider)

        val format = when (provider) {
            "edge" -> "mp3"
            "deepseek" -> "wav"
            else -> TtsStore.format(ctx)
        }

        val opt = buildOptions(ctx, provider, key, effVoice, effStyle, format, t, pitch, rate, volume)
        val shouldPlay = forcePlay || TtsStore.autoPlay(ctx)
        val cached = cacheFileFor(ctx, opt)
        if (cached.exists() && cached.length() > 0) {
            if (shouldPlay) TtsPlayer.play(ctx, cached)
            return resultText(cached, provider, effVoice, format, shouldPlay)
        }

        // 微软 Edge：自动播放时优先走“边收边播”，首块音频到达就开始朗读
        if (provider == "edge" && shouldPlay) {
            try { TtsPlayer.stop() } catch (_: Exception) {}
            if (TtsStreamPlayback.start(ctx, opt, cached)) {
                return "已合成并自动播放（流式）: ${cached.absolutePath}" + detail(provider, effVoice, format)
            }
        }

        val file = try {
            synthesize(ctx, opt)
        } catch (e: TtsException) {
            AppLogger.log("Tts", "合成失败: ${e.message}")
            return "合成失败：${e.message}"
        } catch (e: Exception) {
            AppLogger.log("Tts", "合成异常: ${e.message}")
            return "合成失败：${e.message}"
        }
        if (shouldPlay) TtsPlayer.play(ctx, file)
        return resultText(file, provider, effVoice, format, shouldPlay)
    }

    private fun buildOptions(
        ctx: Context,
        provider: String,
        key: String,
        voice: String,
        style: String,
        format: String,
        text: String,
        pitch: Int,
        rate: Int,
        volume: Int
    ): TtsOptions = TtsOptions(
        provider = provider,
        apiKey = key,
        baseUrl = TtsStore.baseUrl(ctx, provider),
        model = TtsStore.model(ctx, provider),
        text = text,
        voice = voice,
        style = style,
        format = format,
        pitch = pitch,
        rate = rate,
        volume = volume
    )

    private fun cacheFileFor(ctx: Context, opt: TtsOptions): File {
        val cacheDir = File(TtsFileManager.dir(ctx), "cache").apply { mkdirs() }
        val h = (opt.provider + "|" + opt.text + "|" + opt.voice + "|" + opt.style + "|" +
                opt.format + "|" + opt.pitch + "|" + opt.rate + "|" + opt.volume)
            .hashCode().let { if (it < 0) -it else it }
        return File(cacheDir, "c_$h.${opt.format}")
    }

    private fun detail(provider: String, voice: String, format: String): String {
        val providerName = when (provider) {
            "edge" -> "微软 Edge（第三方免费通道）"
            "deepseek" -> "DeepSeek 官方"
            "mimo" -> "小米 MiMo"
            "openai" -> "OpenAI 兼容"
            else -> provider
        }
        val voiceShow = voice.ifBlank { "默认音色" }
        return "（服务商=$providerName，音色=$voiceShow，格式=$format）"
    }

    private fun resultText(file: File, provider: String, voice: String, format: String, played: Boolean): String =
        "已合成并${if (played) "自动播放" else "保存"}: ${file.absolutePath}" + detail(provider, voice, format)

    private suspend fun synthesize(ctx: Context, opt: TtsOptions): File = withContext(Dispatchers.IO) {
        val cacheFile = cacheFileFor(ctx, opt)
        if (cacheFile.exists() && cacheFile.length() > 0) return@withContext cacheFile

        val adapter = TtsAdapterFactory.create(opt.provider)
        val tmp = TtsFileManager.newFile(ctx, opt.format)
        val r = adapter.synth(ctx, opt, tmp)

        try { r.audioFile.copyTo(cacheFile, overwrite = true) } catch (_: Exception) {}
        TtsFileManager.clean(ctx)
        cacheFile
    }
}
