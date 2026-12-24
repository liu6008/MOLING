package com.autopilot.app.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.autopilot.app.data.Store
import com.autopilot.app.engine.TaskEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class TriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val mode = intent.getStringExtra("mode") ?: "task"
        val pending = goAsync()

        CoroutineScope(Dispatchers.Main).launch {
            try {
                val scheduleId = intent.getStringExtra("schedule_id")
                when {

                    !scheduleId.isNullOrBlank() -> {
                        val msg = ScheduleManager.onFired(context, scheduleId)
                        deliverAiMessage(context, msg, scheduleId)
                    }

                    mode == "ai" -> deliverAiMessage(context, intent.getStringExtra("ai_message").orEmpty(), "")

                    else -> {
                        val taskId = intent.getStringExtra("task_id")
                        val task = taskId?.let { Store.getTask(it) }
                        if (task != null && task.steps.isNotEmpty()) {
                            TaskEngine.run(this, task)
                        }
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun deliverAiMessage(context: Context, msg: String?, scheduleId: String) {
        if (msg.isNullOrBlank()) return
        val svc = Intent(context, ScheduleRunService::class.java)
            .putExtra(ScheduleRunService.EXTRA_MESSAGE, msg)
            .putExtra(ScheduleRunService.EXTRA_SCHEDULE_ID, scheduleId)
        try {
            ContextCompat.startForegroundService(context, svc)
        } catch (e: Exception) {
            AppLogger.log("Schedule", "后台服务启动失败，转为待发送: ${e.javaClass.simpleName}: ${e.message}")
            context.getSharedPreferences("autopilot_store", Context.MODE_PRIVATE)
                .edit().putString("pending_ai_message", msg).apply()

            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
                        as android.app.NotificationManager
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    nm.createNotificationChannel(android.app.NotificationChannel(
                        "mod_schedule_fallback", "定时任务（待执行）",
                        android.app.NotificationManager.IMPORTANCE_DEFAULT
                    ))
                }
                val open = android.app.PendingIntent.getActivity(
                    context, 1,
                    Intent(context, com.autopilot.app.ChatActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
                val n = android.app.Notification.Builder(context, "mod_schedule_fallback")
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle("定时任务待执行")
                    .setContentText(msg)
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build()
                nm.notify(9801, n)
            } catch (_: Exception) {}
        }
    }
}
