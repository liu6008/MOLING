package com.autopilot.app.ui

import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autopilot.app.data.PromptTemplate
import com.autopilot.app.data.Store
import com.autopilot.app.data.Store.newId
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

class PromptsFragment : Fragment() {

    private lateinit var list: MutableList<PromptTemplate>
    private lateinit var adapter: SimpleAdapter<PromptTemplate>

    override fun onCreateView(inflater: android.view.LayoutInflater, container: android.view.ViewGroup?, savedInstanceState: android.os.Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.bgColor(ctx)) }

        val header = Ui.text(ctx, "提示词库", 24, bold = true)
        header.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 24), Ui.dp(ctx, 20), Ui.dp(ctx, 4))
        root.addView(header)
        val sub = Ui.text(ctx, "创建可复用的提示词模板，支持变量", 13, Ui.textColor(ctx, true))
        sub.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), Ui.dp(ctx, 8))
        root.addView(sub)

        val bar = Ui.hRow(ctx)
        val importBtn = Ui.text(ctx, "导入", 14, 0xFF1A1C25.toInt(), true)
        importBtn.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 4), Ui.dp(ctx, 16), Ui.dp(ctx, 4))
        importBtn.setOnClickListener { importPrompts() }
        val exportBtn = Ui.text(ctx, "导出", 14, 0xFF1A1C25.toInt(), true)
        exportBtn.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 4), Ui.dp(ctx, 16), Ui.dp(ctx, 4))
        exportBtn.setOnClickListener { exportPrompts() }
        bar.addView(importBtn); bar.addView(exportBtn)
        bar.setPadding(Ui.dp(ctx, 16), 0, 0, 0)
        root.addView(bar)

        list = Store.getPrompts()
        adapter = SimpleAdapter(list) { v, p, _ -> bindItem(v, p) }
        val recycler = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            addItemDecoration(DividerItemDecoration(ctx, DividerItemDecoration.VERTICAL))
            adapter = this@PromptsFragment.adapter
        }
        root.addView(recycler, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val fab = FloatingActionButton(ctx).apply { setImageResource(android.R.drawable.ic_input_add); contentDescription = "新建提示词" }
        fab.setOnClickListener {
            val p = PromptTemplate().apply { id = newId() }
            startActivity(Intent(ctx, PromptEditActivity::class.java).putExtra("prompt_json", toJson(p)))
        }
        root.addView(fab, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = android.view.Gravity.END
            setMargins(0, -Ui.dp(ctx, 72), Ui.dp(ctx, 20), Ui.dp(ctx, 20))
        })

        refresh()
        return root
    }

    private fun bindItem(v: View, p: PromptTemplate) {
        val ctx = v.context
        v.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 12), Ui.dp(ctx, 20), Ui.dp(ctx, 12))
        val col = Ui.vRow(ctx)
        val row = Ui.hRow(ctx)
        row.addView(Ui.text(ctx, p.name.ifEmpty { "(未命名)" }, 16, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Ui.pill(ctx, p.category.ifEmpty { "通用" }, if (p.builtin) 0xFF1A1C25.toInt() else 0xFF1A1C25.toInt()))
        col.addView(row)
        col.addView(Ui.text(ctx, p.content.take(60), 12, Ui.textColor(ctx, true)))
        v.setOnClickListener {
            startActivity(Intent(ctx, PromptEditActivity::class.java).putExtra("prompt_json", toJson(p)))
        }
        v.setOnLongClickListener {
            val popup = androidx.appcompat.widget.PopupMenu(v.context, v)
            popup.menu.add("复制")
            popup.menu.add("删除")
            popup.setOnMenuItemClickListener { item ->
                when (item.title.toString()) {
                    "复制" -> {
                        val np = p.copy(id = newId(), builtin = false)
                        Store.savePrompts(Store.getPrompts() + np); refresh(); toast("已复制")
                    }
                    "删除" -> { Store.savePrompts(Store.getPrompts().filter { it.id != p.id }); refresh() }
                }
                true
            }
            popup.show()
            true
        }
        (v as androidx.constraintlayout.widget.ConstraintLayout).addView(col)
    }

    private fun exportPrompts() {
        try {
            val arr = org.json.JSONArray()
            Store.getPrompts().forEach { arr.put(JSONObject(toJson(it))) }
            val json = JSONObject().put("app", "AutoPilot").put("type", "prompts").put("items", arr).toString(2)
            val dir = java.io.File(requireContext().getExternalFilesDir(null), "export").apply { mkdirs() }
            val f = java.io.File(dir, "prompts_${System.currentTimeMillis()}.json")
            f.writeText(json)
            val cm = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("prompts", json))
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("导出成功")
                .setMessage("已保存到：\n${f.absolutePath}\n\n内容也已复制到剪贴板。")
                .setPositiveButton("知道了", null).show()
        } catch (e: Exception) {
            toast("导出失败: ${e.message}")
        }
    }

    private fun importPrompts() {
        val input = com.google.android.material.textfield.TextInputEditText(requireContext())
        input.hint = "粘贴提示词库 JSON 内容"
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("导入提示词库")
            .setView(input)
            .setPositiveButton("导入") { _, _ ->
                try {
                    val root = JSONObject(input.text.toString())
                    val arr = root.getJSONArray("items")
                    val list = Store.getPrompts().toMutableList()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val t = PromptTemplate(
                            id = newId(), name = o.optString("name"),
                            category = o.optString("category", "通用"),
                            content = o.optString("content"), note = o.optString("note"), builtin = false)
                        list.add(t)
                    }
                    Store.savePrompts(list); refresh(); toast("导入 ${arr.length()} 条")
                } catch (e: Exception) { toast("导入失败: ${e.message}") }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toJson(p: PromptTemplate): String =
        JSONObject().apply {
            put("id", p.id); put("name", p.name); put("category", p.category)
            put("content", p.content); put("note", p.note); put("builtin", p.builtin)
        }.toString()

    private fun refresh() {
        if (!::adapter.isInitialized) return
        list.clear(); list.addAll(Store.getPrompts()); adapter.notifyDataSetChanged()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun toast(s: String) {
        Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()
    }
}
