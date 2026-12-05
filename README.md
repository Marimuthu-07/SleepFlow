# SleepFlow

An Android sleep timer app written in Java with Material 3. Pick a duration and tap **Start** — SleepFlow counts down in a foreground service, fades media volume down over the final 30 seconds, pauses external audio/video apps (such as Spotify or YouTube) at zero, and restores your original media volume once playback has stopped.

---

## Features

- **Quick presets**: `15`, `30`, `45`, and `60` minute toggle buttons.
- **Custom duration**: Enter any whole number from `1` to `180` minutes with inline validation.
- **Large countdown display**: `HH:MM:SS` readout using tabular figures (`tnum`) to prevent horizontal digit jitter.
- **Timer controls**: `Start`, `+5 min` (capped at `180` minutes remaining), and `Cancel`. Starting a new timer replaces the currently running one.
- **Foreground service & live notification**: Continues counting down when the app is closed or the screen is locked, showing `Time left: HH:MM:SS` (or `Fading volume… HH:MM:SS` in the last 30 seconds) with `+5 min` and `Cancel` notification actions.
- **30-second volume fade & safe restore**:
  - Smoothly lowers `AudioManager.STREAM_MUSIC` over the last 30 seconds.
  - At `00:00:00`, requests `AUDIOFOCUS_GAIN` and dispatches `KEYCODE_MEDIA_PAUSE` (`ACTION_DOWN` + `ACTION_UP`), then waits 1 second and checks `AudioManager.isMusicActive()`.
  - Restores the original volume after playback has stopped, on **Cancel**, when starting a new timer, when tapping **+5 min** during the fade, and on next app launch if the process was killed mid-fade or if media could not be paused.
  - If `isMusicActive()` is still `true` after 1 second, keeps media volume low and displays a warning instead of reporting completion, restoring the original volume on next app open.
- **Remembered duration**: Saves the last selected duration in `SharedPreferences` (defaults to `30` minutes).
- **Dark theme by default**: Always uses `Theme.Material3.Dark.NoActionBar` with edge-to-edge layout.
- **Android 13+ notification permission flow**: Requests `POST_NOTIFICATIONS` at launch, displays a non-blocking warning card with an **Allow** / **Settings** shortcut if denied, and still allows the timer to run without notifications.

---

## Screenshots

> Replace these placeholders with screenshots from your device or emulator.

| Idle / Presets | Active Countdown & Notification | Permission Warning Banner |
| --- | --- | --- |
| `![Idle screen](docs/screenshots/idle.png)` | `![Countdown & notification](docs/screenshots/running.png)` | `![Permission banner](docs/screenshots/permission_denied.png)` |

---

## Tech Used

- **Language**: Java (Java 11 source/target compatibility)
- **UI**: XML layouts, Material Components for Android (`com.google.android.material:material:1.10.0`), `ConstraintLayout` (`2.1.4`), `AppCompat` (`1.6.1`), `Activity` (`1.13.0`)
- **SDK & Build**: `minSdk 26` (Android 8.0), `compileSdk 37`, `targetSdk 37`, Android Gradle Plugin `9.5.3`, Gradle `9.6.0` (Kotlin DSL)
- **Core Android APIs**:
  - `Service` (`SleepTimerService`) with `mediaPlayback` foreground service type and `LocalBinder`
  - `SystemClock.elapsedRealtime()` for drift-free countdown math
  - `PowerManager.PARTIAL_WAKE_LOCK` and `AlarmManager` (`setExactAndAllowWhileIdle` / `setAndAllowWhileIdle`)
  - `AudioManager`, `AudioFocusRequest` (`AUDIOFOCUS_GAIN`), `KeyEvent.KEYCODE_MEDIA_PAUSE`, and `SharedPreferences`
- **Dependencies**: AndroidX and Material only (no third-party libraries)

---

## How to Build and Run

### Prerequisites

- Android Studio with Android SDK platform **37** (`android-37.0`) installed
- An Android device or emulator running **Android 8.0 (API 26)** or higher

