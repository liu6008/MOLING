package com.autopilot.app.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.data.Personalize
import com.autopilot.app.data.Store
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface

class PersonalizeActivity : AppCompatActivity() {

    private lateinit var listBox: LinearLayout
    private var pendingWhich = Personalize.HOME_IMAGE

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val which = pendingWhich
        if (uri != null) {
            val ok = Personalize.importFromUri(this, which, uri)
            toast(if (ok) "自定义照片已生效" else "导入失败，请换一张清晰的图片")
        }
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bgColor(this@PersonalizeActivity))
        }
        root.addView(Ui.text(this, "图片与头像", 20, bold = true).apply {
            setPadding(dp(20), dp(20), dp(20), dp(2))
        })
        root.addView(Ui.text(this, "用 1:1 的方形照片替换对话首页的图片、聊天里 AI 的头像。两项互不影响，随时可恢复默认。",
            12, Ui.textColor(this, true)).apply {
            setPadding(dp(20), 0, dp(20), dp(8))
        })

        val scroll = android.widget.ScrollView(this)
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listBox)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        listBox.removeAllViews()
        listBox.addView(Ui.sectionTitle(this, "对话首页图片"))
        listBox.addView(buildCard(
            Personalize.HOME_IMAGE, "对话首页图片",
            "只替换新对话欢迎页中央的图片；默认显示应用自身图标，不影响聊天头像。"
        ))
        listBox.addView(Ui.sectionTitle(this, "聊天 AI 头像"))
        listBox.addView(buildCard(
            Personalize.AVATAR, "聊天 AI 头像",
            "替换对话中每条 AI 回复左侧的圆形头像（默认为蓝底白字“AI”）。"
        ))
    }

    private fun buildCard(which: Int, title: String, note: String): View {
        val isDefault = if (which == Personalize.HOME_IMAGE) Store.isHomeImageDefault() else Store.isAvatarDefault()
        val hasFile = Personalize.hasSavedCustom(this, which)
        val previewDp = if (which == Personalize.HOME_IMAGE) 84 else 56

        val card = Ui.card(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val top = Ui.hRow(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val previewHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(previewDp), dp(previewDp)).apply {
                marginEnd = dp(14)
            }
        }
        previewHost.addView(buildPreview(which, isDefault, hasFile, previewDp))
        top.addView(previewHost)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(this, title, 15, bold = true))
        val status = when {
            !isDefault && hasFile -> "当前：自定义照片"
            isDefault && hasFile -> "当前：默认样式（已存照片，关闭“使用默认”即启用）"
            else -> "当前：默认样式"
        }
        col.addView(Ui.text(this, status, 12, Ui.textColor(this, true)).apply {
            setPadding(0, dp(3), 0, 0)
        })
        top.addView(col)
        box.addView(top)

        val swRow = Ui.hRow(this).apply {
            setPadding(0, dp(12), 0, dp(6))
            gravity = Gravity.CENTER_VERTICAL
        }
        swRow.addView(Ui.text(this, "使用默认", 14).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val sw = Switch(this)
        sw.isChecked = isDefault
        sw.setOnCheckedChangeListener { _, on ->
            if (on) {
                setDefault(which, true)
                toast("已恢复默认样式")
                refresh()
            } else {

                if (hasFile) {
                    setDefault(which, false)
                    toast("已启用自定义照片")
                    refresh()
                } else {
                    pendingWhich = which
                    try { pickImage.launch("image/*") } catch (_: Exception) { toast("无法打开相册") }
                    refresh()
                }
            }
        }
        swRow.addView(sw)
        box.addView(swRow)

        val btnRow = Ui.hRow(this)
        val importBtn = MaterialButton(this).apply {
            text = "导入 1:1 照片"
            isEnabled = !isDefault
            alpha = if (isDefault) 0.45f else 1f
            setOnClickListener {
                pendingWhich = which
                try { pickImage.launch("image/*") } catch (_: Exception) { toast("无法打开相册") }
            }
        }
        btnRow.addView(importBtn)
        val removeBtn = MaterialButton(this).apply {
            text = "移除照片"
            visibility = if (hasFile) View.VISIBLE else View.GONE
            setOnClickListener {
                MaterialAlertDialogBuilder(this@PersonalizeActivity)
                    .setTitle("移除自定义照片")
                    .setMessage("确定删除这张自定义照片并恢复默认？")
                    .setPositiveButton("移除") { _, _ ->
                        Personalize.clearCustom(this@PersonalizeActivity, which)
                        toast("已恢复默认")
                        refresh()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
        btnRow.addView(removeBtn)
        box.addView(btnRow)

        box.addView(Ui.text(this, note, 11, Ui.textColor(this, true)).apply {
            setPadding(0, dp(8), 0, 0)
        })

        card.addView(box)
        return card
    }

    private fun buildPreview(which: Int, isDefault: Boolean, hasFile: Boolean, sizeDp: Int): View {
        val saved = Personalize.savedCircleDrawable(this, which)
        if (saved != null) {
            return ImageView(this).apply {
                setImageDrawable(saved)
                scaleType = ImageView.ScaleType.CENTER_CROP
                alpha = if (isDefault) 0.35f else 1f
                layoutParams = FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER)
            }
        }
        val bgColor = if (which == Personalize.HOME_IMAGE) 0xFFE9EAEE.toInt() else 0xFF4F6BFF.toInt()
        val fgColor = if (which == Personalize.HOME_IMAGE) 0xFF6B7080.toInt() else 0xFFFFFFFF.toInt()
        val label = if (which == Personalize.HOME_IMAGE) "默认" else "AI"
        return TextView(this).apply {
            text = label
            textSize = if (which == Personalize.HOME_IMAGE) 13f else 12f
            setTextColor(fgColor)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(bgColor)
            }
            layoutParams = FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER)
        }
    }

    private fun setDefault(which: Int, default: Boolean) {
        if (which == Personalize.HOME_IMAGE) Store.setHomeImageDefault(default) else Store.setAvatarDefault(default)
    }

    private fun dp(v: Int): Int = Ui.dp(this, v)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
