package com.example.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import com.example.R
import com.example.agent.NexusAgentRuntime
import com.example.routines.NexusRoutine

/**
 * Compact 4x1 home screen widget providing:
 * - Instant 1-tap background mic activation (never opens MainActivity).
 * - Top 3 routines (prioritizing custom user routines, then built-in presets).
 */
class NexusAppWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val topRoutines = resolveTopThreeRoutines(context)
        appWidgetIds.forEach { widgetId ->
            val views = buildViews(context, widgetId, topRoutines)
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_WIDGET_MIC -> {
                val svcIntent = Intent(context, NexusAssistantService::class.java).apply {
                    action = NexusAssistantService.ACTION_LISTEN_BACKGROUND
                }
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(svcIntent)
                    } else {
                        context.startService(svcIntent)
                    }
                }
                return
            }

            ACTION_WIDGET_ROUTINE -> {
                val routineId = intent.getStringExtra(EXTRA_ROUTINE_ID)
                if (!routineId.isNullOrBlank()) {
                    val runtime = NexusAgentRuntime.getInstance(context.applicationContext)
                    runtime.routines.value.firstOrNull { it.id == routineId }?.let { routine ->
                        runtime.runRoutine(routine)
                    }
                }
                return
            }
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val ACTION_WIDGET_MIC = "com.example.action.WIDGET_MIC"
        const val ACTION_WIDGET_ROUTINE = "com.example.action.WIDGET_ROUTINE"
        const val EXTRA_ROUTINE_ID = "extra_routine_id"

        fun resolveTopThreeRoutines(context: Context): List<NexusRoutine> {
            val all = runCatching {
                NexusAgentRuntime.getInstance(context.applicationContext).routines.value
            }.getOrDefault(NexusRoutine.builtInPresets())
            return prioritizeRoutines(all, limit = 3)
        }

        /**
         * Shows user-authored custom routines first, filling remaining slots with built-in presets.
         */
        fun prioritizeRoutines(all: List<NexusRoutine>, limit: Int = 3): List<NexusRoutine> {
            val custom = all.filterNot { it.isBuiltIn }
            val builtIn = all.filter { it.isBuiltIn }
            return (custom + builtIn).take(limit)
        }

        fun refreshAllWidgets(context: Context) {
            runCatching {
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(ComponentName(context, NexusAppWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val top = resolveTopThreeRoutines(context)
                ids.forEach { id ->
                    mgr.updateAppWidget(id, buildViews(context, id, top))
                }
            }
        }

        private fun buildViews(
            context: Context,
            widgetId: Int,
            topRoutines: List<NexusRoutine>
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_nexus_compact)

            val micIntent = Intent(context, NexusAppWidgetProvider::class.java).apply {
                action = ACTION_WIDGET_MIC
            }
            val micPi = PendingIntent.getBroadcast(
                context,
                widgetId * 10 + 1,
                micIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_mic_btn, micPi)

            val buttonIds = listOf(R.id.widget_routine_1, R.id.widget_routine_2, R.id.widget_routine_3)
            buttonIds.forEachIndexed { idx, viewId ->
                val routine = topRoutines.getOrNull(idx)
                if (routine != null) {
                    val shortLabel = routine.name
                        .replace(" Mode", "", ignoreCase = true)
                        .trim()
                        .ifEmpty { routine.name }
                    views.setTextViewText(viewId, shortLabel)
                    views.setContentDescription(viewId, "Run ${routine.name}")
                    val rIntent = Intent(context, NexusAppWidgetProvider::class.java).apply {
                        action = ACTION_WIDGET_ROUTINE
                        putExtra(EXTRA_ROUTINE_ID, routine.id)
                    }
                    val rPi = PendingIntent.getBroadcast(
                        context,
                        widgetId * 10 + idx + 2,
                        rIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(viewId, rPi)
                } else {
                    views.setTextViewText(viewId, "—")
                }
            }
            return views
        }
    }
}
