# WearOS → Garmin

Lightweight Android app that reads **Walk** and **Strength** workouts from Android **Health Connect** (e.g. recorded on a Google Pixel Watch / Fitbit), converts them on-device into authentic Garmin `.fit` files using your own Garmin watch's template identity (e.g. Venu 2 / Venu 2S), and lets you import them into **Garmin Connect** right inside the app.

## MVP Features
- **One-time template setup**: Pick a Walk + Strength `"Export Original"` `.zip` (or `.fit`) from Garmin Connect once. The app clones your watch's device identity (`file_id`, `file_creator`, `device_info`, HR zones) on-device.
- **Health Connect reader**: Reads recent Walks and Strength workouts (HR series, GPS route + altitude, steps, distance, calories, laps, sets/reps) while automatically hiding Garmin-originated activities to prevent loops.
- **Seamless in-app Garmin Connect import**: Tapping **Import to Garmin** builds the `.fit` file and opens Garmin Connect's Import page in an in-app WebView with the file **pre-armed** — tapping **Browse** auto-attaches the generated `.fit` without digging through folders. (A **Share .fit** fallback button is also included.)

## First-Time Setup on Phone
1. Download and install the APK from [Releases](../../releases).
2. In Garmin Connect (web), export one Walk and one Strength activity via **gear icon → Export Original** (`.zip` files) and put them on your phone.
3. Open **WearOS → Garmin**:
   - Tap **Select Watch Template .zip / .fit** and pick both files.
   - Tap **Grant Health Connect Permissions**.
4. Tap **Import to Garmin** on any Walk or Strength workout, sign in to Garmin Connect once in the in-app browser, tap **Browse** (auto-attaches your `.fit`), and tap **Import Data**.

## Building Locally
```bash
./gradlew testDebugUnitTest assembleDebug
```

## Releases (CI/CD)
Pushing a `v*` tag (e.g. `git tag v0.1.0 && git push origin v0.1.0`) or publishing a GitHub Release automatically runs unit tests, builds the signed APK, and attaches `wearos-garmin-<tag>.apk` to the GitHub Release.
