package com.ewbible.app.logcat

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock

class CrashActivityTracker(context: Context) : Application.ActivityLifecycleCallbacks {

    // Hold Application context only - never an Activity
    private val appContext: Context = context.applicationContext

    @Volatile private var currentActivity: String = "none"
    @Volatile private var resumedAt: Long = 0L
    @Volatile private var createCount: Int = 0

    private fun safeBreadcrumb(msg: String) {
        try {
            CrashReporter.breadcrumb(appContext, msg)
        } catch (_: Exception) {
            // Never let crash-reporting cause a crash
        }
    }

    private fun safeLog(msg: String) {
        try {
            CrashReporter.appLog("LIFECYCLE", msg)
        } catch (_: Exception) {}
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        createCount++
        val name = activity.localClassName
        val restored = if (savedInstanceState != null) "RESTORED" else "FRESH"
        val msg = "Activity CREATED: $name [$restored] count=$createCount"
        currentActivity = name
        safeBreadcrumb(msg)
        safeLog(msg)

        // If MainActivity is created >1 time quickly, it's restarting in a loop
        if (createCount > 1) {
            safeLog("WARNING: Activity recreated $createCount times - possible restart loop / config change / crash loop")
        }
    }

    override fun onActivityStarted(activity: Activity) {
        val msg = "Activity STARTED: ${activity.localClassName}"
        safeBreadcrumb(msg)
        safeLog(msg)
    }

    override fun onActivityResumed(activity: Activity) {
        resumedAt = SystemClock.uptimeMillis()
        val msg = "Activity RESUMED: ${activity.localClassName} current=$currentActivity"
        safeBreadcrumb(msg)
        safeLog(msg)
        try {
            CrashReporter.setTab(activity.localClassName)
        } catch (_: Exception) {}
    }

    override fun onActivityPaused(activity: Activity) {
        val stayedMs = if (resumedAt > 0) SystemClock.uptimeMillis() - resumedAt else 0L
        val msg = "Activity PAUSED: ${activity.localClassName} visibleFor=${stayedMs}ms"
        safeBreadcrumb(msg)
        safeLog(msg)
    }

    override fun onActivityStopped(activity: Activity) {
        val msg = "Activity STOPPED: ${activity.localClassName}"
        safeBreadcrumb(msg)
        safeLog(msg)
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
        // Don't log every time - too noisy. Only log if it's MainActivity
        if (activity.localClassName.contains("MainActivity")) {
            safeLog("MainActivity SAVE_STATE - app going to background / rotating / low memory")
        }
    }

    override fun onActivityDestroyed(activity: Activity) {
        val isFinishing = try { activity.isFinishing } catch (_: Exception) { false }
        val isChangingConfig = try { activity.isChangingConfigurations } catch (_: Exception) { false }
        val reason = when {
            isChangingConfig -> "ROTATION/CONFIG-CHANGE"
            isFinishing -> "FINISHING (user closed / back)"
            else -> "SYSTEM-KILLED (low memory / crash?)"
        }
        val msg = "Activity DESTROYED: ${activity.localClassName} reason=$reason"
        safeBreadcrumb(msg)
        safeLog(msg)

        // This is the killer for Genesis 1:
        // If MainActivity is SYSTEM-KILLED while loading, ViewModel dies with it
        if (!isFinishing && !isChangingConfig) {
            safeLog("WARNING: Activity destroyed by system - ViewModel / Bible load may have been killed")
        }
    }

    fun getCurrentActivity(): String = currentActivity
}
