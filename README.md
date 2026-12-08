# Carpark: never pay for parking you've left, never miss the hour you still need

A UAE parking reminder app that **knows whether your car is still parked**.

- **You drove away before your time ran out?** The app notices and stays silent.
- **Your car is still there when time is almost up?** You get a heads-up, then a **loud,
  full-screen alarm** that keeps ringing until you pay, say you've left, or snooze.

Paying still goes through the official channels (SMS 7275 / 3009 / 5566 or your Parkin / Darb app).
Carpark gets you there in one tap.

| Home | Alarm | Setup |
|---|---|---|
| ![home](docs/screenshots/home_active.png) | ![alarm](docs/screenshots/alarm.png) | ![setup](docs/screenshots/setup.png) |

## Features

- **Detects whether the car is still parked** from car Bluetooth, driving/walking detection, a
  geofence around the spot and GPS, combined with explainable rules ("You walked away from the car
  and it hasn't been driven since").
- **Escalating alerts:** a quiet check at −15 min, a notification at −10, then the loud alarm at −5.
  It uses the alarm sound stream (rings on silent), shows over the lock screen and repeats until you act.
- **One-tap pay:** opens your SMS app with the right message (`A12345 317A 2`, `Y`, `E` …), or
  opens your own parking app.
- **"Did you just park?"** When your phone disconnects from the car, one tap starts the timer.
- **Knows UAE rules:** paid hours, free Sundays and public holidays, nights. If your ticket ends at
  22:00 and the car is still there, it reminds you before **08:00** the next paid day.
- **Max-stay warnings:** in 4-hour zones (Dubai A/C, premium) it tells you to **move the car**,
  because paying again isn't allowed.
- **Walk to my car**, **fines avoided / AED saved** counter, parking history.
- English and Arabic. **No account, no server:** everything stays on the phone.

Research on competitors, free components and UAE rules: **[docs/RESEARCH.md](docs/RESEARCH.md)**.

## Project layout

```
core/   Pure Kotlin, no Android. All the logic, fully unit-tested.
  CarPresenceEngine.kt   "Is the car still parked?" from signals
  ReminderPlanner.kt     When to check, when to stay quiet, when to ring
  ParkingRules.kt        Paid hours / holidays / max stay per emirate (one place to update)
  SmsComposer.kt         Parking SMS per emirate
app/    Android app (Kotlin, Jetpack Compose)
  Brain.kt               Connects sensors, the core logic, alarms and notifications
  sensors/               Bluetooth receiver, geofence, activity recognition, location
  alarm/                 AlarmManager scheduling, notifications, action buttons, reboot restore
  ui/                    Alarm screen, pay hand-off, theme
  MainActivity.kt        Home / Setup / History
docs/   Research, screenshots
```

## How the "still parked?" decision works

| Signal after parking | Verdict |
|---|---|
| Phone reconnects to **your** car and then moves away from the spot | Drove away (high confidence): stay silent |
| A drive **starts at the spot** and goes more than 250 m away (no car Bluetooth set up) | Drove away (medium): stay silent |
| A drive starts at the spot but your linked car didn't connect | Unsure: remind anyway |
| A drive starts **away** from the car (taxi, metro, a lift) | Still parked: remind |
| Walking, out of the geofence, no driving | Still parked: remind |
| In your car with the engine on, but not moved | Still parked: remind |
| You tapped "I've left" / "Still parked" | You're always right |

When in doubt it reminds you. A missed reminder costs a fine; an extra one costs a tap.
*Strict mode* only stays silent when it's highly confident.

## Build and run

Requirements: JDK 17+ and the Android SDK (API 36). Or let GitHub Actions build it: every push
produces an installable APK under **Actions → Android → Artifacts**.

```bash
./gradlew :core:test                 # logic tests (fast, no Android)
./gradlew :app:testDebugUnitTest     # Android tests on the JVM (Robolectric) + screenshots
./gradlew :app:assembleDebug         # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease       # minified APK (signed with the debug key; use your own for Play)
```

Install on an Android phone (8.0+): copy the APK and open it, or `adb install app-debug.apk`.
Then open **Setup**: allow the permissions, add your plate, pick your car's Bluetooth and your
parking app, and tap **Test the alarm**.

## Before a public launch

- Confirm the rules marked **VERIFY** in `docs/RESEARCH.md` with the operators.
- Google Play: complete the declarations for background location, full-screen intent (alarm app)
  and exact alarms. Sign with a real upload key.
- Have a native speaker review the Arabic text.
- Field test: 20–30 drivers for a month, measuring how often the verdict is right and how many fines were avoided.

## Roadmap

1. Suggest the zone code from GPS (Dubai Pulse parking data) and handle Ramadan hours.
2. Wake-ups via `CompanionDeviceManager` presence for even more reliable car detection.
3. Shared family car (one car, several phones).
4. iOS version: CoreMotion (automotive), the car's Bluetooth/CarPlay audio route, region monitoring,
   and **AlarmKit** (iOS 26) for the loud alarm.
5. Smartwatch: notifications already reach Wear OS; add a watch-face complication with the countdown.
