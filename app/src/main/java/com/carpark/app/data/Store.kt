package com.carpark.app.data

import android.content.Context
import android.content.SharedPreferences
import com.carpark.core.EndReason
import com.carpark.core.GeoPoint
import com.carpark.core.ParkingSession
import com.carpark.core.ParkingZone
import com.carpark.core.ReminderSettings
import com.carpark.core.SessionStatus
import com.carpark.core.Signal
import com.carpark.core.Vehicle
import com.carpark.core.ZoneCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class AppSettings(
    val gentleLeadMinutes: Int = 10,
    val loudLeadMinutes: Int = 5,
    val strictMode: Boolean = false,
    /** Package of the app the user pays with (Parkin, Darb, …). Picked from installed apps. */
    val paymentAppPackage: String? = null,
    val paymentAppLabel: String? = null,
    /** Ask "did you just park?" when the phone disconnects from the car. */
    val detectParking: Boolean = true,
    /** Public holidays the user added (Eid etc.). */
    val holidays: Set<LocalDate> = emptySet(),
    val lastZone: ParkingZone = ParkingZone.dubai("317A"),
) {
    fun reminderSettings() = ReminderSettings(
        precheckLead = Duration.ofMinutes((gentleLeadMinutes + 5).toLong()),
        gentleLead = Duration.ofMinutes(gentleLeadMinutes.toLong()),
        loudLead = Duration.ofMinutes(loudLeadMinutes.toLong()),
        strictMode = strictMode,
    )
}

/**
 * Everything stays on the phone (SharedPreferences + JSON). No account, no server, no tracking.
 */
