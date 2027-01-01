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
        forcePlay: Boolean = false,
        onStage: ((String, Int) -> Unit)? = null
    ): String {

        val t = text.trim()
        if (t.isEmpty()) return "没有可朗读的文本。"
        if (t.startsWith("[思考]") || t.startsWith("【思考】") || t.startsWith("<think>")) {
            return "拒绝：不允许朗读深度思考内容，只朗读最终回复。"
        }
        if (!ignoreEnabled && !TtsStore.enabled(ctx)) return "语音合成总开关已关闭。"

        val provider = providerOverride?.trim()?.lowercase()
            ?.takeIf { it in setOf("mimo", "openai", "edge", "deepseek", "xunfei") }
            ?: TtsStore.provider(ctx)
        val key = TtsStore.apiKey(ctx, provider)
        if (provider != "edge" && key.isBlank()) {
            return if (provider == "xunfei") "未配置讯飞密钥，请按 AppId|APIKey|APISecret 填写。"
            else "未配置 API Key，请前往 设置 → 朗读与音色设置 填写。"
        }

        val storedProvider = TtsStore.provider(ctx)
        val effVoice = when {
            !voice.isNullOrBlank() && (TtsStore.aiDecide(ctx) || provider != storedProvider) -> voice
            provider != storedProvider -> TtsStore.voice(ctx, provider)
            else -> TtsStore.voice(ctx, provider)
        }
        val effStyle = if (TtsStore.aiDecide(ctx) && !style.isNullOrBlank()) style else TtsStore.style(ctx, provider)

        val format = when (provider) {
            "edge" -> "mp3"
            "deepseek", "xunfei" -> "wav"
            else -> TtsStore.format(ctx)
        }

        val opt = buildOptions(ctx, provider, key, effVoice, effStyle, format, t, pitch, rate, volume)
        val shouldPlay = forcePlay || TtsStore.autoPlay(ctx)
        val cached = cacheFileFor(ctx, opt)
        if (cached.exists() && cached.length() > 0) {
            if (format == "wav") WavCompat.ensurePlayable(cached)
            onStage?.invoke("已命中缓存，准备播放…", 100)
            if (shouldPlay) TtsPlayer.play(ctx, cached)
            return resultText(cached, provider, effVoice, format, shouldPlay)
        }

        // 开启“流式输出”且服务商支持时，边合成边播放
        if (shouldPlay && TtsStore.stream(ctx, provider)) {
            if (provider == "edge") {
                try { TtsPlayer.stop() } catch (_: Exception) {}
                onStage?.invoke("正在连接微软流式语音…", -1)
                if (TtsStreamPlayback.start(ctx, opt, cached)) {
                    return "已合成并自动播放（流式）: ${cached.absolutePath}" + detail(provider, effVoice, format)
                }
            } else if (provider == "deepseek") {
                try { TtsPlayer.stop() } catch (_: Exception) {}
                onStage?.invoke("正在连接 DeepSeek 流式语音…", -1)
                if (DeepSeekStreamPlayback.start(ctx, opt, cached)) {
                    return "已合成并自动播放（流式）: ${cached.absolutePath}" + detail(provider, effVoice, format)
                }
            }
        }

        onStage?.invoke("正在合成语音…", -1)
        val file = try {
            synthesize(ctx, opt)
        } catch (e: TtsException) {
            AppLogger.log("Tts", "合成失败: ${e.message}")
            return "合成失败：${e.message}"
        } catch (e: Exception) {
            AppLogger.log("Tts", "合成异常: ${e.message}")
            return "合成失败：${e.message}"
        }
        onStage?.invoke("合成完成，正在播放…", 100)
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
        val h = (opt.provider + "|" + opt.baseUrl + "|" + opt.model + "|" + opt.text + "|" +
                opt.voice + "|" + opt.style + "|" + opt.format + "|" +
                opt.pitch + "|" + opt.rate + "|" + opt.volume)
            .hashCode().let { if (it < 0) -it else it }
        return File(cacheDir, "c_$h.${opt.format}")
    }

    private fun detail(provider: String, voice: String, format: String): String {
        val providerName = when (provider) {
            "edge" -> "微软 Edge（第三方免费通道）"
            "deepseek" -> "DeepSeek 官方"
            "mimo" -> "小米 MiMo"
            "openai" -> "OpenAI 兼容"
            "xunfei" -> "讯飞开放平台"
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
        if (r.mime.contains("wav") || opt.format == "wav") {
            WavCompat.ensurePlayable(r.audioFile)
        }

        try { r.audioFile.copyTo(cacheFile, overwrite = true) } catch (_: Exception) {}
        TtsFileManager.clean(ctx)
        cacheFile
    }
}
