# DaveGPS

An old-fashioned handheld GPS for your Android phone: grey-green pixel LCD, chunky rubber
buttons, and no internet needed. The phone's own GPS receiver listens to the satellites directly.

The app does not ask for Android's internet permission, so it cannot go online. Your places
and trails stay on your phone.

<p>
  <img src="docs/satellite.png" width="24%" alt="Satellite page with sky view and coordinates">
  <img src="docs/map.png" width="24%" alt="Map page showing a recorded trail">
  <img src="docs/compass.png" width="24%" alt="Compass page pointing to a saved place">
</p>

## Install

You need an Android phone with GPS, running Android 8 or newer.

1. On the phone, download the APK from the [latest release](https://github.com/daveskura/DaveGPS/releases/latest).
2. Open it, and allow installs from your browser if Android asks. It may warn that the
   developer is unknown, which is normal for apps from outside the Play Store.
3. When the app asks for location, choose **Precise** and **While using the app**.

The first position can take several minutes. Stand outside with a clear view of the sky.

## Buttons

| Button | What it does |
|---|---|
| PAGE | Next page: Satellite, Map, Compass, Trip, Places, Setup |
| ▲ ▼ | Move through lists; zoom on the Map page |
| ENTER | Choose; on the Map page, start or stop recording a trail |
| MARK | Save where you are standing |
| LIGHT | Green backlight |

**To go to coordinates:** on the Places page choose ENTER POSITION and type or paste them, for
example `45.4215, -75.6972` or `N 45 25.290 W 75 41.832`.

**To open a location link:** tap a `geo:` link in another app and choose DaveGPS, then GO THERE
or SAVE. Links with only a street address will not work, because looking one up needs the internet.

## Good to know

- **Do not rely on this as your only navigation.** Carry a map and compass where it matters.
- The compass arrow points in a straight line. It knows nothing about roads, water or cliffs.
- There is no street map.
- Recording a trail keeps the GPS running with the screen off, which uses battery.
- Nothing is backed up. Uninstalling the app erases your places and trails.

## Build it yourself

Open the project in Android Studio and press Run, or use `./gradlew assembleDebug`.

## Check that an APK is genuine

Every official release is signed with the same key. You can check that a copy is genuine by comparing its
certificate fingerprint with this one:

- Package name: `io.github.daveskura.davegps`
- Certificate SHA-256:

```
1E:8C:7E:EB:C3:11:E7:5F:A1:B6:FC:02:10:BB:39:4C:C1:CD:C4:3D:1A:D3:10:C6:CA:69:14:D9:ED:34:14:29
```

To see the fingerprint of an APK, run `apksigner verify --print-certs DaveGPS.apk` (`apksigner` comes with the
Android SDK build tools). It prints the same value in lowercase without the colons. This is not the file
checksum that GitHub shows beside a download.

## Licence

[MIT](LICENSE)
