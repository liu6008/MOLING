package com.autopilot.app.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.autopilot.app.R
import com.autopilot.app.ai.LlmClient
import com.autopilot.app.data.ModelConfig
import com.autopilot.app.data.Store
import com.autopilot.app.util.Crypto
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class ModelEditActivity : AppCompatActivity() {

    private var editingId: String = ""
    private var originalEncKey: String = ""
    private var pendingPlainKey: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_model_edit)

        val modelJson = intent.getStringExtra("model_json")
        val cfg = if (modelJson != null) fromJson(JSONObject(modelJson)) else ModelConfig().apply { id = Store.newId() }
        editingId = cfg.id
        originalEncKey = cfg.apiKey

        findViewById<TextInputEditText>(R.id.et_name).setText(cfg.name)
        findViewById<TextInputEditText>(R.id.et_base).setText(cfg.baseUrl)
        findViewById<TextInputEditText>(R.id.et_model).setText(cfg.model)
        findViewById<TextInputEditText>(R.id.et_temp).setText(cfg.temperature.toString())
        findViewById<TextInputEditText>(R.id.et_tokens).setText(cfg.maxTokens.toString())
        findViewById<TextInputEditText>(R.id.et_path).setText(cfg.customPath)
        findViewById<TextInputEditText>(R.id.et_headers).setText(cfg.extraHeaders)

        lifecycleScope.launch(Dispatchers.IO) {
            val key = Crypto.decrypt(cfg.apiKey)
            withContext(Dispatchers.Main) {
                findViewById<TextInputEditText>(R.id.et_key).setText(key)
            }
        }
        setupPresets()

        findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_test).setOnClickListener {
            val c = collectConfig()
            if (c.baseUrl.isBlank() || c.model.isBlank()) {
                toast("请先填写 API 地址和模型标识"); return@setOnClickListener
            }
            toast("正在测试连接…")
            lifecycleScope.launch(Dispatchers.IO) {
                val (ok, msg) = LlmClient.testConnection(c)
                withContext(Dispatchers.Main) {
                    if (ok) toast("测试成功: $msg") else toast("测试失败: $msg")
                }
            }
        }

        findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_save).setOnClickListener {
            val c = collectConfig()
            if (c.name.isBlank()) { toast("请填写模型名称"); return@setOnClickListener }
            if (c.baseUrl.isBlank()) { toast("请填写 API 地址"); return@setOnClickListener }

            findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_save).isEnabled = false
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val finalCfg = encryptPending(c)
                    val list = Store.getModels().toMutableList()
                    val idx = list.indexOfFirst { it.id == editingId }
                    if (idx >= 0) list[idx] = finalCfg else list.add(finalCfg)
                    Store.saveModels(list)
                    Store.setLastModel(finalCfg.id)
                    withContext(Dispatchers.Main) { toast("已保存"); finish() }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) { toast("保存失败: ${e.message}") }
                }
            }
        }
    }

    private fun collectConfig(): ModelConfig {
        val c = ModelConfig().apply {
            id = editingId
            name = findViewById<TextInputEditText>(R.id.et_name).text?.toString()?.trim().orEmpty()
            baseUrl = findViewById<TextInputEditText>(R.id.et_base).text?.toString()?.trim().orEmpty()
            model = findViewById<TextInputEditText>(R.id.et_model).text?.toString()?.trim().orEmpty()
            customPath = findViewById<TextInputEditText>(R.id.et_path).text?.toString()?.trim().orEmpty()
            extraHeaders = findViewById<TextInputEditText>(R.id.et_headers).text?.toString()?.trim().orEmpty()
            temperature = findViewById<TextInputEditText>(R.id.et_temp).text?.toString()?.trim()
                ?.toDoubleOrNull()?.coerceIn(0.0, 2.0) ?: 0.7
            maxTokens = findViewById<TextInputEditText>(R.id.et_tokens).text?.toString()?.trim()
                ?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            tested = Store.getModel(editingId)?.tested ?: false

            val newKey = findViewById<TextInputEditText>(R.id.et_key).text?.toString().orEmpty()
            pendingPlainKey = if (newKey.isNotEmpty()) newKey else null
            apiKey = originalEncKey
        }
        return c
    }

    private fun encryptPending(c: ModelConfig): ModelConfig {
        val plain = pendingPlainKey
        if (!plain.isNullOrEmpty()) c.apiKey = Crypto.encrypt(plain)
        return c
    }

    private fun fromJson(o: JSONObject): ModelConfig = ModelConfig().apply {
        id = o.optString("id"); name = o.optString("name"); baseUrl = o.optString("baseUrl")
        apiKey = o.optString("apiKey"); model = o.optString("model")
        temperature = o.optDouble("temperature", 0.7); maxTokens = o.optInt("maxTokens", 0)
        topP = o.optDouble("topP", 1.0); extraHeaders = o.optString("extraHeaders")
        customPath = o.optString("customPath"); tested = o.optBoolean("tested"); note = o.optString("note")
    }

    private fun setupPresets() {
        val bar = findViewById<android.widget.LinearLayout>(R.id.preset_bar) ?: return
        val presets = listOf(
            Preset("DeepSeek-Flash", "https://api.deepseek.com", "deepseek-flash", "支持识图+深度思考（官方推荐）"),
            Preset("DeepSeek-V4-Pro", "https://api.deepseek.com", "deepseek-v4-pro", "更强推理（官方 Pro）"),
            Preset("OpenAI-GPT4o", "https://api.openai.com/v1", "gpt-4o", "支持识图"),
            Preset("Claude", "https://api.anthropic.com", "claude-3-5-sonnet-20241022", "Anthropic 官方"),
            Preset("通义千问VL", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-vl-plus", "支持识图"),
            Preset("智谱GLM-4V", "https://open.bigmodel.cn/api/paas/v4", "glm-4v-plus", "支持识图"),
            Preset("Ollama本地", "http://10.0.2.2:11434/v1", "llama3.2", "本地模型")
        )
        val density = resources.displayMetrics.density
        for (p in presets) {
            val name = p.name; val url = p.url; val model = p.model; val note = p.note
            val btn = com.google.android.material.button.MaterialButton(this).apply {
                text = name
                textSize = 12f
                setPadding((12 * density).toInt(), 0, (12 * density).toInt(), 0)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    (36 * density).toInt()
                ).apply { marginEnd = (8 * density).toInt() }
                setOnClickListener {
                    try {
                        findViewById<TextInputEditText>(R.id.et_name).setText(name)
                        findViewById<TextInputEditText>(R.id.et_base).setText(url)
                        findViewById<TextInputEditText>(R.id.et_model).setText(model)
                        toast("已填充 $name（$note）")
                    } catch (e: Exception) {
                        toast("填充失败: ${e.message}")
                    }
                }
            }
            bar.addView(btn)
        }
    }

    private data class Preset(val name: String, val url: String, val model: String, val note: String)

    private fun toast(s: String) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    }
}
