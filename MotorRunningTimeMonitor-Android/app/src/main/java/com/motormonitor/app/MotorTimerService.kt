package com.motormonitor.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.*
import androidx.core.app.NotificationCompat

class MotorTimerService : Service() {

    companion object {
        const val CHANNEL_RUNNING = "motor_timer_running"
        const val CHANNEL_ALARM = "motor_timer_alarm"
        const val NOTIF_ID_RUNNING = 1001
        const val NOTIF_ID_COMPLETED = 1002
        const val ALARM_REQ_CODE = 2001

        const val ACTION_START = "com.motormonitor.app.ACTION_START"
        const val ACTION_PAUSE = "com.motormonitor.app.ACTION_PAUSE"
        const val ACTION_RESUME = "com.motormonitor.app.ACTION_RESUME"
        const val ACTION_STOP = "com.motormonitor.app.ACTION_STOP"
        const val ACTION_ALARM_FIRED = "com.motormonitor.app.ACTION_ALARM_FIRED"
        const val ACTION_DISMISS_ALARM = "com.motormonitor.app.ACTION_DISMISS_ALARM"
        const val EXTRA_DURATION_MS = "EXTRA_DURATION_MS"
        const val EXTRA_LABEL = "EXTRA_LABEL"
    }

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var store: TimerStateStore

