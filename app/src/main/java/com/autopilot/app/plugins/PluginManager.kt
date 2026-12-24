package com.autopilot.app.plugins

import com.autopilot.app.ai.PromptManager
import com.autopilot.app.core.AppLogger
import com.autopilot.app.data.Store
import com.autopilot.app.data.ToolResult
import com.autopilot.app.tools.ParamType
import com.autopilot.app.tools.Tool
import com.autopilot.app.tools.ToolContext
import com.autopilot.app.tools.ToolParam
import com.autopilot.app.tools.ToolRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

object PluginManager {
    private val jsPool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "plugin-js").apply { isDaemon = true }
    }
    private const val LOAD_TIMEOUT_SEC = 20L
    private const val RUN_TIMEOUT_SEC = 30L
    private const val BOOT_LOAD_SEC = 10L
    private const val BOOT_RUN_SEC = 10L

    @Volatile private var loaded = false
    private val loadLock = Any()
    private val loadErrors = HashMap<String, String>()
    private val pluginVars = ConcurrentHashMap<String, MutableMap<String, String>>()

    @Volatile private var bootstrapCount = 0
    private val pendingBootstrap = Collections.synchronizedSet(HashSet<String>())

    private val BASE_ALLOW = listOf(
        "java.lang.String", "java.lang.Math", "java.lang.Integer",
        "java.lang.Long", "java.lang.Double", "java.lang.Boolean",
        "java.lang.Character", "java.lang.Short", "java.lang.Float",
        "java.lang.Byte", "java.lang.Object",
        "java.util.List", "java.util.Map", "java.util.ArrayList",
        "java.util.HashMap", "java.util.LinkedHashMap",

        "com.autopilot.app.plugins.MoPluginApi"
    )
    private fun makeShutter(): ClassShutter = ClassShutter { fn ->
        if (fn == null) true else BASE_ALLOW.any { fn == it || fn.startsWith("$it$") }
    }

    private class PluginContextFactory : ContextFactory() {
        @Volatile var deadline: Long = Long.MAX_VALUE
        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            if (System.currentTimeMillis() > deadline)
                throw RuntimeException("插件运行超时（疑似死循环），已被强制终止")
        }
    }
    private val jsFactory = PluginContextFactory()
    private const val INSTRUCTION_STEP = 10000

    fun resetBootstrapCounter() {
        bootstrapCount = 0
        synchronized(pendingBootstrap) { pendingBootstrap.clear() }
    }

    fun ensureLoadedAsync(app: android.content.Context) {
        if (loaded) return
        Thread({
            try { ensureLoadedBlocking(app) } catch (e: Exception) {
                AppLogger.log("Plugin", "异步加载异常: ${e.message}")
            }
        }, "plugin-loader").apply { isDaemon = true }.start()
    }

    suspend fun ensureLoaded(app: android.content.Context) {
        if (loaded) return
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                if (!loaded) { loadAll(app); loaded = true }
            }
        }
    }

    private fun ensureLoadedBlocking(app: android.content.Context) {
        synchronized(loadLock) {
            if (!loaded) { loadAll(app); loaded = true }
        }
    }

    private fun loadAll(app: android.content.Context) {

        SelfBootstrapTools.registerOnce()
        val enabled = PluginStore.enabledIds(app)
        for (f in PluginStore.listFiles(app)) {
            val mf = PluginStore.loadManifest(app, f) ?: continue
            if (enabled.contains(mf.id)) loadPlugin(app, mf.id)
        }
        AppLogger.log("Plugin", "已加载启用插件，当前工具总数=${ToolRegistry.all().size}")
    }

    fun loadErrors(): Map<String, String> = synchronized(loadErrors) { loadErrors.toMap() }

    fun writeBootstrapPlugin(app: android.content.Context, code: String): String? {
        val mf = PluginStore.parse(code)
            ?: return "代码不是合法插件：缺少 ==MOPlugin== 注释头，或缺少 @id/@name。请严格照系统提示词里的最小示范写法。"

        val (_, saveErr) = PluginStore.save(app, code)
        if (saveErr != null) return "写入失败：$saveErr"
        synchronized(pendingBootstrap) { pendingBootstrap.add(mf.id) }
        AppLogger.log("Plugin", "AI 写入待审插件 ${mf.id}（${mf.name}）")
        return null
    }

    suspend fun reloadForBootstrap(app: android.content.Context): String {
        val ids = synchronized(pendingBootstrap) { pendingBootstrap.toList() }
        if (ids.isEmpty())
            return "没有待审核的自创插件。若你刚写好代码，请确认已先调用 sys__write_plugin 且返回成功，再调用本工具。"
        val ok = mutableListOf<String>()
        val rejected = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for (id in ids) {
            synchronized(pendingBootstrap) { pendingBootstrap.remove(id) }
            val code = try { PluginStore.fileFor(app, id).readText(Charsets.UTF_8) }
                catch (e: Exception) { failed.add("$id：文件读取失败 ${e.message}"); continue }
            val mf = PluginStore.parse(code)
            if (mf == null) { failed.add("$id：清单非法"); continue }

            if (ToolRegistry.pluginToolIds(id).isNotEmpty() || PluginStore.isEnabled(app, id)) {
                ToolRegistry.unregisterPluginTools(id)
                PluginStore.setEnabled(app, id, false)
            }

            val (collected, cerr) = collectTools(app, mf, BOOT_LOAD_SEC)
            if (cerr != null) { failed.add("${mf.name}：$cerr"); continue }
            val toolIds = collected.map { it.id }

            val allow = PluginGate.review(mf.name, mf.id, toolIds, mf.grants)
            if (!allow) { rejected.add(mf.name); continue }
            val tools = collected.map { def ->
                PluginTool(def, BOOT_RUN_SEC) { json -> runToolOnJsThread(def, json, BOOT_RUN_SEC) }
            }
            val reg = ToolRegistry.registerPluginTools(id, tools)
            if (reg != null) { ToolRegistry.unregisterPluginTools(id); failed.add("${mf.name}：$reg"); continue }
            PluginStore.setEnabled(app, id, true)
            bootstrapCount++
            synchronized(loadErrors) { loadErrors.remove(id) }
            ok.add("${mf.name}（新工具：${toolIds.joinToString(",")}）")
            AppLogger.log("Plugin", "自举插件 ${mf.id} 经用户允许已注册，工具：$toolIds")
        }
        val sb = StringBuilder()
        if (ok.isNotEmpty()) sb.append("已生效：${ok.joinToString("；")}。请在下一轮直接按其参数调用这些新工具。\n")
        if (rejected.isNotEmpty()) sb.append("用户拒绝：${rejected.joinToString("、")}。不得再尝试启用它们，请改用现有工具。\n")
        if (failed.isNotEmpty()) sb.append("未成功：${failed.joinToString("；")}。\n")
        return sb.toString().trim().ifBlank { "本次没有可加载的自创插件。" }
    }

    fun loadPlugin(app: android.content.Context, id: String,
                  loadTimeoutSec: Long = LOAD_TIMEOUT_SEC, runTimeoutSec: Long = RUN_TIMEOUT_SEC): String? {
        val file = PluginStore.fileFor(app, id)
        if (!file.exists()) return "插件文件不存在：$id"
        val code = try { file.readText(Charsets.UTF_8) } catch (e: Exception) {
            return "读取插件失败：${e.message}"
        }
        val mf = PluginStore.parse(code) ?: return "清单解析失败：缺少合法的 ==MOPlugin==（必须含 @id/@name）"
        if (mf.id != id) return "清单 @id(${mf.id}) 与文件名($id)不一致"

        val (collected, collectErr) = collectTools(app, mf, loadTimeoutSec)
        if (collectErr != null) {
            ToolRegistry.unregisterPluginTools(id)
            synchronized(loadErrors) { loadErrors[id] = collectErr }
            AppLogger.log("Plugin", "加载 $id 失败：$collectErr")
            return collectErr
        }
        val tools = collected.map { def ->
            PluginTool(def, runTimeoutSec) { json -> runToolOnJsThread(def, json, runTimeoutSec) }
        }
        val regErr = ToolRegistry.registerPluginTools(id, tools)
        if (regErr != null) {
            ToolRegistry.unregisterPluginTools(id)
            synchronized(loadErrors) { loadErrors[id] = regErr }
            AppLogger.log("Plugin", "加载 $id 失败：$regErr")
            return regErr
        }
        synchronized(loadErrors) { loadErrors.remove(id) }
        AppLogger.log("Plugin", "插件 $id 加载成功，工具总数=${ToolRegistry.all().size}")
        return null
    }

    private fun collectTools(app: android.content.Context, mf: PluginManifest, timeoutSec: Long)
        : Pair<List<RawToolDef>, String?> {
        val future: Future<Pair<List<RawToolDef>, String?>> =
            jsPool.submit<Pair<List<RawToolDef>, String?>> {
                try {
                    val cx = jsFactory.enterContext()
                    cx.optimizationLevel = -1
                    cx.languageVersion = Context.VERSION_ES6
                    cx.setClassShutter(makeShutter())
                    cx.setInstructionObserverThreshold(INSTRUCTION_STEP)
                    jsFactory.deadline = System.currentTimeMillis() + timeoutSec * 1000L
                    val scope = cx.initStandardObjects()
                    try { ScriptableObject.deleteProperty(scope, "Packages") } catch (_: Exception) {}
                    try { ScriptableObject.deleteProperty(scope, "java") } catch (_: Exception) {}

                    try { if (ScriptableObject.getProperty(scope, "globalThis") == null)
                        ScriptableObject.putProperty(scope, "globalThis", scope) } catch (_: Exception) {}

                    val collected = mutableListOf<RawToolDef>()
                    val api = MoPluginApi(app, mf.id, mf.grants.toSet(), scope, collected) { tid, args ->
                        invokeBuiltinTool(app, mf.id, tid, args)
                    }
                    ScriptableObject.putProperty(scope, "__MO__", Context.javaToJS(api, scope))

                    cx.evaluateString(scope, "'use strict';\n" + mf.raw, "plugin:${mf.id}", 1, null)
                    if (collected.isEmpty()) collected to "插件「${mf.name}」没有调用 api.registerTool 注册任何工具"
                    else collected.toList() to null
                } catch (e: Exception) {

                    val killed = e.message?.contains("强制终止") == true
                    if (killed || Thread.currentThread().isInterrupted)
                        emptyList<RawToolDef>() to "插件加载超时（${timeoutSec}s，疑似死循环，已强制终止）"
                    else
                        emptyList<RawToolDef>() to "插件脚本报错：${e.message}"
                } finally {
                    try { Context.exit() } catch (_: Exception) {}
                }
            }
        return try {

            future.get(timeoutSec + 2L, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            emptyList<RawToolDef>() to "插件加载超时（${timeoutSec}s，疑似死循环，已强制终止）"
        } catch (e: Exception) {
            future.cancel(true)
            emptyList<RawToolDef>() to "插件加载异常：${e.message}"
        }
    }

    private fun runToolOnJsThread(def: RawToolDef, args: JSONObject, timeoutSec: Long): String {
        val future: Future<String> = jsPool.submit<String> {
            try {
                val cx = jsFactory.enterContext()
                cx.optimizationLevel = -1
                cx.languageVersion = Context.VERSION_ES6
                cx.setClassShutter(makeShutter())
                cx.setInstructionObserverThreshold(INSTRUCTION_STEP)
                jsFactory.deadline = System.currentTimeMillis() + timeoutSec * 1000L

                val safeJson = args.toString().ifBlank { "{}" }
                val argsObj = cx.evaluateString(def.scope, "($safeJson)", "args", 1, null)
                val r = def.runFn.call(cx, def.scope, def.scope, arrayOf(argsObj))
                if (r == null || r === Undefined.instance) "执行完成，无输出" else Context.toString(r)
            } finally {
                try { Context.exit() } catch (_: Exception) {}
            }
        }
        return try {
            future.get(timeoutSec + 2L, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {

            future.cancel(true)
            val c = e.cause
            throw RuntimeException(c?.message ?: "插件工具执行异常")
        } catch (e: TimeoutException) {

            future.cancel(true)
            throw RuntimeException("插件执行超时（${timeoutSec}s），已被强制终止。请检查是否存在死循环。")
        } catch (e: Exception) {
            future.cancel(true); throw e
        }
    }

    private fun invokeBuiltinTool(app: android.content.Context, pluginId: String, toolId: String, argsJson: String): String {
        val realId = PromptManager.decodeToolId(toolId.trim())
        val tool = ToolRegistry.get(realId)
        if (tool == null) return jerr("没有内置工具：$toolId")
        if (ToolRegistry.isPluginTool(realId)) return jerr("插件不允许调用其它插件工具（防止循环）")
        if (Store.isToolDisabled(realId)) return jerr("内置工具 $realId 已被用户在实验室中禁用")
        val args = try { JSONObject(argsJson.ifBlank { "{}" }) } catch (_: Exception) { JSONObject() }
        val vars = pluginVars.getOrPut(pluginId) { mutableMapOf() }
        val tctx = ToolContext(app, vars, { }, null)
        return try {
            val res: ToolResult = runBlocking(Dispatchers.IO) { tool.run(tctx, args) }
            val o = JSONObject().put("ok", res.success)
            if (res.success) o.put("output", res.output.take(8000)) else o.put("error", res.error)
            o.toString()
        } catch (e: Exception) {
            jerr("调用内置工具异常：${e.message}")
        }
    }

    private fun jerr(msg: String): String = JSONObject().put("ok", false).put("error", msg).toString()

    private class PluginTool(
        def: RawToolDef,
        private val runTimeoutSec: Long,
        private val invoke: suspend (JSONObject) -> String
    ) : Tool {
        override val id = def.id
        override val name = def.name
        override val category = "插件"
        override val desc = def.desc
        override val params = def.params.map { p ->
            ToolParam(
                p.key, p.label,
                when (p.type) {
                    "number" -> ParamType.NUMBER
                    "boolean" -> ParamType.BOOLEAN
                    "textarea" -> ParamType.TEXTAREA
                    else -> ParamType.TEXT
                },
                p.placeholder, p.required
            )
        }
        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
            return try {
                val out = withContext(Dispatchers.IO) { invoke(p) }
                ToolResult.ok(out.ifBlank { "执行完成，无输出" })
            } catch (e: Exception) {

                ToolResult.fail("插件工具 ${id} 执行异常：${e.message}")
            }
        }
    }
}
