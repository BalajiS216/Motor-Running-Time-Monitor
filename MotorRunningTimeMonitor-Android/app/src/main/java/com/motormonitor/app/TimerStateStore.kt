package com.motormonitor.app

import android.content.Context

enum class TimerStatus { STOPPED, RUNNING, PAUSED, COMPLETED }

data class PersistedMotorState(
    val status: TimerStatus,
    val label: String,
    val selectedDurationMs: Long,
    val remainingMs: Long,
    val targetEndEpochMs: Long
) {
    fun computeRemainingMs(): Long {
        return when (status) {
            TimerStatus.RUNNING -> (targetEndEpochMs - System.currentTimeMillis()).coerceAtLeast(0L)
            TimerStatus.PAUSED -> remainingMs.coerceAtLeast(0L)
            TimerStatus.COMPLETED -> 0L
            TimerStatus.STOPPED -> selectedDurationMs
        }
    }
}

class TimerStateStore(context: Context) {
    private val prefs = context.getSharedPreferences("motor_timer_prefs", Context.MODE_PRIVATE)

    fun saveRunning(selectedMs: Long, endEpochMs: Long, label: String) {
        prefs.edit()
            .putString("status", TimerStatus.RUNNING.name)
            .putString("label", label)
            .putLong("selected_ms", selectedMs)
            .putLong("remaining_ms", selectedMs)
            .putLong("end_epoch_ms", endEpochMs)
            .commit()
    }

    fun savePaused(remainingMs: Long) {
        prefs.edit()
            .putString("status", TimerStatus.PAUSED.name)
            .putLong("remaining_ms", remainingMs)
            .putLong("end_epoch_ms", 0L)
            .commit()
    }

    fun saveCompleted() {
        prefs.edit()
            .putString("status", TimerStatus.COMPLETED.name)
            .putLong("remaining_ms", 0L)
            .putLong("end_epoch_ms", 0L)
            .commit()
    }

    fun clearToStopped() {
        prefs.edit()
            .putString("status", TimerStatus.STOPPED.name)
            .putLong("end_epoch_ms", 0L)
            .commit()
    }

    fun load(): PersistedMotorState {
        val statusName = prefs.getString("status", TimerStatus.STOPPED.name) ?: TimerStatus.STOPPED.name
        val status = runCatching { TimerStatus.valueOf(statusName) }.getOrDefault(TimerStatus.STOPPED)
        return PersistedMotorState(
            status = status,
            label = prefs.getString("label", "10 Minutes") ?: "10 Minutes",
            selectedDurationMs = prefs.getLong("selected_ms", 10 * 60_000L),
            remainingMs = prefs.getLong("remaining_ms", 10 * 60_000L),
            targetEndEpochMs = prefs.getLong("end_epoch_ms", 0L)
        )
    }
}