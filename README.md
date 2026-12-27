# Battery Detective
A native Android battery monitor built with Kotlin and Jetpack Compose.

## Prototype features
- Live battery percentage, status, voltage and temperature.
- Instantaneous current using Android BATTERY_PROPERTY_CURRENT_NOW where supported.
- Estimated power from reported current and voltage.
- Charge counter where the device exposes it.
- Local sample history and CSV export.
- Refreshes displayed readings about once per second while the app is open.

## Accuracy notes
Android does not guarantee that every phone exposes current or charge-counter values, nor that reported values update every second. Some devices return unsupported, delayed or smoothed readings. The app displays unavailable rather than inventing numbers.
Android has no universal public API for design battery capacity or true state-of-health. This prototype does not claim a precise battery-health percentage. A future version can estimate health from repeated full-charge capacity observations on devices with reliable charge-counter data.

## Build
Open in Android Studio or use the included GitHub Actions workflow to build a debug APK.

## Additional prototype insights
- Tracks charging/discharging state transitions while the app is open and displays the most recent session summary.
- Configurable low-battery threshold setting in the overview.
- Temperature warning when the reported battery temperature reaches 42 °C.
- Rough runtime estimate only when current and charge-counter data are both available.
- Session tracking and live sampling are foreground-screen based in this prototype; Android may pause or stop them when the app is backgrounded or the phone is under memory/battery restrictions.
