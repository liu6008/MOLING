package com.autopilot.app

import android.app.Application
import android.content.Context
import android.os.Environment
import com.autopilot.app.data.PromptTemplate
import com.autopilot.app.data.Store
import com.autopilot.app.data.TaskDef
import com.autopilot.app.data.TaskStep
import com.autopilot.app.tools.ToolRegistry
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class App : Application() {
    companion object {
        lateinit var instance: App
            private set

        var lastCrash: String? = null
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this

        if (!com.autopilot.app.util.SignatureGuard.isTrusted(this)) {
            installSignatureBlock()
            return
        }

        try { com.autopilot.app.core.AppLogger.init(this) } catch (_: Exception) {}
        com.autopilot.app.core.AppLogger.log("App", "===== 应用进程启动 (pid=${android.os.Process.myPid()}) =====")

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val log = "===== Crash ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())} =====\n" +
                        "Thread: ${thread.name}\n" +
                        "Message: ${throwable.message}\n" +
                        sw.toString() + "\n\n"
                lastCrash = log

                try { com.autopilot.app.core.AppLogger.log("FATAL", "进程崩溃 thread=${thread.name}\n$sw") } catch (_: Exception) {}

                try {
                    val dir = getExternalFilesDir(null) ?: filesDir
                    val f = File(dir, "crash.log")
                    f.appendText(log)
                } catch (e: Exception) {
                    try { File(filesDir, "crash.log").appendText(log) } catch (_: Exception) {}
                }
            } catch (_: Exception) {}

            try {
                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(1)
            } catch (_: Exception) {
                System.exit(1)
            }
        }

        try { Store.init(this); com.autopilot.app.core.AppLogger.log("App","Store.init 完成") } catch (e: Exception) { logInitError("Store.init", e) }

        try {
            com.autopilot.app.core.UpdateManager.cleanupOldPackages(this)
            com.autopilot.app.core.AppLogger.log("App", "启动静默清理旧更新包完成")
        } catch (_: Exception) {}

        try {
            com.autopilot.app.ui.SearchApiStore.syncToSkill(this)
            com.autopilot.app.tts.TtsStore.syncToSkill(this)
            com.autopilot.app.core.AppLogger.log("App", "技能配置迁移检查完成")
        } catch (e: Exception) { logInitError("SkillSync", e) }

        try {
            com.autopilot.app.data.MemoryStore.restoreIfNeeded(this)?.let {
                com.autopilot.app.core.AppLogger.log("Memory", it)
            }
            com.autopilot.app.data.MemoryStore.backupNow(this)
        } catch (e: Exception) { logInitError("Memory.backup", e) }

        try {
            com.autopilot.app.core.ScheduleManager.list(this).filter { it.enabled }
                .forEach { com.autopilot.app.core.ScheduleManager.arrange(this, it) }
        } catch (e: Exception) { logInitError("Schedule.reschedule", e) }
        try { ToolRegistry.init(); com.autopilot.app.core.AppLogger.log("App","ToolRegistry.init 完成") } catch (e: Exception) { logInitError("ToolRegistry.init", e) }

        try {
            com.autopilot.app.tools.ToolRegistry.init()
            com.autopilot.app.tools.ToolRegistry.verify()
        } catch (e: Exception) { logInitError("ToolRegistry.verify", e) }

        try { com.autopilot.app.plugins.PluginManager.ensureLoadedAsync(this) } catch (e: Exception) { logInitError("Plugin.load", e) }

        try { com.autopilot.app.plugins.PluginGate.register(this) } catch (e: Exception) { logInitError("PluginGate", e) }
        try { seedPrompts() } catch (e: Exception) { logInitError("seedPrompts", e) }
        try { seedSampleTask() } catch (e: Exception) { logInitError("seedSampleTask", e) }
    }

    private fun installSignatureBlock() {
        try {
            registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {
                    if (activity !is SignatureMismatchActivity) {
                        try { activity.finish() } catch (_: Throwable) {}
                    }
                }
                override fun onActivityStarted(activity: android.app.Activity) {}
                override fun onActivityResumed(activity: android.app.Activity) {}
                override fun onActivityPaused(activity: android.app.Activity) {}
                override fun onActivityStopped(activity: android.app.Activity) {}
                override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
                override fun onActivityDestroyed(activity: android.app.Activity) {}
            })
        } catch (_: Throwable) {}

        try {
            startActivity(android.content.Intent(this, SignatureMismatchActivity::class.java).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (_: Throwable) {}

        android.os.Handler(mainLooper).postDelayed({
            if (!SignatureMismatchActivity.shown) {
                try { android.os.Process.killProcess(android.os.Process.myPid()) } catch (_: Throwable) {}
                System.exit(1)
            }
        }, 5000)
    }

    private fun logInitError(step: String, e: Exception) {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val log = "===== InitError $step ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())} =====\n" +
                "Message: ${e.message}\n" + sw.toString() + "\n\n"
        lastCrash = (lastCrash ?: "") + log
        try {
            val dir = getExternalFilesDir(null) ?: filesDir
            File(dir, "crash.log").appendText(log)
        } catch (_: Exception) {}
    }

    private fun seedPrompts() {
        if (Store.getPrompts().isNotEmpty()) return

        if (Store.isCorrupted("prompts")) return
        val builtins = listOf(
            PromptTemplate(Store.newId(), "翻译助手", "语言", "请将下面的文本翻译成中文，保持原意与语气，只输出译文：\n{{text}}", "翻译助手", true),
            PromptTemplate(Store.newId(), "英文翻译", "语言", "请将下面的中文翻译成地道英文，只输出译文：\n{{text}}", "中译英", true),
            PromptTemplate(Store.newId(), "代码解释器", "编程", "请用中文通俗解释下面代码的功能、逻辑和关键点，并指出潜在问题：\n{{text}}", "解释代码", true),
            PromptTemplate(Store.newId(), "文案润色", "写作", "请润色下面这段文案，使其更流畅、专业、有感染力，保持原意，不要加多余内容：\n{{text}}", "润色文案", true),
            PromptTemplate(Store.newId(), "摘要助手", "信息", "请对下面内容生成简洁中文摘要，保留关键信息，3-5句话：\n{{text}}", "生成摘要", true),
            PromptTemplate(Store.newId(), "周报生成", "写作", "根据下面的工作要点，生成一份结构清晰、条理分明的工作周报，包含本周完成、问题与下周计划：\n{{text}}", "工作周报", true)
        )
        Store.savePrompts(builtins)
    }

    private fun seedSampleTask() {
        if (Store.getTasks().isNotEmpty()) return
        if (Store.isCorrupted("tasks")) return
        val t = TaskDef(
            id = Store.newId(), name = "示例·查看设备信息", group = "示例",
            description = "演示：获取系统信息 → 通知展示结果"
        )
        val step1 = TaskStep(Store.newId(), "info.sysinfo", "获取设备信息", JSONObject())
        val step2 = TaskStep(Store.newId(), "logic.setvar", "保存到变量", JSONObject().apply {
            put("name", "device")
            put("value", "${'$'}{last_output}")
        })
        val step3 = TaskStep(Store.newId(), "logic.notify", "通知显示", JSONObject().apply {
            put("title", "设备信息")
            put("content", "${'$'}{device}")
        })
        t.steps.addAll(listOf(step1, step2, step3))
        Store.saveTasks(listOf(t))
    }
}
