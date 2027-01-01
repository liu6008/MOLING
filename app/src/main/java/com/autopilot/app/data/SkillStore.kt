package com.autopilot.app.data

import android.content.Context
import com.autopilot.app.util.Crypto
import org.json.JSONArray
import org.json.JSONObject

data class SkillConfig(
    var id: String = "",
    var skill: String = "",
    var name: String = "",
    var baseUrl: String = "",
    var apiKey: String = "",
    var model: String = "",
    var voice: String = "",
    var extra: String = "",
    var enabled: Boolean = true,
    var tested: Boolean = false
) {
    fun extraJson(): JSONObject = try {
        if (extra.isBlank()) JSONObject() else JSONObject(extra)
    } catch (_: Exception) { JSONObject() }

    val configured: Boolean
        get() = apiKey.isNotBlank() || providerOf() == "edge"

    fun providerOf(): String = extraJson().optString("provider", "")
}

object ApiSkills {
    const val SEARCH = "search"
    const val FETCH = "fetch"
    const val OCR = "ocr"
    const val TTS = "tts"

    data class Def(
        val id: String,
        val name: String,
        val desc: String,
        val endpoint: String,
        val price: String,
        val modelHint: String
    )

    val ALL = listOf(
        Def(SEARCH, "联网搜索", "按关键词搜网页，返回标题、摘要、权威度与发布时间", "/v1/tools/search", "5 元 / 千次", "可留空"),
        Def(FETCH, "网页抓取", "把指定网页抓成 Markdown 正文，长文自动截断", "/v1/tools/fetch", "5 元 / 千次", "可留空"),
        Def(OCR, "文档识别", "PDF / Word / PPT / 图片逐页识字，输出每页文本", "/v1/tools/ocr", "1.5 元 / 千页", "可留空"),
        Def(TTS, "语音合成", "把文字合成语音，支持微软 Edge / DeepSeek / 讯飞 / 小米 MiMo / OpenAI 兼容，可开启流式输出", "/v1/tools/tts", "3 元 / 万字符", "语音合成模型（可留空）")
    )

    fun def(id: String): Def = ALL.firstOrNull { it.id == id } ?: ALL[0]
    fun nameOf(id: String): String = def(id).name
}

object SkillStore {
    private const val P = "api_skill_store"
    private fun sp(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)

