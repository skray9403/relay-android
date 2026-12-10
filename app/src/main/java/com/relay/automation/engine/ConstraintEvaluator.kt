package com.relay.automation.engine

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.relay.automation.model.ConstraintMode
import com.relay.automation.model.ConstraintSpec
import java.util.Calendar

object ConstraintEvaluator {
    fun evaluateAll(
        constraints: List<ConstraintSpec>,
        mode: ConstraintMode,
        ctx: ExecutionContext
    ): Boolean {
        if (constraints.isEmpty()) return true
        return when (mode) {
            ConstraintMode.ALL -> constraints.all { evaluate(it, ctx) }
            ConstraintMode.ANY -> constraints.any { evaluate(it, ctx) }
        }
    }

    private fun evaluate(spec: ConstraintSpec, ctx: ExecutionContext): Boolean {
        val app = ctx.appContext
        return when (spec) {
            is ConstraintSpec.TimeWindow -> {
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                if (spec.startHour <= spec.endHour) {
                    hour in spec.startHour..spec.endHour
                } else {
                    hour >= spec.startHour || hour <= spec.endHour
                }
            }
            is ConstraintSpec.BatteryRange -> {
                val bm = app.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
                pct in spec.minPercent..spec.maxPercent
            }
            is ConstraintSpec.ChargingRequired -> {
                val bm = app.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val charging = bm?.isCharging ?: false
                charging == spec.mustBeCharging
            }
            is ConstraintSpec.WifiConnected -> {
                val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
                val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                wifi == spec.mustBeConnected
            }
            is ConstraintSpec.ScreenState -> {
                val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
                val isOn = pm?.isInteractive == true
                isOn == spec.screenOn
            }
            is ConstraintSpec.VariableCheck -> {
                val left = ExpressionResolver.resolve(spec.leftExpr, ctx)
                val right = ExpressionResolver.resolve(spec.rightExpr, ctx)
                ExpressionResolver.compare(left, spec.operator, right)
            }
            is ConstraintSpec.PowerSavingRequired -> {
                val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
                val active = pm?.isPowerSaveMode == true
                active == spec.mustBeActive
            }
            is ConstraintSpec.CalendarEventActive -> {
                isCalendarEventActive(app, spec)
            }
        }
    }

    private fun isCalendarEventActive(context: Context, spec: ConstraintSpec.CalendarEventActive): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        val now = System.currentTimeMillis()
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, now)
        ContentUris.appendId(builder, now + 60_000L)
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END
        )
        return runCatching {
            context.contentResolver.query(builder.build(), projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val title = cursor.getString(0).orEmpty()
                    val allDay = cursor.getInt(1) == 1
                    val status = cursor.getInt(2)
                    val begin = cursor.getLong(3)
                    val end = cursor.getLong(4)
                    if (now < begin || now > end) continue
                    if (allDay && !spec.includeAllDay) continue
                    if (status == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED && !spec.includeDeclined) continue
                    if (spec.titleContains.isNotBlank() && !title.contains(spec.titleContains, ignoreCase = true)) continue
                    return@use true
                }
                false
            } ?: false
        }.getOrDefault(false)
    }
}
