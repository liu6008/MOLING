package com.autopilot.app.ui

import android.content.Intent
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autopilot.app.data.Store
import com.autopilot.app.data.TaskDef
import com.autopilot.app.data.Store.newId
import com.autopilot.app.engine.TaskEngine
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton

class TasksFragment : Fragment() {

    private lateinit var list: MutableList<TaskDef>
    private lateinit var adapter: SimpleAdapter<TaskDef>

    override fun onCreateView(inflater: android.view.LayoutInflater, container: android.view.ViewGroup?, savedInstanceState: android.os.Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.bgColor(ctx)) }

        val header = Ui.text(ctx, "任务", 24, bold = true)
        header.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 24), Ui.dp(ctx, 20), Ui.dp(ctx, 4))
        root.addView(header)
        val sub = Ui.text(ctx, "创建自动化流程，顺序/分支/循环执行", 13, Ui.textColor(ctx, true))
        sub.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), Ui.dp(ctx, 8))
        root.addView(sub)

        val tplBtn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 12), Ui.dp(ctx, 16), Ui.dp(ctx, 12))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 14).toFloat()
                setColor(0xFFF4F4F6.toInt())
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginStart = Ui.dp(ctx, 20); lp.marginEnd = Ui.dp(ctx, 20); lp.bottomMargin = Ui.dp(ctx, 8)
            layoutParams = lp
            isClickable = true
            val label = Ui.text(ctx, "📋  场景模板库", 14, 0xFF1A1C25.toInt(), true)
            addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Ui.text(ctx, "9 个现成模板  ›", 12, 0xFF8A8F9C.toInt()))
            setOnClickListener { showTemplates() }
        }
        root.addView(tplBtn)

        list = Store.getTasks()
        adapter = SimpleAdapter(list) { v, t, _ -> bindItem(v, t) }
        val recycler = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            addItemDecoration(DividerItemDecoration(ctx, DividerItemDecoration.VERTICAL))
            adapter = this@TasksFragment.adapter
        }
        root.addView(recycler, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val fab = FloatingActionButton(ctx).apply { setImageResource(android.R.drawable.ic_input_add); contentDescription = "新建任务" }
        fab.setOnClickListener {
            val t = TaskDef(id = newId(), name = "新任务")
            Store.saveTasks(Store.getTasks() + t)
            startActivity(Intent(ctx, TaskEditActivity::class.java).putExtra("task_id", t.id))
        }
        root.addView(fab, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = android.view.Gravity.END
            setMargins(0, -Ui.dp(ctx, 72), Ui.dp(ctx, 20), Ui.dp(ctx, 20))
        })

        refresh()
        return root
    }

    private fun bindItem(v: View, t: TaskDef) {
        val ctx = v.context
        v.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 12), Ui.dp(ctx, 20), Ui.dp(ctx, 12))
        val col = Ui.vRow(ctx)
        val row = Ui.hRow(ctx)
        row.addView(Ui.text(ctx, t.name.ifEmpty { "(未命名)" }, 16, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Ui.pill(ctx, t.group.ifEmpty { "默认" }, 0xFF1A1C25.toInt()))
        col.addView(row)
        val stepsDesc = describeSteps(t)
        col.addView(Ui.text(ctx, stepsDesc, 12, Ui.textColor(ctx, true)))
        col.addView(Ui.text(ctx, "共 ${countSteps(t)} 步", 12, Ui.textColor(ctx, true)))

        val runBtn = Ui.text(ctx, "▶ 运行", 14, 0xFF00B894.toInt(), true)
        runBtn.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 4), Ui.dp(ctx, 8), Ui.dp(ctx, 4))
        row.addView(runBtn)
        runBtn.setOnClickListener { confirmRun(t) }

        v.setOnClickListener {
            startActivity(Intent(ctx, TaskEditActivity::class.java).putExtra("task_id", t.id))
        }
        v.setOnLongClickListener {
            val popup = androidx.appcompat.widget.PopupMenu(v.context, v)
            popup.menu.add("编辑")
            popup.menu.add("复制")
            popup.menu.add("桌面快捷方式")
            popup.menu.add("定时执行")
            popup.menu.add("删除")
            popup.setOnMenuItemClickListener { item ->
                when (item.title.toString()) {
                    "编辑" -> startActivity(Intent(ctx, TaskEditActivity::class.java).putExtra("task_id", t.id))
                    "复制" -> {
                        val nt = t.copy(id = newId(), name = t.name + " 副本")
                        Store.saveTasks(Store.getTasks() + nt); refresh(); toast("已复制")
                    }
                    "桌面快捷方式" -> createShortcut(t)
                    "定时执行" -> scheduleTask(t)
                    "删除" -> {
                        MaterialAlertDialogBuilder(ctx).setTitle("删除任务").setMessage("确定删除「${t.name}」？")
                            .setPositiveButton("删除") { _, _ -> Store.saveTasks(Store.getTasks().filter { it.id != t.id }); refresh() }
                            .setNegativeButton("取消", null).show()
                    }
                }
                true
            }
            popup.show()
            true
        }
        (v as androidx.constraintlayout.widget.ConstraintLayout).addView(col)
    }

    private fun describeSteps(t: TaskDef): String {
        if (t.steps.isEmpty()) return "空任务，点击添加步骤"
        return t.steps.take(4).joinToString(" → ") { s ->
            when (s.type) {
                "logic.if" -> "IF"
                "logic.loop" -> "LOOP"
                else -> s.name.ifEmpty { s.type }
            }
        } + (if (t.steps.size > 4) " …" else "")
    }

    private fun countSteps(t: TaskDef): Int {
        fun count(list: List<com.autopilot.app.data.TaskStep>): Int =
            list.sumOf { 1 + count(it.children) + count(it.elseChildren) }
        return count(t.steps)
    }

    private fun confirmRun(t: TaskDef) {
        if (t.steps.isEmpty()) { toast("该任务没有步骤"); return }
        if (TaskEngine.running) { toast("已有任务在运行，请先停止"); return }
        val model = Store.getModels()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("运行任务")
            .setMessage("即将运行「${t.name}」\n${if (model.isEmpty()) "⚠ 尚未配置模型，AI 类步骤将失败" else "模型: ${model.firstOrNull()?.name}"}")
            .setPositiveButton("运行") { _, _ ->
                TaskEngine.onTaskEnd = { ok, msg ->
                    toast(if (ok) "任务完成 ✔" else "任务失败: ${msg.take(100)}")
                    TaskEngine.onTaskEnd = null
                }
                TaskEngine.run(lifecycleScope, t)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun refresh() {
        if (!::adapter.isInitialized) return
        list.clear(); list.addAll(Store.getTasks()); adapter.notifyDataSetChanged()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun toast(s: String) {
        Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()
    }

    private fun showTemplates() {
        try {
            com.autopilot.app.tools.ToolRegistry.init()
            val json = requireContext().assets.open("templates.json").bufferedReader().readText()
            val arr = org.json.JSONArray(json)
            val names = (0 until arr.length()).map { arr.getJSONObject(it).optString("name") }.toTypedArray()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("选择场景模板")
                .setItems(names) { _, i ->
                    val tpl = arr.getJSONObject(i)
                    val stepsArr = tpl.optJSONArray("steps")
                    val steps = mutableListOf<com.autopilot.app.data.TaskStep>()
                    if (stepsArr != null) {
                        for (j in 0 until stepsArr.length()) {
                            val s = stepsArr.getJSONObject(j)
                            val toolId = s.optString("tool")
                            val params = s.optJSONObject("params") ?: org.json.JSONObject()
                            val toolName = com.autopilot.app.tools.ToolRegistry.get(toolId)?.name ?: toolId
                            steps.add(com.autopilot.app.data.TaskStep(
                                id = Store.newId(),
                                type = toolId,
                                name = toolName,
                                params = params
                            ))
                        }
                    }
                    val task = com.autopilot.app.data.TaskDef(
                        id = Store.newId(),
                        name = tpl.optString("name"),
                        description = tpl.optString("desc"),
                        steps = steps
                    )
                    Store.saveTasks(Store.getTasks() + task)
                    refresh()
                    toast("已导入模板: ${task.name}")
                }
                .setNegativeButton("取消", null)
                .show()
        } catch (e: Exception) {
            toast("模板加载失败: ${e.message}")
        }
    }

    private fun createShortcut(t: com.autopilot.app.data.TaskDef) {
        try {
            val shortcutIntent = Intent(requireContext(), com.autopilot.app.ChatActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                putExtra("run_task", t.id)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                val shortcutManager = requireContext().getSystemService(android.content.pm.ShortcutManager::class.java)
                if (shortcutManager != null && shortcutManager.isRequestPinShortcutSupported) {
                    val shortcut = android.content.pm.ShortcutInfo.Builder(requireContext(), "task_${t.id}")
                        .setShortLabel(t.name.take(10))
                        .setLongLabel(t.name)
                        .setIcon(android.graphics.drawable.Icon.createWithResource(requireContext(), com.autopilot.app.R.mipmap.ic_launcher))
                        .setIntent(shortcutIntent)
                        .build()
                    shortcutManager.requestPinShortcut(shortcut, null)
                    toast("已发送到桌面")
                } else {
                    toast("当前启动器不支持快捷方式")
                }
            } else {
                @Suppress("DEPRECATION")
                val addIntent = Intent("com.android.launcher.action.INSTALL_SHORTCUT").apply {
                    putExtra(Intent.EXTRA_SHORTCUT_NAME, t.name)
                    putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE,
                        Intent.ShortcutIconResource.fromContext(requireContext(), com.autopilot.app.R.mipmap.ic_launcher))
                    putExtra(Intent.EXTRA_SHORTCUT_INTENT, shortcutIntent)
                }
                requireContext().sendBroadcast(addIntent)
                toast("已添加到桌面")
            }
        } catch (e: Exception) {
            toast("创建快捷方式失败: ${e.message}")
        }
    }

    private fun scheduleTask(t: com.autopilot.app.data.TaskDef) {
        ScheduleAiDialog.show(
            requireContext(),
            presetMessage = "执行任务：${t.name}",
            title = "定时指令 · ${t.name}"
        ) { refresh() }
    }
}
