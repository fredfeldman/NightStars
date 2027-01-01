# NightStars

Android app that shows where the stars are by drawing them over the live camera picture.

<img src="docs/screenshot.png" width="300" alt="NightStars with the camera off, facing west: Vega, Hercules, Corona Borealis and Boötes with their names and constellation lines">

*Shown with the camera switched off.*

- About 5,000 naked-eye stars, 88 constellations, the Sun, the Moon and the five bright planets
- **Tap** anything to identify it; **pinch** to zoom
- **Find** a star, planet or constellation and follow the arrow to it
- **Align** lets you drag the sky onto a real star or the Moon to correct compass error
- **Camera** switches between the camera picture and a plain dark sky
- **Red light** protects night vision
- Tap the heading at the top to enter a location by hand

Works offline; the app has no internet permission. Needs Android 11+ and a phone with a compass.

## Install

Download the APK from the [latest release](https://github.com/fredfeldman/NightStars/releases/latest) and open it on
your phone. Android will ask you to allow installs from your browser or file manager.

## Build

```
./gradlew testDebugUnitTest assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Needs JDK 17 and Android SDK 34.

## Code

| File | Role |
| --- | --- |
| `Astro.kt` | Sidereal time, precession, Sun/Moon/planet positions |
| `Projector.kt` | Sky direction to screen pixel, compass correction, alignment |
| `Orientation.kt` | Smoothed rotation-vector sensor |
| `CameraPreview.kt` | Camera2 preview and its field of view |
| `SkyView.kt` | Drawing and gestures |
| `MainActivity.kt` | Screen, permissions, location, search |

Star data comes from [d3-celestial](https://github.com/ofrohn/d3-celestial) (BSD-3-Clause, licence bundled in
`app/src/main/assets`). `tools/build-catalog.mjs` regenerates the bundled files.

## License

Copyright (C) 2027 fredfeldman

NightStars is free software: you can redistribute it and/or modify it under the terms of the GNU General Public
License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later
version. It is distributed WITHOUT ANY WARRANTY; see [LICENSE](LICENSE) for details.

SPDX-License-Identifier: GPL-3.0-or-later

The bundled star data keeps its own BSD-3-Clause license, in `app/src/main/assets/d3-celestial-LICENSE.txt`.
