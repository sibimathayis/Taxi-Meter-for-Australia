# Taxi Meter for Australia

A taxi meter Android app for passengers, written in Kotlin. The passenger starts it when the taxi
trip starts and stops it at the end, then compares the app's fare with what the driver charged, to
spot overcharging and report it (NSW Point to Point Commissioner, or the regulator in other states).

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

Fixed government levies charged on every trip go in the tariff file's top-level `levies` list,
for example NSW's `{ "name": "NSW Government levy", "amount": "1.32" }` (the Passenger Service
Levy, $1.20 plus GST). To change the amount, edit it there. Levies are not part of the metered
fare; the trip summary adds them to the total.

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

When no usable fix arrives for 10 seconds or more, such as in a tunnel, the meter shows "GPS
signal lost" instead of treating it as slow traffic. When the signal comes back, the straight-line
distance from the last fix before the gap to the first one after it is charged by distance, and
only the time that distance can't explain (at 26 km/h) is charged as waiting time
(`FareMeter.recordGap`). That is the least a meter with perfect GPS could have charged at day
rates, so a gap never inflates the fare. The trip summary says how much distance was filled in.

To try it on an emulator, start a trip, then play a route from the emulator's
**Extended controls > Location** panel. On a phone, use a test route (below).

## Testing with a route file (debug builds only)

Debug builds show a **Test route** panel on the meter screen, so a known route such as Home to
Work can be driven without leaving the desk. Release builds don't include it
(`app/src/release/.../DevTools.kt` is an empty stand-in).

1. Copy a `.kml` or `.kmz` file to the phone, for example into Downloads. Exports from Google
   Earth, Google My Maps and Google Maps Timeline all work.
2. Tap **Load KML/KMZ** and pick the file. The panel shows the route's length, how long it takes
   and how many tunnels it has.
3. Choose **1x**, **5x** or **20x**, then press **Start**. The route replaces real GPS and plays
   back with a position every second of route time, using the file's times if it has them, or a
   steady 50 km/h if not. The meter runs on the same sped-up clock, so the fare is the same at any
   speed. At the end the car parks at the last point, so waiting time builds until Stop.
4. **Use real GPS** goes back to normal (between trips only).

**Tunnels.** Replay sends no positions through a tunnel, then a few scattered, inaccurate ones
after it, as real GPS does. Mark a tunnel in the file in either of these ways:

- Split the route into pieces in order, such as "Home to M8", "M8 tunnel" and "M8 to Work", and
  name the tunnel piece (or a folder holding it) with the word "tunnel".
- Or draw a polygon over the tunnel and name it with "tunnel".

Either can use `<ExtendedData><Data name="tunnel"><value>true</value></Data></ExtendedData>`
instead of the name. If every piece of the route ends up marked (say the whole line is called
"Home to Work via M8 tunnel"), the marks are ignored.

**Drop GPS** cuts the signal by hand for as long as it is on, with a test route or with real GPS.
It also works with a mock location app on the same phone (Developer options > Select mock
location app), for a quick check without a route file.

The parser and playback are in `fare-engine` (`au.taximeter.fare.replay`), unit tested with a
sample Sydney route and the real Home to Work route (Marsfield to Alexandria, 23.2 km) in
`fare-engine/src/test/resources/routes/`.

**Screen off and background (KAN-25).** From Start until Stop, `MeterService` (a foreground service
of type location) keeps the meter running when the screen turns off or the app is minimised. It
shows an ongoing notification with the running fare and distance; tapping it reopens the meter.
The trip lives in `MeterController`, one per app process, so it also survives the activity being
recreated. Start asks for notification permission on Android 13+; if the driver declines, the meter
still runs in the background without the notification text.

**Night, peak and public holiday rates (KAN-26).** The rate is chosen automatically from the time
the trip starts, in Sydney time: night rate 10pm to 6am, the peak time hiring charge on Friday,
Saturday and the night before a public holiday, and (Country) the holiday rate on Sundays and
public holidays. Public holidays for every state and territory come from
`fare-engine/.../holidays/AustralianPublicHolidays.kt`, which works them out for any year from each
state's rules (Easter, King's Birthday, weekend substitutes and so on) plus one-off declared days
such as the extra NSW Anzac Day Monday in 2026 and 2027 and the Victorian AFL Grand Final Friday.
Local holidays, bank holidays and part-day holidays (Christmas Eve from 7pm) are not included.

