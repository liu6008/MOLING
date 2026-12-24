package com.autopilot.app.plugins

import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.core.AppLogger
import com.autopilot.app.tools.ToolRegistry
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

object PluginGate {
    @Volatile private var topActivity: AppCompatActivity? = null
    private const val REVIEW_TIMEOUT_MS = 300_000L

    fun register(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: android.app.Activity) {
                if (a is AppCompatActivity) topActivity = a
            }
            override fun onActivityCreated(a: android.app.Activity, b: Bundle?) {}
            override fun onActivityStarted(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivityStopped(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {
                if (a === topActivity) topActivity = null
            }
        })
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun review(pluginName: String, pluginId: String, toolIds: List<String>, grants: List<String>): Boolean {
        val act = topActivity
        if (act == null || act.isFinishing) {
            AppLogger.log("Plugin", "自举审核：当前没有前台界面，无法弹窗，按拒绝处理")
            return false
        }
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                var done = false
                fun decide(v: Boolean) {
                    if (done) return
                    done = true
                    if (cont.isActive) cont.resume(v, null)
                }
                val handler = Handler(Looper.getMainLooper())
                val timeout = Runnable { decide(false) }
                handler.postDelayed(timeout, REVIEW_TIMEOUT_MS)

                val grantText = if (grants.isEmpty()) "无特殊权限（纯本地运行）"
                    else grants.joinToString("\n") { "• ${grantName(it)}：${grantDesc(it)}" }
                val toolText = if (toolIds.isEmpty()) "（脚本未声明工具）"
                    else toolIds.joinToString("、")

                val callScopeText = if (grants.contains(PluginStore.GRANT_CALL)) {
                    val builtins = ToolRegistry.all().filter { !ToolRegistry.isPluginTool(it.id) }
                    val risky = builtins.map { it.id }.filter { it in HIGH_RISK_TOOLS }
                    val riskyText = if (risky.isEmpty()) "" else "\n其中高危能力：${risky.joinToString("、")}"
                    "\n\n⚠ 该插件获批后可调用当前 ${builtins.size} 个内置工具（等同于你手动使用它们）$riskyText" +
                        "\n完整清单见「设置-实验室-工具启用管理」。"
                } else ""
                val msg = "MOLING 在本次对话中自己写了一个新插件，想要添加以下工具：\n\n" +
                    "工具：$toolText\n插件：$pluginName（$pluginId）\n\n申请能力：\n$grantText$callScopeText\n\n" +
                    "仅当你信任这个操作时点“允许”。拒绝不会影响其它功能；事后可在「设置-实验室-插件中心」查看源码或删除。"

                val dlg = MaterialAlertDialogBuilder(act)
                    .setTitle("MOLING 想要添加新工具")
                    .setMessage(msg)
                    .setPositiveButton("允许") { _, _ -> decide(true) }
                    .setNegativeButton("拒绝") { _, _ -> decide(false) }
                    .setOnCancelListener { decide(false) }
                    .create()
                cont.invokeOnCancellation {
                    handler.removeCallbacks(timeout)
                    runCatching { dlg.dismiss() }
                }
                runCatching { dlg.show() }.onFailure { decide(false) }
            }
        }
    }

    private val HIGH_RISK_TOOLS = setOf(
        "sys.shell", "sys.shell_app", "sys.write_plugin", "sys.reload_plugins",
        "sys.close_app", "sys.click", "sys.input", "sys.key", "sys.swipe",
        "sys.screenshot", "sys.get_front", "file.write", "file.delete",
        "file.move", "file.copy", "file.unzip"
    )

    private fun grantName(g: String): String = when (g) {        PluginStore.GRANT_HTTP -> "网络访问"
        PluginStore.GRANT_STORE -> "私有存储"
        PluginStore.GRANT_CALL -> "代你执行内置工具"
        else -> g
    }
    private fun grantDesc(g: String): String = when (g) {
        PluginStore.GRANT_HTTP -> "可访问它给出的 http/https 网址"
        PluginStore.GRANT_STORE -> "可在自己的私有空间存取数据，与其它插件隔离"
        PluginStore.GRANT_CALL -> "可调用本应用内置工具，等同按你的指令操作手机"
        else -> ""
    }
}
