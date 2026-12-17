package com.example.lutielog.timer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import com.example.lutielog.LutieLogApp
import java.util.UUID

internal data class RestDeadline(val token: String, val elapsed: Long, val wall: Long)

/** One rest at a time. The system receiver and the visible countdown consume the same ticket. */
internal class RestAlarms(private val context: Context) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val prefs = context.getSharedPreferences("rest_alarm", Context.MODE_PRIVATE)
    // Receiver, service and training screen all update the active rest on the main thread.
    internal var foregroundTimer: RestTimerService? = null

    val exactAllowed: Boolean get() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    private fun bootCount() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    fun knowsSession(session: Long) = prefs.contains("token") && prefs.getLong("session", -1) == session

    fun active(): RestDeadline? {
        if (!prefs.getBoolean("active", false) || prefs.getInt("boot", -1) != bootCount()) return null
        return RestDeadline(prefs.getString("token", null) ?: return null,
            prefs.getLong("elapsed", 0), prefs.getLong("wall", 0))
    }

    fun start(session: Long, seconds: Int): RestDeadline {
        active()?.let { alarms.cancel(alarmIntent(it.token)) }
        val ms = seconds.coerceAtLeast(0) * 1000L
        val ticket = RestDeadline(UUID.randomUUID().toString(), SystemClock.elapsedRealtime() + ms, System.currentTimeMillis() + ms)
        prefs.edit().putString("token", ticket.token).putLong("session", session).putInt("boot", bootCount())
            .putBoolean("active", true).putLong("elapsed", ticket.elapsed).putLong("wall", ticket.wall).commit()
        resume(ticket)
        return ticket
    }

    fun resume(ticket: RestDeadline) {
        arm(ticket)
        try {
            context.startForegroundService(Intent(context, RestTimerService::class.java))
        } catch (error: IllegalStateException) {
            // Android may already have backgrounded the activity that recorded this set.
            Log.i("RestAlarm", "Background service unavailable; system reminder remains scheduled", error)
        }
    }

    private fun alarmIntent(token: String): PendingIntent = PendingIntent.getBroadcast(context, 0,
        Intent(context, RestAlarmReceiver::class.java).setAction(FIRE).setData(Uri.fromParts("rest", token, null)),
        PendingIntent.FLAG_IMMUTABLE)

    fun arm(ticket: RestDeadline) {
        val operation = alarmIntent(ticket.token)
        if (exactAllowed) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, ticket.elapsed, operation)
                return
            } catch (_: SecurityException) { /* special access can change after the check */ }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, ticket.elapsed, operation)
    }

    fun cancel() {
        val ticket = active() ?: return
        prefs.edit().putBoolean("active", false).commit()
        alarms.cancel(alarmIntent(ticket.token))
        // A pending service must first enter the foreground, even if the user already tapped Skip.
        foregroundTimer?.stopCurrentTimer()
    }

    fun finish(token: String) {
        val ticket = active() ?: return
        if (ticket.token != token) return
        if (SystemClock.elapsedRealtime() < ticket.elapsed) {
            arm(ticket)
            return
        }
        cancel()
        val vibrator = context.getSystemService(Vibrator::class.java)
        if (!vibrator.hasVibrator()) return
        val signal = VibrationEffect.createWaveform(longArrayOf(0, 500, 200, 500), -1)
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(signal, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(signal, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
        Log.i("RestAlarm", "Rest completed, alarm vibration requested, latenessMs=${SystemClock.elapsedRealtime() - ticket.elapsed}")
    }

    companion object { const val FIRE = "com.example.lutielog.REST_FINISHED" }
}

class RestAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alarms = (context.applicationContext as LutieLogApp).restAlarms
        when (intent.action) {
            RestAlarms.FIRE -> intent.data?.schemeSpecificPart?.let(alarms::finish)
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ->
                alarms.active()?.let(alarms::arm)
        }
    }
}
