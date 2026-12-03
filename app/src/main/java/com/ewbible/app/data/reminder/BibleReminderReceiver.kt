package com.ewbible.app.data.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ewbible.app.R
import com.ewbible.app.data.daily.DailyVerseNotifier
import com.ewbible.app.mainactivity.MainActivity

class BibleReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val appContext = context.applicationContext
        val saved = ReminderManager.getReminder(appContext)

        // 1. ALWAYS reschedule first, even for BOOT
        if (saved != null) {
            try {
                ReminderManager.schedule(appContext, saved.first, saved.second)
            } catch (e: Exception) { }
        }

        // 2. Boot = only reschedule, don't show notification now
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) return
        if (saved == null) return

        // 3. Show Daily Verse notification too
        // Uses ID 1002 inside DailyVerseNotifier so it does NOT overwrite the reminder below (1001)
        // This is what makes your reminder time ALSO show a verse
        try {
            DailyVerseNotifier.showDailyVerse(appContext)
        } catch (e: Exception) { }

        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // FIX: New channel ID.
        // Android will NOT downgrade an old channel from HIGH to DEFAULT
        // if you reuse the same ID. Old "bible_reminder" was HIGH.
        // Delete it once, use new ID so DEFAULT actually applies.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try { manager.deleteNotificationChannel("bible_reminder") } catch (e: Exception) { }
        }
        val channelId = "bible_reminder_v2"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Bible Reminder",
                // FIX: DEFAULT, NOT HIGH.
                // HIGH = horizontal heads-up bar at top of screen.
                // DEFAULT = only in shade / lock screen, like your screenshot.
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Daily Bible reading reminder"
                enableVibration(true)
                setShowBadge(true)
            }
            manager.createNotificationChannel(channel)
        }

        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pending = PendingIntent.getActivity(
            appContext, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("📖 Time to read the Bible")
            .setContentText("Your daily Bible reading time is now. Open EW Bible.")
            // FIX: DEFAULT, NOT HIGH. HIGH = horizontal bar.
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setOngoing(false) // FIX: no persistent / vertical bar, swipeable
            .setShowWhen(true)
            .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
            .setVibrate(longArrayOf(0, 500, 200, 500))
            .setContentIntent(pending)
            // FIX: REMOVED setFullScreenIntent(pending, true)
            // That was forcing the horizontal full-screen / heads-up bar.
            // Without it, it still shows on lock screen as a normal notification.
            .build()

        try {
            NotificationManagerCompat.from(appContext).notify(1001, notification)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS denied - user turned it off in settings
        } catch (e: Exception) { }
    }
}