package com.autopilot.app.ui

import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autopilot.app.data.Store
import com.autopilot.app.data.TaskDef
import com.autopilot.app.data.TaskStep
import com.autopilot.app.tools.ParamType
import com.autopilot.app.tools.Tool
import com.autopilot.app.tools.ToolRegistry
import com.autopilot.app.tools.optStr
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import org.json.JSONObject

class TaskEditActivity : AppCompatActivity() {

    private lateinit var task: TaskDef
    private var path: String = "steps"
    private lateinit var steps: MutableList<TaskStep>
    private lateinit var adapter: SimpleAdapter<TaskStep>

    private var etTaskName: EditText? = null
    private var etGroup: EditText? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val taskId = intent.getStringExtra("task_id") ?: run { toast("缺少任务 ID"); finish(); return }
        path = intent.getStringExtra("path") ?: "steps"
        task = Store.getTask(taskId) ?: run { toast("任务不存在"); finish(); return }
        steps = navigate(task, path)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.bgColor(this@TaskEditActivity)) }
        val isSub = path != "steps"
        val header = Ui.text(this, if (isSub) "编辑分支 · ${task.name}" else "编辑任务 · ${task.name}", 20, bold = true)
        header.setPadding(Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 4))
        root.addView(header)

        if (!isSub) {
            etTaskName = EditText(this).apply { setText(task.name) }
            root.addView(fieldRow("任务名", etTaskName!!))
            etGroup = EditText(this).apply { setText(task.group) }
            root.addView(fieldRow("分组", etGroup!!))
        }

        adapter = SimpleAdapter(steps) { v, s, pos -> bindStep(v, s, pos) }
        val recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@TaskEditActivity)
            addItemDecoration(DividerItemDecoration(this@TaskEditActivity, DividerItemDecoration.VERTICAL))
            adapter = this@TaskEditActivity.adapter
        }
        root.addView(recycler, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val addBtn = com.google.android.material.button.MaterialButton(this).apply { text = "＋ 添加步骤"; setOnClickListener { showAddStepDialog() } }
        val saveBtn = com.google.android.material.button.MaterialButton(this).apply { text = "保存"; setOnClickListener { save() } }
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(addBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(Ui.dp(this@TaskEditActivity, 20), Ui.dp(this@TaskEditActivity, 8), Ui.dp(this@TaskEditActivity, 8), Ui.dp(this@TaskEditActivity, 20))
        })
        btns.addView(saveBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(Ui.dp(this@TaskEditActivity, 8), Ui.dp(this@TaskEditActivity, 8), Ui.dp(this@TaskEditActivity, 20), Ui.dp(this@TaskEditActivity, 20))
        })
        root.addView(btns)
        setContentView(root)
    }

    private fun fieldRow(label: String, et: EditText): View {
        val row = Ui.hRow(this)
        row.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 4))
        row.addView(Ui.text(this, label, 13, Ui.textColor(this, true)))
        row.addView(et, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun navigate(task: TaskDef, path: String): MutableList<TaskStep> {
        val segs = path.split(".")
        if (segs.isEmpty() || segs[0] != "steps") return task.steps
        var cur: MutableList<TaskStep> = task.steps
        var i = 1
        while (i < segs.size) {
            val idx = segs[i].toIntOrNull() ?: return task.steps
            val step = cur.getOrNull(idx) ?: return task.steps
            i++
            if (i < segs.size) {
                cur = if (segs[i] == "elseChildren") step.elseChildren else step.children
                i++
            }
        }
        return cur
    }

    private fun bindStep(v: View, s: TaskStep, pos: Int) {
        val ctx = this
        v.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 10), Ui.dp(ctx, 20), Ui.dp(ctx, 10))
        val col = Ui.vRow(ctx)
        val row = Ui.hRow(ctx)
        row.addView(Ui.text(ctx, "${pos + 1}.", 14, 0xFF1A1C25.toInt(), true))
        row.addView(Ui.text(ctx, s.name.ifEmpty { s.type }, 15, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val isControl = s.type == "logic.if" || s.type == "logic.loop"
        row.addView(Ui.pill(ctx, if (isControl) (if (s.type == "logic.if") "条件" else "循环") else "工具",
            if (isControl) 0xFFFF9F43.toInt() else 0xFF1A1C25.toInt()))
        col.addView(row)
        col.addView(Ui.text(ctx, describeStep(s), 12, Ui.textColor(ctx, true)))
        v.setOnClickListener { editStep(s) }
        v.setOnLongClickListener {
            val popup = androidx.appcompat.widget.PopupMenu(this, v)
            popup.menu.add("编辑")
            popup.menu.add("上移")
            popup.menu.add("下移")
            if (isControl) popup.menu.add("编辑分支")
            popup.menu.add("复制")
            popup.menu.add("删除")
            popup.setOnMenuItemClickListener { item ->
                when (item.title.toString()) {
                    "编辑" -> editStep(s)
                    "上移" -> {
                        if (pos > 0) {
                            val tmp = steps[pos - 1]
                            steps[pos - 1] = s
                            steps[pos] = tmp
                        }
                        adapter.notifyDataSetChanged()
                    }
                    "下移" -> {
                        if (pos < steps.size - 1) {
                            val tmp = steps[pos + 1]
                            steps[pos + 1] = s
                            steps[pos] = tmp
                        }
                        adapter.notifyDataSetChanged()
                    }
                    "编辑分支" -> openBranch(s, pos)
                    "复制" -> { steps.add(pos + 1, s.copy().apply { id = Store.newId(); children = s.children.map { it.copy() }.toMutableList(); elseChildren = s.elseChildren.map { it.copy() }.toMutableList() }); adapter.notifyDataSetChanged() }
                    "删除" -> { steps.removeAt(pos); adapter.notifyDataSetChanged() }
                }
                true
            }
            popup.show()
            true
        }
        (v as androidx.constraintlayout.widget.ConstraintLayout).addView(col)
    }

    private fun describeStep(s: TaskStep): String = when (s.type) {
        "logic.if" -> "如果: ${s.params.optStr("condition", "条件")}（then ${s.children.size} 步 / else ${s.elseChildren.size} 步）"
        "logic.loop" -> "循环 ${s.params.optStr("count", "1")} 次（${s.children.size} 步）"
        else -> {
            val t = ToolRegistry.get(s.type)
            t?.params?.mapNotNull { p ->
                val v = s.params.optStr(p.key)
                if (v.isNotBlank() && p.type != ParamType.BOOLEAN) "${p.label}=$v" else null
            }?.take(3)?.joinToString(", ")?.take(80) ?: "步骤"
        }
    }

    private fun showAddStepDialog() {
        val items = mutableListOf<String>()
        val ids = mutableListOf<String>()
        items.add("── 控制流 ──"); ids.add("_sep")
        items.add("条件分支 (if)"); ids.add("logic.if")
        items.add("循环 (loop)"); ids.add("logic.loop")
        for (cat in ToolRegistry.categories()) {
            items.add("── $cat ──"); ids.add("_sep")
            ToolRegistry.all().filter { it.category == cat }.forEach { t ->
                items.add("${t.name} (${t.id})"); ids.add(t.id)
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("选择步骤类型")
            .setItems(items.toTypedArray()) { _, which ->
                val id = ids[which]
                if (id == "_sep") return@setItems
                val s = if (id == "logic.if") TaskStep(Store.newId(), "logic.if", "条件判断", JSONObject())
                else if (id == "logic.loop") TaskStep(Store.newId(), "logic.loop", "循环", JSONObject().put("count", "1"))
                else {
                    val tool = ToolRegistry.get(id)
                    if (tool == null) return@setItems
                    TaskStep(Store.newId(), id, tool.name, JSONObject())
                }
                steps.add(s); adapter.notifyDataSetChanged()
            }
            .show()
    }

    private fun openBranch(s: TaskStep, pos: Int) {
        val isIf = s.type == "logic.if"
        val menu = if (isIf) arrayOf("then 分支（成立时）", "else 分支（不成立时）") else arrayOf("循环体")
        val paths = if (isIf) arrayOf("$path.$pos.children", "$path.$pos.elseChildren") else arrayOf("$path.$pos.children")
        MaterialAlertDialogBuilder(this)
            .setTitle("编辑分支：${s.name}")
            .setItems(menu) { _, which ->
                startActivity(android.content.Intent(this, TaskEditActivity::class.java)
                    .putExtra("task_id", task.id).putExtra("path", paths[which]))
            }
            .show()
    }

    private fun editStep(s: TaskStep) {
        if (s.type == "logic.if") { editControlStep(s, true); return }
        if (s.type == "logic.loop") { editControlStep(s, false); return }
        val tool = ToolRegistry.get(s.type) ?: run { toast("未知工具"); return }
        showToolStepDialog(s, tool)
    }

    private fun editControlStep(s: TaskStep, isIf: Boolean) {
        val ctx = this
        val scroll = ScrollView(ctx)
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(ctx, 24), Ui.dp(ctx, 8), Ui.dp(ctx, 24), 0) }
        val etName = TextInputEditText(ctx).apply { setText(s.name); hint = "步骤名称" }
        content.addView(etName)
        val etVal = TextInputEditText(ctx).apply {
            hint = if (isIf) "条件表达式" else "循环次数"
            setText(if (isIf) s.params.optStr("condition") else s.params.optStr("count", "1"))
        }
        content.addView(etVal)
        if (isIf) {
            content.addView(Ui.text(ctx,
                "支持 == != > < >= <= contains，逻辑 and/or/not；变量用 \$name\n示例：\${last_output} contains 成功", 12, Ui.textColor(ctx, true)))
        }
        scroll.addView(content)
        MaterialAlertDialogBuilder(ctx)
            .setTitle(if (isIf) "条件分支" else "循环")
            .setView(scroll)
            .setPositiveButton("保存") { _, _ ->
                s.name = etName.text?.toString()?.ifEmpty { if (isIf) "条件判断" else "循环" }.orEmpty()
                if (isIf) s.params.put("condition", etVal.text?.toString() ?: "false")
                else s.params.put("count", etVal.text?.toString() ?: "1")
                adapter.notifyDataSetChanged()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showToolStepDialog(s: TaskStep, tool: Tool) {
        val ctx = this
        val scroll = ScrollView(ctx)
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(ctx, 24), Ui.dp(ctx, 8), Ui.dp(ctx, 24), 0) }

        val etName = TextInputEditText(ctx).apply { setText(s.name); hint = "步骤名称" }
        content.addView(etName)

        val prompts = Store.getPrompts()
        if (prompts.isNotEmpty()) {
            val sp = androidx.appcompat.widget.AppCompatSpinner(ctx)
            val names = listOf("（不使用提示词模板）") + prompts.map { it.name }
            sp.adapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, names)
            val sel = names.indexOfFirst { it == s.params.optStr("_promptName") }
            sp.setSelection(if (sel >= 0) sel else 0)
            content.addView(Ui.text(ctx, "提示词模板（自动填充指令）", 13, Ui.textColor(ctx, true)))
            content.addView(sp)
            sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (position > 0) {
                        val p = prompts[position - 1]
                        s.params.put("_promptName", p.name)
                        s.params.put("prompt", p.content)
                    } else s.params.put("_promptName", "")
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        val inputs = mutableListOf<Triple<String, ParamType, View>>()
        for (param in tool.params) {
            content.addView(Ui.text(ctx, param.label + (if (param.required) " *" else ""), 14, bold = true))
            when (param.type) {
                ParamType.BOOLEAN -> {
                    val sw = Switch(ctx).apply { isChecked = s.params.optStr(param.key, "false") != "false" }
                    content.addView(sw)
                    inputs.add(Triple(param.key, param.type, sw))
                }
                ParamType.SELECT -> {
                    val sp = androidx.appcompat.widget.AppCompatSpinner(ctx)
                    sp.adapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, param.options)
                    val cur = s.params.optStr(param.key)
                    sp.setSelection(param.options.indexOf(cur).coerceAtLeast(0))
                    content.addView(sp)
                    inputs.add(Triple(param.key, param.type, sp))
                }
                else -> {
                    val et = TextInputEditText(ctx).apply {
                        setText(s.params.optStr(param.key))
                        hint = param.placeholder
                        if (param.type == ParamType.NUMBER) inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                        if (param.type == ParamType.TEXTAREA) { minLines = 3; gravity = android.view.Gravity.TOP }
                    }
                    content.addView(et)
                    inputs.add(Triple(param.key, param.type, et))
                }
            }
        }

        content.addView(Ui.text(ctx, "高级", 14, bold = true))
        val etTimeout = TextInputEditText(ctx).apply {
            setText(s.params.optStr("_timeout", "60")); hint = "超时（秒）"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        content.addView(etTimeout)
        val etOutVar = TextInputEditText(ctx).apply {
            setText(s.params.optStr("_outVar")); hint = "输出保存到变量名（可选）"
        }
        content.addView(etOutVar)

        scroll.addView(content)
        MaterialAlertDialogBuilder(ctx)
            .setTitle(tool.name)
            .setView(scroll)
            .setPositiveButton("保存") { _, _ ->
                s.name = etName.text?.toString()?.ifEmpty { tool.name }.orEmpty()
                for ((key, type, view) in inputs) {
                    when (type) {
                        ParamType.BOOLEAN -> s.params.put(key, if ((view as Switch).isChecked) "true" else "false")
                        ParamType.SELECT -> s.params.put(key, (view as androidx.appcompat.widget.AppCompatSpinner).selectedItem?.toString() ?: "")
                        else -> s.params.put(key, (view as TextInputEditText).text?.toString() ?: "")
                    }
                }
                s.params.put("_timeout", etTimeout.text?.toString() ?: "60")
                s.params.put("_outVar", etOutVar.text?.toString() ?: "")
                adapter.notifyDataSetChanged()
                toast("已保存步骤")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun save() {
        etTaskName?.let { et ->
            val name = et.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) { toast("任务名不能为空"); return }
            task.name = name
        }
        etGroup?.let { task.group = it.text?.toString()?.trim()?.ifEmpty { "默认" } ?: "默认" }
        val list = Store.getTasks().toMutableList()
        val idx = list.indexOfFirst { it.id == task.id }
        if (idx >= 0) list[idx] = task else list.add(task)
        Store.saveTasks(list)
        toast("已保存")
        finish()
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }
}
