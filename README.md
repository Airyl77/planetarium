# Planetarium

A virtual planetarium for Android 17 (runs on Android 12 and later). It shows the sky above your current
location, right now, and works entirely offline.

- **Point the phone** at the sky and the view follows it, using the motion sensors corrected to true north.
- **Drag** to look around by hand. This stops following the phone; the compass button starts it again.
- **Pinch**, double-tap or use the + and − buttons to zoom, from a 130° field down to 0.5°.
- **Tap** a star, planet, the Moon or a Messier object for its details.
- **Search** for a planet, star, constellation or Messier object and the view turns to it. If you then follow the
  phone again, an arrow shows which way to turn. Greek letters can be spelled out, as in "alpha lyr".
- The layers button switches constellation lines, names, Milky Way, deep-sky objects, ground, grid and a red
  night-vision screen on and off.
- The location button lets you enter a place by hand. Only approximate location is ever requested.

## Build

Open the folder in Android Studio, or with the Android SDK installed and `ANDROID_HOME` set:

    ./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
    ./gradlew installDebug         # onto a connected phone
    ./gradlew testDebugUnitTest    # also draws screenshots into app/build/screenshots

## How it works

| File | Role |
| --- | --- |
| `Astronomy.kt`, `SolarSystem.kt` | Sidereal time, precession, positions of the Sun, Moon and planets |
| `SkyCamera.kt` | Viewing direction, zoom and the stereographic projection |
| `OrientationSensor.kt` | Phone orientation to viewing direction |
| `SkyRenderer.kt` | Draws the sky and finds what was tapped |
| `SkySearch.kt` | Finds objects by name |
| `SkyView.kt` | Gestures and animation |
| `PlaceProvider.kt` | Current, saved or typed-in location |
| `MainActivity.kt` | Buttons, dialogs and text |

Positions are tested against PyEphem to within 0.15°. Atmospheric refraction, which lifts objects at the very
horizon by about half a degree, is not modelled, and the sky is shown dark in daytime too.

## Data

41,411 stars to magnitude 8, constellations, Messier objects and Milky Way outlines come from
[d3-celestial](https://github.com/ofrohn/d3-celestial) (BSD-3, see `app/src/main/assets/DATA_LICENSE.txt`).
`tools/build_catalog.py` regenerates the asset files.
