package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.agent.NexusAgentRuntime

/**
 * Receives daily smart routine alarms and triggers them quietly in the background.
 */
class RoutineTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != RoutineTriggerScheduler.ACTION_SCHEDULED_ROUTINE) return
        val routineId = intent.getStringExtra(RoutineTriggerScheduler.EXTRA_ROUTINE_ID)?.trim().orEmpty()
        if (routineId.isEmpty()) return

        val runtime = runCatching { NexusAgentRuntime.getInstance(context.applicationContext) }.getOrNull() ?: return
        val routine = runtime.routines.value.firstOrNull { it.id == routineId } ?: return
        if (!routine.scheduleEnabled) return

        if (RoutineTriggerScheduler.markTriggeredTodayIfNew(context.applicationContext, routine.id)) {
            runtime.runRoutine(routine)
        }
        RoutineTriggerScheduler.scheduleNextRun(
            context = context.applicationContext,
            routine = routine,
            forceNextDay = true
        )
    }
}
