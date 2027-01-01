package com.autopilot.app.tts

import android.content.Context
import com.autopilot.app.core.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class TtsOptions(
    val provider: String,
    val apiKey: String,
    val baseUrl: String,
    val model: String,
    val text: String,
    val voice: String,
    val style: String,
    val format: String,

    val pitch: Int = 0,
    val rate: Int = 0,
    val volume: Int = 0,
    val extra: Map<String, String> = emptyMap()
)

data class TtsResult(val audioFile: File, val mime: String)

interface TtsAdapter {
    val providerName: String
    suspend fun synth(ctx: Context, opt: TtsOptions, outFile: File): TtsResult
}

object TtsAdapterFactory {
    fun create(provider: String): TtsAdapter = when (provider) {
        "openai" -> OpenaiAdapter()
        "edge" -> EdgeTtsAdapter()
        "deepseek" -> DeepSeekTtsAdapter()
        "xunfei" -> XunfeiAdapter()
        else -> MimoAdapter()
    }
}

class MimoAdapter : TtsAdapter {
    override val providerName = "mimo"

    override suspend fun synth(ctx: Context, opt: TtsOptions, outFile: File): TtsResult =
        withContext(Dispatchers.IO) {
            val base = opt.baseUrl.ifBlank { "https://api.xiaomimimo.com" }.trimEnd('/')
            val model = opt.model.ifBlank { "mimo-v2.5-tts" }

            val fmt = when (opt.format.lowercase()) {
                "wav", "mp3", "pcm", "pcm16" -> opt.format.lowercase()
                else -> "wav"
            }
            val body = JSONObject()
                .put("model", model)
                .put("messages", org.json.JSONArray().apply {
                    put(JSONObject().put("role", "user").put("content", opt.style.ifBlank { "用自然流畅的语气朗读" }))
                    put(JSONObject().put("role", "assistant").put("content", opt.text))
                })
                .put("audio", JSONObject().put("format", fmt).put("voice", opt.voice))
            val req = Request.Builder()
                .url("$base/v1/chat/completions")

                .header("api-key", opt.apiKey)
                .header("Authorization", "Bearer ${opt.apiKey}")
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            val resp = TtsHttp.client.newCall(req).execute()
            val code = resp.code
            val raw = resp.body?.string().orEmpty()
            if (code != 200) throw TtsException("小米($providerName) HTTP $code: ${errorMsg(code, raw)}")
            val j = JSONObject(raw)

            val choices = j.optJSONArray("choices")
            val b64 = choices?.optJSONObject(0)?.optJSONObject("message")?.optJSONObject("audio")?.optString("data").orEmpty()
            if (b64.isBlank()) throw TtsException("小米($providerName) 返回中没有 audio.data 字段")
            val bytes = try {
                Base64.getDecoder().decode(b64)
            } catch (e: Exception) {
                throw TtsException("小米($providerName) base64 解码失败: ${e.message}")
            }
            outFile.writeBytes(bytes)
            TtsResult(outFile, if (fmt == "mp3") "audio/mpeg" else "audio/wav")
        }
}

class OpenaiAdapter : TtsAdapter {
    override val providerName = "openai"

    override suspend fun synth(ctx: Context, opt: TtsOptions, outFile: File): TtsResult =
        withContext(Dispatchers.IO) {
            val base = opt.baseUrl.ifBlank { "https://api.openai.com" }.trimEnd('/')
            val model = opt.model.ifBlank { "tts-1" }
            val body = JSONObject()
                .put("model", model)
                .put("input", opt.text)
                .put("voice", opt.voice.ifBlank { "alloy" })
                .put("response_format", opt.format)
            val req = Request.Builder()
                .url("$base/v1/audio/speech")
                .header("Authorization", "Bearer ${opt.apiKey}")
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            val resp = TtsHttp.client.newCall(req).execute()
            val code = resp.code
            if (code != 200) {
                val err = resp.body?.string().orEmpty().take(200)
                throw TtsException("OpenAI($providerName) HTTP $code: $err")
            }

            resp.body?.byteStream()?.use { ins ->
                outFile.outputStream().use { os -> ins.copyTo(os, 8192) }
            } ?: throw TtsException("OpenAI($providerName) 响应体为空")
            TtsResult(outFile, if (opt.format == "mp3") "audio/mpeg" else "audio/wav")
        }
}

object TtsHttp {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()
}

class TtsException(msg: String) : Exception(msg)

private fun errorMsg(code: Int, raw: String): String = when (code) {
    401 -> "密钥无效（401）"
    429 -> "请求过于频繁（429）"
    else -> raw.take(150)
}

class DeepSeekTtsAdapter : TtsAdapter {
    override val providerName = "deepseek"

