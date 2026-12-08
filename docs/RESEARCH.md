# Carpark: research notes (December 2026)

The question: **what already exists, what can we borrow, and what can we build for free?**
The aim is to take the best idea from each app and build only the missing piece: knowing
whether the car is *still parked*, and making the reminder impossible to miss.

> Rules and prices below come from public sources gathered in December 2026. Where sources
> disagreed, the item is marked **VERIFY**. Check with Parkin, Mawaqif/Q Mobility and Sharjah
> Municipality before any public launch.

---

## 1. What already exists

### UAE operator apps and SMS

| Service | What it does well | What it doesn't do |
|---|---|---|
| **Parkin (Dubai)** app | Pay, extend, **"ticket reminder: 15-min expiry alert"**, **auto-renew** ("extend your session before it expires"), pay fines, park now/pay later | The reminder fires whether or not you've left. Auto-renew may keep charging after you drive off (not confirmed how it stops). Normal notification, so easy to miss. |
| **Dubai SMS 7275** | Works without an app. A reminder SMS arrives **10 min before** expiry; reply **"Y"** to extend 1 h. 30 fils per SMS | One quiet SMS, sent to everyone, including people who already left |
| **Abu Dhabi Mawaqif SMS 3009 / Darb / TAMM** | SMS like `AUH5 12345 S 2`. Reminder ~10 min before expiry; extend with **"E"** (some sources say "T") | Same as Dubai |
| **Sharjah SMS 5566** | `SHJ 12345 1`. Reminder 10 min before; reply **"Y"** to extend | Same as Dubai |

**What this means:** paying, extending and a basic reminder are already solved. Rebuilding
payments would mean contracts with every operator and wouldn't add value. The gaps are:

1. Reminders don't know whether you've left, so people learn to ignore them.
2. Reminders are quiet: one SMS or one notification.
3. The rules differ in each emirate. Gulf News reports that one Dubai app also covers Abu Dhabi,
   Sharjah and Ajman, so covering several emirates alone is **not** enough to stand out.

### Apps outside the UAE worth learning from

| App | The idea worth borrowing | How Carpark uses it |
|---|---|---|
| **EasyPark Auto-stop** (Europe) | Stops the session automatically when the car leaves (business plan only, uses car telematics; checks location every 15 min) | Same idea, using free phone signals (Bluetooth + motion + geofence) for everyone |
| **EasyPark CarPlay / Android Auto** | Session stops when the car moves | Car Bluetooth reconnect + movement = "drove away" |
| **Carrow, Find My Car, AutoFindr** | Save the spot automatically when the phone **disconnects from car Bluetooth**; offline, no server | "Did you just park?" prompt on Bluetooth disconnect; all data stays on the phone |
| **Where's My Car?? (iOS)** | "Did you just park?" when the trip ends and you start walking | Same prompt, from Bluetooth disconnect |
| **Google Maps** | Saved parking spot + meter timer with a reminder 15 min before. Automatic only on iOS (late 2025) | "Walk to my car" button (opens Maps, no API key) |
| **Apple Maps** | Automatic parked-car pin | iOS version: same approach |
| **Alarm clock apps (Alarmy etc.)** | Full-screen alarm that keeps ringing until you act | Full-screen red alarm, insistent sound, one-tap actions |
| **Savings counters (fintech apps)** | Show the money saved | "4 fines avoided, about AED 600 saved" |

---

## 2. Free building blocks used

Everything in the app is **free**: no paid SDK, no server, no API keys.

| Need | Free component | Notes |
|---|---|---|
| Is the user back in the car? | Android `ACTION_ACL_CONNECTED / DISCONNECTED` broadcast | Exempt from background-broadcast limits, so it works with the app closed. Needs *Nearby devices* (Android 12+) |
| Driving vs walking | Google **Activity Recognition Transition API** (Play services) | Free, battery-friendly. Life360 and Intuit report better accuracy and battery life than their own GPS logic |
| Did the car leave the spot? | Google **Geofencing API** + **Fused Location** (`getCurrentLocation`) | One 150 m circle around the spot, plus one fix at each check |
| On-time checks in Doze | `AlarmManager.setAlarmClock` / `setExactAndAllowWhileIdle` | Needs the *Alarms & reminders* permission (user grants it on Android 14) |
| Loud alarm | Notification channel on the **alarm audio stream**, `FLAG_INSISTENT`, full-screen intent | Plays even on silent. Android 14 restricts full-screen intents to alarm/calling apps; others ask the user (handled in Setup) |
| Paying | Pre-filled **SMS intent** (`smsto:7275`) + launch the user's own parking app | No SMS permission needed (Play restricts it), no operator contract |
| Walk back to the car | Google Maps directions URL | No SDK, no key, works in the browser too |
| UI | Jetpack Compose + Material 3 | Arabic translation included (RTL) |
| Storage | SharedPreferences + JSON | No account, no cloud: a privacy selling point |
| Tests | JUnit 5 (core), Robolectric + Roborazzi (Android and screenshots) | Runs on any computer, no phone needed |
| Builds | GitHub Actions | Builds an installable APK on every push |

Options for later (also free or cheap):

- **UAE public holidays feed:** Tallyfy publishes JSON (`/national-holidays/api/AE/2027.json`), and
  Calendarific has an API (check its free tier). Islamic holidays depend on moon sighting, so the
  app also lets users add holidays themselves.
