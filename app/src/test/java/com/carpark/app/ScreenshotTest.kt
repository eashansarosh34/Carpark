package com.carpark.app

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carpark.app.ui.AlarmScreen
import com.carpark.app.ui.CarparkTheme
import com.carpark.core.GeoPoint
import com.carpark.core.ParkingZone
import com.carpark.core.Signal
import com.carpark.core.Vehicle
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/** Renders the real screens to docs/screenshots so they can be reviewed without a phone. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class ScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun alarm() {
        compose.setContent {
            CarparkTheme {
                AlarmScreen(
                    title = "Your car is still parked!",
                    subtitle = "Pay before 11:00 to avoid a fine.",
                    why = "You walked away from the car and it hasn't been driven since.",
                    move = false,
                    paymentAppLabel = "Parkin",
                    onSms = {}, onOpenApp = {}, onPaid = {}, onLeft = {}, onSnooze = {}, onFindCar = {},
                )
            }
        }
        compose.onRoot().captureRoboImage("../docs/screenshots/alarm.png")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class MainScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    init {
        Brain.resetForTests()
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_FINE_LOCATION)
        val brain = Brain.get(app)
        brain.store.saveVehicle(Vehicle("DXB", "A", "12345", bluetoothAddress = "00:11:22:33:44:55", bluetoothName = "My Car"))
    }

    @Test
    fun homeStartAndSetup() {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("../docs/screenshots/home_start.png")
        compose.onNodeWithText("Setup").performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("../docs/screenshots/setup.png")
    }

    @Test
    fun homeActiveSession() {
        val brain = Brain.get(compose.activity)
        val spot = GeoPoint(25.2048, 55.2708)
        val now = Instant.now()
        compose.runOnUiThread {
            brain.startSession(ParkingZone.dubai("317A"), 1, Signal.Location(spot, 15f, now), parkedAt = now.minusSeconds(38 * 60))
            brain.onSignal(Signal.OnFoot(now.minusSeconds(37 * 60)))
            brain.onSignal(Signal.Location(GeoPoint(25.1972, 55.2744), 20f, now.minusSeconds(30 * 60)))
        }
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(1500)
        compose.onRoot().captureRoboImage("../docs/screenshots/home_active.png")
    }
}
