package com.carpark.app

import android.content.Context
import com.carpark.app.alarm.AlarmScheduler
import com.carpark.app.alarm.Notifier
import com.carpark.app.data.Store
import com.carpark.app.sensors.Sensors
import com.carpark.core.CarPresenceEngine
import com.carpark.core.CheckKind
import com.carpark.core.Confidence
import com.carpark.core.Decision
import com.carpark.core.EndReason
import com.carpark.core.GeoPoint
import com.carpark.core.ParkingSession
import com.carpark.core.ParkingZone
import com.carpark.core.PresenceAssessment
import com.carpark.core.ReminderPlanner
import com.carpark.core.SessionStatus
import com.carpark.core.Signal
import com.carpark.core.TariffCalendar
import java.time.Duration
import java.time.Instant

/**
 * Glue between Android and the pure-Kotlin core: stores signals, schedules checks, and acts on
 * the planner's decisions. Every entry point is safe to call from a broadcast receiver.
 */
class Brain private constructor(context: Context) {
    private val app = context.applicationContext
    val store = Store.get(app)
    private val engine = CarPresenceEngine()

    private fun planner(): ReminderPlanner {
        val settings = store.settings.value
        return ReminderPlanner(TariffCalendar(settings.holidays), settings.reminderSettings())
    }

    fun hasActiveSession(sessionId: String?): Boolean {
        val s = store.session.value ?: return false
        return s.status == SessionStatus.ACTIVE && (sessionId == null || s.id == sessionId)
    }

    fun assess(session: ParkingSession = store.session.value!!): PresenceAssessment = engine.assess(
        spot = session.location,
        parkedAt = session.parkedAt,
        carBluetoothAddress = store.vehicle.value?.bluetoothAddress,
        signals = store.signals(),
    )

    // --- starting & changing a session -----------------------------------------------------

    fun startSession(zone: ParkingZone, hours: Int, location: Signal.Location?, parkedAt: Instant = Instant.now()) {
        store.session.value?.let { endSession(it, EndReason.USER_LEFT, quiet = true) }
        val session = ParkingSession(
            id = store.newSessionId(),
            zone = zone,
            parkedAt = parkedAt,
            paidUntil = parkedAt.plus(Duration.ofHours(hours.toLong())),
            location = location?.point,
        )
        store.saveSession(session)
        store.saveSettings(store.settings.value.copy(lastZone = zone))
        store.clearPendingPark()
        Notifier.cancel(app, Notifier.ID_PARK)
        location?.let { store.addSignal(it) }
        session.location?.let { Sensors.watchSpot(app, it) }
        Sensors.watchActivity(app)
        reschedule(session)
    }

    suspend fun startFromPrompt(hours: Int) {
        val pending = store.pendingPark()
        val at = pending?.second ?: Instant.now()
        val loc = pending?.first?.let { Signal.Location(it, 30f, at) } ?: Sensors.currentLocation(app)
        startSession(store.settings.value.lastZone, hours, loc, parkedAt = at)
    }

    fun dismissParkPrompt() {
        store.clearPendingPark()
        Notifier.cancel(app, Notifier.ID_PARK)
    }

    fun extend(hours: Int) {
        val s = store.session.value ?: return
        val extended = s.extend(Duration.ofHours(hours.toLong()), afterAlarm = true)
        store.saveSession(extended)
        Notifier.cancel(app, Notifier.ID_ALARM, Notifier.ID_REMINDER)
        reschedule(extended)
    }

    fun snooze() {
        val s = store.session.value ?: return
        Notifier.cancel(app, Notifier.ID_ALARM)
        AlarmScheduler.snooze(app, s.id)
    }

    fun userLeft() {
        store.addSignal(Signal.UserSaidLeft(Instant.now()))
        store.session.value?.let { endSession(it, EndReason.USER_LEFT, quiet = true) }
    }

