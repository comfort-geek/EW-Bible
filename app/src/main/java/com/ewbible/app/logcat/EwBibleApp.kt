package com.ewbible.app.logcat

import android.app.Application
import android.os.Looper
import android.util.Log

class EwBibleApp : Application() {

    override fun onCreate() {
        super.onCreate()

        // 1. Init loggers first - before anything else can crash
        try {
            AppLogger.init(this)
            AppLogger.log("APP", "App.onCreate - starting")
        } catch (_: Exception) {}

        // 2. Init crash reporter - crash handler, ANR watchdog, logcat, breadcrumbs
        // This also registers CrashActivityTracker internally, do NOT register it again
        try {
            CrashReporter.init(this)
            CrashReporter.breadcrumb(this, "EwBibleApp.onCreate - CrashReporter started")
        } catch (e: Throwable) {
            // If CrashReporter itself fails, we still want to know
            try { Log.e("EwBibleApp", "CrashReporter.init failed", e) } catch (_: Exception) {}
        }

        // 3. Generic safety net - any uncaught error on ANY thread that slips past CrashReporter
        try {
            val oldHandler = Thread.getDefaultUncaughtExceptionHandler()
            // Don't replace CrashReporter's handler, just make sure one exists
            if (oldHandler == null) {
                Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                    try {
                        AppLogger.log("FATAL", "Uncaught in ${thread.name}: ${throwable.message}")
                        CrashReporter.recordNonFatal("Uncaught-${thread.name}", throwable)
                    } catch (_: Exception) {}
                    try { android.os.Process.killProcess(android.os.Process.myPid()) } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}

        // 4. Generic main-thread watchdog log - if onCreate itself is slow, log it
        // No Bible / Genesis / screen-specific code here on purpose
        try {
            if (Looper.getMainLooper().isCurrentThread) {
                AppLogger.log("APP", "App.onCreate finished on main thread")
            }
        } catch (_: Exception) {}
    }

    override fun onLowMemory() {
        super.onLowMemory()
        try {
            AppLogger.log("APP", "onLowMemory - system low on memory")
            CrashReporter.breadcrumb(this, "APP LOW MEMORY")
            CrashReporter.logMemoryWarning()
        } catch (_: Exception) {}
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        try {
            // 60 = TRIM_MEMORY_MODERATE, 80 = TRIM_MEMORY_COMPLETE - app may be killed soon
            if (level >= 60) {
                AppLogger.log("APP", "onTrimMemory level=$level - app may be killed soon")
                CrashReporter.breadcrumb(this, "TRIM_MEMORY level=$level")
            }
        } catch (_: Exception) {}
    }
}
