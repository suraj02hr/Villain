package com.example.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.routines.NexusRoutine
import java.util.Calendar

/**
 * Schedules and deduplicates daily smart routine triggers using battery-friendly AlarmManager
 * calls (no SCHEDULE_EXACT_ALARM permission required).
 */
object RoutineTriggerScheduler {
    const val ACTION_SCHEDULED_ROUTINE = "com.example.nexus.ACTION_SCHEDULED_ROUTINE"
    const val EXTRA_ROUTINE_ID = "extra_routine_id"

    private const val PREFS_NAME = "nexus_routine_triggers"
    private const val KEY_DAY_PREFIX = "last_day_"
    private const val KEY_IDS_SET = "scheduled_routine_ids"

    fun syncSchedules(context: Context, routines: List<NexusRoutine>) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val previousIds = prefs.getStringSet(KEY_IDS_SET, emptySet()).orEmpty()
        val activeScheduled = routines.filter {
            it.scheduleEnabled && it.scheduleHour != null && it.scheduleMinute != null
        }
        val activeIds = activeScheduled.map { it.id }.toSet()

        (previousIds - activeIds).forEach { removedId ->
            cancelAlarm(context, am, removedId)
        }

        activeScheduled.forEach { routine ->
            scheduleNextRun(context, am, routine)
        }

        prefs.edit().putStringSet(KEY_IDS_SET, activeIds).apply()
    }

    fun scheduleNextRun(
        context: Context,
        alarmManager: AlarmManager? = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager,
        routine: NexusRoutine,
        forceNextDay: Boolean = false
    ) {
        val am = alarmManager ?: return
        val hour = routine.scheduleHour ?: return
        val minute = routine.scheduleMinute ?: return
        if (!routine.scheduleEnabled) {
            cancelAlarm(context, am, routine.id)
            return
        }

        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (forceNextDay || !after(now)) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        val pi = buildPendingIntent(context, routine.id)
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target.timeInMillis, pi)
        }
    }

    fun markTriggeredTodayIfNew(context: Context, routineId: String, nowDayKey: Int = currentDayKey()): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = "$KEY_DAY_PREFIX$routineId"
        if (prefs.getInt(key, -1) == nowDayKey) {
            return false
        }
        prefs.edit().putInt(key, nowDayKey).apply()
        return true
    }

    fun currentDayKey(): Int {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
    }

    private fun cancelAlarm(context: Context, am: AlarmManager, routineId: String) {
        runCatching {
            am.cancel(buildPendingIntent(context, routineId))
        }
    }

    private fun buildPendingIntent(context: Context, routineId: String): PendingIntent {
        val intent = Intent(context, RoutineTriggerReceiver::class.java).apply {
            action = ACTION_SCHEDULED_ROUTINE
            putExtra(EXTRA_ROUTINE_ID, routineId)
        }
        val requestCode = (routineId.hashCode() and 0x7FFF) + 9100
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
