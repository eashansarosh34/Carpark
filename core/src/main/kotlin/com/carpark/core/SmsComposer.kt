package com.carpark.core

/** A ready-to-send parking SMS. The app opens it in the SMS app; the user only taps Send. */
data class SmsDraft(val number: String, val body: String)

/**
 * Builds the parking SMS for each emirate.
 *
 * Formats (collected December 2026, see docs/RESEARCH.md):
 *  - Dubai 7275:     "<plate code><plate number> <zone> <hours>"   e.g. "A12345 317A 2"
 *  - Abu Dhabi 3009: "<source><plate code> <plate number> <S|P> <hours>" e.g. "AUH5 12345 S 2"
 *  - Sharjah 5566:   "<source> <plate number> <hours>"               e.g. "SHJ 12345 1"
 * Extending: reply with the emirate's keyword (Y / E / Y) before the ticket expires.
 */
object SmsComposer {

    fun start(vehicle: Vehicle, zone: ParkingZone, hours: Int): SmsDraft {
        require(hours in 1..24) { "hours must be between 1 and 24" }
        val channel = UaeParkingRules.sms(zone.emirate)
        val plateCode = vehicle.code.trim().uppercase()
        val number = vehicle.number.trim()
        val source = vehicle.source.trim().uppercase()
        val body = when (zone.emirate) {
            Emirate.DUBAI -> {
                val plate = if (source.isEmpty() || source == "DXB") "$plateCode$number" else "$source $plateCode$number"
                "$plate ${zone.code} $hours"
            }
            Emirate.ABU_DHABI -> {
                val type = if (zone.category == ZoneCategory.ABU_DHABI_PREMIUM) "P" else "S"
                "${source.ifEmpty { "AUH" }}$plateCode $number $type $hours"
            }
            Emirate.SHARJAH -> "${source.ifEmpty { "SHJ" }} $number $hours"
        }
        return SmsDraft(channel.number, body.replace(Regex("\\s+"), " ").trim())
    }

    /** One more hour on the ticket that is already running. */
    fun extend(emirate: Emirate): SmsDraft {
        val channel = UaeParkingRules.sms(emirate)
        return SmsDraft(channel.number, channel.extendKeyword)
    }
}
