package com.example.system

import android.Manifest
import android.app.KeyguardManager
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.ActionBadge
import com.example.data.PermissionSnapshot
import com.example.service.BroNotificationListenerService
import com.example.state.BroStateHub
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ToolExecutionResult(
    val toolName: String,
    val badge: ActionBadge,
    val payload: Map<String, String>
)

/**
 * Executes real Android system commands requested by Gemini Function Calling,
 * strictly enforcing the Lock Screen privacy/safety policy.
 */
class BroActionExecutor(private val context: Context) {

    companion object {
        private const val TAG = "BroActionExecutor"

        private val APP_PACKAGE_HINTS = mapOf(
            "whatsapp" to "com.whatsapp",
            "व्हाट्सएप" to "com.whatsapp",
            "youtube" to "com.google.android.youtube",
            "यूट्यूब" to "com.google.android.youtube",
            "chrome" to "com.android.chrome",
            "क्रोम" to "com.android.chrome",
            "instagram" to "com.instagram.android",
            "इंस्टाग्राम" to "com.instagram.android",
            "maps" to "com.google.android.apps.maps",
            "मैप्स" to "com.google.android.apps.maps",
            "gmail" to "com.google.android.gm",
            "spotify" to "com.spotify.music",
            "telegram" to "org.telegram.messenger",
            "messages" to "com.google.android.apps.messaging",
            "मैसेज" to "com.google.android.apps.messaging",
            "calculator" to "com.google.android.calculator",
            "कैलकुलेटर" to "com.google.android.calculator",
            "camera" to "com.android.camera",
            "कैमरा" to "com.android.camera",
            "clock" to "com.google.android.deskclock"
        )
    }

    fun isDeviceActuallyLocked(): Boolean {
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return keyguard?.isDeviceLocked == true || keyguard?.isKeyguardLocked == true
    }

