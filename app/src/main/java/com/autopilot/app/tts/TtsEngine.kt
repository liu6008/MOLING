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

        val file = try {
            synthesize(ctx, provider, key, effVoice, effStyle, format, t, pitch, rate, volume)
        } catch (e: TtsException) {
            AppLogger.log("Tts", "合成失败: ${e.message}")
            return "合成失败：${e.message}"
        } catch (e: Exception) {
            AppLogger.log("Tts", "合成异常: ${e.message}")
            return "合成失败：${e.message}"
        }
        val shouldPlay = forcePlay || TtsStore.autoPlay(ctx)
        if (shouldPlay) TtsPlayer.play(ctx, file)

        val providerName = when (provider) {
            "edge" -> "微软 Edge（第三方免费通道）"
            "deepseek" -> "DeepSeek 官方"
            "mimo" -> "小米 MiMo"
            "openai" -> "OpenAI 兼容"
            else -> provider
        }
        val voiceShow = effVoice.ifBlank { "默认音色" }
        val modelShow = TtsStore.model(ctx, provider).ifBlank { "服务商默认" }
        return "已合成并${if (shouldPlay) "自动播放" else "保存"}: ${file.absolutePath}" +
                "（服务商=$providerName，音色=$voiceShow，模型=$modelShow，格式=$format）"
    }

    private suspend fun synthesize(
        ctx: Context,
        provider: String,
        key: String,
        voice: String,
        style: String,
        format: String,
        text: String,
        pitch: Int = 0,
        rate: Int = 0,
        volume: Int = 0
    ): File = withContext(Dispatchers.IO) {
        val cacheDir = File(TtsFileManager.dir(ctx), "cache").apply { mkdirs() }

        val h = (provider + "|" + text + "|" + voice + "|" + style + "|" + format + "|" + pitch + "|" + rate + "|" + volume)
            .hashCode().let { if (it < 0) -it else it }
        val cacheFile = File(cacheDir, "c_$h.$format")
        if (cacheFile.exists() && cacheFile.length() > 0) return@withContext cacheFile

        val adapter = TtsAdapterFactory.create(provider)
        val opt = TtsOptions(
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
        val tmp = TtsFileManager.newFile(ctx, format)
        val r = adapter.synth(ctx, opt, tmp)

        try { r.audioFile.copyTo(cacheFile, overwrite = true) } catch (_: Exception) {}
        TtsFileManager.clean(ctx)
        cacheFile
    }
}
