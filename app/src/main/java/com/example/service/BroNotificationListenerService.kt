package com.example.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import com.example.data.CapturedNotification
import com.example.state.BroStateHub

/**
 * Listens for live WhatsApp, SMS, Telegram, and messaging notifications so Bro can
 * read incoming messages aloud even when the phone is locked, and reply via RemoteInput.
 */
class BroNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            activeNotifications?.forEach { captureIfMessaging(it) }
        } catch (_: SecurityException) {
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        captureIfMessaging(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        BroStateHub.removeNotificationByKey(sbn.key)
    }

    private fun captureIfMessaging(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val pkg = sbn.packageName ?: return
        val supportedApp = SUPPORTED_PACKAGES[pkg]
        val isMessageCategory = sbn.notification.category == Notification.CATEGORY_MESSAGE
        if (supportedApp == null && !isMessageCategory) return

        val extras = sbn.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val body = if (bigText.length > text.length) bigText else text
        if (title.isBlank() || body.isBlank()) return
        // Skip summary headers like "3 new messages"
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val replyPair = findReplyAction(sbn.notification)
        val appName = supportedApp ?: resolveAppLabel(pkg)

        BroStateHub.upsertNotification(
            CapturedNotification(
                key = sbn.key,
                packageName = pkg,
                appName = appName,
                sender = title,
                message = body,
                timestampMs = sbn.postTime,
                replyActionIntent = replyPair?.first,
                remoteInput = replyPair?.second
            )
        )
    }

    private fun findReplyAction(notification: Notification): Pair<android.app.PendingIntent, android.app.RemoteInput>? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val input = inputs.firstOrNull { it.allowFreeFormInput } ?: inputs.firstOrNull()
            val pending = action.actionIntent
            if (input != null && pending != null) {
                return pending to input
            }
        }
        return null
    }

    private fun resolveAppLabel(pkg: String): String = try {
        val info = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (_: Exception) {
        pkg.substringAfterLast('.')
    }

    companion object {
        private val SUPPORTED_PACKAGES = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "com.google.android.apps.messaging" to "Messages",
            "com.android.mms" to "Messages",
            "org.telegram.messenger" to "Telegram",
            "com.instagram.android" to "Instagram"
        )

        fun isPermissionGranted(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, BroNotificationListenerService::class.java)
            return flat.split(':').any { entry ->
                val cn = ComponentName.unflattenFromString(entry)
                cn != null && TextUtils.equals(cn.packageName, target.packageName) &&
                    TextUtils.equals(cn.className, target.className)
            }
        }
    }
}
