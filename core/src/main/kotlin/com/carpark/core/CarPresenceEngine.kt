package com.carpark.core

import java.time.Duration
import java.time.Instant

/** Something the phone noticed. The Android layer turns OS callbacks into these. */
sealed interface Signal {
    val at: Instant

    /** The phone connected to a Bluetooth device (car stereo, CarPlay / Android Auto head unit, …). */
    data class BluetoothConnected(val address: String, override val at: Instant) : Signal

    data class BluetoothDisconnected(val address: String, override val at: Instant) : Signal

    /** Activity recognition says the user got into a moving vehicle. */
    data class VehicleEntered(override val at: Instant) : Signal

    data class VehicleExited(override val at: Instant) : Signal

    /** Activity recognition says the user is walking or running. */
    data class OnFoot(override val at: Instant) : Signal

    data class Location(val point: GeoPoint, val accuracyMeters: Float, override val at: Instant) : Signal

    /** The phone left the circle drawn around the parking spot. */
    data class GeofenceExited(override val at: Instant) : Signal

    /** The phone came back into the circle around the parking spot. */
    data class GeofenceEntered(override val at: Instant) : Signal

    data class UserSaidLeft(override val at: Instant) : Signal

    data class UserSaidStillParked(override val at: Instant) : Signal
}

enum class Presence { STILL_PARKED, DROVE_AWAY, UNCERTAIN }

enum class Confidence { LOW, MEDIUM, HIGH }

/** The verdict, with the reasons so the UI can explain itself ("we saw you reconnect to your car…"). */
data class PresenceAssessment(
    val presence: Presence,
    val confidence: Confidence,
    val reasons: List<String>,
) {
    /** Should we stay quiet? Only when we're reasonably sure the car has gone. */
    val safeToStaySilent: Boolean
        get() = presence == Presence.DROVE_AWAY && confidence >= Confidence.MEDIUM
}

data class DetectionConfig(
    /** Movement this far from the parking spot counts as "the car moved". */
    val departRadiusMeters: Double = 250.0,
    /** A drive that starts within this distance of the spot probably started in our car. */
    val startRadiusMeters: Double = 150.0,
    /** Location fixes worse than this are ignored. */
    val maxAccuracyMeters: Float = 120f,
    /** Bluetooth events this soon after parking are the tail of the arrival, not a departure. */
    val bluetoothGrace: Duration = Duration.ofSeconds(90),
    /**
     * Activity recognition reports "in vehicle" a minute or two after the drive begins, so we look
     * this far back from the report to find where the drive began.
     */
    val originWindow: Duration = Duration.ofMinutes(15),
)

/**
 * Decides whether the car is still in its parking spot, by combining weak signals:
 *
 *  1. The car's own Bluetooth reconnecting is the strongest sign the user is back in the car.
 *     Paired with movement away from the spot, it means "drove away".
 *  2. Without Bluetooth, a vehicle trip that *starts at the parking spot* and goes beyond
 *     [DetectionConfig.departRadiusMeters] is very likely our car leaving.
 *  3. A vehicle trip that starts somewhere else (taxi, metro, a friend's car) says nothing about
 *     the car; it is still parked.
 *  4. Walking away, leaving the geofence on foot, or no evidence at all → still parked.
 *
 * When unsure we lean towards "still parked", because a missed reminder costs a fine while an
 * unneeded one costs a tap on "I've left".
 */
class CarPresenceEngine(private val config: DetectionConfig = DetectionConfig()) {

