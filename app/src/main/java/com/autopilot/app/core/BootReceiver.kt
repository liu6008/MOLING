package com.autopilot.app.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                try {
                    ScheduleManager.list(context).filter { it.enabled }.forEach {
                        ScheduleManager.arrange(context, it)
                    }
                } catch (e: Exception) {
                    AppLogger.log("Boot", "重排定时任务失败: ${e.message}")
                }
            }
        }
    }
}
