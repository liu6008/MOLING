package com.autopilot.app.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.autopilot.app.core.AppLogger
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * DeepSeek TTS 的 WebSocket 流式播放：
 * 服务端返回 24kHz / 16bit / 单声道裸 PCM，这里边收边写入 AudioTrack 直接出声，
 * 同时把 PCM 落盘，结束后封装成标准 WAV 缓存，下次同一段文字可直接秒播。
 *
 * 当设置里关闭“流式输出”或平台不支持流式时，TtsEngine 会走整段 HTTP 合成 + MediaPlayer。
 */
object DeepSeekStreamPlayback {
    private const val SAMPLE_RATE = 24000
    private const val CHANNELS = 1

    @Volatile private var active: Session? = null
    @Volatile private var pausedFlag = false

    private class Session(
        val ctx: Context,
        val opt: TtsOptions,
        val cacheFile: File
    ) {
        val tmpPcm = File(cacheFile.parentFile, cacheFile.name + ".pcm.part")
        @Volatile var track: AudioTrack? = null
        @Volatile var ws: WebSocket? = null
        @Volatile var stopped = false
        @Volatile var startedNotified = false
        @Volatile var bytesWritten = 0L
        @Volatile var framesPlayed = 0L
    }

    fun isActive(): Boolean = active != null
    fun isPaused(): Boolean = pausedFlag

    fun currentPosition(): Int {
        val s = active ?: return 0
        return ((s.framesPlayed.coerceAtLeast(0) * 1000L) / SAMPLE_RATE).toInt()
    }

    /** 直播流不知道总时长，返回 -1 让界面显示不确定进度条。 */
    fun duration(): Int = -1

    fun start(ctx: Context, opt: TtsOptions, cacheFile: File): Boolean {
        if (opt.provider != "deepseek") return false
        if (opt.apiKey.isBlank()) return false
        try {
            stop()
            val appCtx = ctx.applicationContext
            val s = Session(appCtx, opt, cacheFile)
            active = s
            pausedFlag = false
            thread(name = "deepseek-tts-stream") { runSession(s) }
            return true
        } catch (t: Throwable) {
            AppLogger.log("Tts", "启动 DeepSeek 流式失败: ${t.message}")
            runCatching { stop() }
            return false
        }
    }

    private fun resolveVoice(voice: String): String {
        val v = voice.trim().lowercase(Locale.US)
        return when {
            v == "tide" -> "tide"
            v == "stella" -> "stella"
            voice.contains("男") || voice.contains("yunxi", true) ||
                    voice.contains("Yunjian", true) || voice.contains("Onyx", true) -> "tide"
            else -> "stella"
        }
    }