    override suspend fun synth(ctx: Context, opt: TtsOptions, outFile: File): TtsResult =
        withContext(Dispatchers.IO) {

            val root = opt.baseUrl.ifBlank { "https://api.deepseek.com" }
                .trim().trimEnd('/').removeSuffix("/v1").trimEnd('/')
            val voiceId = when (opt.voice.trim().lowercase()) {
                "tide" -> "tide"
                "stella" -> "stella"
                else -> if (opt.voice.contains("男") || opt.voice.contains("yunxi", true)
                    || opt.voice.contains("Yunjian", true) || opt.voice.contains("Onyx", true)
                ) "tide" else "stella"
            }
            val fmt = if (opt.format.lowercase() == "pcm") "pcm" else "wav"
            val body = JSONObject()
                .put("text", opt.text)
                .put("voice_id", voiceId)
                .put("format", fmt)
                .put("filter_markdown", true)
            val req = Request.Builder()
                .url("$root/v1/tools/tts")
                .header("Authorization", "Bearer ${opt.apiKey}")
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            AppLogger.log("Tts", "DeepSeek TTS 请求 $root/v1/tools/tts voice=$voiceId format=$fmt")
            val resp = TtsHttp.client.newCall(req).execute()
            if (!resp.isSuccessful) {
                val msg = try { resp.body?.string().orEmpty().take(200) } catch (_: Exception) { "" }
                throw TtsException(when (resp.code) {
                    401 -> "DeepSeek 密钥无效（401）"
                    402 -> "DeepSeek 余额不足（402）"
                    429 -> "请求过于频繁（429）"
                    else -> "DeepSeek 语音合成失败 HTTP ${resp.code}：$msg"
                })
            }
            val stream = resp.body?.byteStream() ?: throw TtsException("DeepSeek 语音合成返回空响应")
            stream.use { input -> outFile.outputStream().use { out -> input.copyTo(out) } }
            if (outFile.length() < 1000L) throw TtsException("DeepSeek 返回的音频过短，可能失败")
            TtsResult(outFile, if (fmt == "pcm") "audio/pcm" else "audio/wav")
        }
}


/**
 * 讯飞开放平台语音合成（WebSocket 在线合成 v2）。
 * 因为配置里只保留一个 API 密钥输入框，讯飞凭据格式约定为：AppId|APIKey|APISecret。
 */
class XunfeiAdapter : TtsAdapter {
    override val providerName = "xunfei"

    override suspend fun synth(ctx: Context, opt: TtsOptions, outFile: File): TtsResult =
        withContext(Dispatchers.IO) {
            val parts = opt.apiKey.split("|", "｜").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size < 3) {
                throw TtsException("讯飞密钥格式应为：AppId|APIKey|APISecret")
            }
            val appId = parts[0]
            val apiKey = parts[1]
            val apiSecret = parts[2]
            val text = opt.text.trim()
            if (text.isEmpty()) throw TtsException("讯飞文本为空")
            val url = buildAuthUrl(apiKey, apiSecret)
            val voice = opt.voice.ifBlank { "xiaoyan" }

            val data = JSONObject()
                .put("status", 2)
                .put("text", android.util.Base64.encodeToString(text.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP))
            val msg = JSONObject()
                .put("common", JSONObject().put("app_id", appId))
                .put("business", JSONObject()
                    .put("aue", "raw")
                    .put("auf", "audio/L16;rate=16000")
                    .put("vcn", voice)
                    .put("tte", "UTF8"))
                .put("data", data)
                .toString()

            val audio = ByteArrayOutputStream()
            val done = CountDownLatch(1)
            val failure = AtomicReference<String?>(null)
            val finished = AtomicBoolean(false)

            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    try {
                        webSocket.send(msg)
                    } catch (e: Exception) {
                        failure.set("讯飞发送请求失败: ${e.message}")
                        done.countDown()
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val j = JSONObject(text)
                        val code = j.optInt("code", -1)
                        if (code != 0) {
                            failure.set("讯飞语音合成失败（$code）：${j.optString("message")}")
                            done.countDown()
                            return
                        }
                        val d = j.optJSONObject("data")
                        val b64 = d?.optString("audio").orEmpty()
                        if (b64.isNotBlank()) {
                            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                            synchronized(audio) { audio.write(bytes) }
                        }
                        if (d?.optInt("status", -1) == 2) {
                            finished.set(true)
                            done.countDown()
                        }
                    } catch (e: Exception) {
                        failure.set("讯飞返回解析失败: ${e.message}")
                        done.countDown()
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    failure.set("讯飞连接失败: ${t.message}")
                    done.countDown()
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    done.countDown()
                }
            }

            val ws = TtsHttp.client.newWebSocket(Request.Builder().url(url).build(), listener)
            try {
                val ok = done.await(90, TimeUnit.SECONDS)
                if (!ok) throw TtsException("讯飞语音合成超时")
                failure.get()?.let { throw TtsException(it) }
                if (!finished.get()) throw TtsException("讯飞语音合成未正常结束")
            } finally {
                try { ws.cancel() } catch (_: Exception) {}
            }

            val pcm = synchronized(audio) { audio.toByteArray() }
            if (pcm.size < 600) throw TtsException("讯飞返回音频过短")
            val tmp = File(outFile.parentFile, outFile.name + ".pcm")
            try {
                tmp.writeBytes(pcm)
                if (!WavCompat.pcmToWav(tmp, outFile, 16000, 1)) {
                    throw TtsException("讯飞音频封装 WAV 失败")
                }
            } finally {
                try { tmp.delete() } catch (_: Exception) {}
            }
            TtsResult(outFile, "audio/wav")
        }

    private fun buildAuthUrl(apiKey: String, apiSecret: String): String {
        val host = "tts-api.xfyun.cn"
        val date = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }.format(Date())
        val origin = "host: $host\ndate: $date\nGET /v2/tts HTTP/1.1"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(apiSecret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val sig = android.util.Base64.encodeToString(mac.doFinal(origin.toByteArray(Charsets.UTF_8)), android.util.Base64.NO_WRAP)
        val authOrigin = "api_key=\"$apiKey\", algorithm=\"hmac-sha256\", headers=\"host date request-line\", signature=\"$sig\""
        val authorization = android.util.Base64.encodeToString(authOrigin.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
        return "wss://$host/v2/tts?authorization=" + URLEncoder.encode(authorization, "UTF-8") +
                "&date=" + URLEncoder.encode(date, "UTF-8") +
                "&host=" + URLEncoder.encode(host, "UTF-8")
    }
}
