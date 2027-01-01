package com.autopilot.app

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.Toast
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.lifecycleScope
import com.autopilot.app.agent.AgentRuntime
import com.autopilot.app.ai.AgentLoop
import com.autopilot.app.ai.LlmClient
import com.autopilot.app.core.ScheduleManager
import com.autopilot.app.core.UserAskBridge
import com.autopilot.app.data.ChatStore
import com.autopilot.app.data.ModelConfig
import com.autopilot.app.data.Store
import com.autopilot.app.engine.TaskEngine
import com.autopilot.app.ui.ScheduleActivity
import com.autopilot.app.ui.ScheduleAiDialog
import com.autopilot.app.ui.Ui
import com.autopilot.app.visual.ChartSpec
import com.autopilot.app.visual.TableSpec
import com.autopilot.app.visual.ViewSpec
import com.autopilot.app.visual.VisualRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private typealias ChatMsg = ChatStore.Msg
private typealias Conversation = ChatStore.Conversation

class ChatActivity : AppCompatActivity() {

    companion object {
        private const val MAX_PENDING_IMAGES = 9

        private const val MAX_PENDING_FILES = 5
        private const val MAX_FILE_CHARS = 60_000
        private const val MAX_FILE_BYTES = 4_000_000
        private const val MAX_FILES_TOTAL_CHARS = 150_000
    }

    private lateinit var msgContainer: LinearLayout
    private lateinit var drawer: DrawerLayout
    private var statusBar: LinearLayout? = null
    private var statChip: TextView? = null
    private var chipSeenActive = false

    private val hiddenToolLines = HashMap<String, TextView>()
    /** 暂存可视化工具的原始参数（toolCallId → args），工具返回成功后再规范化并挂到 tool 消息上。 */
    private val uiToolArgs = HashMap<String, String>()

    private var compressStatusText: TextView? = null
    private var firstResume = true
    private var scheduleBadge: TextView? = null

    private var modePill: TextView? = null

    private var floatSw: android.widget.Switch? = null
    private var floatSub: TextView? = null
    private var floatSwBusy = false
    private lateinit var input: EditText
    private var attachPanel: LinearLayout? = null
    private var attachPanelAnim: ValueAnimator? = null
    private var attachPanelOpen = false
    private var attachButton: ImageView? = null
    private var cameraUri: Uri? = null
    private lateinit var modelLabel: TextView
    private lateinit var titleLabel: TextView
    private lateinit var btnPause: TextView
    private lateinit var btnStopAll: TextView
    private var currentModel: ModelConfig? = null
    private var conversation: Conversation? = null
    private var sending = false
    /** 只允许最新一次发送任务更新聊天气泡，防止旧任务/并发任务在内存里留下半截或重复气泡。 */
    private var streamSeq = 0
    private var pendingSendRunnable: Runnable? = null
    private var deepThinkingEnabled = false
    private var thinkEffort = "medium"
    private var deepBar: LinearLayout? = null
    private var deepBarMain: TextView? = null
    private var deepBarDivider: View? = null
    private var deepBarArrow: TextView? = null
    private var webSearchEnabled = false
    private var thinkingAnimRunnable: Runnable? = null
    private var thinkingView: View? = null

    private var compressing = false
    private var currentAiBubble: TextView? = null
    private var currentReasoningBubble: TextView? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val chatDir: File get() = File(filesDir, "chat")

