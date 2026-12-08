package com.carpark.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CarPresenceEngineTest {
    private val engine = CarPresenceEngine()
    private val spot = GeoPoint(25.2048, 55.2708) // Downtown Dubai
    private val nearSpot = GeoPoint(25.2049, 55.2709) // ~15 m away
    private val mall = GeoPoint(25.1972, 55.2744) // ~900 m away
    private val farAway = GeoPoint(25.0800, 55.1400) // Dubai Marina, ~19 km
    private val car = "00:11:22:33:44:55"
    private val parkedAt = Instant.parse("2026-12-07T06:00:00Z") // 10:00 Dubai, Monday

    private fun t(min: Long) = parkedAt.plusSeconds(min * 60)
    private fun fix(p: GeoPoint, min: Long) = Signal.Location(p, 20f, t(min))

    @Test
    fun `reconnecting to the car and driving off means drove away`() {
        val result = engine.assess(
            spot, parkedAt, car,
            listOf(
                Signal.OnFoot(t(2)),
                fix(mall, 10),
                fix(nearSpot, 40),
                Signal.BluetoothConnected(car, t(42)),
                Signal.VehicleEntered(t(44)),
                fix(farAway, 50),
            ),
        )
        assertEquals(Presence.DROVE_AWAY, result.presence)
        assertEquals(Confidence.HIGH, result.confidence)
        assertTrue(result.safeToStaySilent)
    }

    @Test
    fun `walking to the mall leaves the car parked`() {
        val result = engine.assess(
            spot, parkedAt, car,
            listOf(Signal.OnFoot(t(1)), Signal.GeofenceExited(t(5)), fix(mall, 10), fix(mall, 50)),
        )
        assertEquals(Presence.STILL_PARKED, result.presence)
        assertFalse(result.safeToStaySilent)
    }

    @Test
    fun `taking a taxi from the mall does not count as the car leaving`() {
        val result = engine.assess(
            spot, parkedAt, null,
            listOf(
                Signal.OnFoot(t(1)),
                Signal.GeofenceExited(t(5)),
                fix(mall, 20),
                Signal.VehicleEntered(t(30)),
                fix(farAway, 45),
            ),
        )
        assertEquals(Presence.STILL_PARKED, result.presence)
        assertTrue(result.reasons.any { "taxi" in it })
    }

    @Test
    fun `sitting in the parked car with the engine on is still parked`() {
        val result = engine.assess(
            spot, parkedAt, car,
            listOf(Signal.BluetoothConnected(car, t(30)), fix(nearSpot, 31)),
        )
        assertEquals(Presence.STILL_PARKED, result.presence)
    }

    @Test
    fun `bluetooth flicker right after parking is ignored`() {
        val result = engine.assess(
            spot, parkedAt, car,
            listOf(Signal.BluetoothConnected(car, parkedAt.plusSeconds(20)), fix(mall, 10)),
        )
        assertEquals(Presence.STILL_PARKED, result.presence)
    }

    @Test
    fun `without bluetooth a drive that starts at the spot means drove away`() {
        val result = engine.assess(
            spot, parkedAt, null,
            listOf(
                fix(mall, 10),
                Signal.GeofenceEntered(t(38)),
                fix(nearSpot, 39),
                Signal.VehicleEntered(t(42)),
                Signal.GeofenceExited(t(41)),
                fix(farAway, 50),
            ),
        )
        assertEquals(Presence.DROVE_AWAY, result.presence)
        assertEquals(Confidence.MEDIUM, result.confidence)
        assertTrue(result.safeToStaySilent)
    }

    @Test
    fun `drive from the spot without the linked car connecting is uncertain so we still remind`() {
        val result = engine.assess(
            spot, parkedAt, car,
            listOf(fix(nearSpot, 39), Signal.VehicleEntered(t(42)), fix(farAway, 50)),
        )
        assertEquals(Presence.UNCERTAIN, result.presence)
        assertFalse(result.safeToStaySilent)
    }

    @Test
    fun `user saying they left always wins`() {
        val result = engine.assess(spot, parkedAt, car, listOf(fix(mall, 5), Signal.UserSaidLeft(t(20))))
        assertEquals(Presence.DROVE_AWAY, result.presence)
        assertEquals(Confidence.HIGH, result.confidence)
    }

    @Test
    fun `user saying still parked overrides earlier departure evidence`() {
        val result = engine.assess(
            spot, parkedAt, null,
            listOf(
                fix(nearSpot, 39), Signal.VehicleEntered(t(42)), fix(farAway, 50),
                Signal.UserSaidStillParked(t(51)),
            ),
        )
        assertEquals(Presence.STILL_PARKED, result.presence)
    }

    @Test
    fun `signals from before parking are ignored`() {
        val result = engine.assess(
            spot, parkedAt, car,
            listOf(Signal.BluetoothConnected(car, parkedAt.minusSeconds(600)), Signal.VehicleEntered(parkedAt.minusSeconds(500))),
        )
        assertEquals(Presence.STILL_PARKED, result.presence)
    }

    @Test
    fun `inaccurate fixes are ignored`() {
        val result = engine.assess(
            spot, parkedAt, car,
            listOf(Signal.BluetoothConnected(car, t(30)), Signal.Location(farAway, 2000f, t(31))),
        )
        assertEquals(Presence.UNCERTAIN, result.presence)
        assertFalse(result.safeToStaySilent)
    }

    @Test
    fun `distance helper is sane`() {
        val d = spot.distanceTo(mall)
        assertTrue(d in 800.0..1100.0, "was $d")
    }
}
