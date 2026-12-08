package com.carpark.core

import java.time.Duration
import java.time.Instant

data class ReminderSettings(
    /** A quiet check: refresh location and decide whether to bother the user at all. */
    val precheckLead: Duration = Duration.ofMinutes(15),
    /** A normal notification with "Pay" / "I've left" buttons. */
    val gentleLead: Duration = Duration.ofMinutes(10),
    /** The loud, full-screen alarm that rings until dismissed. */
    val loudLead: Duration = Duration.ofMinutes(5),
    /** How long after the deadline we keep trying before giving up. */
    val graceAfterDeadline: Duration = Duration.ofMinutes(10),
    /** Only stay silent when we're highly confident the car left. */
    val strictMode: Boolean = false,
) {
    init {
        require(precheckLead >= gentleLead && gentleLead >= loudLead && !loudLead.isNegative)
    }
}

enum class CheckKind { PRECHECK, GENTLE, LOUD }

data class PlannedCheck(val at: Instant, val kind: CheckKind)

/** What the driver has to do before [Deadline.at]. */
enum class ActionNeeded {
    /** Buy more time (SMS "Y", the Parkin / Darb app, a meter). */
    PAY_MORE,

    /** The zone's maximum stay will be reached: paying again isn't allowed, the car must move. */
    MOVE_CAR,
}

data class Deadline(
    val at: Instant,
    val action: ActionNeeded,
    /** True when the ticket ends in free time and paid parking restarts later (e.g. 08:00 tomorrow). */
    val resumesAfterFreePeriod: Boolean,
)

sealed interface Decision {
    /** Do nothing visible. If [endReason] is set, the session is over. */
    data class StaySilent(val endReason: EndReason?, val why: String) : Decision

    /** Precheck passed: keep the session, refresh sensors, wait for the next check. */
    data object KeepWatching : Decision

    data class Alert(
        val loud: Boolean,
        val deadline: Deadline,
        val assessment: PresenceAssessment,
    ) : Decision
}

/**
 * Turns a parking session into a schedule of checks, and decides at each check whether to stay
 * quiet, show a notification, or ring the alarm.
 */
class ReminderPlanner(
    private val calendar: TariffCalendar = TariffCalendar(),
    private val settings: ReminderSettings = ReminderSettings(),
) {

    /**
     * When does the driver next need to act? Normally when the ticket expires. If it expires in free
     * time (Sunday, after 22:00, a holiday), the next deadline is when paid parking starts again.
     */
    fun deadline(session: ParkingSession): Deadline? {
        val zone = session.zone
        val rules = calendar.rules(zone)
        if (calendar.isPaid(zone, session.paidUntil)) {
            val maxStay = rules.maxStay
            val action = if (maxStay != null && Duration.between(session.parkedAt, session.paidUntil) >= maxStay) {
                ActionNeeded.MOVE_CAR
            } else {
                ActionNeeded.PAY_MORE
            }
            return Deadline(session.paidUntil, action, resumesAfterFreePeriod = false)
        }
        val restart = calendar.nextPaidStart(zone, session.paidUntil) ?: return null
        return Deadline(restart, ActionNeeded.PAY_MORE, resumesAfterFreePeriod = true)
    }

    /** All future checks for this session, earliest first. */
    fun schedule(session: ParkingSession, now: Instant): List<PlannedCheck> {
        if (session.status != SessionStatus.ACTIVE) return emptyList()
        val deadline = deadline(session) ?: return emptyList()
        val checks = listOf(
            PlannedCheck(deadline.at.minus(settings.precheckLead), CheckKind.PRECHECK),
            PlannedCheck(deadline.at.minus(settings.gentleLead), CheckKind.GENTLE),
            PlannedCheck(deadline.at.minus(settings.loudLead), CheckKind.LOUD),
        )
        val future = checks.filter { it.at.isAfter(now) }
        // Parked with less time left than the leads? Make sure the alarm still happens.
        if (future.none { it.kind == CheckKind.LOUD } && now.isBefore(deadline.at.plus(settings.graceAfterDeadline))) {
            return future + PlannedCheck(now.plusSeconds(5), CheckKind.LOUD)
        }
        return future
    }

    fun decide(
        session: ParkingSession,
        kind: CheckKind,
        assessment: PresenceAssessment,
        now: Instant,
    ): Decision {
        if (session.status != SessionStatus.ACTIVE) {
            return Decision.StaySilent(null, "Session already ended.")
        }
        val deadline = deadline(session)
            ?: return Decision.StaySilent(EndReason.FREE_TIME, "No paid parking ahead for this zone.")

        val leftWithConfidence = if (settings.strictMode) {
            assessment.presence == Presence.DROVE_AWAY && assessment.confidence == Confidence.HIGH
        } else {
            assessment.safeToStaySilent
        }
        if (leftWithConfidence) {
            return Decision.StaySilent(EndReason.DROVE_AWAY, assessment.reasons.lastOrNull() ?: "Car left.")
        }
        if (now.isAfter(deadline.at.plus(settings.graceAfterDeadline))) {
            return Decision.StaySilent(EndReason.EXPIRED, "Deadline passed without payment.")
        }
        return when (kind) {
            CheckKind.PRECHECK -> Decision.KeepWatching
            CheckKind.GENTLE -> Decision.Alert(loud = false, deadline = deadline, assessment = assessment)
            CheckKind.LOUD -> Decision.Alert(loud = true, deadline = deadline, assessment = assessment)
        }
    }
}

/** "You've avoided 4 fines — about AED 600 saved." */
object Savings {
    data class Summary(val finesAvoided: Int, val aedSaved: Int, val sessions: Int, val autoEndedSessions: Int)

    fun summarize(sessions: List<ParkingSession>): Summary {
        var fines = 0
        var aed = 0
        for (s in sessions) {
            fines += s.savedByAlarm
            aed += s.savedByAlarm * UaeParkingRules.forZone(s.zone).typicalFineAed
        }
        return Summary(
            finesAvoided = fines,
            aedSaved = aed,
            sessions = sessions.size,
            autoEndedSessions = sessions.count { it.endReason == EndReason.DROVE_AWAY },
        )
    }
}