- **Dubai parking zone data:** Dubai Pulse lists a "parking areas" dataset (zone, code, location,
  spaces; 2017 snapshot). This could let the app **suggest the zone code from GPS**.
- **Android CompanionDeviceManager presence** (`startObservingDevicePresence`): the system wakes
  the app when the car's Bluetooth appears or disappears, and helps with background limits. Worth
  adding once the basic version is proven.
- **iOS AlarmKit (iOS 26+):** third-party alarms that ring through silent mode, with no special
  entitlement. The old route, *Critical Alerts*, needs Apple's approval, which alarm apps are often refused.

---

## 3. UAE parking rules built into the app

| | Dubai (Parkin) | Abu Dhabi (Mawaqif) | Sharjah |
|---|---|---|---|
| Paid hours | Mon–Sat 08:00–22:00 | Mon–Sat 08:00–24:00 | 08:00–24:00 (since Jul 2026) **VERIFY** |
| Free | Sundays, public holidays, nights | Sundays, public holidays | Blue signs: never. Yellow signs: Fridays **VERIFY** |
| Max stay | A/C roadside 4 h · B/D plot 24 h · premium 4 h | Standard 24 h · premium 4 h | not built in |
| Peak pricing | 08–10, 16–20 in premium and B/C/D | – | – |
| SMS | 7275 · `A12345 317A 2` · extend `Y` | 3009 · `AUH5 12345 S 2` · extend `E` **VERIFY** | 5566 · `SHJ 12345 1` · extend `Y` |
| Typical fine | AED 150 not paying, AED 100 overstay | AED 200 **VERIFY** | AED 100 **VERIFY** |
| Notes | 5 % VAT on parking since 1 Jun 2026 | Multi-storey car parks are paid 24/7 | Non-private plates must register for SMS |

Ramadan hours differ (for example Abu Dhabi 09:00–14:00 and 21:00–02:30). This is not built in yet;
see the roadmap.

---

## 4. Risks found during research

1. **Parkin auto-renew** comes closest. If Parkin made auto-renew stop when the car leaves, our main
   value in Dubai would shrink. Mitigations: work across emirates and with SMS, have the best detection,
   or **offer the detection engine to Parkin / Darb as a partner**.
2. **Google Play policy:** background location, full-screen intents and exact alarms each need a
   Play Console declaration. The app is built as an alarm app with a clear core reason for each.
   Budget time for review.
3. **iOS:** Critical Alerts are hard to get. Build the iOS version on **AlarmKit** (iOS 26+).
4. **Rules change often:** they are kept in one file (`core/.../ParkingRules.kt`) so updates are quick.

## 5. Sources

- Parkin parking info and reminders: https://www.parkin.ae/parking-information
- Parkin app listing (15-min alert, auto-renew): https://apps.apple.com/ae/app/parkin/id6657993734
- Parkin fines (via uaeinform): https://uaeinform.com/driving-guide/salik-parkin
- Dubai SMS format: https://lookinsure.com/blog/dubai-parking-sms/
- Dubai tariffs and zones 2026: https://listo.ae/guides/parking-in-dubai , https://www.arabianbusiness.com/business/transport/parkin-dubai-parking-fee-structure
- Abu Dhabi SMS: https://www.bayut.com/mybayut/abu-dhabi-sms-parking/ , https://www.dubizzle.com/blog/cars/abu-dhabi-sms-parking-payment/
- Abu Dhabi hours and rates: https://lookinsure.com/blog/abu-dhabi-car-parking/ , https://blog.oneclickdrive.com/mawaqif-abu-dhabi-parking-guide/
- Sharjah SMS and FAQ: https://ppd.shjmun.gov.ae/howitworks , https://ppd.shjmun.gov.ae/faq
- Sharjah 2026 hours: https://www.buyanyinsurance.ae/blog/en/sharjah-parking/
- One app across emirates: https://gulfnews.com/living-in-uae/transport/you-can-pay-for-parking-across-the-uae-through-one-app-1.500200328
- EasyPark Auto-stop: https://www.easypark.com/en-nl/help/app-en-account/easypark-in-car-app-what-is-autostop-and-how-does-it-work--17255057181596
- Carrow (Bluetooth auto-save): https://play.google.com/store/apps/details?id=fr.carrow.app
- Google Maps parking: https://blog.google/products/maps/remember-where-you-parked-google-maps/ , https://www.macrumors.com/2025/12/10/google-maps-latest-automatic-driving-feature/
- Activity Recognition Transition API: https://developer.android.com/develop/sensors-and-location/location/transitions , https://android-developers.googleblog.com/2018/03/activity-recognitions-new-transition.html
- CompanionDeviceService: https://developer.android.com/reference/android/companion/CompanionDeviceService
- Full-screen intent limits: https://source.android.com/docs/core/permissions/fsi-limits
- Exact alarms on Android 14: https://developer.android.com/about/versions/14/changes/schedule-exact-alarms
- AlarmKit: https://www.macrumors.com/2025/06/11/ios-26-third-party-alarm-apps/ , https://developer.apple.com/documentation/alarmkit
- Critical Alerts entitlement: https://developer.apple.com/forums/thread/690030
- Dubai Pulse parking dataset: https://opendata.fcsc.gov.ae/@dubaipulse/number-parking-spaces-zone
- UAE holidays JSON: https://tallyfy.com/national-holidays/AE/
