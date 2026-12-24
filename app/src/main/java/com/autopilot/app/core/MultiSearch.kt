package com.autopilot.app.core

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import android.text.Html
import java.nio.charset.Charset

object MultiSearch {

    data class Item(val title: String, val url: String, val snippet: String, val engine: String)
    data class Out(val ok: Boolean, val engine: String?, val results: List<Item>, val errors: List<String>)

    private const val UA_PC =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private const val UA_IPHONE =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) " +
        "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1"

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()

    private val OPT = setOf(RegexOption.DOT_MATCHES_ALL)

    private fun enc(q: String): String =
        URLEncoder.encode(q, "UTF-8").replace("+", "%20")

    private fun clean(raw: String): String {
        var t = raw
        t = Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE).replace(t, " ")
        t = Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE).replace(t, " ")
        t = Regex("<[^>]+>").replace(t, " ")
        t = Html.fromHtml(t, Html.FROM_HTML_MODE_LEGACY).toString()
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private fun jsonUnescape(s: String): String = try {
        JSONObject("{\"v\":\"$s\"}").getString("v")
    } catch (_: Exception) {
        Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString()
    }

    private fun unesc(s: String): String =
        Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString()

    private fun fetch(url: String, ua: String): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", ua)
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            val body = resp.body ?: throw RuntimeException("空响应")
            val bytes = body.bytes()
            val ct = resp.header("Content-Type").orEmpty()
            return String(bytes, detectCharset(ct, bytes))
        }
    }

    private fun detectCharset(contentType: String, bytes: ByteArray): Charset {
        var name: String? = null
        Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(contentType)?.let { name = it.groupValues[1] }
        if (name == null) {
            val head = String(bytes, 0, minOf(4096, bytes.size), Charset.forName("ISO-8859-1"))
            Regex("charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(head)?.let { name = it.groupValues[1] }
        }
        val n = name?.lowercase() ?: "utf-8"
        return try {
            when {
                n.contains("gb") -> Charset.forName("GBK")
                n.contains("utf") -> Charsets.UTF_8
                n.contains("big5") -> Charset.forName("Big5")
                else -> Charset.forName(n)
            }
        } catch (_: Exception) { Charsets.UTF_8 }
    }

    private fun searchBing(query: String, count: Int): List<Item> {
        val html = fetch("https://cn.bing.com/search?q=${enc(query)}&count=$count", UA_PC)
        val out = mutableListOf<Item>()
        Regex("<li class=\"b_algo\"[\\s\\S]*?</li>", OPT).findAll(html).forEach { b ->
            val block = b.value
            val m = Regex("<h2[^>]*>\\s*<a[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>").find(block) ?: return@forEach
            val u = unesc(m.groupValues[1])
            val title = clean(m.groupValues[2])
            val snip = Regex("<p[^>]*>([\\s\\S]*?)</p>").find(block)?.let { clean(it.groupValues[1]) } ?: ""
            if (title.isNotEmpty()) out.add(Item(title, u, snip, "bing"))
            if (out.size >= count) return out
        }
        return out
    }

    private fun search360(query: String, count: Int): List<Item> {
        val html = fetch("https://www.so.com/s?q=${enc(query)}", UA_PC)
        val out = mutableListOf<Item>()
        Regex("<li class=\"res-list[\\s\\S]*?</li>", OPT).findAll(html).forEach { b ->
            val block = b.value
            val m = Regex("<h3[^>]*>\\s*<a[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>").find(block) ?: return@forEach
            var u = unesc(m.groupValues[1])
            Regex("data-mdurl=\"([^\"]+)\"").find(block)?.let { u = unesc(it.groupValues[1]) }
            val title = clean(m.groupValues[2])
            val snip = Regex("<p[^>]*class=\"[^\"]*res-desc[^\"]*\"[^>]*>([\\s\\S]*?)</p>")
                .find(block)?.let { clean(it.groupValues[1]) } ?: ""
            if (title.isNotEmpty()) out.add(Item(title, u, snip, "so360"))
            if (out.size >= count) return out
        }
        return out
    }

    private fun searchSogou(query: String, count: Int): List<Item> {
        val html = fetch("https://www.sogou.com/web?query=${enc(query)}", UA_IPHONE)
        val out = mutableListOf<Item>()
        Regex("<h3 class=vr-tit[\\s\\S]*?<a[^>]*href=\"\\./([^\"]+)\"[^>]*>([\\s\\S]*?)</a>", OPT)
            .findAll(html).forEach { m ->
                val href = m.groupValues[1]
                val title = clean(m.groupValues[2])
                if (title.length <= 2 || title.contains("大家还在搜")) return@forEach
                var u = "https://m.sogou.com/web/searchList.jsp?${href.substringAfter("?", "")}"
                Regex("url=([^&]+)").find(href)?.let {
                    u = try { URLDecoder.decode(it.groupValues[1], "UTF-8") } catch (_: Exception) { it.groupValues[1] }
                }
                out.add(Item(title, u, "", "sogou"))
                if (out.size >= count) return out
            }
        return out
    }

    private fun searchSm(query: String, count: Int): List<Item> {
        val html = fetch("https://m.sm.cn/s?q=${enc(query)}", UA_IPHONE)
        val out = mutableListOf<Item>()
        val skip = listOf("换一换", "其他人还搜", "相关搜索", "大家都在搜", "猜你想搜", "热词")
        Regex("\"title\":\"((?:[^\"\\\\]|\\\\.)*)\",\"desc\":\"((?:[^\"\\\\]|\\\\.)*)\",\"url\":\"(https?://(?:[^\"\\\\]|\\\\.)*)\"")
            .findAll(html).forEach { m ->
                val u = unesc(jsonUnescape(m.groupValues[3]))
                val title = clean(jsonUnescape(m.groupValues[1]))
                val snip = clean(jsonUnescape(m.groupValues[2]))
                if (title.length <= 2) return@forEach
                if (skip.any { title.contains(it) }) return@forEach
                if (u.contains("sm.cn")) return@forEach
                out.add(Item(title, u, snip, "sm"))
                if (out.size >= count) return out
            }
        return out
    }

    private fun searchBaidu(query: String, count: Int): List<Item> {
        val html = fetch("https://m.baidu.com/s?word=${enc(query)}", UA_IPHONE)
        if (html.contains("安全验证") || html.length < 5000) return emptyList()
        val out = mutableListOf<Item>()
        Regex("<div[^>]*class=\"[^\"]*result[^\"]*\"[\\s\\S]*?</div>", OPT).findAll(html).forEach { b ->
            val block = b.value
            val m = Regex("<a[^>]*href=\"(https?://[^\"]+)\"[^>]*>([\\s\\S]*?)</a>").find(block) ?: return@forEach
            var u = unesc(m.groupValues[1])
            if (u.contains("baidu.com/link?url=")) {
                u = "https://www.baidu.com/link?url=" + u.substringAfter("url=", "")
            }
            val title = clean(m.groupValues[2])
            var pm = Regex("<span[^>]*class=\"[^\"]*content-right[^\"]*\"[\\s\\S]*?</span>").find(block)
            if (pm == null) pm = Regex("<p[^>]*>([\\s\\S]*?)</p>").find(block)
            val snip = pm?.let { clean(it.groupValues[1]) } ?: ""
            if (title.length > 2) out.add(Item(title, u, snip, "baidu"))
            if (out.size >= count) return out
        }
        return out
    }

    private val engines = listOf(
        "bing" to ::searchBing,
        "so360" to ::search360,
        "sogou" to ::searchSogou,
        "sm" to ::searchSm,
        "baidu" to ::searchBaidu
    )

    fun search(query: String, count: Int = 8): Out {
        val errors = mutableListOf<String>()
        val want = if (count <= 0) 8 else count
        for ((name, fn) in engines) {
            try {
                val r = fn(query, want)
                if (r.isNotEmpty()) return Out(true, name, r, errors)
                errors.add("$name: 无结果")
            } catch (e: Exception) {
                errors.add("$name: ${e.javaClass.simpleName}: ${(e.message ?: "").take(100)}")
            }
            try { Thread.sleep(500) } catch (_: Exception) {}
        }
        return Out(false, null, emptyList(), errors)
    }

    fun engineCnName(e: String?): String = when (e) {
        "bing" -> "必应"
        "so360" -> "360"
        "sogou" -> "搜狗"
        "sm" -> "神马"
        "baidu" -> "百度"
        else -> "未知"
    }
}
