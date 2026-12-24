package com.autopilot.app.ui

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Switch
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.data.Store

class JsEngineActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        setTitle("JS 引擎（双引擎）")
    }

    private fun buildUi(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@JsEngineActivity, 16), Ui.dp(this@JsEngineActivity, 12),
                Ui.dp(this@JsEngineActivity, 16), Ui.dp(this@JsEngineActivity, 24))
        }

        box.addView(Ui.sectionTitle(this, "引擎选择"))
        val autoCard = Ui.card(this, padding = 6)
        val autoSw = Switch(this).apply {
            isChecked = Store.jsEngineAuto()
            setOnCheckedChangeListener { _, on ->
                Store.setJsEngineAuto(on)

                rebuildManualEnabled()
            }
        }
        autoCard.addView(switchRowWithDesc("让 AI 自己选择引擎",
            "开启后 AI 可通过 sys.js_engine 工具自行切换 Rhino / QuickJS；下方的 QuickJS 引擎开关将锁定不可操作。关闭后由你手动选择。",
            autoSw))
        box.addView(autoCard)

        val manualCard = Ui.card(this, padding = 6)
        val manualSw = Switch(this).apply {
            isChecked = Store.jsEngineChoice() == "quickjs"
            setOnCheckedChangeListener { _, on ->
                val next = if (on) "quickjs" else "rhino"
                if (next != Store.jsEngineChoice()) {
                    Store.setJsEngineChoice(next)
                    android.widget.Toast.makeText(
                        this@JsEngineActivity,
                        if (on) "已切换到 QuickJS，下次执行 JS 脚本时生效" else "已切回 Rhino（稳定默认）",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        manualCard.addView(switchRowWithDesc("QuickJS 引擎",
            "开：QuickJS（现代，轻量快速，含 32 位支持，但死循环脚本无法软中断）；关：Rhino（标准，稳定默认，可中断死循环）。切换即时保存，下次执行 JS 脚本时生效，无需重启。",
            manualSw))
        box.addView(manualCard)

        manualSwitch = manualSw
        rebuildManualEnabled()
        return box
    }

    private var manualSwitch: Switch? = null

    private fun rebuildManualEnabled() {
        val sw = manualSwitch ?: return
        val auto = Store.jsEngineAuto()
        sw.isEnabled = !auto
        sw.alpha = if (auto) 0.4f else 1f
    }

    private fun switchRowWithDesc(title: String, desc: String, sw: Switch): LinearLayout {
        val row = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@JsEngineActivity, 10), Ui.dp(this@JsEngineActivity, 8),
                Ui.dp(this@JsEngineActivity, 10), Ui.dp(this@JsEngineActivity, 8))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, title, 15, bold = true))
        col.addView(Ui.text(this, desc, 12, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@JsEngineActivity, 2), Ui.dp(this@JsEngineActivity, 6), 0)
        })
        row.addView(col)
        row.addView(sw)
        return row
    }
}