    private fun runSession(s: Session) {
        var track: AudioTrack? = null
        var out: FileOutputStream? = null
        try {
            s.cacheFile.parentFile?.mkdirs()
            s.tmpPcm.delete()
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val trackBuf = minBuf * 2
            val at = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(trackBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = at
            s.track = at
            at.play()
            out = FileOutputStream(s.tmpPcm)

            val voice = resolveVoice(s.opt.voice)
            val root = s.opt.baseUrl.ifBlank { "https://api.deepseek.com" }
                .trim().trimEnd('/').removeSuffix("/v1").trimEnd('/')
            val wsBase = when {
                root.startsWith("https://") -> "wss://" + root.removePrefix("https://")
                root.startsWith("http://") -> "ws://" + root.removePrefix("http://")
                else -> "wss://$root"
            }
            val url = "$wsBase/v1/tools/tts?voice_id=$voice&format=pcm&filter_markdown=true"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${s.opt.apiKey}")
                .build()

            val done = CountDownLatch(1)
            val failure = AtomicReference<String?>(null)
            val finished = AtomicBoolean(false)
            val outStream = out

            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    try {
                        webSocket.send(JSONObject().put("event", "text").put("text", s.opt.text).toString())
                        webSocket.send(JSONObject().put("event", "finish_text").toString())
                    } catch (e: Exception) {
                        failure.set("DeepSeek 流式发送失败: ${e.message}")
                        done.countDown()
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (s.stopped) return
                    try {
                        val data = bytes.toByteArray()
                        if (data.isEmpty()) return
                        synchronized(s) {
                            outStream.write(data)
                            var off = 0
                            while (off < data.size && !s.stopped) {
                                val n = at.write(data, off, data.size - off, AudioTrack.WRITE_BLOCKING)
                                if (n <= 0) break
                                off += n
                            }
                            s.bytesWritten += off.toLong()
                            if (!s.startedNotified && off > 0) {
                                s.startedNotified = true
                                TtsPlayer.notifyStreamState("started")
                            }
                        }
                    } catch (e: Exception) {
                        if (!s.stopped) {
                            failure.set("DeepSeek 流式写入音频失败: ${e.message}")
                            done.countDown()
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val j = JSONObject(text)
                        if (j.optString("event") == "finish") {
                            val code = j.optString("code")
                            if (code != "success") {
                                failure.set("DeepSeek 语音合成失败：${j.optString("message").ifBlank { code }}")
                            } else {
                                finished.set(true)
                            }
                            done.countDown()
                        }
                    } catch (_: Exception) {
                        // 忽略非 JSON 文本消息
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!s.stopped) failure.set("DeepSeek 流式连接失败: ${t.message}")
                    done.countDown()
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    done.countDown()
                }
            }

            val ws = TtsHttp.client.newWebSocket(req, listener)
            s.ws = ws
            val ok = done.await(180, TimeUnit.SECONDS)
            if (!ok) failure.set("DeepSeek 流式合成超时")
            try { ws.cancel() } catch (_: Exception) {}

            if (s.stopped) return
            if (failure.get() != null || !finished.get() || s.bytesWritten <= 0) {
                throw TtsException(failure.get() ?: "DeepSeek 流式返回音频为空")
            }

            // 等 AudioTrack 把缓冲区里最后一段播完，再标记 finished 并写缓存
            val totalFrames = s.bytesWritten / 2L
            val drainDeadline = System.currentTimeMillis() + 10 * 60 * 1000L
            while (!s.stopped && System.currentTimeMillis() < drainDeadline) {
                val head = try { at.playbackHeadPosition.toLong() } catch (_: Exception) { totalFrames }
                s.framesPlayed = head
                if (head >= totalFrames) break
                try { Thread.sleep(40) } catch (_: InterruptedException) { break }
            }
            if (s.stopped) return

            try { out?.flush() } catch (_: Exception) {}
            try { out?.close() } catch (_: Exception) {}
            out = null

            if (WavCompat.pcmToWav(s.tmpPcm, s.cacheFile, SAMPLE_RATE, CHANNELS)) {
                s.tmpPcm.delete()
                TtsFileManager.clean(s.ctx)
                AppLogger.log("Tts", "DeepSeek 流式合成完成，已缓存: ${s.cacheFile.name}")
            } else {
                AppLogger.log("Tts", "DeepSeek 流式缓存 WAV 封装失败")
            }
            if (active === s) active = null
            TtsPlayer.notifyStreamState("finished")
        } catch (t: Throwable) {
            if (!s.stopped) {
                AppLogger.log("Tts", "DeepSeek 流式播放失败: ${t.message}")
                if (active === s) active = null
                TtsPlayer.notifyStreamState("error")
            }
        } finally {
            try { out?.close() } catch (_: Exception) {}
            try { s.ws?.cancel() } catch (_: Exception) {}
            try {
                track?.pause()
                track?.flush()
                track?.stop()
                track?.release()
            } catch (_: Exception) {}
            if (s.track === track) s.track = null
            if (s.stopped) {
                try { s.tmpPcm.delete() } catch (_: Exception) {}
            }
        }
    }

    fun pause() {
        pausedFlag = true
        active?.let {
            try { it.track?.pause() } catch (_: Exception) {}
        }
    }

    fun resume() {
        pausedFlag = false
        active?.let {
            try { it.track?.play() } catch (_: Exception) {}
        }
    }

    fun stop() {
        val s = active ?: return
        active = null
        pausedFlag = false
        s.stopped = true
        try { s.ws?.cancel() } catch (_: Exception) {}
        try {
            s.track?.pause()
            s.track?.flush()
            s.track?.stop()
            s.track?.release()
        } catch (_: Exception) {}
        s.track = null
        runCatching { s.tmpPcm.delete() }
    }
}
