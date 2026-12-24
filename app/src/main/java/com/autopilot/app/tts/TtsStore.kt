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
                when (p) { "deepseek" -> 1; "mimo" -> 2; "openai" -> 3; else -> 0 }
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
        skillCfg(ctx)?.let { return com.autopilot.app.data.SkillStore.decrypt(it.apiKey) }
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
        skillCfg(ctx)?.let { if (it.baseUrl.isNotBlank()) return it.baseUrl }
        return sp(ctx).getString("base_$provider", "")
            ?.takeIf { it.isNotEmpty() }
            ?: (sp(ctx).getString("base_${provider}_$provider", "") ?: "")
    }
    fun setBaseUrl(ctx: Context, url: String, provider: String = provider(ctx)) =
        sp(ctx).edit().putString("base_$provider", url).apply()

    fun model(ctx: Context, provider: String = provider(ctx)): String {
        skillCfg(ctx)?.let { if (it.model.isNotBlank()) return it.model }
        return sp(ctx).getString("model_$provider", "") ?: ""
    }
    fun setModel(ctx: Context, m: String, provider: String = provider(ctx)) =
        sp(ctx).edit().putString("model_$provider", m).apply()

    fun voice(ctx: Context, provider: String = provider(ctx)): String {
        skillCfg(ctx)?.let { if (it.voice.isNotBlank()) return it.voice }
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

    fun autoPlay(ctx: Context): Boolean = sp(ctx).getBoolean("auto_play", true)
    fun setAutoPlay(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("auto_play", v).apply()

    fun keepDays(ctx: Context): Int = sp(ctx).getInt("keep_days", 7).coerceAtLeast(1)
    fun setKeepDays(ctx: Context, n: Int) = sp(ctx).edit().putInt("keep_days", n.coerceAtLeast(1)).apply()

    fun voices(provider: String): List<Pair<String, String>> = when (provider) {

        "deepseek" -> listOf("stella" to "Stella（女声）", "tide" to "Tide（男声）")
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