    fun isEffectivelyLocked(): Boolean =
        BroStateHub.isEffectivelyLocked(isDeviceActuallyLocked())

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun checkPermissions(): PermissionSnapshot {
        val recordAudio = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val postNotif = if (android.os.Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else true
        val callPhone = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED
        val readContacts = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        val listener = BroNotificationListenerService.isPermissionGranted(context)
        return PermissionSnapshot(
            hasRecordAudio = recordAudio,
            hasPostNotifications = postNotif,
            hasCallPhone = callPhone,
            hasReadContacts = readContacts,
            hasNotificationListener = listener,
            isOnline = isNetworkAvailable()
        )
    }

    fun executeTool(name: String, args: Map<String, String>): ToolExecutionResult {
        val locked = isEffectivelyLocked()
        return when (name) {
            "make_call" -> executeMakeCall(args["contact_name"].orEmpty(), args["phone_number"].orEmpty())
            "read_notifications" -> executeReadNotifications(args["app_filter"].orEmpty())
            "reply_notification" -> executeReplyNotification(args["sender"].orEmpty(), args["message"].orEmpty(), locked)
            "open_youtube" -> executeOpenYouTube(args["query"].orEmpty(), locked)
            "open_app" -> executeOpenApp(args["app_name"].orEmpty(), locked)
            "set_alarm" -> executeSetAlarm(
                args["hour"]?.toIntOrNull(),
                args["minute"]?.toIntOrNull(),
                args["label"].orEmpty(),
                locked
            )
            "open_settings" -> executeOpenSettings(args["setting_type"].orEmpty(), locked)
            "get_time_and_status" -> executeGetTimeAndStatus(locked)
            else -> ToolExecutionResult(
                toolName = name,
                badge = ActionBadge(name, "Unknown action", succeeded = false),
                payload = mapOf("status" to "error", "reason" to "Unknown function: $name")
            )
        }
    }

    private fun executeMakeCall(contactName: String, rawNumber: String): ToolExecutionResult {
        val sanitizedNumber = rawNumber.filter { it.isDigit() || it == '+' }.ifBlank {
            if (contactName.isNotBlank()) lookupContactPhone(contactName) else ""
        }

        if (sanitizedNumber.isBlank()) {
            val hasContacts = ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED
            val reason = if (!hasContacts && contactName.isNotBlank()) {
                "CONTACTS_PERMISSION_MISSING: Ask user to allow Contacts permission or provide phone number."
            } else {
                "CONTACT_NOT_FOUND: Could not find phone number for '$contactName'."
            }
            return ToolExecutionResult(
                toolName = "make_call",
                badge = ActionBadge("make_call", "Call ${contactName.ifBlank { "contact" }}", succeeded = false),
                payload = mapOf("status" to "error", "reason" to reason)
            )
        }

        val hasCallPermission = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED
        val action = if (hasCallPermission) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:$sanitizedNumber")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            val mode = if (hasCallPermission) "calling_directly" else "opened_dialer_call_permission_missing"
            ToolExecutionResult(
                toolName = "make_call",
                badge = ActionBadge("make_call", "Calling ${contactName.ifBlank { sanitizedNumber }}"),
                payload = mapOf(
                    "status" to "ok",
                    "mode" to mode,
                    "contact" to contactName.ifBlank { sanitizedNumber },
                    "number" to sanitizedNumber
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to place call", e)
            ToolExecutionResult(
                toolName = "make_call",
                badge = ActionBadge("make_call", "Call failed", succeeded = false),
                payload = mapOf("status" to "error", "reason" to (e.localizedMessage ?: "Cannot start call intent"))
            )
        }
    }

    private fun lookupContactPhone(query: String): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) return ""
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        return try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$query%"),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(1)?.filter { it.isDigit() || it == '+' }.orEmpty()
                } else ""
            } ?: ""
        } catch (e: Exception) {
            Log.e(TAG, "Contact lookup failed", e)
            ""
        }
    }

    private fun executeReadNotifications(appFilter: String): ToolExecutionResult {
        if (!BroNotificationListenerService.isPermissionGranted(context)) {
            return ToolExecutionResult(
                toolName = "read_notifications",
                badge = ActionBadge("read_notifications", "Permission Needed", succeeded = false),
                payload = mapOf(
                    "status" to "permission_missing",
                    "permission" to "NOTIFICATION_LISTENER",
                    "reason" to "Notification access is not enabled. Tell user in their language to enable 'Bro Message Reader' in Setup tab."
                )
            )
        }
        val all = BroStateHub.notifications.value
        val filtered = if (appFilter.isBlank()) all else {
            all.filter {
                it.appName.contains(appFilter, ignoreCase = true) ||
                    it.packageName.contains(appFilter, ignoreCase = true)
            }
        }
        if (filtered.isEmpty()) {
            return ToolExecutionResult(
                toolName = "read_notifications",
                badge = ActionBadge("read_notifications", "No new messages"),
                payload = mapOf("status" to "ok", "count" to "0", "messages" to "No unread messages right now.")
            )
        }
        val summary = filtered.take(5).joinToString(" | ") {
            "${it.appName} - ${it.sender}: ${it.message}"
        }
        return ToolExecutionResult(
            toolName = "read_notifications",
            badge = ActionBadge("read_notifications", "${filtered.size} message(s)"),
            payload = mapOf(
                "status" to "ok",
                "count" to filtered.size.toString(),
                "messages" to summary,
                "hint" to "Ask user if they want to reply."
            )
        )
    }

    private fun executeReplyNotification(sender: String, message: String, locked: Boolean): ToolExecutionResult {
        if (locked) {
            return lockedRefusal("reply_notification", "Reply blocked while locked")
        }
        if (message.isBlank()) {
            return ToolExecutionResult(
                toolName = "reply_notification",
                badge = ActionBadge("reply_notification", "Reply empty", succeeded = false),
                payload = mapOf("status" to "error", "reason" to "Reply message is empty.")
            )
        }
        val target = BroStateHub.notifications.value.firstOrNull {
            sender.isBlank() || it.sender.contains(sender, ignoreCase = true)
        }
        if (target?.replyActionIntent == null || target.remoteInput == null) {
            return ToolExecutionResult(
                toolName = "reply_notification",
                badge = ActionBadge("reply_notification", "No reply slot", succeeded = false),
                payload = mapOf("status" to "error", "reason" to "No active replyable notification found for '$sender'.")
            )
        }
        return try {
            val intent = Intent()
            val bundle = Bundle().apply {
                putCharSequence(target.remoteInput.resultKey, message)
            }
            RemoteInput.addResultsToIntent(arrayOf(target.remoteInput), intent, bundle)
            target.replyActionIntent.send(context, 0, intent)
            ToolExecutionResult(
                toolName = "reply_notification",
                badge = ActionBadge("reply_notification", "Replied to ${target.sender}"),
                payload = mapOf("status" to "ok", "sender" to target.sender, "sent_message" to message)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send notification reply", e)
            ToolExecutionResult(
                toolName = "reply_notification",
                badge = ActionBadge("reply_notification", "Reply failed", succeeded = false),
                payload = mapOf("status" to "error", "reason" to (e.localizedMessage ?: "Failed to send reply"))
            )
        }
    }

    private fun executeOpenYouTube(query: String, locked: Boolean): ToolExecutionResult {
        if (locked) {
            return lockedRefusal("open_youtube", "Locked: YouTube blocked")
        }
        val cleanQuery = query.trim()
        val intent = if (cleanQuery.isNotBlank()) {
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded")).apply {
                setPackage("com.google.android.youtube")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            context.packageManager.getLaunchIntentForPackage("com.google.android.youtube")
                ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
        }

        return try {
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                // Fallback to browser if YouTube app is not installed
                val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
                val url = if (cleanQuery.isNotBlank()) {
                    "https://www.youtube.com/results?search_query=$encoded"
                } else "https://www.youtube.com"
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
            ToolExecutionResult(
                toolName = "open_youtube",
                badge = ActionBadge("open_youtube", if (cleanQuery.isNotBlank()) "YouTube: $cleanQuery" else "Opened YouTube"),
                payload = mapOf("status" to "ok", "query" to cleanQuery.ifBlank { "home" })
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open YouTube", e)
            ToolExecutionResult(
                toolName = "open_youtube",
                badge = ActionBadge("open_youtube", "YouTube failed", succeeded = false),
                payload = mapOf("status" to "error", "reason" to (e.localizedMessage ?: "Cannot launch YouTube"))
            )
        }
    }

    private fun executeOpenApp(appName: String, locked: Boolean): ToolExecutionResult {
        if (locked) {
            return lockedRefusal("open_app", "Locked: App blocked")
        }
        val query = appName.trim().lowercase(Locale.ROOT)
        if (query.isBlank()) {
            return ToolExecutionResult(
                toolName = "open_app",
                badge = ActionBadge("open_app", "No app name", succeeded = false),
                payload = mapOf("status" to "error", "reason" to "App name missing.")
            )
        }

        val hintedPkg = APP_PACKAGE_HINTS.entries.firstOrNull { query.contains(it.key) }?.value
        var targetIntent: Intent? = hintedPkg?.let { context.packageManager.getLaunchIntentForPackage(it) }

        if (targetIntent == null) {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = context.packageManager.queryIntentActivities(launcherIntent, 0)
            val match = apps.firstOrNull {
                val label = it.loadLabel(context.packageManager).toString().lowercase(Locale.ROOT)
                label.contains(query) || it.activityInfo.packageName.lowercase(Locale.ROOT).contains(query)
            }
            targetIntent = match?.let {
                context.packageManager.getLaunchIntentForPackage(it.activityInfo.packageName)
            }
        }

        if (targetIntent == null) {
            return ToolExecutionResult(
                toolName = "open_app",
                badge = ActionBadge("open_app", "$appName not found", succeeded = false),
                payload = mapOf("status" to "error", "reason" to "App '$appName' is not installed on this phone.")
            )
        }

        return try {
            targetIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(targetIntent)
            ToolExecutionResult(
                toolName = "open_app",
                badge = ActionBadge("open_app", "Opened $appName"),
                payload = mapOf("status" to "ok", "app" to appName)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open app $appName", e)
            ToolExecutionResult(
                toolName = "open_app",
                badge = ActionBadge("open_app", "Open failed", succeeded = false),
                payload = mapOf("status" to "error", "reason" to (e.localizedMessage ?: "Failed to open app"))
            )
        }
    }

    private fun executeSetAlarm(hour: Int?, minute: Int?, label: String, locked: Boolean): ToolExecutionResult {
        if (locked) {
            return lockedRefusal("set_alarm", "Locked: Unlock for alarm")
        }
        if (hour == null || hour !in 0..23) {
            return ToolExecutionResult(
                toolName = "set_alarm",
                badge = ActionBadge("set_alarm", "Invalid time", succeeded = false),
                payload = mapOf("status" to "error", "reason" to "Please specify valid hour (0-23) and minute (0-59).")
            )
        }
        val safeMinute = (minute ?: 0).coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, safeMinute)
            if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            val timeStr = String.format(Locale.US, "%02d:%02d", hour, safeMinute)
            ToolExecutionResult(
                toolName = "set_alarm",
                badge = ActionBadge("set_alarm", "Alarm $timeStr"),
                payload = mapOf("status" to "ok", "time" to timeStr, "label" to label)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set alarm", e)
            ToolExecutionResult(
                toolName = "set_alarm",
                badge = ActionBadge("set_alarm", "Alarm failed", succeeded = false),
                payload = mapOf("status" to "error", "reason" to (e.localizedMessage ?: "Cannot set alarm"))
            )
        }
    }

    private fun executeOpenSettings(settingType: String, locked: Boolean): ToolExecutionResult {
        if (locked) {
            return lockedRefusal("open_settings", "Locked: Settings blocked")
        }
        val action = when (settingType.lowercase(Locale.ROOT)) {
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
            "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "notification", "notifications" -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return try {
            context.startActivity(Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
            ToolExecutionResult(
                toolName = "open_settings",
                badge = ActionBadge("open_settings", "Settings: ${settingType.ifBlank { "General" }}"),
                payload = mapOf("status" to "ok", "setting" to settingType.ifBlank { "general" })
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open settings", e)
            ToolExecutionResult(
                toolName = "open_settings",
                badge = ActionBadge("open_settings", "Settings failed", succeeded = false),
                payload = mapOf("status" to "error", "reason" to (e.localizedMessage ?: "Cannot open settings"))
            )
        }
    }

    private fun executeGetTimeAndStatus(locked: Boolean): ToolExecutionResult {
        val now = Date()
        val timeFmt = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(now)
        val dateFmt = SimpleDateFormat("EEEE, d MMM", Locale.getDefault()).format(now)
        val battery = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val pct = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        return ToolExecutionResult(
            toolName = "get_time_and_status",
            badge = ActionBadge("get_time_and_status", timeFmt),
            payload = mapOf(
                "status" to "ok",
                "time" to timeFmt,
                "date" to dateFmt,
                "battery_percent" to if (pct in 0..100) "$pct%" else "unknown",
                "lock_state" to if (locked) "LOCKED" else "UNLOCKED",
                "unread_notifications" to BroStateHub.notifications.value.size.toString()
            )
        )
    }

    private fun lockedRefusal(toolName: String, badgeLabel: String): ToolExecutionResult =
        ToolExecutionResult(
            toolName = toolName,
            badge = ActionBadge(toolName, badgeLabel, blockedByLock = true, succeeded = false),
            payload = mapOf(
                "status" to "blocked_phone_locked",
                "instruction_hi" to "भाई, पहले फ़ोन का लॉक खोल दो, तभी यह काम कर पाऊँगा।",
                "instruction_bho" to "अरे भाई, पहिले फ़ोन के लॉक खोल दा, तबे ई काम कर पाएब।",
                "instruction_en" to "Bro, unlock your phone first so I can open that for you."
            )
        )
}
