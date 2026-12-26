package com.autopilot.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.core.DeepSeekApi
import com.autopilot.app.data.Store
import com.autopilot.app.tools.ToolRegistry
import com.autopilot.app.util.Crypto
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class TestLabActivity : AppCompatActivity() {

    private var toolCountTv: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ToolRegistry.init()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(this@TestLabActivity))
        }

        root.addView(Ui.text(this, "实验室", 20, bold = true).apply {
            setPadding(Ui.dp(this@TestLabActivity, 20), Ui.dp(this@TestLabActivity, 20),
                Ui.dp(this@TestLabActivity, 20), Ui.dp(this@TestLabActivity, 2))
        })
        root.addView(Ui.text(this, "实验、调试与排障入口，默认均为推荐状态，普通使用无需改动。", 12,
            Ui.textColor(this, true)).apply {
            setPadding(Ui.dp(this@TestLabActivity, 20), 0,
                Ui.dp(this@TestLabActivity, 20), Ui.dp(this@TestLabActivity, 8))
        })

        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        box.addView(Ui.sectionTitle(this, "功能开关"))
        val funcCard = Ui.card(this)
        val lazySw = Switch(this).apply { isChecked = Store.isLazyTools() }
        lazySw.setOnCheckedChangeListener { _, b -> Store.setLazyTools(b) }
        funcCard.addView(switchRowWithDesc("工具按需加载（Tool Search）",
            "默认开启。开启后模型初始只看到 6 个核心工具和检索入口，需要其他能力时调用 tool__search，命中后只注入最相关的 3-5 个完整工具定义；已加载工具本次对话可复用。这样比全量注入省大量 token，也比旧版“发空壳工具”更彻底。切换后对下一条消息生效。",
            lazySw))
        box.addView(funcCard)

        box.addView(Ui.sectionTitle(this, "工具与实验"))
        val toolCard = Ui.card(this, padding = 6)
        val row = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@TestLabActivity, 10), Ui.dp(this@TestLabActivity, 10),
                Ui.dp(this@TestLabActivity, 10), Ui.dp(this@TestLabActivity, 10))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, "工具启用管理", 15, bold = true))
        toolCountTv = Ui.text(this, "", 12, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@TestLabActivity, 2), 0, 0)
        }
        col.addView(toolCountTv)
        row.addView(col)
        row.addView(Ui.text(this, "›", 22, Ui.textColor(this, true)))
        row.setOnClickListener { startActivity(Intent(this, ToolToggleActivity::class.java)) }
        toolCard.addView(row)
        toolCard.addView(divider())
        toolCard.addView(settingRow("插件中心", "导入 / 启用 / 禁用 / 删除 JS 插件，为 MOLING 增加自定义工具") {
            startActivity(Intent(this, PluginCenterActivity::class.java))
        })
        box.addView(toolCard)

        box.addView(Ui.sectionTitle(this, "JS 引擎（双引擎）"))
        val engineCard = Ui.card(this, padding = 6)
        val engineAuto = Store.jsEngineAuto()
        val engineDesc = if (engineAuto)
            "AI 自选模式 · AI 可通过 sys.js_engine 工具自行切换引擎" else
            "当前：${if (Store.jsEngineChoice() == "quickjs") "QuickJS（现代）" else "Rhino（标准，默认）"} · 点击进入设置页"
        engineCard.addView(settingRow("JS 引擎设置", engineDesc) {
            startActivity(Intent(this, JsEngineActivity::class.java))
        })
        box.addView(engineCard)

        box.addView(Ui.sectionTitle(this, "仅聊天（陪伴模式）"))
        val chatCard = Ui.card(this, padding = 6)
        chatCard.addView(settingRow("仅聊天设置",
            "开启后 AI 只聊天不干活，走独立提示词；关闭后与现在完全一致。可进阶开放部分工具给 AI。") {
            startActivity(Intent(this, ChatOnlyActivity::class.java))
        })
        box.addView(chatCard)

        box.addView(Ui.sectionTitle(this, "DeepSeek 调试"))
        val dsCard = Ui.card(this, padding = 6)
        dsCard.addView(settingRow("DeepSeek 余额", "查询 DeepSeek 官方账户余额（可用/充值）") { showBalance() })
        dsCard.addView(divider())
        dsCard.addView(settingRow("DeepSeek 单次查询", "不进对话，单次直连问一句，便于排查模型连通性") { showChatOnce() })
        box.addView(dsCard)

        scroll.addView(box)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refreshCount()
    }

    private fun refreshCount() {
        val total = ToolRegistry.all().size
        val disabled = Store.getDisabledTools().size
        toolCountTv?.text = "当前 $total 个工具中 ${total - disabled} 个对 AI 可见" +
            if (disabled > 0) "（已禁用 $disabled 个）" else "（默认全部开启）"
    }

    private fun loadDsKey(): String = try {
        getSharedPreferences("ds_prefs", 0).getString("ds_deepseek_key", "")?.let {
            if (it.isBlank()) "" else Crypto.decrypt(it)
        } ?: ""
    } catch (_: Exception) { "" }

    private fun saveDsKey(key: String) {
        try {
            getSharedPreferences("ds_prefs", 0).edit()
                .putString("ds_deepseek_key", Crypto.encrypt(key)).apply()
        } catch (_: Exception) { }
    }

    private fun keyField(): EditText = EditText(this).apply {
        hint = "DeepSeek API Key（仅本地加密保存）"
        setText(loadDsKey())
        setPadding(40, 24, 40, 24)
    }

    private fun showBalance() {
        val keyInput = keyField()
        val result = Ui.text(this, "输入 Key 后点「查询余额」", 13, Ui.textColor(this, true))
        val btn = MaterialButton(this).apply { text = "查询余额" }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(keyInput); box.addView(btn); box.addView(result)
        val dialog = MaterialAlertDialogBuilder(this).setTitle("DeepSeek 余额")
            .setView(box).setPositiveButton("关闭", null).create()
        btn.setOnClickListener {
            val key = keyInput.text.toString().trim()
            if (key.isBlank()) { result.text = "请先输入 API Key"; return@setOnClickListener }
            saveDsKey(key); result.text = "查询中…"; btn.isEnabled = false
            Thread {
                val (ok, text) = DeepSeekApi.fetchBalance(key)
                runOnUiThread { result.text = if (ok) "✅ $text" else "❌ $text"; btn.isEnabled = true }
            }.start()
        }
        dialog.show()
    }

    private fun showChatOnce() {
        val keyInput = keyField()
        var model = "deepseek-chat"
        val modelRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bChat = Button(this).apply { text = "deepseek-chat"; isAllCaps = false }
        val bReason = Button(this).apply { text = "deepseek-reasoner"; isAllCaps = false }
        modelRow.addView(bChat, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        modelRow.addView(bReason, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        fun paint() {
            bChat.alpha = if (model == "deepseek-chat") 1f else 0.5f
            bReason.alpha = if (model == "deepseek-reasoner") 1f else 0.5f
        }
        bChat.setOnClickListener { model = "deepseek-chat"; paint() }
        bReason.setOnClickListener { model = "deepseek-reasoner"; paint() }; paint()
        val thinkBox = CheckBox(this).apply { text = "深度思考（thinking）"; isChecked = true }
        val promptInput = EditText(this).apply {
            hint = "输入要问的问题…"; minLines = 2; setPadding(40, 24, 40, 24)
        }
        val result = Ui.text(this, "输入问题后点「发送」", 13, Ui.textColor(this, true))
        val btn = MaterialButton(this).apply { text = "发送" }
        val sc = ScrollView(this)
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        inner.addView(keyInput); inner.addView(modelRow); inner.addView(thinkBox)
        inner.addView(promptInput); inner.addView(btn); inner.addView(result)
        sc.addView(inner)
        val dialog = MaterialAlertDialogBuilder(this).setTitle("DeepSeek 单次查询")
            .setView(sc).setPositiveButton("关闭", null).create()
        btn.setOnClickListener {
            val key = keyInput.text.toString().trim()
            val prompt = promptInput.text.toString().trim()
            if (key.isBlank()) { result.text = "请先输入 API Key"; return@setOnClickListener }
            if (prompt.isBlank()) { result.text = "请先输入问题"; return@setOnClickListener }
            saveDsKey(key); result.text = "思考中…"; btn.isEnabled = false
            Thread {
                val (ok, text) = DeepSeekApi.chatOnce(key, model, prompt, thinkBox.isChecked)
                runOnUiThread { result.text = if (ok) text else "❌ $text"; btn.isEnabled = true }
            }.start()
        }
        dialog.show()
    }

    private fun settingRow(title: String, sub: String, onClick: () -> Unit): View {
        val row = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@TestLabActivity, 10), Ui.dp(this@TestLabActivity, 10),
                Ui.dp(this@TestLabActivity, 10), Ui.dp(this@TestLabActivity, 10))
            isClickable = true
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, title, 15, bold = true))
        col.addView(Ui.text(this, sub, 12, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@TestLabActivity, 2), Ui.dp(this@TestLabActivity, 6), 0)
        })
        row.addView(col)
        row.addView(Ui.text(this, "›", 22, Ui.textColor(this, true)))
        return row
    }

    private fun switchRowWithDesc(title: String, desc: String, sw: Switch): View {
        val row = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@TestLabActivity, 10), Ui.dp(this@TestLabActivity, 8),
                Ui.dp(this@TestLabActivity, 10), Ui.dp(this@TestLabActivity, 8))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, title, 15, bold = true))
        col.addView(Ui.text(this, desc, 12, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@TestLabActivity, 2), Ui.dp(this@TestLabActivity, 6), 0)
        })
        row.addView(col)
        row.addView(sw)
        return row
    }

    private fun divider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        setBackgroundColor(0x22000000)
    }
}
