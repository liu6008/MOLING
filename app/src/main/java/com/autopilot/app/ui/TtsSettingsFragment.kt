package com.autopilot.app.ui

import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.autopilot.app.R
import com.autopilot.app.tts.TtsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

class TtsSettingsFragment : Fragment() {

    private lateinit var providerSp: androidx.appcompat.widget.AppCompatSpinner
    private lateinit var edgeNotice: TextView
    private lateinit var apiKeyInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var baseUrlInput: EditText
    private lateinit var voiceSp: androidx.appcompat.widget.AppCompatSpinner
    private lateinit var styleSp: androidx.appcompat.widget.AppCompatSpinner
    private lateinit var formatSp: androidx.appcompat.widget.AppCompatSpinner

    private val providerIds = arrayOf("edge", "deepseek", "mimo", "openai")
    private lateinit var keepDaysInput: EditText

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

        col.addView(Ui.text(ctx, "语音合成（多服务商适配）", 18, bold = true))
        col.addView(Ui.text(ctx, "文本放 role=assistant；风格放 role=user；返回 audioFile 应用内播放，不跳系统播放器。", 12, Ui.textColor(ctx, true)))

        val enabledSw = Switch(ctx).apply { isChecked = TtsStore.enabled(ctx) }
        col.addView(switchRow(ctx, "语音合成总开关", "关 = 整个 TTS 禁用，任何调用都不发请求", enabledSw))

        val providers = arrayOf("微软 Edge（第三方免费通道）", "DeepSeek 官方", "小米 MiMo", "OpenAI 兼容")
        val curP = TtsStore.provider(ctx)
        providerSp = Ui.spinner(ctx, providers,
            providers[providerIds.indexOf(curP).coerceAtLeast(0)])

