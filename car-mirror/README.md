# Car Mirror

One Android app for a car with Android Auto, with three options:

| Option | While parked | While driving |
|---|---|---|
| Updates read aloud | Yes | Yes |
| Website on the car screen | Yes | No |
| Phone screen on the car screen | Yes | No |

Choose between them on Car Mirror's phone screen.

**[Download the APK](download/car-mirror.apk)** (test build)

<img src="screenshots/briefing-option.png" width="220"> <img src="screenshots/briefing.png" width="220"> <img src="screenshots/website-option.png" width="220"> <img src="screenshots/mirroring.png" width="220">

*Screenshots from an emulator. In the last one, the box at the top left is a simulated car display.*

## Requirements

- Phone with Android 15 or newer
- A car or head unit with Android Auto (CarPlay-only cars won't work)

## Install

1. Download the APK above on the phone and install it. Remove the older separate Spoken Briefing app if you have it.
2. In the phone's Android Auto settings, tap **Version and permission info** 10 times to turn on developer mode.
3. Open the ⋮ menu → **Developer settings** → turn on **Unknown sources**.
4. Reconnect the phone to the car. If Car Mirror isn't in the car's app list, check Android Auto's
   **Customize launcher** setting.

## Use

**Spoken updates:** open **Spoken Briefing** in the Android Auto app list and press play. It reads every update,
then checks each minute and reads anything new or changed until you pause. Music can play in between.

**Website:** in Car Mirror choose **Website**, enter the address, sign in on the phone,
then open Car Mirror on the car screen while parked. Sites that sign in through Google may refuse to
work inside an app.

**Phone screen:** in Car Mirror choose **Phone screen** → **Start mirroring** → allow screen capture,
then open Car Mirror on the car screen while parked.

### Connecting real updates

Without an address, Spoken Briefing reads built-in sample updates. To use real ones, enter an https
address that returns CSV:

```
title,text
Sales,Up 4 percent since yesterday
Deliveries,"42 of 44 on time, two delayed"
```

The optional access token is sent as `Authorization: Bearer <token>`. A Google Sheet published to the
web as CSV works, but anyone with that link can read it, so don't use one for confidential information.

## Limits

- Android Auto closes Car Mirror when the car moves. This is intentional; don't work around it.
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

`BriefingService` is a media browser service that uses the phone's text-to-speech voice. Only Android
Auto, the system and the app itself may read its updates.
