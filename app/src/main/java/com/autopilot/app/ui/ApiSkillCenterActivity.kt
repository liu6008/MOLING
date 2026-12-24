package com.autopilot.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autopilot.app.data.ApiSkills
import com.autopilot.app.data.SkillStore

class ApiSkillCenterActivity : AppCompatActivity() {

    private lateinit var adapter: SimpleAdapter<ApiSkills.Def>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = this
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

        root.addView(Ui.text(ctx, "API 技能管理中心", 24, bold = true).apply {
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 6), Ui.dp(ctx, 20), Ui.dp(ctx, 4))
        })
        root.addView(Ui.text(ctx, "每个技能可配多套模型与密钥，密钥加密存储", 13, Ui.textColor(ctx, true)).apply {
            setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), Ui.dp(ctx, 10))
        })

        val recycler = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            addItemDecoration(DividerItemDecoration(ctx, DividerItemDecoration.VERTICAL))
        }
        adapter = SimpleAdapter(ApiSkills.ALL.toMutableList()) { v, d, _ -> bindItem(v, d) }
        recycler.adapter = adapter
        root.addView(recycler, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
    }

    private fun bindItem(v: View, d: ApiSkills.Def) {
        val ctx = v.context
        v.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 14), Ui.dp(ctx, 20), Ui.dp(ctx, 14))

        val col = Ui.vRow(ctx)

        val row = Ui.hRow(ctx)
        row.addView(Ui.text(ctx, d.name, 16, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val n = SkillStore.countOf(ctx, d.id)
        val cfg = SkillStore.active(ctx, d.id)
        val ready = cfg?.apiKey?.isNotBlank() == true || cfg?.providerOf() == "edge"
        row.addView(Ui.pill(
            ctx,
            when {
                n == 0 -> "未配置"
                ready -> "$n 个 · 已配置"
                else -> "$n 个 · 待填密钥"
            },
            if (ready) 0xFF00B894.toInt() else 0xFF8A8F9C.toInt()
        ))
        col.addView(row)

        col.addView(Ui.text(ctx, d.desc, 12, Ui.textColor(ctx, true)).apply {
            setPadding(0, Ui.dp(ctx, 3), 0, 0)
        })
        val priceText = if (d.id == ApiSkills.TTS && cfg?.providerOf() == "edge") "免费" else d.price
        if (n > 0) {
            col.addView(Ui.text(ctx, "当前：${SkillStore.displayName(ctx, d.id)}  ·  $priceText", 12, Ui.textColor(ctx, true)).apply {
                setPadding(0, Ui.dp(ctx, 2), 0, 0)
            })
        } else {
            col.addView(Ui.text(ctx, priceText, 12, Ui.textColor(ctx, true)).apply {
                setPadding(0, Ui.dp(ctx, 2), 0, 0)
            })
        }

        v.setOnClickListener {
            startActivity(Intent(ctx, ApiSkillListActivity::class.java).putExtra("skill", d.id))
        }
        (v as android.view.ViewGroup).addView(col, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) adapter.notifyDataSetChanged()
    }
}
