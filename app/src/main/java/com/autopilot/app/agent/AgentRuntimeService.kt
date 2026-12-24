package com.autopilot.app.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.autopilot.app.R

class AgentRuntimeService : Service() {

    companion object {
        private const val CHANNEL = "agent_runtime"
        private const val NOTI_ID = 4201

        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(
                    ctx.applicationContext, Intent(ctx.applicationContext, AgentRuntimeService::class.java)
                )
            } catch (_: Exception) {  }
        }

        fun refresh(ctx: Context) {
            try {
                val running = AgentRuntime.runningCount
                val queued = AgentRuntime.queueDepth
                if (running == 0 && queued == 0) {
                    ctx.applicationContext.stopService(Intent(ctx.applicationContext, AgentRuntimeService::class.java))
                } else {
                    start(ctx)
                }
            } catch (_: Exception) {}
        }
    }

    private var wakeLock: android.os.PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        AgentRuntime.init(this)
        createChannel()
        startForeground(NOTI_ID, buildNotification())

        try {
            val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
            wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "mod:agent_runtime")
            wakeLock?.acquire(30 * 60 * 1000L)
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try { startForeground(NOTI_ID, buildNotification()) } catch (_: Exception) {}

        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val running = AgentRuntime.runningCount
        val queued = AgentRuntime.queueDepth
        val text = if (running + queued == 0) "智能体待命"
        else "$running 个智能体运行中" + if (queued > 0) "，$queued 个排队" else ""
        val open = Intent(this, com.autopilot.app.MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = android.app.PendingIntent.getActivity(
            this, 0, open,
            if (Build.VERSION.SDK_INT >= 23) android.app.PendingIntent.FLAG_IMMUTABLE else 0
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("MOLING · 多智能体工作台")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "智能体运行", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                }
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
