package com.autopilot.app.ui

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.data.Store
import com.autopilot.app.tools.ToolRegistry
import com.google.android.material.button.MaterialButton

class ToolToggleActivity : AppCompatActivity() {

    private var countTv: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ToolRegistry.init()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(this@ToolToggleActivity))
        }

        root.addView(Ui.text(this, "工具启用管理", 20, bold = true).apply {
            setPadding(Ui.dp(this@ToolToggleActivity, 20), Ui.dp(this@ToolToggleActivity, 20),
                Ui.dp(this@ToolToggleActivity, 20), Ui.dp(this@ToolToggleActivity, 2))
        })
        root.addView(Ui.text(this,
            "关闭某个工具后，它将不会出现在 AI 的工具列表中，AI 无法调用。默认全部开启，建议仅禁用在你设备上经常出故障的工具。",
            12, Ui.textColor(this, true)).apply {
            setPadding(Ui.dp(this@ToolToggleActivity, 20), 0,
                Ui.dp(this@ToolToggleActivity, 20), Ui.dp(this@ToolToggleActivity, 8))
        })

        val top = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@ToolToggleActivity, 20), 0,
                Ui.dp(this@ToolToggleActivity, 16), Ui.dp(this@ToolToggleActivity, 4))
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        countTv = Ui.text(this, "", 13, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        top.addView(countTv)
        val enableAll = MaterialButton(this).apply { text = "全部开启" }
        enableAll.setOnClickListener {
            Store.setDisabledTools(emptySet())
            Toast.makeText(this, "已全部开启", Toast.LENGTH_SHORT).show()
            recreate()
        }
        top.addView(enableAll)
        root.addView(top)

        val refreshSw = Switch(this).apply {
            isChecked = Store.isToolRefresh()
            setOnCheckedChangeListener { _, on -> Store.setToolRefresh(on) }
        }
        root.addView(switchRowWithDesc("历史对话刷新工具列表",
            "进入历史对话继续聊天时，在发送前告诉 AI 当前可用工具（禁用/启用后历史对话也能感知最新状态）。默认开启；关闭后与旧版一致。", refreshSw))

        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val tools = ToolRegistry.all()
        val categories = tools.map { it.category }.distinct()
        for (cat in categories) {
            box.addView(Ui.sectionTitle(this, cat))
            val card = Ui.card(this, padding = 6)
            val list = tools.filter { it.category == cat }
            list.forEachIndexed { idx, t ->
                val sw = Switch(this).apply {
                    isChecked = !Store.isToolDisabled(t.id)
                    setOnCheckedChangeListener { _, enabled ->
                        Store.setToolDisabled(t.id, !enabled)
                        refreshCount()
                    }
                }
                card.addView(toolRow(t.name, t.id + " · " + t.desc, sw))
                if (idx != list.lastIndex) card.addView(divider())
            }
            box.addView(card)
        }

        scroll.addView(box)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        refreshCount()
    }

    private fun refreshCount() {
        val total = ToolRegistry.all().size
        val disabled = Store.getDisabledTools().size
        countTv?.text = "${total - disabled} / $total 可见"
    }

    private fun switchRowWithDesc(title: String, sub: String, sw: Switch): View {
        val row = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@ToolToggleActivity, 10), Ui.dp(this@ToolToggleActivity, 8),
                Ui.dp(this@ToolToggleActivity, 10), Ui.dp(this@ToolToggleActivity, 8))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, title, 15, bold = true))
        col.addView(Ui.text(this, sub, 11, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@ToolToggleActivity, 2),
                Ui.dp(this@ToolToggleActivity, 6), 0)
            maxLines = 3
        })
        row.addView(col)
        row.addView(sw)
        return row
    }

    private fun toolRow(title: String, sub: String, sw: Switch): View {
        val row = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@ToolToggleActivity, 10), Ui.dp(this@ToolToggleActivity, 8),
                Ui.dp(this@ToolToggleActivity, 10), Ui.dp(this@ToolToggleActivity, 8))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, title, 15, bold = true))
        col.addView(Ui.text(this, sub, 11, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@ToolToggleActivity, 2),
                Ui.dp(this@ToolToggleActivity, 6), 0)
            maxLines = 2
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
