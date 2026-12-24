package com.autopilot.app.plugins

import android.content.Context
import org.json.JSONObject
import java.io.File

data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val grants: List<String>,
    val raw: String
)

object PluginStore {
    private const val PREFS = "plugin_prefs"
    private const val K_ENABLED = "enabled_ids"
    const val GRANT_HTTP = "host.http"
    const val GRANT_STORE = "host.store"
    const val GRANT_CALL = "host.callTool"
    private val KNOWN_GRANTS = setOf(GRANT_HTTP, GRANT_STORE, GRANT_CALL)

    private fun prefs(app: Context) = app.getSharedPreferences(PREFS, 0)
    fun dir(app: Context): File = File(app.filesDir, "plugins").apply { if (!exists()) mkdirs() }
    fun fileFor(app: Context, id: String): File = File(dir(app), "$id.mo.js")
    fun dataDir(app: Context, id: String): File = File(dir(app), "data/$id").apply { if (!exists()) mkdirs() }
    private fun kvFile(app: Context, id: String) = File(dataDir(app, id), "kv.json")

    fun enabledIds(app: Context): MutableSet<String> =
        prefs(app).getStringSet(K_ENABLED, emptySet())?.toMutableSet() ?: mutableSetOf()
    fun isEnabled(app: Context, id: String): Boolean = enabledIds(app).contains(id)
    fun setEnabled(app: Context, id: String, enabled: Boolean) {
        val s = enabledIds(app)
        if (enabled) s.add(id) else s.remove(id)
        prefs(app).edit().putStringSet(K_ENABLED, s).apply()
    }

    fun parse(code: String): PluginManifest? {
        val block = Regex("==MOPlugin==\\s*(.*?)==/MOPlugin==", RegexOption.DOT_MATCHES_ALL)
            .find(code)?.groupValues?.get(1) ?: return null
        val kv = HashMap<String, MutableList<String>>()
        for (line in block.lines()) {
            val t = line.trim().removePrefix("//").trim()
            val m = Regex("@([A-Za-z_][A-Za-z0-9_]*)\\s+(.+)").find(t) ?: continue
            kv.getOrPut(m.groupValues[1]) { mutableListOf() }.add(m.groupValues[2].trim())
        }
        val id = kv["id"]?.firstOrNull()?.trim().orEmpty()
        val name = kv["name"]?.firstOrNull()?.trim().orEmpty()
        if (id.isBlank() || name.isBlank()) return null
        if (!id.matches(Regex("[a-z][a-z0-9_.]*"))) return null
        val version = kv["version"]?.firstOrNull()?.trim()?.ifBlank { "1.0" } ?: "1.0"
        val desc = kv["description"]?.firstOrNull()?.trim().orEmpty()
        val grants = kv["grant"]?.flatMap { it.split(Regex("[,，\\s]+")) }
            ?.map { it.trim() }?.filter { it in KNOWN_GRANTS }?.distinct() ?: emptyList()
        return PluginManifest(id, name, version, desc, grants, code)
    }

    fun listFiles(app: Context): List<File> =
        dir(app).listFiles { f -> f.isFile && f.name.endsWith(".mo.js") }?.sortedBy { it.name } ?: emptyList()

    fun loadManifest(app: Context, f: File): PluginManifest? =
        try { parse(f.readText(Charsets.UTF_8)) } catch (_: Exception) { null }

    fun save(app: Context, code: String): Pair<String?, String?> {
        val mf = parse(code) ?: return (null to "缺少合法的 ==MOPlugin== 清单（必须含 @id 和 @name）")
        return try {
            fileFor(app, mf.id).writeText(code, Charsets.UTF_8)
            mf.id to null
        } catch (e: Exception) {
            null to "写入失败：${e.message}"
        }
    }

    fun delete(app: Context, id: String) {
        try { fileFor(app, id).delete() } catch (_: Exception) {}
        try { dataDir(app, id).deleteRecursively() } catch (_: Exception) {}
        setEnabled(app, id, false)
    }

    private fun kvObj(app: Context, id: String): JSONObject {
        val f = kvFile(app, id)
        if (!f.exists()) return JSONObject()
        return try { JSONObject(f.readText(Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
    }
    fun kvGet(app: Context, id: String, key: String): String = kvObj(app, id).optString(key, "")
    fun kvSet(app: Context, id: String, key: String, value: String) {
        val o = kvObj(app, id); o.put(key, value)
        try { kvFile(app, id).writeText(o.toString(), Charsets.UTF_8) } catch (_: Exception) {}
    }
    fun kvRemove(app: Context, id: String, key: String) {
        val o = kvObj(app, id); o.remove(key)
        try { kvFile(app, id).writeText(o.toString(), Charsets.UTF_8) } catch (_: Exception) {}
    }

    val DEMO_CODE = """
// ==MOPlugin==
// @name        示例·骰子与随机选择
// @id          demo.kit
// @version     1.0
// @description 示范插件：掷骰子 / 帮我随机选一个。纯本地、零权限，导入后默认不启用。
// ==/MOPlugin==
// 说明：插件通过 api.registerTool 注册新工具，AI 会自动看到并调用。
//   api.log(msg) 写日志；api.httpGet(url)/api.httpPost(url, body) 需 @grant host.http；
//   api.storeGet/Set/Remove 需 @grant host.store；
//   api.callTool("sys__click", JSON.stringify({x:1,y:2})) 需 @grant host.callTool。
(function (api) {
    api.registerTool({
        id: "demo.dice",
        name: "掷骰子",
        desc: "随机返回 1 到 6 的骰子点数",
        params: [],
        run: function (args) {
            return "骰子点数是 " + (Math.floor(Math.random() * 6) + 1);
        }
    });
    api.registerTool({
        id: "demo.choose",
        name: "帮我随机选一个",
        desc: "从用户给出的若干选项里随机挑一个",
        params: [
            { key: "options", label: "候选项，用逗号、顿号或空格分隔", type: "string", required: true }
        ],
        run: function (args) {
            var arr = String(args.options).split(/[,，、\s]+/).filter(function (x) { return x.length > 0; });
            if (arr.length === 0) return "没有可选项，请先用逗号分隔给出候选内容";
            return "我帮你选：" + arr[Math.floor(Math.random() * arr.length)];
        }
    });
})(__MO__);
""".trimIndent()
}
