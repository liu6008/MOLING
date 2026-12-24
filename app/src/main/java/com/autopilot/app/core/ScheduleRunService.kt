package com.autopilot.app.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.autopilot.app.ChatActivity
import com.autopilot.app.ai.AgentLoop
import com.autopilot.app.ai.LlmClient
import com.autopilot.app.data.ChatStore
import com.autopilot.app.data.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ScheduleRunService : Service() {

    companion object {
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_SCHEDULE_ID = "schedule_id"
        private const val CHANNEL_ID = "mod_schedule_run"
        private const val NOTIF_ID = 8801
        private const val WAIT_IDLE_MAX_MS = 5 * 60 * 1000L
        private val runMutex = Mutex()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Mod:ScheduleRun")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val message = intent?.getStringExtra(EXTRA_MESSAGE)?.trim().orEmpty()
        val scheduleId = intent?.getStringExtra(EXTRA_SCHEDULE_ID).orEmpty()

        startForeground(NOTIF_ID, notification("定时任务准备中…", message.ifBlank { "无效任务" }, true))
        if (message.isBlank()) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        scope.launch {
            runMutex.withLock {
                try {
                    acquireWake()
                    execute(message, scheduleId)
                } catch (e: Exception) {
                    AppLogger.log("ScheduleRun", "执行异常: ${e.javaClass.simpleName}: ${e.message}")
                    notifyFinal("定时任务失败", e.message ?: "未知错误")
                } finally {
                    releaseWake()
                    stopSelfResult(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun execute(message: String, scheduleId: String) {

        var waited = 0L
        while (AgentLoop.isRunning && waited < WAIT_IDLE_MAX_MS) {
            notify("等待上一个任务结束…", message, true)
            delay(5000)
            waited += 5000
        }
        if (AgentLoop.isRunning) {
            notifyFinal("定时任务未执行", "上一个 AI 任务仍在运行，请稍后重试")
            return
        }

        val model = Store.defaultModelId()?.let { Store.getModel(it) }
            ?: Store.getModels().firstOrNull()
        if (model == null) {
            notifyFinal("定时任务未执行", "还没有配置可用的模型")
            return
        }

        val conv = ChatStore.loadActive(this)
        val history = conv.messages.map {
            LlmClient.Msg(
                role = it.role,
                content = it.content,
                toolCalls = it.toolCalls,
                toolCallId = it.toolCallId,
                isSummary = it.isSummary
            )
        }
        if (conv.messages.isEmpty()) conv.title = message.take(16)
        conv.messages.add(ChatStore.Msg("user", message, time = System.currentTimeMillis()))
        ChatStore.save(this, conv)
        notify("定时任务执行中…", message, true)

        val streamed = StringBuilder()
        var lastError = ""
        val result = try {
            AgentLoop.run(
                userInput = message,
                history = history,
                model = model,
                ctx = this,
                callback = object : AgentLoop.AgentCallback {
                    override fun onDelta(delta: String) { streamed.append(delta) }
                    override fun onError(error: String) { lastError = error }
                }
            )
        } catch (e: Exception) {
            lastError = e.message ?: e.javaClass.simpleName
            emptyList()
        }

        val finalText = streamed.toString().ifBlank {
            result.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }?.content.orEmpty()
        }
        if (finalText.isBlank()) {
            notifyFinal("定时任务失败", lastError.ifBlank { "模型没有返回内容" })
            return
        }

        val fresh = ChatStore.loadActive(this)
        val last = fresh.messages.lastOrNull()
        if (!(last?.role == "assistant" && last.content == finalText)) {
            fresh.messages.add(ChatStore.Msg("assistant", finalText))
        }
        ChatStore.save(this, fresh)
        AppLogger.log("ScheduleRun", "完成 schedule=$scheduleId chars=${finalText.length}")
        notifyFinal("定时任务已完成", finalText.take(120))
    }

    private fun acquireWake() {
        try {
            wakeLock?.let { if (!it.isHeld) it.acquire(15 * 60 * 1000L) }
        } catch (_: Exception) {}
    }

    private fun releaseWake() {
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, "定时任务", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "MOLING 的定时任务后台执行状态" })
        }
    }

    private fun notification(title: String, body: String, ongoing: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, ChatActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
        return b.build()
    }

    private fun notifyFinal(title: String, body: String) {
        try { stopForeground(Service.STOP_FOREGROUND_DETACH) } catch (_: Exception) {}
        notify(title, body, false)
    }

    private fun notify(title: String, body: String, ongoing: Boolean) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, notification(title, body, ongoing))
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        scope.cancel()
        releaseWake()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
