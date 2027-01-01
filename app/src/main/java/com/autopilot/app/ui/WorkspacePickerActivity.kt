package com.autopilot.app.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.data.Store
import com.autopilot.app.util.AllFilesAccess
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File

/**
 * 工作模式的工作区选择器：用真实文件夹路径（不是 SAF 虚拟文档树），
 * 选中后把绝对路径保存到 Store.workWorkspace()，文件工具可直接使用。
 */
class WorkspacePickerActivity : AppCompatActivity() {

    private lateinit var pathTv: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var rootBox: LinearLayout
    private var current: File = File("/")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initial = intent.getStringExtra("path")?.trim().orEmpty()
            .takeIf { it.isNotBlank() && File(it).isDirectory }
            ?: Store.workWorkspace().takeIf { it.isNotBlank() && File(it).isDirectory }
        val ext = Environment.getExternalStorageDirectory()
        current = initial?.let { File(it) }
            ?: ext.takeIf { it.exists() && it.canRead() }
            ?: filesDir

        rootBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(this@WorkspacePickerActivity))
            fitsSystemWindows = true
        }

        val header = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@WorkspacePickerActivity, 12), Ui.dp(this@WorkspacePickerActivity, 14),
                Ui.dp(this@WorkspacePickerActivity, 16), Ui.dp(this@WorkspacePickerActivity, 8))
        }
        header.addView(Ui.text(this, "←", 22, bold = true).apply {
            setPadding(Ui.dp(this@WorkspacePickerActivity, 8), Ui.dp(this@WorkspacePickerActivity, 2),
                Ui.dp(this@WorkspacePickerActivity, 10), Ui.dp(this@WorkspacePickerActivity, 2))
            setOnClickListener { finish() }
        })
        header.addView(Ui.text(this, "选择工作区", 20, bold = true))
        rootBox.addView(header)

        rootBox.addView(Ui.text(this,
            "工作模式只能在这个文件夹里写入、修改、删除、移动或解压文件；读取外部文件只允许只读。",
            12, Ui.textColor(this, true)).apply {
            setPadding(Ui.dp(this@WorkspacePickerActivity, 20), 0,
                Ui.dp(this@WorkspacePickerActivity, 20), Ui.dp(this@WorkspacePickerActivity, 8))
        })

        val pathCard = Ui.card(this, 14)
        pathCard.addView(Ui.text(this, "当前目录", 12, Ui.textColor(this, true)))
        pathTv = Ui.text(this, "", 13, Ui.textColor(this), bold = true).apply {
            setPadding(0, Ui.dp(this@WorkspacePickerActivity, 4), 0, Ui.dp(this@WorkspacePickerActivity, 10))
            setTextIsSelectable(true)
        }
        pathCard.addView(pathTv)
        val btnRow = Ui.hRow(this).apply { gravity = Gravity.CENTER_VERTICAL }
        btnRow.addView(pillButton("⬆ 上一级") { goUp() })
        btnRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(Ui.dp(this@WorkspacePickerActivity, 8), 1) })
        btnRow.addView(pillButton("➕ 新建文件夹") { newFolder() })
        pathCard.addView(btnRow)
        val selectBtn = Ui.text(this, "✓ 选择当前文件夹", 14, 0xFFFFFFFF.toInt(), bold = true).apply {
            gravity = Gravity.CENTER
            background = Ui.rounded(this@WorkspacePickerActivity, Ui.ACCENT, 14)
            setPadding(0, Ui.dp(this@WorkspacePickerActivity, 11), 0, Ui.dp(this@WorkspacePickerActivity, 11))
            setOnClickListener { selectCurrent() }
        }
        pathCard.addView(selectBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = Ui.dp(this@WorkspacePickerActivity, 10)
        })
        rootBox.addView(pathCard)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, Ui.dp(this@WorkspacePickerActivity, 4), 0, Ui.dp(this@WorkspacePickerActivity, 24))
        }
        scroll.addView(listBox)
        rootBox.addView(scroll)
        setContentView(rootBox)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun pillButton(label: String, onClick: () -> Unit): TextView =
        Ui.text(this, label, 13, Ui.textColor(this)).apply {
            background = Ui.rounded(this@WorkspacePickerActivity, Ui.cardColor(this@WorkspacePickerActivity), 12, 0xFFE3E5EB.toInt(), 1)
            setPadding(Ui.dp(this@WorkspacePickerActivity, 12), Ui.dp(this@WorkspacePickerActivity, 8),
                Ui.dp(this@WorkspacePickerActivity, 12), Ui.dp(this@WorkspacePickerActivity, 8))
            setOnClickListener { onClick() }
        }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun refresh() {
        pathTv.text = current.absolutePath
        listBox.removeAllViews()

        if (!AllFilesAccess.hasAccess(this)) {
            val card = Ui.card(this, 14)
            card.addView(Ui.text(this, "还没有「所有文件访问权限」", 14, bold = true))
            card.addView(Ui.text(this, AllFilesAccess.guideText(this), 12, Ui.textColor(this, true)).apply {
                setPadding(0, Ui.dp(this@WorkspacePickerActivity, 6), 0, Ui.dp(this@WorkspacePickerActivity, 10))
            })
            val btn = Ui.text(this, "去授予权限", 14, 0xFFFFFFFF.toInt(), bold = true).apply {
                gravity = Gravity.CENTER
                background = Ui.rounded(this@WorkspacePickerActivity, Ui.ACCENT, 12)
                setPadding(0, Ui.dp(this@WorkspacePickerActivity, 10), 0, Ui.dp(this@WorkspacePickerActivity, 10))
                setOnClickListener { AllFilesAccess.request(this@WorkspacePickerActivity) }
            }
            card.addView(btn)
            listBox.addView(card)
        }

        val dirs = try { current.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") } } catch (_: Exception) { null }
        if (dirs == null) {
            listBox.addView(Ui.text(this, "无法读取这个目录（可能被系统限制）。请点上方「上一级」返回，或先授予所有文件访问权限。",
                13, Ui.textColor(this, true)).apply {
                setPadding(Ui.dp(this@WorkspacePickerActivity, 20), Ui.dp(this@WorkspacePickerActivity, 14),
                    Ui.dp(this@WorkspacePickerActivity, 20), Ui.dp(this@WorkspacePickerActivity, 8))
            })
            return
        }
        if (dirs.isEmpty()) {
            listBox.addView(Ui.text(this, "这个目录下没有子文件夹，可以直接点「选择当前文件夹」。",
                13, Ui.textColor(this, true)).apply {
                setPadding(Ui.dp(this@WorkspacePickerActivity, 20), Ui.dp(this@WorkspacePickerActivity, 14),
                    Ui.dp(this@WorkspacePickerActivity, 20), Ui.dp(this@WorkspacePickerActivity, 8))
            })
            return
        }
        val sorted = dirs.sortedWith(compareBy({ !it.name.equals("Download", true) && !it.name.equals("Documents", true) }, { it.name.lowercase() }))
        val card = Ui.card(this, 4)
        sorted.forEachIndexed { idx, d ->
            if (idx > 0) card.addView(View(this).apply {
                setBackgroundColor(0xFFE8E9ED.toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            })
            val row = Ui.hRow(this).apply {
                setPadding(Ui.dp(this@WorkspacePickerActivity, 12), Ui.dp(this@WorkspacePickerActivity, 12),
                    Ui.dp(this@WorkspacePickerActivity, 12), Ui.dp(this@WorkspacePickerActivity, 12))
                setOnClickListener { current = d; refresh() }
            }
            row.addView(Ui.text(this, "📁", 18))
            row.addView(Ui.text(this, d.name, 15, bold = false).apply {
                setPadding(Ui.dp(this@WorkspacePickerActivity, 10), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(Ui.text(this, "›", 20, Ui.textColor(this, true)))
            card.addView(row)
        }
        listBox.addView(card)
    }

    private fun goUp() {
        val parent = current.parentFile
        if (parent == null) { toast("已经到最顶层目录"); return }
        current = parent
        refresh()
    }

    private fun newFolder() {
        if (!current.canWrite()) {
            toast("这个目录不可写，请换一个目录或授予文件访问权限")
            return
        }
        val input = EditText(this).apply {
            hint = "例如 工作文件"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(Ui.dp(this@WorkspacePickerActivity, 16), Ui.dp(this@WorkspacePickerActivity, 10),
                Ui.dp(this@WorkspacePickerActivity, 16), Ui.dp(this@WorkspacePickerActivity, 10))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("新建文件夹")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("创建") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty() || name == "." || name == ".." || name.contains('/') || name.contains('\\')) {
                    toast("文件夹名不合法")
                    return@setPositiveButton
                }
                val target = File(current, name)
                if (target.exists()) {
                    toast("同名文件或文件夹已存在")
                } else if (target.mkdirs()) {
                    toast("已创建：$name")
                    current = target
                    refresh()
                } else {
                    toast("创建失败，请检查权限")
                }
            }
            .show()
    }

    private fun selectCurrent() {
        if (!current.isDirectory || !current.canRead()) {
            toast("当前目录不可用，请重新选择")
            return
        }
        val data = Intent().putExtra("path", current.absolutePath)
        setResult(Activity.RESULT_OK, data)
        finish()
    }
}
