package com.carpark.app.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.carpark.app.Brain
import com.carpark.app.MainActivity
import com.carpark.app.sensors.Sensors
import com.carpark.app.sensors.runAsync
import com.carpark.core.CheckKind
import com.carpark.core.PlannedCheck
import java.time.Instant

/**
 * Schedules the precheck / gentle / loud checks with AlarmManager so they fire on time even in
 * Doze. The loud one uses setAlarmClock (the same API the Clock app uses), the most reliable kind.
 */
object AlarmScheduler {
    private const val EXTRA_KIND = "kind"
    private const val EXTRA_SESSION = "session"

    private fun intent(context: Context, kind: CheckKind, sessionId: String?): PendingIntent {
        val i = Intent(context, CheckReceiver::class.java)
            .putExtra(EXTRA_KIND, kind.name)
            .putExtra(EXTRA_SESSION, sessionId)
        return PendingIntent.getBroadcast(
            context, 100 + kind.ordinal, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun canScheduleExact(context: Context): Boolean {
        val am = context.getSystemService(AlarmManager::class.java)
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
    }

    fun schedule(context: Context, sessionId: String, checks: List<PlannedCheck>) {
        cancelAll(context)
        val am = context.getSystemService(AlarmManager::class.java)
        val exact = canScheduleExact(context)
        for (check in checks) {
            val pi = intent(context, check.kind, sessionId)
            val at = check.at.toEpochMilli()
            when {
                exact && check.kind == CheckKind.LOUD -> {
                    val show = PendingIntent.getActivity(
                        context, 99, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                    )
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi)
                }
                exact -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                // Without the exact-alarm permission Android may delay these by a few minutes.
                else -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        }
    }

    fun scheduleOne(context: Context, sessionId: String, check: PlannedCheck) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = intent(context, check.kind, sessionId)
        if (canScheduleExact(context)) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, check.at.toEpochMilli(), pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, check.at.toEpochMilli(), pi)
        }
    }

    fun cancelAll(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java)
        CheckKind.entries.forEach { am.cancel(intent(context, it, null)) }
    }

    fun snooze(context: Context, sessionId: String, minutes: Long = 1) =
        scheduleOne(context, sessionId, PlannedCheck(Instant.now().plusSeconds(minutes * 60), CheckKind.LOUD))

    internal fun kindOf(intent: Intent): CheckKind? =
        intent.getStringExtra(EXTRA_KIND)?.let { runCatching { CheckKind.valueOf(it) }.getOrNull() }

    internal fun sessionOf(intent: Intent): String? = intent.getStringExtra(EXTRA_SESSION)
}

class CheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val kind = AlarmScheduler.kindOf(intent) ?: return
        val sessionId = AlarmScheduler.sessionOf(intent)
        val brain = Brain.get(context)
        runAsync {
            // Fresh location before deciding, so "still parked?" uses up-to-date data.
            if (kind != CheckKind.GENTLE && brain.hasActiveSession(sessionId)) {
                Sensors.currentLocation(context, timeoutMs = 7_000)?.let { brain.onSignal(it) }
            }
            brain.handleCheck(kind, sessionId)
        }
    }
}