**Fare areas in every state and territory (KAN-27).** Fare settings has a **Fare area** picker:
NSW Urban and Country, Melbourne Metropolitan and Victorian Large Regional, South East and regional
Queensland, Metropolitan Adelaide, Metropolitan Perth, Tasmanian Urban, other regional and King and
Flinders Islands, Canberra, and Darwin, Alice Springs, Katherine and Nhulunbuy. Each state's rates
are in `fare-engine/src/main/resources/tariffs/<state>.json` with the source they came from, and can
be edited in Fare settings like the NSW ones. A tariff can now give a rate its own flagfall and
waiting rate (`hiringChargeByRate`, `waitingPerMinuteByRate`), and a time window can name dates
(`DATE:12-25`). Extra charges with the same name are charged once, so one fee can have several
windows. The meter screen shows the area in use; a new area applies from the next trip. Automatic
tolls (TfNSW) only run for NSW trips, and levies come from the state's file (NSW $1.32, SA $2.10).

Rates are picked when the trip starts. Not included yet: high occupancy tariffs, WA regional
divisions, rural Queensland, SA country fares and Tennant Creek. Only Victoria publishes its speed
threshold (21 km/h); the others use 26 km/h like NSW until confirmed.

## Trip summary

Stop opens the trip summary (`app/.../meter/TripSummaryScreen.kt`): flagfall, any start-time
charge such as the NSW peak time hiring charge, distance and waiting time, the tariff used, and the
metered fare, then the NSW Government levy ($1.32). The driver can add extras by hand (toll, booking fee, or other with a note) and
remove them again; the total updates as they do. **New trip** clears it and gets the meter ready.

The sums live in `fare-engine` (`au.taximeter.fare.summary.TripSummary`), so they are unit tested
on the JVM. Amounts are whole cents throughout. The summary is not saved: it is gone after New
trip or if the app is closed.


## Trip history

Every finished trip is saved on the phone (KAN-28) in `files/trips.json`: start and end time, fare
area, tariff, distance, metered time and the full fare breakdown, including levies, tolls and
other extras. The record is saved when the driver presses Stop and saved again whenever tolls or
extras change, so it always matches what the passenger was charged. The route is kept separately (see Route map), and
nothing leaves the device. **Trip history** on the meter screen (between trips) lists trips
newest first with the total; tap a trip for its breakdown or to delete it. The newest 1,000 trips
are kept. The model is `fare-engine/.../history/TripRecord.kt`.

## Driver's receipt and sharing a trip

The trip summary, and each trip in Trip history, has a **Driver's receipt** section (KAN-34): the
fare the driver charged, the taxi's number plate, company and driver, and a photo of the receipt
(**Take photo** uses the camera app, **Choose photo** the photo picker; tap the photo to enlarge
and pinch to zoom). The app shows how the charged fare compares with its own, in red when the
driver charged more, and Trip history shows the charged amount next to each trip. These are what a
fare complaint asks for. Notes are kept in `trips.json` beside the trips (`TripHistory.notes`) and
photos in `files/receipts/`; deleting a trip deletes both.

**Share trip** opens the Android share sheet with a plain-text record (KAN-29): the taxi details,
date and time, fare area, tariff, distance, every fare line and the calculated total, then what
the driver charged and the difference. The receipt photo is attached when there is one. The text
is built in `fare-engine/.../receipt/Receipt.kt`.

## Route map

