# OpenYConnect

[![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/12)
[![GitHub Release](https://img.shields.io/github/v/release/maxcodl/OpenYConnect?include_prereleases)](https://github.com/maxcodl/OpenYConnect/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/maxcodl/OpenYConnect/release.yml?label=build)](https://github.com/maxcodl/OpenYConnect/actions/workflows/release.yml)

Open-source Android companion app for Yamaha motorcycles with the Y-Connect Bluetooth unit (CCU). It talks to the bike directly over BLE, with no Yamaha account or servers. Built and tested on a Yamaha R15M.

> Unofficial. Not affiliated with or endorsed by Yamaha Motor. Use at your own risk.

## Screenshots

<p align="center">
  <img src="docs/screenshots/dashboard.png" alt="Live dashboard" width="23%">
  <img src="docs/screenshots/trips.png" alt="Trips" width="23%">
  <img src="docs/screenshots/maintenance.png" alt="Maintenance" width="23%">
  <img src="docs/screenshots/dash.png" alt="Bike dash" width="23%">
</p>

## Features

- **Live dashboard**: RPM, speed, gear, coolant and intake temperature, battery voltage, throttle, fuel flow, economy, engine load, ignition timing, odometer. Rearrangeable widgets, in portrait and landscape.
- **Trips**: recorded automatically while the engine runs, with distance, fuel used, economy, max speed/RPM and a GPS trace on a map, coloured by speed.
- **Health alerts**: a warning, once per ride, when the engine overheats, the battery isn't charging, or a fault or the engine warning lamp stays on.
- **Fuel**: log fill-ups, estimated fuel left in the tank, low-fuel warning on the phone and the dash, monthly and yearly history.
- **Maintenance**: engine oil, oil filter, chain, air filter, swingarm grease, coolant and brake fluid. Each item is due by km or days, whichever comes first. You get a progress bar for each item, a full-screen warning, and a phone and dash notification when an item becomes due soon or overdue. Items and intervals can be edited.
- **On the dash**: caller names, messages, turn-by-turn navigation (Google Maps or OpenStreetMap), music, phone battery and signal, weather. What is shown depends on the model; the Aerox 155 dash takes much less (see [Supported Motorcycles](#supported-motorcycles)).
- **Android Auto** (experimental): the live dashboard on the car screen. Not yet tested on a real head unit. Android Auto normally shows apps like this only when they are installed from a trusted source such as Google Play, so a sideloaded APK may not appear.
- **Riding helpers**: auto-reply SMS when you reject a call with the handlebar button, saved parking spot, home screen navigation widget.
- **Bike info**: VIN, ECU software, ECU hours and key-on count read from the bike.
- **Backup and restore** to a JSON file.
- **Customization**: palettes, light/dark/AMOLED modes, wallpaper backgrounds, glass panels, gauge styles.

## Pairing

1. Find the QR code on your bike's Y-Connect module (the same one the official app scans).
2. In OpenYConnect, tap **Pair your bike** on the Ride tab, then **Scan QR code**. The unit ID and passkey are read from the QR and stored only on your phone.
3. Turn the ignition on and tap Connect. Later connections happen automatically.

The official Y-Connect app must not be connected to the bike at the same time.

## Requirements

- Android 12 (API 31) or newer
- A bike with a Yamaha Y-Connect unit (see [Supported Motorcycles](#supported-motorcycles))

Permissions: Bluetooth (connect to the bike), location (trip traces, parking, navigation), notifications and notification access (forward calls, messages and maps to the dash), phone, contacts, call log and SMS (caller names, call control, auto-reply). There is no account and no server of ours. These features do contact outside services, and only while in use:

- Weather (on by default while connected) sends your position, rounded to about 1 km, to Open-Meteo, and to OpenStreetMap's Nominatim for the place name if the phone can't find it.
- Maps load tiles from OpenStreetMap, OpenFreeMap or, for satellite, Esri, which shows them the area you look at.
- Search and routing without a Google key send your search text, position and destination to Photon, Nominatim and Valhalla (OpenStreetMap community servers).
- With your own Google key, navigation goes through Google.

The connection log leaves out names, numbers, message text and the VIN. Raw recordings (Settings, Diagnostics; off in release builds) contain the VIN.

## Supported Motorcycles

| Model | CCU module | Status | Notes |
|-------|------------|--------|-------|
| Yamaha YZF-R15M | Y-Connect CCU (factory) | Verified | Development and test bike. |
| Yamaha YZF-R15 V4 / R15S | Y-Connect CCU on Y-Connect variants | Expected | Same platform as the R15M. Not tested. |
| Yamaha MT-15 V2 | Y-Connect CCU on Y-Connect variants | Expected | Not tested. |
| Yamaha Aerox 155 | Y08U-A00 | Partly tested | Live data and trip recording work; the dash shows the phone battery and app logo. Call and message icons not yet checked. This unit has no way to show caller names, message text, music, weather or navigation. |
| Yamaha FZ-X / RayZR | Y-Connect CCU on Y-Connect variants | Untested | Dash and telemetry fields may differ. |

Tested another Y-Connect bike? Open an issue with the model and what worked (no QR code, passkey or VIN).

## Build

Requires JDK 17+ and the Android SDK.

```
./gradlew :app:assembleDebug          # debug APK in app/build/outputs/apk/debug
./gradlew :app:testDebugUnitTest      # unit tests
```

On Windows PowerShell use `.\gradlew`.

Release signing is optional. Set these in `local.properties` (or as environment variables):

| local.properties    | Environment         |
|---------------------|---------------------|
| `keystore.path`     | `KEYSTORE_FILE`     |
| `keystore.password` | `KEYSTORE_PASSWORD` |
| `key.alias`         | `KEY_ALIAS`         |
| `key.password`      | `KEY_PASSWORD`      |

## Architecture

```mermaid
flowchart LR
    CCU[Yamaha CCU] <-- BLE UART --> Link[BikeLink]
    Link <--> Codec[Protocol Codec]
    Codec <--> Service["BikeService (Foreground Service)"]
    Service <--> UI[Jetpack Compose UI]
    Phone["Phone (Maps / Calls / Media / Weather)"] --> Service
```

## Project layout

```
app/src/main/java/org/openyconnect/
  ble/BikeLink.kt     BLE connection (Nordic UART service)
  protocol/           frame format, pairing, telemetry decoding, navigation, music,
                      notifications, weather, fuel log, maintenance (pure Kotlin, unit tested)
  BikeService.kt      foreground service: link, trip recording, warnings
  car/                Android Auto dashboard
  ui/                 Jetpack Compose screens and components
```

## Contributing

Issues and pull requests are welcome. Never post your bike's QR code, passkey or VIN in issues, logs or test data.
