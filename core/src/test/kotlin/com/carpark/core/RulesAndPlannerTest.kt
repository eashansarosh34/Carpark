package com.carpark.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RulesAndPlannerTest {
    private fun dxb(text: String): Instant = LocalDateTime.parse(text).atZone(UAE_ZONE).toInstant()

    private val dubaiA = ParkingZone.dubai("317A")
    private val calendar = TariffCalendar()
    private val planner = ReminderPlanner(calendar)

    private val stillParked = PresenceAssessment(Presence.STILL_PARKED, Confidence.MEDIUM, listOf("walked away"))
    private val droveAway = PresenceAssessment(Presence.DROVE_AWAY, Confidence.HIGH, listOf("drove"))
    private val uncertain = PresenceAssessment(Presence.UNCERTAIN, Confidence.MEDIUM, listOf("?"))

    // 2026-12-07 is a Monday, 2026-12-06 a Sunday, 2026-12-11 a Friday.

    @Test
    fun `dubai zone codes map to tariff families`() {
        assertEquals(ZoneCategory.DUBAI_ROADSIDE, ParkingZone.dubai("317A").category)
        assertEquals(ZoneCategory.DUBAI_PLOT, ParkingZone.dubai("365 d").category)
        assertEquals(ZoneCategory.DUBAI_PREMIUM, ParkingZone.dubai("111ap").category)
        assertEquals(ZoneCategory.DUBAI_OTHER, ParkingZone.dubai("622T").category)
        assertEquals("365D", ParkingZone.dubai("365 d").code)
    }

    @Test
    fun `dubai is paid monday morning and free on sunday and at night`() {
        assertTrue(calendar.isPaid(dubaiA, dxb("2026-12-07T10:00")))
        assertFalse(calendar.isPaid(dubaiA, dxb("2026-12-06T10:00")), "Sunday")
        assertFalse(calendar.isPaid(dubaiA, dxb("2026-12-07T22:00")), "22:00 is free")
        assertFalse(calendar.isPaid(dubaiA, dxb("2026-12-07T07:59")))
        assertFalse(calendar.isPaid(dubaiA, dxb("2026-12-02T10:00")), "National Day")
    }

    @Test
    fun `user added holidays are free`() {
        val eid = LocalDate.of(2027, 3, 10)
        val withEid = TariffCalendar(setOf(eid))
        assertTrue(calendar.isPaid(dubaiA, dxb("2027-03-10T10:00")))
        assertFalse(withEid.isPaid(dubaiA, dxb("2027-03-10T10:00")))
    }

    @Test
    fun `abu dhabi is paid until midnight and sharjah yellow is free on friday`() {
        val ad = ParkingZone.abuDhabi(premium = false)
        assertTrue(calendar.isPaid(ad, dxb("2026-12-07T23:30")))
        assertFalse(calendar.isPaid(ad, dxb("2026-12-06T12:00")), "Sunday")
        val yellow = ParkingZone.sharjah(blueSign = false)
        val blue = ParkingZone.sharjah(blueSign = true)
        assertFalse(calendar.isPaid(yellow, dxb("2026-12-11T12:00")))
        assertTrue(calendar.isPaid(blue, dxb("2026-12-11T12:00")))
    }

    @Test
    fun `paid stretch end and next paid start`() {
        assertEquals(dxb("2026-12-07T22:00"), calendar.paidStretchEnd(dubaiA, dxb("2026-12-07T21:15")))
        assertNull(calendar.paidStretchEnd(dubaiA, dxb("2026-12-07T23:00")))
        // Saturday night -> Sunday free -> Monday 08:00
        assertEquals(dxb("2026-12-07T08:00"), calendar.nextPaidStart(dubaiA, dxb("2026-12-05T22:30")))
    }

    private fun session(parked: String, paidUntil: String, zone: ParkingZone = dubaiA) =
        ParkingSession("s1", zone, dxb(parked), dxb(paidUntil), GeoPoint(25.2, 55.27))

    @Test
    fun `schedule has precheck gentle and loud before expiry`() {
        val s = session("2026-12-07T10:00", "2026-12-07T11:00")
        val checks = planner.schedule(s, dxb("2026-12-07T10:00"))
        assertEquals(
            listOf(
                PlannedCheck(dxb("2026-12-07T10:45"), CheckKind.PRECHECK),
                PlannedCheck(dxb("2026-12-07T10:50"), CheckKind.GENTLE),
                PlannedCheck(dxb("2026-12-07T10:55"), CheckKind.LOUD),
            ),
            checks,
        )
    }

    @Test
    fun `ticket ending at 22_00 moves the deadline to 08_00 next paid day`() {
        val s = session("2026-12-05T21:00", "2026-12-05T22:00") // Saturday night
        val deadline = planner.deadline(s)!!
        assertEquals(dxb("2026-12-07T08:00"), deadline.at) // Sunday is free -> Monday
        assertTrue(deadline.resumesAfterFreePeriod)
        assertEquals(dxb("2026-12-07T07:55"), planner.schedule(s, dxb("2026-12-05T21:00")).last().at)
    }

    @Test
    fun `roadside zone at its 4 hour limit asks to move the car`() {
        val s = session("2026-12-07T10:00", "2026-12-07T14:00")
        assertEquals(ActionNeeded.MOVE_CAR, planner.deadline(s)!!.action)
        val plot = session("2026-12-07T10:00", "2026-12-07T14:00", ParkingZone.dubai("365D"))
        assertEquals(ActionNeeded.PAY_MORE, planner.deadline(plot)!!.action)
    }

    @Test
    fun `parking with little time left still gets an alarm`() {
        val s = session("2026-12-07T10:00", "2026-12-07T10:03")
        val checks = planner.schedule(s, dxb("2026-12-07T10:00"))
        assertEquals(CheckKind.LOUD, checks.single().kind)
    }

    @Test
    fun `decisions follow presence`() {
        val s = session("2026-12-07T10:00", "2026-12-07T11:00")
        val now = dxb("2026-12-07T10:55")
        val silent = planner.decide(s, CheckKind.LOUD, droveAway, now)
        assertIs<Decision.StaySilent>(silent)
        assertEquals(EndReason.DROVE_AWAY, silent.endReason)

        val loud = planner.decide(s, CheckKind.LOUD, stillParked, now)
        assertIs<Decision.Alert>(loud)
        assertTrue(loud.loud)

        assertIs<Decision.Alert>(planner.decide(s, CheckKind.LOUD, uncertain, now))
        assertEquals(Decision.KeepWatching, planner.decide(s, CheckKind.PRECHECK, stillParked, now))
        assertFalse((planner.decide(s, CheckKind.GENTLE, stillParked, now) as Decision.Alert).loud)
    }

    @Test
    fun `strict mode needs high confidence to stay silent`() {
        val strict = ReminderPlanner(calendar, ReminderSettings(strictMode = true))
        val s = session("2026-12-07T10:00", "2026-12-07T11:00")
        val medium = PresenceAssessment(Presence.DROVE_AWAY, Confidence.MEDIUM, listOf("trip"))
        assertIs<Decision.Alert>(strict.decide(s, CheckKind.LOUD, medium, dxb("2026-12-07T10:55")))
        assertIs<Decision.StaySilent>(planner.decide(s, CheckKind.LOUD, medium, dxb("2026-12-07T10:55")))
    }

    @Test
    fun `gives up after the grace period`() {
        val s = session("2026-12-07T10:00", "2026-12-07T11:00")
        val d = planner.decide(s, CheckKind.LOUD, stillParked, dxb("2026-12-07T11:20"))
        assertEquals(EndReason.EXPIRED, (d as Decision.StaySilent).endReason)
    }

    @Test
    fun `extending after an alarm counts as a fine avoided`() {
        val s = session("2026-12-07T10:00", "2026-12-07T11:00").copy(remindedForCurrentPeriod = true)
        val extended = s.extend(Duration.ofHours(1), afterAlarm = true)
        assertEquals(dxb("2026-12-07T12:00"), extended.paidUntil)
        assertEquals(1, extended.savedByAlarm)
        assertFalse(extended.remindedForCurrentPeriod)
        val summary = Savings.summarize(listOf(extended))
        assertEquals(1, summary.finesAvoided)
        assertEquals(150, summary.aedSaved)
    }

    @Test
    fun `sms drafts per emirate`() {
        val dubaiCar = Vehicle("DXB", "A", "12345")
        assertEquals(SmsDraft("7275", "A12345 317A 2"), SmsComposer.start(dubaiCar, dubaiA, 2))
        val adCar = Vehicle("AUH", "5", "12345")
        assertEquals(SmsDraft("3009", "AUH5 12345 S 2"), SmsComposer.start(adCar, ParkingZone.abuDhabi(premium = false), 2))
        val shjCar = Vehicle("SHJ", "", "12345")
        assertEquals(SmsDraft("5566", "SHJ 12345 1"), SmsComposer.start(shjCar, ParkingZone.sharjah(blueSign = true), 1))
        assertEquals(SmsDraft("7275", "Y"), SmsComposer.extend(Emirate.DUBAI))
        assertEquals(SmsDraft("3009", "E"), SmsComposer.extend(Emirate.ABU_DHABI))
    }
}
