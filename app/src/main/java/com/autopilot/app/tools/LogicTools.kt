package com.autopilot.app.tools

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.autopilot.app.MainActivity
import com.autopilot.app.R
import com.autopilot.app.core.AutomationService
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.delay
import org.json.JSONObject

object LogicTools {
    fun registerAll() {
        ToolRegistry.register(object : Tool {
            override val id = "logic.setvar"
            override val name = "变量赋值"
            override val category = "逻辑控制"
            override val desc = "将值赋给变量（值中可引用其他变量）"
            override val params = listOf(
                ToolParam("name", "变量名", ParamType.TEXT, "不含 $ 符号", true),
                ToolParam("value", "值", ParamType.TEXTAREA, "支持变量引用", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val name = ctx.substitute(p.optStr("name")).trim()
                if (name.isEmpty()) return ToolResult.fail("变量名为空")
                val value = ctx.substitute(p.optStr("value"))
                ctx.setVar(name, value)
                return ToolResult.ok("$name = $value", mapOf(name to value))
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "logic.varop"
            override val name = "变量运算"
            override val category = "逻辑控制"
            override val desc = "对两个操作数做运算（+ - * / % 或字符串拼接）"
            override val params = listOf(
                ToolParam("name", "结果变量", ParamType.TEXT, "", true),
                ToolParam("a", "操作数 A", ParamType.TEXT, "数字或变量", true),
                ToolParam("op", "运算符", ParamType.SELECT, "+ - * / % concat", options = listOf("+", "-", "*", "/", "%", "concat")),
                ToolParam("b", "操作数 B", ParamType.TEXT, "数字或变量", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = try {
                val a = ctx.substitute(p.optStr("a")); val b = ctx.substitute(p.optStr("b"))
                val name = ctx.substitute(p.optStr("name")).trim()
                val op = p.optStr("op", "+")
                val out = when (op) {
                    "concat" -> a + b
                    else -> {
                        val an = a.toDoubleOrNull() ?: throw RuntimeException("操作数 A 不是数字")
                        val bn = b.toDoubleOrNull() ?: throw RuntimeException("操作数 B 不是数字")
                        when (op) {
                            "+" -> an + bn; "-" -> an - bn; "*" -> an * bn
                            "/" -> if (bn == 0.0) throw RuntimeException("除零") else an / bn
                            "%" -> an % bn
                            else -> throw RuntimeException("未知运算符")
                        }.toString()
                    }
                }
                if (name.isNotEmpty()) ctx.setVar(name, out)
                ToolResult.ok(out, if (name.isNotEmpty()) mapOf(name to out) else emptyMap())
            } catch (e: Exception) { ToolResult.fail(e.message ?: "运算失败") }
        })

        ToolRegistry.register(object : Tool {
            override val id = "logic.wait"
            override val name = "等待指定时长"
            override val category = "逻辑控制"
            override val desc = "等待指定时间"
            override val params = listOf(
                ToolParam("value", "时长", ParamType.NUMBER, "数值", true),
                ToolParam("unit", "单位", ParamType.SELECT, "ms / s / min", options = listOf("ms", "s", "min"))
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val v = ctx.substitute(p.optStr("value")).trim().toDoubleOrNull() ?: return ToolResult.fail("时长无效")
                val unit = p.optStr("unit", "s")
                val ms = (v * when (unit) { "ms" -> 1.0; "min" -> 60000.0; else -> 1000.0 }).toLong()
                delay(ms)
                return ToolResult.ok("已等待 ${v}${unit}")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "logic.wait_text"
            override val name = "等待屏幕文本"
            override val category = "逻辑控制"
            override val desc = "等待屏幕上出现指定文本（需无障碍）"
            override val params = listOf(
                ToolParam("text", "目标文本", ParamType.TEXT, "", true),
                ToolParam("timeout", "超时(秒)", ParamType.NUMBER, "默认 30")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val text = ctx.substitute(p.optStr("text"))
                val timeout = ctx.substitute(p.optStr("timeout")).toLongOrNull() ?: 30L
                if (!AutomationService.isRunning()) return ToolResult.fail("无障碍服务未开启")
                val t0 = System.currentTimeMillis()
                while (System.currentTimeMillis() - t0 < timeout * 1000) {
                    val screen = AutomationService.getScreenText()
                    if (screen.contains(text, true)) return ToolResult.ok("已出现文本: $text")
                    delay(800)
                }
                return ToolResult.fail("等待超时，未出现文本: $text")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "logic.log"
            override val name = "日志输出"
            override val category = "逻辑控制"
            override val desc = "在任务日志中输出一条信息"
            override val params = listOf(ToolParam("message", "内容", ParamType.TEXTAREA, "支持变量", true))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val msg = ctx.substitute(p.optStr("message"))
                ctx.log("[LOG] $msg")
                return ToolResult.ok(msg)
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "logic.notify"
            override val name = "发送通知"
            override val category = "逻辑控制"
            override val desc = "发送一条自定义通知到通知栏"
            override val params = listOf(
                ToolParam("title", "标题", ParamType.TEXT, "", true),
                ToolParam("content", "内容", ParamType.TEXTAREA, "支持变量", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val title = ctx.substitute(p.optStr("title"))
                val content = ctx.substitute(p.optStr("content"))
                val nm = ctx.app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val ch = NotificationChannel("autopilot_notify", "自动化通知", NotificationManager.IMPORTANCE_HIGH)
                nm.createNotificationChannel(ch)
                val pi = PendingIntent.getActivity(
                    ctx.app, 0, Intent(ctx.app, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val n = NotificationCompat.Builder(ctx.app, "autopilot_notify")
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(title).setContentText(content)
                    .setContentIntent(pi).setAutoCancel(true)
                    .build()
                nm.notify((System.currentTimeMillis() % 100000).toInt(), n)
                return ToolResult.ok("已发送通知")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "logic.throw"
            override val name = "主动抛出异常"
            override val category = "逻辑控制"
            override val desc = "主动抛错并终止任务"
            override val params = listOf(ToolParam("message", "错误信息", ParamType.TEXT, "", true))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult =
                ToolResult.fail(ctx.substitute(p.optStr("message")).ifEmpty { "用户主动终止" })
        })

    }
}
