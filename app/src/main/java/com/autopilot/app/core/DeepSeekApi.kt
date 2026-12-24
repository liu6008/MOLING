package com.autopilot.app.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

object DeepSeekApi {

    private const val BASE = "https://api.deepseek.com"
    private const val CONNECT_TIMEOUT = 20_000
    private const val READ_TIMEOUT = 180_000

    fun fetchBalance(apiKey: String): Pair<Boolean, String> = try {
        val conn = open("$BASE/user/balance", apiKey, "GET", null)
        val (code, body) = read(conn)
        if (code == 200) {
            val root = JSONObject(body)
            val arr = root.optJSONArray("balance_infos")
            if (arr != null && arr.length() > 0) {
                val sb = StringBuilder()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    if (i > 0) sb.append("\n\n")
                    sb.append("币种：").append(o.optString("currency", "CNY"))
                    sb.append("\n总余额：").append(o.optString("total_balance", "0"))
                    sb.append("\n充值余额：").append(o.optString("topped_up_balance", "0"))
                    sb.append("\n赠送余额：").append(o.optString("granted_balance", "0"))
                }
                true to sb.toString()
            } else {
                true to "账户暂无余额记录（可能为免费赠送账户）"
            }
        } else {
            false to "HTTP $code\n${errMsg(body)}"
        }
    } catch (e: Exception) {
        false to "查询失败：${e.message}"
    }

    fun chatOnce(apiKey: String, model: String, prompt: String, thinking: Boolean): Pair<Boolean, String> = try {
        val payload = JSONObject()
            .put("model", model)
            .put("stream", false)
            .put("max_tokens", 4096)
            .put("thinking", JSONObject().put("type", if (thinking) "enabled" else "disabled"))
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        val conn = open("$BASE/chat/completions", apiKey, "POST", payload.toString())
        val (code, body) = read(conn)
        if (code == 200) {
            val root = JSONObject(body)
            val msg = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            val content = msg?.optString("content", "") ?: ""
            val reasoning = msg?.optString("reasoning_content", "") ?: ""
            val usage = root.optJSONObject("usage")
            val sb = StringBuilder()
            if (reasoning.isNotBlank()) sb.append("【思考过程】\n$reasoning\n\n")
            sb.append(if (content.isBlank()) "（模型返回了空内容）" else content)
            if (usage != null) {
                sb.append("\n\n---\n用量：输入 ")
                    .append(usage.optInt("prompt_tokens", 0))
                    .append(" · 输出 ").append(usage.optInt("completion_tokens", 0))
                    .append(" · 合计 ").append(usage.optInt("total_tokens", 0))
            }
            true to sb.toString()
        } else {
            false to "HTTP $code\n${errMsg(body)}"
        }
    } catch (e: Exception) {
        false to "查询失败：${e.message}"
    }

    private fun open(url: String, apiKey: String, method: String, body: String?): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = CONNECT_TIMEOUT
        conn.readTimeout = READ_TIMEOUT
        conn.setRequestProperty("Accept", "application/json")
        if (apiKey.isNotBlank()) {
            conn.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
        }
        if (!body.isNullOrEmpty()) {
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
        }
        return conn
    }

    private fun read(conn: HttpURLConnection): Pair<Int, String> {
        val code = conn.responseCode
        val stream = if (code >= 400) conn.errorStream else conn.inputStream
        val sb = StringBuilder()
        if (stream != null) {
            stream.use { ins ->
                BufferedReader(InputStreamReader(ins, StandardCharsets.UTF_8)).use { br ->
                    var line = br.readLine()
                    while (line != null) {
                        sb.append(line)
                        line = br.readLine()
                    }
                }
            }
        }
        return code to sb.toString()
    }

    private fun errMsg(body: String): String {
        if (body.isBlank()) return "空响应"
        return try {
            val root = JSONObject(body)
            val err = root.optJSONObject("error")
            if (err != null) err.optString("message", body) else body.take(300)
        } catch (_: Exception) {
            body.take(300)
        }
    }
}
