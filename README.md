# Weather

A minimal Android weather app for your current location, built with Kotlin and Jetpack Compose. Forecasts come from [Open-Meteo](https://open-meteo.com/): free, no account or API key.

## Features

- Current conditions: temperature, sky, feels-like, and today's high and low
- The next 24 hours, with the chance of rain when it's 20% or more
- 7-day forecast with each day's range on a shared temperature scale, and a dot for the current temperature
- Wind, humidity, chance of rain, UV index, sunrise and sunset
- °C or °F (with km/h or mph), defaulting to your phone's regional preference
- Town name from the system geocoder, when the phone has one
- Works offline: the last forecast is cached and shown with its age
- Material 3 Expressive theme with dynamic color, light/dark following the system
- Weather icons drawn in code (no icon packs or images)

## How to use

- **First run:** tap **Allow location** and grant approximate location.
- **Refresh:** the forecast updates when you open the app if it's more than 30 minutes old. Pull down to refresh now.
- **Units:** tap °C or °F in the top-right corner.
- **Problems:** if Open-Meteo can't be reached, the header says "Offline" and shows how old the forecast is. On GrapheneOS, check that the **Network** permission is allowed in App info.

## Data storage and privacy

The last forecast response, its time, your last coordinates and the place name are kept in a private `SharedPreferences` file named `forecast`. The unit choice is in `settings`. `allowBackup` is disabled.

Your coordinates, rounded to three decimals (about 100 m), are sent only to `api.open-meteo.com`. The place name comes from Android's geocoder, if the phone has one. Nothing else is sent anywhere. The app has no analytics and runs nothing in the background.

## Permissions

- `ACCESS_COARSE_LOCATION`: approximate location, to know which forecast to fetch. Asked on first run.
- `INTERNET`: to download the forecast from Open-Meteo.

## Credits

Weather data by [Open-Meteo.com](https://open-meteo.com/), licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

## Build & install

Requirements: JDK 17+ and the Android SDK (compileSdk 37). minSdk is 31 (Android 12). The build is limited to the `arm64-v8a` ABI.

```sh
./gradlew assembleDebug   # APK: app/build/outputs/apk/debug/
./gradlew installDebug    # install on a connected device or emulator
```

### Signing

Android only installs an update if it is signed with the same key as the installed app, so builds look for your own key in `~/Developer/tools/signing.properties`:

```properties
storeFile=/home/you/Developer/tools/local.keystore
storePassword=...
keyAlias=eclipse
keyPassword=...
```

The [Eclipse installer](https://itsjaspermilan.com/eclipse) creates this key the first time it runs. To make one by hand, use `keytool -genkeypair -keystore ~/Developer/tools/local.keystore -alias eclipse -keyalg RSA -keysize 4096 -validity 10000`. If the file is missing, Gradle falls back to the standard Android debug key. No key is stored in this repo, and builds are never signed with anyone else's key. Back your key up: if you lose it, you have to uninstall the apps (which wipes their data) before you can update them.

## Project structure

```
app/src/main/
  AndroidManifest.xml
  kotlin/dev/weather/
    MainActivity.kt   # Activity, theme, permission flow, forecast UI
    Forecast.kt       # Open-Meteo fetch and parsing, location, cache, units
    Glyphs.kt         # Weather icons drawn on a Canvas
  res/                # launcher icon and theme
```
