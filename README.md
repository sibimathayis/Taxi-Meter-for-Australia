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
