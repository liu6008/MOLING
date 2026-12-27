package com.autopilot.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autopilot.app.data.ApiSkills
import com.autopilot.app.data.SkillConfig
import com.autopilot.app.data.SkillStore
import com.autopilot.app.tts.TtsStore
import com.google.android.material.floatingactionbutton.FloatingActionButton

class ApiSkillListActivity : AppCompatActivity() {

    private val skill: String by lazy { intent.getStringExtra("skill") ?: ApiSkills.SEARCH }
    private val items = mutableListOf<SkillConfig>()
    private lateinit var adapter: SimpleAdapter<SkillConfig>
    private lateinit var recycler: RecyclerView
    private var emptyHint: android.widget.TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = this
        val def = ApiSkills.def(skill)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(ctx))
        }

        val bar = Ui.hRow(ctx).apply {
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 4))
        }
        bar.addView(Ui.text(ctx, "‹ 返回", 15, Ui.textColor(ctx, true)).apply {
            setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 6), Ui.dp(ctx, 8), Ui.dp(ctx, 6))
            setOnClickListener { finish() }
        })
        root.addView(bar)

        root.addView(Ui.text(ctx, def.name, 24, bold = true).apply {
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 6), Ui.dp(ctx, 20), Ui.dp(ctx, 4))
        })
        val priceText = if (skill == ApiSkills.TTS && SkillStore.active(ctx, skill)?.providerOf() == "edge")
            "免费 · 不计费" else "${def.endpoint}  ·  ${def.price}"
        root.addView(Ui.text(ctx, priceText, 12, Ui.textColor(ctx, true)).apply {
            setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), Ui.dp(ctx, 10))
        })

        if (skill == ApiSkills.TTS || skill == ApiSkills.SEARCH) {
            val more = Ui.text(
                ctx,
                if (skill == ApiSkills.TTS) "语音合成高级设置（自动播放 / 保留天数 / 格式）  ›"
                else "搜索高级设置（返回条数 / 是否取正文）  ›",
                12, 0xFF3B82F6.toInt()
            ).apply {
                setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 4), Ui.dp(ctx, 20), Ui.dp(ctx, 10))
                setOnClickListener {
                    startActivity(Intent(ctx, SimpleFragmentActivity::class.java)
                        .putExtra("fragment", if (skill == ApiSkills.TTS) "tts" else "search")
                        .putExtra("title", if (skill == ApiSkills.TTS) "语音合成高级设置" else "搜索高级设置"))
                }
            }
            root.addView(more)
        }

        items.addAll(SkillStore.list(ctx, skill))
        adapter = SimpleAdapter(items) { v, c, _ -> bindItem(v, c) }

        emptyHint = Ui.text(
            ctx,
            if (skill == ApiSkills.TTS) "还没有配置。点右下角 ＋ 添加，推荐「微软 Edge（第三方免费通道）」，不用密钥直接能用。"
            else "还没有配置。点右下角 ＋ 添加，选 DeepSeek 官方或自己的中转地址。",
            13, Ui.textColor(ctx, true)
        ).apply {
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 28), Ui.dp(ctx, 20), Ui.dp(ctx, 8))
            visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        }
        root.addView(emptyHint)

        recycler = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            addItemDecoration(DividerItemDecoration(ctx, DividerItemDecoration.VERTICAL))
            adapter = this@ApiSkillListActivity.adapter
        }
        root.addView(recycler, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val fab = FloatingActionButton(ctx).apply {
            setImageResource(android.R.drawable.ic_input_add)
            contentDescription = "添加配置"
            setOnClickListener { pickVendor() }
        }
        root.addView(fab, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = android.view.Gravity.END
            setMargins(0, -Ui.dp(ctx, 72), Ui.dp(ctx, 20), Ui.dp(ctx, 20))
        })

        setContentView(root)
    }

    private fun bindItem(v: View, c: SkillConfig) {
        val ctx = v.context
        v.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 12), Ui.dp(ctx, 20), Ui.dp(ctx, 12))

        val col = Ui.vRow(ctx)
        val row = Ui.hRow(ctx)
        row.addView(Ui.text(ctx, c.name.ifBlank { "(未命名)" }, 16, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val isActive = SkillStore.activeId(ctx, skill) == c.id
        if (isActive) row.addView(Ui.pill(ctx, "当前使用", 0xFF3B82F6.toInt()))
        col.addView(row)

        val masked = when {
            c.providerOf() == "edge" -> "免密钥（Edge）"
            c.apiKey.isBlank() -> "未填密钥"
            else -> "密钥已保存"
        }
        col.addView(Ui.text(ctx, c.baseUrl.ifBlank { if (skill == ApiSkills.TTS) "服务商默认地址" else "默认地址" }, 12, Ui.textColor(ctx, true)))
        col.addView(Ui.text(ctx, "$masked  ·  ${if (c.tested) "已测试" else "未测试"}", 12, Ui.textColor(ctx, true)))

        v.setOnClickListener {
            startActivity(Intent(ctx, ApiSkillEditActivity::class.java)
                .putExtra("skill", skill).putExtra("cfg_id", c.id))
        }
        v.setOnLongClickListener {
            val popup = androidx.appcompat.widget.PopupMenu(ctx, v)
            popup.menu.add("设为当前使用")
            popup.menu.add("删除")
            popup.setOnMenuItemClickListener { item ->
                when (item.title.toString()) {
                    "设为当前使用" -> {
                        SkillStore.setActive(ctx, skill, c.id)
                        toast("已切换到 ${c.name}")
                        refresh()
                    }
                    "删除" -> {
                        SkillStore.delete(ctx, skill, c.id)
                        toast("已删除")
                        refresh()
                    }
                }
                true
            }
            popup.show()
            true
        }
        (v as android.view.ViewGroup).addView(col)
    }

    private fun refresh() {
        items.clear()
        items.addAll(SkillStore.list(this, skill))
        adapter.notifyDataSetChanged()
        emptyHint?.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun pickVendor() {
        val vs = SkillStore.vendors(skill)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("选择服务商")
            .setItems(vs.map { it.label }.toTypedArray()) { _, i ->
                startActivity(Intent(this, ApiSkillEditActivity::class.java)
                    .putExtra("skill", skill)
                    .putExtra("vendor", i))
            }
            .setNegativeButton("取消", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) refresh()

        if (skill == ApiSkills.TTS) TtsStore.enabled(this)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
