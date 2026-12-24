package com.autopilot.app.core

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArrayList

class NotificationReceiver : NotificationListenerService() {

    companion object {
        val recentNotifications = CopyOnWriteArrayList<NotificationInfo>()
        var listener: ((NotificationInfo) -> Unit)? = null
        private const val MAX_KEEP = 100

        @Volatile
        private var instance: NotificationReceiver? = null

        fun isConnected(): Boolean = instance != null

        fun activeNotifications(): List<NotificationInfo> {
            val svc = instance ?: return emptyList()
            return try {
                svc.activeNotifications.orEmpty().map { sbn ->
                    val extras = sbn.notification.extras
                    val title = extras?.getCharSequence("android.title")?.toString()?.trim() ?: ""
                    val text = extras?.getCharSequence("android.text")?.toString()?.trim()
                        ?: extras?.getCharSequence("android.bigText")?.toString()?.trim() ?: ""
                    NotificationInfo(sbn.packageName, title, text, sbn.postTime)
                }
            } catch (_: Exception) { emptyList() }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        instance = null
        super.onListenerDisconnected()
    }

    data class NotificationInfo(
        val packageName: String,
        val title: String,
        val text: String,
        val time: Long
    )

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {

            if (sbn.packageName == "com.autopilot.app.mod") return
            val extras = sbn.notification.extras ?: return
            val title = extras.getCharSequence("android.title")?.toString()?.trim() ?: ""
            val text = extras.getCharSequence("android.text")?.toString()?.trim() ?: ""

            if (title.isEmpty() && text.isEmpty()) return
            val info = NotificationInfo(sbn.packageName, title, text, System.currentTimeMillis())
            recentNotifications.add(0, info)
            while (recentNotifications.size > MAX_KEEP) {
                recentNotifications.removeAt(recentNotifications.size - 1)
            }
            listener?.invoke(info)
        } catch (_: Exception) {}
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {}
}
