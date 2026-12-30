# Third-Party Open-Source Notices

**陪伴空间 (Companion Space)** is licensed under the [MIT License](LICENSE).

The following tables list direct dependencies and build tools. Their licenses and notices also apply to redistributions. Bundled data can have separate terms.

---

## Packaged Runtime & Build Dependencies (Apache License 2.0)

| Component | Artifact / Group | Version | License |
| :--- | :--- | :---: | :---: |
| **Kotlin Standard Library & Plugins** | `org.jetbrains.kotlin:*` | `2.0.21` | Apache-2.0 |
| **Kotlin Symbol Processing (KSP)** | `com.google.devtools.ksp` | `2.0.21-1.0.28` | Apache-2.0 |
| **Kotlinx Coroutines** | `org.jetbrains.kotlinx:kotlinx-coroutines-android` | `1.9.0` | Apache-2.0 |
| **Kotlinx Serialization JSON** | `org.jetbrains.kotlinx:kotlinx-serialization-json` | `1.7.3` | Apache-2.0 |
| **Android Gradle Plugin** | `com.android.application` | `8.9.1` | Apache-2.0 |
| **AndroidX Core KTX** | `androidx.core:core-ktx` | `1.15.0` | Apache-2.0 |
| **AndroidX Core SplashScreen** | `androidx.core:core-splashscreen` | `1.2.0` | Apache-2.0 |
| **AndroidX Lifecycle** | `androidx.lifecycle:lifecycle-*` | `2.8.7` | Apache-2.0 |
| **AndroidX ExifInterface** | `androidx.exifinterface:exifinterface` | `1.3.7` | Apache-2.0 |
| **AndroidX Activity Compose** | `androidx.activity:activity-compose` | `1.9.3` | Apache-2.0 |
| **AndroidX Navigation Compose** | `androidx.navigation:navigation-compose` | `2.8.5` | Apache-2.0 |
| **AndroidX WebKit** | `androidx.webkit:webkit` | `1.12.1` | Apache-2.0 |
| **Jetpack Compose & Material 3** | `androidx.compose:compose-bom` (`ui`, `ui-graphics`, `ui-tooling`, `ui-tooling-preview`, `material3`, `animation`, `material-icons-extended`) | `2024.12.01` | Apache-2.0 |
| **Dagger Hilt** | `com.google.dagger:hilt-android`, `hilt-android-compiler` | `2.52` | Apache-2.0 |
| **AndroidX Hilt Integrations** | `androidx.hilt:hilt-navigation-compose`, `hilt-work`, `hilt-compiler` | `1.2.0` | Apache-2.0 |
| **AndroidX Room** | `androidx.room:room-runtime`, `room-ktx`, `room-compiler` | `2.6.1` | Apache-2.0 |
| **AndroidX DataStore Preferences** | `androidx.datastore:datastore-preferences` | `1.1.1` | Apache-2.0 |
| **AndroidX WorkManager** | `androidx.work:work-runtime-ktx` | `2.10.0` | Apache-2.0 |
| **AndroidX Media3 (ExoPlayer)** | `androidx.media3:media3-exoplayer`, `media3-ui` | `1.5.1` | Apache-2.0 |
| **AndroidX CameraX** | `androidx.camera:camera-core`, `camera2`, `lifecycle`, `view` | `1.4.1` | Apache-2.0 |
| **ZXing Core (QR Decoding)** | `com.google.zxing:core` | `3.5.3` | Apache-2.0 |
| **OkHttp** | `com.squareup.okhttp3:okhttp` | `4.12.0` | Apache-2.0 |
| **Coil Compose** | `io.coil-kt:coil-compose` | `2.7.0` | Apache-2.0 |
| **Jetpack Glance (AppWidgets)** | `androidx.glance:glance-appwidget`, `glance-material3` | `1.1.1` | Apache-2.0 |
| **AndroidX Health Connect Client** | `androidx.health.connect:connect-client` | `1.1.0` | Apache-2.0 |
| **Gradle Wrapper** | `gradle/wrapper/gradle-wrapper.jar`, `gradlew` | `8.11.1` | Apache-2.0 |

## Bundled data

OkHttp includes `okhttp3/internal/publicsuffix/publicsuffixes.gz`, compiled from the [Public Suffix List](https://publicsuffix.org/list/public_suffix_list.dat). That data is distributed under the [Mozilla Public License 2.0](https://www.mozilla.org/en-US/MPL/2.0/). Keep its accompanying `okhttp3/internal/publicsuffix/NOTICE` in the APK.

---

## Geospatial Data Attributions

Map tiles and reverse-geocoding results fetched on demand by the optional Location / Map features come from the following geospatial data providers:

| Provider | Attribution & License |
| :--- | :--- |
| **OpenStreetMap & Nominatim** | ODbL 1.0, `© OpenStreetMap contributors` (<https://www.openstreetmap.org/copyright>) |
| **Esri World Imagery / Street Map** | `Tiles © Esri` (memory-only cache `<= 30 min` TTL; never persisted to disk) |

---

## Test-Only Dependencies (Not Packaged into Release APKs)

| Component | Artifact | Version | License |
| :--- | :--- | :---: | :---: |
| **JUnit 4** | `junit:junit` | `4.13.2` | EPL-1.0 |
| **Kotlinx Coroutines Test** | `org.jetbrains.kotlinx:kotlinx-coroutines-test` | `1.9.0` | Apache-2.0 |
| **MockK** | `io.mockk:mockk` | `1.13.13` | Apache-2.0 |
| **OkHttp MockWebServer** | `com.squareup.okhttp3:mockwebserver` | `4.12.0` | Apache-2.0 |
| **Robolectric** | `org.robolectric:robolectric` | `4.14.1` | MIT |
| **AndroidX Test Core** | `androidx.test:core` | `1.6.1` | Apache-2.0 |
| **AndroidX Room Testing** | `androidx.room:room-testing` | `2.6.1` | Apache-2.0 |
| **Cash App Turbine** | `app.cash.turbine:turbine` | `1.2.0` | Apache-2.0 |

---

## License Texts Reference

- **Apache License 2.0**: <https://www.apache.org/licenses/LICENSE-2.0>
- **MIT License**: <https://opensource.org/licenses/MIT>
- **Eclipse Public License 1.0 (EPL-1.0)**: <https://www.eclipse.org/legal/epl-v10.html>
- **Open Database License 1.0 (ODbL 1.0)**: <https://opendatacommons.org/licenses/odbl/1-0/>
