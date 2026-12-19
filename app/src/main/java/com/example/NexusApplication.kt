package com.example

import android.app.Application
import android.content.Context
import android.util.Log

data class LocalCrashSnapshot(
    val exceptionType: String,
    val topFrame: String,
    val timestampMillis: Long
)

/**
 * Application entry point installing a strictly local, privacy-safe crash guard.
 * Records only exception class name, top stack frame, and timestamp (never user text,
 * messages, or credentials) so Nexus can surface a clean recovery banner on next launch.
 */
class NexusApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                recordLocalCrash(this, throwable)
            }
            Log.e(CRASH_TAG, "Captured uncaught error on ${thread.name}: ${throwable.javaClass.simpleName}")
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        private const val CRASH_TAG = "NexusCrashGuard"
        private const val PREFS_NAME = "nexus_crash_guard"
        private const val KEY_TYPE = "last_crash_type"
        private const val KEY_FRAME = "last_crash_frame"
        private const val KEY_TIME = "last_crash_time"

        fun recordLocalCrash(context: Context, throwable: Throwable) {
            val frame = throwable.stackTrace.firstOrNull()?.let {
                "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}"
            }.orEmpty().ifBlank { "unknown" }
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_TYPE, throwable.javaClass.simpleName.ifBlank { "Exception" })
                .putString(KEY_FRAME, frame.take(120))
                .putLong(KEY_TIME, System.currentTimeMillis())
                .commit()
        }

        fun readLastCrash(context: Context): LocalCrashSnapshot? {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val time = prefs.getLong(KEY_TIME, 0L)
            if (time <= 0L) return null
            val type = prefs.getString(KEY_TYPE, null)?.takeIf { it.isNotBlank() } ?: return null
            val frame = prefs.getString(KEY_FRAME, "unknown").orEmpty().ifBlank { "unknown" }
            return LocalCrashSnapshot(
                exceptionType = type,
                topFrame = frame,
                timestampMillis = time
            )
        }

        fun clearLastCrash(context: Context) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        }
    }
}
