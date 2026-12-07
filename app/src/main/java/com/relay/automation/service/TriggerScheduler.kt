package com.relay.automation.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.Workflow
import java.util.Calendar

object TriggerScheduler {
    fun syncAll(context: Context, workflows: List<Workflow>) {
        workflows.forEach { wf ->
            wf.triggers.forEach { trig ->
                when (trig) {
                    is TriggerSpec.TimeSchedule -> {
                        if (wf.enabled) scheduleAlarm(context, wf.id, trig)
                        else cancelAlarm(context, wf.id, trig.id)
                    }
                    is TriggerSpec.Geofence -> {
                        if (wf.enabled) registerGeofence(context, wf.id, trig)
                        else unregisterGeofence(context, wf.id, trig.id)
                    }
                    else -> Unit
                }
            }
        }
    }

    fun cancelWorkflow(context: Context, wf: Workflow) {
        wf.triggers.forEach { trig ->
            when (trig) {
                is TriggerSpec.TimeSchedule -> cancelAlarm(context, wf.id, trig.id)
                is TriggerSpec.Geofence -> unregisterGeofence(context, wf.id, trig.id)
                else -> Unit
            }
        }
    }

    fun scheduleAlarm(context: Context, workflowId: String, trig: TriggerSpec.TimeSchedule) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = alarmPendingIntent(context, workflowId, trig.id)
        val triggerAt = computeNextTriggerMillis(trig.hour, trig.minute, trig.daysOfWeek)
        runCatching {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        }
    }

    fun cancelAlarm(context: Context, workflowId: String, triggerId: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(alarmPendingIntent(context, workflowId, triggerId))
    }

    private fun alarmPendingIntent(context: Context, workflowId: String, triggerId: String): PendingIntent {
        val intent = Intent(context, ScheduleReceiver::class.java).apply {
            action = "com.relay.automation.ALARM_${workflowId}_$triggerId"
            putExtra("workflow_id", workflowId)
            putExtra("trigger_id", triggerId)
        }
        return PendingIntent.getBroadcast(
            context,
            ("time_${workflowId}_$triggerId").hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun computeNextTriggerMillis(hour: Int, minute: Int, daysOfWeek: List<Int>): Long {
        val now = Calendar.getInstance()
        val candidate = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (candidate.timeInMillis <= now.timeInMillis + 1000L) {
            candidate.add(Calendar.DAY_OF_YEAR, 1)
        }
        if (daysOfWeek.isNotEmpty()) {
            repeat(7) {
                // Calendar.DAY_OF_WEEK: Sun=1..Sat=7 -> ISO Mon=1..Sun=7
                val calDow = candidate.get(Calendar.DAY_OF_WEEK)
                val isoDow = if (calDow == Calendar.SUNDAY) 7 else calDow - 1
                if (isoDow in daysOfWeek) return candidate.timeInMillis
                candidate.add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return candidate.timeInMillis
    }

    @SuppressLint("MissingPermission")
    fun registerGeofence(context: Context, workflowId: String, trig: TriggerSpec.Geofence) {
        val hasFine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine) return
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val pi = geofencePendingIntent(context, workflowId, trig.id)
        runCatching {
            lm.addProximityAlert(
                trig.latitude,
                trig.longitude,
                trig.radiusMeters.coerceIn(50f, 5000f),
                -1L,
                pi
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun unregisterGeofence(context: Context, workflowId: String, triggerId: String) {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        runCatching {
            lm.removeProximityAlert(geofencePendingIntent(context, workflowId, triggerId))
        }
    }

    private fun geofencePendingIntent(context: Context, workflowId: String, triggerId: String): PendingIntent {
        val intent = Intent(context, GeofenceReceiver::class.java).apply {
            action = "com.relay.automation.GEO_${workflowId}_$triggerId"
            putExtra("workflow_id", workflowId)
            putExtra("trigger_id", triggerId)
        }
        return PendingIntent.getBroadcast(
            context,
            ("geo_${workflowId}_$triggerId").hashCode(),
            intent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
