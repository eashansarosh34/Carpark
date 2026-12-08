package com.carpark.core

import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * A daily stretch of paid parking, e.g. 08:00–22:00 Monday to Saturday.
 * Minutes are counted from local midnight; [endMinute] = 1440 means "until midnight".
 */
data class PaidWindow(val days: Set<DayOfWeek>, val startMinute: Int, val endMinute: Int) {
    init {
        require(startMinute in 0 until endMinute && endMinute <= 24 * 60)
    }
}

data class ZoneRules(
    val paidWindows: List<PaidWindow>,
    /** Longest stay allowed in one go, or null if not limited (or unknown). */
    val maxStay: Duration?,
    val freeOnPublicHolidays: Boolean = true,
    /** Typical fine for an unpaid or expired ticket, used for the "money saved" counter. */
    val typicalFineAed: Int,
)

/** How to pay by SMS in an emirate. */
data class SmsChannel(val number: String, val extendKeyword: String)

private fun hm(h: Int, m: Int = 0) = h * 60 + m
private val MON_SAT = setOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY)
private val SAT_THU = setOf(SATURDAY, SUNDAY, MONDAY, TUESDAY, WEDNESDAY, THURSDAY)
private val EVERY_DAY = DayOfWeek.entries.toSet()

/**
 * Public parking rules per emirate, collected December 2026 (see docs/RESEARCH.md).
 * Operators change these often; the app lets users override holidays and the rules are kept
 * in one place so they are easy to update. Values marked VERIFY had conflicting sources.
 */
object UaeParkingRules {

    fun sms(emirate: Emirate): SmsChannel = when (emirate) {
        // Parkin: send "Y" to 7275 to extend by one hour; each SMS costs 30 fils.
        Emirate.DUBAI -> SmsChannel(number = "7275", extendKeyword = "Y")
        // Mawaqif: send "E" to 3009 to extend (some sources say "T").
        Emirate.ABU_DHABI -> SmsChannel(number = "3009", extendKeyword = "E")
        // Sharjah Municipality: reply "Y" to 5566 to extend by one hour.
        Emirate.SHARJAH -> SmsChannel(number = "5566", extendKeyword = "Y")
    }

    fun forZone(zone: ParkingZone): ZoneRules = when (zone.category) {
        // Dubai (Parkin): paid Mon–Sat 08:00–22:00, free on Sundays and public holidays.
        ZoneCategory.DUBAI_ROADSIDE -> ZoneRules(
            listOf(PaidWindow(MON_SAT, hm(8), hm(22))), Duration.ofHours(4), typicalFineAed = 150,
        )
        ZoneCategory.DUBAI_PLOT -> ZoneRules(
            listOf(PaidWindow(MON_SAT, hm(8), hm(22))), Duration.ofHours(24), typicalFineAed = 150,
        )
        ZoneCategory.DUBAI_PREMIUM -> ZoneRules(
            listOf(PaidWindow(MON_SAT, hm(8), hm(22))), Duration.ofHours(4), typicalFineAed = 150,
        )
        ZoneCategory.DUBAI_OTHER -> ZoneRules(
            listOf(PaidWindow(MON_SAT, hm(8), hm(22))), null, typicalFineAed = 150,
        )
        // Abu Dhabi (Mawaqif): paid Mon–Sat 08:00–24:00, free Sundays and public holidays.
        ZoneCategory.ABU_DHABI_STANDARD -> ZoneRules(
            listOf(PaidWindow(MON_SAT, hm(8), hm(24))), Duration.ofHours(24), typicalFineAed = 200, // VERIFY fine
        )
        ZoneCategory.ABU_DHABI_PREMIUM -> ZoneRules(
            listOf(PaidWindow(MON_SAT, hm(8), hm(24))), Duration.ofHours(4), typicalFineAed = 200, // VERIFY fine
        )
        // Sharjah: since July 2026 paid 08:00–24:00. Blue signs every day, yellow signs Sat–Thu. VERIFY
        ZoneCategory.SHARJAH_BLUE -> ZoneRules(
            listOf(PaidWindow(EVERY_DAY, hm(8), hm(24))), null, typicalFineAed = 100,
        )
        ZoneCategory.SHARJAH_YELLOW -> ZoneRules(
            listOf(PaidWindow(SAT_THU, hm(8), hm(24))), null, typicalFineAed = 100,
        )
    }

    /** Public holidays with fixed Gregorian dates. Islamic holidays move every year and are added by the user. */
    fun fixedHolidays(year: Int): Set<LocalDate> = setOf(
        LocalDate.of(year, 1, 1), // New Year's Day
        LocalDate.of(year, 12, 2), // National Day (Eid Al Etihad)
        LocalDate.of(year, 12, 3),
    )
}

/**
 * Answers "is parking chargeable right now?" for a zone, taking public holidays into account.
 */
class TariffCalendar(
    private val extraHolidays: Set<LocalDate> = emptySet(),
    private val rulesFor: (ParkingZone) -> ZoneRules = UaeParkingRules::forZone,
) {
    private fun isHoliday(date: LocalDate) =
        date in extraHolidays || date in UaeParkingRules.fixedHolidays(date.year)

    private fun windowsOn(zone: ParkingZone, date: LocalDate): List<IntRange> {
        val rules = rulesFor(zone)
        if (rules.freeOnPublicHolidays && isHoliday(date)) return emptyList()
        return rules.paidWindows
            .filter { date.dayOfWeek in it.days }
            .map { it.startMinute until it.endMinute }
    }

    fun isPaid(zone: ParkingZone, at: Instant): Boolean {
        val local = LocalDateTime.ofInstant(at, UAE_ZONE)
        val minute = local.hour * 60 + local.minute
        return windowsOn(zone, local.toLocalDate()).any { minute in it }
    }

    /**
     * If parking is chargeable at [at], the moment the current paid stretch ends
     * (e.g. 22:00 in Dubai). Null when parking is free at [at].
     */
    fun paidStretchEnd(zone: ParkingZone, at: Instant): Instant? {
        val local = LocalDateTime.ofInstant(at, UAE_ZONE)
        val minute = local.hour * 60 + local.minute
        val window = windowsOn(zone, local.toLocalDate()).firstOrNull { minute in it } ?: return null
        val end = local.toLocalDate().atStartOfDay().plusMinutes(window.last + 1L)
        return end.atZone(UAE_ZONE).toInstant()
    }

    /** The next moment (at or after [from]) when parking becomes chargeable, searching up to 14 days ahead. */
    fun nextPaidStart(zone: ParkingZone, from: Instant): Instant? {
        if (isPaid(zone, from)) return from
        val start = LocalDateTime.ofInstant(from, UAE_ZONE)
        for (dayOffset in 0..14) {
            val date = start.toLocalDate().plusDays(dayOffset.toLong())
            for (window in windowsOn(zone, date).sortedBy { it.first }) {
                val candidate = date.atStartOfDay().plusMinutes(window.first.toLong())
                if (!candidate.isBefore(start)) return candidate.atZone(UAE_ZONE).toInstant()
            }
        }
        return null
    }

    fun rules(zone: ParkingZone): ZoneRules = rulesFor(zone)
}
