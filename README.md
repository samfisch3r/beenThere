# Been There

Been There is an Android application that helps you keep track of the cities and countries you've visited on an interactive world map.

## Features

- **Interactive Map & Country Highlighting**: View your pinned cities and automatically highlight visited countries (including enclave cutouts) using [osmdroid](https://github.com/osmdroid/osmdroid) and Natural Earth GeoJSON boundaries.
- **Place Search & Long-Press Pinning**: Search for cities or long-press anywhere on the map to reverse-geocode and log a visit with the year via the OpenStreetMap [Photon](https://photon.komoot.io/) API.
- **Cities & Countries Views**: Browse all visited cities (with country flags and visit year) and see a breakdown of visited countries and city counts.
- **Local Persistence & Backups**: Stores visits locally with [Room](https://developer.android.com/training/data-storage/room), supports Android Auto Backup / device-to-device transfer, and includes manual JSON backup export and import from the Cities and Countries screens.
- **Modern Material 3 UI**: Built with [Jetpack Compose](https://developer.android.com/jetpack/compose), edge-to-edge layout, dynamic color, and light/dark theme support.

## Tech Stack

- **Language**: Kotlin
- **UI**: Jetpack Compose, Material 3, Navigation Compose
- **Database**: Room + KSP
- **Serialization & Networking**: kotlinx.serialization, OkHttp, Photon (OpenStreetMap geocoding)
- **Map Engine**: OpenStreetMap (osmdroid)
- **Build & Dependencies**: Gradle Version Catalog (`gradle/libs.versions.toml`), Android Gradle Plugin 9

## Requirements

- **Minimum Android version**: Android 13 (API 33)
- **Compile SDK**: Android API 37.1

## Getting Started

1. Clone the repository.
2. Open the project in a recent version of Android Studio with Android SDK 37.1 installed.
3. Build and run the `:app` module, or run unit tests with `./gradlew :app:testDebugUnitTest`.

## License

This project is licensed under the Apache License 2.0 - see the [LICENSE](LICENSE) file for details.
