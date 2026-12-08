package com.carpark.app.ui

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import com.carpark.app.Brain
import com.carpark.app.Launch
import com.carpark.app.R
import com.carpark.core.SmsComposer

/**
 * Invisible activity behind the "Pay by SMS" notification button. Android 12+ doesn't let a
 * notification button start an activity from a broadcast receiver, so the button opens this,
 * which records the extra hour and hands over to the SMS app.
 */
class PayActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val brain = Brain.get(this)
        val session = brain.store.session.value
        when (intent.getStringExtra(EXTRA_MODE)) {
            MODE_SMS_EXTEND -> if (session != null) {
                if (Launch.sms(this, SmsComposer.extend(session.zone.emirate))) {
                    brain.extend(hours = 1)
                } else {
                    Toast.makeText(this, R.string.no_sms_app, Toast.LENGTH_LONG).show()
                }
            }
            MODE_OPEN_APP -> {
                // Quiet the alarm for 3 minutes while they pay; "I paid" then stops it for good.
                if (session != null) com.carpark.app.alarm.AlarmScheduler.snooze(this, session.id, minutes = 3)
                com.carpark.app.alarm.Notifier.cancel(this, com.carpark.app.alarm.Notifier.ID_ALARM)
                if (!Launch.paymentApp(this, brain.store.settings.value.paymentAppPackage)) {
                    Toast.makeText(this, R.string.no_payment_app, Toast.LENGTH_LONG).show()
                }
            }
        }
        finish()
    }

    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_SMS_EXTEND = "sms_extend"
        const val MODE_OPEN_APP = "open_app"
    }
}
