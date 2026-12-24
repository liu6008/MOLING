package com.autopilot.app.ui

import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.autopilot.app.data.DiaryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DiaryFragment : Fragment() {

    private lateinit var store: DiaryStore
    private lateinit var listCol: LinearLayout
    private var entries: List<DiaryStore.DiaryEntry> = emptyList()

    override fun onCreateView(
        inflater: android.view.LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        store = DiaryStore(ctx)
        val root = android.widget.ScrollView(ctx)
        listCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 30))
        }
        root.addView(listCol, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        listCol.addView(Ui.text(ctx, "AI自己的日记本", 18, bold = true))
        listCol.addView(Ui.text(ctx, "每条自动记录时间，最多 100 篇。", 12, Ui.textColor(ctx, true)))

        val clearBtn = Ui.pill(ctx, "清空全部日记", 0xFFEF4444.toInt())
        clearBtn.setOnClickListener { confirmClear() }
        listCol.addView(clearBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 44)).apply {
            topMargin = Ui.dp(ctx, 10)
        })

        refresh()
        return root
    }

    private fun refresh() {
        val ctx = requireContext()
        CoroutineScope(Dispatchers.IO).launch {
            val r = store.list()
            withContext(Dispatchers.Main) {
                r.fold(
                    onSuccess = { list ->
                        entries = list
                        render(ctx, list)
                    },
                    onFailure = {
                        Toast.makeText(ctx, it.message ?: "读取失败", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }

    private fun render(ctx: Context, list: List<DiaryStore.DiaryEntry>) {
        listCol.removeViews(3, listCol.childCount - 3)
        if (list.isEmpty()) {
            listCol.addView(Ui.text(ctx, "我还没写过日记呢…", 14, Ui.textColor(ctx, true)).apply {
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(ctx, 40), 0, Ui.dp(ctx, 40))
            })
            return
        }
        list.forEach { e ->
            val card = Ui.card(ctx, padding = 4)
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 10), Ui.dp(ctx, 8))
            col.addView(Ui.text(ctx, store.formatTime(e.createdAt), 12, Ui.textColor(ctx, true)))
            val summary = e.content.replace("\n", " ").ifEmpty { "（空）" }
            col.addView(Ui.text(ctx, summary, 14, bold = false).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, Ui.dp(ctx, 2), 0, 0)
            })
            card.setOnClickListener { showDetail(e) }
            card.addView(col, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            listCol.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 8)
            })
        }
    }

    private fun showDetail(e: DiaryStore.DiaryEntry) {
        val ctx = requireContext()
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 4), Ui.dp(ctx, 6), 0)
        }
        val edited = e.updatedAt != e.createdAt
        col.addView(Ui.text(ctx, "书写于 ${store.formatFull(e.createdAt)}", 12, Ui.textColor(ctx, true)))
        if (edited) col.addView(Ui.text(ctx, "最后修改于 ${store.formatFull(e.updatedAt)}", 12, Ui.textColor(ctx, true)))
        col.addView(Ui.text(ctx, e.content, 15, bold = false).apply {
            setPadding(0, Ui.dp(ctx, 6), 0, 0)
        })
        android.app.AlertDialog.Builder(ctx)
            .setTitle("日记详情")
            .setView(col)
            .setPositiveButton("编辑", null)
            .setNeutralButton("删除", null)
            .setNegativeButton("关闭", null)
            .create().apply {
                setOnShowListener {
                    getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        dismiss()
                        showEdit(e)
                    }
                    getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                        dismiss()
                        confirmDelete(e)
                    }
                    getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener { dismiss() }
                }
            }.show()
    }

    private fun showEdit(e: DiaryStore.DiaryEntry) {
        val ctx = requireContext()
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 4), Ui.dp(ctx, 6), 0)
        }
        val input = EditText(ctx).apply {
            setText(e.content)
            gravity = Gravity.TOP
            setLines(6)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val count = Ui.text(ctx, "${input.text.length}/${DiaryStore.MAX_LEN}", 12, Ui.textColor(ctx, true))
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                count.text = "${s?.length ?: 0}/${DiaryStore.MAX_LEN}"
            }
        })
        col.addView(input)
        col.addView(count)
        val dlg = android.app.AlertDialog.Builder(ctx)
            .setTitle("编辑日记")
            .setView(col)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val text = input.text.toString().trim()
                if (text.isEmpty()) { Toast.makeText(ctx, "正文不能为空", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                if (text.length > DiaryStore.MAX_LEN) { Toast.makeText(ctx, "字数超限，最多 ${DiaryStore.MAX_LEN} 字", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                CoroutineScope(Dispatchers.IO).launch {
                    val r = store.update(e.id, text)
                    withContext(Dispatchers.Main) {
                        r.fold(
                            onSuccess = { Toast.makeText(ctx, "已保存", Toast.LENGTH_SHORT).show(); dlg.dismiss(); refresh() },
                            onFailure = { Toast.makeText(ctx, it.message ?: "保存失败", Toast.LENGTH_SHORT).show() }
                        )
                    }
                }
            }
        }
        dlg.show()
    }

    private fun confirmDelete(e: DiaryStore.DiaryEntry) {
        val ctx = requireContext()
        val preview = e.content.replace("\n", " ").take(20) + (if (e.content.length > 20) "…" else "")
        android.app.AlertDialog.Builder(ctx)
            .setTitle("删掉这篇日记？")
            .setMessage("「$preview」\n\n删除后不可恢复。")
            .setPositiveButton("删除", { _, _ ->
                CoroutineScope(Dispatchers.IO).launch {
                    val r = store.delete(e.id)
                    withContext(Dispatchers.Main) {
                        r.fold(
                            onSuccess = { ok -> if (ok) { Toast.makeText(ctx, "已删除", Toast.LENGTH_SHORT).show(); refresh() } else Toast.makeText(ctx, "日记不存在", Toast.LENGTH_SHORT).show() },
                            onFailure = { Toast.makeText(ctx, it.message ?: "删除失败", Toast.LENGTH_SHORT).show() }
                        )
                    }
                }
            })
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmClear() {
        val ctx = requireContext()
        val input = EditText(ctx).apply { hint = "输入「确认清空」以清空全部日记" }
        val dlg = android.app.AlertDialog.Builder(ctx)
            .setTitle("清空全部日记？")
            .setMessage("将删除全部 ${entries.size} 篇日记，不可恢复。")
            .setView(input)
            .setPositiveButton("清空", null)
            .setNegativeButton("取消", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (input.text.toString().trim() != "确认清空") {
                    Toast.makeText(ctx, "请输入「确认清空」", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                CoroutineScope(Dispatchers.IO).launch {
                    val r = store.clear()
                    withContext(Dispatchers.Main) {
                        r.fold(
                            onSuccess = { Toast.makeText(ctx, "已清空", Toast.LENGTH_SHORT).show(); dlg.dismiss(); refresh() },
                            onFailure = { Toast.makeText(ctx, it.message ?: "清空失败", Toast.LENGTH_SHORT).show() }
                        )
                    }
                }
            }
        }
        dlg.show()
    }
}
