package com.autopilot.app.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import com.autopilot.app.ChatActivity
import com.autopilot.app.data.Store

class FloatingService : Service() {

    companion object {
        private const val CHANNEL_ID = "mod_float_status"
        private const val NOTIF_ID = 8802

        fun start(ctx: Context) {
            if (!Store.floatEnable()) return
            if (!Settings.canDrawOverlays(ctx)) return
            try {
                val it = Intent(ctx.applicationContext, FloatingService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.applicationContext.startForegroundService(it)
                else ctx.applicationContext.startService(it)
            } catch (_: Exception) {}
        }

        fun stop(ctx: Context) {
            try {
                ctx.applicationContext.stopService(Intent(ctx.applicationContext, FloatingService::class.java))
            } catch (_: Exception) {}
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {

        try {
            startForeground(NOTIF_ID, notification())
        } catch (_: Exception) {}
        if (!Store.floatEnable() || !Settings.canDrawOverlays(this)) {
            FloatingStatus.detach()
            stopSelf()
            return START_NOT_STICKY
        }
        FloatingStatus.attach(this)
        return START_STICKY
    }

    override fun onDestroy() {
        try { FloatingStatus.detach() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, "悬浮窗", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "悬浮状态窗运行中的常驻通知（可到系统设置里隐藏）" })
        }
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, ChatActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("MOLING · 悬浮窗")
            .setContentText("悬浮状态窗正在运行")
            .setContentIntent(open)
            .setOngoing(true)
            .setAutoCancel(false)
            .build()
    }
}