    fun assess(
        spot: GeoPoint?,
        parkedAt: Instant,
        carBluetoothAddress: String?,
        signals: List<Signal>,
    ): PresenceAssessment {
        val after = signals.filter { it.at.isAfter(parkedAt) }.sortedBy { it.at }
        val reasons = mutableListOf<String>()

        // The user is always right; their latest statement wins.
        val lastUserSaid = after.lastOrNull { it is Signal.UserSaidLeft || it is Signal.UserSaidStillParked }
        if (lastUserSaid is Signal.UserSaidLeft) {
            return PresenceAssessment(Presence.DROVE_AWAY, Confidence.HIGH, listOf("You told us you left."))
        }
        // Evidence older than "I'm still parked" is overruled by it.
        val evidence = if (lastUserSaid is Signal.UserSaidStillParked) {
            reasons += "You confirmed the car is still parked."
            after.filter { it.at.isAfter(lastUserSaid.at) }
        } else {
            after
        }

        val fixes = evidence.filterIsInstance<Signal.Location>()
            .filter { it.accuracyMeters <= config.maxAccuracyMeters }

        fun movedAwaySince(t: Instant): Boolean {
            if (spot == null) return evidence.any { it is Signal.GeofenceExited && !it.at.isBefore(t) }
            return fixes.any { !it.at.isBefore(t) && it.point.distanceTo(spot) > config.departRadiusMeters } ||
                evidence.any { it is Signal.GeofenceExited && !it.at.isBefore(t) }
        }

        fun latestFixNearSpot(): Boolean? {
            if (spot == null) return null
            val last = fixes.lastOrNull() ?: return null
            return last.point.distanceTo(spot) <= config.departRadiusMeters
        }

        // --- 1. The car's own Bluetooth ---------------------------------------------------
        if (carBluetoothAddress != null) {
            val carConnects = evidence.filterIsInstance<Signal.BluetoothConnected>()
                .filter { it.address.equals(carBluetoothAddress, ignoreCase = true) }
                .filter { Duration.between(parkedAt, it.at) > config.bluetoothGrace }
            val firstConnect = carConnects.firstOrNull()
            if (firstConnect != null) {
                val drivingAfter = evidence.any { it is Signal.VehicleEntered && !it.at.isBefore(firstConnect.at) }
                return when {
                    movedAwaySince(firstConnect.at) -> PresenceAssessment(
                        Presence.DROVE_AWAY, Confidence.HIGH,
                        reasons + "Your phone reconnected to your car and then moved away from the spot.",
                    )
                    latestFixNearSpot() == true && !drivingAfter -> PresenceAssessment(
                        Presence.STILL_PARKED, Confidence.MEDIUM,
                        reasons + "You're in your car, but it hasn't moved from the spot.",
                    )
                    drivingAfter -> PresenceAssessment(
                        Presence.DROVE_AWAY, Confidence.MEDIUM,
                        reasons + "Your phone reconnected to your car and you started driving.",
                    )
                    else -> PresenceAssessment(
                        Presence.UNCERTAIN, Confidence.LOW,
                        reasons + "Your phone reconnected to your car, but we couldn't confirm it moved.",
                    )
                }
            }
        }

        // --- 2./3. Vehicle trips (activity recognition) ----------------------------------
        val trips = evidence.filterIsInstance<Signal.VehicleEntered>()
        for (trip in trips) {
            val startedAtSpot = spot?.let { startedNearSpot(trip.at, it, fixes, evidence) }
            if (startedAtSpot == true && movedAwaySince(trip.at.minus(TRIP_DETECTION_LAG))) {
                return if (carBluetoothAddress != null) {
                    // A linked car that didn't reconnect: maybe Bluetooth was off, maybe a
                    // lift from right next to the car. Don't stay silent on this alone.
                    PresenceAssessment(
                        Presence.UNCERTAIN, Confidence.MEDIUM,
                        reasons + "You drove off from the spot, but your phone didn't connect to your car.",
                    )
                } else {
                    PresenceAssessment(
                        Presence.DROVE_AWAY, Confidence.MEDIUM,
                        reasons + "A drive started at your parking spot and moved away.",
                    )
                }
            }
            if (startedAtSpot == false) {
                reasons += "You travelled in a vehicle that started away from your car (taxi, metro or a lift?)."
            }
        }

        // --- 4. No sign of the car moving -------------------------------------------------
        if (evidence.any { it is Signal.OnFoot } || movedAwaySince(parkedAt)) {
            reasons += "You walked away from the car and it hasn't been driven since."
        }
        if (reasons.isEmpty()) reasons += "Nothing suggests the car has moved."
        val confidence = if (spot != null || carBluetoothAddress != null) Confidence.MEDIUM else Confidence.LOW
        return PresenceAssessment(Presence.STILL_PARKED, confidence, reasons)
    }

    /**
     * Was the user at the parking spot just before this drive? True if a fix (or a geofence
     * re-entry) in the minutes before the drive puts them at the spot; false if they were seen
     * elsewhere; and if we have no recent data, whatever we last knew (default: never left).
     */
    private fun startedNearSpot(
        tripStart: Instant,
        spot: GeoPoint,
        fixes: List<Signal.Location>,
        evidence: List<Signal>,
    ): Boolean {
        val windowStart = tripStart.minus(config.originWindow)
        val recentFixes = fixes.filter { !it.at.isBefore(windowStart) && !it.at.isAfter(tripStart) }
        if (recentFixes.any { it.point.distanceTo(spot) <= config.startRadiusMeters }) return true
        if (evidence.any { it is Signal.GeofenceEntered && !it.at.isBefore(windowStart) && !it.at.isAfter(tripStart) }) {
            return true
        }
        if (recentFixes.isNotEmpty()) return false

        // Nothing recent: fall back to the latest thing we knew before the drive.
        val lastState = evidence
            .filter { it.at.isBefore(tripStart) }
            .lastOrNull {
                it is Signal.GeofenceExited || it is Signal.GeofenceEntered ||
                    (it is Signal.Location && it.accuracyMeters <= config.maxAccuracyMeters)
            }
        return when (lastState) {
            null -> true
            is Signal.GeofenceEntered -> true
            is Signal.GeofenceExited -> false
            is Signal.Location -> lastState.point.distanceTo(spot) <= config.startRadiusMeters
            else -> true
        }
    }
}

/** Activity recognition typically reports a drive this long after the wheels start turning. */
private val TRIP_DETECTION_LAG: Duration = Duration.ofMinutes(3)
