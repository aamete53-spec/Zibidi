package com.jarvis.assistant

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class JarvisNotificationService : NotificationListenerService() {
    companion object {
        @Volatile
        var instance: JarvisNotificationService? = null
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        instance = null
    }

    fun getRecentNotificationsSummary(): List<String> {
        val list = activeNotifications ?: return emptyList()
        return list.take(10).mapNotNull { sbn: StatusBarNotification ->
            val extras = sbn.notification.extras
            val title = extras.getString("android.title") ?: return@mapNotNull null
            val text = extras.getCharSequence("android.text")?.toString() ?: ""
            "${sbn.packageName}: $title - $text"
        }
    }
}
