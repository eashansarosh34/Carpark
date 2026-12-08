package com.carpark.app.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.carpark.app.Brain
import com.carpark.core.GeoPoint
import com.carpark.core.Signal
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.DetectedActivity
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

private const val TAG = "CarparkSensors"
private const val GEOFENCE_ID = "parking-spot"
private const val GEOFENCE_RADIUS_M = 150f

/** Scope for short background work started from broadcast receivers (with goAsync). */
val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

fun Context.has(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

fun BroadcastReceiver.runAsync(block: suspend () -> Unit) {
    val pending = goAsync()
    receiverScope.launch {
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "receiver work failed", t)
        } finally {
            pending.finish()
        }
    }
}

/**
 * Free Google Play services APIs: fused location, geofencing and activity recognition.
 * They batch work in the OS, so the app uses almost no battery between events.
 */
object Sensors {

    /** One fresh, balanced-power location fix, or null if not allowed / not available in time. */
    @SuppressLint("MissingPermission")
    suspend fun currentLocation(context: Context, timeoutMs: Long = 20_000): Signal.Location? {
        if (!context.has(Manifest.permission.ACCESS_FINE_LOCATION) && !context.has(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            return null
        }
        val client = LocationServices.getFusedLocationProviderClient(context)
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setMaxUpdateAgeMillis(60_000)
            .setDurationMillis(timeoutMs)
            .build()
        val location = withTimeoutOrNull(timeoutMs + 2_000) {
            runCatching { client.getCurrentLocation(request, null).await() }.getOrNull()
        } ?: runCatching { client.lastLocation.await() }.getOrNull()
        return location?.let {
            Signal.Location(GeoPoint(it.latitude, it.longitude), it.accuracy, Instant.ofEpochMilli(it.time))
        }
    }

    // --- geofence around the parking spot -------------------------------------------------

    private fun geofenceIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 10, Intent(context, GeofenceReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    @SuppressLint("MissingPermission")
    fun watchSpot(context: Context, spot: GeoPoint) {
        val backgroundOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            context.has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        if (!context.has(Manifest.permission.ACCESS_FINE_LOCATION) || !backgroundOk) return
        val fence = Geofence.Builder()
            .setRequestId(GEOFENCE_ID)
            .setCircularRegion(spot.latitude, spot.longitude, GEOFENCE_RADIUS_M)
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
            .build()
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(0)
            .addGeofence(fence)
            .build()
        LocationServices.getGeofencingClient(context).addGeofences(request, geofenceIntent(context))
            .addOnFailureListener { Log.w(TAG, "geofence failed", it) }
    }

    fun stopWatchingSpot(context: Context) {
        LocationServices.getGeofencingClient(context).removeGeofences(listOf(GEOFENCE_ID))
    }

    // --- activity recognition (in vehicle / on foot) --------------------------------------

    private fun activityIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 11, Intent(context, ActivityTransitionReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    @SuppressLint("MissingPermission")
    fun watchActivity(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !context.has(Manifest.permission.ACTIVITY_RECOGNITION)) return
        val transitions = listOf(
            DetectedActivity.IN_VEHICLE to ActivityTransition.ACTIVITY_TRANSITION_ENTER,
            DetectedActivity.IN_VEHICLE to ActivityTransition.ACTIVITY_TRANSITION_EXIT,
            DetectedActivity.WALKING to ActivityTransition.ACTIVITY_TRANSITION_ENTER,
        ).map { (type, transition) ->
            ActivityTransition.Builder().setActivityType(type).setActivityTransition(transition).build()
        }
        ActivityRecognition.getClient(context)
            .requestActivityTransitionUpdates(ActivityTransitionRequest(transitions), activityIntent(context))
            .addOnFailureListener { Log.w(TAG, "activity transitions failed", it) }
    }

    @SuppressLint("MissingPermission")
    fun stopWatchingActivity(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !context.has(Manifest.permission.ACTIVITY_RECOGNITION)) return
        ActivityRecognition.getClient(context).removeActivityTransitionUpdates(activityIntent(context))
    }
}

class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return
        val now = Instant.now()
        val signal = when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_EXIT -> Signal.GeofenceExited(now)
            Geofence.GEOFENCE_TRANSITION_ENTER -> Signal.GeofenceEntered(now)
            else -> return
        }
        val brain = Brain.get(context)
        runAsync {
            brain.onSignal(signal)
            event.triggeringLocation?.let {
                brain.onSignal(Signal.Location(GeoPoint(it.latitude, it.longitude), it.accuracy, Instant.ofEpochMilli(it.time)))
            }
        }
    }
}

class ActivityTransitionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!ActivityTransitionResult.hasResult(intent)) return
        val result = ActivityTransitionResult.extractResult(intent) ?: return
        val brain = Brain.get(context)
        runAsync {
            for (event in result.transitionEvents) {
                // elapsedRealTimeNanos -> wall clock
                val ageMs = (android.os.SystemClock.elapsedRealtimeNanos() - event.elapsedRealTimeNanos) / 1_000_000
                val at = Instant.now().minusMillis(ageMs.coerceAtLeast(0))
                val signal = when {
                    event.activityType == DetectedActivity.IN_VEHICLE &&
                        event.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER -> Signal.VehicleEntered(at)
                    event.activityType == DetectedActivity.IN_VEHICLE -> Signal.VehicleExited(at)
                    else -> Signal.OnFoot(at)
                }
                brain.onSignal(signal)
            }
            // A drive just started or ended: grab a fix so we know where it began / ended.
            if (result.transitionEvents.any { it.activityType == DetectedActivity.IN_VEHICLE }) {
                Sensors.currentLocation(context)?.let { brain.onSignal(it) }
            }
        }
    }
}
