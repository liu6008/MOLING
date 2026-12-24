package com.autopilot.app.ui

import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.plugins.PluginManager
import com.autopilot.app.plugins.PluginManifest
import com.autopilot.app.plugins.PluginStore
import com.autopilot.app.data.Store
import com.autopilot.app.tools.ToolRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class PluginCenterActivity : AppCompatActivity() {

    private lateinit var listBox: LinearLayout

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val code = try {
                contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            } catch (e: Exception) { "" }
            if (code.isBlank()) toast("读取文件失败") else importCode(code)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(this@PluginCenterActivity))
        }
        root.addView(Ui.text(this, "插件中心", 20, bold = true).apply {
            setPadding(Ui.dp(this@PluginCenterActivity, 20), Ui.dp(this@PluginCenterActivity, 20),
                Ui.dp(this@PluginCenterActivity, 20), Ui.dp(this@PluginCenterActivity, 2))
        })
        root.addView(Ui.text(this, "导入 JS 插件即可给「MOLING」增加自定义工具。请只安装你信任的插件——获得授权的插件可代你联网、读写其私有存储，甚至操作手机。",
            12, Ui.textColor(this, true)).apply {
            setPadding(Ui.dp(this@PluginCenterActivity, 20), 0, Ui.dp(this@PluginCenterActivity, 20), Ui.dp(this@PluginCenterActivity, 8))
        })

        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        box.addView(Ui.sectionTitle(this, "导入"))
        val opCard = Ui.card(this, padding = 6)
        opCard.addView(actionRow("从文件导入插件", "选择 .js / .mo.js 插件脚本") {
            try { pickFile.launch(arrayOf("*/*")) } catch (_: Exception) { toast("无法打开文件选择器") }
        })
        opCard.addView(divider())
        opCard.addView(actionRow("粘贴代码导入", "把插件源码粘贴进来") { showPasteImport() })
        opCard.addView(divider())
        opCard.addView(actionRow("查看示范插件", "内置零权限示例，可一键导入（默认不启用）") { showDemo() })
        box.addView(opCard)

        box.addView(Ui.sectionTitle(this, "AI 可见性"))
        val visCard = Ui.card(this, padding = 6)
        val visRow = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@PluginCenterActivity, 12), Ui.dp(this@PluginCenterActivity, 10),
                Ui.dp(this@PluginCenterActivity, 12), Ui.dp(this@PluginCenterActivity, 10))
        }
        val visCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        visCol.addView(Ui.text(this, "插件半懒加载（省 token）", 15, bold = true))
        visCol.addView(Ui.text(this, "开启后只把插件工具的名字给 AI，并在名字后提示它先用 tool__load 读用法；不读也能直接调用，失败由 AI 自负。关闭则恢复完整注入，与原来一模一样（默认关闭）。新对话生效。",
            12, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@PluginCenterActivity, 2), Ui.dp(this@PluginCenterActivity, 8), 0)
        })
        visRow.addView(visCol)
        val visSw = Switch(this)
        visSw.isChecked = Store.isPluginLazy()
        visSw.setOnCheckedChangeListener { _, on ->
            Store.setPluginLazy(on)
            toast(if (on) "已开启插件半懒加载，新对话生效" else "已关闭，插件工具恢复完整注入")
        }
        visRow.addView(visSw)
        visCard.addView(visRow)
        box.addView(visCard)

        box.addView(Ui.sectionTitle(this, "已安装插件"))
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(listBox)

        scroll.addView(box)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        listBox.removeAllViews()
        val files = PluginStore.listFiles(this)
        if (files.isEmpty()) {
            val card = Ui.card(this)
            card.addView(Ui.text(this, "还没有安装插件。\n可点上方「查看示范插件」体验，或从文件 / 粘贴代码导入。",
                13, Ui.textColor(this, true)))
            listBox.addView(card)
            return
        }
        val errors = PluginManager.loadErrors()
        for (f in files) {
            val mf = PluginStore.loadManifest(this, f) ?: continue
            listBox.addView(pluginCard(mf, errors[mf.id]))
        }
    }

    private fun pluginCard(mf: PluginManifest, loadError: String?): View {
        val card = Ui.card(this)
        val row = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@PluginCenterActivity, 12), Ui.dp(this@PluginCenterActivity, 10),
                Ui.dp(this@PluginCenterActivity, 12), Ui.dp(this@PluginCenterActivity, 10))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, "${mf.name}  v${mf.version}", 15, bold = true))
        val enabled = PluginStore.isEnabled(this, mf.id)
        val toolN = ToolRegistry.pluginToolIds(mf.id).size
        val grantText = if (mf.grants.isEmpty()) "纯本地 · 无特殊权限"
            else mf.grants.joinToString("、") { grantName(it) }
        col.addView(Ui.text(this, grantText + " · " + if (enabled) "$toolN 个工具已启用" else "已停用",
            12, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@PluginCenterActivity, 2), Ui.dp(this@PluginCenterActivity, 6), 0)
        })
        if (mf.description.isNotBlank())
            col.addView(Ui.text(this, mf.description, 12, Ui.textColor(this, true)))
        if (enabled && loadError != null)
            col.addView(Ui.text(this, "⚠ $loadError", 12, 0xFFD0342C.toInt()).apply {
                setPadding(0, Ui.dp(this@PluginCenterActivity, 4), 0, 0)
            })
        row.addView(col)

        val sw = Switch(this)
        sw.isChecked = enabled
        sw.setOnCheckedChangeListener { _, on ->
            if (on) tryEnable(mf, sw) else disable(mf)
        }
        row.addView(sw)
        card.addView(row)

        card.setOnClickListener { showDetail(mf) }
        return card
    }

    private fun tryEnable(mf: PluginManifest, sw: Switch) {
        if (mf.grants.isEmpty()) {
            doEnable(mf)
            return
        }
        val msg = "插件「${mf.name}」申请以下能力，启用即表示你授权：\n\n" +
            mf.grants.joinToString("\n") { "• ${grantName(it)}：${grantDesc(it)}" } +
            "\n\n其中「代你执行内置工具」等同于允许它按你的指令操作手机（点击、文件、网络等）。确定启用吗？"
        MaterialAlertDialogBuilder(this)
            .setTitle("插件授权")
            .setMessage(msg)
            .setPositiveButton("同意并启用") { _, _ -> doEnable(mf) }
            .setNegativeButton("取消") { _, _ -> sw.isChecked = false }
            .setOnCancelListener { sw.isChecked = false }
            .show()
    }

    private fun doEnable(mf: PluginManifest) {
        PluginStore.setEnabled(this, mf.id, true)
        toast("正在启用「${mf.name}」…")
        Thread {
            val err = PluginManager.loadPlugin(this, mf.id)
            runOnUiThread {
                if (err != null) {
                    PluginStore.setEnabled(this, mf.id, false)
                    ToolRegistry.unregisterPluginTools(mf.id)
                    toast("启用失败：$err")
                } else {
                    toast("「${mf.name}」已启用")
                }
                refresh()
            }
        }.start()
    }

    private fun disable(mf: PluginManifest) {
        PluginStore.setEnabled(this, mf.id, false)
        ToolRegistry.unregisterPluginTools(mf.id)
        toast("已停用「${mf.name}」")
        refresh()
    }

    private fun showDetail(mf: PluginManifest) {
        val enabled = PluginStore.isEnabled(this, mf.id)
        val tools = ToolRegistry.pluginToolIds(mf.id)
        val sb = StringBuilder()
        sb.append("ID：${mf.id}\n版本：${mf.version}\n状态：${if (enabled) "已启用" else "已停用"}\n")
        sb.append("权限：${if (mf.grants.isEmpty()) "无" else mf.grants.joinToString("、") { grantName(it) }}\n")
        sb.append("提供工具：${if (tools.isEmpty()) "—" else tools.joinToString("、")}\n")
        PluginManager.loadErrors()[mf.id]?.let { sb.append("\n加载错误：$it\n") }
        MaterialAlertDialogBuilder(this)
            .setTitle(mf.name)
            .setMessage(sb.toString())
            .setPositiveButton("查看源码") { _, _ -> showSource(mf) }
            .setNeutralButton("删除插件") { _, _ -> confirmDelete(mf) }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showSource(mf: PluginManifest) {
        val code = try { PluginStore.fileFor(this, mf.id).readText(Charsets.UTF_8) } catch (_: Exception) { "读取失败" }
        val tv = TextView(this).apply {
            text = code; textSize = 11f
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(Ui.dp(this@PluginCenterActivity, 12), Ui.dp(this@PluginCenterActivity, 12),
                Ui.dp(this@PluginCenterActivity, 12), Ui.dp(this@PluginCenterActivity, 12))
        }
        val sc = ScrollView(this).apply { addView(tv) }
        MaterialAlertDialogBuilder(this).setTitle("源码 · ${mf.name}")
            .setView(sc).setPositiveButton("关闭", null).show()
    }

    private fun confirmDelete(mf: PluginManifest) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除插件")
            .setMessage("确定删除「${mf.name}」？将同时停用并清除它的全部私有数据，此操作不可恢复。")
            .setPositiveButton("删除") { _, _ ->
                PluginStore.setEnabled(this, mf.id, false)
                ToolRegistry.unregisterPluginTools(mf.id)
                PluginStore.delete(this, mf.id)
                toast("已删除")
                refresh()
            }
            .setNegativeButton("取消", null).show()
    }

    private fun showPasteImport() {
        val et = EditText(this).apply {
            hint = "把插件源码（含 ==MOPlugin== 头部）粘贴到这里"
            minLines = 10; setTextIsSelectable(true)
            setPadding(Ui.dp(this@PluginCenterActivity, 12), Ui.dp(this@PluginCenterActivity, 8), Ui.dp(this@PluginCenterActivity, 12), Ui.dp(this@PluginCenterActivity, 8))
        }
        val sc = ScrollView(this).apply { addView(et) }
        MaterialAlertDialogBuilder(this).setTitle("粘贴代码导入")
            .setView(sc)
            .setPositiveButton("导入") { _, _ -> importCode(et.text.toString()) }
            .setNegativeButton("取消", null).show()
    }

    private fun showDemo() {
        val tv = TextView(this).apply {
            text = PluginStore.DEMO_CODE; textSize = 11f; setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(Ui.dp(this@PluginCenterActivity, 12), Ui.dp(this@PluginCenterActivity, 12), Ui.dp(this@PluginCenterActivity, 12), Ui.dp(this@PluginCenterActivity, 12))
        }
        val sc = ScrollView(this).apply { addView(tv) }
        MaterialAlertDialogBuilder(this).setTitle("示范插件（默认不启用）")
            .setView(sc)
            .setPositiveButton("一键导入") { _, _ -> importCode(PluginStore.DEMO_CODE) }
            .setNegativeButton("关闭", null).show()
    }

    private fun importCode(code: String) {
        if (code.isBlank()) { toast("内容为空"); return }
        val (id, err) = PluginStore.save(this, code)
        if (err != null) { toast("导入失败：$err"); return }
        toast("已导入（默认停用，需手动开启）")
        refresh()
    }

    private fun actionRow(title: String, sub: String, onClick: () -> Unit): View {
        val row = Ui.hRow(this).apply {
            setPadding(Ui.dp(this@PluginCenterActivity, 10), Ui.dp(this@PluginCenterActivity, 10),
                Ui.dp(this@PluginCenterActivity, 10), Ui.dp(this@PluginCenterActivity, 10))
            isClickable = true
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, title, 15, bold = true))
        col.addView(Ui.text(this, sub, 12, Ui.textColor(this, true)).apply {
            setPadding(0, Ui.dp(this@PluginCenterActivity, 2), Ui.dp(this@PluginCenterActivity, 6), 0)
        })
        row.addView(col)
        row.addView(Ui.text(this, "›", 22, Ui.textColor(this, true)))
        return row
    }

    private fun divider(): View {
        val v = View(this)
        v.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        v.setBackgroundColor(0x22000000)
        return v
    }

    private fun grantName(g: String): String = when (g) {
        PluginStore.GRANT_HTTP -> "网络访问"
        PluginStore.GRANT_STORE -> "私有存储"
        PluginStore.GRANT_CALL -> "代你执行内置工具"
        else -> g
    }
    private fun grantDesc(g: String): String = when (g) {
        PluginStore.GRANT_HTTP -> "插件可访问你给出的 http/https 网址（含读取返回内容）"
        PluginStore.GRANT_STORE -> "插件可在自己的私有空间存取数据，与其它插件隔离"
        PluginStore.GRANT_CALL -> "插件可调用本应用内置工具，等同按你的指令操作手机"
        else -> ""
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
