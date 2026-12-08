# Snore Tracker (Android)

An Android app that listens overnight and tells you whether you snored, when, and how much.
It runs on Android 8.0 and newer and uses no third-party libraries.

## Build and install

1. Install **Android Studio** (any recent version).
2. Unzip this folder, then in Android Studio choose **File → Open** and select the `SnoreTracker` folder.
   Wait for Gradle sync to finish. If Studio offers to upgrade the Android Gradle Plugin, accepting is fine.
3. On your phone, turn on **Developer options → USB debugging**, connect it by USB, and press **Run ▶**.
   Or use **Build → Build App Bundle(s) / APK(s) → Build APK(s)** and copy
   `app/build/outputs/apk/debug/app-debug.apk` to the phone to install it.

From a terminal: `./gradlew assembleDebug` (needs the Android SDK; Android Studio installs it).

## Using it

1. Put the phone on the nightstand, within about 1 m of your head, screen down, **plugged in**.
2. Tap **Start sleep tracking**. Allow the microphone and notification permissions.
3. In the morning tap **Stop & see results** (or Stop in the notification).
4. Open the night to see the verdict, a snore timeline, and short clips you can play back to check.

If the phone stops tracking during the night, set the app's battery usage to **Unrestricted**
(Settings → Apps → Snore Tracker → Battery). Some phones (Xiaomi, Huawei, Samsung) are aggressive about this.

## How detection works

`SnoreDetector.kt` analyses audio in 64 ms frames at 16 kHz:

- **Loudness vs. background**: it keeps a running estimate of the room's noise floor, so a fan or AC is ignored.
  A frame counts only when it is louder than the floor by the sensitivity margin (6–20 dB, default 12).
- **Pitch band**: snoring energy sits mostly at 45–500 Hz. A frame needs more than 55% of its energy there,
  which rejects speech, hiss, clicks and most TV sound.
- **Duration**: a run of such frames lasting 0.3–3.5 s becomes a candidate sound.
- **Rhythm**: snoring repeats with breathing. A candidate is counted as a snore when another one came
  1.5–12 s earlier and at least two others occurred within the last minute.

Each night is stored privately in the app's files (`files/sessions/<start time>/`): `events.csv`, plus up to
60 short WAV clips. Nothing leaves the phone.

## Limits

- It cannot tell *who* is snoring. A partner or pet in the room will be counted.
- Loudness is relative to the room (dB above background), not a calibrated sound level.
- It is a self-check, not a medical device. Loud nightly snoring with gasping or daytime sleepiness
  is worth raising with a doctor (possible sleep apnea).

## Files

| File | What it does |
|---|---|
| `SnoreDetector.kt` | Audio analysis and snore detection (FFT, noise floor, rhythm check) |
| `SnoreService.kt` | Foreground service: microphone, wake lock, saving events and clips |
| `Storage.kt` | Saving/loading nights, WAV writer, audio ring buffer, live state |
| `MainActivity.kt` | The screen: start/stop, live level, sensitivity, history, playback |
| `TimelineView.kt` | Bar chart of snores through the night |
