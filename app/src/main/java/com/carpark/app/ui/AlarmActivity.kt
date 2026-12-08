package com.carpark.app.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carpark.app.Brain
import com.carpark.app.R
import com.carpark.app.alarm.Notifier
import com.carpark.core.ActionNeeded

/**
 * Full-screen alarm shown over the lock screen. The sound comes from the insistent alarm
 * notification, so it keeps ringing until one of these buttons is pressed.
 */
class AlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val brain = Brain.get(this)
        if (intent.getBooleanExtra(EXTRA_TEST, false)) {
            val done = { Notifier.cancel(this, Notifier.ID_ALARM); finish() }
            val testAppLabel = brain.store.settings.value.paymentAppLabel
            setContent {
                CarparkTheme {
                    AlarmScreen(
                        title = getString(R.string.alarm_test_title),
                        subtitle = getString(R.string.alarm_test_body),
                        why = "",
                        move = false,
                        paymentAppLabel = testAppLabel,
                        onSms = done, onOpenApp = done, onPaid = { done() }, onLeft = done, onSnooze = done, onFindCar = done,
                    )
                }
            }
            return
        }
        val alert = brain.currentAlert()
        if (alert == null) {
            Notifier.cancel(this, Notifier.ID_ALARM)
            finish()
            return
        }
        val settings = brain.store.settings.value
        val move = alert.deadline.action == ActionNeeded.MOVE_CAR
        val title = when {
            move -> getString(R.string.alarm_move_title)
            alert.deadline.resumesAfterFreePeriod -> getString(R.string.alert_resume_title, Notifier.clock(alert.deadline.at))
            else -> getString(R.string.alarm_pay_title)
        }
        val subtitle = if (move) getString(R.string.alert_move_body) else getString(R.string.alert_pay_body, Notifier.clock(alert.deadline.at))
        val why = alert.assessment.reasons.lastOrNull().orEmpty()

        setContent {
            CarparkTheme {
                AlarmScreen(
                    title = title,
                    subtitle = subtitle,
                    why = why,
                    move = move,
                    paymentAppLabel = settings.paymentAppLabel,
                    onSms = {
                        startActivity(Intent(this, PayActivity::class.java).putExtra(PayActivity.EXTRA_MODE, PayActivity.MODE_SMS_EXTEND))
                        finish()
                    },
                    onOpenApp = {
                        startActivity(Intent(this, PayActivity::class.java).putExtra(PayActivity.EXTRA_MODE, PayActivity.MODE_OPEN_APP))
                        finish()
                    },
                    onPaid = { hours -> brain.extend(hours); finish() },
                    onLeft = { brain.userLeft(); finish() },
                    onSnooze = { brain.snooze(); finish() },
                    onFindCar = {
                        brain.snooze()
                        brain.carLocation()?.let { com.carpark.app.Launch.walkTo(this, it) }
                        finish()
                    },
                )
            }
        }
    }

    companion object {
        const val EXTRA_TEST = "test"
    }
}

@Composable
internal fun AlarmScreen(
    title: String,
    subtitle: String,
    why: String,
    move: Boolean,
    paymentAppLabel: String?,
    onSms: () -> Unit,
    onOpenApp: () -> Unit,
    onPaid: (Int) -> Unit,
    onLeft: () -> Unit,
    onSnooze: () -> Unit,
    onFindCar: () -> Unit,
) {
    val red = Color(0xFFB3261E)
    Column(
        Modifier
            .fillMaxSize()
            .background(red)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Text("🚗", fontSize = 64.sp)
        Text(title, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(subtitle, color = Color.White, fontSize = 18.sp, textAlign = TextAlign.Center)
        if (why.isNotEmpty()) Text(why, color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))

        val big = Modifier.fillMaxWidth().height(60.dp)
        val white = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = red)
        if (move) {
            Button(onClick = onFindCar, modifier = big, colors = white) { Text(stringResource(R.string.action_find_car), fontSize = 18.sp) }
        } else {
            Button(onClick = onSms, modifier = big, colors = white) { Text(stringResource(R.string.action_pay_sms), fontSize = 18.sp) }
            if (paymentAppLabel != null) {
                Button(onClick = onOpenApp, modifier = big, colors = white) {
                    Text(stringResource(R.string.action_open_app, paymentAppLabel), fontSize = 18.sp)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val outlined = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                OutlinedButton(onClick = { onPaid(1) }, Modifier.weight(1f).height(56.dp), colors = outlined) { Text(stringResource(R.string.action_paid_1h)) }
                OutlinedButton(onClick = { onPaid(2) }, Modifier.weight(1f).height(56.dp), colors = outlined) { Text(stringResource(R.string.action_paid_2h)) }
            }
        }
        val outlined = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
        OutlinedButton(onClick = onLeft, modifier = big, colors = outlined) { Text(stringResource(R.string.action_left), fontSize = 18.sp) }
        OutlinedButton(onClick = onSnooze, modifier = big, colors = outlined) { Text(stringResource(R.string.action_snooze), fontSize = 18.sp) }
    }
}
