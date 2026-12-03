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
import com.ewbible.app.MainActivity
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.util.BookCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

object DailyVerseNotifier {

    private const val CHANNEL_ID = "daily_verse"
    private const val NOTIFICATION_ID = 1001

    // FIX 1: One app-wide scope, never leaks, one failure doesn't kill it
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    // Call this once per app open from MainActivity.onCreate()
    fun showVerseOnAppOpen(context: Context, dao: BibleDao) {
        if (!hasPermission(context)) return

        // FIX: Use applicationContext - don't hold Activity
        val appContext = context.applicationContext

        scope.launch {
            try {
                // FIX 2: count + offset is instant, no ORDER BY RANDOM() full scan
                val count = dao.getVerseCount()
                if (count <= 0) return@launch
                val offset = Random.nextInt(count)
                val verse = dao.getVerseByOffset(offset) ?: dao.getRandomVerse() ?: return@launch

                val bookName = runCatching { BookCatalog.name(verse.bookId) }.getOrNull() ?: "Bible"
                val title = "Daily Verse • $bookName ${verse.chapter}:${verse.verse}"
                val text = verse.text

                withContext(Dispatchers.Main) {
                    showNotification(appContext, title, text, verse.bookId, verse.chapter)
                }
            } catch (e: Exception) {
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
            // FIX 3: Use a drawable small icon, not mipmap launcher
            // Add res/drawable/ic_verse.xml (white bell / book) and use R.drawable.ic_verse
            .setSmallIcon(android.R.drawable.ic_dialog_info)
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
                // FIX: DEFAULT not HIGH - HIGH pops a heads-up every time you open app
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Shows a verse every time you open the app"
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }
}
