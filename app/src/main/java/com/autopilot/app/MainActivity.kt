package com.autopilot.app

import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.autopilot.app.core.ShizukuManager
import com.autopilot.app.ui.*

class MainActivity : AppCompatActivity() {

    private data class NavItem(
        val id: Int,
        val icon: Int,
        val label: Int,
        val fragment: () -> Fragment
    )

    private val navItems = listOf(
        NavItem(R.id.nav_friends, R.drawable.ic_friends, R.string.tab_friends) { FriendsFragment() },
        NavItem(R.id.nav_groups, R.drawable.ic_group, R.string.tab_groups) { GroupsFragment() },
        NavItem(R.id.nav_tools, R.drawable.ic_tool, R.string.tab_tools) { ToolsFragment() },
        NavItem(R.id.nav_models, R.drawable.ic_model, R.string.tab_models) { ModelsFragment() },
        NavItem(R.id.nav_settings, R.drawable.ic_settings, R.string.tab_settings) { SettingsFragment() }
    )

    private var currentTabId: Int = R.id.nav_friends
    private lateinit var bottomNav: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!com.autopilot.app.core.Disclaimer.isAccepted(this)) {
            startActivity(android.content.Intent(this, com.autopilot.app.ui.DisclaimerActivity::class.java))
            finish()
            return
        }
        try {
            setContentView(R.layout.activity_main)
            bottomNav = findViewById(R.id.bottom_nav)
            setupBottomNav()
            switchToTab(R.id.nav_friends)
            requestAllPermissions()

            val crash = App.lastCrash
            if (!crash.isNullOrBlank()) {
                showCrashBanner(crash)
            }

            val prefs = getSharedPreferences("autopilot_prefs", MODE_PRIVATE)
            if (!prefs.getBoolean("guided", false)) {
                prefs.edit().putBoolean("guided", true).apply()
                showFirstRunGuide()
            }

            if (savedInstanceState == null) {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    if (!isFinishing && !isDestroyed) com.autopilot.app.ui.UpdateDialog.checkSilentlyOnce(this)
                }, 500)
            }
        } catch (e: Exception) {
            showCrash("启动失败: ${e.message}\n${e.stackTraceToString()}")
        }
    }

    private fun showFirstRunGuide() {
        val msg = """欢迎使用 AI 自动化助手！

开始前请完成 3 步设置：

1️⃣ 添加模型 — 底部「模型」页，添加 DeepSeek 等 OpenAI 兼容模型
2️⃣ 开启无障碍 — 底部「首页」点击无障碍状态，前往系统设置开启
3️⃣ 开始对话 — 回到「对话」页，直接说出你的需求

完成后即可在「对话」页和 AI 对话，AI 会自动调用工具完成任务。"""
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("快速开始")
            .setMessage(msg)
            .setPositiveButton("开始使用", null)
            .show()
    }

    private fun setupBottomNav() {
        bottomNav.removeAllViews()
        val density = resources.displayMetrics.density
        val iconSize = (22 * density).toInt()
        val padV = (6 * density).toInt()

        for (item in navItems) {
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(0, padV, 0, padV)
                tag = item.id
                setOnClickListener { switchToTab(item.id) }
            }
            val icon = ImageView(this).apply {
                setImageResource(item.icon)
                layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
                tag = "icon"
            }
            val label = TextView(this).apply {
                text = getString(item.label)
                textSize = 11f
                setPadding(0, (2 * density).toInt(), 0, 0)
                tag = "label"
                gravity = Gravity.CENTER
            }
            container.addView(icon)
            container.addView(label)
            bottomNav.addView(container)
        }
        updateNavSelection()
    }

    private fun updateNavSelection() {
        val selectedColor = 0xFF4F6BFF.toInt()
        val unselectedColor = 0xFF8A8F9C.toInt()
        for (i in 0 until bottomNav.childCount) {
            val child = bottomNav.getChildAt(i) as LinearLayout
            val isSelected = child.tag == currentTabId
            val icon = child.findViewWithTag<ImageView>("icon")
            val label = child.findViewWithTag<TextView>("label")
            val color = if (isSelected) selectedColor else unselectedColor
            icon?.setColorFilter(color)
            label?.setTextColor(color)
            label?.setTypeface(null, if (isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    fun switchToTab(id: Int) {
        val item = navItems.firstOrNull { it.id == id } ?: return
        if (currentTabId == id && supportFragmentManager.fragments.isNotEmpty()) {
            updateNavSelection()
            return
        }
        currentTabId = id
        updateNavSelection()
        try {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, item.fragment())
                .commit()
        } catch (e: Exception) {
            showCrash("页面切换失败: ${e.message}")
        }
    }

    private fun requestAllPermissions() {
        val perms = mutableListOf<String>()

        if (android.os.Build.VERSION.SDK_INT >= 33) {
            perms.add(android.Manifest.permission.POST_NOTIFICATIONS)
        }

        perms.add(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        if (android.os.Build.VERSION.SDK_INT <= 29) {
            perms.add(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

        perms.add(android.Manifest.permission.CAMERA)

        perms.add(android.Manifest.permission.RECORD_AUDIO)

        perms.add(android.Manifest.permission.ACCESS_FINE_LOCATION)
        perms.add(android.Manifest.permission.ACCESS_COARSE_LOCATION)

        perms.add(android.Manifest.permission.READ_CONTACTS)
        perms.add(android.Manifest.permission.WRITE_CONTACTS)

        perms.add(android.Manifest.permission.READ_PHONE_STATE)

        perms.add(android.Manifest.permission.READ_SMS)
        perms.add(android.Manifest.permission.READ_CALL_LOG)

        perms.add(android.Manifest.permission.READ_CALENDAR)
        perms.add(android.Manifest.permission.WRITE_CALENDAR)

        perms.add(android.Manifest.permission.GET_ACCOUNTS)
        perms.add(android.Manifest.permission.ADD_VOICEMAIL)
        perms.add(android.Manifest.permission.CALL_PHONE)
        if (android.os.Build.VERSION.SDK_INT >= 26) perms.add(android.Manifest.permission.READ_PHONE_NUMBERS)
        perms.add(android.Manifest.permission.BODY_SENSORS)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            perms.add(android.Manifest.permission.ACTIVITY_RECOGNITION)
        }

        val need = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isNotEmpty()) {
            requestPermissions(need.toTypedArray(), 20001)
        }

        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            guideSpecialPermissions()
        }, 800)
    }

    private fun guideSpecialPermissions() {
        val tips = mutableListOf<String>()
        if (!android.provider.Settings.canDrawOverlays(this)) tips.add("悬浮权限（手势录制用）")

        if (!com.autopilot.app.util.AllFilesAccess.hasAccess(this)) {
            tips.add(if (android.os.Build.VERSION.SDK_INT >= 30) "所有文件访问权限" else "存储权限")
        }

        try {
            val am = getSystemService(ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
            val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo.serviceInfo.packageName == packageName }
            if (!enabled) tips.add("无障碍服务")
        } catch (_: Exception) {}
        if (!ShizukuManager.isReady()) tips.add("Shizuku 授权")

        if (tips.isNotEmpty()) {
            android.widget.Toast.makeText(this, "建议开启：${tips.joinToString("、")}（首页权限卡片可一键前往）", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun showCrash(msg: String) {
        try {
            val scroll = ScrollView(this)
            val layout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(48, 48, 48, 48)
                setBackgroundColor(0xFF4F6BFF.toInt())
            }
            val title = TextView(this).apply {
                text = "应用启动遇到问题"
                textSize = 20f
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 24)
            }
            val body = TextView(this).apply {
                text = msg + "\n\n日志文件路径：\n/sdcard/Android/data/com.autopilot.app/files/crash.log\n\n请将此日志发给开发者以排查问题。"
                textSize = 13f
                setTextColor(0xFFB4B7C0.toInt())
            }
            layout.addView(title)
            layout.addView(body)
            scroll.addView(layout)
            setContentView(scroll)
        } catch (_: Exception) {}
    }

    private fun showCrashBanner(crash: String) {
        try {
            val container = findViewById<ViewGroup>(android.R.id.content)
            val banner = TextView(this).apply {
                text = "⚠ 检测到上次启动异常，点击查看日志\n${crash.take(100)}..."
                textSize = 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(0xFF8A8F9C.toInt())
                setPadding(32, 24, 32, 24)
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { showCrash(crash) }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            container.addView(banner, lp)
        } catch (_: Exception) {}
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == ShizukuManager.PERMISSION_REQUEST_CODE) {
            val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            ShizukuManager.notifyPermissionResult(granted)
        }
    }
}
