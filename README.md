# Arctern

<p align="center">A private, offline flight logbook for Android.</p>

<p align="center"><img src="fastlane/metadata/android/en-US/images/icon.png" width="128" alt="Arctern logo"></p>

<p align="center">
  <a href="https://github.com/u8cat/arctern/releases">
    <img src="https://img.shields.io/github/v/release/u8cat/arctern" alt="Release">
  </a>
  <a href="https://github.com/u8cat/arctern/actions/workflows/build.yml">
    <img src="https://github.com/u8cat/arctern/actions/workflows/build.yml/badge.svg?branch=main" alt="Build">
  </a>
  <a href="LICENSE">
    <img src="https://img.shields.io/github/license/u8cat/arctern" alt="License: BSD-2-Clause">
  </a>
  <img
    src="https://img.shields.io/badge/privacy-100%25%20local%20%E2%80%94%20no%20tracking-green"
    alt="Privacy: 100% local, no tracking"
  >
</p>


## Features

- **Log flights** — scheduled and actual times with takeoff and landing, gates, runways, seats, prices, codeshares, cancellations, diversions and more. Attach a GPX or KML track for the distance flown and, from a timed track, the actual times.
- **Trip cards** — your flights as boarding-pass cards, with everything important at a glance.
- **Dashboard** — your next flight, or the one you're on, with its countdown; fill in its gate, seat and times as they happen, set an estimated departure when it runs late, and finish the flight you just took.
- **Flight passports** — one for all time and one for each year, each in its own design: your flights page by page: every route on a world map, countries, airports, airlines, aircraft, seats, delays, money spent, emissions, records, a flying calendar and milestones; share any page as a picture, light or dark.
- **Stats** — totals, delays, emissions, records, spending, milestones and rankings, for all years or one.
- **Globe & map** — every route as a great circle on a globe or a flat map, colored by how often you flew it; offline with the world map that comes with the app, with more detail online.
- **Seat maps** — draw an airline's cabin from above to real size, deck by deck, with its rows, exits, galleys, lavatories, bassinets and wing, or add hundreds of airline cabins at once from a seat map package; use one for your aircraft and see the seats you sat in; share or save it as a file or a picture.
- **Import & export** — CSV (including my.flightradar24.com exports), JSON, and full ZIP backups with tracks and airline icons. Imports merge with the flights you have, and you settle any differences.

## Screenshots

<table>
  <tr>
    <td style="border: 1px solid #d0d7de; padding: 8px;"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="200" height="414" style="object-fit: contain; width: 200px; height: 414px;" alt="Screenshot 1"></td>
    <td style="border: 1px solid #d0d7de; padding: 8px;"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="200" height="414" style="object-fit: contain; width: 200px; height: 414px;" alt="Screenshot 2"></td>
    <td style="border: 1px solid #d0d7de; padding: 8px;"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="200" height="414" style="object-fit: contain; width: 200px; height: 414px;" alt="Screenshot 3"></td>
  </tr>
  <tr>
    <td style="border: 1px solid #d0d7de; padding: 8px;"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="200" height="414" style="object-fit: contain; width: 200px; height: 414px;" alt="Screenshot 4"></td>
    <td style="border: 1px solid #d0d7de; padding: 8px;"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="200" height="414" style="object-fit: contain; width: 200px; height: 414px;" alt="Screenshot 5"></td>
    <td style="border: 1px solid #d0d7de; padding: 8px;"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="200" height="414" style="object-fit: contain; width: 200px; height: 414px;" alt="Screenshot 6"></td>
  </tr>
</table>

## Usage

Tap **+** in *My Flights* and enter at least a date and the two airports (IATA or ICAO codes); everything else is optional. To try Arctern with demo data, tap **Load sample flights** in **Settings**.

## Download

