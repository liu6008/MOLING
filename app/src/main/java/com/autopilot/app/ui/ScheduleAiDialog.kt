package com.autopilot.app.ui

import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.autopilot.app.core.ScheduleManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Calendar

object ScheduleAiDialog {

    fun show(
        ctx: android.content.Context,
        presetMessage: String = "",
        title: String = "定时指令",
        onChanged: (() -> Unit)? = null
    ) {
        val pad = Ui.dp(ctx, 20)
        val scroll = ScrollView(ctx)
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, 0)
        }
        scroll.addView(container)

        container.addView(label(ctx, "要 AI 做什么"))
        val input = EditText(ctx).apply {
            hint = "例如：打开手电筒 / 查天气并语音播报"
            setText(presetMessage)
            minLines = 2
            gravity = android.view.Gravity.TOP
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 10).toFloat(); setColor(0xFFF4F4F6.toInt())
            }
        }
        container.addView(input)

        container.addView(label(ctx, "时间").apply { setPadding(0, Ui.dp(ctx, 16), 0, Ui.dp(ctx, 4)) })
        val now = Calendar.getInstance()
        val timePicker = TimePicker(ctx).apply {
            setIs24HourView(true)
            hour = (now.get(Calendar.HOUR_OF_DAY) + 1) % 24
            minute = 0
            minimumHeight = Ui.dp(ctx, 210)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(timePicker)

        container.addView(label(ctx, "重复").apply { setPadding(0, Ui.dp(ctx, 12), 0, Ui.dp(ctx, 6)) })
        var mode = ScheduleManager.MODE_ONCE
        val modePills = mutableListOf<TextView>()
        val weekRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(0, Ui.dp(ctx, 8), 0, Ui.dp(ctx, 4))
        }

        val weekDefs = listOf(
            "一" to Calendar.MONDAY, "二" to Calendar.TUESDAY, "三" to Calendar.WEDNESDAY,
            "四" to Calendar.THURSDAY, "五" to Calendar.FRIDAY, "六" to Calendar.SATURDAY,
            "日" to Calendar.SUNDAY
        )
        val selectedDays = mutableSetOf<Int>()
        val dayBtns = mutableListOf<TextView>()
        weekDefs.forEach { (name, dow) ->
            val b = dayCircle(ctx, name)
            refreshDayBtn(b)
            b.setOnClickListener {
                if (!selectedDays.add(dow)) { selectedDays.remove(dow); b.isSelected = false }
                else b.isSelected = true
                refreshDayBtn(b)
            }
            dayBtns.add(b); weekRow.addView(b)
        }
        fun selectMode(newMode: String, selected: TextView) {
            mode = newMode
            modePills.forEach { it.isSelected = (it === selected); refreshPill(it) }
            weekRow.visibility = if (newMode == ScheduleManager.MODE_WEEKLY) View.VISIBLE else View.GONE
        }
        val modeRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val oncePill = modePill(ctx, "仅一次"); val dailyPill = modePill(ctx, "每天"); val weeklyPill = modePill(ctx, "按星期")
        oncePill.isSelected = true
        listOf(oncePill, dailyPill, weeklyPill).forEach { refreshPill(it) }
        oncePill.setOnClickListener { selectMode(ScheduleManager.MODE_ONCE, oncePill) }
        dailyPill.setOnClickListener { selectMode(ScheduleManager.MODE_DAILY, dailyPill) }
        weeklyPill.setOnClickListener { selectMode(ScheduleManager.MODE_WEEKLY, weeklyPill) }
        modePills.addAll(listOf(oncePill, dailyPill, weeklyPill))
        modePills.forEach { modeRow.addView(it) }
        container.addView(modeRow)
        container.addView(weekRow)

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val msg = input.text.toString().trim()
            if (msg.isEmpty()) { toast(ctx, "先写一句要 AI 做的事"); return@setOnClickListener }
            if (mode == ScheduleManager.MODE_WEEKLY && selectedDays.isEmpty()) {
                toast(ctx, "请至少选择一个星期"); return@setOnClickListener
            }
            val item = ScheduleManager.Item(
                id = com.autopilot.app.data.Store.newId(),
                message = msg,
                hour = timePicker.hour, minute = timePicker.minute,
                mode = mode, weekdays = selectedDays.sorted().toMutableList(),
                enabled = true
            )
            ScheduleManager.upsert(ctx, item)
            toast(ctx, "已设置：${ScheduleManager.nextText(item)}")
            onChanged?.invoke()
            dialog.dismiss()
        }
    }

    private fun label(ctx: android.content.Context, s: String) = Ui.text(ctx, s, 14, bold = true).apply {
        setTextColor(0xFF1A1C25.toInt())
    }

    private fun modePill(ctx: android.content.Context, s: String): TextView = TextView(ctx).apply {
        text = s; textSize = 13f; gravity = android.view.Gravity.CENTER
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        lp.marginEnd = Ui.dp(ctx, 8); layoutParams = lp
        setPadding(0, Ui.dp(ctx, 9), 0, Ui.dp(ctx, 9))
    }

    private fun refreshPill(tv: TextView) {
        tv.setTextColor(if (tv.isSelected) 0xFFFFFFFF.toInt() else 0xFF555A66.toInt())
        tv.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = Ui.dp(tv.context, 14).toFloat()
            setColor(if (tv.isSelected) 0xFF4D6BFE.toInt() else 0xFFF1F2F5.toInt())
        }
    }

    private fun dayCircle(ctx: android.content.Context, s: String): TextView = TextView(ctx).apply {
        text = s; textSize = 13f; gravity = android.view.Gravity.CENTER
        val sz = Ui.dp(ctx, 38)
        layoutParams = LinearLayout.LayoutParams(0, sz, 1f).apply { marginEnd = Ui.dp(ctx, 6) }
        isSelected = false
    }

    private fun refreshDayBtn(tv: TextView) {
        tv.setTextColor(if (tv.isSelected) 0xFFFFFFFF.toInt() else 0xFF555A66.toInt())
        tv.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(if (tv.isSelected) 0xFF4D6BFE.toInt() else 0xFFF1F2F5.toInt())
        }
    }

    private fun toast(ctx: android.content.Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()
}