    fun userStillParked() {
        store.addSignal(Signal.UserSaidStillParked(Instant.now()))
        store.session.value?.let { reschedule(it) }
    }

    private fun reschedule(session: ParkingSession) {
        val checks = planner().schedule(session, Instant.now())
        AlarmScheduler.schedule(app, session.id, checks)
        Notifier.showStatus(app, session)
    }

    private fun endSession(session: ParkingSession, reason: EndReason, quiet: Boolean) {
        AlarmScheduler.cancelAll(app)
        Sensors.stopWatchingSpot(app)
        Sensors.stopWatchingActivity(app)
        Notifier.cancel(app, Notifier.ID_ALARM, Notifier.ID_REMINDER, Notifier.ID_STATUS)
        store.saveSession(session.end(Instant.now(), reason))
        if (!quiet && reason == EndReason.DROVE_AWAY) {
            Notifier.showInfo(app, app.getString(R.string.info_drove_away_title), app.getString(R.string.info_drove_away_text))
        }
    }

    // --- sensors ---------------------------------------------------------------------------

    fun onSignal(signal: Signal) {
        val session = store.session.value ?: return
        if (session.status != SessionStatus.ACTIVE) return
        store.addSignal(signal)
        // Departure signals: if we're now sure the car left, stop early and quietly.
        if (signal is Signal.BluetoothConnected || signal is Signal.VehicleEntered ||
            signal is Signal.GeofenceExited || signal is Signal.Location
        ) {
            val a = assess(session)
            if (a.safeToStaySilent && a.confidence == Confidence.HIGH) {
                endSession(session, EndReason.DROVE_AWAY, quiet = false)
            }
        }
    }

    fun onCarConnected() {
        // Back in the car before we even asked: drop the "did you just park?" prompt.
        dismissParkPrompt()
    }

    suspend fun onCarDisconnected(at: Instant) {
        val settings = store.settings.value
        if (!settings.detectParking || store.session.value != null) return
        val loc = Sensors.currentLocation(app)
        store.savePendingPark(loc?.point, at)
        val zone = settings.lastZone
        Notifier.showParkPrompt(app, zone.code.ifBlank { zone.emirate.displayName })
    }

    // --- scheduled checks ------------------------------------------------------------------

    fun handleCheck(kind: CheckKind, sessionId: String?) {
        val session = store.session.value ?: return
        if (sessionId != null && session.id != sessionId) return
        val now = Instant.now()
        when (val decision = planner().decide(session, kind, assess(session), now)) {
            is Decision.StaySilent -> decision.endReason?.let { endSession(session, it, quiet = it != EndReason.DROVE_AWAY) }
            Decision.KeepWatching -> Unit
            is Decision.Alert -> {
                store.saveSession(session.copy(remindedForCurrentPeriod = true))
                if (decision.loud) Notifier.showAlarm(app, decision) else Notifier.showReminder(app, decision)
            }
        }
    }

    /** Current alert for the alarm screen, if a session needs attention. */
    fun currentAlert(): Decision.Alert? {
        val session = store.session.value ?: return null
        return planner().decide(session, CheckKind.LOUD, assess(session), Instant.now()) as? Decision.Alert
    }

    fun restore() {
        val session = store.session.value ?: return
        if (session.status != SessionStatus.ACTIVE) return
        session.location?.let { Sensors.watchSpot(app, it) }
        Sensors.watchActivity(app)
        reschedule(session)
    }

    /** "Find my car": the saved spot. */
    fun carLocation(): GeoPoint? = store.session.value?.location ?: store.history.value.firstOrNull()?.location

    companion object {
        @Volatile private var instance: Brain? = null

        fun get(context: Context): Brain =
            instance ?: synchronized(this) { instance ?: Brain(context).also { instance = it } }

        /** Tests get a fresh Application per test; drop singletons bound to the old one. */
        internal fun resetForTests() {
            instance = null
            Store.resetForTests()
        }
    }
}
