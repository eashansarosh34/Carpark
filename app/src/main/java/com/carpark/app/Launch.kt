package com.carpark.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.carpark.core.GeoPoint
import com.carpark.core.SmsDraft

data class InstalledApp(val label: String, val packageName: String)

/** Hand-offs to other apps. Nothing here needs special permissions. */
object Launch {

    /** Opens the SMS app with the parking message filled in. The user just taps Send. */
    fun sms(context: Context, draft: SmsDraft): Boolean = start(
        context,
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${draft.number}")).putExtra("sms_body", draft.body),
    )

    /** Opens the user's chosen parking app (Parkin, Darb, RTA, …). */
    fun paymentApp(context: Context, packageName: String?): Boolean {
        val intent = packageName?.let { context.packageManager.getLaunchIntentForPackage(it) } ?: return false
        return start(context, intent)
    }

    /** Walking directions back to the car, in Google Maps or the browser. Free, no API key. */
    fun walkTo(context: Context, point: GeoPoint): Boolean = start(
        context,
        Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${point.latitude},${point.longitude}&travelmode=walking"),
        ),
    )

    fun launcherApps(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = if (android.os.Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") pm.queryIntentActivities(query, 0)
        }
        val parkingWords = listOf("park", "darb", "tamm", "rta", "mawaqif", "dubai", "sharjah", "مواقف")
        return list.map { InstalledApp(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .sortedWith(
                compareByDescending<InstalledApp> { app -> parkingWords.any { app.label.contains(it, ignoreCase = true) } }
                    .thenBy { it.label.lowercase() },
            )
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}
