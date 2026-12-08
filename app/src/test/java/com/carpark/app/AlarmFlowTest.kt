package com.carpark.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carpark.app.alarm.Notifier
import com.carpark.app.data.Store
import com.carpark.core.CheckKind
import com.carpark.core.EndReason
import com.carpark.core.GeoPoint
import com.carpark.core.ParkingZone
import com.carpark.core.Signal
import com.carpark.core.Vehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * Runs the real Android glue (Brain, Store, AlarmScheduler, Notifier) on the JVM with Robolectric:
 * park → walk away → alarm rings; park → drive away → silence.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AlarmFlowTest {
    private lateinit var app: Application
    private val spot = GeoPoint(25.2048, 55.2708)
    private val mall = GeoPoint(25.1972, 55.2744)
    private val marina = GeoPoint(25.0800, 55.1400)
    private val car = "00:11:22:33:44:55"

    @Before
    fun setUp() {
        Brain.resetForTests()
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        Notifier.createChannels(app)
    }

    private fun nm() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private fun loc(p: GeoPoint, at: Instant) = Signal.Location(p, 20f, at)

    @Test
    fun `car still parked rings an insistent full-screen alarm`() {
        val brain = Brain.get(app)
        brain.store.saveVehicle(Vehicle("DXB", "A", "12345", bluetoothAddress = car))
        brain.startSession(ParkingZone.dubai("317A"), hours = 1, location = loc(spot, Instant.now()))
        val start = brain.store.session.value!!.parkedAt
        brain.onSignal(Signal.OnFoot(start.plusSeconds(60)))
        brain.onSignal(loc(mall, start.plusSeconds(300)))

        // Three checks are scheduled; the loud one is an alarm clock.
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
        assertEquals(3, alarms.size)
        assertNotNull(app.getSystemService(AlarmManager::class.java).nextAlarmClock)

        brain.handleCheck(CheckKind.LOUD, brain.store.session.value!!.id)

        val alarm: Notification = nm().getNotification(Notifier.ID_ALARM)!!
        assertTrue("insistent", alarm.flags and Notification.FLAG_INSISTENT != 0)
        assertNotNull("full screen", alarm.fullScreenIntent)
        assertEquals(Notification.CATEGORY_ALARM, alarm.category)
        assertTrue(brain.store.session.value!!.remindedForCurrentPeriod)

        // Paying from the alarm silences it and counts as a fine avoided.
        brain.extend(hours = 1)
        assertNull(nm().getNotification(Notifier.ID_ALARM))
        assertEquals(1, brain.store.session.value!!.savedByAlarm)
    }

    @Test
    fun `driving away ends the session quietly and no alarm rings`() {
        val brain = Brain.get(app)
        brain.store.saveVehicle(Vehicle("DXB", "A", "12345", bluetoothAddress = car))
        brain.startSession(ParkingZone.dubai("317A"), hours = 1, location = loc(spot, Instant.now()))
        val session = brain.store.session.value!!
        val t = session.parkedAt

        brain.onSignal(loc(mall, t.plusSeconds(600)))
        brain.onSignal(loc(spot, t.plusSeconds(2400)))
        brain.onSignal(Signal.BluetoothConnected(car, t.plusSeconds(2500)))
        brain.onSignal(loc(marina, t.plusSeconds(2900)))

        assertNull("session ended", brain.store.session.value)
        assertEquals(EndReason.DROVE_AWAY, brain.store.history.value.first().endReason)

        brain.handleCheck(CheckKind.LOUD, session.id)
        assertNull(nm().getNotification(Notifier.ID_ALARM))
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
    }

    @Test
    fun `user saying they left stops everything`() {
        val brain = Brain.get(app)
        brain.startSession(ParkingZone.abuDhabi(premium = true), hours = 2, location = null)
        brain.userLeft()
        assertNull(brain.store.session.value)
        assertEquals(EndReason.USER_LEFT, brain.store.history.value.first().endReason)
    }

    @Test
    fun `store survives a restart`() {
        val brain = Brain.get(app)
        brain.store.saveVehicle(Vehicle("SHJ", "", "777"))
        brain.startSession(ParkingZone.sharjah("12", blueSign = true), hours = 1, location = loc(spot, Instant.now()))
        // Stored with millisecond precision.
        val t = brain.store.session.value!!.parkedAt.truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        val signals = listOf(
            Signal.BluetoothConnected(car, t.plusSeconds(1)), Signal.BluetoothDisconnected(car, t.plusSeconds(2)),
            Signal.VehicleEntered(t.plusSeconds(3)), Signal.VehicleExited(t.plusSeconds(4)), Signal.OnFoot(t.plusSeconds(5)),
            Signal.GeofenceExited(t.plusSeconds(6)), Signal.GeofenceEntered(t.plusSeconds(7)),
            Signal.UserSaidStillParked(t.plusSeconds(8)),
        )
        signals.forEach { brain.store.addSignal(it) }

        Brain.resetForTests()
        val reloaded = Store.get(app)
        assertEquals("777", reloaded.vehicle.value!!.number)
        assertEquals(ParkingZone.sharjah("12", blueSign = true), reloaded.session.value!!.zone)
        assertEquals(spot, reloaded.session.value!!.location)
        assertTrue(reloaded.signals().containsAll(signals))
    }
}