Get the APK from the [Releases page](https://github.com/u8cat/arctern/releases).

## Build

You need JDK 17 and the Android SDK 36 (Android Studio has both). The app runs on Android 8.0 and later.

```bash
git clone --recurse-submodules https://github.com/u8cat/arctern.git
cd arctern/android-app
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/arctern-*-debug.apk
```

The world map (from Protomaps), label fonts (from protomaps/basemaps-assets), stars (from the HYG database) and exchange rates the app comes with are in [arctern-data](https://github.com/u8cat/arctern-data), a submodule at `data/`, about 10 MB: in a clone made without `--recurse-submodules`, run `git submodule update --init`. The debug build installs as **Arctern Debug**, next to a release build and with its own data. How the app works inside (data model, statistics, data checks, file formats, network requests) is specified in [docs/technical.md](docs/technical.md).

## Privacy

- **Local** — your logbook stays in a database on your device. No account, no cloud, no analytics or tracking.
- **Works offline** — everything, the globe and map included, works without a network. Six online services are optional and off until you turn them on, on the welcome screen or in Settings → Online services:
  - map detail from OpenFreeMap (tiles.openfreemap.org), which sees the map area you view;
  - runway and gate lookups, which send the points where an attached track takes off, lands, stops, starts and ends (only those within 6 km of an airport) to an OpenStreetMap Overpass server (overpass-api.de, or maps.vk.com when it is busy);
  - exchange rates: the app comes with monthly rates up to its release; this downloads the months since from Frankfurter (api.frankfurter.dev), the same for everyone, sending nothing about your flights;
  - aircraft photos from Planespotters.net (api.planespotters.net), which is sent the registration of an aircraft whose page you open; the photos are shown, not saved;
  - aircraft details from adsbdb.com, which is sent the registration you look up;
  - flight and aircraft data from Flightera (flightera.net) with your own API key, which is sent with the flight number and date, or the registration, you look up. The key is kept on your device and in your backups.
- **Your data** — export it any time as CSV, JSON or a full backup, and delete it from the app whenever you like.

## Data sources

- Emission factors: UK Department for Energy Security and Net Zero, greenhouse gas conversion factors 2026; contains public sector information licensed under the [Open Government Licence v3.0](https://www.nationalarchives.gov.uk/doc/open-government-licence/version/3/).
- Exchange rates: Arctern's monthly averages of free official rates, among them the European Central Bank's, the National Bank of Kazakhstan's and Colombia's TRM (Superintendencia Financiera de Colombia, [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)), made in [arctern-data](https://github.com/u8cat/arctern-data) and bundled with the app under CC BY-SA 4.0; updated online from [Frankfurter](https://frankfurter.dev) (open source) if you turn it on.

## License

This app is released under the BSD 2-Clause “Simplified” License.

The initial version of this app is based on [Luchowl/flybook](https://github.com/Luchowl/flybook) ([MIT License](./android-app/app/src/main/assets/licenses/Flybook.txt)). Bundled airport time zones are from [mwgg/Airports](https://github.com/mwgg/Airports) ([MIT License](./android-app/app/src/main/assets/licenses/mwgg-Airports.txt), © 2014 mwgg). The cities airports are sold under (New York for Newark, Paris for Beauvais) are adapted from [OpenTravelData](https://github.com/opentraveldata/opentraveldata) ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)): only those cities were taken. The country of each aircraft registration prefix is adapted from Wikipedia's [List of aircraft registration prefixes](https://en.wikipedia.org/wiki/List_of_aircraft_registration_prefixes) ([CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), as is that table). The map's world map is OpenStreetMap data (© OpenStreetMap contributors, [ODbL](https://opendatacommons.org/licenses/odbl/)) from [Protomaps](https://protomaps.com); its labels use Noto Sans ([SIL Open Font License](./android-app/app/src/main/assets/licenses/Noto-Sans-OFL.txt)); the stars behind the globe are from the [HYG database](https://codeberg.org/astronexus/hyg) by David Nash, cut down to magnitude 6.5 ([CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), as is that star data); the map engine is [MapLibre Native](https://github.com/maplibre/maplibre-native) (BSD 2-Clause; its notices in [MapLibre-Native-Android.txt](./android-app/app/src/main/assets/licenses/MapLibre-Native-Android.txt)). Country flags are from [flag-icons](https://github.com/lipis/flag-icons) 7.6.0 (MIT License, © 2013 Panayiotis Lipiridis; license in [android-app/app/src/main/assets/flags/LICENSE](android-app/app/src/main/assets/flags/LICENSE)). Airline logos are the airlines' trademarks, shown only to identify the airline.
