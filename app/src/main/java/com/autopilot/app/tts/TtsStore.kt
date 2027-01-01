package com.autopilot.app.tts

import android.content.Context
import android.content.SharedPreferences
import com.autopilot.app.util.Crypto

object TtsStore {
    private const val P = "tts_config"
    private fun sp(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE)

    private fun skillCfg(ctx: Context): com.autopilot.app.data.SkillConfig? = try {
        val c = com.autopilot.app.data.SkillStore.active(ctx, com.autopilot.app.data.ApiSkills.TTS)
        if (c != null && c.configured) c else null
    } catch (_: Exception) { null }

    /** 只有当前技能配置的服务商与请求的服务商一致时才取用，避免临时切换服务商时错拿别家的 Key/地址。 */
    private fun skillCfgFor(ctx: Context, provider: String): com.autopilot.app.data.SkillConfig? {
        val c = skillCfg(ctx) ?: return null
        return if (c.providerOf().ifBlank { "edge" } == provider) c else null
    }

    fun syncToSkill(ctx: Context) {
        try {
            if (com.autopilot.app.data.SkillStore.hasUsableKey(ctx, com.autopilot.app.data.ApiSkills.TTS)) return
            val p = sp(ctx).getString("provider", "edge") ?: "edge"
            val key = apiKey(ctx, p)
            val base = sp(ctx).getString("base_$p", "") ?: ""
            val model = sp(ctx).getString("model_$p", "") ?: ""
            val voice = sp(ctx).getString("voice_$p", "") ?: ""

            if (key.isBlank() && p != "edge") return
            val cfg = com.autopilot.app.data.SkillStore.ensure(
                ctx, com.autopilot.app.data.ApiSkills.TTS,
                when (p) { "deepseek" -> 1; "mimo" -> 2; "openai" -> 3; "xunfei" -> 4; else -> 0 }
            )
            val extra = cfg.extraJson().put("provider", p)
            com.autopilot.app.data.SkillStore.upsert(
                ctx,
                cfg.copy(
                    apiKey = if (key.isBlank()) cfg.apiKey else com.autopilot.app.data.SkillStore.encrypt(key),
                    baseUrl = if (base.isBlank()) cfg.baseUrl else base,
                    model = if (model.isBlank()) cfg.model else model,
                    voice = if (voice.isBlank()) cfg.voice else voice,
                    extra = extra.toString()
                )
            )
        } catch (_: Exception) { }
    }

