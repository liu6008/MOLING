package com.autopilot.app.tts

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class EdgeTtsAdapter : TtsAdapter {
    override val providerName = "edge"

    override suspend fun synth(ctx: Context, opt: TtsOptions, outFile: File): TtsResult =
        withContext(Dispatchers.IO) {
            val audio = ByteArrayOutputStream()
            runSynthesis(opt) { chunk ->
                audio.write(chunk)
                true
            }
            val data = audio.toByteArray()
            if (data.isEmpty()) throw TtsException("Edge 返回音频为空")
            outFile.writeBytes(data)
            TtsResult(outFile, "audio/mpeg")
        }

    /**
     * 阻塞式流式合成：每收到一块 MP3 数据就通过 [onChunk] 吐出去。
     * 回调返回 false 表示外部已停止播放，应立即中断 WebSocket。
     * TtsPlayer 的流式播放线程调用它；普通 synth 复用同一套协议解析。
     */
    fun streamBlocking(opt: TtsOptions, onChunk: (ByteArray) -> Boolean) {
        runSynthesis(opt, onChunk)
    }

    private fun runSynthesis(opt: TtsOptions, onChunk: (ByteArray) -> Boolean) {
        val text = opt.text.trim()
        if (text.isEmpty()) throw TtsException("Edge(edge) 文本为空")

        val gec = SecMsGecV2.generate()
        val voice = opt.voice.ifBlank { DEFAULT_VOICE }
        val rate = if (opt.rate != 0) signed(opt.rate.coerceIn(-50, 50)) + "%" else styleToRate(opt.style)
        val pitch = signed(opt.pitch.coerceIn(-50, 50)) + "Hz"
        val volume = signed(opt.volume.coerceIn(-50, 50)) + "%"
        val ssml = buildSsml(voice, rate, pitch, volume, text)

        val errors = mutableListOf<String>()
        for (endpoint in listOf(NEW_WSS_BASE, LEGACY_WSS_BASE)) {
            var produced = false
            var aborted = false
            try {
                synthesizeOnce(endpoint, gec, ssml) { chunk ->
                    if (aborted) return@synthesizeOnce false
                    val keep = onChunk(chunk)
                    if (!keep) {
                        aborted = true
                        return@synthesizeOnce false
                    }
                    produced = true
                    true
                }
                return
            } catch (e: TtsException) {
                if (aborted) return
                errors.add(e.message ?: "未知错误")
            } catch (e: Exception) {
                if (aborted) return
                errors.add(e.message ?: e.javaClass.simpleName)
            }
            // 已经播出去一半的音频无法从头重试，直接报错，避免重复朗读
            if (produced) throw TtsException(errors.lastOrNull() ?: "Edge 流式合成中断")
        }
        throw TtsException(errors.joinToString("；"))
    }

    private fun synthesizeOnce(
        endpoint: String,
        gec: String,
        ssml: String,
        onChunk: (ByteArray) -> Boolean
    ) {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()

        val connectionId = UUID.randomUUID().toString().replace("-", "")
        val muid = UUID.randomUUID().toString().replace("-", "").uppercase()

        val request = Request.Builder()
            .url(buildUrl(endpoint, gec, connectionId))
            .header("Origin", ORIGIN)
            .header("User-Agent", UA)
            .header("Accept-Encoding", "gzip, deflate, br")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Pragma", "no-cache")
            .header("Cache-Control", "no-cache")
            .header("Cookie", "muid=$muid;")
            .header("Sec-MS-GEC", gec)
            .header("Sec-MS-GEC-Version", SEC_MS_GEC_VERSION)
            .build()

        val done = CountDownLatch(1)
        var err: String? = null
        var gotTurnEnd = false
        var gotAudio = false

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                try {
                    webSocket.send(CONFIG_MSG)
                    val requestId = UUID.randomUUID().toString().replace("-", "")

                    val ssmlMsg = "X-RequestId:$requestId\r\n" +
                            "Content-Type:application/ssml+xml\r\n" +
                            "X-Timestamp:${httpTimestamp()}Z\r\n" +
                            "Path:ssml\r\n\r\n" + ssml
                    webSocket.send(ssmlMsg)
                } catch (e: Exception) {
                    err = "Edge 发送请求失败: ${e.message}"
                    done.countDown()
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                try {
                    val d = bytes.toByteArray()
                    if (d.size < 2) return
                    val headerLen = ((d[0].toInt() and 0xFF) shl 8) or (d[1].toInt() and 0xFF)
                    val start = headerLen + 2
                    if (start < d.size) {
                        val chunk = d.copyOfRange(start, d.size)
                        gotAudio = true
                        if (!onChunk(chunk)) {
                            err = "已取消"
                            done.countDown()
                            runCatching { webSocket.cancel() }
                        }
                    }
                } catch (e: Exception) {
                    err = "Edge 音频解析失败: ${e.message}"
                    done.countDown()
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("Path:turn.end")) {
                    gotTurnEnd = true
                    done.countDown()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code
                val host = if (endpoint.startsWith("wss://api.")) "新端点" else "旧端点"
                err = if (code != null && code > 0) "Edge $host 握手失败 HTTP $code: ${t.message}"
                else "Edge $host 连接失败: ${t.message}"
                done.countDown()
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                done.countDown()
            }
        }

        val ws = client.newWebSocket(request, listener)
        try {
            val ok = done.await(120, TimeUnit.SECONDS)
            if (!ok) throw TtsException("Edge 合成超时（120s）")
            err?.let { throw TtsException(it) }
            if (!gotTurnEnd) throw TtsException("Edge 未收到 turn.end，可能被服务端中断")
            if (!gotAudio) throw TtsException("Edge 返回音频为空")
        } finally {
            try { ws.cancel() } catch (_: Exception) {}
            try { client.dispatcher.executorService.shutdown() } catch (_: Exception) {}
        }
    }

    private fun styleToRate(style: String): String = when {
        style.contains("活泼") || style.contains("快") -> "+15%"
        style.contains("沉稳") || style.contains("慢") -> "-10%"
        style.contains("奶凶") -> "+5%"
        style.contains("温柔") -> "-5%"
        else -> "+0%"
    }

    private fun signed(v: Int): String = if (v > 0) "+$v" else "$v"

    private fun secMsGec(): String = SecMsGecV2.generate()

    private fun buildUrl(endpoint: String, gec: String, connectionId: String): String {
        val keyParam = if (endpoint == NEW_WSS_BASE) "Ocp-Apim-Subscription-Key" else "TrustedClientToken"
        return "$endpoint?$keyParam=$TRUSTED_TOKEN&Sec-MS-GEC=$gec" +
                "&Sec-MS-GEC-Version=$SEC_MS_GEC_VERSION&ConnectionId=$connectionId"
    }

    private fun httpTimestamp(): String {
        val f = java.text.SimpleDateFormat(
            "EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'",
            java.util.Locale.US
        )
        f.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return f.format(java.util.Date())
    }

    private fun buildSsml(voice: String, rate: String, pitch: String, volume: String, text: String): String {
        val safe = text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='zh-CN'>" +
                "<voice name='$voice'>" +
                "<prosody rate='$rate' pitch='$pitch' volume='$volume'>$safe</prosody>" +
                "</voice></speak>"
    }

    companion object {
        private const val DEFAULT_VOICE = "zh-CN-XiaoxiaoNeural"

        private const val TRUSTED_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"

        private const val SEC_MS_GEC_VERSION = "2-143.0.3650.75"

        private const val NEW_WSS_BASE = "wss://api.msedgeservices.com/tts/cognitiveservices/websocket/v1"

        private const val LEGACY_WSS_BASE =
            "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"

        private const val ORIGIN = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold"

        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0"

        private val CONFIG_MSG: String =
            "Content-Type:application/json; charset=utf-8\r\n" +
                    "Path:speech.config\r\n\r\n" +
                    "{\"context\":{\"synthesis\":{\"audio\":{" +
                    "\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"}," +
                    "\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n"
    }
}
