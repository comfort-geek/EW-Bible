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
import com.ewbible.app.mainactivity.MainActivity
import com.ewbible.app.R
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.database.AppDatabase
import com.ewbible.app.data.util.BookCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object DailyVerseNotifier {

    private const val CHANNEL_ID = "daily_verse"
    private const val NOTIFICATION_ID = 1002 // 1002 = Daily Verse, 1001 = Reminder, don't clash
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // 1. Called from MainActivity.onCreate() - fires on app open
    fun showVerseOnAppOpen(context: Context, dao: BibleDao) {
        if (!canNotify(context)) return
        scope.launch {
            try {
                val verse = dao.getRandomVerse() ?: return@launch
                showVerse(context.applicationContext, verse.bookId, verse.chapter, verse.verse, verse.text)
            } catch (e: Exception) { e.printStackTrace() }
        }
    }

    // 2. Called from BibleReminderReceiver - fires at reminder time
    // No dao passed, so we open DB ourselves
    fun showDailyVerse(context: Context) {
        if (!canNotify(context)) return
        val appCtx = context.applicationContext
        scope.launch {
            try {
                val dao = AppDatabase.getInstance(appCtx).bibleDao()
                val verse = dao.getRandomVerse() ?: return@launch
                showVerse(appCtx, verse.bookId, verse.chapter, verse.verse, verse.text)
            } catch (e: Exception) { e.printStackTrace() }
        }
    }

    private fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) return false
        }
        return true
    }

    private suspend fun showVerse(context: Context, bookId: Int, chapter: Int, verseNum: Int, text: String) {
        val bookName = runCatching { BookCatalog.name(bookId) }.getOrNull() ?: "Bible"
        val title = "Daily Verse • $bookName $chapter:$verseNum"
        withContext(Dispatchers.Main) {
            createChannel(context)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                putExtra("open_book_id", bookId)
                putExtra("open_chapter", chapter)
            }
            val pendingIntent = PendingIntent.getActivity(
                context, NOTIFICATION_ID, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            } catch (e: SecurityException) { }
        }
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Daily Verse", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Shows a verse every time you open the app" }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }
}