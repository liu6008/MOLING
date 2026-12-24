package com.autopilot.app.ui

import android.content.Context
import com.autopilot.app.data.ApiSkills
import com.autopilot.app.data.SkillStore
import com.autopilot.app.util.Crypto
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.autopilot.app.tts.TtsHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class SearchApiSettingsFragment : Fragment() {

    override fun onCreateView(
        inflater: android.view.LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val root = android.widget.ScrollView(ctx)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 30))
        }
        root.addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        col.addView(Ui.text(ctx, "搜索API（DeepSeek 官方 Search/Fetch）", 18, bold = true))
        col.addView(Ui.text(ctx, "按次计费（Search/Fetch 各 5 元/千次），当前暂未计费，北京时间 2026-11-01 00:00 起收费。", 12, Ui.textColor(ctx, true)))

        val apiKeyInput = EditText(ctx).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "sk-xxxxxxxx"
            setText(SearchApiStore.apiKey(ctx))
        }
        col.addView(labelRow(ctx, "API Key", apiKeyInput))

        val baseUrlInput = EditText(ctx).apply {
            hint = "https://api.deepseek.com（留空用默认）"
            setText(SearchApiStore.baseUrl(ctx))
        }
        col.addView(labelRow(ctx, "Base URL", baseUrlInput))

        val countInput = EditText(ctx).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(SearchApiStore.count(ctx).toString())
        }
        col.addView(labelRow(ctx, "默认返回条数（1~50）", countInput))

        val needContentSw = Switch(ctx).apply { isChecked = SearchApiStore.needContent(ctx) }
        col.addView(switchRow(ctx, "默认返回网页正文", "对应 need_content；开 = 结果带正文全文（更耗上下文）", needContentSw))

        val verifySw = Switch(ctx).apply { isChecked = SearchApiStore.verifyOnSave(ctx) }
        col.addView(switchRow(ctx, "保存时验证连通性", "开 = 点确定时发一次最小搜索请求（消耗一次计费调用，默认关）", verifySw))

        val saveBtn = Ui.pill(ctx, "确定", 0xFF3B82F6.toInt())
        saveBtn.setOnClickListener {
            onSave(ctx, apiKeyInput, baseUrlInput, countInput, needContentSw, verifySw)
        }
        col.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 48)).apply {
            topMargin = Ui.dp(ctx, 16)
        })
        return root
    }

    private fun onSave(
        ctx: Context,
        keyInput: EditText,
        baseInput: EditText,
        countInput: EditText,
        needSw: Switch,
        verifySw: Switch
    ) {
        val key = keyInput.text.toString().trim()
        if (key.isBlank()) { Toast.makeText(ctx, "请填写 API Key", Toast.LENGTH_SHORT).show(); return }
        SearchApiStore.setApiKey(ctx, key)
        SearchApiStore.setBaseUrl(ctx, baseInput.text.toString().trim())
        countInput.text.toString().toIntOrNull()?.let { SearchApiStore.setCount(ctx, it.coerceIn(1, 50)) }
        SearchApiStore.setNeedContent(ctx, needSw.isChecked)
        SearchApiStore.setVerifyOnSave(ctx, verifySw.isChecked)
        if (verifySw.isChecked) {
            Toast.makeText(ctx, "正在验证连通性…", Toast.LENGTH_SHORT).show()
            CoroutineScope(Dispatchers.IO).launch {
                val result = verify(ctx, key, baseInput.text.toString().trim())
                withContext(Dispatchers.Main) { Toast.makeText(ctx, result, Toast.LENGTH_LONG).show() }
            }
        } else {
            Toast.makeText(ctx, "保存成功", Toast.LENGTH_SHORT).show()
            activity?.finish()
        }
    }

    private suspend fun verify(ctx: Context, key: String, base: String): String {
        return try {
            val url = (base.ifBlank { "https://api.deepseek.com" }) + "/v1/tools/search"
            val body = JSONObject().put("query", "测试").put("count", 1).toString()
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $key")
                .header("Content-Type", "application/json")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            val resp = TtsHttp.client.newCall(req).execute()
            when (resp.code) {
                200 -> "保存成功（连通性验证通过）"
                401 -> "API Key 无效（401），已保存但未验证"
                402 -> "账号余额不足（402），已保存但未验证"
                else -> "网络异常（HTTP ${resp.code}），已保存但未验证"
            }
        } catch (e: Exception) {
            "网络异常：${e.message}，已保存但未验证"
        }
    }

    private fun labelRow(ctx: Context, title: String, view: View): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.setPadding(0, Ui.dp(ctx, 8), 0, Ui.dp(ctx, 8))
        col.addView(Ui.text(ctx, title, 14, bold = true))
        col.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return col
    }

    private fun switchRow(ctx: Context, title: String, desc: String, sw: Switch): View {
        val row = Ui.hRow(ctx)
        row.setPadding(0, Ui.dp(ctx, 8), 0, Ui.dp(ctx, 8))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Ui.text(ctx, title, 14, bold = true))
        col.addView(Ui.text(ctx, desc, 11, Ui.textColor(ctx, true)))
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sw)
        return row
    }
}

