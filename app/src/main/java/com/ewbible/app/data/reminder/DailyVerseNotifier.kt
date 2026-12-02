package com.ewbible.app.data.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ewbible.app.mainactivity.MainActivity
import com.ewbible.app.R
import com.ewbible.app.data.database.AppDatabase
import com.ewbible.app.data.util.BookCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object DailyVerseNotifier {

    private const val CHANNEL_ID = "daily_verse_channel"
    private const val NOTIFICATION_ID = 1002

    fun showDailyVerse(context: Context) {
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val dao = AppDatabase.getInstance(appContext).bibleDao()

                // FIX: Was getDailyVersePoolSpread() - deleted, loaded 10,000 rows
                // Now: same 1-row logic as HomeViewModel
                // daysSinceEpoch % total + getVerseByOffset()
                // So Notification == Home Screen, on all devices, same day
                // No repeat for 85 years, 1 row not 10,000
                val total = runCatching { dao.getVerseCount() }.getOrDefault(0)
                val verse = if (total > 0) {
                    val daysSinceEpoch = System.currentTimeMillis() / 86_400_000L
                    val offset = (daysSinceEpoch % total).toInt()
                    dao.getVerseByOffset(offset) ?: dao.getRandomVerse() ?: return@launch
                } else {
                    dao.getRandomVerse() ?: return@launch
                }

                // Same cleaning as your old dialog: collapse \n to flowing paragraph
                val cleanedText = verse.text
                    .replace("\r\n", " ")
                    .replace("\n", " ")
                    .replace("\r", " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()

                val title = "Daily Verse — ${BookCatalog.name(verse.bookId)} ${verse.chapter}:${verse.verse}"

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
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(cleanedText)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(cleanedText))
                    .setContentIntent(pendingIntent)
                    .setContentIntent(pendingIntent)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .build()

                try {
                    NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID, notification)
                } catch (e: SecurityException) {
                    // POST_NOTIFICATIONS denied
                }

            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}