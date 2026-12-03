# Taxi Meter for Australia

A driver-facing taxi meter Android app, written in Kotlin. NSW fares come first.

## Project layout

| Module | What it is |
| --- | --- |
| `app` | The Android app (Jetpack Compose UI). Meter screen and trip summary live here. |
| `fare-engine` | Plain Kotlin library with no Android dependencies. Fare rules and calculations live here so they can be unit tested on the JVM. |

## Requirements

- JDK 17 or newer
- Android SDK with platform 36 (Android Studio installs this for you)

## Build and test

```sh
./gradlew test            # unit tests for all modules
./gradlew assembleDebug   # builds app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug    # installs on a connected device or emulator
./gradlew connectedAndroidTest  # instrumented tests on a device or emulator
```

CI runs the unit tests and builds the debug APK on every pull request.

## Fare engine

`fare-engine` works out the metered fare from flagfall, distance, waiting time and the night,
peak and holiday tariffs. Rates live in JSON files under
`fare-engine/src/main/resources/tariffs/`, one per state (`nsw.json` today). To add a state,
add a file there with the same shape.

```kotlin
val nsw = TariffLoader.forState("NSW")
val meter = FareMeter(nsw, "urban", startedAt = Instant.now(), holidays = PublicHolidayCalendar.NONE)
meter.record(distanceMetres = 120.0, durationSeconds = 10.0) // call for each GPS update
val fare = meter.fare() // hiringCharge, extraCharges, distanceCharge, waitingCharge, total
```

Movement at or above the tariff's speed threshold (26 km/h in NSW) is charged by distance, and
slower movement by waiting time. The distance rate and peak charge are fixed by the trip's start
time. Part cents are dropped, so the fare never goes above the regulated maximum.

## Meter screen

The app opens on the meter screen (`app/.../meter/MeterScreen.kt`). **Start** asks for precise
location the first time, then starts a trip; **Pause** stops charging until **Resume**; **Stop**
ends the trip. The screen shows the running fare, distance and metered time, and stays on while a
trip is in progress.

GPS fixes from `GpsLocationSource` (about one a second) go to `TripMeter` in `fare-engine`, which
filters out inaccurate fixes, impossible jumps and drift while standing still, then feeds the
movement to `FareMeter`. Time with no position, such as before the first fix, is charged as
waiting time. On Stop, `TripMeter` returns a `CompletedTrip` for the trip summary.

To try it on an emulator, start a trip, then play a route from the emulator's
**Extended controls > Location** panel.

Not yet handled: running with the screen off or the app in the background (needs a foreground
service), public holiday dates, and choosing a fare area other than NSW Urban.

## Trip summary

Stop opens the trip summary (`app/.../meter/TripSummaryScreen.kt`): flagfall, any start-time
charge such as the NSW peak time hiring charge, distance and waiting time, the tariff used, and the
metered fare. The driver can add extras by hand (toll, booking fee, or other with a note) and
remove them again; the total updates as they do. **New trip** clears it and gets the meter ready.

The sums live in `fare-engine` (`au.taximeter.fare.summary.TripSummary`), so they are unit tested
on the JVM. Amounts are whole cents throughout. The summary is not saved: it is gone after New
trip or if the app is closed.

## Automatic tolls

When the trip stops, the app sends the route it drove (the GPS fixes used while the meter was
running) to the free Transport for NSW
[Toll Calculator API](https://opendata.transport.nsw.gov.au/dataset/toll-calculator-api), with the
trip's start time so time-of-day prices apply. Any toll it finds is added to the summary as a toll
extra named after the toll roads. TfNSW gives the price as an estimate and covers NSW only, so
the driver can remove it and type a different amount. If the lookup fails (no signal, route not
matched) the summary says so and tolls are added by hand as before. Under the NSW Fares Order,
tolls incurred during the hiring are added to the fare; no return toll is charged, and
northbound Harbour Bridge and Tunnel trips are free (the API prices them at $0).

The lookup needs a free API key: register at the
[TfNSW Open Data Hub](https://opendata.transport.nsw.gov.au/), create an application, and add the
Toll Calculator API v2 to it. Then put the key in `local.properties` (not committed):

```
tfnswApiKey=your-key-here
```

or set the `TFNSW_API_KEY` environment variable when building. Without a key the app builds and
works, with tolls added by hand. The default plan allows 5 requests a second and 60,000 a day; each
trip makes one to three requests.

The client is `au.taximeter.fare.toll.TfnswTollCalculator` in `fare-engine`, tested without the
network. Not yet handled: the Sydney Airport fixed-fare trial (tolls must not be added to those
trips) and tolls outside NSW.