object SearchApiStore {
    private const val P = "search_api_config"
    private fun sp(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)

    fun apiKey(ctx: Context): String {

        val fromSkill = SkillStore.plainKey(ctx, ApiSkills.SEARCH)
        if (fromSkill.isNotBlank()) return fromSkill
        val stored = sp(ctx).getString("api_key", "") ?: ""
        if (stored.isEmpty()) return ""
        if (Crypto.isEncrypted(stored)) return Crypto.decrypt(stored)

        val enc = Crypto.encrypt(stored)
        if (enc != "ENC_ERR") sp(ctx).edit().putString("api_key", enc).apply()
        return stored
    }
    fun setApiKey(ctx: Context, k: String) {

        if (k.isNotBlank()) {
            val cfg = SkillStore.ensure(ctx, ApiSkills.SEARCH)
            SkillStore.upsert(ctx, cfg.copy(apiKey = SkillStore.encrypt(k), tested = false))
        }
        sp(ctx).edit().putString("api_key", if (k.isBlank()) "" else Crypto.encrypt(k)).apply()
    }

    fun syncToSkill(ctx: Context) {
        if (SkillStore.hasUsableKey(ctx, ApiSkills.SEARCH)) return
        val legacy = legacyKeyPlain(ctx)
        if (legacy.isBlank()) return
        val cfg = SkillStore.ensure(ctx, ApiSkills.SEARCH)
        SkillStore.upsert(
            ctx,
            cfg.copy(
                apiKey = SkillStore.encrypt(legacy),
                baseUrl = cfg.baseUrl.ifBlank { legacyBase(ctx) }
            )
        )
    }

    fun legacyKeyPlain(ctx: Context): String {
        val stored = sp(ctx).getString("api_key", "") ?: ""
        if (stored.isEmpty()) return ""
        return if (Crypto.isEncrypted(stored)) Crypto.decrypt(stored) else stored
    }

    fun legacyBase(ctx: Context): String = sp(ctx).getString("base_url", "") ?: ""

    fun baseUrl(ctx: Context): String {
        val fromSkill = SkillStore.active(ctx, ApiSkills.SEARCH)?.baseUrl ?: ""
        if (fromSkill.isNotBlank()) return fromSkill
        return sp(ctx).getString("base_url", "") ?: ""
    }
    fun setBaseUrl(ctx: Context, b: String) = sp(ctx).edit().putString("base_url", b).apply()

    fun count(ctx: Context): Int = sp(ctx).getInt("count", 10).coerceIn(1, 50)
    fun setCount(ctx: Context, n: Int) = sp(ctx).edit().putInt("count", n.coerceIn(1, 50)).apply()

    fun needContent(ctx: Context): Boolean = sp(ctx).getBoolean("need_content", false)
    fun setNeedContent(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("need_content", v).apply()

    fun verifyOnSave(ctx: Context): Boolean = sp(ctx).getBoolean("verify_on_save", false)
    fun setVerifyOnSave(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("verify_on_save", v).apply()
}
