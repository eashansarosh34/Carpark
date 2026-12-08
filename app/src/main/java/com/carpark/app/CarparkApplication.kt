package com.carpark.app

import android.app.Application
import com.carpark.app.alarm.Notifier

class CarparkApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
    }
}
