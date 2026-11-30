package com.ewbible.app.data.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.ewbible.app.MainActivity
import com.ewbible.app.data.database.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object DailyVerseNotifier {

    private const val CHANNEL_ID = "daily_verse_channel"
    private const val NOTIFICATION_ID = 1001

    // FIX: Single scope, won't leak, won't cancel on error
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun showDailyVerse(context: Context) {
        // FIX: Use applicationContext to avoid leaking Activity / Receiver
        val appContext = context.applicationContext

        scope.launch {
            try {
                val dao = AppDatabase.getInstance(appContext).bibleDao()
                val verse = dao.getRandomVerse() ?: return@launch

                // Same cleaning as your old dialog: collapse \n to flowing paragraph
                val cleanedText = verse.text
                    .replace("\r\n", " ")
                    .replace("\n", " ")
                    .replace("\r", " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()

                val title = "Daily Verse — ${verse.bookName} ${verse.chapter}:${verse.verse}"

                val intent = Intent(appContext, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
                val pendingIntent = PendingIntent.getActivity(
                    appContext,
                    0,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        "Daily Verse",
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply {
                        description = "Your daily Bible verse"
                    }
                    manager.createNotificationChannel(channel)
                }

                val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
                    // FIX: Use a proper notification icon - launcher_foreground will not show correctly / can crash on some devices
                    // Create this file: res/drawable/ic_notification.xml (white, transparent background)
                    // If you don't have it yet, temporarily use: android.R.drawable.ic_dialog_info
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title)
                    .setContentText(cleanedText)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(cleanedText))
                    .setContentIntent(pendingIntent)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .build()

                manager.notify(NOTIFICATION_ID, notification)

            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}