    private data class ActiveSpeech(
        val id: Long,
        val text: String,
        val panel: com.autopilot.app.ui.SpeechControlPanel,
        val speaker: com.autopilot.app.ui.SpeakerIconView
    )
    private var activeSpeech: ActiveSpeech? = null
    private var speechTicker: Runnable? = null
    private var speechSeqNo = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!com.autopilot.app.util.SignatureGuard.isTrusted(this)) {
            try { startActivity(Intent(this, SignatureMismatchActivity::class.java)) } catch (_: Throwable) {}
            finish()
            return
        }

        if (!com.autopilot.app.core.Disclaimer.isAccepted(this)) {
            startActivity(Intent(this, com.autopilot.app.ui.DisclaimerActivity::class.java))
            finish()
            return
        }
        chatDir.mkdirs()
        com.autopilot.app.tts.TtsPlayer.listener = { state ->
            mainHandler.post { handleTtsState(state) }
        }

        getSharedPreferences("autopilot_store", MODE_PRIVATE).apply {
            deepThinkingEnabled = getBoolean("chat_deep", false)
            webSearchEnabled = getBoolean("chat_web", false)
        }
        thinkEffort = Store.getThinkEffort()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        root.addView(buildHeader())

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(16), dp(6), dp(16), dp(2))
        }
        bar.addView(TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
            textSize = 11f
            setTextColor(0xFF8A8F9C.toInt())
            visibility = View.GONE
            maxLines = 1
        }.also { compressStatusText = it })
        statusBar = bar
        root.addView(bar)
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        msgContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        scroll.addView(msgContainer)
        root.addView(scroll)
        root.addView(buildInputBar())

        drawer = DrawerLayout(this)
        drawer.addView(root, DrawerLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val nav = buildNavDrawer()
        val navWidth = (resources.displayMetrics.widthPixels * 0.84f).toInt()
        drawer.addView(nav, DrawerLayout.LayoutParams(navWidth, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))
        setContentView(drawer)

        drawer.addDrawerListener(object : DrawerLayout.DrawerListener {
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) {}
            override fun onDrawerOpened(drawerView: View) { syncFloatSwitch() }
            override fun onDrawerClosed(drawerView: View) {}
            override fun onDrawerStateChanged(newState: Int) {}
        })

        requestRuntimePermissions()

        val openId = intent.getStringExtra("session_id")
        Log.d("Nav", "[CHAT_START] sessionId=${openId ?: "new"}")
        if (!openId.isNullOrBlank()) {
            val conv = ChatStore.load(this, openId)
            if (conv != null) {
                ChatStore.setActive(this, openId)
                conversation = conv
                renderMessages()
                updateHeader()
            } else {
                toast("会话不存在，已新开一个")
                loadOrNewConversation()
            }
        } else {
            loadOrNewConversation()
        }
        pickModelIfNeeded()

        intent.getStringExtra("run_task")?.let { taskId ->
            val task = com.autopilot.app.data.Store.getTask(taskId)
            if (task == null) {
                toast("任务不存在，可能已被删除")
            } else if (task.steps.isEmpty()) {
                toast("该任务没有步骤")
            } else {
                android.os.Handler(mainLooper).postDelayed({
                    com.autopilot.app.engine.TaskEngine.onTaskEnd = { ok, msg ->
                        runOnUiThread { toast(if (ok) "任务完成" else "任务失败: ${msg.take(50)}") }
                        com.autopilot.app.engine.TaskEngine.onTaskEnd = null
                    }
                    com.autopilot.app.engine.TaskEngine.run(lifecycleScope, task)
                }, 500)
            }
        }

        val prefs = getSharedPreferences("autopilot_store", MODE_PRIVATE)
        val pendingMsg = prefs.getString("pending_ai_message", null)
        if (!pendingMsg.isNullOrEmpty()) {
            prefs.edit().remove("pending_ai_message").apply()
            android.os.Handler(mainLooper).postDelayed({
                input.setText(pendingMsg)
                send()
            }, 800)
        }

        if (savedInstanceState == null) {
            mainHandler.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    com.autopilot.app.ui.UpdateDialog.checkSilentlyOnce(this)
                }
            }, 500)
        }

    }

    private fun requestRuntimePermissions() {
        val perms = mutableListOf(
            android.Manifest.permission.READ_EXTERNAL_STORAGE,
            android.Manifest.permission.CAMERA,
            android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.ACCESS_FINE_LOCATION,
            android.Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (android.os.Build.VERSION.SDK_INT <= 29) {
            perms.add(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) perms.add(android.Manifest.permission.POST_NOTIFICATIONS)
        val need = perms.filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (need.isNotEmpty()) {
            requestPermissions(need.toTypedArray(), 20002)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {

        if (this::drawer.isInitialized && drawer.isDrawerOpen(Gravity.START)) {
            drawer.closeDrawer(Gravity.START); return
        }
        if (attachPanelOpen || attachPanel?.visibility == View.VISIBLE) {
            closeAttachPanel(); return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        com.autopilot.app.core.UserAskBridge.attach(this)
        com.autopilot.app.core.FilePresenter.attach(this)
        val isDark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES

        compressStatusText?.setTextColor(if (isDark) 0xFFB4B7C0.toInt() else 0xFF6B7280.toInt())
        refreshScheduleBadge()
        refreshModePill()
        syncFloatSwitch()

        com.autopilot.app.ui.FloatingService.start(this)

        if (firstResume) { firstResume = false }
        else if (!AgentLoop.isRunning && !sending) {
            val active = ChatStore.loadActive(this)
            val cur = conversation
            if (cur == null || active.id != cur.id || active.messages.size != cur.messages.size) {
                conversation = active
                renderMessages()
                updateHeader()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        com.autopilot.app.core.UserAskBridge.detach(this)
        com.autopilot.app.core.FilePresenter.detach(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        com.autopilot.app.core.UserAskBridge.detach(this)
        com.autopilot.app.core.FilePresenter.detach(this)
        stopThinkingAnim()
        attachPanelAnim?.cancel()
        attachPanelAnim = null
        stopSpeechUi(true)
        stopSpeechTicker()
        com.autopilot.app.tts.TtsPlayer.listener = null
        mainHandler.removeCallbacksAndMessages(null)

    }

    private fun buildHeader(): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(10), dp(8), dp(10))
        }

        bar.addView(textButton("☰", 22, bold = true, color = 0xFF1A1C25.toInt()) {
            drawer.openDrawer(Gravity.START)
        })

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(4), 0, 0, 0)
        }
        titleLabel = TextView(this).apply {
            text = "MOLING"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF1A1C25.toInt())
        }
        modelLabel = TextView(this).apply {
            text = "选择模型 ›"
            textSize = 11f
            setTextColor(0xFF4D6BFE.toInt())
        }
        col.addView(titleLabel)
        col.addView(modelLabel)
        col.setOnClickListener { showModelPicker() }
        bar.addView(col)

        // 彻底终止：白底黑边药丸，44dp 高，与右侧圆形按钮齐平
        btnStopAll = TextView(this).apply {
            text = "彻底终止"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.BLACK)
            setPadding(dp(14), 0, dp(14), 0)
            gravity = Gravity.CENTER
            background = Ui.rounded(this@ChatActivity, Color.WHITE, 22, Color.BLACK, 1)
            contentDescription = "彻底终止任务"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)
            ).apply { marginEnd = dp(6) }
            visibility = View.GONE
            Ui.clickable(this) { hardStopAll() }
        }
        bar.addView(btnStopAll)

        // 暂停 / 继续：44dp 正圆，图标用 Canvas 画（两条圆角竖杠 / 右向圆角三角），不再用文字竖杠
        btnPause = TextView(this).apply {
            text = ""
            setPadding(0, 0, 0, 0)
            gravity = Gravity.CENTER
            background = pauseBackground(false)
            contentDescription = "暂停"
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(4) }
            visibility = View.GONE
            Ui.clickable(this) { togglePause() }
        }
        bar.addView(btnPause)

        bar.addView(textButton("✎", 20, bold = true, color = 0xFF1A1C25.toInt()) { newConversation() })
        wrapper.addView(bar)

        wrapper.addView(View(this).apply {
            setBackgroundColor(0xFFF0F0F2.toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        })
        return wrapper
    }

    private fun buildNavDrawer(): View {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(28), dp(16), dp(20))
        }
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.logo_home)
            val s = dp(40); layoutParams = LinearLayout.LayoutParams(s, s)
        })
        val ht = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginStart = dp(12); layoutParams = lp
        }
        ht.addView(TextView(this).apply {
            text = "MOLING"; textSize = 19f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF1A1C25.toInt())
        })
        ht.addView(TextView(this).apply {
            text = currentModel?.name?.let { "模型：$it" } ?: "AI 自动化助手"
            textSize = 12f; setTextColor(0xFF8A8F9C.toInt())
            this@apply.setPadding(0, dp(2), 0, 0)
        })
        header.addView(ht)
        panel.addView(header)
        panel.addView(navDivider())

        fun close() = drawer.closeDrawer(Gravity.START)

        val floatRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(10), dp(16), dp(10))
        }
        val floatCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        floatCol.addView(TextView(this).apply {
            text = "悬浮窗"; textSize = 15f; setTextColor(0xFF1A1C25.toInt())
        })
        val fSub = TextView(this).apply {
            textSize = 11f; setTextColor(0xFF8A8F9C.toInt()); setPadding(0, dp(2), 0, 0)
        }
        floatCol.addView(fSub)
        floatRow.addView(floatCol)
        val fSw = android.widget.Switch(this).apply {
            isChecked = Store.floatEnable()
            setOnCheckedChangeListener { _, on ->
                if (floatSwBusy) return@setOnCheckedChangeListener
                if (on) {
                    if (!android.provider.Settings.canDrawOverlays(this@ChatActivity)) {

                        floatSwBusy = true
                        isChecked = false
                        floatSwBusy = false
                        Toast.makeText(this@ChatActivity, "请先授予「显示在其他应用上层」权限", Toast.LENGTH_SHORT).show()
                        try {
                            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${packageName}")))
                        } catch (_: Exception) {}
                        updateFloatSubText()
                        return@setOnCheckedChangeListener
                    }
                }
                Store.setFloatEnable(on)
                if (on) com.autopilot.app.ui.FloatingService.start(this@ChatActivity)
                else {
                    com.autopilot.app.ui.FloatingStatus.detach()
                    com.autopilot.app.ui.FloatingService.stop(this@ChatActivity)
                }
                updateFloatSubText()
            }
        }
        floatRow.addView(fSw)
        floatSw = fSw
        floatSub = fSub
        updateFloatSubText()
        panel.addView(floatRow)
        panel.addView(navDivider())

        panel.addView(navItem("🏠", "功能首页") {
            close(); startActivity(Intent(this@ChatActivity, MainActivity::class.java))
        })
        panel.addView(navItem("✎", "新对话") { close(); newConversation() })
        panel.addView(navItem("🕐", "历史记录") { close(); showHistory() })
        panel.addView(navItem("⏰", "定时指令管理", ScheduleManager.list(this).size.let { if (it > 0) "$it" else null }, { scheduleBadge = it }) {
            close(); startActivity(Intent(this@ChatActivity, ScheduleActivity::class.java))
        })
        panel.addView(navItem("➕", "新增定时指令") {
            close(); ScheduleAiDialog.show(this@ChatActivity, input.text?.toString()?.trim().orEmpty())
        })
        panel.addView(navItem("🗑", "删除当前对话") { close(); deleteCurrent() })

        panel.addView(navDivider())

        panel.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        })
        panel.addView(TextView(this).apply {
            text = "AI 会自主选择无障碍 / Shizuku 执行操作"; textSize = 11f
            setTextColor(0xFFB4B7C0.toInt()); setPadding(dp(20), 0, dp(16), dp(20))
        })
        return panel
    }

    private fun navDivider(): View = View(this).apply {
        setBackgroundColor(0xFFF0F0F2.toInt())
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
    }

    private fun navItem(icon: String, label: String, badge: String? = null, badgeRef: ((TextView) -> Unit)? = null, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(13), dp(16), dp(13))
            isClickable = true
            val tv = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            setBackgroundResource(tv.resourceId)
            setOnClickListener { onClick() }
        }
        row.addView(TextView(this).apply {
            text = icon; textSize = 17f
            layoutParams = LinearLayout.LayoutParams(dp(30), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        row.addView(TextView(this).apply {
            text = label; textSize = 15f; setTextColor(0xFF1A1C25.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (badge != null) row.addView(TextView(this).apply {
            text = badge; textSize = 12f; setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            val s = dp(22)
            background = rounded(0xFF4D6BFE.toInt(), dp(11))
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, s)
            badgeRef?.invoke(this)
        })
        return row
    }

    private fun buildModePill(): TextView {
        val tv = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30))
            setOnClickListener { showModePicker(this) }
        }
        modePill = tv
        refreshModePill()
        return tv
    }

    private fun refreshModePill() {
        val tv = modePill ?: return
        val mode = Store.interactionMode()
        val icon = when (mode) {
            com.autopilot.app.data.InteractionMode.CHAT -> "💬"
            com.autopilot.app.data.InteractionMode.WORK -> "🗂"
            com.autopilot.app.data.InteractionMode.FULL -> "⚡"
        }
        tv.text = "$icon ${mode.shortLabel} ▾"
        val (fg, bg) = when (mode) {
            com.autopilot.app.data.InteractionMode.CHAT -> 0xFF3D5AFE.toInt() to 0xFFEEF2FF.toInt()
            com.autopilot.app.data.InteractionMode.WORK -> 0xFF1B7A4B.toInt() to 0xFFE7F7EE.toInt()
            com.autopilot.app.data.InteractionMode.FULL -> 0xFFB45309.toInt() to 0xFFFFF1DC.toInt()
        }
        tv.setTextColor(fg)
        tv.background = rounded(bg, dp(16))
        tv.typeface = Typeface.DEFAULT_BOLD
    }

    private fun showModePicker(anchor: View) {
        val cur = Store.interactionMode()
        val items = com.autopilot.app.data.InteractionMode.entries.map { m ->
            PopupItem((if (m == cur) "✓ " else "　") + m.label) { requestMode(m) }
        }
        showAnchoredPopup(anchor, items, title = "选择模式", alignEnd = false)
    }

    private fun requestMode(target: com.autopilot.app.data.InteractionMode) {
        if (target == Store.interactionMode()) return
        if (target == com.autopilot.app.data.InteractionMode.WORK && !Store.workWorkspaceValid()) {
            toast("工作模式需要先选择一个工作文件夹")
            pickWorkspaceForMode.launch(Intent(this, com.autopilot.app.ui.WorkspacePickerActivity::class.java)
                .putExtra("path", Store.workWorkspace()))
            return
        }
        applyMode(target)
    }

    private fun applyMode(target: com.autopilot.app.data.InteractionMode) {
        Store.setInteractionMode(target)
        refreshModePill()
        toast("已切换到${target.label}")
    }

    private fun updateFloatSubText() {
        floatSub?.text = if (Store.floatEnable()) "当前：已开启（退出应用也会保留）" else "当前：已关闭"
    }

    private fun syncFloatSwitch() {
        val sw = floatSw ?: return
        val on = Store.floatEnable()
        if (sw.isChecked != on) {
            floatSwBusy = true
            sw.isChecked = on
            floatSwBusy = false
        }
        updateFloatSubText()
    }

    private fun refreshScheduleBadge() {
        val n = ScheduleManager.list(this).size
        val b = scheduleBadge ?: return
        b.text = if (n > 0) "$n" else ""
        b.visibility = if (n > 0) View.VISIBLE else View.GONE
    }

    private fun makeSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit): TextView {
        val tv = TextView(this)
        var state = checked
        fun refresh() {
            tv.text = if (state) "$label ✓" else label
            tv.setTextColor(if (state) 0xFFFFFFFF.toInt() else 0xFF555A66.toInt())
            tv.background = rounded(
                if (state) 0xFF4D6BFE.toInt() else 0xFFF1F2F5.toInt(),
                dp(16)
            )
        }
        refresh()
        tv.textSize = 12f
        tv.setPadding(dp(12), dp(6), dp(12), dp(6))
        tv.gravity = Gravity.CENTER
        tv.setOnClickListener {
            state = !state
            onChange(state)
            refresh()
        }
        return tv
    }

    private fun buildDeepThinkingBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(164), dp(30))
        }
        val main = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 4f)
            gravity = Gravity.CENTER
            textSize = 12f
            maxLines = 1
            includeFontPadding = false
            setOnClickListener {
                deepThinkingEnabled = !deepThinkingEnabled
                getSharedPreferences("autopilot_store", MODE_PRIVATE).edit()
                    .putBoolean("chat_deep", deepThinkingEnabled).apply()
                refreshDeepThinkingBar()
            }
        }
        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                topMargin = dp(7)
                bottomMargin = dp(7)
            }
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        val arrow = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            gravity = Gravity.CENTER
            text = "▲"
            textSize = 10f
            includeFontPadding = false
            setPadding(0, 0, 0, 0)
            setOnClickListener { showThinkEffortMenu(it) }
        }
        bar.addView(main)
        bar.addView(divider)
        bar.addView(arrow)
        deepBar = bar
        deepBarMain = main
        deepBarDivider = divider
        deepBarArrow = arrow
        refreshDeepThinkingBar()
        return bar
    }

    private fun refreshDeepThinkingBar() {
        val on = deepThinkingEnabled
        val bar = deepBar ?: return
        bar.background = rounded(
            if (on) 0xFF4D6BFE.toInt() else 0xFFF1F2F5.toInt(),
            dp(16)
        )
        deepBarMain?.text = if (on) "🧠 深度思考 ✓" else "🧠 深度思考"
        val fg = if (on) 0xFFFFFFFF.toInt() else 0xFF555A66.toInt()
        deepBarMain?.setTextColor(fg)
        deepBarArrow?.setTextColor(fg)
        // 4/5 与 1/5 之间的白色竖分界线
        deepBarDivider?.setBackgroundColor(0xFFFFFFFF.toInt())
    }

    private fun showThinkEffortMenu(anchor: View) {
        val options = listOf(
            "minimal" to "极低",
            "low" to "低",
            "medium" to "中",
            "high" to "高",
            "xhigh" to "极高"
        )
        val items = options.map { (value, label) ->
            PopupItem(if (value == thinkEffort) "✓ $label" else "　$label") {
                thinkEffort = value
                Store.setThinkEffort(value)
                toast("思考强度：$label")
            }
        }
        showAnchoredPopup(anchor, items, title = "思考强度", alignEnd = false)
    }

    private fun togglePause() {
        if (!AgentLoop.isRunning) { toast("当前没有执行中的任务"); return }
        if (AgentLoop.isPaused) {
            AgentLoop.resume()
            renderPauseButton(false)
        } else {
            AgentLoop.pause()
            renderPauseButton(true)
        }
    }

    private fun renderPauseButton(paused: Boolean) {
        btnPause.contentDescription = if (paused) "继续" else "暂停"
        btnPause.background = pauseBackground(paused)
        btnPause.animate().cancel()
        btnPause.rotation = 0f
        btnPause.animate()
            .rotationBy(360f)
            .scaleX(0.84f).scaleY(0.84f)
            .setDuration(150)
            .withEndAction {
                btnPause.animate()
                    .scaleX(1f).scaleY(1f)
                    .setDuration(260)
                    .setInterpolator(OvershootInterpolator(2.4f))
                    .start()
            }
            .start()
    }

    /** 暂停/继续按钮的底 + 矢量图标：44dp 圆内画 20dp 图形，未暂停白底黑图标，暂停后黑底白图标。 */
    private fun pauseBackground(paused: Boolean): Drawable {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (paused) Color.BLACK else Color.WHITE)
            setStroke(dp(1).coerceAtLeast(1), Color.BLACK)
        }
        val layers = LayerDrawable(
            arrayOf(bg, PausePlayIcon(paused, if (paused) Color.WHITE else Color.BLACK))
        )
        val inset = dp(12)
        layers.setLayerInset(1, inset, inset, inset, inset)
        return layers
    }

    /** 彻底终止：主聊天任务、工作流任务、所有子智能体和待回答弹窗全部停掉。 */
    private fun hardStopAll() {
        try { AgentLoop.abort() } catch (_: Exception) {}
        try {
            com.autopilot.app.engine.TaskEngine.stop()
            com.autopilot.app.engine.TaskEngine.cancelJob()
        } catch (_: Exception) {}
        try { AgentRuntime.stopAll(applicationContext) } catch (_: Exception) {}
        try { UserAskBridge.cancelPending() } catch (_: Exception) {}
        sending = false
        try { btnPause.visibility = View.GONE } catch (_: Exception) {}
        try { btnStopAll.visibility = View.GONE } catch (_: Exception) {}
        try { removeThinking() } catch (_: Exception) {}
        try { finishStatChip("■ 已彻底终止") } catch (_: Exception) {}
        try { com.autopilot.app.ui.FloatingStatus.onError() } catch (_: Exception) {}
        toast("已彻底终止当前任务和所有运行中的智能体")
    }

    private fun textButton(s: String, size: Int, bold: Boolean = false, color: Int = 0xFF1A1C25.toInt(), onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = s
            textSize = size.toFloat()
            setTextColor(color)
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setPadding(dp(10), dp(8), dp(10), dp(8))
            gravity = Gravity.CENTER
            setOnClickListener { onClick() }
        }

    private fun buildInputBar(): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(8))
        }

        content.addView(View(this).apply {
            setBackgroundColor(0xFFF0F0F2.toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                bottomMargin = dp(8)
            }
        })

        val pillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(8))
        }
        pillRow.addView(buildModePill())
        pillRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        pillRow.addView(buildDeepThinkingBar())
        pillRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        pillRow.addView(makeSwitch("🌐 联网搜索", webSearchEnabled) {
            webSearchEnabled = it
            getSharedPreferences("autopilot_store", MODE_PRIVATE).edit().putBoolean("chat_web", it).apply()
        })
        val pillScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        pillScroll.addView(pillRow, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        content.addView(pillScroll)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.BOTTOM
            background = outlined(0xFFFFFFFF.toInt(), dp(23), 0xFFE3E5EB.toInt(), dp(1))
            setPadding(dp(14), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        input = EditText(this).apply {
            hint = "给「MOLING」发送消息，可直接交代任务…"
            textSize = 15f
            setTextColor(0xFF1A1C25.toInt())
            setHintTextColor(0xFFB4B7C0.toInt())
            setBackgroundResource(0)
            maxLines = 5
            minHeight = dp(42)
            isVerticalScrollBarEnabled = true
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(0, dp(4), dp(2), dp(4))
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEND) { send(); true } else false
            }
            setOnClickListener { closeAttachPanel() }
            onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
                if (hasFocus) closeAttachPanel()
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val sendBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_send_arrow_up)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "发送"
            val s = dp(34)
            layoutParams = LinearLayout.LayoutParams(s, s).apply {
                marginStart = dp(2); marginEnd = dp(1)
            }
            setOnClickListener { send() }
        }
        sendButton = sendBtn
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { refreshSendState() }
        })
        box.addView(input)
        box.addView(sendBtn)
        row.addView(box)

        val attachBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_input_plus)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = outlined(0xFFFFFFFF.toInt(), dp(19), 0xFFDDE0E6.toInt(), dp(1))
            contentDescription = "更多功能"
            val s = dp(38)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginStart = dp(8) }
            setOnClickListener { toggleAttachPanel() }
        }
        attachButton = attachBtn
        row.addView(attachBtn)

        val previewScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val previewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(6), dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        previewScroll.addView(previewRow)
        pendingImageRow = previewRow
        pendingImageScroll = previewScroll
        content.addView(previewScroll)

        val chip = TextView(this).apply {
            textSize = 11.5f
            setTextColor(0xFF5B6470.toInt())
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = rounded(0xFFF1F3F6.toInt(), dp(10))
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(6), 0, dp(6), dp(4)) }
        }
        statChip = chip
        content.addView(chip)
        content.addView(row)
        wrap.addView(content)
        wrap.addView(buildAttachPanel())
        refreshSendState()
        return wrap
    }

    /** 微信式加号面板：在输入栏下方展开，高度约为当前可用高度的 2/10。 */
    private fun buildAttachPanel(): View {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF7F8FA.toInt())
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0)
        }
        panel.addView(View(this).apply {
            setBackgroundColor(0xFFECEEF3.toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        })
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        fun addItem(label: String, iconRes: Int, onClick: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener { onClick() }
            }
            val iconBox = FrameLayout(this).apply {
                background = rounded(0xFFF0F1F5.toInt(), dp(15))
                val s = dp(50)
                layoutParams = LinearLayout.LayoutParams(s, s)
            }
            iconBox.addView(ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(0xFF2A2C34.toInt())
                layoutParams = FrameLayout.LayoutParams(dp(27), dp(27), Gravity.CENTER)
            })
            item.addView(iconBox)
            item.addView(TextView(this).apply {
                text = label
                textSize = 12f
                setTextColor(0xFF444852.toInt())
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            })
            grid.addView(item, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        addItem("相册", R.drawable.ic_attach_gallery) { openGalleryFromPanel() }
        addItem("拍摄", R.drawable.ic_attach_camera) { openCameraFromPanel() }
        addItem("文件", R.drawable.ic_attach_archive) { openFileFromPanel() }
        grid.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        panel.addView(grid)
        attachPanel = panel
        return panel
    }

    private fun toggleAttachPanel() {
        if (attachPanelOpen) closeAttachPanel() else openAttachPanel()
    }

    private fun openAttachPanel() {
        val panel = attachPanel ?: return
        if (attachPanelOpen) return
        attachPanelOpen = true
        attachPanelAnim?.cancel()
        hideKeyboardForPanel()
        input.clearFocus()
        panel.visibility = View.VISIBLE
        attachButton?.animate()?.rotation(45f)?.setDuration(180)
            ?.setInterpolator(DecelerateInterpolator())?.start()
        val available = if (this::drawer.isInitialized && drawer.height > 0) {
            drawer.height
        } else {
            resources.displayMetrics.heightPixels
        }
        val target = maxOf(dp(84), (available * 0.20f).toInt())
        val from = panel.layoutParams.height.coerceAtLeast(0)
        attachPanelAnim = ValueAnimator.ofInt(from, target).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val h = anim.animatedValue as Int
                val lp = panel.layoutParams
                lp.height = h
                panel.layoutParams = lp
                val f = if (target > 0) h.toFloat() / target else 1f
                panel.alpha = 0.65f + 0.35f * f
                panel.translationY = (1f - f) * dp(8)
            }
            start()
        }
    }

    private fun closeAttachPanel(immediate: Boolean = false) {
        val panel = attachPanel ?: return
        attachButton?.animate()?.rotation(0f)?.setDuration(180)
            ?.setInterpolator(DecelerateInterpolator())?.start()
        if (!attachPanelOpen && panel.visibility == View.GONE) return
        attachPanelOpen = false
        attachPanelAnim?.cancel()
        val from = panel.layoutParams.height
        if (immediate || from <= 0) {
            val lp = panel.layoutParams
            lp.height = 0
            panel.layoutParams = lp
            panel.alpha = 1f
            panel.translationY = 0f
            panel.visibility = View.GONE
            return
        }
        attachPanelAnim = ValueAnimator.ofInt(from, 0).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val h = anim.animatedValue as Int
                val lp = panel.layoutParams
                lp.height = h
                panel.layoutParams = lp
                val f = if (from > 0) h.toFloat() / from else 0f
                panel.alpha = 0.65f + 0.35f * f
                panel.translationY = (1f - f) * dp(8)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (!attachPanelOpen) {
                        val lp = panel.layoutParams
                        lp.height = 0
                        panel.layoutParams = lp
                        panel.alpha = 1f
                        panel.translationY = 0f
                        panel.visibility = View.GONE
                    }
                }
            })
            start()
        }
    }

    private fun hideKeyboardForPanel() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        val token = currentFocus?.windowToken ?: input.windowToken ?: return
        imm.hideSoftInputFromWindow(token, 0)
    }

    private fun openGalleryFromPanel() {
        closeAttachPanel(true)
        try {
            pickImage.launch("image/*")
        } catch (e: Exception) {
            toast("无法打开相册：${e.message}")
        }
    }

    private fun openFileFromPanel() {
        closeAttachPanel(true)
        try {
            pickFile.launch(arrayOf("*/*"))
        } catch (e: Exception) {
            toast("无法打开文件选择器：${e.message}")
        }
    }

    private fun openCameraFromPanel() {
        closeAttachPanel(true)
        if (checkSelfPermission(Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            launchCameraCapture()
        } else {
            requestCameraPerm.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchCameraCapture() {
        try {
            val dir = File(filesDir, "chat_camera").apply { mkdirs() }
            val file = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            cameraUri = uri
            takePicture.launch(uri)
        } catch (e: Exception) {
            toast("无法打开相机：${e.message}")
        }
    }

    private fun startStatChip() {
        val chip = statChip ?: return
        chipSeenActive = false
        chip.setTextColor(0xFF5B6470.toInt())
        chip.visibility = View.VISIBLE
        chip.text = "● 准备中…"
        mainHandler.removeCallbacks(statTick)
        mainHandler.post(statTick)
    }

    private fun finishStatChip(mark: String) {
        mainHandler.removeCallbacks(statTick)
        val chip = statChip ?: return
        if (!chipSeenActive) { chip.visibility = View.GONE; return }
        chip.visibility = View.VISIBLE
        chip.setTextColor(0xFF3F7A5E.toInt())
        chip.text = buildStatText(mark)
    }

    private val statTick = object : Runnable {
        override fun run() {
            val chip = statChip ?: return
            if (AgentLoop.liveActive) chipSeenActive = true
            if (!AgentLoop.liveActive && !AgentLoop.isRunning) {

                if (chipSeenActive) {
                    chip.visibility = View.VISIBLE
                    chip.setTextColor(0xFF3F7A5E.toInt())
                    chip.text = buildStatText("✓ 完成")
                }
                return
            }
            chip.visibility = View.VISIBLE
            chip.text = buildStatText("")
            mainHandler.postDelayed(this, 500)
        }
    }

    private fun buildStatText(mark: String): String {
        val sec = ((System.currentTimeMillis() - AgentLoop.liveStartMs) / 1000).coerceAtLeast(0)
        val time = if (sec >= 60) "${sec / 60}分${sec % 60}秒" else "${sec}秒"
        val ctx = AgentLoop.liveCtxChars
        val ctxText = if (ctx >= 1000) String.format("%.1fK", ctx / 1000.0) else "$ctx"
        val thr = Store.compressThreshold()
        val pct = if (thr > 0) (ctx * 100 / thr) else 0
        val head = if (mark.isBlank()) "● 第 ${AgentLoop.liveTurn}/${AgentLoop.liveMax} 回合"
                   else "$mark ${AgentLoop.liveTurn} 回合"
        val sb = StringBuilder(head)
            .append(" · 工具 ").append(AgentLoop.liveTools).append(" 次")
            .append(" · ").append(time)
            .append(" · 上下文 ").append(ctxText).append("（").append(pct).append("%）")

        if (AgentLoop.liveCacheKnown && AgentLoop.livePromptTokens > 0) {
            val rate = AgentLoop.liveCacheHit * 100 / AgentLoop.livePromptTokens
            sb.append(" · 缓存 ").append(rate).append("%")
        }
        return sb.toString()
    }

    private fun handlePickedFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        lifecycleScope.launch {
            val imgs = mutableListOf<Uri>()
            val texts = mutableListOf<PendingFile>()
            var rejected = 0
            withContext(Dispatchers.IO) {
                for (u in uris) {
                    val mime = try { contentResolver.getType(u) ?: "" } catch (_: Exception) { "" }
                    if (mime.startsWith("image/")) { imgs.add(u); continue }
                    val body = readAsText(u)
                    if (body == null) rejected++ else texts.add(PendingFile(displayName(u), body))
                }
            }
            if (imgs.isNotEmpty()) handlePickedImages(imgs)
            if (texts.isNotEmpty()) {
                val room = MAX_PENDING_FILES - pendingFiles.size
                if (room <= 0) {
                    toast("最多只能带 $MAX_PENDING_FILES 个文件")
                } else {
                    pendingFiles.addAll(texts.take(room))
                    renderPendingImages()
                    refreshSendState()
                    toast("已加入 ${pendingFiles.size} 个文件，发送时一起给 AI")
                }
            }
            if (rejected > 0) toast("有 $rejected 个文件读不出文本（PDF / Word / 压缩包等二进制格式暂不支持）")
        }
    }

    private fun displayName(uri: Uri): String {
        var name = "文件"
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) {
                    val v = c.getString(idx)
                    if (!v.isNullOrBlank()) name = v
                }
            }
        } catch (_: Exception) {}
        if (name == "文件") name = uri.lastPathSegment?.substringAfterLast('/') ?: "文件"
        return name
    }

    private fun readAsText(uri: Uri): String? {
        return try {
            val bytes = contentResolver.openInputStream(uri)?.use { ins ->
                val buf = ByteArray(MAX_FILE_BYTES)
                var off = 0
                while (off < buf.size) {
                    val n = ins.read(buf, off, buf.size - off)
                    if (n <= 0) break
                    off += n
                }
                buf.copyOf(off)
            } ?: return null
            if (bytes.isEmpty()) return null
            val probe = minOf(bytes.size, 4096)
            for (i in 0 until probe) if (bytes[i] == 0.toByte()) return null
            var s = String(bytes, Charsets.UTF_8).trim()
            if (s.isEmpty()) return null
            if (s.length > MAX_FILE_CHARS) s = s.take(MAX_FILE_CHARS) + "\n…（文件过长，已截断）"
            s
        } catch (_: Exception) {
            null
        }
    }

    private fun buildAttachmentBlock(): String {
        if (pendingFiles.isEmpty()) return ""
        val sb = StringBuilder()
        var used = 0
        for (f in pendingFiles) {
            val room = MAX_FILES_TOTAL_CHARS - used
            if (room <= 0) break
            var body = f.text
            if (body.length > room) body = body.take(room) + "\n…（超出单条消息附件总上限，已截断）"
            used += body.length
            val safeName = f.name.replace("\"", "'")
            sb.append("<attachment name=\"").append(safeName).append("\">\n")
            sb.append(body).append("\n</attachment>\n\n")
        }
        return sb.toString().trim()
    }

    private fun stripAttachments(s: String): String {
        if (!s.contains("<attachment ")) return s
        val re = Regex("<attachment name=\"([^\"]*)\">[\\s\\S]*?</attachment>")
        return re.replace(s) { m -> "[附件: ${m.groupValues[1]}]" }.trim()
    }

    private fun handlePickedImages(uris: List<Uri>) {
        val room = MAX_PENDING_IMAGES - pendingImages.size
        if (room <= 0) { toast("最多只能带 $MAX_PENDING_IMAGES 张图片"); return }
        val accepted = uris.take(room)
        if (accepted.size < uris.size) toast("最多 $MAX_PENDING_IMAGES 张，已忽略多余的 ${uris.size - accepted.size} 张")
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                accepted.mapNotNull { uri ->
                    compressToB64(uri)?.let { PendingImage(it, uri) }
                }
            }
            if (loaded.isEmpty()) { toast("无法读取图片"); return@launch }
            if (loaded.size < accepted.size) toast("有 ${accepted.size - loaded.size} 张图片读取失败")
            pendingImages.addAll(loaded)
            renderPendingImages()
            refreshSendState()
            toast("已选 ${pendingImages.size} 张，发送时一起发给 AI")
        }
    }

    private fun renderPendingImages() {
        val row = pendingImageRow ?: return
        val scroll = pendingImageScroll ?: return
        row.removeAllViews()
        if (pendingImages.isEmpty() && pendingFiles.isEmpty()) {
            scroll.visibility = View.GONE
            return
        }
        for ((index, item) in pendingImages.withIndex()) {
            val cell = FrameLayout(this).apply {
                val s = dp(52)
                layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = dp(8) }
            }
            cell.addView(ImageView(this).apply {
                setImageURI(item.uri)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                background = rounded(0xFFF1F2F5.toInt(), dp(8))
                clipToOutline = true
            })
            cell.addView(TextView(this).apply {
                text = "✕"
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(0xFFFFFFFF.toInt())
                background = rounded(0xCC000000.toInt(), dp(9))
                val s = dp(18)
                layoutParams = FrameLayout.LayoutParams(s, s, Gravity.TOP or Gravity.END)
                setOnClickListener {
                    if (index in pendingImages.indices) {
                        pendingImages.removeAt(index)
                        renderPendingImages()
                        refreshSendState()
                    }
                }
            })
            row.addView(cell)
        }
        if (pendingImages.isNotEmpty()) {
            row.addView(TextView(this).apply {
                text = "${pendingImages.size}/$MAX_PENDING_IMAGES"
                textSize = 12f
                setTextColor(0xFF8A8F9C.toInt())
                setPadding(dp(2), 0, dp(8), 0)
            })
        }

        for ((index, f) in pendingFiles.withIndex()) {
            val label = TextView(this).apply {
                text = "📄 ${f.name} ✕"
                textSize = 12f
                setTextColor(0xFF4D5A66.toInt())
                background = rounded(0xFFF0F2F5.toInt(), dp(10))
                setPadding(dp(10), dp(6), dp(10), dp(6))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    if (index in pendingFiles.indices) {
                        pendingFiles.removeAt(index)
                        renderPendingImages()
                        refreshSendState()
                    }
                }
            }
            row.addView(label)
        }
        scroll.visibility = View.VISIBLE
    }

    private fun refreshSendState() {
        val btn = sendButton ?: return
        val has = input.text.isNotBlank() || pendingImages.isNotEmpty() || pendingFiles.isNotEmpty()
        btn.setColorFilter(if (has) 0xFFFFFFFF.toInt() else 0xFFB4B7C0.toInt())
        btn.background = rounded(if (has) 0xFF4D6BFE.toInt() else 0xFFEDEEF2.toInt(), dp(17))
        btn.isEnabled = has
        btn.alpha = 1f
    }

    private fun compressToB64(uri: Uri): String? {
        return try {
            val input = contentResolver.openInputStream(uri) ?: return null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(input, null, opts)
            input.close()
            var sample = 1
            while (opts.outWidth / sample > 1280 || opts.outHeight / sample > 1280) sample *= 2
            val real = BitmapFactory.Options().apply { inSampleSize = sample }
            val input2 = contentResolver.openInputStream(uri) ?: return null
            val bmp = BitmapFactory.decodeStream(input2, null, real)
            input2.close()
            if (bmp == null) return null
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
            bmp.recycle()
            android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
        } catch (e: Exception) { null }
    }

    private data class PendingImage(val b64: String, val uri: Uri)

    private data class PendingFile(val name: String, val text: String)
    private val pendingImages = mutableListOf<PendingImage>()
    private val pendingFiles = mutableListOf<PendingFile>()
    private var pendingImageRow: LinearLayout? = null
    private var pendingImageScroll: HorizontalScrollView? = null
    private var sendButton: ImageView? = null
    private val pickImage = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) handlePickedImages(uris)
    }
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!uris.isNullOrEmpty()) handlePickedFiles(uris)
    }
    private val takePicture = registerForActivityResult(object : ActivityResultContracts.TakePicture() {
        override fun createIntent(context: Context, input: Uri): Intent {
            return super.createIntent(context, input).apply {
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri("camera_output", input)
            }
        }
    }) { ok ->
        val uri = cameraUri
        cameraUri = null
        if (ok && uri != null) handlePickedImages(listOf(uri))
    }
    private val requestCameraPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCameraCapture() else toast("未授予相机权限，无法拍摄")
    }

    private val pickWorkspaceForMode = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK) {
            val path = res.data?.getStringExtra("path")?.trim().orEmpty()
            if (path.isNotBlank() && File(path).isDirectory) {
                Store.setWorkWorkspace(path)
                applyMode(com.autopilot.app.data.InteractionMode.WORK)
            } else {
                toast("工作区无效，未切换模式")
            }
        } else {
            toast("未选择工作区，保持当前模式")
        }
    }

    private fun loadOrNewConversation() {

        conversation = ChatStore.newConversation(this)
        renderMessages()
        updateHeader()
    }

    private fun newConversation() {
        conversation = ChatStore.newConversation(this)
        renderMessages()
        updateHeader()
    }

    private fun deleteCurrent() {
        val conv = conversation ?: return
        AlertDialog.Builder(this)
            .setTitle("删除对话")
            .setMessage("确定删除当前对话「${conv.title}」吗？此操作不可恢复。")
            .setPositiveButton("删除") { _, _ ->
                ChatStore.delete(this, conv.id)
                conversation = ChatStore.newConversation(this)
                renderMessages()
                updateHeader()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showHistory() {
        var manageMode = false
        val checked = linkedSetOf<String>()
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply { addView(listContainer) }
        val df = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
        var dlg: AlertDialog? = null
        var btnSelectAll: android.widget.Button? = null
        var btnDelete: android.widget.Button? = null
        var btnToggle: android.widget.Button? = null

        fun openConversation(c: ChatStore.Conversation) {

            val full = ChatStore.load(this, c.id) ?: c
            ChatStore.setActive(this, full.id)
            conversation = full
            renderMessages()
            updateHeader()
            dlg?.dismiss()
        }

        fun deleteById(id: String, after: () -> Unit = {}) {
            ChatStore.delete(this, id)
            if (conversation?.id == id) {
                conversation = ChatStore.newConversation(this)
                renderMessages()
                updateHeader()
            }
            after()
        }

        fun renameConversation(c: ChatStore.Conversation, after: () -> Unit) {
            val et = EditText(this).apply {
                setText(c.title)
                setSelection(c.title.length)
                setPadding(dp(20), dp(12), dp(20), dp(4))
            }
            AlertDialog.Builder(this)
                .setTitle("重命名对话")
                .setView(et)
                .setPositiveButton("保存") { _, _ ->
                    val t = et.text.toString().trim()
                    if (t.isNotEmpty()) {

                        c.title = t
                        ChatStore.saveMeta(this, c.id, title = t)
                        if (conversation?.id == c.id) updateHeader()
                        after()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }

        fun pinConversation(c: ChatStore.Conversation, after: () -> Unit = {}) {
            c.pinned = !c.pinned
            ChatStore.saveMeta(this, c.id, pinned = c.pinned)
            after()
        }

        fun renderAll() {

            lifecycleScope.launch {
                val list = withContext(Dispatchers.IO) { ChatStore.list(this@ChatActivity) }
                    .sortedWith(compareByDescending<ChatStore.Conversation> { it.pinned }.thenByDescending { it.time })
                listContainer.removeAllViews()
            if (list.isEmpty()) {
                listContainer.addView(TextView(this@ChatActivity).apply {
                    text = "暂无历史对话"
                    textSize = 14f
                    setTextColor(0xFF8A8F9C.toInt())
                    gravity = Gravity.CENTER
                    setPadding(0, dp(36), 0, dp(36))
                })
            }
            for (c in list) {
                val row = LinearLayout(this@ChatActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(20), dp(12), dp(16), dp(12))
                    isClickable = true
                    val tv2 = android.util.TypedValue()
                    context.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv2, true)
                    setBackgroundResource(tv2.resourceId)
                }
                val cb = CheckBox(this@ChatActivity).apply {
                    visibility = if (manageMode) View.VISIBLE else View.GONE
                    isChecked = c.id in checked
                    setOnClickListener {
                        if (isChecked) checked.add(c.id) else checked.remove(c.id)
                        btnDelete?.text = if (checked.isEmpty()) "删除所选" else "删除所选(${checked.size})"
                    }
                }
                val tv = TextView(this@ChatActivity).apply {
                    text = "${if (c.pinned) "📌 " else ""}${c.title}\n${df.format(java.util.Date(c.time))}"
                    textSize = 14f
                    setTextColor(0xFF1A1C25.toInt())
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4) }
                }
                row.addView(cb)
                row.addView(tv)
                row.setOnClickListener {
                    if (manageMode) {
                        cb.isChecked = !cb.isChecked
                        if (cb.isChecked) checked.add(c.id) else checked.remove(c.id)
                        btnDelete?.text = if (checked.isEmpty()) "删除所选" else "删除所选(${checked.size})"
                    } else openConversation(c)
                }
                row.setOnLongClickListener {
                    if (manageMode) return@setOnLongClickListener false
                    AlertDialog.Builder(this@ChatActivity)
                        .setTitle(c.title)
                        .setItems(arrayOf("重命名", if (c.pinned) "取消置顶" else "置顶", "删除")) { _, w ->
                            when (w) {
                                0 -> renameConversation(c) { renderAll() }
                                1 -> pinConversation(c) { renderAll() }
                                2 -> AlertDialog.Builder(this@ChatActivity)
                                    .setTitle("删除对话")
                                    .setMessage("确定删除「${c.title}」吗？此操作不可恢复。")
                                    .setPositiveButton("删除") { _, _ -> deleteById(c.id) { renderAll() } }
                                    .setNegativeButton("取消", null)
                                    .show()
                            }
                        }
                        .setNegativeButton("取消", null)
                        .show()
                    true
                }
                listContainer.addView(row)
            }
            btnToggle?.text = if (manageMode) "完成" else "管理"
            btnSelectAll?.visibility = if (manageMode) View.VISIBLE else View.GONE
            btnDelete?.visibility = if (manageMode) View.VISIBLE else View.GONE
            btnDelete?.text = if (checked.isEmpty()) "删除所选" else "删除所选(${checked.size})"
            }
        }

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        fun mkBtn(label: String, onClick: () -> Unit) = android.widget.Button(this).apply {
            text = label
            textSize = 13f
            stateListAnimator = null
            background = rounded(0xFFF1F2F5.toInt(), dp(8))
            setTextColor(0xFF1A1C25.toInt())
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(dp(4), 0, dp(4), 0)
            layoutParams = lp
            setOnClickListener { onClick() }
        }
        btnSelectAll = mkBtn("全选") {

            lifecycleScope.launch {
                val all = withContext(Dispatchers.IO) { ChatStore.list(this@ChatActivity) }.map { it.id }
                if (checked.size == all.size) checked.clear() else { checked.clear(); checked.addAll(all) }
                renderAll()
            }
        }
        btnDelete = mkBtn("删除所选") {
            if (checked.isEmpty()) { toast("请先勾选要删除的对话"); return@mkBtn }
            AlertDialog.Builder(this)
                .setTitle("批量删除")
                .setMessage("确定删除选中的 ${checked.size} 个对话吗？此操作不可恢复。")
                .setPositiveButton("删除") { _, _ ->
                    checked.toList().forEach { deleteById(it) }
                    checked.clear()
                    renderAll()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        btnToggle = mkBtn("管理") {
            manageMode = !manageMode
            checked.clear()
            renderAll()
        }
        bottomRow.addView(btnSelectAll)
        bottomRow.addView(btnDelete)
        bottomRow.addView(btnToggle)

        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(bottomRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        wrap.layoutParams = android.widget.FrameLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.7).toInt())

        dlg = AlertDialog.Builder(this)
            .setTitle("历史对话（长按可重命名/删除）")
            .setView(wrap)
            .setNegativeButton("关闭", null)
            .create()
        renderAll()
        dlg.show()
    }

    private fun saveConversation() {
        val conv = conversation ?: return
        ChatStore.save(this, conv)
    }

    private fun pickModelIfNeeded() {
        val models = Store.getModels()
        if (models.isEmpty()) {
            modelLabel.text = "未配置模型 · 点击添加"
            modelLabel.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("需要先添加模型")
                    .setMessage("AI 对话需要一个模型配置。请先到「模型」页添加 OpenAI 兼容的模型（如 DeepSeek / 通义千问 / OpenAI）。")
                    .setPositiveButton("去添加") { _, _ ->
                        startActivity(android.content.Intent(this, com.autopilot.app.ui.ModelEditActivity::class.java))
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            return
        }
        val saved = Store.defaultModelId()?.let { Store.getModel(it) }
        currentModel = saved ?: models.first()
        modelLabel.text = "模型: ${currentModel?.name} ›"
        modelLabel.setOnClickListener { showModelPicker() }
    }

    private fun showModelPicker() {
        try {
            val models = Store.getModels()
            if (models.isEmpty()) {
                pickModelIfNeeded()
                return
            }
            val names = models.map { m ->
                var s = m.name
                if (m.model.isNotBlank()) s += "  (${m.model})"
                s
            }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("选择模型")
                .setItems(names) { _, i ->
                    if (i in models.indices) {
                        currentModel = models[i]
                        Store.setLastModel(models[i].id)
                        modelLabel.text = "模型: ${currentModel?.name} ›"
                        updateHeader()
                    }
                }
                .show()
        } catch (e: Exception) {
            Toast.makeText(this, "打开模型列表失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private val welcomeLines = listOf(
        "你今天想做什么？",
        "嗨，今天想让我帮你做点什么？",
        "来了？说个需求，我来动手。",
        "想让我帮你搞定什么？",
        "今天有什么我能效劳的？",
        "随时待命，想从哪件事开始？",
        "有什么任务，尽管交给我。",
        "我在呢，想让手机帮你做什么？",
        "一句话告诉我，剩下的交给我。",
        "今天的第一件事，是什么？",
        "需要我帮你操作、查询，还是聊点别的？",
        "别客气，直接说你想做什么。",
        "新对话已就绪，我们开始吧。",
        "想打开哪个 App，或者查点什么？",
        "你的数字助手已上线，请吩咐。",
        "今天想让我帮你省点时间吗？",
        "有什么重复的小事，交给我自动化？",
        "说吧，这次想让我做什么？",
        "我准备好了，你的下一个指令是？",
        "想自动化点什么？尽管开口。"
    )

    private fun showWelcome() {
        if (conversation?.messages?.isNotEmpty() == true) return
        val dm = resources.displayMetrics
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )

            setPadding(dp(20), (dm.heightPixels * 0.10f).toInt(), dp(20), dp(20))
        }

        val homePhoto = com.autopilot.app.data.Personalize.circleDrawable(
            this, com.autopilot.app.data.Personalize.HOME_IMAGE)
        block.addView(ImageView(this).apply {
            if (homePhoto != null) setImageDrawable(homePhoto)
            else setImageResource(R.drawable.logo_home)
            scaleType = ImageView.ScaleType.CENTER_CROP
            val s = dp(150)
            layoutParams = LinearLayout.LayoutParams(s, s)
        })

        block.addView(TextView(this).apply {
            text = welcomeLines.random()
            textSize = 17f
            setTextColor(0xFF1A1C25.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(22), 0, 0)
        })
        msgContainer.addView(block)
    }

    private fun renderMessages() {

        statChip?.visibility = View.GONE
        chipSeenActive = false
        msgContainer.removeAllViews()
        val msgs = conversation?.messages ?: return
        if (msgs.isEmpty()) { showWelcome(); return }
        for ((msgIndex, m) in msgs.withIndex()) {

            if (m.role == "tool") {
                if (m.uiBlock.isNotBlank()) addVisualBlock(m.uiBlock)
                continue
            }
            if (m.role == "assistant" && (m.content.startsWith("[思考]") || m.content.startsWith("[调用工具]"))) {

                if (m.content.startsWith("[调用工具]")) {
                    val name = m.content.removePrefix("[调用工具]").trim().take(40)

                    if (Store.hideToolDetail()) addProcessBubble("✓ 执行完成 ${name.replace("__", ".")} 工具")
                    else addProcessBubble("🔧 $name")
                }
                continue
            }
            if (m.content.isEmpty()) continue

            val shown = if (m.role == "user") stripAttachments(m.content) else m.content

            val display = if (shown.length > 20000)
                shown.take(20000) + "\n…（内容过长，已截断）" else shown
            if (m.role == "assistant" && containsMarkdownTable(display)) {
                renderAssistantRich(display, m.time, msgIndex, display)
            } else {
                addBubble(m.role, display, m.time, msgIndex, display)
            }
        }
        scrollToBottom()
    }

    private fun addProcessBubble(text: String): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(3), 0, dp(3)) }
        }
        val tv = TextView(this).apply {
            this.text = text
            textSize = 11f
            setTextColor(0xFF8A8F9C.toInt())
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        row.addView(tv)
        msgContainer.addView(row)
        return tv
    }

    private fun makeAiAvatar(): View {
        val lp = LinearLayout.LayoutParams(dp(32), dp(32)).apply { setMargins(0, dp(2), dp(8), 0) }
        val photo = com.autopilot.app.data.Personalize.circleDrawable(this, com.autopilot.app.data.Personalize.AVATAR)
        if (photo != null) {
            return ImageView(this).apply {
                setImageDrawable(photo)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = lp
            }
        }
        return TextView(this).apply {
            text = "AI"
            textSize = 11f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = rounded(0xFF4F6BFF.toInt(), dp(16))
            layoutParams = lp
        }
    }

    private fun addBubble(role: String, content: String, time: Long = 0L, msgIndex: Int = -1, actionText: String = content) {
        val isUser = role == "user"
        val isDark = (resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (isUser) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(6), 0, dp(6))
            }
        }

        if (!isUser) row.addView(makeAiAvatar())
        val maxW = (resources.displayMetrics.widthPixels * 0.72f).toInt()
        val bubble = TextView(this).apply {
            text = content
            textSize = 15f
            setTextColor(if (isUser) 0xFFFFFFFF.toInt() else (if (isDark) 0xFFECEFF4.toInt() else 0xFF1A1C25.toInt()))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(
                if (isUser) 0xFF4F6BFF.toInt() else (if (isDark) 0xFF2A2D35.toInt() else 0xFFF4F4F6.toInt()),
                dp(16),
                topRight = if (isUser) dp(4) else dp(16),
                topLeft = if (isUser) dp(16) else dp(4)
            )
            setMaxWidth(maxW)

            if (msgIndex >= 0) bindMessageActions(this, msgIndex, role, actionText)
        }
        if (isUser && time > 0) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
            col.addView(TextView(this).apply {
                text = com.autopilot.app.core.TimeTag.clock(time)
                textSize = 11f
                setTextColor(0xFF9AA0AE.toInt())
                setPadding(0, 0, dp(4), dp(3))
                gravity = Gravity.END
            })
            col.addView(bubble)
            row.addView(col)
        } else if (!isUser && msgIndex >= 0 && actionText.isNotBlank()) {
            // 用 weight=1 占满头像右侧剩余宽度，气泡自身 wrap_content；
            // 否则历史消息会先被下方图标行的宽度（原来 80dp）限制住，出现“每行只能放三四个字”的窄气泡。
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(bubble, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            col.addView(buildAssistantActionArea(actionText, isDark))
            row.addView(col)
        } else {
            row.addView(bubble)
        }
        msgContainer.addView(row)
        scrollToBottom()
    }

    /** AI 回复气泡下面的极简操作区：复制 + 喇叭 + 朗读进度/暂停面板。 */
    private fun buildAssistantActionArea(text: String, isDark: Boolean = isNightMode()): LinearLayout {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val iconColor = if (isDark) 0xFFECEFF4.toInt() else 0xFF1A1C25.toInt()
        val panel = com.autopilot.app.ui.SpeechControlPanel(this)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3), dp(2), 0, 0)
        }
        val copy = com.autopilot.app.ui.CopyIconView(this).apply {
            this.iconColor = iconColor
            setOnClickListener { copyMessageToClipboard("AI 回复", text) }
        }
        val speaker = com.autopilot.app.ui.SpeakerIconView(this).apply {
            this.iconColor = iconColor
            setOnClickListener { toggleSpeech(text, panel, this) }
        }
        panel.pauseButton.setOnClickListener {
            if (activeSpeech?.panel === panel) {
                if (com.autopilot.app.tts.TtsPlayer.isPaused()) com.autopilot.app.tts.TtsPlayer.resume()
                else com.autopilot.app.tts.TtsPlayer.pause()
            }
        }
        row.addView(copy, LinearLayout.LayoutParams(dp(24), dp(24)))
        row.addView(speaker, LinearLayout.LayoutParams(dp(24), dp(24)))
        wrap.addView(row)
        wrap.addView(panel, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return wrap
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES

    /** 流式气泡完成后，把动作区补挂到它的正下方，保持与历史消息气泡一致的结构。 */
    private fun attachAssistantActions(bubble: TextView, msgIndex: Int, text: String) {
        val row = bubble.parent as? LinearLayout ?: run {
            bindMessageActions(bubble, msgIndex, "assistant", text)
            return
        }
        val idx = row.indexOfChild(bubble)
        if (idx < 0) {
            bindMessageActions(bubble, msgIndex, "assistant", text)
            return
        }
        row.removeView(bubble)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        bubble.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        col.addView(bubble)
        col.addView(buildAssistantActionArea(text))
        row.addView(col, idx)
        bindMessageActions(bubble, msgIndex, "assistant", text)
    }

    private fun handleSpeechStage(s: ActiveSpeech, label: String, percent: Int) {
        if (activeSpeech !== s) return
        if (!com.autopilot.app.tts.TtsPlayer.isActivelySpeaking()) {
            s.panel.showLoading(label, percent)
        }
    }

    private fun handleTtsState(state: String) {
        val s = activeSpeech ?: return
        when (state) {
            "preparing" -> s.panel.showLoading("正在加载音频…", -1)
            "started" -> {
                startSpeechTicker()
                if (!TtsPlayerPaused()) s.panel.showPlaying(0, 0, false, isStreamingTts())
            }
            "paused", "resumed" -> {
                startSpeechTicker()
                s.panel.showPlaying(
                    com.autopilot.app.tts.TtsPlayer.currentPosition(),
                    com.autopilot.app.tts.TtsPlayer.duration(),
                    com.autopilot.app.tts.TtsPlayer.isPaused(),
                    isStreamingTts() && com.autopilot.app.tts.TtsPlayer.duration() <= 0
                )
            }
            "finished" -> {
                toast("朗读完成")
                stopSpeechUi(false)
            }
            "error" -> {
                toast("朗读播放失败，已尝试修复音频；请检查音频格式或更换服务商")
                stopSpeechUi(false)
            }
            "stopped" -> stopSpeechUi(false)
        }
    }

    private fun TtsPlayerPaused(): Boolean = com.autopilot.app.tts.TtsPlayer.isPaused()

    private fun isStreamingTts(): Boolean =
        com.autopilot.app.tts.TtsStreamPlayback.isActive() ||
                com.autopilot.app.tts.DeepSeekStreamPlayback.isActive()

    private fun startSpeechTicker() {
        stopSpeechTicker()
        val r = object : Runnable {
            override fun run() {
                val s = activeSpeech
                if (s == null) { speechTicker = null; return }
                if (com.autopilot.app.tts.TtsPlayer.isActivelySpeaking()) {
                    val streaming = isStreamingTts()
                    s.panel.showPlaying(
                        com.autopilot.app.tts.TtsPlayer.currentPosition(),
                        com.autopilot.app.tts.TtsPlayer.duration(),
                        com.autopilot.app.tts.TtsPlayer.isPaused(),
                        streaming && com.autopilot.app.tts.TtsPlayer.duration() <= 0
                    )
                }
                mainHandler.postDelayed(this, 250)
            }
        }
        speechTicker = r
        mainHandler.post(r)
    }

    private fun stopSpeechTicker() {
        speechTicker?.let { mainHandler.removeCallbacks(it) }
        speechTicker = null
    }

    private fun stopSpeechUi(stopPlayer: Boolean) {
        val s = activeSpeech
        activeSpeech = null
        stopSpeechTicker()
        s?.speaker?.active = false
        s?.panel?.hidePanel()
        if (stopPlayer) {
            try { com.autopilot.app.tts.TtsPlayer.stop() } catch (_: Exception) {}
        }
    }

    private fun toggleSpeech(
        text: String,
        panel: com.autopilot.app.ui.SpeechControlPanel,
        speaker: com.autopilot.app.ui.SpeakerIconView
    ) {
        val cur = activeSpeech
        if (cur != null && cur.panel === panel) {
            stopSpeechUi(true)
            return
        }
        stopSpeechUi(true)
        val s = ActiveSpeech(++speechSeqNo, text, panel, speaker)
        activeSpeech = s
        speaker.active = true
        panel.showLoading("正在准备朗读…", -1)
        val ctx = applicationContext
        val stored = try { com.autopilot.app.tts.TtsStore.provider(ctx) } catch (_: Exception) { "edge" }
        val key = try { com.autopilot.app.tts.TtsStore.apiKey(ctx, stored) } catch (_: Exception) { "" }
        val useProvider = if (stored.isBlank() || stored == "edge" || key.isNotBlank()) stored.ifBlank { "edge" } else "edge"
        val edgeVoice = try { com.autopilot.app.tts.TtsStore.voice(ctx, "edge") } catch (_: Exception) { "" }
        val voice = if (useProvider == "edge") edgeVoice.ifBlank { "zh-CN-XiaoxiaoNeural" } else null
        val style = if (useProvider == stored) {
            try { com.autopilot.app.tts.TtsStore.style(ctx, useProvider).ifBlank { null } } catch (_: Exception) { null }
        } else null
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) {
                try {
                    com.autopilot.app.tts.TtsEngine.speak(
                        ctx, text, voice, style,
                        providerOverride = useProvider,
                        ignoreEnabled = true,
                        forcePlay = true,
                        onStage = { label, percent ->
                            mainHandler.post { handleSpeechStage(s, label, percent) }
                        }
                    )
                } catch (e: Exception) {
                    "朗读失败：${e.message}"
                }
            }
            if (activeSpeech === s) {
                if (r.startsWith("已合成")) {
                    // 播放状态由 TtsPlayer / 流式播放器回调驱动
                } else {
                    toast(r)
                    stopSpeechUi(false)
                }
            } else if (!r.startsWith("已合成")) {
                // 已经被新的朗读/停止替代时，仍提示真正合成失败
                toast(r)
            }
        }
    }

    private data class PopupItem(val label: String, val onClick: () -> Unit)

    /**
     * 统一的气泡锚定菜单：圆角、跟随被长按的消息/按钮定位，不使用屏幕中央固定框。
     */
    private fun showAnchoredPopup(
        anchor: View,
        items: List<PopupItem>,
        title: String? = null,
        alignEnd: Boolean = false
    ) {
        val isDark = (resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        val bgColor = if (isDark) 0xFF2A2D35.toInt() else 0xFFFFFFFF.toInt()
        val fgColor = if (isDark) 0xFFECEFF4.toInt() else 0xFF1A1C25.toInt()
        val dividerColor = if (isDark) 0xFF3A3E48.toInt() else 0xFFE8E9ED.toInt()
        val pressColor = if (isDark) 0xFF3A3E48.toInt() else 0xFFF1F2F5.toInt()
        val popup = PopupWindow()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(bgColor, dp(16))
            setPadding(0, dp(4), 0, dp(4))
            minimumWidth = dp(156)
            elevation = dp(8).toFloat()
            clipToOutline = true
        }
        if (title != null) {
            content.addView(TextView(this).apply {
                text = title
                textSize = 12f
                setTextColor(0xFF8A8F9C.toInt())
                setPadding(dp(16), dp(8), dp(16), dp(6))
                gravity = Gravity.LEFT
            })
            content.addView(View(this).apply {
                setBackgroundColor(dividerColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
                )
            })
        }
        items.forEachIndexed { idx, item ->
            val tv = TextView(this).apply {
                text = item.label
                textSize = 15f
                setTextColor(fgColor)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                gravity = Gravity.LEFT
                isSingleLine = true
                includeFontPadding = false
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(pressColor))
                    addState(android.util.StateSet.WILD_CARD, ColorDrawable(Color.TRANSPARENT))
                }
                setOnClickListener {
                    try { popup.dismiss() } catch (_: Exception) {}
                    item.onClick()
                }
            }
            content.addView(tv, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            if (idx != items.lastIndex) {
                content.addView(View(this).apply {
                    setBackgroundColor(dividerColor)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
                    ).apply { setMargins(dp(12), 0, dp(12), 0) }
                })
            }
        }
        content.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val pw = content.measuredWidth.coerceAtLeast(dp(156))
        val ph = content.measuredHeight.coerceAtLeast(dp(40))
        popup.contentView = content
        popup.width = pw
        popup.height = ViewGroup.LayoutParams.WRAP_CONTENT
        popup.isOutsideTouchable = true
        popup.isFocusable = true
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = dp(8).toFloat()

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val dm = resources.displayMetrics
        val xoff = if (alignEnd) anchor.width - pw else 0
        val spaceBelow = dm.heightPixels - (loc[1] + anchor.height)
        val yoff = if (spaceBelow >= ph + dp(10)) dp(4) else -(anchor.height + ph + dp(4))
        try {
            popup.showAsDropDown(anchor, xoff, yoff)
        } catch (_: Exception) {
            popup.showAsDropDown(anchor, xoff, dp(4))
        }
    }

    private fun bindMessageActions(bubble: TextView, msgIndex: Int, role: String, text: String) {
        if (msgIndex < 0 || (role != "user" && role != "assistant")) return
        bubble.setOnLongClickListener {
            if (AgentLoop.isRunning || sending) {
                toast("正在回复中，请稍候再操作")
                return@setOnLongClickListener true
            }
            showMessageMenu(bubble, role, msgIndex, text)
            true
        }
    }

    private fun showMessageMenu(anchor: View, role: String, msgIndex: Int, text: String) {
        val items = if (role == "user") listOf(
            PopupItem("复制") { copyMessageToClipboard("用户消息", text) },
            PopupItem("选择文本") { enableTextSelection(anchor) },
            PopupItem("修改") { showEditUserDialog(msgIndex) }
        ) else listOf(
            PopupItem("复制") { copyMessageToClipboard("AI 回复", text) },
            PopupItem("选择文本") { enableTextSelection(anchor) },
            PopupItem("重新生成") { regenerateAssistant(msgIndex) },
            PopupItem("朗读") { speakMessage(text) }
        )
        showAnchoredPopup(anchor, items, alignEnd = role == "user")
    }

    private fun copyMessageToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
        toast("已复制到剪贴板")
    }

    private fun enableTextSelection(view: View?) {
        val tv = view as? TextView ?: return
        tv.setTextIsSelectable(true)
        tv.isFocusable = true
        tv.isFocusableInTouchMode = true
        tv.requestFocus()
        try {
            android.text.Selection.setSelection(tv.text as android.text.Spannable, 0, tv.text.length)
        } catch (_: Exception) {}
        // 之后长按交给 TextView 原生文本选择菜单处理
        tv.setOnLongClickListener { false }
        toast("已进入文本选择模式，可拖动选择并复制")
    }

    private fun extractAttachments(raw: String): String {
        if (!raw.contains("<attachment ")) return ""
        val re = Regex("<attachment name=\"[^\"]*\">[\\s\\S]*?</attachment>")
        return re.findAll(raw).joinToString("\n\n") { it.value }
    }

    private fun showEditUserDialog(msgIndex: Int) {
        val conv = conversation ?: return
        val msg = conv.messages.getOrNull(msgIndex) ?: return
        if (msg.role != "user") return
        val display = stripAttachments(msg.content)
        val edit = EditText(this).apply {
            setText(display)
            setSelection(text.length)
            textSize = 15f
            minLines = 3
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val wrap = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(edit, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("修改消息")
            .setView(wrap)
            .setNegativeButton("取消", null)
            .setNeutralButton("撤回此条", null)
            .setPositiveButton("保存并重发", null)
            .create()
        dialog.setOnShowListener {
            try { dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(0xFFD94841.toInt()) } catch (_: Exception) {}
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                dialog.dismiss()
                withdrawFromUser(msgIndex)
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newText = edit.text.toString().trim()
                if (newText.isEmpty()) {
                    toast("内容不能为空")
                    return@setOnClickListener
                }
                dialog.dismiss()
                val attachments = extractAttachments(msg.content)
                val newRaw = if (attachments.isBlank()) newText else "$attachments\n\n$newText"
                restartFromUser(msgIndex, newRaw, stripAttachments(newRaw))
            }
        }
        dialog.show()
        try {
            dialog.window?.setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            )
        } catch (_: Exception) {}
        edit.requestFocus()
    }

    /** 从指定的用户消息开始截断后续所有内容，并以新的文本重新发送/生成。 */
    private fun restartFromUser(index: Int, replacementRaw: String? = null, replacementShow: String? = null) {
        if (AgentLoop.isRunning || sending) { toast("正在回复中，请稍候再操作"); return }
        val conv = conversation ?: return
        if (index !in conv.messages.indices) return
        val target = conv.messages[index]
        if (target.role != "user") return
        val raw = replacementRaw ?: target.content
        val show = replacementShow ?: stripAttachments(raw)
        while (conv.messages.size > index) conv.messages.removeAt(conv.messages.size - 1)
        conversation = conv
        saveConversation()
        renderMessages()
        updateHeader()
        doSend(show, presetRaw = raw, presetShow = show, usePending = false)
    }

    /** 撤回某条用户消息，并按因果关系把这条消息之后的所有回复/工具记录一并删除。 */
    private fun withdrawFromUser(index: Int) {
        if (AgentLoop.isRunning || sending) { toast("正在回复中，请稍候再操作"); return }
        val conv = conversation ?: return
        if (index !in conv.messages.indices || conv.messages[index].role != "user") return
        while (conv.messages.size > index) conv.messages.removeAt(conv.messages.size - 1)
        if (conv.messages.isEmpty()) conv.title = "新对话"
        conversation = conv
        saveConversation()
        renderMessages()
        updateHeader()
        toast("已撤回该消息及后续内容")
    }

    /** 重新生成某条 AI 消息：删除它及之后内容，从对应的用户消息重新开始。 */
    private fun regenerateAssistant(index: Int) {
        if (AgentLoop.isRunning || sending) { toast("正在回复中，请稍候再操作"); return }
        val conv = conversation ?: return
        var u = index.coerceAtMost(conv.messages.size - 1)
        if (u !in conv.messages.indices) return
        while (u >= 0 && conv.messages[u].role != "user") u--
        if (u < 0) { toast("找不到对应的用户消息，无法重新生成"); return }
        restartFromUser(u)
    }

    /** 朗读一条 AI 回复：优先用用户配置的 TTS；未配置/未授权时回退微软 Edge 默认女声。 */
    private fun speakMessage(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val ctx = applicationContext
        val stored = try { com.autopilot.app.tts.TtsStore.provider(ctx) } catch (_: Exception) { "edge" }
        val key = try { com.autopilot.app.tts.TtsStore.apiKey(ctx, stored) } catch (_: Exception) { "" }
        val useProvider = if (stored.isBlank() || stored == "edge" || key.isNotBlank()) stored.ifBlank { "edge" } else "edge"
        val edgeVoice = try { com.autopilot.app.tts.TtsStore.voice(ctx, "edge") } catch (_: Exception) { "" }
        val voice = if (useProvider == "edge") edgeVoice.ifBlank { "zh-CN-XiaoxiaoNeural" } else null
        val style = if (useProvider == stored) {
            try { com.autopilot.app.tts.TtsStore.style(ctx, useProvider).ifBlank { null } } catch (_: Exception) { null }
        } else null
        try { com.autopilot.app.tts.TtsPlayer.stop() } catch (_: Exception) {}
        toast("正在朗读…")
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) {
                try {
                    com.autopilot.app.tts.TtsEngine.speak(
                        ctx, t.take(4000), voice, style,
                        providerOverride = useProvider,
                        ignoreEnabled = true,
                        forcePlay = true
                    )
                } catch (e: Exception) {
                    "朗读失败：${e.message}"
                }
            }
            if (!r.startsWith("已合成")) toast(r)
        }
    }

    private fun addStreamBubble(initial: String): TextView {
        val isDark = (resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(6), 0, dp(6))
            }
        }

        row.addView(makeAiAvatar())
        val maxW = (resources.displayMetrics.widthPixels * 0.72f).toInt()
        val bubble = TextView(this).apply {
            text = initial
            textSize = 15f
            setTextColor(if (isDark) 0xFFECEFF4.toInt() else 0xFF1A1C25.toInt())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(
                if (isDark) 0xFF2A2D35.toInt() else 0xFFF4F4F6.toInt(),
                dp(16), topRight = dp(16), topLeft = dp(4)
            )
            setMaxWidth(maxW)
        }
        row.addView(bubble)
        msgContainer.addView(row)
        scrollToBottom()
        return bubble
    }

    private fun addReasoningBubble(content: String): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(3), 0, dp(3))
            }
        }
        val maxW = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        val bubble = TextView(this).apply {
            text = "💭 $content"
            textSize = 12f
            setTextColor(0xFF8A8F9C.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(0xFFF4F4F6.toInt(), dp(12), topLeft = dp(4))
            setMaxWidth(maxW)
        }
        row.addView(bubble)
        msgContainer.addView(row)
        scrollToBottom()
        return bubble
    }

    private fun scrollToBottom() {
        (msgContainer.parent as? ScrollView)?.post {
            (msgContainer.parent as? ScrollView)?.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun isVisualTool(name: String): Boolean {
        val id = name.replace("__", ".")
        return id == "ui.table" || id == "ui.chart" || id == "ui.view"
    }

    /** 把工具参数规范化成可视化 JSON（只保留展示需要的字段）；失败返回 null，不影响聊天。 */
    private fun normalizeVisualBlock(toolName: String, args: String): String? {
        return try {
            val id = toolName.replace("__", ".")
            val o = JSONObject(args)
            val specJson = when (id) {
                "ui.table" -> TableSpec.parse(o).toJson()
                "ui.chart" -> ChartSpec.parse(o).toJson()
                "ui.view" -> ViewSpec.parse(o).toJson()
                else -> return null
            }
            specJson.toString()
        } catch (e: Exception) {
            Log.w("ChatActivity", "可视化数据规范化失败（${toolName}）：${e.message}")
            null
        }
    }

    private val mdTableSep = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)+\\|?\\s*$")

    private fun mdTableRow(line: String): List<String> {
        var t = line.trim()
        if (t.startsWith("|")) t = t.substring(1)
        if (t.endsWith("|")) t = t.dropLast(1)
        return t.split("|").map { c ->
            c.trim().replace("**", "").replace("__", "").replace("`", "").replace("<br>", " / ").replace("<br/>", " / ")
        }
    }

    private fun containsMarkdownTable(text: String): Boolean {
        val lines = text.lines()
        for (i in 0 until lines.size - 1) {
            if (lines[i].contains("|") && mdTableSep.matches(lines[i + 1])) return true
        }
        return false
    }

    /** 把普通回复里的 Markdown 表格识别为可视化表格卡片；其余文本仍按原气泡展示。 */
    private fun renderAssistantRich(text: String, time: Long, msgIndex: Int, actionText: String) {
        val lines = text.lines()
        val buf = StringBuilder()
        var i = 0
        fun flush() {
            val seg = buf.toString().trim()
            buf.setLength(0)
            if (seg.isNotEmpty()) addBubble("assistant", seg, time, msgIndex, if (seg == text.trim()) actionText else seg)
        }
        while (i < lines.size) {
            val line = lines[i]
            if (i < lines.size - 1 && line.contains("|") && mdTableSep.matches(lines[i + 1])) {
                val cols = mdTableRow(line)
                if (cols.size >= 2 && cols.size <= 12) {
                    val rows = ArrayList<List<String>>()
                    var j = i + 2
                    while (j < lines.size && lines[j].contains("|") && lines[j].isNotBlank()) {
                        val cells = mdTableRow(lines[j])
                        if (cells.any { it.isNotEmpty() }) {
                            rows.add(ArrayList((0 until cols.size).map { c -> cells.getOrNull(c) ?: "" }))
                        }
                        if (rows.size >= TableSpec.MAX_ROWS) break
                        j++
                    }
                    if (rows.isNotEmpty()) {
                        flush()
                        try {
                            val o = JSONObject()
                            o.put("columns", org.json.JSONArray(cols))
                            val ra = org.json.JSONArray()
                            for (r in rows) ra.put(org.json.JSONArray(r))
                            o.put("rows", ra)
                            val block = TableSpec.parse(o).toJson().toString()
                            addVisualBlock(block)
                        } catch (e: Exception) {
                            // 解析失败时退回原始文本，避免丢内容
                            buf.append(line).append("\n")
                            for (k in i + 2 until j) buf.append(lines[k]).append("\n")
                        }
                        i = j
                        continue
                    }
                }
            }
            buf.append(line).append("\n")
            i++
        }
        flush()
    }

    private fun addVisualBlock(json: String) {
        val view = try {
            VisualRenderer.build(this, json)
        } catch (e: Exception) {
            Log.w("ChatActivity", "可视化卡片构建失败：${e.message}")
            null
        } ?: return
        msgContainer.addView(view)
        scrollToBottom()
    }

    private fun updateHeader() {
        val conv = conversation
        titleLabel.text = conv?.title?.ifEmpty { null } ?: "MOLING"
    }

    private fun send() {
        closeAttachPanel(true)
        val text = input.text.toString().trim()

        if (compressing) { toast("正在压缩上下文，请稍候…"); return }

        compressStatusText?.visibility = View.GONE
        statusBar?.visibility = View.GONE
        if (text.isEmpty() && pendingImages.isEmpty() && pendingFiles.isEmpty()) { toast("请输入内容或选择图片/文件"); return }

        if (AgentLoop.isRunning) {
            AgentLoop.stop()
            toast("已中断当前任务，发送新消息")

            pendingSendRunnable?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable {
                pendingSendRunnable = null
                doSend(text)
            }
            pendingSendRunnable = r
            mainHandler.postDelayed(r, 300)
            return
        }
        if (sending) { toast("正在回复中，请稍候…"); return }
        pendingSendRunnable?.let { mainHandler.removeCallbacks(it); pendingSendRunnable = null }
        doSend(text)
    }

    private fun doSend(
        text: String,
        presetRaw: String? = null,
        presetShow: String? = null,
        usePending: Boolean = true
    ) {
        val cfg = currentModel
        if (cfg == null) { pickModelIfNeeded(); return }
        val mySeq = ++streamSeq
        val imgB64s = if (usePending) pendingImages.map { it.b64 } else emptyList()

        run {
            val disk = ChatStore.loadActive(this)
            val mem = conversation
            if (mem != null && disk.messages.isNotEmpty() && disk.messages.size < mem.messages.size - 10) {
                conversation = disk
            }
        }
        var conv = conversation ?: ChatStore.newConversation(this).also { conversation = it }
        ChatStore.setActive(this, conv.id)

        val pendingHistory = mutableListOf<ChatMsg>()
        fun remember(m: ChatMsg) {
            pendingHistory.add(m)
            conv.messages.add(m)
        }

        cleanupIncompleteHistory(conv)

        val history = conv.messages.map {
            LlmClient.Msg(
                role = it.role,
                content = it.content,
                toolCalls = it.toolCalls,
                toolCallId = it.toolCallId,
                isSummary = it.isSummary
            )
        }

        val fileBlock = if (usePending) buildAttachmentBlock() else ""
        val fullInput = if (presetRaw != null) presetRaw else when {
            fileBlock.isBlank() -> text
            text.isBlank() -> fileBlock
            else -> "$fileBlock\n\n$text"
        }
        val labels = if (usePending) ArrayList<String>().also {
            if (imgB64s.isNotEmpty()) it.add(if (imgB64s.size == 1) "[图片]" else "[${imgB64s.size}张图片]")
            if (pendingFiles.isNotEmpty()) it.add("[${pendingFiles.size}个文件]")
        }.joinToString(" ") else ""
        val showText = presetShow ?: when {
            text.isBlank() && labels.isNotBlank() -> labels
            labels.isBlank() -> text
            else -> "$text $labels"
        }
        if (conv.messages.isEmpty()) {
            conv.title = showText.take(16) + if (showText.length > 16) "…" else ""
            updateHeader()
            msgContainer.removeAllViews()
        }
        val nowMs = System.currentTimeMillis()
        val storedContent = presetRaw ?: if (fileBlock.isBlank()) showText else "$fileBlock\n\n$showText"
        conv.messages.add(ChatMsg("user", storedContent, time = nowMs))
        addBubble("user", showText, nowMs, conv.messages.lastIndex, showText)
        if (usePending) {
            input.text.clear()
            pendingImages.clear()
            pendingFiles.clear()
            pendingImageRow?.removeAllViews()
            pendingImageScroll?.visibility = View.GONE
        }
        refreshSendState()
        sending = true
        saveConversation()

        btnPause.visibility = View.VISIBLE
        btnStopAll.visibility = View.VISIBLE
        renderPauseButton(false)

        startStatChip()

        hiddenToolLines.clear()
        uiToolArgs.clear()
        com.autopilot.app.ui.FloatingStatus.onTurnStart()
        lifecycleScope.launch {
            AgentLoop.run(
                userInput = fullInput.ifBlank { "请查看这些图片。" },
                history = history,
                model = cfg,
                ctx = this@ChatActivity,
                deepThinking = deepThinkingEnabled,
                reasoningEffort = thinkEffort,
                webSearch = webSearchEnabled,
                userImageB64s = imgB64s,
                callback = object : AgentLoop.AgentCallback {
                    var aiContent = StringBuilder()
                    var reasoningContent = StringBuilder()
                    var lastDelta = ""

                    override fun onThinking() {
                        if (mySeq != streamSeq) return

                        if (compressing || compressStatusText?.visibility == View.VISIBLE) {
                            compressing = false
                            compressStatusText?.text = "压缩成功"
                        }

                        currentAiBubble = null
                        currentReasoningBubble = null
                        aiContent = StringBuilder()
                        reasoningContent = StringBuilder()
                        lastDelta = ""
                        if (thinkingView == null) {
                            thinkingView = addThinkingBubble(if (deepThinkingEnabled) "深度思考中…" else "正在回复…")
                        }
                    }

                    override fun onCompressing() {
                        compressing = true
                        statusBar?.visibility = View.VISIBLE
                        compressStatusText?.visibility = View.VISIBLE
                        compressStatusText?.text = "（已经触发上限，正在压缩上下文。）"
                        if (thinkingView == null) {
                            thinkingView = addThinkingBubble("正在压缩上下文…")
                        }
                    }
                    override fun onReasoningDelta(delta: String) {
                        if (mySeq != streamSeq) return
                        reasoningContent.append(delta)
                        if (currentReasoningBubble == null) {
                            removeThinking()
                            currentReasoningBubble = addReasoningBubble("💭 $delta")
                        } else {
                            currentReasoningBubble?.text = "💭 ${reasoningContent}"
                        }
                    }
                    override fun onDelta(delta: String) {
                        if (mySeq != streamSeq) return

                        if (delta == lastDelta) return
                        lastDelta = delta
                        aiContent.append(delta)

                        com.autopilot.app.ui.FloatingStatus.onDelta(aiContent.toString())
                        if (currentAiBubble == null) {
                            removeThinking()
                            currentAiBubble = addStreamBubble(delta)
                        } else {
                            currentAiBubble?.text = aiContent.toString()
                            scrollToBottom()
                        }
                    }
                    override fun onToolCall(toolName: String, args: String, callId: String) {
                        if (mySeq != streamSeq) return

                        if (isVisualTool(toolName)) {
                            uiToolArgs[callId.ifEmpty { toolName }] = args
                        }
                        if (aiContent.isNotBlank()) {
                            remember(ChatMsg("assistant", aiContent.toString()))
                        }

                        currentAiBubble = null
                        currentReasoningBubble = null
                        aiContent = StringBuilder()
                        reasoningContent = StringBuilder()
                        remember(ChatMsg(
                            "assistant",
                            "[调用工具] $toolName",
                            toolCalls = listOf(LlmClient.ToolCall(callId, toolName, if (args.length > 3000) args.take(3000) + "…（参数已截断）" else args))
                        ))

                        if (Store.hideToolDetail()) {
                            val line = addProcessBubble("⏳ 正在执行 ${prettyTool(toolName)} 工具")
                            hiddenToolLines[callId.ifEmpty { toolName }] = line
                        } else {
                            addToolCallBubble(toolName, args)
                        }
                        com.autopilot.app.ui.FloatingStatus.onToolCall(toolName)
                    }
                    override fun onToolResult(toolName: String, result: String, success: Boolean, toolCallId: String) {
                        if (mySeq != streamSeq) return
                        val toolKey = toolCallId.ifEmpty { toolName }
                        val rawArgs = if (isVisualTool(toolName)) uiToolArgs.remove(toolKey) else null
                        var uiBlock = ""
                        if (success && rawArgs != null) {
                            uiBlock = normalizeVisualBlock(toolName, rawArgs).orEmpty()
                        }
                        remember(ChatMsg("tool", result, toolCallId, uiBlock = uiBlock))

                        if (Store.hideToolDetail()) {
                            val line = hiddenToolLines.remove(toolKey)
                            val text = if (success) "✓ 执行完成 ${prettyTool(toolName)} 工具"
                            else "✕ ${prettyTool(toolName)} 工具执行失败"
                            if (line != null) line.text = text else addProcessBubble(text)
                        } else {
                            addToolResultBubble(toolName, result, success)
                        }
                        if (uiBlock.isNotEmpty()) addVisualBlock(uiBlock)
                        com.autopilot.app.ui.FloatingStatus.onToolResult(toolName, success)
                    }
                    override fun onMessage(text: String) {

                    }
                    override fun onReasoning(text: String) {

                    }
                    override fun onError(error: String) {
                        if (mySeq != streamSeq) return
                        compressing = false
                        compressStatusText?.visibility = View.GONE
                        statusBar?.visibility = View.GONE
                        finishStatChip("✕ 已中断")
                        com.autopilot.app.ui.FloatingStatus.onError()
                        removeThinking()

                        if (currentAiBubble != null) {
                            currentAiBubble?.setTextColor(0xFF8A8F9C.toInt())
                            currentAiBubble?.text = "⚠ $error"
                        } else {
                            addBubble("assistant", "⚠ $error")
                        }
                        currentAiBubble = null
                        currentReasoningBubble = null
                    }
                    override fun onPaused() {
                        renderPauseButton(true)
                    }
                    override fun onResumed() {
                        renderPauseButton(false)
                    }
                    override fun onFinished() {
                        if (mySeq != streamSeq) return
                        compressing = false

                        val finalText = aiContent.toString()
                        val finalBubble = currentAiBubble

                        conversation = ChatStore.loadActive(this@ChatActivity)
                        conv = conversation ?: conv
                        if (pendingHistory.isNotEmpty()) {
                            conv.messages.addAll(pendingHistory)
                            pendingHistory.clear()
                        }
                        val lastMsg = conv.messages.lastOrNull()
                        var finalMsgIndex = -1
                        if (finalText.isNotBlank() && !(lastMsg?.role == "assistant" && lastMsg.content == finalText)) {
                            conv.messages.add(ChatMsg("assistant", finalText))
                            finalMsgIndex = conv.messages.lastIndex
                        } else if (lastMsg?.role == "assistant" && lastMsg.content == finalText) {
                            finalMsgIndex = conv.messages.lastIndex
                        }

                        currentAiBubble = null
                        currentReasoningBubble = null
                        sending = false
                        removeThinking()
                        finishStatChip(if (AgentLoop.lastHardStopped) "■ 已彻底终止" else "✓ 完成")
                        if (AgentLoop.lastHardStopped) com.autopilot.app.ui.FloatingStatus.onError()
                        else com.autopilot.app.ui.FloatingStatus.onDone()
                        hiddenToolLines.clear()
                        btnPause.visibility = View.GONE
                        btnStopAll.visibility = View.GONE
                        saveConversation()
                        // 刚流式输出的消息也要支持长按菜单（复制/选文本/重新生成/朗读）
                        if (finalBubble != null && finalMsgIndex >= 0 && finalText.isNotBlank()) {
                            if (containsMarkdownTable(finalText)) {
                                val parent = finalBubble.parent as? ViewGroup
                                parent?.removeView(finalBubble)
                                if (parent is LinearLayout && parent.childCount <= 1) {
                                    msgContainer.removeView(parent)
                                }
                                val msgTime = conv.messages.getOrNull(finalMsgIndex)?.time ?: 0L
                                renderAssistantRich(finalText, msgTime, finalMsgIndex, finalText)
                            } else {
                                attachAssistantActions(finalBubble, finalMsgIndex, finalText)
                            }
                        }
                    }
                }
            )
        }
    }

    private fun prettyTool(n: String): String = n.replace("__", ".")

    private fun removeThinking() {
        thinkingView?.let { msgContainer.removeView(it) }
        thinkingView = null
        stopThinkingAnim()
    }

    private fun cleanupIncompleteHistory(conv: Conversation) {
        val msgs = conv.messages
        var i = 0
        while (i < msgs.size) {
            val m = msgs[i]
            if (m.role == "assistant" && m.toolCalls.isNotEmpty()) {

                val callIds = m.toolCalls.map { it.id }.toSet()
                var hasResult = false
                for (j in i + 1 until msgs.size) {
                    if (msgs[j].role == "tool" && msgs[j].toolCallId in callIds) {
                        hasResult = true
                        break
                    }
                }
                if (!hasResult) {

                    msgs[i] = m.copy(toolCalls = emptyList())
                }
            }
            i++
        }
    }

    private fun addToolCallBubble(toolName: String, args: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(4), 0, dp(2))
            }
        }
        val displayArgs = if (args.length > 120) args.take(120) + "…" else args
        val bubble = TextView(this).apply {
            text = "🔧 调用工具: $toolName\n$displayArgs"
            textSize = 12f
            setTextColor(0xFF1A1C25.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(0xFFF4F4F6.toInt(), dp(12), topLeft = dp(4))
            setMaxWidth((resources.displayMetrics.widthPixels * 0.85f).toInt())
        }
        row.addView(bubble)
        msgContainer.addView(row)
        scrollToBottom()
    }

    private fun addToolResultBubble(toolName: String, result: String, success: Boolean) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(2), 0, dp(4))
            }
        }
        val color = if (success) 0xFF1A1C25.toInt() else 0xFF8A8F9C.toInt()
        val icon = if (success) "✅" else "❌"
        val display = if (result.length > 300) result.take(300) + "…" else result
        val bubble = TextView(this).apply {
            text = "$icon $toolName 结果:\n$display"
            textSize = 11f
            setTextColor(color)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = rounded(0xFFF4F4F6.toInt(), dp(10), topLeft = dp(4))
            setMaxWidth((resources.displayMetrics.widthPixels * 0.85f).toInt())
        }
        row.addView(bubble)
        msgContainer.addView(row)
        scrollToBottom()
    }

    private fun addThinkingBubble(labelText: String = "正在回复…"): View {
        val isDark = (resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(5), 0, dp(5))
            }
        }
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = rounded(
                if (isDark) 0xFF2A2D35.toInt() else 0xFFFFFFFF.toInt(),
                dp(20), topLeft = dp(4)
            )
        }
        val dots = TextView(this).apply {
            text = "●○○"
            textSize = 14f
            setTextColor(0xFF1A1C25.toInt())
        }
        val label = TextView(this).apply {
            text = labelText
            textSize = 13f
            setTextColor(if (isDark) 0xFF8A8F9C.toInt() else 0xFF555A66.toInt())
            setPadding(dp(8), 0, 0, 0)
        }
        bubble.addView(dots)
        bubble.addView(label)
        row.addView(bubble)
        msgContainer.addView(row)
        scrollToBottom()

        val frames = arrayOf("●○○", "○●○", "○○●")
        var idx = 0
        thinkingAnimRunnable = object : Runnable {
            override fun run() {
                idx = (idx + 1) % 3
                dots.text = frames[idx]
                mainHandler.postDelayed(this, 400)
            }
        }
        mainHandler.postDelayed(thinkingAnimRunnable!!, 400)
        return row
    }

    private fun stopThinkingAnim() {
        thinkingAnimRunnable?.let { mainHandler.removeCallbacks(it) }
        thinkingAnimRunnable = null
    }

    private fun rounded(color: Int, radius: Int, topRight: Int = radius, topLeft: Int = radius, bottomRight: Int = radius, bottomLeft: Int = radius): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadii = floatArrayOf(
                topLeft.toFloat(), topLeft.toFloat(),
                topRight.toFloat(), topRight.toFloat(),
                bottomRight.toFloat(), bottomRight.toFloat(),
                bottomLeft.toFloat(), bottomLeft.toFloat()
            )
        }

    private fun outlined(color: Int, radius: Int, strokeColor: Int, strokeWidth: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
            setStroke(strokeWidth, strokeColor)
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(s: String) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    }
}

/** 暂停（两条圆角竖杠）/ 继续（右向圆角三角）图标，尺寸跟随 Drawable bounds。 */
private class PausePlayIcon(
    private val paused: Boolean,
    iconColor: Int
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = iconColor
        style = Paint.Style.FILL
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        if (paused) {
            val barW = w * 0.24f
            val barH = h * 0.66f
            val gap = w * 0.18f
            val r = barW / 2f
            val top = cy - barH / 2f
            val bottom = cy + barH / 2f
            val left1 = cx - gap / 2f - barW
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(left1, top, left1 + barW, bottom, r, r, paint)
            val left2 = cx + gap / 2f
            canvas.drawRoundRect(left2, top, left2 + barW, bottom, r, r, paint)
        } else {
            val halfH = h * 0.36f
            val x0 = cx - w * 0.20f
            val x1 = cx + w * 0.30f
            val path = Path().apply {
                moveTo(x0, cy - halfH)
                lineTo(x1, cy)
                lineTo(x0, cy + halfH)
                close()
            }
            paint.style = Paint.Style.FILL_AND_STROKE
            paint.strokeWidth = w * 0.16f
            canvas.drawPath(path, paint)
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Drawable")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