    fun enabled(ctx: Context): Boolean = sp(ctx).getBoolean("enabled", true)
    fun setEnabled(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("enabled", v).apply()

    fun aiDecide(ctx: Context): Boolean = sp(ctx).getBoolean("ai_decide", false)
    fun setAiDecide(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("ai_decide", v).apply()

    fun provider(ctx: Context): String =
        skillCfg(ctx)?.providerOf()?.takeIf { it.isNotBlank() }
            ?: (sp(ctx).getString("provider", "edge") ?: "edge")
    fun setProvider(ctx: Context, v: String) = sp(ctx).edit().putString("provider", v).apply()

    fun apiKey(ctx: Context, provider: String = provider(ctx)): String {
        skillCfgFor(ctx, provider)?.let { return com.autopilot.app.data.SkillStore.decrypt(it.apiKey) }
        val stored = sp(ctx).getString("api_key_$provider", "") ?: ""
        if (stored.isEmpty()) return ""
        if (Crypto.isEncrypted(stored)) return Crypto.decrypt(stored)

        val enc = Crypto.encrypt(stored)
        if (enc != "ENC_ERR") sp(ctx).edit().putString("api_key_$provider", enc).apply()
        return stored
    }
    fun setApiKey(ctx: Context, key: String, provider: String = provider(ctx)) {
        val v = if (key.isBlank()) "" else Crypto.encrypt(key)
        sp(ctx).edit().putString("api_key_$provider", v).apply()
    }

    fun baseUrl(ctx: Context, provider: String = provider(ctx)): String {
        skillCfgFor(ctx, provider)?.let { if (it.baseUrl.isNotBlank()) return it.baseUrl }
        return sp(ctx).getString("base_$provider", "")
            ?.takeIf { it.isNotEmpty() }
            ?: (sp(ctx).getString("base_${provider}_$provider", "") ?: "")
    }
    fun setBaseUrl(ctx: Context, url: String, provider: String = provider(ctx)) =
        sp(ctx).edit().putString("base_$provider", url).apply()

    fun model(ctx: Context, provider: String = provider(ctx)): String {
        skillCfgFor(ctx, provider)?.let { if (it.model.isNotBlank()) return it.model }
        return sp(ctx).getString("model_$provider", "") ?: ""
    }
    fun setModel(ctx: Context, m: String, provider: String = provider(ctx)) =
        sp(ctx).edit().putString("model_$provider", m).apply()

    fun voice(ctx: Context, provider: String = provider(ctx)): String {
        skillCfgFor(ctx, provider)?.let { if (it.voice.isNotBlank()) return it.voice }
        return sp(ctx).getString("voice_$provider", "") ?: ""
    }
    fun setVoice(ctx: Context, v: String, provider: String = provider(ctx)) =
        sp(ctx).edit().putString("voice_$provider", v).apply()

    fun style(ctx: Context, provider: String = provider(ctx)): String =
        sp(ctx).getString("style_$provider", "") ?: ""
    fun setStyle(ctx: Context, s: String, provider: String = provider(ctx)) =
        sp(ctx).edit().putString("style_$provider", s).apply()

    fun format(ctx: Context): String = sp(ctx).getString("format", "wav") ?: "wav"
    fun setFormat(ctx: Context, f: String) = sp(ctx).edit().putString("format", f).apply()

    /** 是否启用流式输出：优先读当前 TTS 技能配置的 extra.stream，其次读旧版独立设置，默认仅 Edge 开启。 */
    fun stream(ctx: Context, provider: String = provider(ctx)): Boolean {
        skillCfgFor(ctx, provider)?.let { c ->
            val e = c.extraJson()
            if (e.has("stream")) return e.optBoolean("stream", provider == "edge")
        }
        return sp(ctx).getBoolean("stream_$provider", provider == "edge")
    }

    fun setStream(ctx: Context, v: Boolean, provider: String = provider(ctx)) =
        sp(ctx).edit().putBoolean("stream_$provider", v).apply()

    fun providerLabel(provider: String): String = when (provider) {
        "edge" -> "微软 Edge（第三方免费通道）"
        "deepseek" -> "DeepSeek 官方"
        "mimo" -> "小米 MiMo"
        "openai" -> "自定义（OpenAI 兼容）"
        "xunfei" -> "讯飞开放平台"
        else -> provider
    }

    /** 设置页“朗读与音色设置”统一保存：同时写旧版 prefs 和当前 TTS 技能配置，保证两处入口一致。 */
    fun saveUnified(
        ctx: Context,
        provider: String,
        apiKey: String,
        baseUrl: String,
        model: String,
        voice: String,
        style: String,
        format: String,
        stream: Boolean,
        autoPlay: Boolean,
        aiDecide: Boolean,
        enabled: Boolean,
        keepDays: Int
    ) {
        try {
            // 切换服务商时，先把旧配置里的密钥存回旧服务商自己的槽位，避免换家后原密钥丢失
            val skill = com.autopilot.app.data.ApiSkills.TTS
            val oldCfg = com.autopilot.app.data.SkillStore.active(ctx, skill)
            if (oldCfg != null) {
                val oldP = oldCfg.providerOf().ifBlank { "edge" }
                if (oldP != provider) {
                    val oldPlain = com.autopilot.app.data.SkillStore.decrypt(oldCfg.apiKey)
                    if (oldPlain.isNotBlank()) setApiKey(ctx, oldPlain, oldP)
                }
            }
        } catch (_: Exception) { }
        setProvider(ctx, provider)
        setEnabled(ctx, enabled)
        setApiKey(ctx, apiKey.trim(), provider)
        setBaseUrl(ctx, baseUrl.trim(), provider)
        setModel(ctx, model.trim(), provider)
        setVoice(ctx, voice, provider)
        setStyle(ctx, style, provider)
        setFormat(ctx, format)
        setStream(ctx, stream, provider)
        setAutoPlay(ctx, autoPlay)
        setAiDecide(ctx, aiDecide)
        setKeepDays(ctx, keepDays)
        try {
            val store = com.autopilot.app.data.SkillStore
            val skill = com.autopilot.app.data.ApiSkills.TTS
            val existing = store.active(ctx, skill)
                ?: store.list(ctx, skill).firstOrNull()
            var cfg = existing ?: store.defaultOf(skill, when (provider) {
                "deepseek" -> 1; "mimo" -> 2; "openai" -> 3; "xunfei" -> 4; else -> 0
            })
            val extra = cfg.extraJson()
                .put("provider", provider)
                .put("format", format)
                .put("stream", stream)
            val mergedName = cfg.name.ifBlank { providerLabel(provider) }
            cfg = cfg.copy(
                name = mergedName,
                baseUrl = baseUrl.trim(),
                apiKey = if (apiKey.isBlank()) "" else store.encrypt(apiKey.trim()),
                model = model.trim(),
                voice = voice,
                extra = extra.toString(),
                enabled = true
            )
            store.upsert(ctx, cfg)
            store.setActive(ctx, skill, cfg.id)
        } catch (_: Exception) { }
    }

    fun autoPlay(ctx: Context): Boolean = sp(ctx).getBoolean("auto_play", true)
    fun setAutoPlay(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("auto_play", v).apply()

    fun keepDays(ctx: Context): Int = sp(ctx).getInt("keep_days", 7).coerceAtLeast(1)
    fun setKeepDays(ctx: Context, n: Int) = sp(ctx).edit().putInt("keep_days", n.coerceAtLeast(1)).apply()

    fun voices(provider: String): List<Pair<String, String>> = when (provider) {

        "deepseek" -> listOf("stella" to "Stella（女声）", "tide" to "Tide（男声）")
        "xunfei" -> listOf(
            "xiaoyan" to "小燕（标准女声）", "aisjiuxu" to "许久（男声）",
            "aisxping" to "小萍（女声）", "aisjinger" to "小婧（女声）",
            "aisbabyxu" to "许小宝（童年男声）", "x4_lingxiaoxuan_oral" to "小璇（女声）")
        "openai" -> listOf(
            "alloy" to "Alloy（中性）", "echo" to "Echo（沉稳）", "fable" to "Fable（叙述）",
            "onyx" to "Onyx（低沉）", "nova" to "Nova（明亮）", "shimmer" to "Shimmer（温柔）")
        "edge" -> listOf(
            "zh-CN-XiaoxiaoNeural" to "晓晓（女声）", "zh-CN-XiaoyiNeural" to "晓伊（女声）",
            "zh-CN-YunxiNeural" to "云希（男声）", "zh-CN-YunjianNeural" to "云健（男声）",
            "zh-CN-YunyangNeural" to "云扬（男声·新闻）", "zh-CN-liaoning-XiaobeiNeural" to "晓北（东北话·女）",
            "zh-CN-shaanxi-XiaoniNeural" to "晓妮（陕西话·女）", "zh-HK-HiuMaanNeural" to "曉曼（粤语·女）",
            "zh-TW-HsiaoChenNeural" to "曉臻（台语·女）", "en-US-AriaNeural" to "Aria（英语·女）",
            "en-US-GuyNeural" to "Guy（英语·男）", "ja-JP-NanamiNeural" to "Nanami（日语·女）")
        else -> listOf(
            "mimo_default" to "默认", "冰糖" to "冰糖", "茉莉" to "茉莉", "苏打" to "苏打",
            "白桦" to "白桦", "Mia" to "Mia", "Chloe" to "Chloe", "Milo" to "Milo", "Dean" to "Dean")
    }

    fun styles(): List<Pair<String, String>> = listOf(
        "" to "默认", "用明亮活泼的少女音，语速稍快" to "活泼少女",
        "用沉稳的播音腔，语速稍慢" to "沉稳播音", "用软糯奶凶的语气" to "奶凶",
        "用温柔舒缓的语气，语速适中" to "温柔")
}
