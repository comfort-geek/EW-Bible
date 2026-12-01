package com.ewbible.app.data.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Calendar

object ReminderManager {
    private const val PREFS = "ew_reminder"
    private const val KEY_HOUR = "hour"
    private const val KEY_MINUTE = "minute"
    private const val KEY_ENABLED = "enabled"

    // --- Cached state: Compose reads THIS, never disk ---
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _reminder = MutableStateFlow<Pair<Int, Int>?>(null)
    val reminderFlow: StateFlow<Pair<Int, Int>?> = _reminder.asStateFlow()

    val reminderTextFlow = reminderFlow.map { r ->
        if (r == null) "Set Reminder" else format(r.first, r.second)
    }

    @Volatile
    private var cacheLoaded = false

    /**
     * Call once from MainActivity / Application on a background thread.
     * Safe to call multiple times. Does the one disk read.
     */
    fun preload(context: Context) {
        if (cacheLoaded) return
        cacheLoaded = true
        val appCtx = context.applicationContext
        scope.launch {
            _reminder.value = readFromDisk(appCtx)
        }
    }

    private fun readFromDisk(context: Context): Pair<Int, Int>? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ENABLED, false)) return null
        val h = prefs.getInt(KEY_HOUR, -1)
        val m = prefs.getInt(KEY_MINUTE, -1)
        if (h < 0 || m < 0) return null
        return h to m
    }

    // --- Keep old API for callers that are ALREADY off main thread ---
    // DO NOT call this from Compose. Use reminderFlow.collectAsState() instead.
    fun getReminder(context: Context): Pair<Int, Int>? {
        // If cache is ready, return it with no disk read
        if (cacheLoaded) return _reminder.value
        // Fallback: only for background callers (Receiver, Worker, etc.)
        return readFromDisk(context)
    }

    fun getReminderText(context: Context): String {
        val r = getReminder(context) ?: return "Set Reminder"
        return format(r.first, r.second)
    }

    private fun format(hour24: Int, minute: Int): String {
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        val amPm = if (hour24 < 12) "AM" else "PM"
        return String.format("%02d:%02d %s", hour12, minute, amPm)
    }

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return alarm.canScheduleExactAlarms()
    }

    fun requestExactAlarmPermission(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (!canScheduleExactAlarms(context)) {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:${context.packageName}")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                try { context.startActivity(intent) } catch (e: Exception) { }
            }
        }
    }

    fun setReminder(context: Context, hour: Int, minute: Int) {
        val appCtx = context.applicationContext
        // Update cache FIRST so UI updates instantly, no re-read needed
        _reminder.value = hour to minute
        cacheLoaded = true
        scope.launch {
            appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_HOUR, hour)
                .putInt(KEY_MINUTE, minute)
                .putBoolean(KEY_ENABLED, true)
                .apply()
            schedule(appCtx, hour, minute)
        }
    }

    fun cancelReminder(context: Context) {
        val appCtx = context.applicationContext
        _reminder.value = null
        cacheLoaded = true
        scope.launch {
            appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_ENABLED, false)
                .apply()
            val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            try { alarmManager.cancel(pendingIntent(appCtx)) } catch (e: Exception) { }
        }
    }

    fun schedule(context: Context, hour: Int, minute: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        // No setAlarmClock() - no persistent alarm bar, only notification at fire time.
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    calendar.timeInMillis,
                    pendingIntent(context)
                )
            } else {
                @Suppress("DEPRECATION")
                alarmManager.setExact(
                    AlarmManager.RTC_WAKEUP,
                    calendar.timeInMillis,
                    pendingIntent(context)
                )
            }
        } catch (e: SecurityException) {
            try {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, calendar.timeInMillis, pendingIntent(context)
                )
            } catch (e2: Exception) { }
        } catch (e: Exception) { }
    }

    fun rescheduleIfEnabled(context: Context) {
        // Use cache if loaded, otherwise disk (this is called from Receiver = background)
        val r = getReminder(context) ?: return
        try { schedule(context, r.first, r.second) } catch (e: Exception) { }
    }

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, BibleReminderReceiver::class.java).apply {
            action = "com.ewbible.app.ACTION_BIBLE_REMINDER"
        }
        return PendingIntent.getBroadcast(
            context, 1001, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}