    fun list(ctx: Context, skill: String): MutableList<SkillConfig> {
        val raw = sp(ctx).getString("cfg_$skill", "") ?: ""
        val out = mutableListOf<SkillConfig>()
        if (raw.isBlank()) return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(fromJson(skill, it)) }
            }
        } catch (_: Exception) { }
        return out
    }

    fun save(ctx: Context, skill: String, items: List<SkillConfig>) {
        val arr = JSONArray()
        items.forEach { arr.put(toJson(it)) }
        sp(ctx).edit().putString("cfg_$skill", arr.toString()).apply()
    }

    fun upsert(ctx: Context, cfg: SkillConfig) {
        val items = list(ctx, cfg.skill)
        val idx = items.indexOfFirst { it.id == cfg.id }
        if (idx >= 0) items[idx] = cfg else items.add(cfg)
        save(ctx, cfg.skill, items)

        if (activeId(ctx, cfg.skill).isBlank()) setActive(ctx, cfg.skill, cfg.id)
    }

    fun delete(ctx: Context, skill: String, id: String) {
        val items = list(ctx, skill).filter { it.id != id }.toMutableList()
        save(ctx, skill, items)
        if (activeId(ctx, skill) == id) {
            setActive(ctx, skill, items.firstOrNull()?.id ?: "")
        }
    }

    fun activeId(ctx: Context, skill: String): String =
        sp(ctx).getString("active_$skill", "") ?: ""

    fun setActive(ctx: Context, skill: String, id: String) {
        sp(ctx).edit().putString("active_$skill", id).apply()
    }

    fun active(ctx: Context, skill: String): SkillConfig? {
        val items = list(ctx, skill)
        val id = activeId(ctx, skill)
        items.firstOrNull { it.id == id && it.enabled }?.let { return it }
        return items.firstOrNull { it.enabled } ?: items.firstOrNull()
    }

    fun displayName(ctx: Context, skill: String): String =
        active(ctx, skill)?.name?.ifBlank { "未命名配置" } ?: "未配置"

    fun hasUsableKey(ctx: Context, skill: String): Boolean =
        list(ctx, skill).any { it.apiKey.isNotBlank() || it.providerOf() == "edge" }

    fun ensure(ctx: Context, skill: String, vendorIdx: Int = 0): SkillConfig {
        list(ctx, skill).firstOrNull { it.id == activeId(ctx, skill) }?.let { return it }
        list(ctx, skill).firstOrNull()?.let { return it }
        val c = defaultOf(skill, vendorIdx)
        upsert(ctx, c)
        setActive(ctx, skill, c.id)
        return c
    }

    fun countOf(ctx: Context, skill: String): Int = list(ctx, skill).size

    data class Vendor(
        val id: String,
        val label: String,
        val baseUrl: String,
        val model: String = "",
        val voice: String = ""
    )

    fun vendors(skill: String): List<Vendor> = if (skill == ApiSkills.TTS) listOf(
        Vendor("edge", "微软 Edge（第三方免费通道）", "", "", "zh-CN-XiaoxiaoNeural"),
        Vendor("deepseek", "DeepSeek 官方", "https://api.deepseek.com", "", "stella"),
        Vendor("mimo", "小米 MiMo", "", "", "mimo_default"),
        Vendor("openai", "自定义（OpenAI 兼容）", ""),
        Vendor("xunfei", "讯飞开放平台（密钥格式 AppId|APIKey|APISecret）", "", "", "xiaoyan")
    ) else listOf(
        Vendor("deepseek", "DeepSeek 官方", "https://api.deepseek.com"),
        Vendor("custom", "自定义（中转 / 自建）", "")
    )

    fun defaultOf(skill: String, vendorIdx: Int = 0): SkillConfig {
        val vs = vendors(skill)
        val v = vs.getOrNull(vendorIdx) ?: vs.first()
        val extra = JSONObject()
        if (skill == ApiSkills.TTS) {
            extra.put("provider", v.id)
            extra.put("format", if (v.id == "edge" || v.id == "mimo") "mp3" else "wav")
        }
        return SkillConfig(
            id = Store.newId(), skill = skill, name = v.label,
            baseUrl = v.baseUrl, apiKey = "", model = v.model, voice = v.voice,
            extra = if (extra.length() == 0) "" else extra.toString(), enabled = true
        )
    }

    fun plainKey(ctx: Context, skill: String): String {
        val cfg = active(ctx, skill) ?: return ""
        return decrypt(cfg.apiKey)
    }

    fun baseUrl(ctx: Context, skill: String): String {
        val cfg = active(ctx, skill) ?: return "https://api.deepseek.com"
        return normalizeBase(cfg.baseUrl)
    }

    fun normalizeBase(raw: String): String {
        var u = raw.trim()
        if (u.isEmpty()) return "https://api.deepseek.com"
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
        u = u.trimEnd('/')
        if (u.endsWith("/v1")) u = u.removeSuffix("/v1").trimEnd('/')
        return u.ifBlank { "https://api.deepseek.com" }
    }

    fun decrypt(stored: String): String {
        if (stored.isBlank()) return ""
        return try {
            if (Crypto.isEncrypted(stored)) Crypto.decrypt(stored) else stored
        } catch (_: Exception) { "" }
    }

    fun encrypt(plain: String): String =
        if (plain.isBlank()) "" else try { Crypto.encrypt(plain) } catch (_: Exception) { plain }

    private fun toJson(c: SkillConfig): JSONObject = JSONObject()
        .put("id", c.id).put("skill", c.skill).put("name", c.name)
        .put("baseUrl", c.baseUrl).put("apiKey", c.apiKey).put("model", c.model)
        .put("voice", c.voice).put("extra", c.extra).put("enabled", c.enabled)
        .put("tested", c.tested)

    private fun fromJson(skill: String, o: JSONObject): SkillConfig = SkillConfig(
        id = o.optString("id", Store.newId()),
        skill = skill,
        name = o.optString("name", ""),
        baseUrl = o.optString("baseUrl", ""),
        apiKey = o.optString("apiKey", ""),
        model = o.optString("model", ""),
        voice = o.optString("voice", ""),
        extra = o.optString("extra", ""),
        enabled = o.optBoolean("enabled", true),
        tested = o.optBoolean("tested", false)
    )
}
