package com.autopilot.app.ui

import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autopilot.app.ai.LlmClient
import com.autopilot.app.data.ModelConfig
import com.autopilot.app.data.Store
import com.autopilot.app.data.Store.newId
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class ModelsFragment : Fragment() {

    private lateinit var list: MutableList<ModelConfig>
    private lateinit var adapter: SimpleAdapter<ModelConfig>
    private lateinit var recycler: RecyclerView

    override fun onCreateView(inflater: android.view.LayoutInflater, container: android.view.ViewGroup?, savedInstanceState: android.os.Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.bgColor(ctx)) }

        val header = Ui.text(ctx, "模型管理", 24, bold = true)
        header.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 24), Ui.dp(ctx, 20), Ui.dp(ctx, 4))
        root.addView(header)
        val sub = Ui.text(ctx, "配置自定义 AI 模型，密钥加密存储", 13, Ui.textColor(ctx, true))
        sub.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), Ui.dp(ctx, 8))
        root.addView(sub)

        list = Store.getModels()
        adapter = SimpleAdapter(list) { v, m, _ -> bindItem(v, m) }
        recycler = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            addItemDecoration(DividerItemDecoration(ctx, DividerItemDecoration.VERTICAL))
            adapter = this@ModelsFragment.adapter
        }
        root.addView(recycler, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val fab = FloatingActionButton(ctx).apply {
            setImageResource(android.R.drawable.ic_input_add)
            contentDescription = "添加模型"
        }
        fab.setOnClickListener {
            val cfg = ModelConfig().apply { id = newId() }
            startActivity(Intent(ctx, ModelEditActivity::class.java).putExtra("model_json", cfgToJson(cfg)))
        }
        val fabLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = android.view.Gravity.END
            setMargins(0, -Ui.dp(ctx, 72), Ui.dp(ctx, 20), Ui.dp(ctx, 20))
        }
        root.addView(fab, fabLp)

        refresh()
        return root
    }

    private fun bindItem(v: View, m: ModelConfig) {
        val ctx = v.context
        v.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 12), Ui.dp(ctx, 20), Ui.dp(ctx, 12))
        val col = Ui.vRow(ctx)
        val row = Ui.hRow(ctx)
        row.addView(Ui.text(ctx, m.name.ifEmpty { "(未命名)" }, 16, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Ui.pill(ctx, if (m.tested) "已测试" else "未测试", if (m.tested) 0xFF00B894.toInt() else 0xFF8A8F9C.toInt()))
        col.addView(row)
        col.addView(Ui.text(ctx, m.baseUrl, 12, Ui.textColor(ctx, true)))
        col.addView(Ui.text(ctx, "模型: ${m.model.ifEmpty { "未设置" }}", 12, Ui.textColor(ctx, true)))
        v.setOnClickListener {
            startActivity(Intent(ctx, ModelEditActivity::class.java).putExtra("model_json", cfgToJson(m)))
        }
        v.setOnLongClickListener {
            val popup = androidx.appcompat.widget.PopupMenu(v.context, v)
            popup.menu.add("设为默认")
            popup.menu.add("连接测试")
            popup.menu.add("删除")
            popup.setOnMenuItemClickListener { item ->
                when (item.title.toString()) {
                    "设为默认" -> { Store.setLastModel(m.id); toast("已设为默认模型"); refresh() }
                    "连接测试" -> testModel(m)
                    "删除" -> { Store.saveModels(Store.getModels().filter { it.id != m.id }); refresh() }
                }
                true
            }
            popup.show()
            true
        }
        (v as androidx.constraintlayout.widget.ConstraintLayout).addView(col)
    }

    private fun testModel(m: ModelConfig) {
        toast("正在测试 ${m.name} …")
        val cfg = m.copy()
        lifecycleScope.launch(Dispatchers.IO) {
            val (ok, msg) = LlmClient.testConnection(cfg)
            withContext(Dispatchers.Main) {
                val cur = Store.getModel(m.id)
                if (cur != null) {
                    cur.tested = ok
                    Store.saveModels(Store.getModels().map { if (it.id == cur.id) cur else it })
                    refresh()
                }
                if (ok) toast("测试成功: $msg") else toast("测试失败: $msg")
            }
        }
    }

    private fun cfgToJson(m: ModelConfig): String {
        val o = JSONObject()
        o.put("id", m.id); o.put("name", m.name); o.put("baseUrl", m.baseUrl)
        o.put("apiKey", m.apiKey); o.put("model", m.model)
        o.put("temperature", m.temperature); o.put("maxTokens", m.maxTokens)
        o.put("topP", m.topP); o.put("extraHeaders", m.extraHeaders)
        o.put("customPath", m.customPath); o.put("tested", m.tested); o.put("note", m.note)
        return o.toString()
    }

    private fun refresh() {
        if (!::adapter.isInitialized) return
        list.clear(); list.addAll(Store.getModels()); adapter.notifyDataSetChanged()
        if (list.isEmpty()) toast("点击右下角 + 添加模型")
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun toast(s: String) {
        android.widget.Toast.makeText(requireContext(), s, android.widget.Toast.LENGTH_SHORT).show()
    }
}