### Option 1: Android Studio

1. Open the project folder (`/home/mari/Projects/SleepFlow`) in Android Studio.
2. Wait for Gradle sync to finish.
3. Select a connected phone or emulator and click **Run** (`app`).

### Option 2: Command Line

Build the debug APK using Android Studio's bundled JDK:

```bash
JAVA_HOME=/opt/android-studio/jbr ./gradlew assembleDebug
```

The APK will be generated at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

To install it on a connected device with `adb`:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

To inspect audio focus and playback-stop diagnostics in Logcat, filter by tag `SleepFlowAudio`.

---

## Permissions

Declared in [`app/src/main/AndroidManifest.xml`](app/src/main/AndroidManifest.xml):

| Permission | Why it is needed |
| --- | --- |
| `android.permission.FOREGROUND_SERVICE` | Required on Android 9+ (API 28+) to run `SleepTimerService` in the foreground so the timer stays alive when the app is closed or the screen is off. |
| `android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Required on Android 14+ (API 34+) for `SleepTimerService` (`foregroundServiceType="mediaPlayback"`) to manage media volume fading and request audio focus from the background. |
| `android.permission.WAKE_LOCK` | Allows `SleepTimerService` to hold a timed `PARTIAL_WAKE_LOCK` so the countdown, 30-second fade ticks, and 1-second stop check run on time with the screen locked. |
| `android.permission.POST_NOTIFICATIONS` | Required on Android 13+ (API 33+) to show the ongoing countdown notification and its `+5 min` and `Cancel` buttons. If denied, the timer still runs in-app. |

---

## Phone Settings for Locked-Screen Use

Some phones restrict background work or lock-screen controls by default. For reliable overnight / screen-locked operation:

1. **Set Battery Usage to Unrestricted**:
   - Open **Settings → Apps → SleepFlow → Battery** (wording varies by device, e.g. *App battery usage* or *Battery optimization*) and choose **Unrestricted** / **Don't optimize**.
   - Without this, aggressive OEM battery managers may suspend the service or wake lock after the screen stays off.
2. **Allow Notifications & Lock Screen Display**:
   - Grant the **Notifications** permission on Android 13+ so the foreground countdown is visible.
   - In your phone's notification / lock-screen settings, ensure notifications are allowed on the lock screen if you want to see time left or use **+5 min** / **Cancel** from the lock screen (note: some devices still require unlocking before running notification action buttons).

---

## Known Limitations

- **Depends on target media app behavior**: SleepFlow stops playback by requesting `AUDIOFOCUS_GAIN` and sending `KEYCODE_MEDIA_PAUSE` via `AudioManager.dispatchMediaKeyEvent`. Media apps that ignore both mechanisms will continue playing; in that case, `isMusicActive()` remains `true` after 1 second, SleepFlow reports that media could not be paused, and keeps `STREAM_MUSIC` muted until you reopen the app.
- **No fade on fixed-volume devices**: If `AudioManager.isVolumeFixed()` returns `true` (such as certain HDMI/TV outputs), volume changes are skipped and the 30-second fade has no effect.
- **System volume restrictions**: If the device blocks `setStreamVolume` with a `SecurityException` (for example under strict Do Not Disturb policies on some ROMs), SleepFlow logs a warning without crashing, and the fade/restore cannot adjust volume.
- **Process kill cancels active countdown (`START_NOT_STICKY`)**: The target end timestamp is kept in memory inside `SleepTimerService`. If the OS forcibly terminates the process mid-countdown, the running timer does not resume automatically — though if it was killed during the 30-second fade, SleepFlow restores the saved pre-fade media volume on the next app launch.
- **Manual volume changes during the fade**: The pre-fade media volume is captured once when remaining time enters the final 30 seconds. Adjusting the hardware volume buttons during those 30 seconds will be overwritten on the next fade tick and restored to the captured pre-fade volume afterward.
- **Duration range**: Custom and extended (`+5 min`) durations are clamped between `1` and `180` minutes.
