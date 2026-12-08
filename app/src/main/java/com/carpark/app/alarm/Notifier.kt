package com.carpark.app.alarm

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.carpark.app.MainActivity
import com.carpark.app.R
import com.carpark.app.sensors.has
import com.carpark.app.ui.AlarmActivity
import com.carpark.app.ui.PayActivity
import com.carpark.core.ActionNeeded
import com.carpark.core.Decision
import com.carpark.core.ParkingSession
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object Notifier {
    const val CH_ALARM = "alarm"
    const val CH_REMINDER = "reminder"
    const val CH_STATUS = "status"
    const val CH_PARK = "park"

    const val ID_ALARM = 1
    const val ID_REMINDER = 2
    const val ID_STATUS = 3
    const val ID_PARK = 4
    const val ID_INFO = 5

    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
    fun clock(at: Instant): String = LocalDateTime.ofInstant(at, com.carpark.core.UAE_ZONE).format(timeFmt)

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val alarm = NotificationChannel(CH_ALARM, context.getString(R.string.channel_alarm), NotificationManager.IMPORTANCE_HIGH).apply {
            description = context.getString(R.string.channel_alarm_desc)
            // Alarm stream: plays even when the ringer is on silent.
            setSound(alarmSound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 800, 400, 800, 400, 800)
            setBypassDnd(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val reminder = NotificationChannel(CH_REMINDER, context.getString(R.string.channel_reminder), NotificationManager.IMPORTANCE_HIGH).apply {
            description = context.getString(R.string.channel_reminder_desc)
        }
        val status = NotificationChannel(CH_STATUS, context.getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW)
        val park = NotificationChannel(CH_PARK, context.getString(R.string.channel_park), NotificationManager.IMPORTANCE_DEFAULT)
        nm.createNotificationChannels(listOf(alarm, reminder, status, park))
    }

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(context: Context, action: String, code: Int): PendingIntent = PendingIntent.getBroadcast(
        context, code, Intent(context, ActionReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun payActivity(context: Context, mode: String, code: Int): PendingIntent = PendingIntent.getActivity(
        context, code, Intent(context, PayActivity::class.java).putExtra(PayActivity.EXTRA_MODE, mode),
        PendingIntent.FLAG_IMMUTABLE,
    )

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, n: Notification) {
        if (Build.VERSION.SDK_INT >= 33 && !context.has(Manifest.permission.POST_NOTIFICATIONS)) return
        NotificationManagerCompat.from(context).notify(id, n)
    }

    fun cancel(context: Context, vararg ids: Int) {
        val nm = NotificationManagerCompat.from(context)
        ids.forEach { nm.cancel(it) }
    }

    /** Quiet ongoing card: "Parked in 317A · paid until 11:00". */
    fun showStatus(context: Context, session: ParkingSession) {
        val n = NotificationCompat.Builder(context, CH_STATUS)
            .setSmallIcon(R.drawable.ic_car)
            .setContentTitle(context.getString(R.string.status_title, session.zone.code.ifBlank { session.zone.emirate.displayName }))
            .setContentText(context.getString(R.string.status_text, clock(session.paidUntil)))
            .setWhen(session.paidUntil.toEpochMilli())
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .addAction(0, context.getString(R.string.action_left), action(context, ActionReceiver.LEFT, 20))
            .addAction(0, context.getString(R.string.action_paid_1h), action(context, ActionReceiver.PAID_1H, 21))
            .build()
        post(context, ID_STATUS, n)
    }

    private fun alertText(context: Context, alert: Decision.Alert): Pair<String, String> {
        val d = alert.deadline
        val minutes = Duration.between(Instant.now(), d.at).toMinutes().coerceAtLeast(0)
        val title = when {
            d.action == ActionNeeded.MOVE_CAR -> context.getString(R.string.alert_move_title, clock(d.at))
            d.resumesAfterFreePeriod -> context.getString(R.string.alert_resume_title, clock(d.at))
            else -> context.getString(R.string.alert_pay_title, minutes)
        }
        val why = alert.assessment.reasons.lastOrNull().orEmpty()
        val body = if (d.action == ActionNeeded.MOVE_CAR) {
            context.getString(R.string.alert_move_body)
        } else {
            context.getString(R.string.alert_pay_body, clock(d.at)) + if (why.isNotEmpty()) "\n$why" else ""
        }
        return title to body
    }

    fun showReminder(context: Context, alert: Decision.Alert) {
        val (title, body) = alertText(context, alert)
        val n = NotificationCompat.Builder(context, CH_REMINDER)
            .setSmallIcon(R.drawable.ic_car)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .addAction(0, context.getString(R.string.action_pay_sms), payActivity(context, PayActivity.MODE_SMS_EXTEND, 30))
            .addAction(0, context.getString(R.string.action_paid_1h), action(context, ActionReceiver.PAID_1H, 31))
            .addAction(0, context.getString(R.string.action_left), action(context, ActionReceiver.LEFT, 32))
            .build()
        post(context, ID_REMINDER, n)
    }

    /**
     * The unmissable one: alarm sound on the alarm stream, repeating (FLAG_INSISTENT) until the
     * user acts, plus a full-screen activity over the lock screen.
     */
    fun showAlarm(context: Context, alert: Decision.Alert) {
        cancel(context, ID_REMINDER)
        val (title, body) = alertText(context, alert)
        val fullScreen = PendingIntent.getActivity(
            context, 40,
            Intent(context, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val timeout = Duration.between(Instant.now(), alert.deadline.at.plus(Duration.ofMinutes(10)))
        val n = NotificationCompat.Builder(context, CH_ALARM)
            .setSmallIcon(R.drawable.ic_car)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(fullScreen, true)
            .setContentIntent(fullScreen)
            .setOngoing(true)
            .setTimeoutAfter(timeout.toMillis().coerceAtLeast(60_000))
            .addAction(0, context.getString(R.string.action_pay_sms), payActivity(context, PayActivity.MODE_SMS_EXTEND, 41))
            .addAction(0, context.getString(R.string.action_left), action(context, ActionReceiver.LEFT, 42))
            .addAction(0, context.getString(R.string.action_snooze), action(context, ActionReceiver.SNOOZE, 43))
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        post(context, ID_ALARM, n)
    }

    /** Lets the user hear and see the alarm once during setup. */
    fun showTestAlarm(context: Context) {
        val fullScreen = PendingIntent.getActivity(
            context, 44,
            Intent(context, AlarmActivity::class.java).putExtra(AlarmActivity.EXTRA_TEST, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CH_ALARM)
            .setSmallIcon(R.drawable.ic_car)
            .setContentTitle(context.getString(R.string.alarm_test_title))
            .setContentText(context.getString(R.string.alarm_test_body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(fullScreen, true)
            .setContentIntent(fullScreen)
            .setTimeoutAfter(30_000)
            .addAction(0, context.getString(R.string.action_stop), action(context, ActionReceiver.STOP_TEST, 45))
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        post(context, ID_ALARM, n)
    }

    /** "Did you just park?" after the phone disconnects from the car. */
    fun showParkPrompt(context: Context, zoneLabel: String) {
        val n = NotificationCompat.Builder(context, CH_PARK)
            .setSmallIcon(R.drawable.ic_car)
            .setContentTitle(context.getString(R.string.park_prompt_title))
            .setContentText(context.getString(R.string.park_prompt_text, zoneLabel))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .setTimeoutAfter(Duration.ofMinutes(30).toMillis())
            .addAction(0, context.getString(R.string.action_start_1h), action(context, ActionReceiver.START_1H, 50))
            .addAction(0, context.getString(R.string.action_start_2h), action(context, ActionReceiver.START_2H, 51))
            .addAction(0, context.getString(R.string.action_not_parking), action(context, ActionReceiver.DISMISS_PARK, 52))
            .build()
        post(context, ID_PARK, n)
    }

    fun showInfo(context: Context, title: String, text: String) {
        val n = NotificationCompat.Builder(context, CH_STATUS)
            .setSmallIcon(R.drawable.ic_car)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .setTimeoutAfter(Duration.ofHours(2).toMillis())
            .build()
        post(context, ID_INFO, n)
    }
}
