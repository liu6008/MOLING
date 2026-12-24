package com.autopilot.app.ui

import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.core.AppLogger
import com.google.android.material.button.MaterialButton

class FullLogActivity : AppCompatActivity() {

    private lateinit var logEt: EditText
    private lateinit var statusTv: android.widget.TextView
    private lateinit var toggleBtn: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(this@FullLogActivity))
        }

        val header = Ui.text(this, "详细日志 · 全量抓取", 18, bold = true)
        header.setPadding(Ui.dp(this@FullLogActivity, 20), Ui.dp(this@FullLogActivity, 20), Ui.dp(this@FullLogActivity, 20), Ui.dp(this, 4))
        root.addView(header)

        statusTv = Ui.text(this, "", 12, Ui.textColor(this, true))
        statusTv.setPadding(Ui.dp(this@FullLogActivity, 20), Ui.dp(this, 2), Ui.dp(this@FullLogActivity, 20), Ui.dp(this@FullLogActivity, 8))
        root.addView(statusTv)

        toggleBtn = MaterialButton(this)
        toggleBtn.setOnClickListener {
            if (AppLogger.capturing) {
                AppLogger.stopCapture()
                Toast.makeText(this, "已停止抓取", Toast.LENGTH_SHORT).show()
            } else {
                AppLogger.startCapture()
                Toast.makeText(this, "已开始抓取，所有操作都会被记录", Toast.LENGTH_SHORT).show()
            }
            refresh()
        }
        root.addView(toggleBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(Ui.dp(this@FullLogActivity, 16), 0, Ui.dp(this@FullLogActivity, 16), Ui.dp(this@FullLogActivity, 8))
        })

        logEt = EditText(this).apply {
            isFocusable = false; isClickable = true
            textSize = 11f
            gravity = Gravity.TOP or Gravity.START
            setPadding(Ui.dp(this@FullLogActivity, 14), Ui.dp(this@FullLogActivity, 10),
                Ui.dp(this@FullLogActivity, 14), Ui.dp(this@FullLogActivity, 10))
        }
        root.addView(logEt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            setMargins(Ui.dp(this@FullLogActivity, 16), 0, Ui.dp(this@FullLogActivity, 16), Ui.dp(this@FullLogActivity, 8))
        })

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(btn("刷新") { refresh() }, w(1))
        row1.addView(btn("复制") {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("full_log", logEt.text))
            Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
        }, w(1))
        row1.addView(btn("导出") {
            val f = AppLogger.export()
            Toast.makeText(this,
                if (f != null) "已导出到：${f.absolutePath}" else "导出失败", Toast.LENGTH_LONG).show()
        }, w(1))
        root.addView(row1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(Ui.dp(this@FullLogActivity, 16), 0, Ui.dp(this@FullLogActivity, 16), Ui.dp(this@FullLogActivity, 8))
        })

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(btn("清空日志") {
            AppLogger.clear()
            refresh()
            Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show()
        }, w(1))
        root.addView(row2, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(Ui.dp(this@FullLogActivity, 16), 0, Ui.dp(this@FullLogActivity, 16), Ui.dp(this@FullLogActivity, 20))
        })

        setContentView(root)
        refresh()
    }

    private fun refresh() {
        val on = AppLogger.capturing
        toggleBtn.text = if (on) "停止抓取日志" else "开始抓取日志"
        statusTv.text = if (on)
            "状态：抓取中（持续记录所有操作；即使闪退重启也会自动继续，崩溃堆栈会落盘）"
        else
            "状态：已停止（点「开始抓取日志」开始；日志文件保留在应用私有目录，单文件4MB自动轮转）"
        logEt.setText(AppLogger.readAll().ifBlank { "(暂无日志)" })
        logEt.setSelection(logEt.text.length.coerceAtLeast(0))
    }

    private fun w(weight: Int) =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight.toFloat())

    private fun btn(text: String, onClick: () -> Unit): MaterialButton =
        MaterialButton(this).apply { this.text = text; setOnClickListener { onClick() } }
}
