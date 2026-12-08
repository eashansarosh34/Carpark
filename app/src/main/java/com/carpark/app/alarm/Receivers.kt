package com.carpark.app.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.carpark.app.Brain
import com.carpark.app.sensors.runAsync

/** Buttons on notifications. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val brain = Brain.get(context)
        runAsync {
            when (intent.action) {
                LEFT -> brain.userLeft()
                PAID_1H -> brain.extend(hours = 1)
                PAID_2H -> brain.extend(hours = 2)
                SNOOZE -> brain.snooze()
                STILL_HERE -> brain.userStillParked()
                START_1H -> brain.startFromPrompt(hours = 1)
                START_2H -> brain.startFromPrompt(hours = 2)
                DISMISS_PARK -> brain.dismissParkPrompt()
                STOP_TEST -> Notifier.cancel(context, Notifier.ID_ALARM)
            }
        }
    }

    companion object {
        const val LEFT = "com.carpark.app.LEFT"
        const val PAID_1H = "com.carpark.app.PAID_1H"
        const val PAID_2H = "com.carpark.app.PAID_2H"
        const val SNOOZE = "com.carpark.app.SNOOZE"
        const val STILL_HERE = "com.carpark.app.STILL_HERE"
        const val START_1H = "com.carpark.app.START_1H"
        const val START_2H = "com.carpark.app.START_2H"
        const val DISMISS_PARK = "com.carpark.app.DISMISS_PARK"
        const val STOP_TEST = "com.carpark.app.STOP_TEST"
    }
}

/** Alarms and geofences are wiped on reboot or app update; put them back. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
            -> {
                val brain = Brain.get(context)
                runAsync { brain.restore() }
            }
        }
    }
}
