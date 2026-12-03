package com.ewbible.app.data.daily

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ewbible.app.R
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.util.BookCatalog
import com.ewbible.app.mainactivity.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object DailyVerseNotifier {

    private const val CHANNEL_ID = "daily_verse"
    private const val NOTIFICATION_ID = 1001

    // FIX: One scope, never leaks. Before: CoroutineScope(Dispatchers.IO) created every open
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Call this once per app open from MainActivity, AFTER dao is ready
    fun showVerseOnAppOpen(context: Context, dao: BibleDao) {
        val appContext = context.applicationContext

        // Android 13+ needs permission - if not granted, skip silently
        // MainActivity will call this again after user grants it
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return
            }
        }

        scope.launch {
            try {
                val verse = dao.getRandomVerse() ?: return@launch
                val bookName = runCatching { BookCatalog.name(verse.bookId) }.getOrNull() ?: "Bible"
                val title = "Daily Verse \u2022 $bookName ${verse.chapter}:${verse.verse}"
                val text = verse.text

                withContext(Dispatchers.Main) {
                    showNotification(appContext, title, text, verse.bookId, verse.chapter)
                }
            } catch (e: Exception) {
                // Never crash app open because notification failed
                e.printStackTrace()
            }
        }
    }

    private fun showNotification(
        context: Context,
        title: String,
        text: String,
        bookId: Int,
        chapter: Int
    ) {
        createChannel(context)

        // Tap notification -> opens app
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("open_book_id", bookId)
            putExtra("open_chapter", chapter)
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            // FIX: drawable icon, not mipmap - mipmap can crash setSmallIcon on some devices
            // If you don't have ic_notification yet, create one: res/drawable/ic_notification.xml (a bell / book)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // Permission revoked - ignore
        }
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Daily Verse",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Shows a verse every time you open the app"
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }
}
