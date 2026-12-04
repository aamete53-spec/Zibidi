package com.jarvis.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PhoneToolExecutor(private val context: Context) {

    fun execute(functionName: String, args: JSONObject): JSONObject {
        return when (functionName) {
            "get_device_status" -> getDeviceStatus()
            "get_contacts" -> searchContacts(args.optString("query", ""))
            "make_call" -> makeCall(args.optString("phone_number", ""))
            "get_upcoming_events" -> getUpcomingEvents()
            "get_notifications" -> getNotifications()
            "open_app" -> openApp(args.optString("app_name", ""))
            "set_volume" -> setVolume(args.optInt("percent", 50))
            "toggle_flashlight" -> toggleFlashlight(args.optBoolean("enabled", true))
            else -> JSONObject().put("error", "Bilinmeyen fonksiyon: $functionName")
        }
    }

    private fun getDeviceStatus(): JSONObject {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val network = when {
            caps == null -> "Bağlantı yok"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi bağlı"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobil veri bağlı"
            else -> "Diğer ağ"
        }

        val now = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("tr")).format(Date())
        return JSONObject()
            .put("battery_percent", pct)
            .put("is_charging", isCharging)
            .put("network", network)
            .put("current_time", now)
    }

    private fun searchContacts(query: String): JSONObject {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return JSONObject().put("error", "Kişiler izni verilmemiş.")
        }
        val results = JSONArray()
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val cursor = context.contentResolver.query(uri, projection, selection, arrayOf("%$query%"), null)
        cursor?.use {
            while (it.moveToNext() && results.length() < 8) {
                results.put(
                    JSONObject()
                        .put("name", it.getString(0))
                        .put("number", it.getString(1))
                )
            }
        }
        return JSONObject().put("contacts", results)
    }

    private fun makeCall(phoneNumber: String): JSONObject {
        if (phoneNumber.isBlank()) return JSONObject().put("error", "Telefon numarası boş.")
        val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val intent = Intent(if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL).apply {
            data = Uri.parse("tel:$phoneNumber")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return JSONObject().put("status", if (hasCallPerm) "Arama başlatıldı" else "Arama ekranı açıldı")
    }

    private fun getUpcomingEvents(): JSONObject {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return JSONObject().put("error", "Takvim izni verilmemiş.")
        }
        val now = System.currentTimeMillis()
        val end = now + 7L * 24 * 60 * 60 * 1000
        val events = JSONArray()
        val projection = arrayOf(
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART
        )
        val selection = "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ?"
        val cursor = context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            projection,
            selection,
            arrayOf(now.toString(), end.toString()),
            "${CalendarContract.Events.DTSTART} ASC"
        )
        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale("tr"))
        cursor?.use {
            while (it.moveToNext() && events.length() < 10) {
                val title = it.getString(0) ?: "Başlıksız"
                val time = fmt.format(Date(it.getLong(1)))
                events.put(JSONObject().put("title", title).put("time", time))
            }
        }
        return JSONObject().put("events", events)
    }

    private fun getNotifications(): JSONObject {
        val svc = JarvisNotificationService.instance
            ?: return JSONObject().put("error", "Bildirim erişimi açık değil.")
        val arr = JSONArray()
        svc.getRecentNotificationsSummary().forEach { arr.put(it) }
        return JSONObject().put("notifications", arr)
    }

    private fun openApp(appName: String): JSONObject {
        val pm = context.packageManager
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        val target = apps.firstOrNull {
            pm.getApplicationLabel(it).toString().contains(appName, ignoreCase = true)
        } ?: return JSONObject().put("error", "$appName uygulaması bulunamadı.")

        val launch = pm.getLaunchIntentForPackage(target.packageName)
            ?: return JSONObject().put("error", "Uygulama başlatılamıyor.")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return JSONObject().put("status", "${pm.getApplicationLabel(target)} açıldı.")
    }

    private fun setVolume(percent: Int): JSONObject {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = ((percent.coerceIn(0, 100) / 100.0) * max).toInt()
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        return JSONObject().put("status", "Medya sesi %$percent olarak ayarlandı.")
    }

    private fun toggleFlashlight(enabled: Boolean): JSONObject {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull()
                ?: return JSONObject().put("error", "Kamera bulunamadı.")
            cm.setTorchMode(cameraId, enabled)
            JSONObject().put("status", if (enabled) "Fener açıldı" else "Fener kapatıldı")
        } catch (e: Exception) {
            JSONObject().put("error", e.message ?: "Fener hatası")
        }
    }
}