    override fun onCreate() {
        super.onCreate()
        store = TimerStateStore(this)
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 10 * 60_000L)
                val label = intent.getStringExtra(EXTRA_LABEL) ?: "10 Minutes"
                startTimer(durationMs, label)
            }
            ACTION_PAUSE -> pauseTimer()
            ACTION_RESUME -> resumeTimer()
            ACTION_ALARM_FIRED -> handleAlarmFired()
            ACTION_STOP, ACTION_DISMISS_ALARM -> stopAndReset()
            else -> restoreStateOnLaunch()
        }
        return START_STICKY
    }

    private fun startTimer(durationMs: Long, label: String) {
        stopAlarmAndVibration()
        cancelExactAlarm()

        val targetEpochMs = System.currentTimeMillis() + durationMs
        store.saveRunning(durationMs, targetEpochMs, label)
        scheduleExactAlarm(targetEpochMs)

        startForeground(
            NOTIF_ID_RUNNING,
            buildRunningNotification(label, targetEpochMs, durationMs, isPaused = false)
        )
    }

    private fun pauseTimer() {
        val state = store.load()
        if (state.status == TimerStatus.RUNNING) {
            val remaining = state.computeRemainingMs()
            cancelExactAlarm()
            store.savePaused(remaining)
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(
                NOTIF_ID_RUNNING,
                buildRunningNotification(state.label, 0L, remaining, isPaused = true)
            )
        }
    }

    private fun resumeTimer() {
        val state = store.load()
        if (state.status == TimerStatus.PAUSED && state.remainingMs > 0L) {
            val targetEpochMs = System.currentTimeMillis() + state.remainingMs
            store.saveRunning(state.selectedDurationMs, targetEpochMs, state.label)
            scheduleExactAlarm(targetEpochMs)
            startForeground(
                NOTIF_ID_RUNNING,
                buildRunningNotification(state.label, targetEpochMs, state.remainingMs, isPaused = false)
            )
        }
    }

    private fun restoreStateOnLaunch() {
        val state = store.load()
        when (state.status) {
            TimerStatus.RUNNING -> {
                val remaining = state.computeRemainingMs()
                if (remaining > 0L) {
                    scheduleExactAlarm(state.targetEndEpochMs)
                    startForeground(
                        NOTIF_ID_RUNNING,
                        buildRunningNotification(state.label, state.targetEndEpochMs, remaining, isPaused = false)
                    )
                } else {
                    handleAlarmFired()
                }
            }
            TimerStatus.COMPLETED -> handleAlarmFired()
            else -> stopSelf()
        }
    }

    private fun handleAlarmFired() {
        val state = store.load()
        store.saveCompleted()
        acquireWakeLockForAlarm()
        playLoudAlarm()
        startVibration()

        val nm = getSystemService(NotificationManager::class.java)
        nm.cancel(NOTIF_ID_RUNNING)

        val dismissIntent = PendingIntent.getService(
            this, 10,
            Intent(this, MotorTimerService::class.java).apply { action = ACTION_DISMISS_ALARM },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openAppIntent = PendingIntent.getActivity(
            this, 11,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ALARM)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Motor Running Time Completed")
            .setContentText("${state.label} timer finished. Tap to turn off alarm.")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(openAppIntent, true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Stop Alarm", dismissIntent)
            .setOngoing(true)
            .build()

        startForeground(NOTIF_ID_COMPLETED, notification)
    }

    private fun stopAndReset() {
        cancelExactAlarm()
        stopAlarmAndVibration()
        releaseWakeLock()
        store.clearToStopped()
        val nm = getSystemService(NotificationManager::class.java)
        nm.cancel(NOTIF_ID_RUNNING)
        nm.cancel(NOTIF_ID_COMPLETED)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // Uses AlarmManager for zero-wake battery efficiency while screen is locked or in Doze
    private fun scheduleExactAlarm(triggerAtEpochMs: Long) {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, MotorTimerService::class.java).apply { action = ACTION_ALARM_FIRED }
        val pi = PendingIntent.getService(
            this,
            ALARM_REQ_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtEpochMs, pi)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtEpochMs, pi)
        }
    }

    private fun cancelExactAlarm() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, MotorTimerService::class.java).apply { action = ACTION_ALARM_FIRED }
        val pi = PendingIntent.getService(
            this,
            ALARM_REQ_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
    }

    private fun playLoudAlarm() {
        stopAlarmAndVibration()
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0)

        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

        mediaPlayer = MediaPlayer().apply {
            setDataSource(applicationContext, alarmUri)
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            isLooping = true
            prepare()
            start()
        }
    }

    private fun startVibration() {
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        val pattern = longArrayOf(0, 500, 250, 500, 250)
        vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
    }

    private fun stopAlarmAndVibration() {
        mediaPlayer?.run {
            if (isPlaying) stop()
            release()
        }
        mediaPlayer = null
        vibrator?.cancel()
    }

    private fun acquireWakeLockForAlarm() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MotorMonitor::AlarmWakeLock")
        wakeLock?.acquire(120_000L)
    }

    private fun releaseWakeLock() {
        if (wakeLock?.isHeld == true) wakeLock?.release()
        wakeLock = null
    }

    // Native Chronometer countdown in notification avoids waking CPU every second
    private fun buildRunningNotification(
        label: String,
        targetEpochMs: Long,
        remainingMs: Long,
        isPaused: Boolean
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, MotorTimerService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleActionIntent = PendingIntent.getService(
            this, 2,
            Intent(this, MotorTimerService::class.java).apply {
                action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_RUNNING)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(if (isPaused) "Motor Paused · $label" else "Motor Running · $label")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, if (isPaused) "Resume" else "Pause", toggleActionIntent)
            .addAction(0, "Stop", stopIntent)

        if (isPaused) {
            builder.setContentText("Paused with ${formatMillis(remainingMs)} remaining")
        } else {
            builder
                .setWhen(targetEpochMs)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setContentText("Countdown active in background")
        }

        return builder.build()
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RUNNING, "Motor Running Status", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALARM, "Motor Completion Alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }

    private fun formatMillis(ms: Long): String {
        val sec = (ms + 999L) / 1000L
        val h = sec / 3600L
        val m = (sec % 3600L) / 60L
        val s = sec % 60L
        return if (h > 0L) String.format("%02d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopAlarmAndVibration()
        releaseWakeLock()
        super.onDestroy()
    }
}