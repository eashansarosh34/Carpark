package com.carpark.core

import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** All UAE emirates use Gulf Standard Time (UTC+4, no daylight saving). */
val UAE_ZONE: ZoneId = ZoneId.of("Asia/Dubai")

enum class Emirate(val displayName: String) {
    DUBAI("Dubai"),
    ABU_DHABI("Abu Dhabi"),
    SHARJAH("Sharjah"),
}

/**
 * The tariff family of a parking spot. Each emirate names its zones differently, so we keep
 * the raw code the driver sees on the sign and derive the family from it.
 */
enum class ZoneCategory {
    /** Dubai roadside zones A and C (max 4 h). */
    DUBAI_ROADSIDE,

    /** Dubai plot zones B and D (max 24 h). */
    DUBAI_PLOT,

    /** Dubai premium zones (AP, BP, CP, DP, …). */
    DUBAI_PREMIUM,

    /** Dubai zone whose letter we don't recognise (new zones are added often, e.g. 622T). */
    DUBAI_OTHER,

    ABU_DHABI_STANDARD,
    ABU_DHABI_PREMIUM,

    /** Sharjah blue-sign zones: paid every day. */
    SHARJAH_BLUE,

    /** Sharjah yellow-sign zones: paid Saturday to Thursday. */
    SHARJAH_YELLOW,
}

/**
 * A parking zone as written on the street sign.
 *
 * Dubai: the zone code on the sign, e.g. "317A" or "365C".
 * Abu Dhabi: the code on the sign (optional) plus standard / premium.
 * Sharjah: the zone number (optional) plus blue / yellow sign.
 */
data class ParkingZone(
    val emirate: Emirate,
    val code: String,
    val category: ZoneCategory,
) {
    companion object {
        private val dubaiCode = Regex("^(\\d{2,4})\\s*([A-Z]{1,2})$")

        /** Parses a Dubai zone code such as "317A", "111ap" or "622T". */
        fun dubai(rawCode: String): ParkingZone {
            val code = rawCode.trim().uppercase().replace(" ", "")
            val match = dubaiCode.matchEntire(code)
            val letters = match?.groupValues?.get(2) ?: ""
            val category = when {
                letters.length == 2 && letters.endsWith("P") && letters[0] in 'A'..'D' -> ZoneCategory.DUBAI_PREMIUM
                letters == "A" || letters == "C" -> ZoneCategory.DUBAI_ROADSIDE
                letters == "B" || letters == "D" -> ZoneCategory.DUBAI_PLOT
                else -> ZoneCategory.DUBAI_OTHER
            }
            return ParkingZone(Emirate.DUBAI, code, category)
        }

        fun abuDhabi(code: String = "", premium: Boolean): ParkingZone = ParkingZone(
            Emirate.ABU_DHABI,
            code.trim().uppercase(),
            if (premium) ZoneCategory.ABU_DHABI_PREMIUM else ZoneCategory.ABU_DHABI_STANDARD,
        )

        fun sharjah(code: String = "", blueSign: Boolean): ParkingZone = ParkingZone(
            Emirate.SHARJAH,
            code.trim().uppercase(),
            if (blueSign) ZoneCategory.SHARJAH_BLUE else ZoneCategory.SHARJAH_YELLOW,
        )
    }
}

/**
 * The driver's number plate.
 *
 * @param source issuing emirate code used in parking SMS, e.g. "DXB", "AUH", "SHJ".
 * @param code the plate letter / number code, e.g. "A" in Dubai or "5" in Abu Dhabi. May be blank.
 * @param number the plate digits, e.g. "12345".
 */
data class Vehicle(
    val source: String,
    val code: String,
    val number: String,
    val nickname: String = "",
    /** MAC address of the car's Bluetooth head unit, if the user linked one. */
    val bluetoothAddress: String? = null,
    val bluetoothName: String? = null,
) {
    val plateLabel: String get() = listOf(source, code, number).filter { it.isNotBlank() }.joinToString(" ")
}

data class GeoPoint(val latitude: Double, val longitude: Double) {
    /** Great-circle distance in metres (haversine). */
    fun distanceTo(other: GeoPoint): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(other.latitude - latitude)
        val dLon = Math.toRadians(other.longitude - longitude)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(latitude)) * Math.cos(Math.toRadians(other.latitude)) *
            Math.sin(dLon / 2) * Math.sin(dLon / 2)
        return 2 * r * Math.asin(Math.min(1.0, Math.sqrt(a)))
    }
}

enum class SessionStatus { ACTIVE, ENDED }

enum class EndReason {
    /** The app detected that the car drove away. */
    DROVE_AWAY,

    /** The user said they had left. */
    USER_LEFT,

    /** Paid time ran out while parking was free anyway (night, Sunday, holiday). */
    FREE_TIME,

    /** Paid time expired and the user did not extend. */
    EXPIRED,
}

data class ParkingSession(
    val id: String,
    val zone: ParkingZone,
    val parkedAt: Instant,
    val paidUntil: Instant,
    val location: GeoPoint? = null,
    val status: SessionStatus = SessionStatus.ACTIVE,
    val extensions: Int = 0,
    /** True once a reminder or alarm fired for the current paid period. */
    val remindedForCurrentPeriod: Boolean = false,
    /** Number of times an alarm fired and the user then paid for more time. */
    val savedByAlarm: Int = 0,
    val endedAt: Instant? = null,
    val endReason: EndReason? = null,
) {
    val totalPaid: Duration get() = Duration.between(parkedAt, paidUntil)

    fun extend(by: Duration, afterAlarm: Boolean): ParkingSession = copy(
        paidUntil = paidUntil.plus(by),
        extensions = extensions + 1,
        savedByAlarm = savedByAlarm + if (afterAlarm && remindedForCurrentPeriod) 1 else 0,
        remindedForCurrentPeriod = false,
    )

    fun end(at: Instant, reason: EndReason): ParkingSession =
        copy(status = SessionStatus.ENDED, endedAt = at, endReason = reason)
}
