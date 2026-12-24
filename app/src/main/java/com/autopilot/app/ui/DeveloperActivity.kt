package com.autopilot.app.ui

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity

class DeveloperActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(this@DeveloperActivity))
        }
        root.addView(Ui.text(this, "开发者选项", 20, bold = true).apply {
            setPadding(Ui.dp(this@DeveloperActivity, 20), Ui.dp(this@DeveloperActivity, 20),
                Ui.dp(this@DeveloperActivity, 20), Ui.dp(this@DeveloperActivity, 2))
        })
        root.addView(Ui.text(this, "面向排障与反馈，普通使用无需进入。", 12,
            Ui.textColor(this, true)).apply {
            setPadding(Ui.dp(this@DeveloperActivity, 20), 0,
                Ui.dp(this@DeveloperActivity, 20), Ui.dp(this@DeveloperActivity, 8))
        })

        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        box.addView(Ui.sectionTitle(this, "日志"))
        val card = Ui.card(this, padding = 6)
        card.addView(settingRow("详细日志（全量抓取）", "一键开始/停止，记录所有操作，闪退也能捕获") {
            startActivity(Intent(this, FullLogActivity::class.java))
        })
        card.addView(divider())
        card.addView(settingRow("隐藏功能", "你瞅啥？别进来！") {
            startActivity(Intent(this, HiddenFeatureActivity::class.java))
        })
        box.addView(card)

        scroll.addView(box)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun settingRow(title: String, sub: String, onClick: () -> Unit): android.view.View {
        val row = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@DeveloperActivity, 10), Ui.dp(this@DeveloperActivity, 12),
                Ui.dp(this@DeveloperActivity, 10), Ui.dp(this@DeveloperActivity, 12))
            isClickable = true
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, title, 15, bold = true))
        col.addView(Ui.text(this, sub, 12, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@DeveloperActivity, 2), 0, 0)
        })
        row.addView(col)
        row.addView(Ui.text(this, "›", 22, Ui.textColor(this, true)))
        return row
    }

    private fun divider(): android.view.View = android.view.View(this).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        setBackgroundColor(0x22000000)
    }
}
