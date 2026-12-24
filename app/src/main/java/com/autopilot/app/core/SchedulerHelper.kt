package com.autopilot.app.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

object SchedulerHelper {

    private fun alarmManager(ctx: Context) =
        ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun pendingIntent(ctx: Context, requestCode: Int, intent: Intent): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(ctx, requestCode, intent, flags)
    }

    private fun setExactCompat(am: AlarmManager, triggerAtMillis: Long, pi: PendingIntent) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        } catch (e: SecurityException) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } catch (_: Exception) {}
        } catch (_: Exception) {}
    }

    fun scheduleDelay(ctx: Context, requestCode: Int, intent: Intent, delayMs: Long) {
        val am = alarmManager(ctx)
        val pi = pendingIntent(ctx, requestCode, intent)
        am.cancel(pi)
        val triggerAt = System.currentTimeMillis() + delayMs
        setExactCompat(am, triggerAt, pi)
    }

    fun scheduleAtMillis(ctx: Context, requestCode: Int, intent: Intent, triggerAtMillis: Long) {
        val am = alarmManager(ctx)
        val pi = pendingIntent(ctx, requestCode, intent)
        am.cancel(pi)
        setExactCompat(am, triggerAtMillis, pi)
    }

    fun scheduleAtTime(ctx: Context, requestCode: Int, intent: Intent, hour: Int, minute: Int, daily: Boolean) {
        intent.putExtra("daily", daily).putExtra("hour", hour).putExtra("minute", minute)
            .putExtra("request_code", requestCode)
        val am = alarmManager(ctx)
        val pi = pendingIntent(ctx, requestCode, intent)
        am.cancel(pi)
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_MONTH, 1)
        }

        setExactCompat(am, cal.timeInMillis, pi)
    }

    fun scheduleDaily(ctx: Context, source: Intent, hour: Int, minute: Int) {
        val requestCode = source.getIntExtra("request_code", source.getStringExtra("task_id")?.hashCode() ?: 0)
        val next = Intent(ctx, TriggerReceiver::class.java).apply { putExtras(source) }
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_MONTH, 1)
        }
        setExactCompat(
            alarmManager(ctx), cal.timeInMillis,
            pendingIntent(ctx, requestCode, next)
        )
    }

    fun cancel(ctx: Context, requestCode: Int, intent: Intent) {
        alarmManager(ctx).cancel(pendingIntent(ctx, requestCode, intent))
    }

    fun isScheduled(ctx: Context, requestCode: Int, intent: Intent): Boolean =
        PendingIntent.getBroadcast(ctx, requestCode, intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) != null

    fun taskIntent(ctx: Context, taskId: String): Intent =
        Intent(ctx, TriggerReceiver::class.java)
            .putExtra("mode", "task")
            .putExtra("task_id", taskId)
            .putExtra("request_code", taskId.hashCode())

    fun aiMessageIntent(ctx: Context, message: String): Intent =
        Intent(ctx, TriggerReceiver::class.java)
            .putExtra("mode", "ai")
            .putExtra("ai_message", message)
            .putExtra("request_code", message.hashCode())
}
