package com.autopilot.app.ui

import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.autopilot.app.data.ApiSkills
import com.autopilot.app.data.SkillConfig
import com.autopilot.app.data.SkillStore
import com.autopilot.app.tts.TtsHttp
import com.autopilot.app.tts.TtsStore
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class ApiSkillEditActivity : AppCompatActivity() {

    private companion object {

        const val PASSWORD_INPUT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    private val skill: String by lazy { intent.getStringExtra("skill") ?: ApiSkills.SEARCH }
    private var cfg: SkillConfig = SkillConfig()
    private var plainKey: String = ""

    private lateinit var etName: TextInputEditText
    private lateinit var etBase: TextInputEditText
    private lateinit var etKey: TextInputEditText
    private lateinit var etModel: TextInputEditText

    private var vendorSp: Spinner? = null
    private var voiceSp: Spinner? = null
    private var purposeSp: Spinner? = null
    private var countInput: TextInputEditText? = null
    private var contentSw: Switch? = null
    private var streamSw: Switch? = null

    private var initVendor = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("cfg_id") ?: ""
        val vendorIdx = intent.getIntExtra("vendor", 0)
        cfg = SkillStore.list(this, skill).firstOrNull { it.id == id }
            ?: SkillStore.defaultOf(skill, vendorIdx).apply { if (id.isNotBlank()) this.id = id }
        setContentView(buildUi())

        lifecycleScope.launch(Dispatchers.IO) {
            val k = SkillStore.decrypt(cfg.apiKey)
            withContext(Dispatchers.Main) {
                plainKey = k
                etKey.setText(k)
            }
        }
    }

    private fun buildUi(): ScrollView {
        val ctx = this
        val def = ApiSkills.def(skill)

        val scroll = ScrollView(ctx)
        val ll = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 20), Ui.dp(ctx, 20), Ui.dp(ctx, 28))
            setBackgroundColor(Ui.bgColor(ctx))
        }

        ll.addView(Ui.text(ctx, "‹ 返回", 15, Ui.textColor(ctx, true)).apply {
            setPadding(0, 0, 0, Ui.dp(ctx, 8))
            setOnClickListener { finish() }
        })

        ll.addView(Ui.text(ctx, "${def.name} · 配置", 22, bold = true))
        ll.addView(Ui.text(ctx, def.price, 12, Ui.textColor(ctx, true)).apply {
            setPadding(0, Ui.dp(ctx, 3), 0, Ui.dp(ctx, 10))
        })

        val vs = SkillStore.vendors(skill)
        initVendor = initVendorIdx(vs)
        ll.addView(label("服务商"))
        vendorSp = Ui.spinner(ctx, vs.map { it.label }.toTypedArray(), vs[initVendor].label).apply {
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?, view: android.view.View?,
                    position: Int, id: Long
                ) {
                    if (position == initVendor) return
                    initVendor = position
                    applyVendor(vs[position])
                }
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            }
            ll.addView(this, matchWidth())
        }

        etName = field(ll, "配置名称", cfg.name, InputType.TYPE_CLASS_TEXT)
        etBase = field(
            ll,
            if (skill == ApiSkills.TTS) "API 地址（留空用服务商默认）" else "API 地址 (Base URL)",
            cfg.baseUrl, InputType.TYPE_TEXT_VARIATION_URI
        )
        if (skill != ApiSkills.TTS) {
            val preview = Ui.text(ctx, "", 11, Ui.textColor(ctx, true)).apply {
                setPadding(0, 0, 0, Ui.dp(ctx, 6))
            }
            ll.addView(preview)
            val refresh = {
                val b = SkillStore.normalizeBase(etBase.text?.toString().orEmpty())
                preview.text = "实际请求：$b${def.endpoint}"
            }
            etBase.doAfterTextChanged { refresh() }
            refresh()
        }

        etKey = field(
            ll,
            if (skill == ApiSkills.TTS) "API 密钥（Edge 免密钥，留空即可）" else "API 密钥（加密存储）",
            "", PASSWORD_INPUT
        )
        etModel = field(ll, def.modelHint, cfg.model, InputType.TYPE_CLASS_TEXT)

        when (skill) {
            ApiSkills.TTS -> buildTtsFields(ll)
            ApiSkills.SEARCH -> buildSearchFields(ll)
            ApiSkills.OCR -> buildOcrFields(ll)
            else -> Unit
        }

        val btnRow = Ui.hRow(ctx).apply {
            setPadding(0, Ui.dp(ctx, 22), 0, 0)
        }
        val btnTest = MaterialButton(ctx).apply {
            text = if (skill == ApiSkills.OCR) "说明" else "测试"
            setOnClickListener { test() }
        }
        val btnSave = MaterialButton(ctx).apply {
            text = "保存"
            setOnClickListener { save() }
        }
        btnRow.addView(btnTest, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(0, 0, Ui.dp(ctx, 8), 0)
        })
        btnRow.addView(btnSave, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(Ui.dp(ctx, 8), 0, 0, 0)
        })
        ll.addView(btnRow)

        scroll.addView(ll)
        return scroll
    }

    private fun initVendorIdx(vs: List<SkillStore.Vendor>): Int {
        val base = cfg.baseUrl.trimEnd('/')
        if (skill == ApiSkills.TTS) {
            val p = cfg.providerOf().ifBlank { "edge" }
            vs.indexOfFirst { it.id == p && it.baseUrl.isNotBlank() && it.baseUrl.trimEnd('/') == base }
                .takeIf { it >= 0 }?.let { return it }
            vs.indexOfFirst { it.id == p }.takeIf { it >= 0 }?.let { return it }
            return 0
        }
        vs.indexOfFirst { it.baseUrl.isNotBlank() && it.baseUrl.trimEnd('/') == base }
            .takeIf { it >= 0 }?.let { return it }
        return if (base.isBlank()) vs.size - 1 else vs.size - 1
    }

    private fun applyVendor(v: SkillStore.Vendor) {
        etBase.setText(v.baseUrl)
        etModel.setText(v.model)
        if (skill == ApiSkills.TTS) {
            rebuildVoices(v.id, v.voice)
            streamSw?.isChecked = (v.id == "edge")
        }
        if (etName.text?.toString().isNullOrBlank() || SkillStore.vendors(skill).any { it.label == etName.text?.toString() }) {
            etName.setText(v.label)
        }
    }

    private fun rebuildVoices(provider: String, keepVoice: String) {
        val ctx = this
        val list = TtsStore.voices(provider)
        val names = list.map { it.second }.toTypedArray()
        voiceSp?.adapter = android.widget.ArrayAdapter(
            ctx, android.R.layout.simple_spinner_dropdown_item, names
        )
        val idx = list.indexOfFirst { it.first == keepVoice }.coerceAtLeast(0)
        voiceSp?.setSelection(idx)
        cfg.voice = list.getOrNull(idx)?.first ?: keepVoice
    }

    private fun buildTtsFields(ll: LinearLayout) {
        val ctx = this
        val provider = cfg.providerOf().ifBlank { "edge" }
        val extra = cfg.extraJson()

        ll.addView(label("音色"))
        val list = TtsStore.voices(provider)
        voiceSp = Ui.spinner(ctx, list.map { it.second }.toTypedArray(),
            list.firstOrNull { it.first == cfg.voice }?.second ?: list.first().second).apply {
            ll.addView(this, matchWidth())
        }

        streamSw = Switch(ctx).apply {
            text = "是否启用流式输出（边合成边播放）"
            textSize = 14f
            isChecked = extra.optBoolean("stream", provider == "edge")
            setPadding(0, Ui.dp(ctx, 12), 0, 0)
        }
        ll.addView(streamSw)
        ll.addView(Ui.text(
            ctx,
            "开启后：微软 Edge / DeepSeek 边接收音频边朗读，速度更快；关闭则合成完整音频后再播放。\n" +
                    "讯飞密钥请按 AppId|APIKey|APISecret 填写；OpenAI 兼容/中转填写服务商给你的 Key 即可。",
            11, Ui.textColor(ctx, true)
        ).apply { setPadding(0, Ui.dp(ctx, 4), 0, 0) })
    }

    private fun buildSearchFields(ll: LinearLayout) {
        val ctx = this
        val extra = cfg.extraJson()
        ll.addView(label("返回条数（1~50）"))
        countInput = numberField(ll, extra.optString("count", "10"))
        contentSw = Switch(ctx).apply {
            text = "同时返回网页正文（更耗流量）"
            textSize = 14f
            isChecked = extra.optBoolean("need_content", false)
            setPadding(0, Ui.dp(ctx, 10), 0, 0)
        }
        ll.addView(contentSw)
    }

    private fun buildOcrFields(ll: LinearLayout) {
        val ctx = this
        val extra = cfg.extraJson()
        ll.addView(label("识别模式"))
        purposeSp = Ui.spinner(
            ctx,
            arrayOf("text_recognition（纯文本提取）", "rich_layout_recognition（逐页版面解析）"),
            if (extra.optString("purpose", "text_recognition") == "rich_layout_recognition")
                "rich_layout_recognition（逐页版面解析）" else "text_recognition（纯文本提取）"
        ).apply { ll.addView(this, matchWidth()) }
    }

    private fun field(parent: LinearLayout, hint: String, value: String, inputType: Int): TextInputEditText {
        val ctx = this
        val til = TextInputLayout(ctx).apply {
            this.hint = hint
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4))
        }
        val et = TextInputEditText(ctx).apply {
            this.inputType = inputType
            setText(value)
            if (inputType == PASSWORD_INPUT) {

                setSingleLine(true)
                transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
            }
        }
        if (inputType == PASSWORD_INPUT) {
            til.endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        }
        til.addView(et)
        parent.addView(til, matchWidth())
        return et
    }

    private fun numberField(parent: LinearLayout, value: String): TextInputEditText {
        val ctx = this
        val til = TextInputLayout(ctx).apply {
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val et = TextInputEditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(value)
        }
        til.addView(et)
        parent.addView(til, matchWidth())
        return et
    }

    private fun label(s: String) = Ui.text(this, s, 12, Ui.textColor(this, true)).apply {
        setPadding(0, Ui.dp(this@ApiSkillEditActivity, 12), 0, Ui.dp(this@ApiSkillEditActivity, 2))
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)

    private fun collect(): SkillConfig {
        val c = cfg.copy()
        c.skill = skill
        c.name = etName.text?.toString()?.trim().orEmpty()

        val rawBase = etBase.text?.toString()?.trim().orEmpty()
        c.baseUrl = if (rawBase.isBlank()) "" else SkillStore.normalizeBase(rawBase)
        c.model = etModel.text?.toString()?.trim().orEmpty()
        val newKey = etKey.text?.toString()?.trim().orEmpty()

        c.apiKey = if (newKey == plainKey) cfg.apiKey else SkillStore.encrypt(newKey)

        val extra = JSONObject()
        when (skill) {
            ApiSkills.TTS -> {
                val v = SkillStore.vendors(skill).getOrNull(vendorSp?.selectedItemPosition ?: initVendor)
                val provider = v?.id ?: "edge"
                extra.put("provider", provider)
                val voices = TtsStore.voices(provider)
                val idx = voiceSp?.selectedItemPosition ?: 0
                c.voice = voices.getOrNull(idx)?.first ?: ""
                extra.put("format", if (provider == "edge" || provider == "mimo") "mp3" else "wav")
                extra.put("stream", streamSw?.isChecked ?: (provider == "edge"))
            }
            ApiSkills.SEARCH -> {
                extra.put("count", countInput?.text?.toString()?.toIntOrNull()?.coerceIn(1, 50) ?: 10)
                extra.put("need_content", contentSw?.isChecked ?: false)
            }
            ApiSkills.OCR -> {
                val sel = purposeSp?.selectedItem?.toString() ?: "text_recognition"
                extra.put("purpose", if (sel.startsWith("rich")) "rich_layout_recognition" else "text_recognition")
            }
        }
        c.extra = if (extra.length() == 0) "" else extra.toString()
        return c
    }

    private fun save() {
        val c = collect()
        if (c.name.isBlank()) {
            toast("请填写配置名称")
            return
        }
        SkillStore.upsert(this, c)

        if (skill == ApiSkills.TTS) {
            TtsStore.setEnabled(this, true)
            val p = c.providerOf().ifBlank { "edge" }
            TtsStore.setProvider(this, p)
            TtsStore.setStream(this, c.extraJson().optBoolean("stream", p == "edge"), p)
        }
        toast("已保存")
        finish()
    }

    private fun test() {
        if (skill == ApiSkills.OCR) {
            toast("文档识别需要指定文件，请到聊天里用 ocr.scan 实测")
            return
        }
        val c = collect()
        val key = SkillStore.decrypt(c.apiKey)
        if (key.isBlank() && c.providerOf() != "edge") {
            toast("请先填写 API 密钥")
            return
        }
        toast("正在测试…")
        lifecycleScope.launch(Dispatchers.IO) {
            val (ok, msg) = runTest(c, key)
            withContext(Dispatchers.Main) {
                if (ok) {
                    val saved = c.copy(tested = true)
                    SkillStore.upsert(this@ApiSkillEditActivity, saved)
                    cfg = saved
                }
                toast(if (ok) "测试成功：$msg" else "测试失败：$msg")
            }
        }
    }

    private suspend fun runTest(c: SkillConfig, key: String): Pair<Boolean, String> {
        val base = c.baseUrl.ifBlank { "https://api.deepseek.com" }.trimEnd('/')
        return try {
            when (skill) {
                ApiSkills.SEARCH -> {
                    val body = JSONObject().put("query", "DeepSeek").put("count", 1)
                    val req = Request.Builder().url("$base/v1/tools/search")
                        .header("Authorization", "Bearer $key")
                        .header("Content-Type", "application/json")
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    val resp = TtsHttp.client.newCall(req).execute()
                    val raw = resp.body?.string().orEmpty()
                    when (resp.code) {
                        200 -> true to "接口可用"
                        401 -> false to "密钥无效（401）"
                        402 -> false to "余额不足（402）"
                        else -> false to "HTTP ${resp.code} ${raw.take(120)}"
                    }
                }
                ApiSkills.FETCH -> {
                    val body = JSONObject().put("url", "https://api.deepseek.com")
                    val req = Request.Builder().url("$base/v1/tools/fetch")
                        .header("Authorization", "Bearer $key")
                        .header("Content-Type", "application/json")
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    val resp = TtsHttp.client.newCall(req).execute()
                    when (resp.code) {
                        200 -> true to "抓取可用"
                        401 -> false to "密钥无效（401）"
                        402 -> false to "余额不足（402）"
                        else -> false to "HTTP ${resp.code}"
                    }
                }
                ApiSkills.TTS -> true to "配置已记录，保存后请点击 AI 回复下方的喇叭试听（Edge 为第三方免费通道，仅供个人低频体验）"
                else -> true to "无需测试"
            }
        } catch (e: Exception) {
            false to (e.message ?: "网络异常")
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
