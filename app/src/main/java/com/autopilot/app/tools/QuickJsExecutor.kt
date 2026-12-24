package com.autopilot.app.tools

import app.cash.quickjs.QuickJs
import java.util.concurrent.Executors
import java.util.concurrent.Future

object QuickJsExecutor {

    private val qjsPool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "qjs-exec").apply { isDaemon = true }
    }

    fun execute(code: String, input: String?, ctx: ToolContext): Future<String?> =
        qjsPool.submit<String?> {
            var qjs: QuickJs? = null
            try {
                qjs = QuickJs.create()
                val api = JsTools.JsApi(ctx)

                qjs.set("api", JsApiHost::class.java, api)
                api.clearLog()

                var jsCode = code
                if (input != null) {

                    jsCode = "const input = " + org.json.JSONObject.quote(input) + ";\n" + code
                }
                val r = qjs.evaluate("'use strict';\n" + jsCode, "user_script")

                val out = when {
                    r != null -> r.toString()
                    else -> {
                        val last = api.lastLog()
                        if (!last.isNullOrBlank()) last else "执行完成，无输出"
                    }
                }
                "ok:" + out
            } catch (e: Exception) {
                if (Thread.currentThread().isInterrupted) "timeout"
                else {
                    val msg = e.message ?: "未知错误"

                    val name = Regex("""(?:ReferenceError:\s*)?["']?([A-Za-z_$][\w$]*)["']?\s+is not defined""")
                        .find(msg)?.groupValues?.get(1)
                    if (name != null) {
                        "err:未找到 $name 对象，请使用 api.log / api.shell / api.httpGet / api.toast / api.sleep（或先声明变量）"
                    } else "err:$msg"
                }
            } finally {

                try { qjs?.close() } catch (_: Exception) {}
            }
        }
}
