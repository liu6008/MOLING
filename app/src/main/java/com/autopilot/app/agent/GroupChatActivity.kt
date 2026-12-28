package com.autopilot.app.agent

import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.text.InputType
import android.text.SpannableString
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autopilot.app.data.AgentRepo
import com.autopilot.app.data.GroupRepo
import com.autopilot.app.ui.Mono
import com.autopilot.app.ui.Ui
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class GroupChatActivity : AppCompatActivity() {

    private lateinit var groupId: String
    private lateinit var recycler: RecyclerView
    private lateinit var adapter: MsgAdapter
    private lateinit var input: EditText
    private lateinit var memberPanel: LinearLayout
    private lateinit var memberScroll: android.widget.ScrollView
    private lateinit var memberGrid: GridLayout
    private lateinit var quickMentions: LinearLayout
    private lateinit var quickMentionScroll: HorizontalScrollView
    private lateinit var titleView: TextView
    private lateinit var countView: TextView
    private lateinit var emptyView: TextView
    private var panelOpen = false
    private var lastSig = ""
    private var loading = false

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() { load(); handler.postDelayed(this, 2000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        groupId = intent.getStringExtra("group_id").orEmpty()
        if (groupId.isBlank()) { finish(); return }
        val ctx = this

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(ctx))
        }

        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 4), 0)
            setBackgroundColor(Ui.bgColor(ctx))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 56))
        }
        bar.addView(TextView(ctx).apply {
            text = "‹"
            textSize = 26f
            setTextColor(Ui.textColor(ctx))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 36), ViewGroup.LayoutParams.MATCH_PARENT)
            Ui.clickable(this) { finish() }
        })
        val titleWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleView = TextView(ctx).apply {
            text = GroupRepo.groupName(ctx, groupId)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Ui.textColor(ctx))
            maxLines = 1
        }
        titleWrap.addView(titleView)
        countView = TextView(ctx).apply {
            text = " (${GroupRepo.members(ctx, groupId).size})"
            textSize = 13f
            setTextColor(Ui.textColor(ctx, true))
        }
        titleWrap.addView(countView)
        bar.addView(titleWrap)
        val more = TextView(ctx).apply {
            text = "⋯"
            textSize = 20f
            setTextColor(Ui.textColor(ctx))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 40), ViewGroup.LayoutParams.MATCH_PARENT)
            Ui.clickable(this) { showMoreMenu(this) }
        }
        bar.addView(more)
        root.addView(bar)

        memberPanel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.cardColor(ctx))
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 10))
            background = Ui.rounded(ctx, Ui.cardColor(ctx), 16, 0x14000000, 1)
            elevation = Ui.dpf(ctx, 2f).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(Ui.dp(ctx, 12), Ui.dp(ctx, 4), Ui.dp(ctx, 12), Ui.dp(ctx, 4)) }
            visibility = View.GONE
        }
        memberGrid = GridLayout(ctx).apply { columnCount = 4 }
        memberScroll = android.widget.ScrollView(ctx).apply {
            isFillViewport = false
            addView(memberGrid)
        }
        memberPanel.addView(memberScroll)
        root.addView(memberPanel)

        recycler = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx).apply { setStackFromEnd(true) }
            adapter = MsgAdapter()
            setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 8), Ui.dp(ctx, 4), Ui.dp(ctx, 8))
            clipToPadding = false
            itemAnimator = null
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            minimumHeight = 0
        }
        adapter = recycler.adapter as MsgAdapter
        val listWrap = android.widget.FrameLayout(ctx)
        listWrap.addView(recycler, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        emptyView = TextView(ctx).apply {
            text = if (GroupRepo.members(ctx, groupId).isEmpty())
                "这个群还没有成员\n点右上角 ⋯ → 邀请成员" else "还没有消息\n发一句试试"
            textSize = 14f
            setTextColor(Ui.textColor(ctx, true))
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.5f)
            visibility = View.GONE
        }
        listWrap.addView(emptyView, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(listWrap, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        quickMentionScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        quickMentions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 4), Ui.dp(ctx, 12), Ui.dp(ctx, 4))
        }
        quickMentionScroll.addView(quickMentions)
        root.addView(quickMentionScroll)

        val inputBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 8), Ui.dp(ctx, 12), Ui.dp(ctx, 10))
            setBackgroundColor(Ui.cardColor(ctx))
            elevation = Ui.dpf(ctx, 2f).toFloat()
        }
        inputBar.addView(TextView(ctx).apply {
            text = "@"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Ui.ACCENT)
            gravity = Gravity.CENTER
            background = Ui.rounded(ctx, Ui.SOFT_BLUE, 18, 0x334F6BFF, 1)
            val s = Ui.dp(ctx, 36)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = Ui.dp(ctx, 8) }
            Ui.clickable(this) { toggleMemberPanel() }
        })
        inputBar.addView(TextView(ctx).apply {
            text = "协"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            background = Ui.rounded(ctx, Ui.ACCENT, 18)
            val s = Ui.dp(ctx, 36)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = Ui.dp(ctx, 8) }
            Ui.clickable(this) { showCollabDialog() }
        })
        input = EditText(ctx).apply {
            hint = "发消息…（@名字 点名，可 @ 多人）"
            textSize = 15f
            setTextColor(Ui.textColor(ctx))
            setHintTextColor(Ui.textColor(ctx, true))
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            background = Ui.rounded(ctx, Ui.cardColor(ctx), 19, 0x33808080, 1)
            setPadding(Ui.dp(ctx, 14), 0, Ui.dp(ctx, 14), 0)
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 40), 1f)
            setOnEditorActionListener { _, action, _ ->
                if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) { send(); true } else false
            }
        }
        inputBar.addView(input)
        inputBar.addView(TextView(ctx).apply {
            text = "发送"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            background = Ui.rounded(ctx, Ui.ACCENT, 16)
            setPadding(Ui.dp(ctx, 16), 0, Ui.dp(ctx, 16), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(ctx, 40)
            ).apply { marginStart = Ui.dp(ctx, 8) }
            Ui.clickable(this) { send() }
        })
        root.addView(inputBar)

        setContentView(root)
        renderQuickMentions()
        load()
    }

    override fun onStart() { super.onStart(); handler.post(ticker) }
    override fun onStop() { super.onStop(); handler.removeCallbacks(ticker) }

    private fun showMoreMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "成员")
            menu.add(0, 2, 0, "邀请成员")
            menu.add(0, 3, 0, "群文件")
            menu.add(0, 4, 0, "群信息")
            menu.add(0, 5, 0, "发起协作")
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> { panelOpen = false; toggleMemberPanel() }
                    2 -> inviteMembers()
                    3 -> showFiles()
                    4 -> showGroupInfo()
                    5 -> showCollabDialog()
                }
                true
            }
            show()
        }
    }

    private fun showGroupInfo() {
        AlertDialog.Builder(this).setTitle("群信息")
            .setMessage("群名称：${GroupRepo.groupName(this, groupId)}\n" +
                "成员：${GroupRepo.members(this, groupId).size} 人\n" +
                "群 ID：$groupId\n" +
                "共享目录：${AgentWorkspace.sharedDir(this, groupId).absolutePath}")
            .setPositiveButton("关闭", null).show()
    }

    private fun inviteMembers() {
        val ctx = this
        val all = AgentRepo.listAgents(ctx)
        val inGroup = GroupRepo.members(ctx, groupId).map { it.first }.toSet()
        val candidates = all.filter { it.id !in inGroup }
        if (candidates.isEmpty()) { toast("没有可邀请的智能体，先去建一个"); return }
        val checked = BooleanArray(candidates.size)
        AlertDialog.Builder(ctx)
            .setTitle("邀请成员（可多选）")
            .setMultiChoiceItems(candidates.map { it.name }.toTypedArray(), checked) { _, w, isChecked ->
                checked[w] = isChecked
            }
            .setPositiveButton("邀请") { _, _ ->
                var added = 0
                candidates.forEachIndexed { i, a -> if (checked[i] && GroupRepo.invite(ctx, groupId, a.id)) added++ }
                toast(if (added > 0) "已邀请 $added 人" else "未添加成员")
                refreshTitleAndPanel()
                load()
            }
            .setNegativeButton("取消", null).show()
    }

    private fun renderQuickMentions() {
        quickMentions.removeAllViews()
        val members = GroupRepo.members(this, groupId)
        if (members.isEmpty()) {
            quickMentionScroll.visibility = View.GONE
            return
        }
        quickMentionScroll.visibility = View.VISIBLE
        quickMentions.addView(TextView(this).apply {
            text = "点名"
            textSize = 11f
            setTextColor(Ui.textColor(this@GroupChatActivity, true))
            setPadding(Ui.dp(this@GroupChatActivity, 4), 0, Ui.dp(this@GroupChatActivity, 6), 0)
        })
        for ((_, name, _) in members) {
            quickMentions.addView(TextView(this).apply {
                text = "@$name"
                textSize = 12f
                setTextColor(Ui.textColor(this@GroupChatActivity))
                maxLines = 1
                background = Ui.rounded(this@GroupChatActivity, Ui.cardColor(this@GroupChatActivity), 12, 0x22808080, 1)
                setPadding(Ui.dp(this@GroupChatActivity, 10), Ui.dp(this@GroupChatActivity, 6),
                    Ui.dp(this@GroupChatActivity, 10), Ui.dp(this@GroupChatActivity, 6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = Ui.dp(this@GroupChatActivity, 6) }
                Ui.clickable(this) {
                    input.append("@$name ")
                    input.requestFocus()
                }
            })
        }
    }

    private fun showCollabDialog() {
        val ctx = this
        val members = GroupRepo.members(ctx, groupId)
        if (members.isEmpty()) { toast("这个群还没有成员，先邀请智能体"); return }
        val prefill = input.text.toString().trim()

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Mono.dp(ctx, 18), Mono.dp(ctx, 8), Mono.dp(ctx, 18), 0)
        }
        body.addView(TextView(ctx).apply {
            text = "协作任务（下面勾选参与成员）"
            textSize = 12f
            setTextColor(Mono.GREY)
        })
        val checked = BooleanArray(members.size) { true }
        val task = EditText(ctx).apply {
            hint = "写下要大家一起做的事，例如：各自从擅长角度评审这版方案"
            textSize = 14f
            setTextColor(Mono.FG)
            setHintTextColor(Mono.GREY)
            setPadding(Mono.dp(ctx, 10), Mono.dp(ctx, 8), Mono.dp(ctx, 10), Mono.dp(ctx, 8))
            background = Mono.box(ctx, Mono.BG, 6, Mono.GREY, 1)
            minLines = 3
            maxLines = 6
            setText(prefill)
            setSelection(text.length)
        }
        body.addView(task, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = Mono.dp(ctx, 8); bottomMargin = Mono.dp(ctx, 4) })
        val silent = android.widget.CheckBox(ctx).apply {
            text = "只发到群里，不唤醒成员"
            textSize = 12f
            setTextColor(Mono.GREY)
        }
        body.addView(silent)

        val dialog = AlertDialog.Builder(ctx)
            .setTitle("发起协作")
            .setView(body)
            .setMultiChoiceItems(members.map { it.second }.toTypedArray(), checked) { _, w, isChecked ->
                checked[w] = isChecked
            }
            .setPositiveButton("发起", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val text = task.text.toString().trim()
                if (text.isEmpty()) { toast("先写协作任务"); return@setOnClickListener }
                val picked = members.filterIndexed { i, _ -> checked[i] }
                val names = picked.map { it.second }
                val shown = buildString {
                    append("【协作】\n")
                    append(text)
                    if (names.isNotEmpty()) append("\n\n参与：${names.joinToString("、")}")
                }
                dialog.dismiss()
                lifecycleScope.launch(Dispatchers.IO) {
                    val r = GroupMessenger.send(
                        ctx, groupId, "user", "USER", shown,
                        extraMentionIds = picked.map { it.first },
                        wake = !silent.isChecked
                    )
                    withContext(Dispatchers.Main) {
                        if (!r.ok) { toast("发起失败：${r.error}"); return@withContext }
                        input.setText("")
                        toast(if (r.woke > 0) "已发起协作，唤醒 ${r.woke} 人" else "已发起协作")
                        load(true)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun toggleMemberPanel() {
        panelOpen = !panelOpen
        memberPanel.visibility = if (panelOpen) View.VISIBLE else View.GONE
        if (panelOpen) renderMembers()
    }

    private fun refreshTitleAndPanel() {
        titleView.text = GroupRepo.groupName(this, groupId)
        countView.text = " (${GroupRepo.members(this, groupId).size})"
        renderQuickMentions()
        if (panelOpen) renderMembers()
    }

    private fun renderMembers() {
        val ctx = this
        memberGrid.removeAllViews()
        val members = GroupRepo.members(ctx, groupId)
        if (members.isEmpty()) {
            memberGrid.addView(TextView(ctx).apply {
                text = "还没有成员，点右上角 ⋯ → 邀请成员"
                textSize = 13f; setTextColor(Ui.textColor(ctx, true))
            })
            return
        }
        for ((id, name, no) in members) {
            val running = AgentRuntime.isRunning(id)
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 6), Ui.dp(ctx, 4), Ui.dp(ctx, 8))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                Ui.jelly(this)
                setOnClickListener {
                    input.text.append("@$name ")
                    input.setSelection(input.text.length)
                    toggleMemberPanel()
                }
                setOnLongClickListener { showMemberMenu(id, name, no); true }
            }
            cell.addView(TextView(ctx).apply {
                text = name.take(1)
                textSize = 18f
                setTextColor(Ui.ACCENT)
                gravity = Gravity.CENTER
                background = Ui.rounded(ctx, 0x1A4F6BFF, 22)
                layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 44), Ui.dp(ctx, 44))
            })
            cell.addView(TextView(ctx).apply {
                text = name
                textSize = 11f
                setTextColor(Ui.textColor(ctx))
                maxLines = 1
                gravity = Gravity.CENTER
            })
            cell.addView(TextView(ctx).apply {
                text = if (running) "运行中" else "空闲"
                textSize = 9f
                setTextColor(if (running) Ui.ACCENT else Ui.textColor(ctx, true))
            })
            if (GroupRepo.isMuted(ctx, groupId, id)) {
                cell.getChildAt(0).background = Ui.rounded(ctx, 0x22808080, 22)
                cell.addView(TextView(ctx).apply {
                    text = "🔇 已禁言"; textSize = 9f; setTextColor(Ui.textColor(ctx, true))
                })
            }
            memberGrid.addView(cell)
        }

        memberPanel.post {
            val maxH = Ui.dp(ctx, 220)
            val lp = memberScroll.layoutParams
            val wantH = if (memberGrid.height > maxH) maxH else ViewGroup.LayoutParams.WRAP_CONTENT
            if (lp != null && lp.height != wantH) {
                lp.height = wantH
                memberScroll.layoutParams = lp
            }
        }
    }

    private fun showMemberMenu(id: String, name: String, no: Int) {
        val ctx = this
        val muted = GroupRepo.isMuted(ctx, groupId, id)
        val a = AgentRepo.findById(ctx, id)
        val items = arrayOf(
            "详情", "在群里 @ 他", if (muted) "解除禁言" else "禁言", "改任务", "移出群聊"
        )
        AlertDialog.Builder(ctx)
            .setTitle("$name（${String.format(Locale.US, "%04d", no)}）")
            .setMessage("状态 ${a?.status ?: "?"}　回合 ${a?.usedRounds}/${a?.maxRounds}")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> startActivity(android.content.Intent(ctx, AgentDetailActivity::class.java)
                        .putExtra("agent_id", id))
                    1 -> {
                        input.text.append("@$name ")
                        input.setSelection(input.text.length)
                        toggleMemberPanel()
                    }
                    2 -> {
                        GroupRepo.setMuted(ctx, groupId, id, !muted)
                        toast(if (muted) "已解除 $name 的禁言" else "已禁言 $name")
                        renderMembers()
                    }
                    3 -> editMemberTask(ctx, id, name, a?.task ?: "")
                    4 -> {
                        GroupRepo.kick(ctx, groupId, id)
                        refreshTitleAndPanel()
                        toast("已移出 $name")
                    }
                }
            }
            .setNegativeButton("关闭", null).show()
    }

    private fun editMemberTask(ctx: android.content.Context, agentId: String, name: String, original: String) {
        val current = GroupRepo.memberTask(ctx, groupId, agentId) ?: ""
        val editor = EditText(ctx).apply {
            setText(current)
            hint = if (original.isNotBlank()) "留空 = 恢复原始任务：$original" else "留空 = 清除任务"
            maxLines = 6
            setPadding(Mono.dp(ctx, 12), Mono.dp(ctx, 8), Mono.dp(ctx, 12), Mono.dp(ctx, 8))
        }
        AlertDialog.Builder(ctx).setTitle("给 $name 改任务")
            .setView(editor)
            .setPositiveButton("保存") { _, _ ->
                val t = editor.text.toString().trim()
                GroupRepo.setMemberTask(ctx, groupId, agentId, t.ifBlank { null })
                toast(if (t.isBlank()) "已恢复原始任务" else "任务已更新")
                renderMembers()
            }
            .setNegativeButton("取消", null).show()
    }

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return

        lifecycleScope.launch(Dispatchers.IO) {
            val r = GroupMessenger.send(
                this@GroupChatActivity, groupId, "user", "USER", text, asReport = false
            )
            withContext(Dispatchers.Main) {
                if (!r.ok) {
                    toast("发送失败：${r.error}")
                    return@withContext
                }
                input.setText("")
                if (r.wakeFailed > 0)
                    toast("已发送，但 ${r.wakeFailed} 人唤醒失败（检查其唤醒策略或暂停状态）")
                else if (r.woke > 0) toast("已发送，唤醒 ${r.woke} 人")
                else toast("已发送")
            }
            load(true)
        }
    }

    private fun load(forceScroll: Boolean = false) {

        if (loading) return
        loading = true
        lifecycleScope.launch(Dispatchers.IO) {
            val all = try {
                GroupRepo.history(this@GroupChatActivity, groupId, "USER", "user", 200)
            } catch (_: Exception) { emptyList() }
            withContext(Dispatchers.Main) {
                loading = false
                if (isFinishing || isDestroyed) return@withContext
                val sig = all.size.toString() + ":" + (all.lastOrNull()?.optLong("id") ?: 0L)
                if (sig != lastSig) {
                    val atBottom = !recycler.canScrollVertically(1)
                    lastSig = sig
                    adapter.setData(all)
                    emptyView.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
                    if (all.isNotEmpty() && (forceScroll || atBottom)) {
                        recycler.scrollToPosition(all.size - 1)
                    }
                    if (panelOpen) renderMembers()
                }
            }
        }
    }

    private fun showFiles() {
        val ctx = this
        val dir = AgentWorkspace.sharedDir(ctx, groupId)
        val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (files.isEmpty()) { toast("群共享目录还没有文件"); return }
        val names = files.map { "${it.name}  (${it.length() / 1024}KB)" }
        AlertDialog.Builder(ctx).setTitle("群文件（${dir.absolutePath}）")
            .setItems(names.toTypedArray()) { _, which ->
                val f = files[which]
                AlertDialog.Builder(ctx).setTitle(f.name)
                    .setMessage(f.absolutePath)
                    .setPositiveButton("打开") { _, _ ->
                        try {
                            val uri = androidx.core.content.FileProvider.getUriForFile(
                                ctx, ctx.packageName + ".fileprovider", f)
                            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, "*/*")
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            })
                        } catch (e: Exception) { toast("无法打开：${e.message}") }
                    }
                    .setNegativeButton("关闭", null).show()
            }.show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private inner class MsgAdapter : RecyclerView.Adapter<MsgAdapter.VH>() {
        private var data: List<JSONObject> = emptyList()

        private val bgSelf by lazy { Ui.rounded(this@GroupChatActivity, Ui.ACCENT, 16) }
        private val bgOther by lazy { Ui.rounded(this@GroupChatActivity, Ui.cardColor(this@GroupChatActivity), 16, 0x14000000, 1) }
        private val bgDirect by lazy { Mono.box(this@GroupChatActivity, Ui.cardColor(this@GroupChatActivity), 16, 0x33808080, 1, dashed = true) }
        private val bgFile by lazy { Ui.rounded(this@GroupChatActivity, Ui.cardColor(this@GroupChatActivity), 16, 0x14000000, 1) }
        private val bgReport by lazy { reportBackground(this@GroupChatActivity) }
        private val bgTag by lazy { Ui.rounded(this@GroupChatActivity, 0x1A4F6BFF, 8) }
        private val nameCache = HashMap<String, String>()
        fun setData(d: List<JSONObject>) {
            if (d.isEmpty()) nameCache.clear()
            data = d
            notifyDataSetChanged()
        }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            var selfOrder: Boolean? = null
            val time: TextView = v.findViewWithTag("time")
            val row: LinearLayout = v.findViewWithTag("row")
            val avatar: TextView = v.findViewWithTag("avatar")
            val main: LinearLayout = v.findViewWithTag("main")
            val name: TextView = v.findViewWithTag("name")
            val tag: TextView = v.findViewWithTag("tag")
            val bubble: TextView = v.findViewWithTag("bubble")
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }

            col.addView(TextView(ctx).apply {
                tag = "time"
                textSize = 12f
                setTextColor(Ui.textColor(ctx, true))
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(ctx, 10), 0, Ui.dp(ctx, 8))
            })

            val row = LinearLayout(ctx).apply {
                tag = "row"
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.START
                setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), Ui.dp(ctx, 16))
            }
            val avatar = TextView(ctx).apply {
                tag = "avatar"
                textSize = 16f
                setTextColor(Ui.ACCENT)
                gravity = Gravity.CENTER
                background = Ui.rounded(ctx, 0x1A4F6BFF, 12)
                layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 40), Ui.dp(ctx, 40)).apply {
                    marginEnd = Ui.dp(ctx, 10)
                }
            }
            val main = LinearLayout(ctx).apply {
                tag = "main"
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            main.addView(TextView(ctx).apply {
                tag = "name"
                textSize = 11f
                setTextColor(Ui.textColor(ctx, true))
                setPadding(Ui.dp(ctx, 3), 0, Ui.dp(ctx, 3), Ui.dp(ctx, 5))
            })
            main.addView(TextView(ctx).apply {
                tag = "tag"
                textSize = 10f
                setTextColor(Ui.ACCENT)
                background = bgTag
                setPadding(Ui.dp(ctx, 7), Ui.dp(ctx, 2), Ui.dp(ctx, 7), Ui.dp(ctx, 2))
            })
            main.addView(TextView(ctx).apply {
                tag = "bubble"
                textSize = 15f
                setLineSpacing(0f, 1.45f)
                setTextColor(Ui.textColor(ctx))
                setPadding(Ui.dp(ctx, 13), Ui.dp(ctx, 10), Ui.dp(ctx, 13), Ui.dp(ctx, 10))
                background = bgOther
                maxWidth = resources.displayMetrics.widthPixels - Ui.dp(ctx, 116)
            })
            row.addView(avatar)
            row.addView(main)
            col.addView(row)
            return VH(col)
        }

        override fun getItemCount() = data.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val ctx = this@GroupChatActivity
            val o = data[position]
            val senderId = o.optString("sender_id")
            val isSelf = senderId == "user"

            val name = if (isSelf) "我" else nameCache.getOrPut(senderId) {
                if (senderId == GroupMessenger.MAIN_ID) GroupMessenger.MAIN_NAME
                else AgentRepo.findById(ctx, senderId)?.name ?: senderId
            }
            val at = o.optLong("created_at")
            val type = o.optString("msg_type")

            val prev = if (position > 0) data[position - 1] else null
            val prevAt = prev?.optLong("created_at") ?: 0L
            val continuous = prev != null &&
                prev.optString("sender_id") == senderId && at - prevAt < 5 * 60 * 1000L
            val showTime = prev == null || at - prevAt >= 5 * 60 * 1000L

            holder.time.visibility = if (showTime) View.VISIBLE else View.GONE
            holder.time.text = fmtTime(at)

            holder.name.visibility = if (!isSelf && !continuous) View.VISIBLE else View.GONE
            holder.name.text = name

            holder.avatar.visibility = if (continuous) View.INVISIBLE else View.VISIBLE
            holder.avatar.text = if (isSelf) "我"
            else if (senderId == GroupMessenger.MAIN_ID) "母" else name.take(1)
            if (isSelf) {
                holder.avatar.background = Ui.rounded(ctx, Ui.ACCENT, 12)
                holder.avatar.setTextColor(0xFFFFFFFF.toInt())
            } else {
                holder.avatar.background = Ui.rounded(ctx, 0x1A4F6BFF, 12)
                holder.avatar.setTextColor(Ui.ACCENT)
            }

            when (type) {
                "DIRECT" -> {
                    holder.tag.visibility = View.VISIBLE
                    holder.tag.text = "私聊"
                    holder.bubble.background = bgDirect
                    holder.bubble.setTextColor(Ui.textColor(ctx))
                }
                "REPORT" -> {
                    holder.tag.visibility = View.VISIBLE
                    holder.tag.text = "汇报"
                    holder.bubble.background = bgReport
                    holder.bubble.setTextColor(Ui.ACCENT)
                }
                "FILE" -> {
                    holder.tag.visibility = View.VISIBLE
                    holder.tag.text = "文件"
                    holder.bubble.background = bgFile
                    holder.bubble.setTextColor(Ui.textColor(ctx))
                }
                else -> {
                    holder.tag.visibility = View.GONE
                    if (isSelf) {
                        holder.bubble.background = bgSelf
                        holder.bubble.setTextColor(0xFFFFFFFF.toInt())
                    } else {
                        holder.bubble.background = bgOther
                        holder.bubble.setTextColor(Ui.textColor(ctx))
                    }
                }
            }

            val body0 = o.optString("content") +
                (o.optString("file_path").takeIf { it.isNotBlank() }?.let { "\n📎 $it" } ?: "")
            holder.bubble.text = highlightMentions(body0)

            if (holder.selfOrder == isSelf) {
                holder.main.gravity = if (isSelf) Gravity.END else Gravity.START
                holder.row.gravity = if (isSelf) Gravity.END else Gravity.START
                return
            }
            holder.selfOrder = isSelf
            holder.row.removeAllViews()
            if (isSelf) {
                holder.row.gravity = Gravity.END
                holder.avatar.layoutParams = LinearLayout.LayoutParams(
                    Mono.dp(ctx, 40), Mono.dp(ctx, 40)).apply { marginStart = Mono.dp(ctx, 10); marginEnd = 0 }
                holder.main.gravity = Gravity.START
                holder.row.addView(holder.main)
                holder.row.addView(holder.avatar)
            } else {
                holder.row.gravity = Gravity.START
                holder.avatar.layoutParams = LinearLayout.LayoutParams(
                    Mono.dp(ctx, 40), Mono.dp(ctx, 40)).apply { marginEnd = Mono.dp(ctx, 10); marginStart = 0 }
                holder.main.gravity = Gravity.START
                holder.row.addView(holder.avatar)
                holder.row.addView(holder.main)
            }
        }
    }

    private fun reportBackground(ctx: android.content.Context): LayerDrawable {
        val base = GradientDrawable().apply {
            setColor(Ui.ACCENT)
            cornerRadius = Ui.dp(ctx, 16).toFloat()
        }
        val card = GradientDrawable().apply {
            setColor(if (isDark(ctx)) 0xFF202A45.toInt() else 0xFFF4F7FF.toInt())
            setStroke(Ui.dp(ctx, 1), 0x664F6BFF)
            cornerRadius = Ui.dp(ctx, 16).toFloat()
        }
        return LayerDrawable(arrayOf(base, card)).apply {
            setLayerInset(1, Ui.dp(ctx, 4), 0, 0, 0)
        }
    }

    private fun isDark(ctx: android.content.Context): Boolean =
        (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private fun fmtTime(ms: Long): String {
        val now = java.util.Calendar.getInstance()
        val t = java.util.Calendar.getInstance().apply { timeInMillis = ms }
        val sameDay = now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR) &&
            now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR)
        val pat = if (sameDay) "HH:mm" else "MM-dd HH:mm"
        return SimpleDateFormat(pat, Locale.US).format(Date(ms))
    }

    private fun highlightMentions(text: String): CharSequence {
        val s = SpannableString(text)
        val re = Regex("[@＠]([\\u4e00-\\u9fa5A-Za-z0-9_-]+)")
        for (m in re.findAll(text)) {
            s.setSpan(StyleSpan(Typeface.BOLD), m.range.first, m.range.last + 1, 0)
            s.setSpan(UnderlineSpan(), m.range.first, m.range.last + 1, 0)
        }
        return s
    }
}
