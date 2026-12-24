package com.autopilot.app.ui

import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class TaskLogActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val log = intent.getStringExtra("log").orEmpty()
        val taskName = intent.getStringExtra("task_name").orEmpty()

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.bgColor(this@TaskLogActivity)) }
        val header = Ui.text(this, "运行日志 · $taskName", 18, bold = true)
        header.setPadding(Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 8))
        root.addView(header)

        val et = EditText(this).apply {
            setText(log.ifEmpty { "(无日志)" })
            isFocusable = false
            isClickable = true
            textSize = 12f
            gravity = Gravity.TOP or Gravity.START
            setPadding(Ui.dp(this@TaskLogActivity, 16), Ui.dp(this@TaskLogActivity, 12), Ui.dp(this@TaskLogActivity, 16), Ui.dp(this@TaskLogActivity, 12))
        }
        root.addView(et, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            setMargins(Ui.dp(this@TaskLogActivity, 16), 0, Ui.dp(this@TaskLogActivity, 16), Ui.dp(this@TaskLogActivity, 8))
        })

        val copy = com.google.android.material.button.MaterialButton(this).apply {
            text = "复制日志"
            setOnClickListener {
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("log", log))
                Toast.makeText(this@TaskLogActivity, "已复制", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(copy, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(Ui.dp(this@TaskLogActivity, 16), 0, Ui.dp(this@TaskLogActivity, 16), Ui.dp(this@TaskLogActivity, 20))
        })
        setContentView(root)
    }
}
