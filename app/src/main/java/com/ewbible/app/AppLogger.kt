package com.ewbible.app

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object AppLogger {
    private val lines = CopyOnWriteArrayList<String>()
    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun log(tag: String, msg: String) {
        val line = "${time.format(Date())} [$tag] $msg"
        lines.add(line)
        if (lines.size > 500) lines.removeAt(0)
        Log.d("EWBible-$tag", msg)
    }

    fun getAll(): String = lines.joinToString("\n")
    fun clear() = lines.clear()

    // Called by your Debug Logs screen - use this instead of reading logcat
    fun getForUi(): List<String> = lines.toList()
}
