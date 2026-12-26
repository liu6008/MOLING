package com.autopilot.app.tools

import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.mozilla.javascript.Context
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

object JsTools {

    private val jsPool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "js-exec").apply { isDaemon = true }
    }

    fun register() {
        ToolRegistry.register(object : Tool {
            override val id = "tools.js_exec"
            override val name = "执行 JavaScript 脚本"
            override val category = "高级工具"
            override val desc = "执行 JavaScript 代码，可用 api.shell/api.httpGet/api.toast/api.log/api.sleep"
            override val params = listOf(
                ToolParam("code", "JS 代码", ParamType.TEXTAREA, "", true),
                ToolParam("input", "输入数据", ParamType.TEXT, "可选，脚本中用 input 读取")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                val code = ctx.substitute(p.optStr("code"))
                if (code.isBlank()) return@withContext ToolResult.fail("代码为空")
                val input = p.optStr("input")
                if (code.length > 200_000) return@withContext ToolResult.fail("JS 代码过长（超过 20 万字符），请精简")

                val future: Future<String?> = when (com.autopilot.app.data.Store.jsEngineChoice()) {
                    "quickjs" -> com.autopilot.app.tools.QuickJsExecutor.execute(code, input, ctx)
                    else -> jsPool.submit<String?> { rhinoExecute(code, input, ctx) }
                }

                try {
                    val result = future.get(15, TimeUnit.SECONDS)
                    when {
                        result == null -> ToolResult.fail("JS 执行无结果")
                        result.startsWith("ok:") -> {
                            val out = result.removePrefix("ok:")

                            val limited = if (out.length > 4000) out.take(4000) + "\n…（输出过长，已截断，共 ${out.length} 字符）" else out
                            ToolResult.ok(limited)
                        }
                        result == "timeout" -> ToolResult.fail("JS 执行超时（超过 15 秒，可能存在死循环）")
                        else -> ToolResult.fail("JS 错误: ${result.removePrefix("err:")}")
                    }
                } catch (e: TimeoutException) {
                    future.cancel(true)
                    ToolResult.fail("JS 执行超时（超过 15 秒，已强制中断）")
                } catch (e: Exception) {
                    future.cancel(true)
                    ToolResult.fail("JS 执行异常: ${e.message}")
                }
            }
        })
    }

    private fun rhinoExecute(code: String, input: String?, ctx: ToolContext): String? {
        var rhino: Context? = null
        try {
            rhino = Context.enter()
            rhino.optimizationLevel = -1
            rhino.languageVersion = Context.VERSION_ES6

            rhino.setClassShutter(object : org.mozilla.javascript.ClassShutter {
                override fun visibleToScripts(fullClassName: String?): Boolean {
                    if (fullClassName == null) return true
                    val allow = listOf(
                        "java.lang.String", "java.lang.Math", "java.lang.Integer",
                        "java.lang.Long", "java.lang.Double", "java.lang.Boolean",
                        "java.lang.Character", "java.lang.Short", "java.lang.Float",
                        "java.lang.Byte", "java.lang.Object",
                        "java.util.List", "java.util.Map", "java.util.ArrayList",
                        "java.util.HashMap", "java.util.LinkedHashMap",
                        "com.autopilot.app.tools.JsTools\$JsApi",
                        "com.autopilot.app.tools.JsTools.JsApi"
                    )
                    return allow.any { fullClassName == it || fullClassName.startsWith("$it$") }
                }
            })
            val scope = rhino.initStandardObjects()

            try { org.mozilla.javascript.ScriptableObject.deleteProperty(scope, "Packages") } catch (_: Exception) {}
            try { org.mozilla.javascript.ScriptableObject.deleteProperty(scope, "java") } catch (_: Exception) {}
            val jsApi = JsApi(ctx)
            val api = Context.javaToJS(jsApi, scope)
            org.mozilla.javascript.ScriptableObject.putProperty(scope, "api", api)
            org.mozilla.javascript.ScriptableObject.putProperty(scope, "input", input)
            jsApi.clearLog()

            val r = rhino.evaluateString(scope, "'use strict';\n" + code, "user_script", 1, null)

            val out = when {
                r != null && r !== org.mozilla.javascript.Undefined.instance ->
                    r.toString()
                else -> {
                    val last = jsApi.lastLog()
                    if (!last.isNullOrBlank()) last else "执行完成，无输出"
                }
            }
            return "ok:" + out
        } catch (e: Exception) {

            if (Thread.currentThread().isInterrupted) return "timeout"
            val msg = e.message ?: "未知错误"

            val name = Regex("""(?:ReferenceError:\s*)?["']?([A-Za-z_$][\w$]*)["']?\s+is not defined""")
                .find(msg)?.groupValues?.get(1)
            return if (name != null) {
                "err:未找到 $name 对象，请使用 api.log / api.shell / api.httpGet / api.toast / api.sleep（或先声明变量）"
            } else "err:$msg"
        } finally {
            try { Context.exit() } catch (_: Exception) {}
        }
    }

    class JsApi(private val ctx: ToolContext) : JsApiHost {

        private val logBuf = java.util.concurrent.CopyOnWriteArrayList<String>()

        internal fun clearLog() { logBuf.clear() }
        internal fun lastLog(): String? = logBuf.lastOrNull()

        override fun log(msg: String) {
            android.util.Log.d("JsPlugin", msg)
            logBuf.add(msg)
            while (logBuf.size > 200) logBuf.removeAt(0)
        }

        override fun shell(cmd: String): String {

            try {
                if (com.autopilot.app.core.ShizukuManager.isReady()) {
                    val r = com.autopilot.app.core.ShizukuManager.exec(cmd, 10L)
                    return if (r.ok) r.out.take(8000) else "error: ${r.err.ifBlank { "执行失败" }}"
                }
            } catch (_: Exception) {}

            return try {
                val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
                try {
                    val out = StringBuilder()
                    val reader = proc.inputStream.bufferedReader()
                    val errReader = proc.errorStream.bufferedReader()
                    val t = Thread {
                        try { reader.readLines().forEach { out.append(it).append('\n') } } catch (_: Exception) {}
                    }
                    val t2 = Thread {
                        try { errReader.readLines().forEach { out.append(it).append('\n') } } catch (_: Exception) {}
                    }
                    t.start(); t2.start()
                    if (!proc.waitFor(10, TimeUnit.SECONDS)) {
                        proc.destroy()
                        "error: 命令执行超时（10 秒），已终止"
                    } else {
                        t.join(1000); t2.join(1000)
                        out.toString().take(8000)
                    }
                } finally {
                    try { proc.destroy() } catch (_: Exception) {}
                }
            } catch (e: Exception) { "error: ${e.message}" }
        }

        override fun httpGet(url: String): String = try {
            val client = okhttp3.OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
            val req = okhttp3.Request.Builder().url(url).build()
            client.newCall(req).execute().use { it.body?.string()?.take(8000) ?: "" }
        } catch (e: Exception) { "error: ${e.message}" }

        override fun sleep(ms: Double) { try { Thread.sleep(ms.toLong().coerceIn(0, 5000)) } catch (_: Exception) {} }
        override fun toast(msg: String) {
            android.os.Handler(ctx.app.mainLooper).post {
                android.widget.Toast.makeText(ctx.app, msg, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}
