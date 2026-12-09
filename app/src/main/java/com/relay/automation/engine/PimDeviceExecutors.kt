package com.relay.automation.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.relay.automation.model.ActionBlock
import com.relay.automation.model.TypedValue
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object PimDeviceExecutors {

    fun executeDateMath(block: ActionBlock.DateMath, ctx: ExecutionContext): TypedValue {
        val input = ExpressionResolver.resolve(block.inputExpr, ctx).trim()
        val pattern = block.formatPattern.ifBlank { "yyyy-MM-dd HH:mm" }
        val fmt = SimpleDateFormat(pattern, Locale.getDefault())
        val baseMs = input.toLongOrNull() ?: runCatching {
            if (input.isNotBlank()) fmt.parse(input)?.time else null
        }.getOrNull() ?: System.currentTimeMillis()

        val cal = Calendar.getInstance().apply { timeInMillis = baseMs }
        when (block.operation.uppercase(Locale.US)) {
            "ADD_MINUTES" -> cal.add(Calendar.MINUTE, block.amount)
            "ADD_HOURS" -> cal.add(Calendar.HOUR_OF_DAY, block.amount)
            "ADD_DAYS" -> cal.add(Calendar.DAY_OF_YEAR, block.amount)
            "ISO_8601" -> {
                val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
                return TypedValue.Text(iso.format(cal.time))
            }
            "EPOCH_MS" -> return TypedValue.Number(cal.timeInMillis.toDouble())
            else -> Unit // NOW or FORMAT
        }
        return TypedValue.Text(fmt.format(cal.time))
    }

    fun executeCalendarAction(context: Context, block: ActionBlock.CalendarAction, ctx: ExecutionContext): TypedValue {
        val op = block.operation.uppercase(Locale.US)
        if (op == "CREATE_EVENT") {
            val title = ExpressionResolver.resolve(block.titleExpr, ctx).ifBlank { "Relay Event" }
            val notes = ExpressionResolver.resolve(block.notesExpr, ctx)
            val startMs = System.currentTimeMillis() + block.offsetMinutes * 60_000L
            val endMs = startMs + block.durationMinutes.coerceAtLeast(5) * 60_000L
            val hasWrite = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
            if (hasWrite) {
                val calId = findPrimaryCalendarId(context)
                if (calId != null) {
                    val values = ContentValues().apply {
                        put(CalendarContract.Events.DTSTART, startMs)
                        put(CalendarContract.Events.DTEND, endMs)
                        put(CalendarContract.Events.TITLE, title)
                        put(CalendarContract.Events.DESCRIPTION, notes)
                        put(CalendarContract.Events.CALENDAR_ID, calId)
                        put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().id)
                    }
                    val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                    return TypedValue.Text("Created calendar event: $title (${uri?.lastPathSegment ?: "ok"})")
                }
            }
            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, title)
                putExtra(CalendarContract.Events.DESCRIPTION, notes)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return TypedValue.Text("Opened Calendar to create: $title")
        }

        val hasRead = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        if (!hasRead) throw SecurityException("Grant Calendar permission in App Info to query events")

        val now = System.currentTimeMillis()
        val endWindow = if (op == "FIND_TODAY") {
            Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59)
            }.timeInMillis
        } else {
            now + 7L * 24 * 60 * 60 * 1000
        }
        val projection = arrayOf(
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.EVENT_LOCATION
        )
        val sel = "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ?"
        val args = arrayOf(now.toString(), endWindow.toString())
        val timeFmt = SimpleDateFormat("MMM d HH:mm", Locale.getDefault())
        val arr = buildJsonArray {
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                projection,
                sel,
                args,
                "${CalendarContract.Events.DTSTART} ASC"
            )?.use { c ->
                var count = 0
                while (c.moveToNext() && count < 20) {
                    val t = c.getString(0).orEmpty()
                    val dt = c.getLong(1)
                    val loc = c.getString(2).orEmpty()
                    add(buildJsonObject {
                        put("title", t)
                        put("start", timeFmt.format(Date(dt)))
                        put("location", loc)
                    })
                    count++
                }
            }
        }
        return TypedValue.Json(arr.toString())
    }

    private fun findPrimaryCalendarId(context: Context): Long? {
        val proj = arrayOf(CalendarContract.Calendars._ID)
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj, null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        return null
    }

    fun executeContactsAction(context: Context, block: ActionBlock.ContactsAction, ctx: ExecutionContext): TypedValue {
        val hasRead = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        if (!hasRead) throw SecurityException("Grant Contacts permission in App Info to search contacts")
        val query = ExpressionResolver.resolve(block.queryExpr, ctx).trim()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val sel = if (query.isNotBlank()) {
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
        } else null
        val args = if (query.isNotBlank()) arrayOf("%$query%", "%$query%") else null
        val arr = buildJsonArray {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                sel,
                args,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { c ->
                var count = 0
                while (c.moveToNext() && count < 20) {
                    add(buildJsonObject {
                        put("name", c.getString(0).orEmpty())
                        put("phone", c.getString(1).orEmpty())
                    })
                    count++
                }
            }
        }
        return TypedValue.Json(arr.toString())
    }

    fun executeAlarmTimer(context: Context, block: ActionBlock.AlarmTimerAction, ctx: ExecutionContext): TypedValue {
        val label = ExpressionResolver.resolve(block.labelExpr, ctx).ifBlank { "Relay" }
        val intent = if (block.mode.equals("ALARM", ignoreCase = true)) {
            Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, block.hourOrSeconds.coerceIn(0, 23))
                putExtra(AlarmClock.EXTRA_MINUTES, block.minute.coerceIn(0, 59))
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, block.hourOrSeconds.coerceAtLeast(1))
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(intent)
        return TypedValue.Text("Scheduled ${block.mode}: $label")
    }

    @SuppressLint("MissingPermission")
    fun executeGetLocation(context: Context, block: ActionBlock.GetLocation, ctx: ExecutionContext): TypedValue {
        val hasLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasLoc) throw SecurityException("Grant Location permission to read GPS coordinates")

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val loc: Location = lm.getProviders(true)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?: throw IllegalStateException("No last-known location available")

        var addressLine = ""
        if (block.includeAddress) {
            runCatching {
                @Suppress("DEPRECATION")
                val list = Geocoder(context, Locale.getDefault()).getFromLocation(loc.latitude, loc.longitude, 1)
                addressLine = list?.firstOrNull()?.getAddressLine(0).orEmpty()
            }
        }
        ctx.localVars["lat"] = loc.latitude.toString()
        ctx.localVars["lon"] = loc.longitude.toString()
        ctx.localVars["address"] = addressLine

        val json = buildJsonObject {
            put("lat", loc.latitude)
            put("lon", loc.longitude)
            put("accuracy", loc.accuracy)
            put("address", addressLine)
        }.toString()
        return TypedValue.Json(json)
    }

    fun executeGetDeviceDetails(context: Context, block: ActionBlock.GetDeviceDetails): TypedValue {
        return when (block.metric.uppercase(Locale.US)) {
            "BATTERY" -> {
                val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                TypedValue.Number((bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1).toDouble())
            }
            "WIFI_SSID" -> {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                TypedValue.Text(wm?.connectionInfo?.ssid?.trim('"').orEmpty())
            }
            "MODEL" -> TypedValue.Text("${Build.MANUFACTURER} ${Build.MODEL}")
            "ANDROID_VERSION" -> TypedValue.Text("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            "STORAGE_FREE_MB" -> {
                val stat = StatFs(context.filesDir.absolutePath)
                TypedValue.Number((stat.availableBytes / (1024L * 1024L)).toDouble())
            }
            "SCREEN_BRIGHTNESS" -> {
                val b = runCatching { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrDefault(-1)
                TypedValue.Number(b.toDouble())
            }
            "IP_ADDRESS" -> {
                val ip = runCatching {
                    NetworkInterface.getNetworkInterfaces().toList()
                        .flatMap { it.inetAddresses.toList() }
                        .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
                        ?.hostAddress
                }.getOrNull().orEmpty()
                TypedValue.Text(ip)
            }
            else -> TypedValue.Text("${Build.MANUFACTURER} ${Build.MODEL}")
        }
    }
}
