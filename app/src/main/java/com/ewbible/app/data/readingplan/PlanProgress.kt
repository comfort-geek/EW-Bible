package com.ewbible.app.data.readingplan

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object PlanProgress {
    private const val PREFS = "ew_plan_progress"
    private val _done = MutableStateFlow<Set<String>>(emptySet())
    val doneFlow: StateFlow<Set<String>> = _done

    fun preload(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _done.value = prefs.all.keys.toSet()
    }

    fun isDone(planId: String, day: Int) = _done.value.contains("${planId}_$day")

    fun toggle(context: Context, planId: String, day: Int) {
        val key = "${planId}_$day"
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val newSet = _done.value.toMutableSet()
        if (newSet.contains(key)) {
            newSet.remove(key)
            prefs.edit().remove(key).apply()
        } else {
            newSet.add(key)
            prefs.edit().putBoolean(key, true).apply()
        }
        _done.value = newSet
    }
}