        providerSp.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long
            ) { reloadForm() }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        col.addView(labelRow(ctx, "服务商", providerSp))

        edgeNotice = Ui.text(
            ctx,
            "提示：微软 Edge 是第三方非官方免费通道，与微软无关联、未获其授权或背书；仅供个人低频体验，请勿商用、批量或高频调用。商用请改用官方 Azure Speech 或其他合规付费服务。",
            12,
            0xFFB45309.toInt()
        ).apply {
            setPadding(0, Ui.dp(ctx, 6), 0, Ui.dp(ctx, 6))
            visibility = View.GONE
        }
        col.addView(edgeNotice)

        apiKeyInput = EditText(ctx).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "sk-xxxxxxxx（各服务商独立保存）"
        }
        col.addView(labelRow(ctx, "API Key", apiKeyInput))

        modelInput = EditText(ctx).apply { hint = "mimo-v2.5-tts（留空用默认）" }
        col.addView(labelRow(ctx, "模型", modelInput))

        baseUrlInput = EditText(ctx).apply { hint = "https://api.xiaomimimo.com" }
        col.addView(labelRow(ctx, "Base URL", baseUrlInput))

        val fetchBtn = Ui.pill(ctx, "拉取模型（验证 Key 连通性）", 0xFF4F6BFF.toInt())
        fetchBtn.setOnClickListener { fetchModels() }
        col.addView(fetchBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 44)).apply {
            topMargin = Ui.dp(ctx, 6)
        })

        voiceSp = Ui.spinner(ctx, TtsStore.voices(TtsStore.provider(ctx)).map { it.second }.toTypedArray(), "")
        col.addView(labelRow(ctx, "发言人", voiceSp))

        styleSp = Ui.spinner(ctx, TtsStore.styles().map { it.second }.toTypedArray(), "默认")
        col.addView(labelRow(ctx, "性格/风格预设", styleSp))

        formatSp = Ui.spinner(ctx, arrayOf("wav", "mp3"), TtsStore.format(ctx))
        col.addView(labelRow(ctx, "输出格式", formatSp))

        val autoPlaySw = Switch(ctx).apply { isChecked = TtsStore.autoPlay(ctx) }
        col.addView(switchRow(ctx, "自动播放", "关 = 合成完不自动播，可手动播放", autoPlaySw))

        keepDaysInput = EditText(ctx).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(TtsStore.keepDays(ctx).toString())
        }
        col.addView(labelRow(ctx, "文件保留天数", keepDaysInput))

        val aiDecideSw = Switch(ctx).apply { isChecked = TtsStore.aiDecide(ctx) }
        col.addView(switchRow(ctx, "AI 自选发言人/风格", "开 = AI 可自行决定音色/风格；关 = 用户指定，AI 改音色无效", aiDecideSw))

        val saveBtn = Ui.pill(ctx, "保存设置", 0xFF3B82F6.toInt())
        saveBtn.setOnClickListener {
            save(ctx, enabledSw, autoPlaySw, aiDecideSw)
        }
        col.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 48)).apply {
            topMargin = Ui.dp(ctx, 16)
        })

        reloadForm()
        return root
    }

    private fun reloadForm() {
        val ctx = requireContext()

        val p = if (::providerSp.isInitialized) curProviderId() else TtsStore.provider(ctx)
        apiKeyInput.setText(TtsStore.apiKey(ctx, p))
        modelInput.setText(TtsStore.model(ctx, p))
        baseUrlInput.setText(TtsStore.baseUrl(ctx, p).ifBlank {
            when (p) { "openai" -> "https://api.openai.com"; "edge" -> ""; else -> "https://api.xiaomimimo.com" }
        })

        val isEdge = (p == "edge")
        if (::edgeNotice.isInitialized) edgeNotice.visibility = if (isEdge) View.VISIBLE else View.GONE
        apiKeyInput.isEnabled = !isEdge
        modelInput.isEnabled = !isEdge
        baseUrlInput.isEnabled = !isEdge
        if (isEdge) {
            apiKeyInput.setText("")
            apiKeyInput.hint = "Edge 无需 API Key"
            modelInput.hint = "Edge 无需模型"
            baseUrlInput.hint = "Edge 内置地址，无需填写"
        } else {
            apiKeyInput.hint = "sk-xxxxxxxx（各服务商独立保存）"
            modelInput.hint = "mimo-v2.5-tts（留空用默认）"
            baseUrlInput.hint = "https://api.xiaomimimo.com"
        }
        val voices = TtsStore.voices(p).map { it.second }.toTypedArray()
        val cur = TtsStore.voice(ctx, p)
        val vIdx = TtsStore.voices(p).indexOfFirst { it.first == cur }.coerceAtLeast(0)
        voiceSp.adapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, voices)
        voiceSp.setSelection(vIdx)
        val styles = TtsStore.styles().map { it.second }.toTypedArray()
        val sIdx = TtsStore.styles().indexOfFirst { it.first == TtsStore.style(ctx, p) }.coerceAtLeast(0)
        styleSp.adapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, styles)
        styleSp.setSelection(sIdx)
    }

    private fun curProviderId(): String =
        providerIds.getOrElse(providerSp.selectedItemPosition) { "edge" }

    private fun save(ctx: Context, enabledSw: Switch, autoPlaySw: Switch, aiDecideSw: Switch) {
        val p = curProviderId()
        TtsStore.setProvider(ctx, p)
        TtsStore.setEnabled(ctx, enabledSw.isChecked)
        TtsStore.setApiKey(ctx, apiKeyInput.text.toString().trim(), p)
        TtsStore.setModel(ctx, modelInput.text.toString().trim(), p)
        TtsStore.setBaseUrl(ctx, baseUrlInput.text.toString().trim(), p)
        val vIdx = voiceSp.selectedItemPosition.coerceAtLeast(0)
        TtsStore.setVoice(ctx, TtsStore.voices(p)[vIdx].first, p)
        val sIdx = styleSp.selectedItemPosition.coerceAtLeast(0)
        TtsStore.setStyle(ctx, TtsStore.styles()[sIdx].first, p)
        TtsStore.setFormat(ctx, formatSp.selectedItem.toString())
        TtsStore.setAutoPlay(ctx, autoPlaySw.isChecked)
        TtsStore.setAiDecide(ctx, aiDecideSw.isChecked)
        keepDaysInput.text.toString().toIntOrNull()?.let { TtsStore.setKeepDays(ctx, it) }
        Toast.makeText(ctx, "已保存（重启后仍生效）", Toast.LENGTH_SHORT).show()
        (activity as? AppCompatActivity)?.supportActionBar?.title = "语音合成"
    }

    private fun fetchModels() {
        val ctx = requireContext()
        val p = curProviderId()

        if (p == "edge") {
            Toast.makeText(ctx, "Edge 服务商无需拉取模型", Toast.LENGTH_SHORT).show()
            return
        }
        val key = apiKeyInput.text.toString().trim()
        if (key.isBlank()) { Toast.makeText(ctx, "请先填写 API Key", Toast.LENGTH_SHORT).show(); return }
        val base = baseUrlInput.text.toString().trim().ifBlank {
            if (p == "openai") "https://api.openai.com" else "https://api.xiaomimimo.com"
        }
        Toast.makeText(ctx, "正在验证 Key 并拉取模型…", Toast.LENGTH_SHORT).show()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val req = Request.Builder()
                    .url("$base/v1/models")
                    .header("Authorization", "Bearer $key")
                    .header("api-key", key)
                    .get()
                    .build()
                val resp = com.autopilot.app.tts.TtsHttp.client.newCall(req).execute()
                val code = resp.code
                val body = resp.body?.string().orEmpty()
                withContext(Dispatchers.Main) {
                    if (code == 200) {
                        val models = try {
                            val arr = JSONObject(body).optJSONArray("data")
                            if (arr != null) (0 until arr.length()).map { arr.getJSONObject(it).optString("id") }
                                .filter { it.isNotBlank() }.take(20) else emptyList()
                        } catch (_: Exception) { emptyList() }
                        Toast.makeText(ctx,
                            "密钥有效 ✓ 模型列表：" + (if (models.isEmpty()) "（接口未返回具体模型）" else models.joinToString("、")),
                            Toast.LENGTH_LONG).show()
                    } else if (code == 401) {
                        Toast.makeText(ctx, "密钥无效（401）", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(ctx, "网络不通（HTTP $code）", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(ctx, "网络不通：${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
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
