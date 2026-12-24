package com.autopilot.app.plugins

import com.autopilot.app.core.AppLogger
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.mozilla.javascript.Context
import org.mozilla.javascript.Function
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class RawParam(
    val key: String, val label: String, val type: String,
    val required: Boolean, val placeholder: String
)
data class RawToolDef(
    val id: String, val name: String, val desc: String,
    val params: List<RawParam>, val runFn: Function, val scope: Scriptable
)

class MoPluginApi(
    private val app: android.content.Context,
    private val pluginId: String,
    private val grants: Set<String>,
    private val scope: Scriptable,
    private val collected: MutableList<RawToolDef>,

    private val callToolSync: (toolId: String, argsJson: String) -> String
) {
    private fun has(g: String) = grants.contains(g)
    private fun deny(g: String): Nothing =
        throw RuntimeException("该插件未声明授权 $g：请在脚本头部用 // @grant $g 声明，并在插件中心启用时同意授权")

    fun registerTool(def: Any?) {
        val o = def as? Scriptable
            ?: throw RuntimeException("registerTool 需要一个对象参数，例如 api.registerTool({ id, name, desc, params, run })")
        val id = S(o, "id").trim()
        if (id.isEmpty()) throw RuntimeException("registerTool 缺少 id")
        if (!id.matches(Regex("[a-z][a-z0-9_.]*")))
            throw RuntimeException("工具 id 非法：$id（仅允许小写字母/数字/点/下划线）")
        val name = S(o, "name").ifBlank { id }
        val desc = S(o, "desc").ifBlank { name }
        val runFn = ScriptableObject.getProperty(o, "run") as? Function
            ?: throw RuntimeException("工具 $id 缺少 run 函数")
        val params = ArrayList<RawParam>()
        (ScriptableObject.getProperty(o, "params") as? NativeArray)?.toList()?.forEach { item ->
            val po = item as? Scriptable ?: return@forEach
            val key = S(po, "key").trim()
            if (key.isNotEmpty()) {
                params.add(RawParam(
                    key,
                    S(po, "label").ifBlank { key },
                    S(po, "type").trim().lowercase(),
                    B(po, "required"),
                    S(po, "placeholder")
                ))
            }
        }
        collected.add(RawToolDef(id, name, desc, params, runFn, scope))
    }

    fun log(msg: Any?) {
        val s = msg?.toString() ?: ""
        AppLogger.log("Plugin/$pluginId", s)
    }

    fun httpGet(url: String): String = http("GET", url, null)
    fun httpPost(url: String, body: String?): String = http("POST", url, body ?: "")

    private fun http(method: String, url: String, body: String?): String {
        if (!has(PluginStore.GRANT_HTTP)) deny(PluginStore.GRANT_HTTP)
        if (url.isBlank() || !(url.startsWith("http://") || url.startsWith("https://")))
            return jerr("url 非法，仅支持 http/https")
        return try {
            val client = okhttp3.OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)

                .callTimeout(30, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true).build()
            val b = okhttp3.Request.Builder().url(url)
            val req = if (method == "POST")
                b.post((body ?: "").toRequestBody("application/json; charset=utf-8".toMediaType())).build()
            else b.get().build()
            client.newCall(req).execute().use { resp ->
                val text = (resp.body?.string() ?: "").take(20_000)
                JSONObject().put("ok", resp.isSuccessful).put("status", resp.code)
                    .put("text", text).toString()
            }
        } catch (e: Exception) {
            jerr("网络请求失败：${e.message}")
        }
    }

    fun storeGet(key: String): String {
        if (!has(PluginStore.GRANT_STORE)) deny(PluginStore.GRANT_STORE)
        return PluginStore.kvGet(app, pluginId, key)
    }
    fun storeSet(key: String, value: String) {
        if (!has(PluginStore.GRANT_STORE)) deny(PluginStore.GRANT_STORE)
        PluginStore.kvSet(app, pluginId, key, value ?: "")
    }
    fun storeRemove(key: String) {
        if (!has(PluginStore.GRANT_STORE)) deny(PluginStore.GRANT_STORE)
        PluginStore.kvRemove(app, pluginId, key)
    }

    fun callTool(toolId: String, argsJson: String?): String {
        if (!has(PluginStore.GRANT_CALL)) deny(PluginStore.GRANT_CALL)
        return callToolSync(toolId, argsJson ?: "{}")
    }

    private fun jerr(msg: String): String =
        JSONObject().put("ok", false).put("error", msg).toString()

    private fun S(o: Scriptable, k: String): String {
        val v = ScriptableObject.getProperty(o, k)
        return if (v == null || v === Undefined.instance) "" else Context.toString(v)
    }
    private fun B(o: Scriptable, k: String): Boolean {
        val v = ScriptableObject.getProperty(o, k)
        return v is Boolean && v
    }
}
