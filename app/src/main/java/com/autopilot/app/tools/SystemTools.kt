package com.autopilot.app.tools

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import android.view.KeyEvent
import com.autopilot.app.ai.LlmClient
import com.autopilot.app.core.AutomationService
import com.autopilot.app.core.ShizukuManager
import com.autopilot.app.core.ShellGuard
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

object SystemTools {

    fun registerAll() {
        registerNativeBasics()
        ToolRegistry.register(object : Tool {
            override val id = "sys.click"
            override val name = "模拟点击"
            override val category = "系统操作"
            override val desc = "点击指定坐标或屏幕文本，自动选择无障碍/Shizuku 通道"
            override val params = listOf(
                ToolParam("mode", "定位方式", ParamType.SELECT, "coords=坐标 / text=文本", options = listOf("coords", "text")),
                ToolParam("x", "X 坐标", ParamType.NUMBER, "coords 模式下"),
                ToolParam("y", "Y 坐标", ParamType.NUMBER, "coords 模式下"),
                ToolParam("text", "屏幕文本", ParamType.TEXT, "text 模式下，点击包含该文本的元素")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val mode = p.optStr("mode", "coords")
                if (mode == "text") {
                    if (!AutomationService.isRunning()) return ToolResult.fail("文本点击需要无障碍服务")
                    val ok = AutomationService.clickByText(ctx.substitute(p.optStr("text")))
                    return if (ok) ToolResult.ok("点击成功（无障碍）") else ToolResult.fail("点击失败（目标未找到）")
                }
                val x = ctx.substitute(p.optStr("x")).trim().toIntOrNull() ?: return ToolResult.fail("X 坐标无效")
                val y = ctx.substitute(p.optStr("y")).trim().toIntOrNull() ?: return ToolResult.fail("Y 坐标无效")
                if (AutomationService.isRunning() && AutomationService.clickXY(x, y)) {
                    return ToolResult.ok("点击成功（无障碍）")
                }
                if (ShizukuManager.isReady()) {
                    val r = ShizukuManager.exec("input tap $x $y")
                    return if (r.ok) {
                        ToolResult.ok("点击成功（Shizuku）")
                    } else ToolResult.fail("点击失败: ${r.err}")
                }
                return ToolResult.fail("点击失败：无障碍和 Shizuku 均不可用")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.longclick"
            override val name = "模拟长按"
            override val category = "系统操作"
            override val desc = "长按指定坐标"
            override val params = listOf(
                ToolParam("x", "X 坐标", ParamType.NUMBER, "", true),
                ToolParam("y", "Y 坐标", ParamType.NUMBER, "", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val x = ctx.substitute(p.optStr("x")).trim().toIntOrNull() ?: return ToolResult.fail("X 无效")
                val y = ctx.substitute(p.optStr("y")).trim().toIntOrNull() ?: return ToolResult.fail("Y 无效")
                if (AutomationService.isRunning() && AutomationService.longClickXY(x, y)) {
                    return ToolResult.ok("长按成功（无障碍）")
                }
                if (ShizukuManager.isReady()) {

                    val r = ShizukuManager.exec("input swipe $x $y $x $y 1000")
                    return if (r.ok) ToolResult.ok("长按成功（Shizuku）") else ToolResult.fail("长按失败: ${r.err}")
                }
                return ToolResult.fail("长按失败：无障碍和 Shizuku 均不可用")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.swipe"
            override val name = "模拟滑动"
            override val category = "系统操作"
            override val desc = "从起点滑动到终点"
            override val params = listOf(
                ToolParam("x1", "起点 X", ParamType.NUMBER, "", true),
                ToolParam("y1", "起点 Y", ParamType.NUMBER, "", true),
                ToolParam("x2", "终点 X", ParamType.NUMBER, "", true),
                ToolParam("y2", "终点 Y", ParamType.NUMBER, "", true),
                ToolParam("duration", "时长(ms)", ParamType.NUMBER, "默认 300")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val g = { k: String -> ctx.substitute(p.optStr(k)).trim().toIntOrNull() }
                val x1 = g("x1") ?: return ToolResult.fail("x1 无效"); val y1 = g("y1") ?: return ToolResult.fail("y1 无效")
                val x2 = g("x2") ?: return ToolResult.fail("x2 无效"); val y2 = g("y2") ?: return ToolResult.fail("y2 无效")
                val d = p.optStr("duration").trim().toLongOrNull() ?: 300L
                if (AutomationService.isRunning() && AutomationService.swipe(x1, y1, x2, y2, d)) {
                    return ToolResult.ok("滑动成功（无障碍）")
                }
                if (ShizukuManager.isReady()) {
                    val r = ShizukuManager.exec("input swipe $x1 $y1 $x2 $y2 $d")
                    return if (r.ok) ToolResult.ok("滑动成功（Shizuku）") else ToolResult.fail("滑动失败: ${r.err}")
                }
                return ToolResult.fail("滑动失败：无障碍和 Shizuku 均不可用")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.key"
            override val name = "模拟按键"
            override val category = "系统操作"
            override val desc = "模拟返回/Home/最近任务/音量等系统按键"
            override val params = listOf(
                ToolParam("key", "按键", ParamType.SELECT, "back=返回 / home=桌面 / recent=最近任务 / volume_up=音量+ / volume_down=音量- / enter=回车 / power=电源",
                    options = listOf("back", "home", "recent", "volume_up", "volume_down", "enter", "power"))
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val keyName = p.optStr("key", "back")
                val code = when (keyName) {
                    "home" -> KeyEvent.KEYCODE_HOME
                    "recent" -> KeyEvent.KEYCODE_APP_SWITCH
                    "volume_up" -> KeyEvent.KEYCODE_VOLUME_UP
                    "volume_down" -> KeyEvent.KEYCODE_VOLUME_DOWN
                    "enter" -> KeyEvent.KEYCODE_ENTER
                    "power" -> KeyEvent.KEYCODE_POWER
                    else -> KeyEvent.KEYCODE_BACK
                }
                if (AutomationService.isRunning() && AutomationService.key(code)) {
                    return ToolResult.ok("按键成功（无障碍）")
                }
                if (ShizukuManager.isReady()) {
                    val r = ShizukuManager.exec("input keyevent $code")
                    return if (r.ok) ToolResult.ok("按键成功（Shizuku）") else ToolResult.fail("按键失败: ${r.err}")
                }
                return ToolResult.fail("按键失败：无障碍和 Shizuku 均不可用")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.input"
            override val name = "输入文本"
            override val category = "系统操作"
            override val desc = "向当前焦点输入框输入文本"
            override val params = listOf(
                ToolParam("text", "要输入的文本", ParamType.TEXTAREA, "支持变量", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val text = ctx.substitute(p.optStr("text"))
                if (text.isBlank()) return ToolResult.fail("文本为空")
                if (AutomationService.isRunning() && AutomationService.input(text)) return ToolResult.ok("输入成功")

                val r = ctx.shell("input text ${shellEscape(text)}")
                return if (r.ok) ToolResult.ok("输入成功(Shell)") else ToolResult.fail("输入失败")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.open_app"
            override val name = "打开应用"
            override val category = "系统操作"
            override val desc = "通过包名或应用名启动应用"
            override val params = listOf(
                ToolParam("pkg", "包名或应用名", ParamType.TEXT, "如 com.tencent.mm 或 微信", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val target = ctx.substitute(p.optStr("pkg"))
                val pm = ctx.app.packageManager
                val pkg = run {
                    val byName = try { pm.getLaunchIntentForPackage(target) } catch (e: Exception) { null }
                    if (byName != null) target else {

                        pm.getInstalledApplications(0).firstOrNull {
                            pm.getApplicationLabel(it).toString() == target
                        }?.packageName
                    }
                } ?: return ToolResult.fail("未找到应用: $target")
                val intent = pm.getLaunchIntentForPackage(pkg) ?: return ToolResult.fail("无启动入口: $pkg")
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return try { ctx.app.startActivity(intent); ToolResult.ok("已启动 $pkg") }
                catch (e: Exception) { ToolResult.fail("启动失败: ${e.message}") }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.close_app"
            override val name = "关闭应用"
            override val category = "系统操作"
            override val desc = "强制停止指定应用（需 Shizuku）"
            override val params = listOf(ToolParam("pkg", "包名", ParamType.TEXT, "", true))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {

                val pkg = ctx.substitute(p.optStr("pkg")).replace(Regex("[^a-zA-Z0-9._-]"), "")
                if (pkg.isEmpty()) return ToolResult.fail("包名不合法")
                val r = ctx.shell("am force-stop $pkg")
                return if (r.ok) ToolResult.ok("已强制停止") else ToolResult.fail(r.err.ifEmpty { "执行失败" })
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.shell"
            override val name = "Shell 命令"
            override val category = "系统操作"
            override val desc = "执行任意 shell 命令（需 Shizuku 授权）。超时由 timeout 参数控制（秒）：不传默认 300 秒，范围 10~3600；超时会强制终止命令并返回超时提示。耗时命令建议把输出重定向到文件后分页读取，避免大输出被截断"
            override val params = listOf(
                ToolParam("cmd", "命令", ParamType.TEXTAREA, "如 settings put system screen_brightness 200", true),
                ToolParam("timeout", "超时(秒，可选)", ParamType.NUMBER, "默认 300 秒，范围 10~3600")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val cmd = ctx.substitute(p.optStr("cmd"))
                val t = ctx.substitute(p.optStr("timeout")).trim().toLongOrNull()
                    ?.coerceIn(10L, 3600L) ?: 300L
                val r = ctx.shell(cmd, t)
                if (r.ok) return ToolResult.ok(r.out.ifEmpty { "(无输出)" })
                return ToolResult.fail(r.err.ifEmpty { "执行失败" })
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.shell_app"
            override val name = "应用级终端"
            override val category = "系统操作"
            override val desc = "以普通应用身份（无需 Shizuku/root）执行 shell 命令，工作目录为应用私有 files 目录。适合访问应用自己的目录、执行不要求高权限的命令；高权限系统命令仍用 sys.shell。危险命令默认拦截并写入本地审计日志。超时 timeout（秒）默认 300，范围 10~3600，超时会强制结束进程。"
            override val params = listOf(
                ToolParam("cmd", "命令", ParamType.TEXTAREA, "如 ls -l; cat files/config.json", true),
                ToolParam("timeout", "超时(秒，可选)", ParamType.NUMBER, "默认 300 秒，范围 10~3600")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                val cmd = ctx.substitute(p.optStr("cmd")).trim()
                if (cmd.isBlank()) return@withContext ToolResult.fail("命令为空")
                ShellGuard.check(ctx.app, "sys.shell_app", cmd)?.let { return@withContext ToolResult.fail(it) }
                val timeout = ctx.substitute(p.optStr("timeout")).trim().toLongOrNull()
                    ?.coerceIn(10L, 3600L) ?: 300L
                try {
                    val pb = ProcessBuilder("/system/bin/sh", "-c", cmd)
                    pb.directory(ctx.app.filesDir)
                    pb.redirectErrorStream(true)
                    val env = pb.environment()
                    env["HOME"] = ctx.app.filesDir.absolutePath
                    env["TMPDIR"] = ctx.app.cacheDir.absolutePath
                    env["PREFIX"] = ctx.app.filesDir.absolutePath
                    val proc = pb.start()
                    val out = StringBuilder()
                    val reader = Thread {
                        try {
                            proc.inputStream.bufferedReader().use { br ->
                                br.forEachLine { line ->
                                    if (out.length < 30000) out.append(line).append('\n')
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    reader.isDaemon = true
                    reader.start()
                    val finished = proc.waitFor(timeout, TimeUnit.SECONDS)
                    if (!finished) {
                        try { proc.destroyForcibly() } catch (_: Exception) {}
                        return@withContext ToolResult.fail("命令超时（${timeout}s），已强制结束进程")
                    }
                    reader.join(3000)
                    val text = out.toString().trimEnd()
                    val code = proc.exitValue()
                    if (code == 0) ToolResult.ok(text.ifEmpty { "(无输出)" })
                    else ToolResult.fail("退出码 $code：${text.ifEmpty { "(无输出)" }}")
                } catch (e: Exception) {
                    ToolResult.fail("普通终端执行失败: ${e.message}")
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.volume"
            override val name = "调节音量"
            override val category = "系统操作"
            override val desc = "设置媒体音量（0-100）"
            override val params = listOf(ToolParam("value", "音量 0-100", ParamType.NUMBER, "", true))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val v = ctx.substitute(p.optStr("value")).trim().toIntOrNull() ?: return ToolResult.fail("音量无效")
                val am = ctx.app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (v * max / 100).coerceIn(0, max), 0)
                return ToolResult.ok("音量已设为 $v%")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.brightness"
            override val name = "屏幕亮度"
            override val category = "系统操作"
            override val desc = "设置屏幕亮度（0-255，需 Shizuku）"
            override val params = listOf(ToolParam("value", "亮度 0-255", ParamType.NUMBER, "", true))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val v = ctx.substitute(p.optStr("value")).trim().toIntOrNull() ?: return ToolResult.fail("亮度无效")
                val r = ctx.shell("settings put system screen_brightness $v")
                return if (r.ok) ToolResult.ok("亮度已设置") else ToolResult.fail(r.err.ifEmpty { "需 Shizuku" })
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.screenshot"
            override val name = "屏幕截图"
            override val category = "系统操作"
            override val desc = "截取当前屏幕并保存，返回文件路径（Shizuku 或无障碍均可）"
            override val params = listOf(ToolParam("dir", "保存目录（可选）", ParamType.TEXT, "默认应用私有目录"))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val dir = File(ctx.substitute(p.optStr("dir")).ifEmpty { ctx.app.getExternalFilesDir(null)?.absolutePath ?: "/sdcard" })
                val path = ctx.takeScreenshot(dir)
                if (path != null) {
                    return ToolResult.ok(path, mapOf("screenshot_path" to path))
                }
                return ToolResult.fail("截图失败（请开启 Shizuku 或无障碍服务）")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.get_front"
            override val name = "获取前台应用"
            override val category = "系统操作"
            override val desc = "获取当前前台应用包名（需 Shizuku）"
            override val params: List<ToolParam> = emptyList()
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val r = ctx.shell("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' | head -1")
                return if (r.ok) ToolResult.ok(r.out.ifEmpty { "未知" }) else ToolResult.fail(r.err.ifEmpty { "需 Shizuku" })
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "image.describe"
            override val name = "图像描述"
            override val category = "图像视觉"
            override val desc = "截图并让视觉模型描述画面内容"
            override val params = listOf(
                ToolParam("prompt", "描述要求", ParamType.TEXTAREA, "例如：详细描述画面中的文字和元素"),
                ToolParam("use_screen", "截取当前屏幕", ParamType.BOOLEAN, "false 时使用下面指定的图片路径")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val useScreen = p.optString("use_screen") != "false"
                val path = if (useScreen) {
                    val dir = ctx.app.cacheDir
                    ctx.takeScreenshot(dir) ?: return ToolResult.fail("截图失败")
                } else ctx.substitute(p.optStr("path"))
                val b64 = encodeFileToBase64(File(path)) ?: return ToolResult.fail("读取图片失败: $path")
                val cfg = ctx.getModel() ?: return ToolResult.fail("未配置模型")
                return try {
                    val prompt = p.optStr("prompt").ifEmpty { "请详细描述这张图片的内容，包括主要元素、文字、布局。" }
                    val out = LlmClient.chatVision(cfg, prompt, b64, fileMime(path))
                    ToolResult.ok(out.trim(), mapOf("image_path" to path))
                } catch (e: Exception) { ToolResult.fail(e.message ?: "视觉调用失败") }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "image.ocr"
            override val name = "OCR 文字识别"
            override val category = "图像视觉"
            override val desc = "通过视觉模型识别截图中的文字"
            override val params = listOf(ToolParam("use_screen", "截取当前屏幕", ParamType.BOOLEAN, "false 时使用 path 指定图片"))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val useScreen = p.optString("use_screen") != "false"
                val path = if (useScreen) {
                    val dir = ctx.app.cacheDir
                    ctx.takeScreenshot(dir) ?: return ToolResult.fail("截图失败")
                } else ctx.substitute(p.optStr("path"))
                val b64 = encodeFileToBase64(File(path)) ?: return ToolResult.fail("读取图片失败")
                val cfg = ctx.getModel() ?: return ToolResult.fail("未配置模型")
                return try {
                    val out = LlmClient.chatVision(cfg, "请识别这张图片中的所有文字，按原顺序输出，不要添加任何说明。", b64, fileMime(path))
                    ToolResult.ok(out.trim(), mapOf("image_path" to path))
                } catch (e: Exception) { ToolResult.fail(e.message ?: "OCR 调用失败") }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.tts"
            override val name = "语音播报"
            override val category = "系统操作"
            override val desc = "使用系统语音引擎朗读文本（中文）"
            override val params = listOf(
                ToolParam("text", "要朗读的文本", ParamType.TEXT, "", true),
                ToolParam("rate", "语速 0.5慢~2.0快", ParamType.NUMBER, "默认 1.0")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val text = ctx.substitute(p.optStr("text"))
                if (text.isBlank()) return ToolResult.fail("朗读文本为空")
                val rate = p.optStr("rate").toFloatOrNull()?.coerceIn(0.3f, 2.5f) ?: 1.0f
                return withContext(Dispatchers.IO) {
                    var tts: android.speech.tts.TextToSpeech? = null
                    val initLatch = java.util.concurrent.CountDownLatch(1)
                    val doneLatch = java.util.concurrent.CountDownLatch(1)
                    var initOk = false
                    val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                    try {

                        val createLatch = java.util.concurrent.CountDownLatch(1)
                        mainHandler.post {
                            tts = android.speech.tts.TextToSpeech(ctx.app) { status ->
                                initOk = status == android.speech.tts.TextToSpeech.SUCCESS
                                initLatch.countDown()
                            }
                            createLatch.countDown()
                        }
                        createLatch.await(2, java.util.concurrent.TimeUnit.SECONDS)

                        if (!initLatch.await(3, java.util.concurrent.TimeUnit.SECONDS) || !initOk) {
                            return@withContext ToolResult.fail("语音引擎初始化失败，设备可能未安装 TTS 引擎")
                        }
                        val engine: android.speech.tts.TextToSpeech = tts
                            ?: return@withContext ToolResult.fail("语音引擎未就绪")
                        engine.setSpeechRate(rate)
                        engine.setLanguage(java.util.Locale.CHINESE)
                        engine.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {}
                            override fun onDone(utteranceId: String?) { doneLatch.countDown() }
                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) { doneLatch.countDown() }
                            override fun onError(utteranceId: String?, errorCode: Int) { doneLatch.countDown() }
                        })

                        val speakLatch = java.util.concurrent.CountDownLatch(1)
                        var speakResult = -1
                        mainHandler.post {
                            speakResult = engine.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "tts_${System.currentTimeMillis()}")
                            speakLatch.countDown()
                        }
                        speakLatch.await(2, java.util.concurrent.TimeUnit.SECONDS)
                        if (speakResult != android.speech.tts.TextToSpeech.SUCCESS) {
                            return@withContext ToolResult.fail("语音播放启动失败（错误码 $speakResult）")
                        }

                        val maxWaitSec = (text.length * 0.25).toLong().coerceIn(5, 60)
                        doneLatch.await(maxWaitSec, java.util.concurrent.TimeUnit.SECONDS)
                        ToolResult.ok("已朗读 ${text.length} 字")
                    } catch (e: Exception) {
                        ToolResult.fail("TTS 失败: ${e.message}")
                    } finally {
                        mainHandler.post { try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {} }
                    }
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.vision_click"
            override val name = "视觉点击"
            override val category = "系统操作"
            override val desc = "AI 看屏幕识别目标文字/按钮位置并点击，无需坐标"
            override val params = listOf(
                ToolParam("target", "要点击的目标描述", ParamType.TEXT, "如：确定按钮、搜索框", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val target = ctx.substitute(p.optStr("target"))
                val dir = ctx.app.cacheDir
                val path = ctx.takeScreenshot(dir) ?: return ToolResult.fail("截图失败")
                val b64 = encodeFileToBase64(File(path)) ?: return ToolResult.fail("读取图片失败")
                val cfg = ctx.getModel() ?: return ToolResult.fail("未配置模型")
                return try {
                    val prompt = "这是一张手机屏幕截图。请找到「$target」在屏幕中的中心位置。" +
                        "只回复一个 JSON，不要其他文字：{\"x\": 中心横坐标占屏幕宽度的百分比, \"y\": 中心纵坐标占屏幕高度的百分比, \"found\": 是否找到}" +
                        "x 和 y 都是 0 到 100 的数字。找不到时 found=false。"
                    val out = LlmClient.chatVision(cfg, prompt, b64, fileMime(path))
                    val json = Regex("\\{.*\\}", RegexOption.DOT_MATCHES_ALL).find(out)?.value?.let { JSONObject(it) }
                    if (json == null || json.optBoolean("found", true) == false) {
                        ToolResult.fail("未找到目标: $target")
                    } else {
                        val xPercent = json.optDouble("x", 50.0).coerceIn(2.0, 98.0)
                        val yPercent = json.optDouble("y", 50.0).coerceIn(2.0, 98.0)
                        val dm = ctx.app.resources.displayMetrics
                        val x = (dm.widthPixels * xPercent / 100).toInt()
                        val y = (dm.heightPixels * yPercent / 100).toInt()

                        if (AutomationService.isRunning() && AutomationService.clickXY(x, y)) {
                            ToolResult.ok("已点击「$target」位置 ($x, $y)（无障碍）")
                        } else if (ShizukuManager.isReady()) {
                            val r = ShizukuManager.exec("input tap $x $y")
                            if (r.ok) {
                                ToolResult.ok("已点击「$target」位置 ($x, $y)（Shizuku）")
                            }
                            else ToolResult.fail("点击失败: ${r.err}")
                        } else {
                            ToolResult.fail("点击失败：无障碍和 Shizuku 均不可用")
                        }
                    }
                } catch (e: Exception) {
                    ToolResult.fail("视觉点击失败（当前模型可能不支持图片识别）: ${e.message}")
                }
            }
        })
    }

    private fun shellEscape(s: String): String =
        s.replace("\\", "\\\\").replace(" ", "%s").replace("\"", "\\\"").replace("'", "\\'")

    private fun fileMime(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        else -> "image/png"
    }

    private fun encodeFileToBase64(f: File): String? = try {
        if (!f.exists()) null else android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)
    } catch (e: Exception) { null }

    private fun registerNativeBasics() {
        ToolRegistry.register(object : Tool {
            override val id = "sys.toast"
            override val name = "显示轻提示"
            override val category = "系统操作"
            override val desc = "用 Android 原生 API 弹出 Toast 提示（消息/通知式提醒）"
            override val params = listOf(ToolParam("msg", "提示内容", ParamType.TEXT, "", true))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val msg = ctx.substitute(p.optStr("msg"))
                if (msg.isBlank()) return ToolResult.fail("提示内容为空")
                android.os.Handler(ctx.app.mainLooper).post {
                    try { android.widget.Toast.makeText(ctx.app, msg, android.widget.Toast.LENGTH_LONG).show() }
                    catch (_: Exception) {}
                }
                return ToolResult.ok("已弹出提示：$msg")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "sys.vibrate"
            override val name = "设备震动"
            override val category = "系统操作"
            override val desc = "用 Android 原生 API 触发震动（时长毫秒，默认 300）"
            override val params = listOf(ToolParam("ms", "震动时长(毫秒)", ParamType.NUMBER, "300", false))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val ms = p.optLong("ms", 300).coerceIn(50, 5000)
                return try {
                    val vib = ctx.app.getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
                    vib.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                    ToolResult.ok("已震动 ${ms}ms")
                } catch (e: Exception) { ToolResult.fail("震动失败: ${e.message}") }
            }
        })
    }
}