class Store private constructor(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("carpark", Context.MODE_PRIVATE)

    private val _session = MutableStateFlow(loadSession())
    val session: StateFlow<ParkingSession?> = _session

    private val _vehicle = MutableStateFlow(loadVehicle())
    val vehicle: StateFlow<Vehicle?> = _vehicle

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings

    private val _history = MutableStateFlow(loadHistory())
    val history: StateFlow<List<ParkingSession>> = _history

    // --- session ---------------------------------------------------------------------------

    fun newSessionId(): String = UUID.randomUUID().toString()

    @Synchronized
    fun saveSession(session: ParkingSession?) {
        if (session != null && session.status == SessionStatus.ENDED) {
            val history = (listOf(session) + _history.value.filter { it.id != session.id }).take(200)
            prefs.edit()
                .putString(K_HISTORY, JSONArray(history.map { sessionToJson(it) }).toString())
                .remove(K_SESSION)
                .remove(K_SIGNALS)
                .apply()
            _history.value = history
            _session.value = null
            return
        }
        prefs.edit().apply {
            if (session == null) remove(K_SESSION).remove(K_SIGNALS) else putString(K_SESSION, sessionToJson(session).toString())
        }.apply()
        _session.value = session
    }

    // --- signals (only kept while a session is active) -------------------------------------

    @Synchronized
    fun addSignal(signal: Signal) {
        val list = loadSignals().toMutableList()
        list += signal
        val trimmed = list.takeLast(MAX_SIGNALS)
        prefs.edit().putString(K_SIGNALS, JSONArray(trimmed.mapNotNull { signalToJson(it) }).toString()).apply()
    }

    fun signals(): List<Signal> = loadSignals()

    // --- vehicle & settings ---------------------------------------------------------------

    fun saveVehicle(vehicle: Vehicle) {
        val o = JSONObject()
            .put("source", vehicle.source).put("code", vehicle.code).put("number", vehicle.number)
            .put("nickname", vehicle.nickname)
            .put("btAddress", vehicle.bluetoothAddress ?: JSONObject.NULL)
            .put("btName", vehicle.bluetoothName ?: JSONObject.NULL)
        prefs.edit().putString(K_VEHICLE, o.toString()).apply()
        _vehicle.value = vehicle
    }

    fun saveSettings(settings: AppSettings) {
        val o = JSONObject()
            .put("gentle", settings.gentleLeadMinutes)
            .put("loud", settings.loudLeadMinutes)
            .put("strict", settings.strictMode)
            .put("payPkg", settings.paymentAppPackage ?: JSONObject.NULL)
            .put("payLabel", settings.paymentAppLabel ?: JSONObject.NULL)
            .put("detect", settings.detectParking)
            .put("holidays", JSONArray(settings.holidays.map { it.toString() }))
            .put("lastZone", zoneToJson(settings.lastZone))
        prefs.edit().putString(K_SETTINGS, o.toString()).apply()
        _settings.value = settings
    }

    /** Where the phone last disconnected from the car: used by "did you just park?". */
    fun savePendingPark(point: GeoPoint?, at: Instant) {
        prefs.edit()
            .putString(K_PENDING, JSONObject().put("at", at.toEpochMilli()).put("loc", pointToJson(point)).toString())
            .apply()
    }

    fun pendingPark(): Pair<GeoPoint?, Instant>? = prefs.getString(K_PENDING, null)?.let {
        val o = JSONObject(it)
        jsonToPoint(o.optJSONObject("loc")) to Instant.ofEpochMilli(o.getLong("at"))
    }

    fun clearPendingPark() = prefs.edit().remove(K_PENDING).apply()

    // --- loading --------------------------------------------------------------------------

    private fun loadSession(): ParkingSession? =
        prefs.getString(K_SESSION, null)?.let { runCatching { jsonToSession(JSONObject(it)) }.getOrNull() }

    private fun loadHistory(): List<ParkingSession> =
        prefs.getString(K_HISTORY, null)?.let { raw ->
            runCatching {
                val a = JSONArray(raw)
                (0 until a.length()).mapNotNull { runCatching { jsonToSession(a.getJSONObject(it)) }.getOrNull() }
            }.getOrNull()
        } ?: emptyList()

    private fun loadSignals(): List<Signal> =
        prefs.getString(K_SIGNALS, null)?.let { raw ->
            runCatching {
                val a = JSONArray(raw)
                (0 until a.length()).mapNotNull { jsonToSignal(a.getJSONObject(it)) }
            }.getOrNull()
        } ?: emptyList()

    private fun loadVehicle(): Vehicle? = prefs.getString(K_VEHICLE, null)?.let {
        val o = JSONObject(it)
        Vehicle(
            source = o.optString("source"), code = o.optString("code"), number = o.optString("number"),
            nickname = o.optString("nickname"),
            bluetoothAddress = o.optStringOrNull("btAddress"), bluetoothName = o.optStringOrNull("btName"),
        )
    }

    private fun loadSettings(): AppSettings = prefs.getString(K_SETTINGS, null)?.let { raw ->
        runCatching {
            val o = JSONObject(raw)
            val h = o.optJSONArray("holidays") ?: JSONArray()
            AppSettings(
                gentleLeadMinutes = o.optInt("gentle", 10),
                loudLeadMinutes = o.optInt("loud", 5),
                strictMode = o.optBoolean("strict", false),
                paymentAppPackage = o.optStringOrNull("payPkg"),
                paymentAppLabel = o.optStringOrNull("payLabel"),
                detectParking = o.optBoolean("detect", true),
                holidays = (0 until h.length()).map { LocalDate.parse(h.getString(it)) }.toSet(),
                lastZone = o.optJSONObject("lastZone")?.let { jsonToZone(it) } ?: AppSettings().lastZone,
            )
        }.getOrNull()
    } ?: AppSettings()

    companion object {
        private const val K_SESSION = "session"
        private const val K_SIGNALS = "signals"
        private const val K_HISTORY = "history"
        private const val K_VEHICLE = "vehicle"
        private const val K_SETTINGS = "settings"
        private const val K_PENDING = "pendingPark"
        private const val MAX_SIGNALS = 400

        @Volatile private var instance: Store? = null

        fun get(context: Context): Store =
            instance ?: synchronized(this) { instance ?: Store(context).also { instance = it } }

        internal fun resetForTests() {
            instance = null
        }

        // --- JSON mapping -----------------------------------------------------------------

        private fun JSONObject.optStringOrNull(key: String): String? =
            if (isNull(key) || !has(key)) null else optString(key).takeIf { it.isNotEmpty() }

        fun pointToJson(p: GeoPoint?): Any = p?.let { JSONObject().put("lat", it.latitude).put("lon", it.longitude) } ?: JSONObject.NULL

        fun jsonToPoint(o: JSONObject?): GeoPoint? = o?.let { GeoPoint(it.getDouble("lat"), it.getDouble("lon")) }

        fun zoneToJson(z: ParkingZone): JSONObject =
            JSONObject().put("emirate", z.emirate.name).put("code", z.code).put("category", z.category.name)

        fun jsonToZone(o: JSONObject): ParkingZone = ParkingZone(
            com.carpark.core.Emirate.valueOf(o.getString("emirate")),
            o.optString("code"),
            ZoneCategory.valueOf(o.getString("category")),
        )

        fun sessionToJson(s: ParkingSession): JSONObject = JSONObject()
            .put("id", s.id)
            .put("zone", zoneToJson(s.zone))
            .put("parkedAt", s.parkedAt.toEpochMilli())
            .put("paidUntil", s.paidUntil.toEpochMilli())
            .put("loc", pointToJson(s.location))
            .put("status", s.status.name)
            .put("ext", s.extensions)
            .put("reminded", s.remindedForCurrentPeriod)
            .put("saved", s.savedByAlarm)
            .put("endedAt", s.endedAt?.toEpochMilli() ?: JSONObject.NULL)
            .put("endReason", s.endReason?.name ?: JSONObject.NULL)

        fun jsonToSession(o: JSONObject): ParkingSession = ParkingSession(
            id = o.getString("id"),
            zone = jsonToZone(o.getJSONObject("zone")),
            parkedAt = Instant.ofEpochMilli(o.getLong("parkedAt")),
            paidUntil = Instant.ofEpochMilli(o.getLong("paidUntil")),
            location = jsonToPoint(o.optJSONObject("loc")),
            status = SessionStatus.valueOf(o.getString("status")),
            extensions = o.optInt("ext"),
            remindedForCurrentPeriod = o.optBoolean("reminded"),
            savedByAlarm = o.optInt("saved"),
            endedAt = if (o.isNull("endedAt")) null else Instant.ofEpochMilli(o.getLong("endedAt")),
            endReason = o.optStringOrNull("endReason")?.let { EndReason.valueOf(it) },
        )

        fun signalToJson(s: Signal): JSONObject? {
            val o = JSONObject().put("at", s.at.toEpochMilli())
            when (s) {
                is Signal.BluetoothConnected -> o.put("t", "btc").put("addr", s.address)
                is Signal.BluetoothDisconnected -> o.put("t", "btd").put("addr", s.address)
                is Signal.VehicleEntered -> o.put("t", "ve")
                is Signal.VehicleExited -> o.put("t", "vx")
                is Signal.OnFoot -> o.put("t", "foot")
                is Signal.Location -> o.put("t", "loc").put("p", pointToJson(s.point)).put("acc", s.accuracyMeters.toDouble())
                is Signal.GeofenceExited -> o.put("t", "gx")
                is Signal.GeofenceEntered -> o.put("t", "ge")
                is Signal.UserSaidLeft -> o.put("t", "left")
                is Signal.UserSaidStillParked -> o.put("t", "here")
            }
            return o
        }

        fun jsonToSignal(o: JSONObject): Signal? {
            val at = Instant.ofEpochMilli(o.getLong("at"))
            return when (o.getString("t")) {
                "btc" -> Signal.BluetoothConnected(o.getString("addr"), at)
                "btd" -> Signal.BluetoothDisconnected(o.getString("addr"), at)
                "ve" -> Signal.VehicleEntered(at)
                "vx" -> Signal.VehicleExited(at)
                "foot" -> Signal.OnFoot(at)
                "loc" -> jsonToPoint(o.optJSONObject("p"))?.let { Signal.Location(it, o.getDouble("acc").toFloat(), at) }
                "gx" -> Signal.GeofenceExited(at)
                "ge" -> Signal.GeofenceEntered(at)
                "left" -> Signal.UserSaidLeft(at)
                "here" -> Signal.UserSaidStillParked(at)
                else -> null
            }
        }
    }
}
