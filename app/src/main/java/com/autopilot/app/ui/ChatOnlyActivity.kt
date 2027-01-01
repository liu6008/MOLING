package com.autopilot.app.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.data.Store
import com.autopilot.app.tools.ToolRegistry
import com.google.android.material.button.MaterialButton

class ChatOnlyActivity : AppCompatActivity() {

    private lateinit var toolBox: LinearLayout
    private lateinit var advSw: Switch
    private lateinit var promptEdit: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ToolRegistry.init()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(this@ChatOnlyActivity))
        }
        root.addView(Ui.text(this, "对话模式设置", 20, bold = true).apply {
            setPadding(Ui.dp(this@ChatOnlyActivity, 20), Ui.dp(this@ChatOnlyActivity, 20),
                Ui.dp(this@ChatOnlyActivity, 20), Ui.dp(this@ChatOnlyActivity, 2))
        })
        root.addView(Ui.text(this,
            "这里只调整「对话模式」的提示词与额外可见工具。对话/工作/完全三种模式的切换在聊天页输入框上方的模式胶囊里，不再在这里开关。",
            12, Ui.textColor(this, true)).apply {
            setPadding(Ui.dp(this@ChatOnlyActivity, 20), 0,
                Ui.dp(this@ChatOnlyActivity, 20), Ui.dp(this@ChatOnlyActivity, 8))
        })

        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        box.addView(Ui.sectionTitle(this, "当前模式"))
        val modeCard = Ui.card(this, padding = 14)
        modeCard.addView(Ui.text(this, Store.interactionMode().label, 15, bold = true))
        modeCard.addView(Ui.text(this, Store.interactionMode().desc, 12, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@ChatOnlyActivity, 4), 0, 0)
        })
        box.addView(modeCard)

        box.addView(Ui.sectionTitle(this, "让 AI 看的提示词"))
        val promptCard = Ui.card(this, padding = 6)
        promptEdit = EditText(this).apply {
            setText(Store.chatOnlyPrompt())
            minLines = 7
            gravity = Gravity.TOP
            setPadding(Ui.dp(this@ChatOnlyActivity, 10), Ui.dp(this@ChatOnlyActivity, 8),
                Ui.dp(this@ChatOnlyActivity, 10), Ui.dp(this@ChatOnlyActivity, 8))
        }
        promptCard.addView(promptEdit)
        val pRow = Ui.hRow(this).apply {
            setPadding(0, Ui.dp(this@ChatOnlyActivity, 6), 0, 0)
        }
        val btnSavePrompt = MaterialButton(this).apply { text = "保存提示词" }
        btnSavePrompt.setOnClickListener {
            Store.setChatOnlyPrompt(promptEdit.text.toString())
            Toast.makeText(this, "已保存（下一条消息生效）", Toast.LENGTH_SHORT).show()
        }
        val btnResetPrompt = MaterialButton(this).apply { text = "恢复默认" }
        btnResetPrompt.setOnClickListener {
            Store.resetChatOnlyPrompt()
            promptEdit.setText(Store.chatOnlyPrompt())
            Toast.makeText(this, "已恢复默认提示词", Toast.LENGTH_SHORT).show()
        }
        pRow.addView(btnSavePrompt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pRow.addView(btnResetPrompt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        promptCard.addView(pRow)
        box.addView(promptCard)

        box.addView(Ui.sectionTitle(this, "进阶玩法"))
        val advCard = Ui.card(this, padding = 6)
        advSw = Switch(this).apply { isChecked = Store.isChatOnlyAdv() }
        advSw.setOnCheckedChangeListener { _, b ->
            Store.setChatOnlyAdv(b)
            renderToolArea()
        }
        advCard.addView(switchRowWithDesc("给 AI 看部分工具",
            "默认关闭：对话模式只开放聊天、记忆与可视化卡片；打开后才出现下面的工具列表，可逐个勾选额外开放给 AI（记忆工具始终开放）。", advSw))
        box.addView(advCard)

        toolBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(toolBox)
        renderToolArea()

        scroll.addView(box)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun renderToolArea() {
        toolBox.removeAllViews()
        if (!Store.isChatOnlyAdv()) return
        toolBox.addView(Ui.sectionTitle(this, "AI 可见工具（可单独调整）"))
        toolBox.addView(Ui.text(this,
            "记忆工具始终开放（不可取消）。勾选其他工具后，AI 在对话模式下也能使用它们。默认全部不勾选；联网搜索工具由聊天页「联网搜索」胶囊单独控制。",
            12, Ui.textColor(this, true)).apply {
            setPadding(Ui.dp(this@ChatOnlyActivity, 20), 0,
                Ui.dp(this@ChatOnlyActivity, 20), Ui.dp(this@ChatOnlyActivity, 6))
        })
        val chosen = Store.chatOnlyTools()
        val memIds = com.autopilot.app.ai.ChatOnlySupport.memoryToolIds
        val tools = ToolRegistry.all()
        val categories = tools.map { it.category }.distinct()
        for (cat in categories) {
            val list = tools.filter { it.category == cat }
            if (list.isEmpty()) continue
            toolBox.addView(Ui.sectionTitle(this, cat))
            val card = Ui.card(this, padding = 6)
            list.forEach { t ->
                val isMem = t.id in memIds
                val cb = CheckBox(this).apply {
                    if (isMem) {
                        isChecked = true
                        isEnabled = false
                    } else {
                        isChecked = t.id in chosen
                        setOnCheckedChangeListener { _, checked ->
                            val cur = Store.chatOnlyTools().toMutableSet()
                            if (checked) cur.add(t.id) else cur.remove(t.id)
                            Store.setChatOnlyTools(cur)
                        }
                    }
                }
                card.addView(toolRow(t.name, t.id + " · " + t.desc +
                    (if (isMem) "（始终开放）" else ""), cb))
            }
            toolBox.addView(card)
        }
    }

    private fun toolRow(name: String, sub: String, cb: CheckBox): View {
        val row = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@ChatOnlyActivity, 10), Ui.dp(this@ChatOnlyActivity, 8),
                Ui.dp(this@ChatOnlyActivity, 10), Ui.dp(this@ChatOnlyActivity, 8))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, name, 15, bold = true))
        col.addView(Ui.text(this, sub, 12, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@ChatOnlyActivity, 2), Ui.dp(this@ChatOnlyActivity, 6), 0)
        })
        row.addView(col)
        row.addView(cb)
        return row
    }

    private fun switchRowWithDesc(title: String, desc: String, sw: Switch): View {
        val row = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@ChatOnlyActivity, 10), Ui.dp(this@ChatOnlyActivity, 8),
                Ui.dp(this@ChatOnlyActivity, 10), Ui.dp(this@ChatOnlyActivity, 8))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, title, 15, bold = true))
        col.addView(Ui.text(this, desc, 12, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@ChatOnlyActivity, 2), Ui.dp(this@ChatOnlyActivity, 6), 0)
        })
        row.addView(col)
        row.addView(sw)
        return row
    }
}
