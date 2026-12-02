package com.ewbible.app.logcat

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object AppLogger {
    private val lines = CopyOnWriteArrayList<String>()

    // FIX: SimpleDateFormat is not thread-safe - one per thread
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    @Volatile private var appContext: Context? = null

    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    fun log(tag: String, msg: String) {
        val time = try {
            timeFormat.get()?.format(Date()) ?: ""
        } catch (_: Exception) {
            ""
        }
        val line = "$time [$tag] $msg"
        lines.add(line)
        if (lines.size > 500) lines.removeAt(0)

        // 1. Show in Logcat
        try {
            android.util.Log.d("EWBible-$tag", msg)
        } catch (_: Exception) {}

        // 2. Show in CrashReporter Debug Logs (your Debug Logs screen)
        try { CrashReporter.appLog(tag, msg) } catch (_: Exception) {}

        // 3. Save to file so it survives crash / restart
        try {
            val ctx = appContext ?: return
            val file = File(ctx.filesDir, "app_logs.txt")
            file.appendText(line + "\n")
            // Keep file small - keep last 500 lines
            if (file.length() > 200_000) {
                val kept = file.readLines().takeLast(500)
                file.writeText(kept.joinToString("\n"))
            }
        } catch (_: Exception) {}
    }

    fun getAll(): String = lines.joinToString("\n")

    fun getFromFile(context: Context): String {
        return try {
            val f = File(context.filesDir, "app_logs.txt")
            if (f.exists()) f.readText() else "(no saved logs yet)"
        } catch (e: Exception) { "Failed to read logs: ${e.message}" }
    }

    fun clear(context: Context? = null) {
        lines.clear()
        try { context?.let { File(it.filesDir, "app_logs.txt").delete() } } catch (_: Exception) {}
        try { appContext?.let { File(it.filesDir, "app_logs.txt").delete() } } catch (_: Exception) {}
    }

    fun getForUi(): List<String> = lines.toList()
}
