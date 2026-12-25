# Car Mirror

Shows your Android phone's screen on an Android Auto car display **while parked**.

## Requirements

- Phone with Android 15 or newer
- A car or head unit with Android Auto (CarPlay-only cars won't work)

## Install

1. Build the APK (below), copy it to the phone and install it.
2. In the phone's Android Auto settings, tap **Version and permission info** 10 times to turn on developer mode.
3. Open the ⋮ menu → **Developer settings** → turn on **Unknown sources**.
4. Reconnect the phone to the car. If Car Mirror isn't in the car's app list, check Android Auto's
   **Customize launcher** setting.

## Use

1. On the phone, open **Car Mirror** → **Start mirroring** → allow screen capture.
2. While parked, open **Car Mirror** on the car screen.

## Limits

- Android Auto closes the app when the car moves. This is intentional; don't work around it.
- View only: control the phone on the phone, not on the car screen.
- Audio isn't captured by this app.
- Protected video (Netflix, etc.) and other secure screens appear black.
- Mirroring stops if the phone is locked; just start it again.
- Not suitable for Google Play as is: Android Auto only accepts games as parked apps, so the manifest
  declares `appCategory="game"`. Google could stop sideloaded apps like this from appearing.

## Build

Needs JDK 17+ and the Android SDK (platform 35), with `ANDROID_HOME` set.

```
./gradlew testDebugUnitTest assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## How it works

`PhoneActivity` gets capture consent and starts `MirrorService`, which owns the screen capture.
`CarActivity` runs on the car display and hands its surface to the service through `Mirror`, so
frames go straight from the phone's display to the car's with no encoding or network.
