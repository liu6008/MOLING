package com.autopilot.app.ui

import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autopilot.app.data.Store
import com.autopilot.app.data.ToolResult
import com.autopilot.app.engine.TaskEngine
import com.autopilot.app.tools.ParamType
import com.autopilot.app.tools.Tool
import com.autopilot.app.tools.ToolContext
import com.autopilot.app.tools.ToolRegistry
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class ToolsFragment : Fragment() {

    private var filtered: MutableList<Tool> = mutableListOf()
    private lateinit var adapter: SimpleAdapter<Tool>
    private lateinit var searchBox: EditText
    private var currentCategory = "全部"
    private val categories = listOf("全部", "系统操作", "信息获取", "文件操作", "网络请求", "文本处理", "逻辑控制", "图像视觉", "应用管理", "媒体控制", "高级工具")

    override fun onCreateView(inflater: android.view.LayoutInflater, container: android.view.ViewGroup?, savedInstanceState: android.os.Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.bgColor(ctx)) }

        val header = Ui.text(ctx, "工具库", 24, bold = true)
        header.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 24), Ui.dp(ctx, 20), Ui.dp(ctx, 4))
        root.addView(header)
        val sub = Ui.text(ctx, "${ToolRegistry.all().size} 个工具 · 点击可单独运行测试", 13, Ui.textColor(ctx, true))
        sub.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), Ui.dp(ctx, 8))
        root.addView(sub)

        val tabScroll = android.widget.HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 2), Ui.dp(ctx, 16), Ui.dp(ctx, 10))
            clipToPadding = false
        }
        val tabRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (cat in categories) {
            val btn = android.widget.TextView(ctx).apply {
                text = cat
                textSize = 13f
                gravity = android.view.Gravity.CENTER
                setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 8), Ui.dp(ctx, 14), Ui.dp(ctx, 8))
                setTextColor(if (cat == currentCategory) 0xFFFFFFFF.toInt() else Ui.textColor(ctx, true))
                background = Ui.rounded(
                    ctx,
                    if (cat == currentCategory) Ui.ACCENT else Ui.cardColor(ctx),
                    14,
                    if (cat == currentCategory) 0 else 0x18000000,
                    1
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = Ui.dp(ctx, 8) }
                Ui.jelly(this)
                setOnClickListener {
                    currentCategory = cat
                    for (j in 0 until tabRow.childCount) {
                        val b = tabRow.getChildAt(j) as android.widget.TextView
                        val selected = b.text == cat
                        b.setTextColor(if (selected) 0xFFFFFFFF.toInt() else Ui.textColor(ctx, true))
                        b.background = Ui.rounded(
                            ctx,
                            if (selected) Ui.ACCENT else Ui.cardColor(ctx),
                            14,
                            if (selected) 0 else 0x18000000,
                            1
                        )
                    }
                    refresh()
                }
            }
            tabRow.addView(btn)
        }
        tabScroll.addView(tabRow)
        root.addView(tabScroll)

        searchBox = EditText(ctx).apply {
            hint = "搜索工具名称或描述"
            textSize = 14f
            setTextColor(Ui.textColor(ctx, false))
            setHintTextColor(Ui.textColor(ctx, true))
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 11), Ui.dp(ctx, 16), Ui.dp(ctx, 11))
            background = Ui.rounded(ctx, Ui.cardColor(ctx), 14, 0x22808080, 1)
            elevation = Ui.dpf(ctx, 1f).toFloat()

            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { refresh() }
            })
        }
        root.addView(searchBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(Ui.dp(ctx, 16), 0, Ui.dp(ctx, 16), Ui.dp(ctx, 6))
        })

        adapter = SimpleAdapter(filtered) { v, t, _ -> bindItem(v, t) }
        val recycler = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            clipToPadding = false
            clipChildren = false
            setPadding(0, Ui.dp(ctx, 2), 0, Ui.dp(ctx, 24))
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            overScrollMode = View.OVER_SCROLL_NEVER
            adapter = this@ToolsFragment.adapter
        }
        root.addView(recycler, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        refresh()
        return root
    }

    private fun bindItem(v: View, t: Tool) {
        val ctx = v.context
        (v as ViewGroup).removeAllViews()
        val isDark = (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        if (v is androidx.constraintlayout.widget.ConstraintLayout) {
            v.setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 13), Ui.dp(ctx, 14), Ui.dp(ctx, 13))
            v.background = Ui.rounded(ctx, Ui.cardColor(ctx), 16, 0x14000000, 1)
            v.elevation = Ui.dpf(ctx, 2f).toFloat()
            val lp = v.layoutParams as? RecyclerView.LayoutParams
                ?: RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins(Ui.dp(ctx, 16), Ui.dp(ctx, 5), Ui.dp(ctx, 16), Ui.dp(ctx, 5))
            v.layoutParams = lp
        }
        val col = Ui.vRow(ctx)
        val row = Ui.hRow(ctx)
        row.addView(Ui.text(ctx, t.name, 15, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Ui.text(ctx, t.category, 10, Ui.ACCENT, bold = true).apply {
            gravity = android.view.Gravity.CENTER
            setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 3), Ui.dp(ctx, 8), Ui.dp(ctx, 3))
            background = Ui.rounded(
                ctx,
                if (isDark) 0xFF26305A.toInt() else Ui.SOFT_BLUE,
                10
            )
        })
        col.addView(row)
        col.addView(Ui.text(ctx, t.desc, 12, Ui.textColor(ctx, true)).apply {
            setPadding(0, Ui.dp(ctx, 5), 0, 0)
        })
        Ui.jelly(v)
        v.setOnClickListener { showRunDialog(t) }
        (v as androidx.constraintlayout.widget.ConstraintLayout).addView(
            col,
            androidx.constraintlayout.widget.ConstraintLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun categoryColor(cat: String): Int = when (cat) {
        "文本处理" -> 0xFF1A1C25.toInt()
        "图像视觉" -> 0xFF1A1C25.toInt()
        "系统操作" -> 0xFF8A8F9C.toInt()
        "信息获取" -> 0xFF1A1C25.toInt()
        "网络请求" -> 0xFF1A1C25.toInt()
        "文件操作" -> 0xFF8A8F9C.toInt()
        "逻辑控制" -> 0xFF8A8F9C.toInt()
        else -> 0xFF8A8F9C.toInt()
    }

    private fun showRunDialog(t: Tool) {
        val ctx = requireContext()
        val scroll = ScrollView(ctx)
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(ctx, 24), Ui.dp(ctx, 8), Ui.dp(ctx, 24), 0) }

        val varsEt = TextInputEditText(ctx).apply {
            hint = "变量（每行 name=value，可在参数中用 \$name 引用）"
            minLines = 2
            gravity = android.view.Gravity.TOP
        }
        content.addView(Ui.text(ctx, "运行前设置变量", 14, bold = true))
        content.addView(varsEt)

        val inputs = mutableListOf<Triple<String, ParamType, View>>()
        if (t.params.isEmpty()) {
            content.addView(Ui.text(ctx, "（该工具无需参数）", 13, Ui.textColor(ctx, true)))
        }
        for (param in t.params) {
            content.addView(Ui.text(ctx, param.label + (if (param.required) " *" else ""), 14, bold = true))
            when (param.type) {
                ParamType.BOOLEAN -> {
                    val sw = Switch(ctx)
                    content.addView(sw); inputs.add(Triple(param.key, param.type, sw))
                }
                ParamType.SELECT -> {
                    val sp = androidx.appcompat.widget.AppCompatSpinner(ctx)
                    sp.adapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, param.options)
                    content.addView(sp); inputs.add(Triple(param.key, param.type, sp))
                }
                else -> {
                    val et = TextInputEditText(ctx).apply {
                        hint = param.placeholder
                        if (param.type == ParamType.NUMBER) inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                        if (param.type == ParamType.TEXTAREA) { minLines = 3; gravity = android.view.Gravity.TOP }
                    }
                    content.addView(et); inputs.add(Triple(param.key, param.type, et))
                }
            }
        }
        scroll.addView(content)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("运行工具 · ${t.name}")
            .setView(scroll)
            .setPositiveButton("运行") { _, _ ->
                val params = JSONObject()
                for ((key, type, view) in inputs) {
                    when (type) {
                        ParamType.BOOLEAN -> params.put(key, if ((view as Switch).isChecked) "true" else "false")
                        ParamType.SELECT -> params.put(key, (view as androidx.appcompat.widget.AppCompatSpinner).selectedItem?.toString() ?: "")
                        else -> params.put(key, (view as TextInputEditText).text?.toString() ?: "")
                    }
                }
                val vars = HashMap<String, String>()
                varsEt.text?.toString()?.split("\n")?.forEach { line ->
                    val idx = line.indexOf("=")
                    if (idx > 0) vars[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
                }
                runTool(t, params, vars)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun runTool(t: Tool, params: JSONObject, vars: Map<String, String>) {
        Toast.makeText(requireContext(), "正在运行…", Toast.LENGTH_SHORT).show()
        val ctx = ToolContext(requireContext(), HashMap(vars), { })
        lifecycleScope.launch(Dispatchers.IO) {
            val r: ToolResult = try { t.run(ctx, params) } catch (e: Exception) { ToolResult.fail(e.message ?: "异常") }
            withContext(Dispatchers.Main) {
                showResult(t.name, r)
            }
        }
    }

    private fun showResult(name: String, r: ToolResult) {
        val sb = StringBuilder()
        sb.append("状态: ").append(if (r.success) "✔ 成功" else "✘ 失败").append("\n\n")
        if (r.output.isNotBlank()) sb.append("输出:\n").append(r.output.take(2000)).append("\n\n")
        if (r.error.isNotBlank()) sb.append("错误:\n").append(r.error.take(1000)).append("\n\n")
        if (r.outVars.isNotEmpty()) {
            sb.append("输出变量:\n")
            r.outVars.forEach { (k, v) -> sb.append("$k = $v\n") }
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("结果 · $name")
            .setMessage(sb.toString().ifEmpty { "(无输出)" })
            .setPositiveButton("复制") { _, _ ->
                val cm = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("result", sb.toString()))
                Toast.makeText(requireContext(), "已复制", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun refresh() {
        if (!::adapter.isInitialized) return
        val kw = if (::searchBox.isInitialized) searchBox.text.toString().trim() else ""
        filtered.clear()
        filtered.addAll(ToolRegistry.all().filter {
            (currentCategory == "全部" || it.category == currentCategory) &&
            (kw.isEmpty() || it.name.contains(kw, true) || it.desc.contains(kw, true) || it.id.contains(kw, true))
        })
        adapter.notifyDataSetChanged()
    }
}
