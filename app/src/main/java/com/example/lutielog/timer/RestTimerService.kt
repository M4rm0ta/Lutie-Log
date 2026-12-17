package com.example.lutielog.timer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.example.lutielog.LutieLogApp
import com.example.lutielog.MainActivity
import com.example.lutielog.R

/** Keeps only the active rest interval alive on devices that defer alarms after screen-off. */
class RestTimerService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var latestStartId = 0
    private val alarms get() = (application as LutieLogApp).restAlarms

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "组间歇倒计时", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ticket = alarms.active()
        val remaining = ((ticket?.elapsed ?: 0) - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_rest_timer).setContentTitle("组间歇")
            .setContentText("休息结束时会震动").setContentIntent(open)
            .setWhen(System.currentTimeMillis() + remaining).setShowWhen(true)
            .setUsesChronometer(true).setChronometerCountDown(true).setOnlyAlertOnce(true).setOngoing(true)
        if (Build.VERSION.SDK_INT >= 31) notification.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        startForeground(211, notification.build())
        latestStartId = startId
        alarms.foregroundTimer = this
        releaseTimer()
        if (ticket == null) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        // The screen stays off. Release at the deadline, on cancellation, or via the bounded timeout.
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LutieLog:rest")
            .apply { acquire(remaining + 5_000L) }
        handler.postDelayed({ alarms.finish(ticket.token) }, remaining)
        return START_STICKY
    }

    private fun releaseTimer() {
        handler.removeCallbacksAndMessages(null)
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    internal fun stopCurrentTimer() {
        releaseTimer()
        // A newer start may still be queued. It will look up the latest ticket on delivery.
        stopSelfResult(latestStartId)
    }

    override fun onDestroy() {
        if (alarms.foregroundTimer === this) alarms.foregroundTimer = null
        releaseTimer()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private companion object { const val CHANNEL = "workout_rest" }
}