The route of every trip is saved when it stops (KAN-35): each GPS position the meter used, with
its time, in `files/routes/<trip id>.json` (model `fare-engine/.../route/TripRoute.kt`). **View
route on map** on the trip summary, and **Route map** on each trip in Trip history, show it on an
OpenStreetMap map (osmdroid, no API key; tiles are cached in the app's cache) with pick-up and
drop-off pins. **Open in Google Maps** opens directions from pick-up to drop-off through up to 8
points along the route, so Google's line is close to, but not exactly, the road taken. **Share
GPX** sends the exact route as a GPX file for OsmAnd, Google Earth, Google My Maps and others.

### Waiting time on the map

Each saved position also says how the way to it was charged (KAN-36, `route/TripRoute.kt`
`Leg`): by distance, as waiting time (stopped or below the speed threshold, 26 km/h in NSW),
across a GPS gap, or not at all (first fix after Start or Resume). The map colours the line purple
for the distance rate, orange for waiting time and dashed grey where GPS was lost or the meter was
paused, and drops an orange clock pin where each stretch of waiting began. Tap a pin for how long
it lasted, the clock times and about what it cost at the trip's waiting rate. Stretches under 15
seconds get no pin but still count in the "Waiting time charged" total above the map.

## Fare report for a complaint

**Fare report for a complaint** on the trip summary, and **Report** on each trip in Trip history,
open a dialog (KAN-37). It compares the fare charged with the app's fare, allowing the larger of
$1.00 and 5% for the usual difference between GPS and a taxi meter (`report/FareReport.kt`
`FareCheck`). The passenger can tick what happened (no meter, a set price, more than the meter
showed, a high card surcharge, a long route) and add a note. **Share PDF** writes an A4 report
(`app/.../report/FareReportPdf.kt`) with the charged and calculated fares, date, times, pick-up
and destination (street address from the phone's geocoder when it has one, plus coordinates),
distance, waiting time, taxi plate, company and driver, the fare breakdown, a sketch of the route
with the waiting stops, how to lodge the complaint, and the receipt photo on the last page.

The dialog also shows how to complain in the trip's state, with buttons to call, email or open the
complaint page (`report/ComplaintChannels.kt`, checked 2026-12-12):

| State | Where |
| --- | --- |
| NSW | [Taxi Fare Hotline](https://www.pointtopoint.nsw.gov.au/what-a-service-provider/find-a-service-provider/taxi-service-providers/taxi-fare-hotline/contact), 1800 500 410, online form takes 3 attachments of 5 MB |
| VIC | [Safe Transport Victoria complaints form](https://safetransport.vic.gov.au/support/make-a-complaint/complaints/) |
| QLD | Taxi company first, then [Transport and Main Roads](https://qld.gov.au/transport/public/operators/information-for-passengers/passenger-rights-and-fares/personalised-transport-complaints), 13 12 30 |
| WA | Booking service first, then [On-demand Transport](https://transport.wa.gov.au/on-demand-transport/reporting-offences) by email |
| SA | Booking service first, then [Accreditation and Licensing](https://www.sa.gov.au/topics/driving-and-transport/transport-industry-services/taxi-and-passenger-transport/enquiries,-feedback-and-complaints) by email |
| TAS | Taxi company first, then [Service Tasmania](https://www.transport.tas.gov.au/public_transport/taxis_and_ride_sourcing/making_a_complaint) |
| ACT | Booking service first, then [Access Canberra](https://www.accesscanberra.act.gov.au/driving-transport-and-parking/ride-share-taxis-and-hire-car/taxi-service-accreditation), 13 22 81 |
| NT | Operator first, then the [CPV complaint form](https://nt.gov.au/driving/industry/commercial-passenger-vehicles/operating-or-owning-a-commercial-passenger-vehicle/complaints-and-codes-of-conduct) by email |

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
## Changing fares

Fares change from time to time, and they can be updated on the phone without a new build. On the
meter screen, between trips, tap **Fare settings**. It lists every amount in the rates file
(flagfall, per km rates, waiting time, peak charge and fees such as the NSW levy), grouped by fare
area. Edit an amount and tap **Save rates**; the new rates apply from the next trip.

- **Export** saves the rates in use as a JSON file, and **Import** loads one, so an updated file
  can be edited on a computer and shared to every phone.
- **Reset** goes back to the rates built into the app.
- Amounts and imported files are checked before saving (a dollar figure up to $100 with at most
  three decimal places, and a valid rates file for the right state); if anything is wrong nothing
  changes and the screen says why.

Edited rates are saved in the app's private storage (`files/tariffs/nsw.json`) by
`app/.../rates/TariffRepository.kt`. Amounts are found by `TariffEditor` in `fare-engine`, which
treats any `hiringCharge`, `waitingPerMinute`, `perKm` or `amount` value as editable, so a new fee
added to the JSON shows up in Fare settings with no code change. To change the built-in rates
for everyone, edit `fare-engine/src/main/resources/tariffs/nsw.json`.
