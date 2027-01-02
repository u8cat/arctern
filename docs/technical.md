# Arctern technical reference

How Arctern works inside: storage, statistics, data checks, file formats and network use. For maintainers; the README is for users.

It describes version 0.1.8 (version code 108, database version 7). Source paths are relative to `android-app/app/src/main/java/pl/u8cat/arctern/` unless they start with `android-app/` or a top-level folder.

> **Keeping it current.** This document is the specification: where the code disagrees with it, the code has a bug. Update the matching section in the same commit as the change.

## Overview

**Stack.** Kotlin 2.2.21, Jetpack Compose with Material 3 (BOM 2024.12.01), Room 2.8.5 (KSP), kotlinx.coroutines, org.json, MapLibre Native 2026.11.2-globe (OpenGL ES; maps and globe), AndroidSVG 1.4, core library desugaring. No dependency injection, analytics or networking library: the app's own requests use `HttpURLConnection` (MapLibre brings OkHttp for its tiles).

**Targets.** `minSdk` 26, `compileSdk`/`targetSdk` 36, JVM 17. Application id `pl.u8cat.arctern`, debug builds `.debug` ("Arctern Debug"). APKs: `arctern-<versionName>-<variant>.apk`. Permissions: `INTERNET` and `ACCESS_NETWORK_STATE`, and androidx.core's app-private `<applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (declared with `protectionLevel="signature"`, for receivers registered as not exported); the location and Wi-Fi permissions MapLibre's manifest asks for are removed from the merged one (`tools:node="remove"`).

**Structure.** The welcome screen shows until the online-services choice is made (`Online.chosen`). My Flights gets its year handle at ≥ 20 trips in ≥ 2 years. All tabs share one `ArcternViewModel`, the activity's (a tab's screens take their view models from the activity, not from their Navigation entry); shared state lives in process-wide singletons (`FlightRepository`, `EditHistory`, the settings, `AirlineIcons`, the import conflict queue, and the number of seat maps last counted, which a view model reports until its own count (a `COUNT` query) answers). Every flight change goes through the view model, which [enriches](#enrichment) the flight and records user edits in the [edit history](#edit-history-undo-and-redo). `MainActivity` isn't recreated on a change of orientation, screen size or layout, keyboard, navigation, dark mode, font size, density, language or layout direction (`configChanges`): Compose redraws, its state kept. A backup restored on the welcome screen is restored in the view model's scope, so it goes on if the screen is made again meanwhile; once it is done, the welcome screen on show then closes the welcome at once with the backup's services (`Online.confirm`), so the tour can't change them or the logbook; after a failure, the tour offers the services as they are then.

## Data model

### Database

- `arctern.db` (`data/AppDatabase.kt`): version 7, no destructive fallback, foreign keys on. `FlightDao.save` upserts or updates by id, never `INSERT OR REPLACE` (SQLite replaces by deleting, which would delete the payments).
- `data/FlightRepository.kt` reads a flight with its payments in one query (`FlightWithPrices`), saves both in one transaction and links the flight to its registration's [`aircraft`](#aircraft-table). It keeps `tracks` (no foreign key) and track files in step with `flights`: deleting flights removes their tracks and files, all of them in one transaction (`IN` lists of at most 500 ids, the bare aircraft then deleted once), the files after it; a track's `points` are read in parts of 500,000 characters (`substr`), as a long track's can be more than Android's 2 MB cursor window holds in one row; `clear()` and `replaceAll()` wipe all, drop a pending connection pass ([Migrations](#migrations)) and empty the [conflict queue](#import-merging-and-conflicts); `clear()` also deletes every [land travel](#land-travel), in the flights' transaction; `replaceAll()` keeps them (a CSV file holds flights only), unless given a backup's, which it stores in the flights' transaction.
- Encodings: **date** = epoch millis of 00:00 UTC on that date; **instant** = epoch millis, UTC; **wall value** = zone-less local date-time stored as if UTC; **clock** = hour and minute in two `Int` columns (`-1` = none); **offset** = minutes east of UTC.

### `flights` table

`data/Flight.kt`: 65 columns, plus `payments` ([`prices`](#prices-table)). Defaults: strings `""` (never null), booleans `false`, nullable types null. Room uses a secondary constructor of all columns; the primary one (`copy`, equality) also takes the payments.

| Columns (type) | Meaning |
|---|---|
| `id` (String) | Primary key; imported and restored ids kept. |
| `flightDate` (Long) | Local date of the scheduled departure, as trackers give it; a fixed [anchor](#flight-times). |
| `flightNumber`; `airlineIata`, `airlineIcao`, `airlineName` | Marketing flight number ("XQ123"); ticketing airline. |
| `operatingAirlineCode`, `operatingAirlineName`, `operatingFlightNumber` | Codeshare operator (IATA or ICAO code) and its flight number (from the form: the operating airline's code, then the digits typed, as for `flightNumber`; none without an operating airline). |
| `departureIata/Icao`, `arrivalIata/Icao` | A typed code goes to `…Iata`. Lookups use `iata.ifEmpty { icao }`. |
| `departure…`, `arrival…` `Name`, `City`, `Country` | As on the flight date; country as named in `airports.json`. |
| `divertedTo` | Code of the airport landed at (trimmed, upper-cased). |
| `aircraftType`, `aircraftName`, `registration` | Type code, type name, tail number. |
| `seatNumber`, `cabinClass`, `seatType`, `flightReason` | Seat: from the form trimmed and upper-cased (`12A`). Class: Economy, Premium Economy, Business, First, Private or other text. Seat type: Window, Middle, Aisle. Reason: Leisure, Business, Crew, Other. |
| `depHour`, `depMinute`, `arrHour`, `arrMinute` (Int, −1) | Scheduled clocks, kept only while the zone is unknown. |
| `depLocalDate`, `arrLocalDate` (Long?) | A waiting clock's date; `depLocalDate` only if not `flightDate`; null `arrLocalDate` = first such time after departure. |
| `depUtc`, `arrUtc`, `actualDepUtc`, `actualArrUtc`, `takeoffUtc`, `landingUtc` (Long?) | Scheduled, actual gate and runway instants. |
| `actualDepLocal`, `takeoffLocal`, `actualArrLocal`, `landingLocal` (Long?) | Wall values while that side's zone is unknown. |
| `depUtcOffset`, `arrUtcOffset` (Int?) | Offset at the side's anchor time; null = zone unknown. Times show at it only where the zone is unknown (else at their own instant's offset); also used for time zones crossed. |
| `scheduledEstimated` | Scheduled times are estimates. |
| `depTerminal`, `depGate`, `depRunway`, `arrTerminal`, `arrGate`, `arrRunway`, `baggageBelt` | Free text. |
| `bookingReference` | Booking reference; purchase date is [`Payments.boughtOn`](#totals-1). |
| `aircraftId` (Long?) | [Aircraft](#aircraft-table) of `registration`, set on save; foreign key, nulled when the aircraft goes. |
| `grouped` | Continues the previous flight's trip ([Trips](#trips-and-connections)). |
| `durationMinutes` (Int, 0) | Gate to gate; 0 = unknown ([Duration](#duration)). |
| `durationEstimated` | The app estimated `durationMinutes` (from the distance, or from two clocks while a zone is unknown); false for one given (typed, or a file's) or measured. |
| `distance` (Double, 0.0); `trackDistance` (Double?) | km: `trackDistance` (the attached track's length in the air, to the meter), else the airport geodesic, else the stored or imported value. |
| `cancelled`; `confirmed` | Not flown (out of statistics and the map, still checked); data confirmed by the user, silencing ⚠️ warnings. |
| `notes`, `dataSource` | User's notes; where the data came from. |

### `prices` table

`data/Payments.kt`, one row per transaction (in memory `Flight.payments`, `Payment`): key `flightId` (foreign key, cascade delete) + `seq` (1, 2, … as given); `amount` (REAL; negative = money back, e.g. a refund); `currency` (ISO 4217; empty for points); `method` (foreign key to `payment_methods`, null = unknown); `adjustment` (REAL ≥ −1, the method's fee + or cashback − as a fraction; cost = `amount × (1 + adjustment)`); `payee` (foreign key to `payees`); `item` (`Ticket`, `Taxes & fees`, `Seat`, `Baggage`, `Upgrade`, `Change fee`, `Other`); `date` (null = unknown). A trip's payments sit on its first flight. Saving a flight replaces its rows; ids of methods or payees that no longer exist become null.

### `payment_methods` and `payees` tables

- `payment_methods`: `id`, `name`, `type` (`Debit card`, `Credit card`, `Bank account`, `Mobile wallet`, `Cash`, `Points`, `Voucher`), `defaultAdjustment` (≥ −1; copied into new payments with the method, not into existing ones). A `Points` method is a points or miles program ("Flying Blue") with `unit` ("miles"; empty = "points"), `pointValue` (REAL, per point; null = not valued) and `pointCurrency`, empty for other types.
- `payees`: `id`, `name`, `type` (`OTA`, `Travel agent`). Airlines are only the built-in payees 1 `[Ticket airline]` and 2 `[Operating airline]` (types `Ticket airline`, `Operating airline`), created with the table and kept by every clear or restore; they stand for the flight's airline name, operating falling back to ticketing.

Names compare trimmed, case-insensitively, with the type. One in use can't be deleted, only merged into another, which takes over its uses; methods merge only within points or within money. Merges and deletions aren't [edit history](#edit-history-undo-and-redo) steps.

### `aircraft` table

`data/Aircraft.kt`, as the user looked it up (not per flight date): `id`; `registration` (trimmed, upper-cased; indexed, not unique); `model` ("Airbus A320-214"); `typeCode` (ICAO); `serialNumber` (text); `built` (`2007`, `2007-11` or `2007-11-15`); `modeS` (hex); `airline`, `airlineCode`, `operator`, `operatorCode`, `country`; `photo` ([file](#files-outside-the-database) name), `photoCredit`; `seats`; `seatMapId` ([seat map](#seat-map-tables), which other aircraft may share; indexed; nulled when the map is deleted).

`seats`: cabins F, C, W, Y in order, letter and count, empty cabins left out (`F8 C78 W52 Y371`). Read from text with any separators, J as C; another letter or a repeated cabin can't be read.

Saving a flight links it to the first aircraft with its registration, creating a registration-only one if none; each flight keeps its own registration. After each save, delete or clear, an aircraft no flight links to that holds only a registration (no seat map) is deleted.

### Seat map tables

`data/SeatMap.kt`. Maps lie on a grid of 1 cm cells of the real cabin (`SeatMap.CELL`, 0.32 dp at 32 dp/m); positions count cells from a deck's front left corner, `x` across, `y` front to back. All parts have `mapId` (foreign key, cascade delete).
- `seat_maps`: `id`; `airline`, `name` (the user's; together the label, `Emirates A388A`; empty on maps from before names); `typeCode` (ICAO, upper-cased; empty = unknown); `wingSweep` −10…60, `wingTrailing` −30…45 (wing leading and trailing edge sweep in degrees; 0 = square to the fuselage, less = forward; null = type's).
- `seat_decks`: key `mapId` + `deck` (0 main, 1 upper); `width` 40…1200, `length` 40…8000 (cells between the walls); `wingFirst`, `wingLast` (cells the wing root spans; null = none); `tailFrom`, `tailWidth` (the cabin narrows into the tail from that cell's front to that share of its width at its back, 0.3…1; null = type's); `noseTo`, `noseWidth` (that share of the width at the front, 0.3…1, 1 = straight walls, full width from that cell's front; null = type's).
- `seat_seats`: key `mapId` + `rowNumber` + `letter`; `deck`; `cabin` `F`/`C`/`W`/`Y`; `w` × `h` cells from `x`, `y` (its solid part; 1…400 each way); `angle` (degrees clockwise, −60…60, the whole seat about its middle); `facesBack` (turned round).
- `seat_marks`: key `mapId` + `seat` (`12F`) + `mark` (`noWindow`, `noRecline`, `blocked`, `extraLegroom`).
- `seat_facilities`: key `mapId` + `facility` (index in the map's list, decks in order); `deck`; `kind`: `lavatory`, `accessibleLavatory`, `shower`, `galley`, `closet`, `bar`, `snackBar`, `stairs`, `other` (plain box, no pictogram), `partition`, `curtain` (lines on cell edges, taking no room), `jumpSeat`, `table`, `ottoman` (footrest), `bassinet`.
- `seat_boxes`: key `mapId`, `facility` (foreign key, cascade, indexed), `x`, `y`, `w`, `h`. Partitions and curtains are lines: `h` 0 (`x`…`x + w` at `y`) or `w` 0 (`y`…`y + h` at `x`).
- `seat_doors`: key `mapId` + `deck` + `side` (0 left, 1 right) + `y`: an exit door over cells `y`…`y + h`.

Wing angles, taper and nose: each pair both or neither. New rows' seats (`SeatMap.FOOTPRINTS`, cm across × front to back): first 80 × 130, business 70 × 100, premium economy 60 × 100, economy 50 × 80; aisles 50 (`SeatMap.AISLE`); 10 between the walls and the widest row (`SeatMap.SIDE`). A type's cabin width is the maker's (`SeatMaps.cabinWidth`: A320 3.70 m); its cabin length, by exact ICAO type code, that of the seat map package's maps of the type (`SeatMaps.cabinLength`: A320 27.29 m; upper decks of the A380 46.15 m, 747-400 18.43 m, 747-8 22.16 m; none for other types or upper decks).

A facility is one item as the user made it, however many boxes (two lavatories side by side are two). Its boxes join up: each shares an edge with another, or a line touches or crosses a box or line. Rows 1–998, numbered across both decks; letters A–Z.

Saving normalizes a map, which needs a seat:
- deck sizes within bounds;
- seats inside their deck, with a cabin, each `12F` once (first kept), angles −60…60, ordered by row, then across; a seat whose solid part overlaps an earlier one's by more than 0.01 cell is dropped (separating axes on `SeatMap.Seat.cushion`: its cells less 3.125 per side and 15.625 behind its back, in front if facing backward, each at most a quarter of its cells, turned by its angle about its middle);
- boxes inside their deck (lines for partitions and curtains, else ≥ 1 cell each way), none over a seat's solid part or an earlier box's cells; each joined-up group of a facility's boxes is its own facility; facilities without boxes go;
- doors inside the walls; doors on one wall that meet or overlap merge;
- wing, taper and nose inside the deck, else dropped (the nose cell at least the second); widths and wing angles within bounds.

An aircraft given a map (picked, or saved new from its page) gets the map's counts as its `seats`, blocked seats excluded, only when it has none (`SeatMaps.seatsWith`, `SeatMapDao.fillSeats`): a map picked by mistake never overwrites the user's. Nothing else changes an aircraft's `seats`: saving a changed map, a seat map package replacing one, taking a map from an aircraft, or deleting it. Unused maps stay.

### `tracks` table

`data/FlightTrack.kt`: `flightId` (primary key; one track per flight), `name` (original file name), `points` (`"lat,lon;lat,lon;…"`, `%.6f`, no altitudes or times).

### `land_travels` table

`data/LandTravel.kt` ([Land travel](#land-travel)): `id` (TEXT, primary key, a UUID); `travelDate` (date: the departure's local date, as `flightDate`); `departureIata`, `departureIcao`, `arrivalIata`, `arrivalIcao` (TEXT, the reference data's codes of the airports picked); `departureUtc`, `arrivalUtc` (instants, the arrival not before the departure). No foreign keys or indices. `LandTravelDao` reads them in `departureUtc` order and saves by upsert.

### Files outside the database

- **Original track files:** `filesDir/tracks/<hex SHA-256 of the UTF-8 flightId>`, as attached.
- **Aircraft photos:** `filesDir/aircraft-photos/<aircraftId>-<millis>.jpg`, a new name per photo (old file deleted); ≤ 2048 px on the longer side, JPEG quality 90 (made upright by `ImageDecoder` on Android 9+).
- **Track previews:** `noBackupFilesDir/track-previews/<same hash>`: `{"v":2,"points":n,"maxAltitude":m|null,"profile":[…],"path":[lat,lon,…]}`; `profile`: ≤ 240 integer buckets, each its slice's highest altitude in meters; `path`: ≤ 500 points by Ramer–Douglas–Peucker (longitude scaled by the cosine of the middle latitude; tolerance from 1e-5°, doubling until few enough remain), 5 decimals, longitudes −180…180. Rebuilt when missing or of another `v`; never exported.
- **Statistics and passports:** `noBackupFilesDir/logbook/`, [the cache](#the-cache); rebuilt when missing or not matching; never exported.

### Migrations

`data/AppDatabase.kt`. Foreign keys are off during migrations.
- **v1** (from Flybook): 28 columns, local-clock times: `id`, `flightDate`, `flightNumber`, the three airline columns, the ten departure and arrival code/name/city/country columns, `aircraftType`, `aircraftName`, `registration`, `seatNumber`, `cabinClass`, `notes`, the four clock columns, `durationMinutes`, `distance`.
- **1 → 2 (0.1.1)** adds every other column except `dataSource` and `depLocalDate` (strings `TEXT NOT NULL DEFAULT ''`, booleans `INTEGER NOT NULL DEFAULT 0`, others nullable) and creates `tracks`. It only sets `connectionsPending` (`data-updates`); the start-up pass `judgeConnections` runs `Groups.applyRule` over the whole logbook once the times are in UTC, then removes the key.
- **2 → 3 (0.1.2)** adds `dataSource TEXT NOT NULL DEFAULT ''` and `depLocalDate INTEGER`.
- **3 → 4 (0.1.4)** creates `payment_methods`, `payees` (with the built-ins) and `aircraft` (one per distinct `UPPER(TRIM(registration))`); rebuilds `flights` (Android 8's SQLite can't drop columns) without `price`, `priceCurrency`, `purchaseDate`, with `aircraftId` and its index; adds a `prices` row per flight with a price: `seq` 1, its amount and currency, item `Ticket`, adjustment 0, no method or payee, `date` = `purchaseDate`. A purchase date without a price is dropped. The statements are Room's own for v4, so the result equals a new database (a test replays it in SQLite and compares tables, columns, foreign keys and indices).
- **4 → 5 (0.1.5)** adds `aircraft.seats TEXT NOT NULL DEFAULT ''`, the [seat map tables](#seat-map-tables) and `aircraft.seatMapId` with its index and foreign key (`ON DELETE SET NULL`, matching Room's declaration via SQLite's `ALTER TABLE … ADD COLUMN … REFERENCES`). Tested as 3 → 4.
- **5 → 6 (0.1.6)** puts each seat map on the [grid](#seat-map-tables) as 0.1.5 drew it (`legacy/OldTables.kt`): its row sections, the lines of the places between them with their items, and its marks (kind keys among them filling seats' places) are read as an [old map](#seat-maps) and laid out as one. `OldSeatMap.withLegacy`: each item is one facility over its squares, cut to the line's units; same-kind neighboring seats of a block are one facility, extended over the same seats in following rows until a place stands before a row; each table alone. Maps keep id, airline, name and type; one without a type is laid out as, and takes, the type the aircraft using it draw it with ([old maps](#seat-maps)) (`wingSweep`, `wingTrailing` null). `seat_sections`, `seat_lines`, `seat_items` and the old `seat_marks` are dropped; `seat_maps` loses its wing-row columns.
- **6 → 7 (0.1.8)** creates [`land_travels`](#land_travels-table) (`AppDatabase.CREATE_LAND_TRAVELS`, Room's own statement: `LandTravel018Test` checks it against Room's generated code, and replayed in SQLite on a v6 database it gives the tables of a new one) and adds `flights.durationEstimated INTEGER NOT NULL DEFAULT 0` (`AppDatabase.ADD_DURATION_ESTIMATED`; Room declares the column without a default of its own, so it accepts this one: `DurationFlag018Test` checks it against Room's generated code). It sets `durationsPending` (`data-updates`): the next `resolvePendingTimes` judges the durations stored so far once, by value ([Duration](#duration)), then removes the key. A database created at v7 has nothing to judge. One database version per app version: any other schema change of 0.1.8 goes into this migration.
- **Other v6 shapes** are fixed before Room opens the database (`AppDatabase.upgradeV6`), and Room then checks the schema instead of its recorded identity: maps still in row sections (with or without facilities over spots, extra legroom, wing shapes, tapers, seat angles) go on the grid as in 5 → 6; grid maps whose `seat_decks` lacks `noseTo` and `noseWidth` get those columns (null).
- **A v7 database whose `flights` lacks `durationEstimated`** gets the column and `durationsPending` before Room opens it (`AppDatabase.upgradeV7`), as 6 → 7 gives them; Room then checks the schema instead of its recorded identity.
- Once a start finds the database v7 with that column, `schemaChecked7` is set (`data-updates`) and neither check runs again (each opens the database). The database is first opened off the main thread, in `ArcternApp.onCreate`.

`Enricher.withoutNullCodes` clears codes stored as the text "null".

## Settings and stored state

Private SharedPreferences, loaded at app start; each group also serializes to JSON for [backups](#manifest-fields).
- `unit_prefs` (`util/Units.kt`): `distance` `KM`/`MI`/`NM` (×1, 1/1.609344, 1/1.852); `speed` `KMH`/`MPH`/`KN`; `time` `LOCAL`/`UTC` (display only; storage is UTC); `currency` (ISO code, `""` = none); `dates` `MONTH_DAY_YEAR`, `DAY_MONTH_YEAR`, `ISO`, `DAY_SLASH`, `MONTH_SLASH`, `DAY_DOT`; `clock` `H24`/`H12`; `numbers` `COMMA_POINT`, `POINT_COMMA`, `SPACE_COMMA`, `APOSTROPHE_POINT`. Defaults from the locale: miles and mph for US, GB, LR, MM; `UTC` only when automatic time zone is off and the zone is UTC; the locale's currency unless `XXX`.
- `appearance_prefs`: `theme` `SYSTEM` (default), `LIGHT`, `DARK`.
- `card_prefs` (`util/CardSettings.kt`): `price`, `confirmation` (false): show them on cards; `codeshare` `TICKET` (default) or `OPERATING`.
- `online_prefs` (`util/Online.kt`): `tiles`, `osm`, `rates`, `photos`, `adsbdb`, `flightera` (false); `chosen`; `flighteraKey` (the user's Flightera API key, trimmed, removed when blank).
- `map_prefs`: `view` `globe` (default) or `map`; `marker_color` `0xFF22D3EE`.
- `passport_prefs` (`util/PassportSettings.kt`): `personal` (false): the data page shows the user's details; `surname`, `givenNames` (each ≤ 40 characters); `shown`: the details shown with them, comma-separated keys `photo`, `name`, `home`, `mostFlown`, `since`, `issued` (default all; unknown keys dropped).
- `exchange_rates`: `fetchedAt` (millis of the last download). `data-updates`: `connectionsPending`, `durationsPending`, `tracksInTheAir`, `osmdroidRemoved`.

**Other files:** `cacheDir/edit-history.json` and `cacheDir/edit-history-tracks/` ([Persistence](#persistence)); `filesDir/dashboard.json` (the [Dashboard's notes](#dashboard)); `filesDir/passport-photo.jpg` (the [passport's](#flight-passport) photo, made as an aircraft photo is); `filesDir/import-conflicts.json` and `filesDir/import-conflict-tracks/` ([conflict queue](#import-merging-and-conflicts)); `filesDir/frankfurter-monthly.csv` ([rates](#spending)); `filesDir/airline-icons/` ([User icons](#user-icons)); `cacheDir/import-backup.zip` (a backup being restored); exports in `getExternalFilesDir(null)/exports/`, only on their way out: at each start, off the main thread, those last changed over a day ago (`EXPORT_KEEP_MS`) are deleted, errors ignored.

## Reference data

`data/ReferenceData.kt` loads the bundled assets once per process, from `ArcternApp.onCreate` on in the background (whoever asks meanwhile waits for it); `airports.json` and `airlines.json` are read as they stream in, one object at a time (`FlatJsonArray`), never as one text or JSON tree. `airlineByName` looks a name up in an index (case aside as `equals(ignoreCase = true)`; of equal names the first in `airlines`' order, as a search through them finds):
- `airports.json`: `{id, name, city, country, iata, icao, latitude, longitude, altitude, timezone, dst, tzDatabase, type, source, validFrom?, validTo?}`; rows with neither code are skipped. From OurAirports, mwgg/Airports (zones), Wikidata and OpenTravelData.
- `airlines.json`: `{name, iata, icao, callsign, logo, validFrom?, validTo?}`; `planes.json`: `{name, iata, icao}`.
- `taxi-times.json`: `{"airports": {IATA: [outMin, inMin]}}`, medians for US airports with ≥ 300 flights (US DOT BTS, January and July 2025).
- `continents.json`: country name → `AF`/`AN`/`AS`/`EU`/`NA`/`OC`/`SA` (from OurAirports' countries); `country-codes.json` and `flags/` give each country's flag. Also `sample-flights.csv` (replaces all flights when loaded) and [airline icons](#airline-icons).
- `registration-prefixes.json`: `{"prefixes": {mark: country}}`, nationality marks in use, countries named as in `airports.json` (Kosovo and San Marino, absent there, as in `country-codes.json`; the aircraft editor offers them too). From Wikipedia's "List of aircraft registration prefixes" (CC BY-SA 4.0), without marks shared by countries (`PJ`) or of a joint agency (`4YB`), out of use (`CR`), or only for drones, ultralights, police aircraft or balloons (`U`, `DU`, `FA`, `9GR`, Latvia's `LV`, which is Argentina's); `HB` is Switzerland's, `F-O` France's. A registration takes the longest fitting mark: one with a dash as written (`B-H` Hong Kong, `VP-B` Bermuda; `#` = a digit: `B-#####` Taiwan, else `B` China), one without followed by a dash (`D-` Germany). Typed without a dash: the longest mark leaving something after it, or a pattern matching all of it.

### Indexing and lookups

- Airport and airline rows are filed under each non-empty code, upper-cased, in one map for IATA and ICAO (a code in the wrong column still resolves).
- Rows with `validTo` go to the code's history, latest `validFrom` first; others to the current map, later rows winning. Valid on `validFrom ≤ date < validTo`, null bounds open.
- `airport(code)`: the current row, else the historical one with the latest `validTo`. `airportOn`/`airlineOn(code, date)`: the first historical row valid on the date, else the current row if valid, else null ("no clear record"). `airline`, `plane` and by-name lookups (case-insensitive) use current rows.
- Continents: Russia `AS` east of 60° E, Turkey `EU` west of 29° E; otherwise by country.

Callers use `airportOn(code, flightDate) ?: airport(code)`: names only from a record clearly valid on the date; position and time zone fall back to today's row.

The flight form's airline and operating-airline lists offer, for the flight date, every airline row valid on it (historical ones too, under their name then) and the current row of a code no row gives for that date; the aircraft editor and seat maps offer the current rows, one per code. Typed text in a code-and-name field (`rankedSuggestions`) lists up to 8 entries containing it, case and accents aside (`searchKey`: capitals, marks removed after NFD, Ł Ø Đ Ð Ħ Ŧ Æ Œ Þ as L O D D H T AE OE TH, ß as SS): the code equal to it, then codes starting with it, then entries starting with it, then a name (after the code) equal to it, then names starting with it (fewest words, then shortest, first), then the rest; alphabetically among equals; the best 8 are kept while the list is gone through, each entry's search key worked out once per list. The lists are made off the main thread once per reference data (the flight form's airlines once per flight date; the last 8 lists kept), with their keys; a field offers nothing until its list is made. Aircraft type fields list the types of known cabin length (`SeatMaps.cabinLength`) first, each part by code (`typeSuggestions`): before anything is typed, those are what they offer. The flight form reads a field's code (`fieldCode`) as the one before ` · ` of an entry from its list (`MCT · Muscat (Oman)` is MCT, never the country, type or year in brackets after it), else as an import reads it (`extractCode`, [import formats](#import-formats)): airports 3–4 characters, aircraft types 2–4, airlines 2 (IATA) or 3 (ICAO); longer text is a name (`Wizz`, `Jet2`). A code-and-name field's list (`AutoCompleteField`) stays open while text is typed, a whole code too (most two-letter texts are an airline's code, many three-letter ones an airport's: `Lu`, `San`), and a tap on the field or its arrow opens it whatever the text.

**Planes** are grouped by type code; a group is named by its names' common prefix (ignoring `ACJ`/`BBJ` ones), cut to a whole word, if it contains a digit ("Airbus A320"), else by its first name.

**Time zones:** the IANA zone (`tzDatabase`), else a fixed offset from `timezone` hours.

**Taxi times** (`data/TaxiTimes.kt`): by IATA code, else `DEFAULT_OUT = 15` and `DEFAULT_IN = 7` minutes. A gate time estimated from a runway time and these may show on cards with "~"; it is never stored.

## Enrichment

`data/Enricher.kt`. `enrich` runs on every flight added, edited or imported and whenever a track or conflict changes one. `refreshDerived` runs on every stored flight at start-up and after a Replace restore, and on a backup's flights on Add. It works like `enrich` but only fills missing airline codes, keeps airport and airline names, cities and countries as stored (a CSV file's flight, named by the records on its date, may then give its airline another of its names, which [matching](#matching) takes for the stored one), estimates the duration from the distance again only where the app estimated it ([Duration](#duration)) and normalizes nothing.

### `enrich`, in order

1. **Airports:** a 4-character code in an IATA field moves to the ICAO field when that is empty or the same; then `depOn = airportOn(depCode, flightDate)`, `dep = depOn ?: airport(depCode)`; likewise the arrival.
2. **Times:** [`resolve`](#resolve).
3. **Airline:** the record for `airlineIata` on the date, accepted if `airlineIcao` is empty, the record has no ICAO code, or they match; else the record for `airlineIcao` under the mirror condition; else, only when both codes are empty, the flight number's designator (ICAO `^([A-Z]{3})\s?\d` before IATA `^([A-Z][A-Z0-9]|[0-9][A-Z])\s?\d`); else the airline name.
4. **Aircraft:** by type code, else by name. C Series codes and names (`CS1`, `CS3`, `BCS1`, `BCS3`, CS100, CS300, CSERIES) become Airbus A220-100 (`BCS1`) or A220-300 (`BCS3`).
5. **Distance:** `trackDistance ?: airportDistanceKm(dep, arr) ?: distance`, each only when a finite number; else 0. A `trackDistance` that isn't finite is cleared (also in `refreshDerived`).
6. **Operating airline:** its record on the date, else the current one.
7. **Duration:** `durationOf`; if ≤ 0, `estimatedMinutes`: `round(distance / 800 · 60 + taxi out + taxi in)`, 800 km/h in the air and the [taxi times](#indexing-and-lookups) of the departure and arrival IATA codes (else the defaults), gate to gate as durations are. `durationEstimated` is set for this estimate and for two clocks read in one zone, else cleared.

Empty codes are filled from the records. Airport names come only from `depOn`; city and country from `depOn`, else as given, else `dep`; airline names from the record, else as given; an empty aircraft type or name (or a name that is just a code) from `plane`. Normalized:
- `cabinClass`: `0,1,Y,M,ECON,ECO,ECONOMY,TOURIST,COACH` → Economy; `2,B,C,J,R,BIZ,BUSINESS,CLUB,PREMIER` → Business; `3,F,FIRST,SUITE` → First; `4,PE,PY,W,PREMIUM,PREMIUM ECONOMY,PREMIUM Y,ECONOMY+` → Premium Economy; `5,PRIVATE` → Private.
- `seatType`: Flightradar24 1/2/3, OpenFlights W/M/A or names; `flightReason`: Flightradar24 1–4, OpenFlights L/B/C/O or names; `0` → "".

### Distance

- `airportDistanceKm` is null if an airport is unknown or at exactly (0, 0); else `geodesicKm` rounded to the meter.
- `geodesicKm`: Vincenty's inverse formula on WGS-84 (`a = 6378137.0`, `f = 1/298.257223563`), ≤ 200 iterations to |Δλ| < 1e-12; haversine (radius 6371 km) when near-antipodal or not converged.

### Duration

`durationOf` takes the first available: `minutesBetween` (gate times that go together, `gates`); the stored `durationMinutes` unless `durationEstimated` (the form sends 0, so edits recompute, except that a given duration is kept while the flight's date, airports and every time are as they were); the two scheduled clocks (both zones known: the arrival is the first such clock after the departure; otherwise both read in one zone, wrapping past midnight: an estimate); in `enrich`, the estimate from the distance (800 km/h plus the taxi out and in). So a duration the app estimated is worked out again on every `enrich` (a track attached or removed, an edit), and one given (typed, a CSV file's Duration column, a backup's unmarked one) is kept as given.

`refreshDerived` (`reestimated`) takes `minutesBetween` when there is one, unmarked. Else a marked duration without both scheduled clocks is estimated again from the current distance and taxi times (following airport positions since updated); an unmarked one is never touched. Only the one-time judging of durations kept before 0.1.8 (`legacy`: while `durationsPending` is set, and for a backup without `durationEstimated` as it is opened with the reference data, `Enricher.withOldDurationJudged`, for Replace and Add alike) goes by value: an unmarked duration without both clocks that is exactly `round(distance / 800 · 60)` (before 0.1.7) or exactly `estimatedMinutes` (0.1.7), by the flight's given or current distance or its airports', is marked and estimated again; one with both clocks exactly what they give read in one zone is marked as it is; any other stays unmarked, as given.

Which are estimates: [What counts as estimated](#what-counts-as-estimated).

### Start-up passes

The view model loads the reference data (read from the assets once, by whichever asks first; the others wait for it), then runs `resolvePendingTimes` (`refreshDerived` on every flight; with `legacy` while `durationsPending` is set, the key removed once the flights are saved), `judgeConnections` while `connectionsPending` is set, builds missing track previews and runs the one-time [re-measure](#distance-in-the-air-and-the-one-time-re-measure). The passes run once per process, under a process-wide `Mutex` with a flag (`startupDone`, set when they are through): a view model made again (the activity started anew) skips them, one starting meanwhile waits (none writes back a stale copy). They are not recorded in the edit history. `resolvePendingTimes` and `judgeConnections` also hold the edit history's lock (`EditHistory.between`), and the re-measure holds it for each flight, read just before it is written, so no pass writes back a flight as read before an edit or restore changed it.
## Flight times

`data/FlightTimes.kt`. Six times, each a UTC instant or, while its airport's zone is unknown, a waiting local value ([columns](#flights-table)). Departure side: scheduled departure, actual gate departure, takeoff. Arrival side: landing, scheduled arrival, actual gate arrival.

**The flight date is an anchor.** `flightDate` (from the user or the source) is never rewritten from times; each time has its own day (in the form, −2…+2 days from it). Lists, sorting (My Flights' trips by date: then by `departureOrDate`) and date statistics use `flightDate`.

**Editing in the form.** On save, an airline, airport, aircraft or operating airline field with unchanged text keeps what it stood for (codes, names, an airport's city, country and UTC offset, the distance while both airports are unchanged, the flight number's airline code, the operating flight number's); only changed fields are read anew. A flight number or operating flight number whose airline field and number field are unchanged keeps the stored number exactly (`LH 400`, more than 4 digits). Once its airline field is changed, a number's code is that airline's (picked, or typed as a code; `numberDesignator`), none for a name without one, never the stored number's, which enriching would take the old airline back from. The number fields take up to 4 digits and one letter after them (`400A`). With the airline field empty and no code before the flight number, a code typed before its digits becomes the airline's (`numberWithCode`: `XX901`, `3U8888`, `CSN1234`, read as `Enricher.designator` reads one, its letters at most 3); letters typed before digits already there make no code with the first of them (`X` before `901` is no `X9`), and letters without digits aren't saved as a number. An operating flight number is saved only with an operating airline; clearing the operating airline empties its number at once; a stored one without (from an import) stays while left as it is, and its field can be emptied. A time's picker opens at its time, else at its side's planned time, else at another time of that side, else at one of the other side (the planned first), else at 12:00 (`pickerStart`). The seat number is saved upper-cased, as gates, runways and the booking reference are. The booking reference takes only letters of any alphabet, digits and `-` as typed, in capitals (`bookingTyped`, as on the Dashboard); one stored with other characters keeps them while its field is left as it is. A time with unchanged clock, date, airport and flight date keeps exactly what it held (UTC or waiting); a changed one is read from its clock in the form's mode and the airport's zone on its date. A local clock skipped by a forward clock change is read as the same moment an hour later. Each side's offset shown above its times is the one at its first time (the planned first) on that time's date, else at noon on the flight date.

### `resolve`

1. Actual, takeoff and landing: the UTC value, else the wall value converted in the side's zone if known.
2. With the zone known, a null `depUtc` becomes the clock on `depLocalDate ?: flightDate`; a null `arrUtc` the clock on `arrLocalDate` if given, else, unless the departure still waits, the first such instant after the scheduled departure (on the flight date without one).
3. A clock or wall value is cleared once its instant is known; a UTC value always wins over a stale clock.
4. Offsets are recomputed every time: the departure zone's at `schedDep ?: actualDep ?: takeoff`, the arrival zone's at `schedArr ?: actualArr ?: landing`; null without zone or anchor.

**Placement rules** (`place`, for the form and undated imported clocks): scheduled times as in step 2; actual departure nearest the scheduled one; takeoff first at or after the gate departure; actual arrival nearest the scheduled one, else first after the departure; landing last at or before the gate arrival, else nearest the scheduled arrival, else first after takeoff. Without a reference time, the anchor is 12:00 on the flight date. A clock waits while its zone is unknown or a time it is placed from waits.

**Display.** A UTC instant shows at its zone's offset at that very instant, DST included (the airport by its code on the flight date, `FlightTimes.zoneFor`, once the reference data is read), else at the side's stored offset; in UTC in UTC mode or without an offset. A day shift against `flightDate` shows as "+1"/"−1".

### Derived values

- `effectiveDeparture = actualDepUtc ?: depUtc`; `effectiveArrival = actualArrUtc ?: arrUtc`; `departureOrDate = effectiveDeparture ?: flightDate` (time order for trips, lists, milestones and records: a flight with only a date at the start of its date, as stored trips were chained).
- `leavesAt = actualDepUtc ?: takeoffUtc ?: depUtc ?: actualDepLocal ?: takeoffLocal ?:` the scheduled clock on `depLocalDate ?: flightDate`, wall values read as UTC; departed when `leavesAt ≤ now`. A flight with only a date (`hasDepartureTime` false: none of those) leaves at the end of its date, read as UTC (the next day's 00:00 UTC), so on its date, read as UTC, it is upcoming, and it counts as taken once that date is over; a recorded `landingUtc` (else `actualArrUtc`) earlier than that is when it has left.
- `gates(from, to = from, taxi)`: the departure of `from` and arrival of `to` (a trip's first and last flights) that go together, never an actual time against a planned one: both actual (`actualDepUtc`, `actualArrUtc`); else an actual departure with `landingUtc` + the arrival airport's taxi-in (`taxi`: by default the `TaxiTimes` of the loaded reference data, else `DEFAULT_IN`), estimated; else an actual arrival with `takeoffUtc` − the departure airport's taxi-out, estimated; else both planned (`depUtc`, `arrUtc`; `planned`), estimated when either flight is `scheduledEstimated`. Durations, time in the air, average speed and the `FLIGHT_SPEED` check all pair times so, whatever the flight's age: a flight that left, its arrival not recorded, goes by its planned times.
- `minutesBetween(f)`: `span` of `gates(f)`. `span(from, to)`: whole minutes between the minutes the two clocks show (`floor(to / 1 min) − floor(from / 1 min)`, seconds dropped as the clocks drop them), only when both are known and `to > from`; every duration shown beside clocks (timeline legs, gate to gate, the time between connected flights) uses it.
- `localDepartureHour`: the local hour of the actual, else scheduled, departure; none for a UTC time of unknown offset.

### What counts as estimated

- Scheduled times are estimated ("~") when `scheduledEstimated` is set. `departureEstimated(f) = scheduledEstimated && actualDepUtc == null`, `arrivalEstimated(f)` likewise with `actualArrUtc`: a waiting actual time doesn't make its side exact.
- A duration with `minutesBetween` is estimated ("~") when `gates` calls it `estimated`; without, when `durationEstimated` is set (a given duration has no "~").
- A trip card's time (`gates(first, last)`) has "~" when `gates` calls it estimated.

## Dashboard

`data/DashboardNotes.kt` (rules pure, tested in `DashboardNotesTest`). A flight's **note** (`FlightNote`) holds what the user tells the Dashboard and never goes into the flight: the departure and arrival they expect (`departs`, `arrives`: instants) and whether its "Just landed" card was put away (`dismissed`). Kept in `filesDir/dashboard.json` (`{"version": 1, "flights": [{flightId, departs, arrives, dismissed}]}`, each only when set; written as `.part`, then renamed; deleted when empty) and in [backups](#layout) as their own part.

- **Departure** (`departs`): the actual one off the gate, else take-off, else the note's, else `FlightTimes.leavesAt` (with only a date, the end of that date).
- **Only a date** (`timed` false: no departure time recorded, planned or waiting, `FlightTimes.hasDepartureTime`, and none in the note): nothing is reckoned from its departure. It has no arrival by its duration (`arrives` is null unless the note has one), it is on the way or arrived only by a time recorded (an arrival in the note doesn't count), and no clock is made up for it: its countdown is in days, no departure time shows, the step and estimate sheets start empty (Done without typing saves nothing), and a time typed for it falls on its date (taken nearest noon at the airport; a day picked first moves that). A departure in the note makes it timed; with none before it, it moves no arrival.
- **Arrival** (`arrives`): at the gate, else (once landed) the landing plus `TaxiTimes.DEFAULT_IN` (7 min), else the note's, else the planned one later by as much as the flight left the gate late, else (timed only) the departure plus `durationMinutes`; never before the landing. Null when nothing tells.
- **On the way**: not cancelled, not at the gate, its departure past and its arrival not (without an arrival: for `FlightTimes.UNDER_WAY_MS` after leaving). A recorded gate or takeoff time counts as past, and a recorded gate-in time as arrived, even while the Dashboard's clock (updated once a minute) is still behind it. Its progress (`DashboardNotes.progress`) is the share of the time from its departure to its arrival gone by, none without an arrival; once it has landed (or is at the gate), all the way, so a flight landed early shows as flown.
- **On top**: the flight on the way leaving first, else the next to leave, however far away. **Also this week**: the others leaving within `WEEK_MS` (7 days), by departure.
- **Codeshares** show the airline, its icon and the flight number Settings → Flight card picks (`CardSettings.shown`) everywhere on the Dashboard, as on My Flights' cards.
- **Just landed**: arrived (by `arrives`, not on the way) within `KEEP_MS` (48 h), card not put away; the latest such flight shows. It offers to attach a track only while the flight has none (`trackDistance` null, as the details tell).
- **Deleting** a flight from its details opened here is one [edit history](#edit-history-undo-and-redo) step, as from My Flights; a snackbar then offers Undo, which takes back that step only while it is still the newest (`EditHistory.undoIfLatest`), also after changing tabs, and puts back the flight's Dashboard note (kept when it was deleted) once the flight is back, waiting for that 10 seconds at most (`withNoteBack`).
- **The four times** (left the gate, took off, landed, at the gate; `actualDepUtc`, `takeoffUtc`, `landingUtc`, `actualArrUtc`) offer Now from `STEPS_BEFORE_MS` (1 h) before the departure (with only a date, before that date begins, read as UTC) until the arrival: on the step after the last one stamped, the time as the minute now (seconds dropped), the step's local clock waiting for a zone cleared. Now never records a step before one recorded ahead of it (one in this very minute with its seconds, or typed ahead), nor a landing in its takeoff's minute (`landsTooSoon`: the data check counts that as out of order): while it would, Now is withheld (the time can be typed), and a stamp then records nothing. A time typed (`17:22`, `1722`, `17.22`, or on a 12-hour clock `5:22 PM`, `5 pm`; `parseTypedClock`), on its airport's clock (UTC's in UTC mode or when its offset is unknown), is the instant nearest the one expected (the stamp's own, else the departure or arrival), `DashboardNotes.nearest`; the day before or after can be picked instead. A step's time more than a minute later than now is refused, typed or by the date picked. The airport's offset is the flight's stored one, else (none is stored without a time at that airport) its zone's at noon on the flight date from the reference data, as in the form; the sheet's note and the times shown use the same. The gap shown to the step before is between the minutes the two clocks show. In the estimates, each time is taken nearest the one before typing began, so the digits typed on the way don't move it.
- **Estimates**: a new expected departure moves the expected arrival by as much (from the note's, else the planned ones); a departure typed moves it from the note as it was when typing in that field began (taken anew after a quick step, a date picked or an arrival set), so a text on the way (`130`, 01:30, before `1305`) moves nothing and the result is that of the final text typed at once; the arrival can be set alone; Back to planned clears both. Each has a date: a typed time is taken on the day nearest the estimate before typing, and another day can be picked, from the day before the planned one to `DELAY_DAYS` (6) after it (and the estimate's own day when outside them), the time of day kept. Done saves only readable times, a set departure not already past (a flight that has left is stamped instead) and an arrival after the departure (when timed). The quick steps (+15 m…) move a departure there is, so a flight with only a date has none until one is typed; a step leaves nothing focused. A step's time can't be before the one recorded ahead of it or after the one recorded behind it, and a landing can't be in its takeoff's minute or before it (`landsTooSoon`), typed landing or takeoff alike. Before a flight leaves, they decide when it counts as on the way and when Now shows.
- **Details** typed from the cards: at most 12 characters (gate, runway, belt, seat, booking reference) or 20 (terminals); a registration at most 10; a registration only letters A–Z, digits and `-` (`registrationTyped`), a booking reference letters of any alphabet (a Sirena code can be Cyrillic), digits and `-` (`bookingTyped`), in capitals.
- **Expiry**: a note goes once its flight arrived more than `KEEP_MS` ago (without an arrival, `UNDER_WAY_MS` + `KEEP_MS` after it left), or the flight is gone; checked whenever the Dashboard's flights or minute change.
- **Countdowns** (here and on My Flights' cards, `Format.countdown`): hours and minutes under a day (`3 h 47 m`, `23 h 59 m`), whole days from then (`1 day`, `12 days`), rounded down. A flight with only a date (no time of day, no estimate) counts days from today's UTC date to its date, read as UTC as when it leaves (`leavesAt`), so it shows `Today` until it has left (`Today`, `In 1 day`; `Format.countdownDays`).
- **Passports**: the all-time [passport](#flight-passport), then those of the latest three years with flights that count (by flight date, `passportYears`), then More passports when there are more years, listing all (all time first, then years newest first); the list keeps its place while a passport opened from it is open, as every list does when its item is left, and starts at the top when opened anew from the Dashboard. A year's passport, open or kept to come back to, closes once the flights are read and its year has no flight that counts (not cancelled, departed by now): its last one was deleted. As the list can come a moment after the flag saying the flights are read, an empty list closes it only after a second (the logbook emptied), as My Flights waits.

## Flight passport

`util/Passport.kt` (pure; `Passport.Book.of`), drawn by `ui/screens/PassportScreen.kt`. Built from the flights that [count](#which-flights-count) for statistics, in departure order; recomputed when the flights, [land travels](#land-travel), aircraft or reference data change, and when the currency, the exchange rates or the payment methods do (the money page). The all-time passport is of all of them, a year's of those with a flight date in that year (`Book.of(…, year)`); totals, time in the air, delays, spending, emissions, records and milestones are the [Statistics](#statistics) ones over the passport's flights. The data page gives the time in the air in whole hours, in minutes under an hour.

**Cache**: the passports are kept by [the statistics' cache](#the-cache) (`util/PassportBuild.kt` builds a book as `Book.of` does, from the flights' facts): a year's again only when its own flights, land travels or the settings change, later years only taking their counts, first dates, countries seen and milestones anew; the all-time and current year's also each new day (UTC), as their stays run until now.

**A year's passport** judges what came first by all flights up to the end of its year: a country is new when no earlier flight reached it; an airline's first year is that of its first flight of all; milestones are those of all flights up to then (the 100th flight, a first country) reached in the year; flights are numbered among all. Flying since is the first flight of all. Its spending, CO₂ and flights go by month (all 12) instead of by year; it has no busiest year. Its milestones start with its first flight ("First of 2025, the 80th", when it has more than one) and end with its last ("Last of 2025", or "Latest" while the year lasts).

- **Home**: of the airports the book's flights left from or arrived at, the one stayed around longest in the book's time, its year or all time from the start of the first flight's year, until now at the latest (`Passport.home`). Each book goes by its own flights and land travels only, so a year's passport never changes with another year's. The traveler counts as at the first leg's departure airport from the start of the book's time, and at the last leg's arrival airport until its end (the year's end, or now). The book's legs are its flights and the land travels the user recorded that have left by now, as the flights taken have (`LandTravel`: from an airport at a time to an airport at a time; a year's those whose departure date, local as a flight's date, is in it), in time order (a flight by `departureOrDate`). Between legs, a wait runs from a leg's arrival (a flight's the gate arrival, else the landing, else the planned one, else the departure plus the duration) to the next leg's departure, at the airport arrived at; the legs themselves, in the air or on the road, count nowhere. When the next leg leaves from another airport within 100 km (`NEARBY_KM`; landed at JFK, the next leg from EWR), the wait counts as a stay, half at each airport: the traveler stayed around that city (`withSameCityStays`), so a city's airports have stays of their own. When it leaves from an airport farther away (a trip by land not recorded), the wait's first part counts at the airport arrived at and the rest at the other, estimated. An end of such a trip that has no stay of its own in the book's time (no wait at it alone) first gets its least sensible stay, at most half the trip, as a stay of its own (the trip's first part at the airport arrived at, its last part at the one left from), since nobody travels far by land to leave at once: the journey's hours spread over days at the travel time budget, about 1.1 hours of travel a day on average over time (Zahavi; Schafer and Victor 2000), the hours from the straight-line distance times 1.2 for the road or rail (Newell 1980; Ballou, Rahardja and Sakai 2002) at 100 km/h (an assumption): `minimalStayDays` = 1.2 × km ÷ 100 ÷ 1.1, about 11 days for 1,000 km and a day for 100 km; none without both airports' places. The rest of the trip is shared by the two airports' times (`Passport.splits`), in rounds on the book's waits: each round shares every trip by land by its two airports' times in the round before (their stays in the book plus their shares), every airport starting with a day, so the first round shares half and half; the rounds stop once no airport's time moves by a minute, at 1,000 at most. A trip between a home of 90 days and a destination of 10 ends up shared 9 to 1. This is the EM estimate of where the days were (each day at an airport by unknown proportions p; a stay's days observed at its airport, a trip's only at one of its two): each round never lowers the log-likelihood Σ stays·log p(airport) + Σ trips·log(p(one end) + p(other end)), which is concave, so the rounds converge to its maximum. An end given a least stay gets a share of the rest of the trip in proportion to it (a least stay of 1.6 days against home's 90: about 1.7 % of the rest); only an airport with no stay of its own and no least stay either (without both airports' places), joined by trips by land to airports with stays, ends up with none of their time (days are put where days are known to be spent); trips among airports none of which has a stay of its own keep the first round's half and half. Elsewhere the settled split doesn't depend on the first round's: started from any other shares, the rounds reach the same one (to within their minute). After the split, an airport's time around it adds the stays at every airport within 100 km of it (`NEARBY_KM`: the city's other airports; each airport's own circle, not chained, so airports 90 km apart in a row don't merge a region); ties go to the longer stay at the airport itself, then to the more departures, then to the later last departure. A connection is a short stay and a trip's destination a longer one, so home is where the time between trips is spent, whichever airport the trips connect through. Codes as `Stats.AirportNames`. **Most flown route**: the pair of airports flown most, either way, shown from home when home is one end.
- **Page 1 map**: each route as drawn (one line per pair of airports) follows its great circle the shorter way round, so it passes a range of longitudes under 180°; it runs across the map's edge (the meridian opposite the middle) when that edge is inside its range. The middle (`Passport.Book.mapMiddle`, `PassportMap.middle`) is the one whose edge the fewest routes cross, the edge kept 2° off any route's end where the gap between the ends allows, else midway between them; among equal ones, the one nearest the home airport's longitude (none: 0°). Routes along a meridian or between opposite meridians (over a pole) are left out of the count. The land, read for a middle of 0°, is moved by the middle's share of the world and drawn once more beside itself, so the coasts run on across the edges; routes are split where they cross the edge.
- **Countries**: by the flights' country names, each from the first flight there; continents by `ReferenceData.continentOf`, out of `countriesPerContinent` (countries with an airport in the bundled data). The all-time passport names the first country abroad (the second reached) and lists every continent; a year's names the countries new that year (up to 3 by name, else how many) and lists only the continents it reached.
- **Airports**: departures and arrivals counted, most first (ties by code). The northernmost and southernmost are among the airports placed on the map (no easternmost or westernmost, as in [Statistics](#statistics)). **Farthest from home**: the visited airport with the longest geodesic distance from home.
- **Airlines**: by the name the cards show (`CardSettings.airline`), with the years of the first and last flight; each with the icon of that airline (its first flight as the cards show it, `CardSettings.shown`). Newest: the one first flown latest.
- **Aircraft**: types by the bundled name, else the flight's; makers by the name's first word. **Same aircraft most often**: the registration flown most, when more than once. **Oldest and newest**: the aircraft's age on the day flown, from its details' build date (a year, a month or a day, read as its first day); flights before the build date are left out.
- **Seats**: the seat number most taken (trimmed, upper case), shown only when taken more than once; window, middle and aisle as on Stats, and cabins.
- **Punctuality**: airlines with at least `MIN_PUNCTUAL` (3) measured delays, by their share on time. Shares on time are rounded as on Stats (`Format.percent`).
- **Delays**: the time lost and the average delay are Stats' total and average delay (every minute late counts, early arrivals as none); the flights counted as late are those not on time, `ON_TIME_MINUTES` (15) or more late.
- **Money spent**: [`Money.spend`](#spending) over the passport's flights in `Units.currency` (a year's: trips rebuilt from that year's flights, as on Stats with a year picked); a hint without any payment. The total, in whole units, is of the trips `Money.spend` adds up (each alone: every payment converted), counted with their flights; per trip (from 2 such trips) and per km as on Stats. Those trips by the year of their first flight, every year from the first to the last (a year's passport: by month), the latest year the one marked (a year's: the month with the most); by the cabin of each one's longest flight (ties to the earliest; "Not given" without a cabin; with 2 cabins or more); the one that cost the most (from 2), its airports in order, each connection's once. Points per program as on Stats; without a total, the amounts per currency instead. The fine print gives Stats' reasons for trips left out. Opening the passport loads the rates as Stats does (`refreshExchangeRatesIfNeeded`).
- **Emissions**: CO₂ by year (every year from the first to the last, none left out) and by cabin (a flight without one as "Not given"; cabins with none left out); the flight with the most, its cabin as in a sentence (`cabinInText`).
- **Calendar**: each flight date as month × 100 + day over the passport's years (29 February only in a leap year's passport); busiest year, month and day (2 flights or more), ties to the latest; flights per year, every year from the first to the last, the busiest bar (a year, or a year's month) by the same rule from one flight on (`Passport.busiest`); the longest gap between consecutive flight dates, in days below two calendar months (`Passport.monthsBetween`), then in months, in years from 24 months on.
- **Milestones**: the round numbers of flights, the distances, each new country and cabin, and the latest flight; a flight already listed with a milestone isn't listed again as the first or the latest. Texts name countries and cabins as in a sentence ("the United States", "Business class"; `Milestones.countryInText`, `cabinInText`).

**The map**: Web Mercator from 76° N to 56° S, the land from the `earth` layer of the bundled map's zoom-0 tile (`util/PassportMap.kt`: PMTiles v3, root directory gzipped, the tile gzipped when the header says so; read once per process), each route once either way as a great circle of 48 parts split where it crosses the map's edge (the meridian opposite its middle), colored by how often it was flown as on the Map tab. Airports without coordinates (or at 0, 0) on the flight's date are left off. The routes of one color are drawn as one, the least flown color first (the book's routes come by how often flown), worked out off the main thread once per book and middle.

**Machine-readable lines** (`Passport.mrz`), 44 characters each, padded with `<`: `P<ARC` and, when the name is shown, `SURNAME<<GIVEN<NAMES` (accents dropped, other runs of characters one `<`); then `0065FLT<0221375KM<0272H<16CTY<21APT<15AL`: flights, kilometers (rounded, whatever the unit setting), hours in the air, countries, airports, airlines, zero-padded.

**Details** (Settings → Flight passport, [`passport_prefs`](#settings-and-stored-state)): only with `personal` on, each only when in `shown`; the photo only when there is one, the date of issue is today. The photo is chosen as an aircraft photo is and kept as `filesDir/passport-photo.jpg`.

**Pictures**: a page shared or saved is drawn whole (not just the part on screen) as `arctern-passport-<page>.png` (`cover`, `data-page`, `countries`, …; a year's `arctern-passport-2025-<page>.png`): shared from `exports/` with Android's share sheet, which offers Save to device. It is in the theme's look unless the dark or light one is picked for it; that one is drawn off screen, the page on screen staying as it is.

### Passport designs

`util/PassportDesigns.kt` (pure: reading, checking, a year's colors and terrain), drawn by `ui/screens/PassportLook.kt`. A design is a file the app reads and draws at run time, so a design is changed by editing its file, not code. Each is read once per process; a year whose design can't be read gets the all-time design. The files are read off the main thread when the app starts, and a generic year's design is made from its file as read.

**Which design** (`assets/passport/designs.json`):

```json
{
  "allTime": "pole-to-pole",
  "years": { "2024": "meridian", "2025": "lagoon", "2026": "dune", "2027": "fjord" },
  "generic": { "design": "contour", "yearZero": 2024, "hues": 8, "hueEvery": 3, "layoutEvery": 4 }
}
```

The all-time passport uses `allTime`; a year in `years` its own design; every other year the `generic` design made that year's by two dials of k = year − `yearZero`:
- **Color**: hue index h = floorMod(k × `hueEvery`, `hues`); every color of the design (color tokens, fills, strokes, gradient stops, symbols, rings, cover type) has its hue turned by h × 360 / `hues` degrees (8 hues, 45° apart; neighboring years 135° apart).
- **Layout**: layout index l = floorMod(k × `layoutEvery`, L), L = `spots` × `turns` of the design's `terrain`: the terrain goes to spot l mod `spots` and is turned by (⌊l / `spots`⌋ mod `turns`) × 360 / `turns` degrees.

Each later year gets a design of its own; the generic one is for the years before them. With `hueEvery` coprime to `hues`, `layoutEvery` coprime to L and `hues` coprime to L, a color and layout come again only after `hues` × L years (8 × 15 = 120): no two years from 1914 (the first scheduled airline) to 2023 look the same, each pair differing by at least 45° of hue, in the terrain's spot, or by at least 360 / `turns` degrees in its angle (checked by `PassportYearsTest`).

**Turning a hue** (`PassportDesigns.turn`), in OKLCH so lightness and chroma stay and contrast holds:
1. `#RRGGBB(AA)` → sRGB 0–1 → linear (c ≤ 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055)^2.4) → OKLab (Björn Ottosson's matrices) → L, C = √(a² + b²), h = atan2(b, a).
2. h += degrees × π / 180; back to linear sRGB with the same L and C.
3. When a channel falls outside [−0.0001, 1.0001], C is lowered by bisection (24 steps between 0 and C) to the most that fits; the channels are then clamped to [0, 1].
4. Back to sRGB, each channel rounded to 0–255; alpha kept. Neutral colors (C near 0) stay as they are: a part that should keep its color across years must be grey, black or white. A turn of 0° (or a whole turn) leaves the design as it is.

**A design file** (`assets/passport/<id>.json`):

```json
{
  "format": "arctern-passport-design", "version": 1,
  "id": "pole-to-pole", "name": "Pole to pole",
  "symbols": { "tern": { "size": [240, 120], "shapes": [] } },
  "terrain": { "spots": 5, "turns": 3 },
  "light": {},
  "dark": {}
}
```

`format` and `version` must be these; `id` is the file's name. `symbols` (optional) are drawings both looks reuse with `use`, each `size` units wide and tall. `terrain` (the generic design only) gives how many spots and turns its terrain has. A file is refused (IllegalArgumentException) when it is not of this format or version, a look lacks a color token, `parts` are not 5 or `shades` not 4, a color is not CSS hex, a shape or paint is of no known kind, a `use` names a missing symbol, a shape other than a path is marked as terrain, or a part with terrain lacks `terrain` at the top or has another number of spots.

**A look** (`light`, `dark`):

```json
{
  "colors": {
    "page": "#F2F7FA", "pageEdge": "#C9DCE6", "title": "#0B3A5B", "bandText": "#0B3A5B", "text": "#0B2F45", "label": "#4A6B80",
    "accent": "#0B3A5B", "highlight": "#C8102E", "track": "#D6E4EC", "bar": "#0B3A5B", "line": "#B7CFDC", "land": "#D3E2EA",
    "dot": "#0B3A5B", "mrzBackground": "#E3EEF4", "mrzText": "#0B2F45", "photo": "#DCE9F0",
    "board": "#0B2F45", "boardText": "#FDE68A", "flap": "#0B3A5B", "flapText": "#FFFFFF", "flapEdge": "#00000000",
    "cover": "#E4EFF5", "coverText": "#0B3A5B",
    "parts": ["#0B3A5B", "#4E8DB3", "#9FC3D8", "#C8102E", "#E8A0AA"],
    "shades": ["#E1ECF2", "#9FC3D8", "#4E8DB3", "#0B3A5B"]
  },
  "cover": { "shapes": [], "texts": [], "terrain": { "at": [100, 146], "spots": [[100, 146], [70, 138], [130, 138], [84, 156], [118, 154]] } },
  "band": { "shapes": [] },
  "head": { "shapes": [] },
  "paper": { "shapes": [], "repeat": true }
}
```

Color tokens (`PassportDesigns.TOKENS`), all required:
- `page` a page's background, `pageEdge` its 1 dp border; `title` the band's "FLIGHT PASSPORT" (with the year) and an inner page's title; `bandText` the band's "Arctern".
- `text` body text; `label` small-caps labels, subtitles and secondary text; `accent` big numbers and headline values; `highlight` the one standout (the worst delay share, the busiest bar, the first and last milestone).
- `track` a bar's empty part, `bar` its filled part (also year and month bars, milestone dots), `line` rules and the milestone line.
- `land` the data page map's land, `dot` the airports on it (routes keep the Map tab's colors by how often flown).
- `mrzBackground`, `mrzText` the machine-readable strip; `photo` behind the photo.
- `board`, `boardText` the worst-delay departure board; `flap`, `flapText`, `flapEdge` the split-flap digits of the time lost (a transparent `flapEdge` draws no edge).
- `cover` the cover's background, `coverText` its type unless a text says otherwise.
- `parts`: 5 colors, in order, for parts of a whole (makers, cabins, emissions by cabin); `shades`: 4 for the calendar, from no flight to the most.

**Parts**, each in its own units, all lengths in them (stroke widths, dashes, radii):
- `cover`: 200 × 284 units, scaled to the cover's width (a cover is 200 : 284, like a passport), clipped to its rounded shape. Its `texts` are lines of type.
- `band`: the data page's top, 358 × 64 units, x to the page's width (sx) and y to the band's 64 dp (sy). Paths and rects are drawn under that scale, strokes and dashes included (as SVG with `preserveAspectRatio="none"`); a circle's center is scaled by (sx, sy), its radius and stroke by sx; a `use` symbol's top left by (sx, sy), its width by sx, its proportions kept. Clipped to the band. The app writes "FLIGHT PASSPORT" (and the year) in `title` and "Arctern" in `bandText` at its left, centered down it.
- `head`: the top of every inner page (pages 2 to 11), 358 × 56 units, scaled as the band is (y to 56 dp) and clipped to itself; the app writes the page's title (capitals, in `title`) and subtitle (in `label`) at its left, centered down it. A rule under it is a shape.
- `paper`: every page's background, 358 × 700 units laid from the page's top at its width (one scale), clipped to the page: a longer page shows more of it, never a stretched one. Its `rings` are drawn first, then its other shapes in order; with `"repeat": true` the other shapes are drawn again every 700 units down to the page's foot (rings go on by themselves).
- `terrain` (generic design): where the part's terrain was drawn (`at`) and the `spots` it can go to, as many as the top-level `terrain.spots`. Its paths marked `"terrain": true` are drawn translate(spot) · rotate(angle) · translate(−`at`) in the part's units (inside the band's and head's (sx, sy) scale), turning clockwise.

**Shapes**, drawn in order:

```json
{ "path": "M0 0 C 10 0, 20 10, 20 20", "fill": "#0B3A5B", "stroke": "#C8102E", "strokeWidth": 1.2, "dash": [3, 4], "cap": "round", "opacity": 0.7, "terrain": true }
{ "circle": [100, 40, 3], "fill": "#E0E7FF", "opacity": 0.7 }
{ "rect": [0, 278, 200, 6], "radius": 0, "fill": "#C8102E" }
{ "use": "tern", "at": [22, 168], "width": 70, "flip": true, "opacity": 1 }
{ "rings": [304.3, 210], "step": 9, "stroke": "#0E5E8C14", "strokeWidth": 1 }
```

- `path`: SVG path data (M L H V C S Q T A Z, absolute or relative). `circle`: center and radius. `rect`: left, top, width, height, with corners of `radius` (default 0).
- Paths, circles and rects take a `fill` and a `stroke` (either may be left out; with neither nothing shows), `strokeWidth` (default 1), `dash` (on and off lengths; default solid), `cap` (`butt` by default, `round`, `square`) and `opacity` (default 1, multiplying the paint's alpha). A path's or rect's dashed stroke is drawn as the outline of its dashes filled with the stroke's paint: dashed and stroked once per shape and scale drawn (Skia's `getFillPath`, at the pixels a unit is drawn, the larger way when scaled unevenly, as a stroke is dashed there), not each frame. A shape its opacity leaves see-through isn't drawn.
- `use`: a symbol, its top left at `at`, `width` wide (its height by the symbol's proportions); `flip` mirrors it left to right within its box; `opacity` multiplies its shapes'.
- `rings` (paper): the web of CSS `repeating-radial-gradient(ellipse at cx cy, …)`: ellipses round the center every `step` units, each in the proportions of the 358 × 700 page's farthest sides from the center (`farthest-corner`), out to this page's farthest corner, `strokeWidth` wide in `stroke`.
- A paint is a CSS hex color (`#RRGGBB`, or `#RRGGBBAA` with alpha), or a gradient in the part's units: `{"linear": [x1, y1, x2, y2], "stops": [[0, "#0F1B33"], [1, "#22345A"]]}` or `{"radial": [cx, cy, r], "stops": [[0, "#FFFFFF40"], [1, "#FFFFFF00"]]}`.

**Cover texts**:

```json
{ "text": "{year}", "x": 100, "y": 222, "size": 20, "font": "serif", "weight": 600, "spacing": 4, "align": "center", "color": "#FDE68A" }
```

- `text`: the words; a text with `{year}` is that year (and left off the all-time passport).
- `x`, `y`: the anchor and the text's baseline (as SVG `text`); `align` `start`, `center` (default) or `end` of the text at `x` (SVG `text-anchor`).
- `size` (font size) and `spacing` (letter spacing, default 0) in units, so the type keeps its place at any size and whatever the phone's font scale; `font` `serif` (default), `sans` or `mono`; `weight` 400 (default) to 700; `color` defaults to the look's `coverText`.

## Statistics

The Dashboard computes every figure in memory (`util/`); Stats shows them from [the cache](#the-cache), which keeps them on the phone.

### Which flights count

- Only **past** flights: not cancelled, `leavesAt ≤ now` (re-evaluated every 60 s). Diverted flights count except in delays and speeds.
- The Dashboard and milestones use all past flights; Stats' year filter applies to every Stats panel. Year, month and weekday come from `flightDate`.

### Common inputs

- **Airline label** (`CardSettings.airline`): name, else IATA, else ICAO code; with codeshare `OPERATING`, a codeshare flight's operating airline name, else code.
- **Airport identity** (`Stats.AirportNames`), for totals, airport and route rankings, delays by route or airport, drill-down lists and milestones: codes trimmed and upper-cased; an IATA field not of 3 characters is no IATA code; an end with only an ICAO code takes the IATA code another flight gives that ICAO code; else an end is its IATA code, else ICAO; one with neither is skipped.
- **Countries** compare by stored name. **Distance** mixes track lengths and airport geodesics; only emissions and speed records correct for it.

### Totals

Flights; distance (also as a ratio to `EARTH_KM = 40_075.017`, `MOON_KM = 384_400.0`, `SUN_KM = 149_597_870.7`); distinct airlines, countries and airports; time in the air (Σ `airTime`; shown in turn in days, hours and minutes, months from one month on and years from one year on). Fine print counts flights with estimated air time and flights left out for lack of times.

### Time in the air

`TimeStats.airTime(f, taxi)`, estimated schedules and diverted flights included:
1. Takeoff and landing known: `landing − takeoff`, exact (null if not positive).
2. Else the gate times `gates(f, taxi = taxi)` pairs ([never an actual time against a planned one](#derived-values)), both known: `start = gateOut + out`, `end = gateIn − in` (the airports' taxi minutes), except that with actual gate times a known takeoff or landing is used as it is (with planned ones it is not); `gateToGate = gateIn − gateOut`, null if ≤ 0, else `max(end − start, gateToGate / 2)`, estimated.
3. Else, if `durationMinutes > 0`: `max(duration − out − in, duration / 2)`, estimated.

### Average speed

`TimeStats.speed(f, taxi, km = distance)`, km/h; null if `km ≤ 0`, cancelled or diverted. Its time in the air is `airTime`'s steps 1 and 2 (the same `start`, `end` and pairing of gate times: both actual, else both planned, at any age), but not from planned times that are `scheduledEstimated`, and null where those steps give no times (no duration fallback). Without both runway times it is estimated, with air time `max(end − start, gateToGate / 2)`; null if ≤ 0.

### Delays

`arrivalDelay`: null if cancelled, `scheduledEstimated`, diverted or no `arrUtc`; else `actualArrUtc − arrUtc` rounded to the minute (exact), else `landingUtc + taxi-in − arrUtc` (estimated). Negative = early. Over the flights with a delay:
- average = Σ `max(0, minutes)` / count; total = that sum;
- on time = `minutes < ON_TIME_MINUTES` (15), early included;
- worst = largest positive; early count and minutes; most early; most delayed (positive, latest first).

By airline label, route (directional) and departure airport: sorted by average descending, then count; shown only with at least 2 groups.

### Emissions

`util/Emissions.kt`: one passenger's share by the DESNZ (UK government) 2026 business-travel air factors, kg per passenger-km; none if cancelled or `distance ≤ 0`.
- Band: < `DOMESTIC_KM` (500) domestic, any class; < `SHORT_HAUL_KM` (3,700) short-haul; else long-haul.
- Class from lower-cased `cabinClass`: contains "premium"; contains "econ" or is "coach"; contains "business"; contains "first"; else unknown. Short-haul: economy/premium → `SHORT_ECONOMY`, business/first → `SHORT_BUSINESS`, unknown → `SHORT_AVERAGE`. Long-haul: per class, unknown → `LONG_AVERAGE`.
- The factors include DESNZ's 8 % uplift (`UPLIFT = 1.08`); a tracked flight uses `distance / 1.08`, for its band too.

| Factor | CO₂ | CH₄ (CO₂e) | N₂O (CO₂e) | with non-CO₂ |
|---|---|---|---|---|
| `DOMESTIC` | 0.13395 | 0.00022 | 0.00134 | 0.22928 |
| `SHORT_AVERAGE` | 0.07466 | 0.00001 | 0.00092 | 0.12786 |
| `SHORT_ECONOMY` | 0.07344 | 0.00001 | 0.00090 | 0.12576 |
| `SHORT_BUSINESS` | 0.11016 | 0.00001 | 0.00135 | 0.18863 |
| `LONG_AVERAGE` | 0.08913 | 0.00001 | 0.00129 | 0.15282 |
| `LONG_ECONOMY` | 0.06826 | 0.00001 | 0.00099 | 0.11704 |
| `LONG_PREMIUM` | 0.10922 | 0.00001 | 0.00157 | 0.18726 |
| `LONG_BUSINESS` | 0.19795 | 0.00002 | 0.00285 | 0.33940 |
| `LONG_FIRST` | 0.27304 | 0.00003 | 0.00394 | 0.46814 |

The last column (1.7 × CO₂ + CH₄ + N₂O) is DESNZ's; the code adds no multiplier. Gas masses are CO₂e / `GWP_CH4` (28) or `GWP_N2O` (265).

### Milestones

`Milestones.of` numbers past flights `n = 1, 2, …` in `departureOrDate` order. Per flight, in this order:
- `NTH_FLIGHT`: n ∈ {1, 10, 25, 50} or a multiple of 100.
- `DISTANCE`: once per flight when `⌊Σ distance / EARTH_KM⌋` goes up, and once when Σ first reaches `MOON_KM`.
- `NEW_COUNTRY`, `NEW_AIRPORT`: departure, then arrival, not seen before ([airport identity](#common-inputs)).
- `NEW_AIRLINE`: label not seen. `NEW_AIRCRAFT`: `aircraftName`, else `aircraftType`, not seen (exact). `NEW_CLASS`: trimmed class not seen, case-insensitive.
- `SAME_AIRCRAFT`: a trimmed, upper-cased registration seen before, on every repeat.

Flight 1 gets only `NTH_FLIGHT`, but its values count as seen.

### Records

`util/Records.kt`; ties keep the latest `flightDate`, then the latest `departureOrDate`, then the greatest `id`, whatever order the flights come in.
- Longest/shortest: `distance > 0`; in time: `durationMinutes > 0`, "~" when the duration is estimated.
- Fastest/slowest: `speed` with `km = distance` when tracked, else `distance × UPLIFT`; "~" when estimated or untracked. A speed the data checks call impossible (`Connections.FLIGHT_ERROR_KMH`, 2,000 km/h) is no record.
- Northernmost/southernmost airport: date-aware positions, (0, 0) skipped; only a strictly higher/lower latitude replaces, so the first flight to use it is kept.
- Most time zones crossed: `d = |arrUtcOffset − depUtcOffset| mod 1440`, `1440 − d` if `d > 720`, in hours; needs both offsets.

### Breakdowns and highlights

- Percentages are of the panel's own sum. Scope: none if a country is empty; "Domestic" for equal countries; else "International" (a continent unknown), "International, same continent" or "Intercontinental". Continents: a flight counts once per distinct continent of its ends.
- Busiest: the year with the most flights; for one year's flights (a year picked, or all in one year), the month with the most instead, 2 flights or more, ties to the latest (`busiestMonth`). Most flown route: the top one, only when flown more than once (`mostFlownRoute`).
- Early: `localDepartureHour` in 5..7; night: ≥ 22 or 0..4. Wide-body: the upper-cased type or name contains one of A30, A33, A34, A35, A38, A310, B74, B76, B77, B78, 747, 767, 777, 787, DC10, MD11, L101, IL86, IL96, or the type is one of 300, 310, 330–333, 338, 339, 30A, 30B, 342, 343, 345, 346, 351, 359, 388, 741–744, 748, 762–764, 772, 773, 778, 779, 77E, 77F, 77L, 77W, 77X, 781, 787, 788, 789, 78J, 78X, D10, DC1, M11, MD1, IL8, IL9.

### Spending

`Money.spend` over the flights in view: trips are rebuilt from them; a trip counts if any flight has payments, adding all of them at cost (`amount × (1 + adjustment)`). Sums are per upper-cased currency ("?" if none) and per points method (`Payments.pointsLabel`: "Flying Blue miles", or "Avios" when the name has the unit); points count as money at their method's value. Each payment converts into `Units.currency` on its rate day, as for a [flight's total](#prices-and-payments); a trip with a payment that can't convert (no currency, no rate, or points without a value, named apart) is left out of converted figures. `perTrip` divides by converted trips, `perKm` by the distance of all their flights, priced or not.

**Rates** (`util/ExchangeRates.kt`): monthly averages since 1999-01-01, base USD, 49 currencies. Bundled: `assets/rates/monthly.csv` ([from the arctern-data submodule](#build-tests-and-ci), made by `tools/cache_exchange_rates.py` from free sources only), per month and currency:
1. the median (mean of two) of each daily source's average, crossed to USD through that source's own USD rate each day: Federal Reserve Board H.10, ECB euro reference rates, National Bank of Kazakhstan official rates, Colombia's TRM (COP);
2. where none quotes the currency that month, the U.S. Treasury's quarterly reporting rates, averaged: each day's rate interpolated on a log scale between the Treasury's dates, but held until a mid-quarter amendment (a jump), the latest held to today;
3. from their start, official pegs instead: AED 3.6725, SAR 3.75, QAR 3.64 per USD; MOP 1.03 per HKD.

With `rates` on, Frankfurter's monthly averages for the same currencies are downloaded; whichever reaches the later month is used (read at start-up). A download (CSV `date,base,quote,rate`) is kept whole or not at all (written to a `.part` file, then renamed; one that can't be written counts as a failed download) and is stale after 24 h. `rate(code, day)`: USD = 1; the day capped at the last month + 31 days; the month's rate, else an earlier month's within `MAX_GAP_DAYS = 62`, else null. `convert = amount / rate(from) × rate(to)`.

### Rankings and drill-down

`Stats.rank`: each flight's distinct non-empty keys get +1 and + `distance`; sorted by count and distance (descending), then label, or by distance when chosen. Keys: aircraft name, else type; route "DEP → ARR" (directional, both codes needed); airline label; both airports; registration (trimmed, upper-cased); both countries. A figure's flight list matches by the same keys, so counts agree; a registration's is its [aircraft page](#aircraft-page).

### Display conventions

- "~" marks estimates on single-flight values only, never on totals or averages.
- Money on Stats (`Format.money` with `sign`): a currency's sign only where no other currency shares it (`US$`, `CA$`, `NZ$`, `JP¥`, `CN¥`, `€`, `£`…), else its code (`CHF 1,000.00`); per trip and per km in the total's currency.
- `Format.UNIT_SPACE` (U+2006 + U+2060) separates numbers from units.

### The cache

Stats' views (all years, and each year: `util/StatsView.kt`) and the [passports](#flight-passport) are kept by one cache, `util/LogbookEngine.kt`, updated incrementally; `StatsView.of` and `Passport.Book.of` work them out afresh as before and stay the reference: every kept view and book equals theirs from the same inputs (a test applies random edits, settings changes and land travels and compares all of them after each). Its inputs (`LogbookInputs`): the flights that [count](#which-flights-count) in the app's order, the aircraft, the reference data, the currency, exchange rates and payment methods, the codeshare setting, the land travels that have left, the day (UTC), the date style and the locale.
- **Level 1, a flight's facts** (`util/FlightFacts.kt`): what the figures read from one flight, each by the statistics' own code: the airports placed on its date, time in the air, delay, the speed and time-zone records, whether the duration is estimated, scope and continents, the continents of its countries, the type's name, CO₂, the local departure hour, wide-body, the airline as shown; its aircraft's age; each payment's points label, cost, money and the amount converted into the user's currency. Worked out again only for a flight that changed (every field compared), whose aircraft changed, or, for the payments, when the currency, rates or payment methods did; a new reference data, codeshare setting or locale starts afresh.
- **Level 2, a year**: each year's Stats view and passport are built from that year's facts and kept while those facts (the same ones, in the same order) and the settings stay; a passport of a later year whose own flights are unchanged only takes the new flight count up to its end, its airlines' first dates, the countries reached before it, its milestones and the first flight date (`PassportBuild.patch`).
- **Level 3, all years**: Stats' all-years view joins the years' lists (delays, early, night and wide-body flights, when each year's flights come together in the app's order) and adds up their counts, times in the air, months, weekdays and years, and takes the top of the years' records (the northernmost and southernmost the first in departure order); the all-time passport adds up the years' air time, CO₂ by year, flights by year and day counts and takes the top of their records. What depends on the order of all flights (sums of distances, CO₂ and prices, rankings, airports named by another flight's IATA code, trips) is worked out again from the facts in the reference's order, so the last digit agrees too.
- **Across years**: the milestones of all flights are worked out once per change that builds a book; a year takes its own from them when its flights up to its end come first in departure order and none of its airports known only by an ICAO code gets an IATA code from a later flight, else from its own flights up to then. Each book's home airport is worked out again only when its legs (airports and times of its flights and land travels), its year or, for the all-time and current year's, the day change; a started split isn't reused, as the rounds stop within a minute of the settled one and another start could settle on another home in a near tie. Airport cities, geodesics to home and the map's middle are kept per reference data.
- **On the phone**: `noBackupFilesDir/logbook/`, never in Android's backup nor in the app's [backups](#full-backup-zip) (made again from the flights when missing): `facts-<year>.bin` (each flight's id, hash and level-1 facts but the payments', each airport once), `passport-all.bin`, `passport-<year>.bin`, `stats-all.bin`, `stats-<year>.bin`. Binary (`util/LogbookCodec.kt`): whole numbers as zigzag varints, fractions by their IEEE bits, text as its length in UTF-16 units and each unit in 1–3 bytes (as modified UTF-8), a flag before a value that may be missing, a length before a list. Each file is headed by the format (`LogbookEngine.FORMAT`, 2), its kind and what it holds for: the facts the settings they were worked out with; a passport or view the SHA-256 fingerprint of all it was worked out from (its flights' digests; for a passport every flight up to its year's end in departure order, its land travels, the first flight date and, for the all-time and current year's, the day; the settings). A flight's hash is the SHA-256 of every field of its record (payments too) in that encoding, worked out once per flight; its digest is that hash, or with an aircraft age or payment facts the SHA-256 of the hash and those. The flights up to a year's end are taken in one pass, chained: a year's digest of them adds its own flights' digests, each with its place among those flights, to the year's before. Flights aren't copied into a passport or view: each is its place among the flights the file is about (a passport's own in departure order, a Stats view's year's in the app's order; the fingerprint holds them the same), and only one not among them (a codeshare shown as flown) is written whole. A kept file is used only with this format, kind and fingerprint, and read to its last byte. Only new or changed files are written, each whole (`.part`, then renamed); every other file is deleted (years without flights, older formats).
- **When**: one cache per process (however many view models make a `LogbookCache`, they share its engine, result and files), updating and writing one at a time. The view model keeps the cache up to date 2 s after the last change (a newer change stopping an update), off the main thread; Stats and a passport ask it for the current inputs when opened, getting the kept result at once when nothing changed. Until it is ready for the current inputs, Stats shows nothing and a passport its cover and blank pages, never older figures; if the cache fails, the screen works its figures out itself.

## Data checks

`util/Connections.kt`: `Connections.check` gives issues per flight id over the whole logbook (past, upcoming, cancelled); none until the reference data loads. It runs again when the flights or the reference data change, and each minute while an actual time recorded is more than `FUTURE_MINUTES` ahead of that minute (`ArcternViewModel.flightIssues`: the time checked stops at the latest actual time less `FUTURE_MINUTES`, after which every minute gives the same issues), so a `FUTURE_TIME` error clears once its time has come. Unless a rule says otherwise, departure and arrival are the effective gate times (UTC only; waiting local times ignored); a flight's own speed and length pair them as durations do ([`gates`](#derived-values): both actual, else both planned, never one of each, whatever the flight's age). Minutes are millisecond differences / 60 000, truncated.

### Levels and the marker

`ERROR`: impossible in reality, even from estimated times; can't be silenced. `WARNING`: possible but doubtful; silenced by `Flight.confirmed`, which hides current and future warnings. Marker: null without issues; `ERROR` if any issue is one; else null if confirmed, else `WARNING`. Confirming is offered only with a warning or when already confirmed.

### Every `Connections.Kind`

*Timed* flights: not cancelled, both effective times known. `FLIGHT_SPEED` runs on timed flights without `TIME_ORDER`; `FLIGHT_SLOW` only when `FLIGHT_SPEED` found nothing. Messages: `issueText`.

| Kind | Level | Rule |
|---|---|---|
| `TIME_ORDER` | ERROR | Not cancelled; a known actual gate out, takeoff, landing or gate in before the previous known one, or landing = takeoff. |
| `TIME_ORDER` (planned) | ERROR | Not cancelled; `arrUtc ≤ depUtc`. |
| `FUTURE_TIME` | ERROR | Cancelled or not; each of `actualDepUtc`, `takeoffUtc`, `landingUtc`, `actualArrUtc` more than `FUTURE_MINUTES` (5) after `now`, the time the check runs (one issue per time). |
| `TAXI` | WARNING | Not cancelled; `takeoffUtc − actualDepUtc > MAX_TAXI_OUT_MINUTES` (180) or `actualArrUtc − landingUtc > MAX_TAXI_IN_MINUTES` (120). |
| `OFF_SCHEDULE` | WARNING | Not cancelled or estimated; `(actualDepUtc ?: takeoffUtc) − depUtc` > `LATE_MINUTES` (1440) or < −`EARLY_MINUTES` (120). |
| `FLIGHT_LONG` | WARNING | Not cancelled; gate to gate as durations pair them (`FlightTimes.gates`) > `LONG_FLIGHT_MINUTES` (1200). |
| `DIVERTED_HOME` | ERROR | Not cancelled; `divertedTo` equals an arrival code. |
| `SAME_AIRPORT` | WARNING | Not cancelled or diverted; both ends the same airport. |
| `CANCELLED_FLOWN` | WARNING | Cancelled with an actual time (UTC or waiting) or a track. |
| `CANCELLED_DIVERTED` | ERROR | Cancelled and diverted. |
| `PAID_AFTER` | ERROR over `PAID_AFTER_DAYS` (2) days after; else WARNING | A positive payment dated after the flight date (for a trip's payments, its last flight's: `flightIssues(f, tripLast)`). |
| `CASHBACK_OVER` | ERROR | A payment's adjustment below −1. |
| `SEAT_TYPE` | WARNING | Seat matches `\d+A` but `seatType` is Middle or Aisle. |
| `FLIGHT_SPEED` | ERROR ≥ `FLIGHT_ERROR_KMH` (2000); WARNING ≥ `FLIGHT_WARNING_KMH` (1000) | `distance > 0`; distance over the minutes between the gate times [`gates`](#derived-values) pairs (∞ when ≤ 0), unchecked without both: a flight that left, its arrival not recorded, over its planned times at any age, never its actual departure against its planned arrival. |
| `FLIGHT_SLOW` | WARNING | `distance ≥ SLOW_MIN_KM` (300) and `speed` < `SLOW_KMH` (200). |
| `OVERLAP` | ERROR | Pair gap < 0. |
| `TOO_FAST` | ERROR | Pair at different airports: gap 0, or km / gap hours > `IMPOSSIBLE_KMH` (200). |
| `TOO_SHORT` | WARNING | Pair at one airport: gap < `MIN_CONNECTION_MINUTES` (30); at two: gap < `CHECK_IN_MINUTES` (60) + round(km / `GROUND_KMH` (40) × 60). |
| `DUPLICATE` | WARNING | The same flight twice, timed or not: neither cancelled, the same non-empty `flightNumber` (spaces and case ignored; without an airline code, `Enricher.designator`, also the same `airlineName`, case ignored) and `flightDate`, both ends the same airports (`sameAirport`). Each such flight gets one, naming another. |
| `TRIP_PAYMENT` | ERROR with payments; WARNING with only a booking reference | A non-cancelled `grouped` flight with its own payments or booking reference. |
| `TRIP_BREAK` | ERROR | A non-cancelled `grouped` flight with no flight before it, or whose previous flight lands elsewhere. |

### How flights are paired

In departure order, each timed flight is compared only with `last`, the latest-landing flight so far, which it replaces if it lands later; gap = its departure − `last`'s arrival, in minutes. Same airport (`FlightMerge.sameAirport`: non-empty IATA or ICAO codes match, case-insensitive): only `TOO_SHORT`. Different airports: located date-aware on each flight's date, skipped if unknown or at (0, 0); km by `geodesicKm`. Both flights get the issue; `grouped` is ignored.

### Land travels

`Connections.landIssues` (`ArcternViewModel.landIssues`, again whenever the flights, land travels or reference data change; none until the reference data is read) checks each [land travel](#land-travel) against the legs around it, an `ERROR` each (`LandIssue`): the flights (not cancelled; a diverted one arriving at its `divertedTo`) and land travels in time order (a flight by `departureOrDate`, a land travel by `departureUtc`; at the same moment a flight first), a land travel must leave from the airport the leg before it arrives at, and arrive at the one the leg after it leaves from, or at one within `Passport.NEARBY_KM` of it (the same city: LCY for LHR; each located date-aware on its leg's date, skipped at (0, 0); without a place, only the same code). Codes as `Stats.AirportNames` has them (IATA, else ICAO, an ICAO code matched to the IATA one the flights pair it with). No leg on a side, or no code at either end of the comparison: no airport to check on that side. Nor may it leave before the leg before it arrives, or arrive after the leg after it leaves, where both times are known (a flight's at the gate, else on the runway, else planned; the same minute is fine). A flight with no departure instant (only a date, or local times whose zone isn't known) may leave any time on its date: one dated from a day before the earlier of the land travel's `travelDate` and its departure's UTC date to a day after its arrival's UTC date may come on either side of it, so that land travel isn't checked at all; nor is a side whose leg is such a flight sharing its date with another (which of them comes last isn't known). Only the land travel gets the error, never the flights around it. Messages: `LandTravels.issueText`, in the present tense ("This land travel starts at LHR, but the flight before it lands at AMS."; "This land travel leaves at 09:00, but the flight before it arrives at 10:30.": both times on the clocks of the land travel's end: in UTC in UTC mode, or where that zone is unknown (marked "UTC"); each with its date when the two dates differ).

## Needs attention

`util/Attention.kt`: a flight needs attention when its marker isn't null, or when it isn't cancelled and lacks a scheduled departure (`depUtc == null && depHour < 0`), a scheduled arrival (likewise) or an airport name (code not found). Counted in flights; listed as the trips holding one, past or upcoming. A land travel with a [data check error](#land-travels) needs attention too, counted as one more and listed as its own row. Optional fields, import conflicts and duration mismatches don't count.

## Trips and connections

`util/Groups.kt`. Trip order leaves out cancelled flights and sorts by effective departure, else `flightDate`, then `id`. A `grouped` flight joins the trip before it; otherwise it starts one. The trip's first flight carries its price and booking reference. The view model works out My Flights' cards (`listTrips`: the trips, then each cancelled flight alone) once per change of the flights, off the main thread (`flightTrips`, with the flights they come from), for My Flights, the Dashboard's flight form and a flight's details.

My Flights sorts a view's trips once per change of them or of the order, and filters them by the search apart, so typing never sorts again; a search that contains the last one (case aside) looks only among the trips that one found. The list is worked out off the main thread, the last one shown meanwhile, and at once when the screen comes back to the trips it last showed; it goes back to its top when the new order, view or search is shown.

### The connection rule

`connects(prev, next)` holds when all of these do:
1. neither is cancelled;
2. `next` leaves from where `prev` landed (`sameAirport`);
3. `next` doesn't fly back to where `prev` came from;
4. `0 ≤ next.dep − prev.arr ≤ MAX_CONNECTION_HOURS` (24 h), both known;
5. the trimmed booking references are empty on one side or equal ignoring case.

`applyRule(logbook, ids)` judges neighboring pairs over the whole logbook but sets `grouped` only on `ids` (all when null).

### Where the rule is applied

- **Adding a flight by hand:** it gets `connects(previous, added)`; the next flight is re-judged by `connects(added, next)`, which can set or clear its flag.
- **Editing:** no rule; `grouped` is kept (broken trips show as `TRIP_BREAK` or `TRIP_PAYMENT`).
- **CSV import:** a header column with the `connection` alias gives `grouped`; else the rule runs on the added flights only. Merged and existing flights keep their flags.
- **Backup restore:** flags are kept when every flight has a `grouped` key (`connectionsKnown`); else Replace applies the rule to all once `resolvePendingTimes` has brought their times to UTC, Add as for CSV.
- **Sample data:** always the rule. **Keep both:** the imported flag. **Migration 1 → 2:** a deferred [start-up pass](#migrations).

### Merging trips

`Groups.merge` acts on the trips holding the selected flights. It fails with `CANCELLED` (a selected flight is cancelled), `ONE_TRIP` (fewer than 2 trips), `BETWEEN` (another trip lies between chosen ones), `AIRPORT` (a trip's last flight doesn't land where the next chosen trip's first leaves) or `RETURN` (that flight flies back to where the last one came from). Else each later trip's first flight gets `grouped = true`: no gap limit, booking references not compared, one edit-history step.

### Splitting and deleting

Splitting a trip sets `grouped = false` on the later flight (one history step). Deleting a flight clears `grouped` on the surviving flight right after it.

### Trip-level booking and price

A connection flight (one in a trip after its first; a cancelled flight, whatever its `grouped`, is in no trip, from the moment Cancelled is ticked in the form) takes no booking or price of its own in the form; one it has can only be cleared (payments with it). It shows the trip's unless it has its own, "bought … ahead" counted from the trip's first flight. The trip's values are never copied onto it.

## Land travel

`data/LandTravel.kt` (the entity and `LandTravelDao`), `util/LandTravels.kt` (the rules, pure; tested in `LandTravel018Test` and `LandTravelReview018Test`), `ui/screens/LandTravelFormScreen.kt`. A land travel is a journey by land (train, car, bus…) from an airport to an airport, each end with its time, stored in [`land_travels`](#land_travels-table). It isn't a flight: only My Flights (every one, with a [data check](#land-travels) of its own) and the [passport's](#flight-passport) home airport (those that have left by now) use it; statistics, the map, CSV files, trips and merging, the flights' data checks and the Dashboard never see it.

### The form

- **Airports**: picked or typed as on the flight form (`fieldCode`, the same suggestions). Each must be an airport the reference data knows, as on the travel's date (`airportOn`, else the code's current airport); it is saved with that airport's IATA and ICAO codes. An airport left as it was (its code the stored one, however the field shows it: picked again, or typed in lower case) keeps its stored codes.
- **Times**: a date and a time at each end, typed in the time mode the form opened in (kept in saved state, so a mode changed meanwhile doesn't read them the other way): in local time each at its own airport's zone (`FlightTimes.zoneOf`; UTC where that is unknown, and the end says so), in UTC in UTC (`LandTravels.zone`, `LandTravels.instant`). A local time the clocks skipped is saved as late as the gap, as a flight's, and the form says so. Each end shows its zone's offset at the time typed (at noon on its date without one). An end whose airport, date and time are left as they were keeps its stored instant.
- **`travelDate`**: the departure's date at the departure airport, in either time mode (`LandTravels.travelDate`); the UTC date only where that airport's zone is unknown. An unchanged departure keeps it.
- **Checks** (`LandTravels.problem`), in order: a known departure airport, a known arrival airport, the departure's date and time, the arrival's, the arrival not before the departure (the same instant, and the same airport at both ends, are allowed). Save waits for all of them; the first one unmet is shown. Once they are met, the [data check](#land-travels) runs on the land travel as it would be saved, among the logbook's flights and other land travels (off the main thread, its last result shown meanwhile); its errors are shown but don't stop Save, as a flight's don't.
- **Pickers**: an empty date or time starts at what the arrival can take from the departure (its date, its instant on the arrival's clock, else its time), else at `LandTravels.startNear`: the latest arrival by now of a flight not cancelled that has left by now (`FlightTimes.departedBy`: one with only a date once its date is over; arriving at the gate, else landed, else planned, else its departure plus its duration) at the departure airport when one arrived there, else of any flight; else today at noon. A departure date picked gives the arrival that date too, until a date is picked for the arrival itself (kept in saved state; a stored land travel's arrival date counts as picked).
- **Leaving** with changes (an airport's by its code) asks first. What is typed is kept in saved state over a tab switch, a configuration change or the app being ended in the background; a land travel being edited is found again by id once the land travels are read, and its form closes if it was deleted meanwhile. The form waits for the reference data, which has the zones, and for the land travels when one is being edited; Back closes it meanwhile.
- **Delete** (of one being edited) asks first, then deletes it with an Undo in a snackbar.

### In My Flights

- The add button offers a flight or a land travel.
- Land travels are listed only in date order (another order shows none): among the trips by date, then time (a trip by its first flight's `flightDate`, then `departureOrDate`; a land travel by `travelDate`, then `departureUtc`; a trip first at the same moment: `withLandTravels`), under the month of their `travelDate`. Each shows its codes, `travelDate`, its times in the time mode (each local at its airport, one whose zone is unknown in UTC and marked so; days after `travelDate` as `+1`, `−1`; `LandTravels.times`) and the time from departure to arrival.
- **Upcoming** until `departureUtc` has passed (`LandTravels.departedBy`), then **Past**, as flights by their departure; Upcoming is offered when a flight or a land travel is upcoming. **Needs attention** lists those with a [data check](#land-travels) error, whatever the order (in date order among the trips, in another after them, the latest first), each with its messages; a land travel with an error shows the error marker in every view.
- **Search**: a land travel is found by either airport's IATA or ICAO code, or by the reference data's name, city or country of either airport (`LandTravels.matches`).
- **Counts**: "N of M flights" counts the flights listed of all, followed by the land travels listed when there are some ("3 of 72 flights · 1 land travel"); a logbook of land travels alone counts those instead ("1 of 2 land travels"). The Upcoming chip counts the flights and land travels it lists, Needs attention's its land travels with an error too; a month's header counts its flights, or its land travels when it has no flight. A logbook of land travels alone lists them.
- **Selection**: land travels can't be selected; while flights are, they don't open.
- **Reading**: the flights and the land travels are read apart, in either order; the list (with the place in it kept), the empty logbook's message and a kept Upcoming view's return to Past once nothing is left in it wait for both.

### Changes and backups

Adding, editing and deleting a land travel are [edit history](#edit-history-undo-and-redo) steps ("Added LHR → CDG by land"), undone and redone as a flight's. Deleting all flights (Settings, Danger zone) deletes every land travel too, in one transaction; with land travels but no flights it deletes those ("Delete 2 land travels!" to type). A CSV import with Replace keeps them; sample flights are offered only while there are neither flights nor land travels. Backups hold them in the manifest's [`landTravels`](#manifest-fields); a restore with Replace makes them the backup's, one with Add adds those not here already ([Restore](#restore)).

## Prices and payments

`util/Money.kt`, `util/Payments.kt`; the tables are in [Data model](#prices-table).

### Totals

`Money.total(flight)`: each payment's cost (`amount × (1 + adjustment)`), in points for a `Points` method, worth `points × pointValue` in `pointCurrency`. Each converts into the first payment's currency (the first with money, when that is points without a value) at the rate of its day (`Money.rateDay`): its `date`, else `Payments.boughtOn` (when the flight was bought: the earliest date of a payment that isn't money back), else `flightDate` ([rates](#spending)). If one can't (no rate, or points without a value), the total is given in parts per currency and points method, in order of first appearance ("CNY 899.00 + EUR 35.00"). Details, cards and the CSV's Price use this total.

### The form

- Payments are edited as one price while they could be one payment with no method, payee, adjustment or item other than `Ticket`; else as a list. Opening the list from one price takes it along as typed, readable or not, with its currency and date.
- Choosing a method fills in its usual fee or cashback. Cashback over 100 %, an unreadable amount or a currency not of 3 letters blocks saving.
- Amounts: spaces, thin spaces or apostrophes between digits group; a lone `.` or `,` is the decimal point after a 0 (`0,125`), when it is that of the number style in Settings, or when not followed by exactly 3 digits; else it groups (`1.234` is 1234 in the `1.234,5` style). A minus just before the number, after a currency too (`EUR -35`), means money back.
- Stored amounts, fees or cashbacks and points values are put back into their fields with the number style's decimal point, so they read back the same.
- `[Operating airline]` is offered only when another airline operates the flight (a code counts as the airline it names).
- An undated payment's date picker opens on the last payment's date, else the flight date if past, else today. A new payment takes the last one's currency; payments without an amount are dropped on save.

### Settings → Payments

Methods and payees are edited, deleted and merged by the rules of [their tables](#payment_methods-and-payees-tables). A `Points` method's value is entered per 100 points, stored per point.

### The payment breakdown

The CSV's Payment Breakdown and the JSON export's `paymentBreakdown` (`Payments.breakdown`, read by `parseBreakdown`): payments separated by `;`, each

```
<item> <amount> [<currency> | <unit>] [by "<method>" (<type>[, <±n>%])] [(<±n>%)] [to "<payee>" (<type>) | to [Ticket airline] | to [Operating airline]] [on <yyyy-MM-dd>]
```

as in `Ticket 412 EUR by "Mastercard" (credit card, +3%) to "Trip.com" (OTA) on 2026-03-02; Upgrade 25000 miles by "Flying Blue" (points)`.
- Writing: names are quoted, a quote inside doubled, and so is a unit of more than one word; `;` inside quotes is kept. Amounts are plain decimals (negative for money back); method types are lower-cased, payee types too except `OTA`; the adjustment goes with the method, else alone in parentheses.
- Reading: numbers are finite (`NaN`, `Infinity` and `1e999` are none, as amounts or adjustments); the words before the first number are the item (unknown: `Other`; none: `Ticket`); the word after the amount is a currency code (three letters) or, for a `Points` method, its unit; a method's unknown type is `Credit card` (`Points` after a unit that isn't a currency code); a payee of type `airline` is `[Ticket airline]`, one of no known type `OTA`; points without a method ("20000 Avios") get a `Points` method named after their unit.

### Aircraft page

Keyed by registration, trimmed and upper-cased. Its numbers count the flights flown on it (departed, not cancelled); its list has every flight linked to it. Age from Built `2007`, `2007-11` or `2007-11-15`: a year alone counts from 1 July, a month from its 1st. The editor keeps changes only on Save, saving a new or removed photo after the details (a photo picked waits meanwhile in the app's cache, `picked-aircraft-photo-<id>.jpg`, one per aircraft, deleted when its editor closes); leaving it with anything typed or picked, readable or not, asks before discarding; a type or airline picked from its list fills its code too (an airline's IATA code, else ICAO), and an airline's or operator's code filled so is cleared when its name is typed over (one typed or looked up stays). The country's flag is found by name, case-insensitive. The photo is decoded reduced by the largest power of two that keeps it at least as large as what it fills (the page's width at 16:10; the editor's 112 × 70 dp frame), the last 24 MB of them kept in memory by file name and the size they fill.

Without the user's own photo and with `photos` on, it shows Planespotters' photo for the registration, crediting the photographer and linking to the photo's page as given. Answers and images are kept in memory only, at most a day (100 answers, 6 images); failed requests and answers that can't be read aren't kept. A link to `https://www.jetphotos.com/registration/<registration>` is always there.

With `adsbdb` or `flightera` on, the editor can look the registration up: found values fill empty fields; those differing from the user's (ignoring case) are offered to take or leave; nothing is kept until Save.
- adsbdb: model = manufacturer and type (`A320 214` becomes `Airbus A320-214`, the maker left out when the type starts with it); the registered owner is the airline, its country the country.
- Flightera: the first flight is when it was built; its seat counts by cabin are the seats.
- With no country from the source (never from Flightera) and the field empty, the registration's nationality mark gives it ([Reference data](#reference-data)).
- A found airline code becomes the app's own (IATA, else ICAO) as today's airline with that code has it, whose name fills in when the source gave none.
### Seat maps

A seat map ([tables](#seat-map-tables)) stands on its own (`ui/screens/SeatMapScreens.kt`, `SeatMapEditor.kt`). Its title (`SeatMaps.title`) is its label when it has a name, else its airline and type, else those of the first aircraft using it (by registration) as a new map would take them, never the registration. Its type (`SeatMaps.typeOf`) is its `typeCode`, else that of the first aircraft using it with one; a map without one opened from Settings is shown, edited and saved with that one; on an aircraft's page, it is shown and edited with that aircraft's type (its own, else its flights'), its seats described as on that type.

Settings lists the maps alphabetically by title, with a search first when there are more than 12 (`LIST_ALL`). A query (trimmed, case aside) finds the maps with each of its words in their title, airline, name, type code, that type's model in `planes.json` (`Lufthansa A350` finds A359s) or the registration of an aircraft using them, and shows the 30 most relevant (alphabetically among equals). Without a query, the maps the user's aircraft use come first, then all by airline (alphabetically, case aside; none last). When a map is added there, an airline picked from the app's gives its name and a type picked from `planes.json` its ICAO code; the type is upper-cased and the name defaults to a new map's for that airline and type. A seat map file opened there adds its map as it is, named as in the file (else as a new map); if a map of that airline has that name (case aside, `SeatMaps.withName`), nothing is added when the two are the same but for their names' case (`SeatMaps.sameMap`), or but for the file's type or airline where the user's map has none and an aircraft using it has that type or airline (its name, else its code), as sharing it writes them (`SeatMaps.sameAsShared`); else the user keeps theirs, replaces it with the file's (keeping its id, airline and name, so its aircraft use the file's), or renames the file's, offered the name plus the first number from 2 that no map of the airline has (`SeatMaps.freeName`). A map needs a name no other map of its airline has. The aircraft editor's map choice lists every map, those of the aircraft's type first (as typed there, else its flights'), then of its airline, then by title, under a search that finds maps as Settings' does (all it finds, the most relevant first); the map chosen stays first, found or not (`mapChoices`); picking one shows the map drawn whole to confirm (`SeatMapPreviewDialog`, with `SeatMaps.seatsNote` on its seats), then fills the aircraft's seats per cabin with the map's counts only when they are empty, and changes no map. Using another map of the airline from a new map's start screen is confirmed the same way.

Reading the maps: Settings' list is lazy and lists the maps by a summary query (`SeatMapDao.observeSummaries`: name, type, whether there is an upper deck, and the seats per cabin as the map counts them, on a deck it has, blocked ones left out), reading each map in full only while it is drawn (the last 48 drawn kept to show at once when one comes back into view; meanwhile its drawing's room is kept); the count on Settings' page is a `COUNT` query. An aircraft's page and Settings' page of a map read that map alone; the aircraft editor's choice lists the summaries and reads a map in full to show it; a new map's start screen, which draws the airline's other maps, reads them all. A search's words and each map's title and searched texts are worked out once per list, the choice's order once per map, not at each comparison or letter.

A search's relevance for a map (`SeatMaps.relevance`), case and runs of spaces aside, is 0.6 × its words' mean score + 0.4 × the whole search's score in the title. A word scores at its best place: 1 in the title, airline, name or the registration of an aircraft using the map, 0.8 in the type code, 0.6 in the type's model; times 1 as a whole word (no letter or digit beside it), 0.75 at a word's start, 0.5 inside one. The whole search scores 1 as the title, 0.75 when the title starts with it (ending where a word does), 0.5 as whole words elsewhere in the title, else 0.25 when the title starts with its first word, else 0.

**The user's seats.** Those of the flights linked to the aircraft (from Settings, to any aircraft using the map) whose seat number reads as a row (1–998, leading zeros dropped) and a letter (`12F`, `012 f`), when the map has that seat. A double-decker's map opens on the deck of the latest of the user's seats on it, else the main deck; its editor opens on the deck the map shows (a new map's on the main deck), and the map shows that deck again, scrolled as it was, after the editor (saved or not), a seat's flight or another tab; opened again, or switched to another deck, the map starts at its top.

**Describing a seat.** By its place among its row's seats on its deck, left to right (one whose middle isn't beyond its side, as one behind another, is on neither side): window (none further that way, and the floor there no aisle), aisle (beside an aisle to the next seat that way, the nearest standing beside it front to back, else the nearest: a strip of floor 30 cm or more wide between them with only partitions or curtains across it, all along where the two stand side by side, else from the front of the one further forward to the back of the other; a box beside them, such as a table or an ottoman, only narrows the floor; 20 cm is enough when the seats of the same cabin with the same two letters have 30 cm between them in another row of the deck, as where the walls coming in at the nose or into the tail narrow the aisle; or, with none further that way, beside floor that is one: between the seat and the walls' line as drawn for the map's type (as far in as they come along the seat), a strip of floor 30 cm or more wide all along the seat, boxes only narrowing it, with beyond it a box beside the seat other than a table, an ottoman, a jump seat or a bassinet, or a seat of its cabin, from the nearest row ahead or behind with one over that floor, that would stand there: its cushion clear of this seat's and of the walls when moved in by as much as the walls come in further beside this seat than beside it, with 30 cm or more between their cells, or, as where a seat is left out of a row, in a row with a seat in line with this one (over half of its cells across) and the walls coming in no further beside this seat; floor beside a suite where no seat would stand, a staggered seat's room between those of the rows ahead and behind, and floor left where the walls come in are the window's), both (a window seat beside an aisle), else middle. The cabin is named unless economy, the deck if upper. Ahead (toward the nose; toward the tail for a seat facing backward), the nearest seat starting ahead over at least half of its cells across (their cells may overlap, leaving no floor between) or box across its cells counts (bassinets, partitions and curtains aside): a facility other than a table, an ottoman or a jump seat at most 40 cm ahead, across at least 10 cm of the seat's cells (all of a narrower seat's), gives "behind a lavatory" ("a shower", "a galley", "a closet", "a bar", "a snack bar", "the stairs", "a wall"); one across less still ends the floor ahead, but one as near across more is what the seat is behind; a partition or curtain across the floor between gives "behind a partition" ("a curtain") whatever is ahead; else, for a seat marked extra legroom and not blocked, an exit door in a wall beside that floor gives "behind an exit" when a seat or box ends that floor (bassinets, partitions and curtains aside), not the deck's end. A seat marked extra legroom says so before what it is behind ("extra legroom, behind a wall"; "extra legroom" alone when it is behind nothing), unless it is blocked (not sold: it keeps the mark but says neither "extra legroom" nor "behind an exit"); a seat not marked never does, whatever floor is ahead of it. A bassinet over that floor, on the seat's side of the nearest partition or curtain there, gives "bassinet position". A row (its seats on the seat's deck: the same number may be a row on the other deck too) with an exit door beside 10 cm or more of one of its seats' cushions, within their cells (front to back; all of a shorter one), or beside any of the front edge of one (as of the row right behind a door), is an "exit row"; one whose seats it is beside only behind their backs (where the cushion is short of the cells) or by less of the back of their cushions (as of the row ahead of a door) isn't. Window seats beside the wing's cells are "beside the wing" (in the editor). Marks: no window (window seats only), doesn't recline, blocked (not sold: drawn, not counted), extra legroom (as the airline sells it, never from the drawing; not drawn); a seat facing backward "faces backward". After the position (", no window" with it), the cabin and the deck, separated by " · ", the notes follow, separated by commas: exit row, extra legroom, what it is behind, bassinet position, faces backward, doesn't recline, blocked.

**Drawing** (`util/SeatPlan.kt`, in dp, a deck at a time). The fuselage is as wide as the deck, centered; with `b` that width capped at 200, the nose's tip is `0.95 b` ahead of the deck's front (unless the nose moves it), the main deck's tail `1.25 b` behind its back; an upper deck ends round over `0.45 b`, without a tailplane. The cockpit's windows are in the nose of the deck with the cockpit only: a 747's upper deck (type code starting `B74`), else the main deck (an A380's too).
- Tail: the cabin narrows as the deck's `tailFrom` and `tailWidth` say, else, with seats, as its type's (`SeatMaps.shapeOf`, by type code prefix; upper decks only for the A380 and 747): over the type's meters at 32 dp each (at most the cabin's back 60%), to its share of the width at the cabin's back; else not. Each wall comes in by `d × (0.45 t + 0.55 t²)`, `t` from 0 at the start to 1 at the cabin's end, `d` half the width lost. The main deck's tail then narrows over its length to a flat end halfway in from the walls at the cabin's back (at least 0.22 of the width in from each), going on at the slope it came with and narrowing faster or, if it came in faster than that, slowing down to the end (`1 − (1 − x)^p`, `p` at most 2.5, the end coming further in, to 4 from the middle at most, to keep that slope).
- Nose: the cabin's front is in it as the deck's `noseTo` and `noseWidth` say, else, with seats, as its type's (upper decks only for the A380 and 747): full width the type's meters behind the cabin's front (at most its front 40%). Its half width is `√(1 − (1 − s)^k)` of the fuselage's, `s` from 0 at the tip to 1 at full width, `k` giving the width at the cabin's front; if that `k` isn't 1.5 to 6, the tip is as far ahead (0.3 to 2 × `b`) as the nearest `k` of those needs for that width, and `k` is what gives it from there (1.2 to 8). A front width of 1 is straight walls.
- Where the walls come in, what stands there is cut along them (1.5 inside: the inner edge of their 3-wide line), its edge, if it has one, running along the cut too (1 wide, just inside it), windows and doors follow them, and seats stay in their cells. The glow round the user's seats and the ring round a picked seat are cut at that same inner edge of the walls' line, straight walls too, so that neither covers it.
- An exit door is a bar 4 wide with round ends, from 2 inside each of its ends, its inner edge on its wall's line and the rest outside (following the wall where it comes in), so that it covers nothing in the cabin; a door too short for that is a dot.
- A seat's cushion is 1 in from each side of its cells and 5 short of their back (front when facing backward), turned about its middle by its angle (and round when facing backward). A tap picks the seat drawn there, else the one whose cells are there. A letter is left out when the nearest seat starting ahead of it over at least half of its cells across (its cells may reach into this one's) has the same letter and cabin; or, where the walls come in, when the seat moved out or in with them: it is in a block by the walls (its row's seats side by side with it less than 20 cm apart, one of them less than 50 cm inside the walls' line at its middle), the row of the nearest seat starting ahead of it over at least a third of the narrower one's cells across has a seat of its letter and cabin over as much, and the walls come in or go out between the two (at their middles) by at least 40 % of how far it is moved across from that seat. A row's number is level with the middle of its seats where most of them start. A cabin's bar runs from a seat's front to the last one's back while no other cabin's seat starts.
- A facility is one shape (`SeatPlan.Shape`), its boxes 1 inside their cells where no other box of it joins; one box when they make a rectangle, else their rounded outline. Its pictogram is at the shape's middle or, when a 16 square there isn't all in it, at the middle of the box inside the shape where the pictogram is biggest (the roomiest of those); where the walls come in, at the middle of that box's part inside them. The pictogram leaves 4 above and below it and 3 at each side, 16 at most; where that is under 8, it is three quarters of the box's narrower side, up to 8; none under 6. A jump seat is a seat of at most 14 × 12 in each box's middle.
- The wing's root spans its cells; its leading edge curves out over 26, then sweeps back by `wingSweep`, its trailing edge by `wingTrailing` (at least 12 behind the leading edge at the frame's edge), else by its type's, else 29 and 0 degrees. The tailplane starts `0.22 ×` the tail behind the cabin.
- All is drawn smaller when fewer than 50 dp are left beside the fuselage for the exit signs.

**Old maps** (0.1.5's database and backups, version 1 seat map files, and a v6 database or a file without the grid) were rows in sections, each of one cabin with the same seats across (letters, blocks between aisles), its seats turned toward the aisle by an angle (or, as pairs, toward each other); places before rows (or at a deck's front or back) of lines across the cabin; facilities over seats' places and lines' squares (a seat's or an aisle's unit across); marks (missing, exit beside a seat, faces backward, blocked, no window, doesn't recline); extra legroom by row (a share of its pitch); the wing's rows on each deck; a taper from a row or a line. They go on the grid as drawn (`legacy/OldLayout.kt`, `legacy/Regrid.kt`); one without a type as of the type it is drawn with, which it then keeps: that of the aircraft using it (`SeatMaps.typeCode`), the most common when they differ, of those as common the first by registration's (`SeatMaps.usersType`; in a backup its aircraft's flights by registration); a version 1 file's as the file's `typeCode`, else that of the aircraft it is opened for; none without one; each deck front to back:
- seats in whole cm, a new row's size ([tables](#seat-map-tables)), wider where their rows have room (up to 120, 100, 60 and 50 across), one size per cabin on a deck (as its rows with the least room allow); aisles 50 or more, sharing the room left (a row without an aisle centered);
- the fuselage as wide as its type's cabin (`SeatMaps.cabinWidth`), else its type's usual economy row on that deck (an A380's upper deck 2-4-2, a 747's 3-3) and 10 at each side, but at least the deck's widest row and 10 at each side;
- a place's lines 100 deep with a facility other than a bassinet, partition or curtain, else 80 with doors, 40 with bassinets or empty, none with only partitions or curtains; half a row and extra legroom rounded to whole cm;
- where the walls as drawn come in (the type's, or the map's taper), each row's first and last blocks move in as far as the walls have at their seats' narrower end, the aisles beside them narrowing to 20 at the least; where the walls would still reach into a seat's cells (inside their line, 1.5 dp inside its middle), floor is left empty: front to back, in front of each row the walls coming in at the nose still reach (and of what stands before it: its place, the deck's front's for its first row), as little as takes it back to where they don't; then behind the last row (before the back's place), as little as keeps the walls narrowing into the tail off its seats; squares at the ends of lines reach the walls;
- `halfBack` blocks by the old rules: half a row lower, with what stands in their seats' places; the section ends that much later (not before the next section right behind it, whose seats under those blocks go back as much); a place inside it comes that much later, but right behind the row's other blocks when no seat stands in the half-back blocks of the row just before it (what stands in the half-back places then beside its first line);
- each seat (not one marked missing, nor one a facility stands in) keeps its cells, cabin and marks, and is marked extra legroom where the old map said so: in a row with extra legroom, or behind a place with exit doors (not at the deck's front) with no facility, partition or curtain right ahead of it in the place's lines (0.1.5's "extra legroom, behind an exit"); a turned one's cells are its cushion's as old maps drew it (`Regrid.asDrawn`: a seat's proportions, 1 to 1.6 times as deep as wide, in the middle of its cells less their room, smaller where it reached out of them when turned, a cell less each way); its turn is its section's (toward its nearest aisle, clockwise toward one on its right; none in the middle of a block between two aisles or in a row without an aisle; as pairs toward its block's middle) and, facing backward, turned round less that;
- each facility keeps its boxes (a partition's or curtain's squares become a line across the middle of their line, at its front in a line with doors); the lines' doors and the exits beside seats become doors over the line's or the seat's cells; the wing's rows become its cells from 50 before its first row's front to 20 behind its last row's back; the map's taper starts at its row's or line's front.

**Starting one.** A new map is of the aircraft's type unless it has one (a file's). Its airline is the aircraft's `airline`, else the `airlineName` of its latest flight with one, else its `airlineCode` (a file's map keeps its own, else takes the file's `airline`). Its name is the type code (else the model) plus the first letter from A that no map of that airline (case aside) has after it (`A388A`; `Seat map A` without a type). An aircraft's type, here as in the editor and the drawing, is its `typeCode`, else that of its latest flight with one: the flight's `aircraftType`, or the type its `aircraftName` names in `planes.json` (`SeatMaps.typeCode`), as an ICAO code when `planes.json` has it. A map starts from a usual cabin of its type (one from the aircraft's `seats` when known, and one of economy only: as many seats, else the type's usual rows, fewer when its cabin length is known and they wouldn't fit in it as a usual cabin lays them out); another map of its airline (case aside), shared from an aircraft's page, copied from Settings (every one of the type, its own else a using aircraft's, else three; of the type first, then by label, else by the first using aircraft's airline and type); a seat map file; or ten rows of the type's usual economy: for a type of known cabin length, on a deck of its cabin's width (else as wide as the rows need) and length, behind all from the first cell where the walls coming in at the nose, as drawn, keep off all their cells (inside the walls' line, 1.5 dp inside its middle; a seat whose cells come nearer than that to the straight walls, as far inside as there), as many of the ten as fit; for another type, laid out as a usual cabin is, its seats off that type's walls as drawn, on a deck made as much longer (floor left empty behind the last row) as it takes for the walls narrowing into the tail, as drawn, to start behind the last row (never longer than 80 m). Nothing is kept until the editor saves.

Usual letters by ICAO type code prefix (`SeatMaps.usual`): 3-3 narrow bodies by default, 2-3 (A220, 717, MD-80, DC-9, Superjet, ARJ21), 2-2 regional jets and turboprops, 1-2 (ERJ-135/145), 2-3-2 (767), 2-4-2 (A300, A310, A330, A340), 2-5-2 (DC-10, MD-11, L-1011 TriStar), 3-3-3 (A350, 787, Il-86, Il-96), 3-4-3 (777, 747, A380); business and first 1-2-1 on wide bodies, 2-2 on narrow ones. An A380's business (type code starting `A38`) is on its upper deck when it has other cabins too. A usual cabin is laid out as an [old map](#seat-maps) of the aircraft's type and put on the grid the same way, its seats off that type's walls as drawn: rows from 1 without a row 13, the main deck's first; a cabin has as many rows as its seats fill, its last keeping only the seats left (losing its last letters); each deck's front gets a line with exit doors in both walls, a lavatory over the first block and a galley over the last, its back a line with lavatories over the first and last blocks, then a galley across between exit doors. A deck of a type of known cabin length is laid out that long when it fits in it (the walls as drawn on a deck that long), floor left empty behind its last row (after any its seats need) putting what stands there at the deck's back; one whose seats need more is as long as they need, its note ending "; longer than the <type code>'s cabin". The wing goes where its type's is (`SeatMaps.wingOf`, by type code prefix, for the main deck and an A380's or a 747's upper deck: its root's cells, cm from the cabin's front, from the type's scale drawings) when the deck reaches that far, else over each deck's rows a third to three fifths of the way back.

**Editing**, a deck at a time. An upper deck starts empty, as wide as its type's upper cabin (else as the main deck) and as long (else 8 m). Moves and sizes step by 1 or 10 cm, and tapped cells snap to the step. A typed number is taken only on Enter, within its bounds; for picked seats a typed row number is their first row's (the others keeping their distance), and a typed room at a side is that room. Renumbered or relettered seats stay picked; a letter refused gives way to the seat's own in its field. When what has the focus in the panel below the drawing goes away with what the panel shows (a seat unpicked, by Back too; another tool or deck; a button giving way to others), the panel itself takes the focus and keeps it until it is moved (Tab, the arrows, a tap): a hardware keyboard's Enter, the number pad's Enter and a D-pad's center do nothing there, nor around a typed number's field after its Enter.
- Seat angles step by 5 degrees (−60 to 60). Seats copied behind go right behind the picked ones (as far back as they reach), numbered as many rows on, keeping their marks; the deck is made as much longer as they need, never longer than its type's cabin (`SeatMaps.cabinLength`) when that is known, or than it already is when longer. A change is refused, saying why (turning seats or facing them backward too), that would put a seat's solid part over another's or a box's cells, a seat past the deck's edge, or two seats on one number and letter; or that would have the walls as drawn (where they come in at the nose or into the tail) cut a seat's solid part (past the middle of their line by more than 0.05 dp), or cut one further than they did.
- New rows start as the cabin at the deck's back, with its fullest row's letters, its usual seat width and row pitch in cells, aisles 50 and no row 13 unless asked; they go from a tapped cell, else behind all on the deck from the first cell where the walls coming in at the nose (as far as they reach on the longest deck), as drawn, keep off all their cells (inside the walls' line, 1.5 dp inside its middle; a seat whose cells come nearer than that to the straight walls, as far inside as there), each in the deck's middle (the deck made wider by both sides alike, and longer, as needed, never longer than its type's cabin when that is known, or than it already is when longer); refused onto taken numbers, something standing there, past the deck's back, or where the walls cut them.
- A box of a kind added while a facility is picked goes into that facility when of its kind and joining it, else is a new facility (a partition or curtain along one of the box's edges); nothing goes over something else. A thin kind changes only to a thin kind; another width or length is only for a facility of one box.
- A new exit door is 80 cm long, in one wall or both.
- Size: the room between the walls and what stands on the deck changes by a cell at each side, never cutting into it, bringing the walls, where they come in, into a seat (further than they were), nor making the deck longer than its type's cabin (or than it is, when longer); at the front and left, what is there moves with it (the wing's, the nose's and the tail's cells too). What then reaches past the deck's front or back stops there: an exit door or the wing (gone when none of it is left), the deck's own nose reaching full width at its last cell at the latest, its own narrowing into the tail starting at its first at the earliest; its own walls reaching full width ahead of the front, or narrowing from behind the back, become straight walls of its own, so that the type's don't come back. On a deck with no seat or box the room is measured to its middle and the opposite side changes alike, so the deck stays centered and the side changed has the room set. A refused size names the limit it would pass (40 cm to 12 m wide, 40 cm to 80 m long, its type's cabin length), else what stands on the deck.
- A new wing goes where its type's is when the deck reaches that far, else from a third to three fifths of the way back; its sweeps step by a degree, its type's until set.
- Nose and tail (per deck): where the walls reach full width, or where the narrowing starts, steps by a cell, the width at the front or back by a percent, from what is drawn: the type's, else the nose from 3 m back and the tail from four fifths of the way back, to 80%. Straight walls set a full width when the type has its own nose or narrowing there, else take the map's own away; going back to the type's takes the map's own away.
- Undo and redo keep 200 changes; a new change ends what could be redone. The editor draws a map by its type, else the aircraft's.
- The changes not yet saved and the undo and redo steps are held in memory while the app runs (`SeatMapDrafts`), by a random key of the editing kept in saved state with its deck, tool, zoom and step, and only for the map they were made to: after another tab or screen, or the screen made anew, the editor goes on from them (Back still asking before they are discarded). Save, Discard and leaving with no change forget them; of editings ended otherwise (their screen closed some other way), the least recently used beyond 8 are forgotten.

**Sharing.** A seat map file, `<label> seat map.json` (without a name, `<airline> <type> seat map.json`, the map's, else its aircraft's), is `{"format": "arctern-seat-map", "version": 2, "airline", "model", "typeCode", "seatMap": {…}}`: `airline` and `typeCode` the map's, else its aircraft's; `model` its aircraft's, empty from Settings; `seatMap` as in [backups](#manifest-fields), without the registration or the user's seats. Version 1 is read as an [old map](#seat-maps). Reading one refuses a ZIP (a seat map package or a backup), more than 1 MiB, another format, a newer version or a map breaking the rules above; a map without an airline or type takes the file's. A picture is a PNG at 3 pixels per dp (fewer for a very large map, to stay within 16 million pixels), each deck 390 dp wide (wider for a wide cabin), drawn off the main thread. A file name over 255 bytes (UTF-8) is cut short before its extension. A file or picture that can't be made says why in the sheet, which stays open. Both go out through the exports folder and Android's share sheet, which offers Save to device ([exports](#json-export)). From its ⋮ menu, a map can be used for one of the user's other aircraft of its type (its own, else its aircraft's), its airline first (an aircraft's airline and type as a new map takes them, from its flights when its details have none); the one picked stops using its own map, which stays.
## Import merging and conflicts

`importNow` (CSV imports, backup Add) enriches a CSV file's flights; a backup's are stored flights and get `refreshDerived` instead (names as stored, as on Replace), so a logbook's own backup finds its flights unchanged. It sorts them into merged, unchanged, conflicting and added (`FlightMerge.planAdd`; Replace adds all), applies the [connection rule](#where-the-rule-is-applied), saves and reports.

**The conflict queue** (app-wide; in `filesDir/import-conflicts.json`, with the backup tracks awaiting its conflicts as files in `filesDir/import-conflict-tracks/`, named there by `file`; a queue holding their texts as `text`, as older ones do, is read too, each written to a file) survives restarts. It is written 1 s after its last change (settling many conflicts in a row writes it once). A track's file is deleted once its conflict is settled (attached or not) or its import undone; files no queued conflict names, left from an earlier run, are deleted at start. Imports add to it, settling removes; undoing an Add import in the same run removes its conflicts (and tracks waiting for them), redo restores them. A backup's conflicts are queued only once its tracks are read, each with its track, so none can be settled before its track is there; when the restore fails after storing the flights, they are queued with the tracks read so far. A write that fails (storage full, say) leaves the last file whole and the queue in memory, and is tried again a minute later, at most 3 times in a row; the queue's next change tries afresh. Deleting all flights, a Replace import or restore and loading the sample flights empty it. A conflict is settled against the existing flight as it is then; if that was deleted, Keep existing and Edit flight info leave it gone, Override and Keep both add the import (only these give a backup's track a flight).

### Matching

Two flights match with the same departure and arrival airports (`sameAirport`) and `flightDate`, and overlapping gate-to-gate spans (`ad < ba && bd < aa`; true if any of the four is missing). In file order, each imported flight takes the free matching existing flight with the closest `depUtc` (null as 0); imported flights never match each other. An imported flight that gives the matched flight's airline another of its names takes the stored name before they are compared, so the name stays (Override and Keep both too) and is no conflict (`FlightFields.sameAirline`, by the reference data once read): the airline codes agree (each the same or on one side only, one of them on both), and both names are names of the record those codes meant on the flight date (by IATA, else ICAO, the other code the same or missing on either side). An airline's names (`ReferenceData.airlineNames`) are those of the records with both its codes whose periods follow one another without a gap, back and forward from its own; only its own name when it lacks either code. A code passed on to another airline the same day looks like a rename. No match: added. A match with no conflicting field: merged silently (`fillGaps`: existing values win, gaps filled; the result prepared again as the imported flights were), or unchanged when it fills nothing (already there: not saved). Else: a conflict.

### Compared fields

`util/FlightFields.kt`. A field's parts are strings (`""` empty); it conflicts when a part is set on both sides and differs. Normalized: `code` without spaces, upper-cased; `name` trimmed, lower-cased; `terminal` is `code` minus "TERMINAL" and a T before a digit ("Terminal 4" = "T4" = "4"); UTC times to the minute.
- Scheduled departure: `depUtc`, else `"local {depLocalDate ?: flightDate} {h}:{m}"`, plus "estimated" if set; it carries `flightDate`, clock, local date, UTC and offset. Scheduled arrival alike.
- Actual departure, takeoff, landing, actual arrival: UTC, else `"local {millis}"`.
- Codes: flight number, registration, belt, seat, booking, airline IATA/ICAO, operating code and number, aircraft type, gates, runways, `divertedTo`. Names: airline, operating airline, aircraft, seat type, class, reason. Terminals.
- All payments as one field (an import's already refer to the user's methods and payees); "cancelled"; notes, data source (trimmed); duration, only when `minutesBetween` is null, by its minutes alone (`durationEstimated` goes with them when copied: the same minutes marked on one side only are no conflict, and the flight kept keeps its mark).
- Not compared: airports, distance, `id`, `confirmed`, `grouped`, `trackDistance`, derived names. Flags never conflict; a gap fill turns them on.

### The user's choices

Each conflict is settled singly:
- **Keep existing:** `fillGaps(existing, imported)`.
- **Override:** the import with the existing `id`, `confirmed`, `trackDistance` and `grouped`, gaps filled from the existing flight.
- **Keep both:** the import is added with its own id.
- **Edit flight info:** each differing field taken whole from one side (a one-sided field preselects the side with a value); no other gaps filled. Values a track proposes are reviewed alike.

On a backup Add, a track goes to its flight if added; for a merged or (settled) conflicting flight, to the entry kept, only if that has no track. Backup ids already in use get new UUIDs.

### `ImportCheck`

Counts imported, merged, unchanged, conflicting and added flights, tracks, icons, and touched flights (unchanged ones too) with a marker afterwards; a CSV import from Settings also lists up to 100 flights whose Duration column differs from their times by over 1 minute.

## Edit history (undo and redo)

`data/EditHistory.kt`.

### Steps

- `done` and `undone` hold steps with their time. A new step clears `undone`. Undo moves the newest `done` step to `undone`; redo the most recently undone back.
- Window: `WINDOW_MS = 30 * 60_000` from each edit. Expired `done` steps are dropped; an expired next redo drops all of `undone`.
- The state is republished when the next undo or redo step expires.

### What a step stores

`Change(label, before, after, landBefore, landAfter)`: snapshots of each touched flight (null when absent) and, where tracks are involved, its track (untouched, none, or kept with a copy of its original file in `cacheDir/edit-history-tracks/` and its preview); and of each touched [land travel](#land-travel) (null when absent). `record`, under one app-wide `Mutex`, snapshots all land travels and the listed tracks, runs the change while `FlightRepository` keeps each flight it writes as it was just before its first write (`journaled`), reads those flights and the listed tracks again and keeps only what changed; no change, no step. The flights are listed as a read of the whole logbook would list them: those there before by their flight date then, newest first, then those added, by theirs (`changedFlights`). Copies of track files the step doesn't keep are deleted at once. Undo writes `before` and `landBefore`, redo `after` and `landAfter`; a null snapshot deletes the flight and its track, or the land travel. The flights are deleted in one transaction, put back in one, then the tracks deleted and put back, each at once.

Recorded: adding, editing and deleting flights and land travels; attaching or removing a track; merging or splitting trips; a CSV Add import; settling conflicts and track reviews. Cleared by: deleting all flights, a Replace import, a backup restore (either mode; not an icon pack or seat map package), sample data. Each of these holds the history's lock throughout (`EditHistory.startingAfresh`): edits, undo and redo asked for meanwhile wait for it, and the history is cleared when it ends (also when it fails halfway), so no undo writes old flights back between the change and the clearing, and no step holds a copy of the logbook from halfway through.

### Persistence

`cacheDir/edit-history.json`: read at app start (deleted if unreadable or `version` ≠ 1; edits made before it loaded stay newest, and its `undone` steps are then dropped); written via a `.part` file 2 s after the last of close changes and on `MainActivity.onStop`: the steps are taken under the history's lock, then written a snapshot at a time outside it (edits don't wait for the write), one write at a time, never an older state after a newer one (deleting the history counts as the newest). A write that fails (storage full, say) deletes the file, so no older steps come back without the newer ones, keeps the history in memory and is tried again a minute later. Format `{"version":1,"done":[…],"undone":[…]}`; a step `{at, label, before, after, landBefore, landAfter}` (the last two only in a step that changed land travels; none read as none); a snapshot `{id, flight, track}`, `flight` as in the backup or null (one without `durationEstimated` read as unmarked), `track` `{kind: "untouched"|"none"|"kept", name, points, originalFile, preview}`, `originalFile` the name of its copy in `cacheDir/edit-history-tracks/` (none when that is gone); a track holding its file's text as `original`, as older files do, is read too, the text written to a copy; a land travel's `{id, travel}`, `travel` as in the backup or null. Copies no step keeps (steps gone from the window, or a history not read back) are deleted at start and before each write.

## CSV import and export

### Export

`util/Csv.kt` writes every flight, UTF-8, `\n`, no BOM, under this fixed 38-column header:

```
Flight Date,Flight Number,Airline,From,To,Aircraft,Seat,Class,Notes,Distance,Registration,
Scheduled Dep Time (UTC),Scheduled Arr Time (UTC),Seat Type,Flight Reason,
Actual Dep Time (UTC),Actual Arr Time (UTC),Takeoff Time (UTC),Landing Time (UTC),
Dep Terminal,Dep Gate,Dep Runway,Arr Terminal,Arr Gate,Arr Runway,Baggage Belt,
Booking Reference,Price,Price Currency,Payment Breakdown,Purchase Date,Cancelled,Diverted To,Operating Airline,Operating Flight Number,
Scheduled Times Estimated,Connection Flight,Data Source
```

- Dates `yyyy-MM-dd`; times `yyyy-MM-dd HH:mm` UTC, a waiting local time as `yyyy-MM-dd HH:mm local`.
- Airline: `Name (IATA/ICAO)` when the ICAO code has 3 characters, else the name, else IATA. From/To: IATA, else ICAO, else `?`. Aircraft: name, else type. Operating Airline: code, else name. Distance: whole km.
- Price, Price Currency: the [total](#totals), a plain decimal at the currency's usual decimals, no trailing zeros; both empty when it can't be worked out. Payment Breakdown: [format](#the-payment-breakdown). Purchase Date: the earliest payment date.
- Flags: `yes` or empty. Cells with `,`, `"`, CR or LF are quoted, quotes doubled.

### Import formats

RFC-4180-like (line breaks kept inside quotes); a quote opens a quoted part only at a field's start (after spaces at most), elsewhere it is text (`17" screen`); all-empty rows dropped; a leading UTF-8 BOM stripped. Row 0 is a header if any cell, trimmed and lower-cased, is an alias; columns are then found by name only (a later duplicate wins; a `(UTC)` column beats a plain one). Without a header, positions 0–9 are date, number, airline, from, to, aircraft, seat, class, notes, distance; nothing else is read.

Aliases, case-insensitive: every export header name, plus:
- date: date, departure date, flight date (utc), departure date (utc); flight number: number, flight, flight no, flight no.; from: origin, departure; to: destination, arrival; aircraft: aircraft type, type; registration: reg; seat: seat number; class: cabin class, flight class; reason: reason; notes: note; duration: duration, flight time, duration (min).
- scheduled departure: dep time, departure time, departure_time, time out, scheduled dep time, gate departure (scheduled); in UTC: dep time (utc), departure time (utc). The scheduled arrival has the counterparts (arr time, arrival time, arrival_time, time in, …).
- actual departure: actual dep time, actual departure, gate departure (actual); actual arrival likewise; takeoff: takeoff time, takeoff, take off (actual); landing: landing time, landing, landing (actual). A time cell may use a 12-hour clock (`8:55 PM`, `08:55 a.m.`).
- departure/arrival terminal, gate, runway; baggage claim; booking code, pnr; ticket price, fare, cost; currency; payments (for Payment Breakdown); purchased, booking date, booked on, date booked; canceled; operated by; times estimated, estimated; connecting flight, connection, grouped; data sources.
- arrival date, arr date, arrival_date, arrival date (utc): the date of undated arrival clocks.

### How each cell is parsed

Skipped: rows with fewer than 2 cells, an unparseable date or no airport code. Each row gets a new UUID.
- **Date:** leading `yyyy-MM-dd`, UTC, as `flightDate`.
- **Codes** (`extractCode(value, minLen, maxLen)`, upper-cased): the whole value if `minLen`–`maxLen` letters or digits; else the first code inside `(...)`, split on `/` or `·`; else the token before ` / ` or `·`; else the first of `A/B`. `minLen`: airports 3, airlines and aircraft 2; `maxLen`: airlines 3, others 4. An airport's ICAO code comes only from a trailing `(IATA/ICAO)`.
- **Airline:** `^(.*?)\s*\(([0-9A-Z]{0,2})/([A-Z]{3})\)$` gives name, IATA (may be empty) and ICAO; else a code of 2–3 characters (`Csv.airlineCodeOf`: `extractCode` with codes of at most 3, as the flight form reads one) and the name before it, or without one the whole cell as the name (`Azul`, `Jet2`); the Operating Airline likewise. `(/)` and `()` are empty. **Aircraft:** the code is the type, the text before it the name.
- **Duration:** `H:MM`, `H:MM:SS`, `2h 30m` or minutes; 0 (unknown) when negative, longer than a week (10,080 minutes) or not a number. A file's duration is given (`durationEstimated` false).
- **Distance:** a finite number of km, else 0 (`NaN`, `Infinity` and `1e999` too).
- **Price:** currency from a Currency column, else the first standalone 3-letter token (`RMB` → CNY), else `€` or `£`. Amount: the first number; with `.` and `,`, the later is decimal; a lone `,` is decimal unless exactly 3 digits follow; a lone `.` is decimal. An amount too large for a double is no price.
- **Payments:** a Payment Breakdown cell ([format](#the-payment-breakdown)) wins, Price then ignored; else a price is one `Ticket` payment in its currency, dated the purchase date. A file's methods and payees are numbered per file (`Csv.Imported`) and matched to the user's on import (`FlightRepository.adopt`: by type and name; made when the user has none).
- **Booleans:** `yes`, `y`, `true`, `1`, `x`, `cancelled`, `canceled`.
- **Times:** a date-time with a UTC offset (`Z`, `+02:00`, `+0200`, `+02`) is an exact instant; a malformed offset makes the cell unreadable. One ending in ` local` is a local time on its own date. Otherwise, and for bare `HH:mm[:ss]` clocks: UTC in a `(UTC)` column, else UTC or local as the user chose (default UTC when any header is a UTC alias). Bare clocks are placed by the [placement rules](#resolve).

A Replace import replaces every flight and deletes all tracks.

### JSON export

`Csv.toJson`: an array of flight objects; it **cannot be imported**. Keys: `id`, `flightDate`, `flightNumber`, `airlineIata`, `airlineName`, `departureIata`, `arrivalIata`, `aircraftType`, `seatNumber`, `cabinClass`, `seatType`, `flightReason`, `notes`, `distance`, `depTimeUtc`, `arrTimeUtc`, `depTimeLocal`, `arrTimeLocal`, `actualDepTimeUtc`, `actualArrTimeUtc`, `takeoffTimeUtc`, `landingTimeUtc`, terminals, gates, runways, `baggageBelt`, `bookingReference`, `divertedTo`, `operatingAirline`, `operatingFlightNumber`, `price` and `priceCurrency` (the [total](#totals), or null and empty), `paymentBreakdown`, `purchaseDate` (the earliest payment date), `cancelled`, `scheduledTimesEstimated`, `connectionFlight`. UTC times are ISO instants or null; `…Local` holds waiting scheduled times as `yyyy-MM-dd HH:mm`; RFC 8259 escaping. File names: `arctern-export-<date>.csv`/`.json`, `arctern-backup-<date>.zip`. A save that fails, or is stopped before it ends, removes the file it began (`DocumentsContract.deleteDocument`, else `ContentResolver.delete`; where neither is allowed the message says the unfinished file is still there) and says "Couldn't save the <what>: …"; running out of memory while writing is caught only there and in the shares below ("there wasn't enough memory. Close Arctern and try again"). Share as CSV, as JSON and Share full backup write their file into the exports folder off the main thread (every stored flight, read from the database), delete what they began if that fails and say "Couldn't write the <what>: …". While a save or share is being written, the Export buttons are disabled. The reasons given are plain, never the system's message: the phone's storage isn't available (no exports folder), the phone's storage may be full (shares) or the place chosen may be full or unavailable (saves) for a failure to write, the file can't be opened, or something went wrong. Every share sheet Arctern opens (`shareFile`) offers **Save to device**: from Android 14 a button of the sheet (`EXTRA_CHOOSER_CUSTOM_ACTIONS`), before that the first entry of its list (`EXTRA_INITIAL_INTENTS`). It opens `SaveCopyActivity` (not exported, no screen of its own), which takes a file of the exports folder by name only, asks where to keep it under that name and copies it there; its message names the file as saved (the picker lets the name be changed), and a failed copy removes the file it began and says so in plain words.

## Full backup (ZIP)

### Layout

`util/Backup.kt`: a deflated ZIP with `arctern.json` (manifest), `flights.csv` (for spreadsheets, never read back), `dashboard.json` (the [Dashboard's notes](#dashboard) on the backup's flights, as in `filesDir`; only when there are some; one that can't be read is left out), `passport-photo.jpg` (the [passport's](#flight-passport) photo, when there is one; read up to `MAX_PHOTO_BYTES`), `tracks/<n>-<name>`, `airline-icons/<KEY>.<png|json|svg>` and `aircraft-photos/<aircraftId>.jpg`. The manifest is compact JSON (no spaces or line breaks; an indented one, as earlier versions wrote, is read alike), written a part at a time (each flight, aircraft and seat map made into JSON as it is written) and read the same way (each top-level array's elements kept as text and made into objects one at a time as they are used), never as one text or one JSON object; `flights.csv` is written row by row (`Csv.serializeTo`, the same text as the CSV export). A write that fails stops with the ZIP unfinished (no central directory), so what was written never opens as a backup.

### Manifest fields

- `format`: `"arctern-backup"`, `"arctern-airline-icons"` (icon pack) or `"arctern-seat-maps"` ([seat map package](#seat-map-packages)); `version`: 1; `app`: version name; `exported`: ISO UTC.
- `flights`: every `Flight` property by Kotlin name, times as epoch millis, nulls omitted, missing ones defaulted; `id` and `flightDate` required. A flight without `durationEstimated` (before 0.1.8) has its duration [judged by value](#duration) when the backup is opened to be restored. `payments`: `[{amount, currency, method, adjustment, payee, item, date}]` (ids as in this backup; omitted when none). A flight with `price` (and `priceCurrency`) gets it as one `Ticket` payment; its `purchaseDate` dates its undated payments.
- `paymentMethods` `[{id, name, type, defaultAdjustment, unit, pointValue, pointCurrency}]` (the last three for `Points`); a `points` list `[{id, name, unit, value, valueCurrency}]`, referenced by methods' `points`, is read into those methods. `payees` `[{id, name, type}]`, the user's only; type `Airline` is read as `[Ticket airline]`. `aircraft` `[{id, registration, model, typeCode, serialNumber, built, modeS, airline, airlineCode, operator, operatorCode, country, seats, photoCredit, photoFile, seatMapId}]` (`photoFile`: its photo's entry, if any; `seatMapId` only with a map).
- `seatMaps` (seat map files are read the same way): `[{id, airline, name, typeCode, wingShape: {sweep, trailing}, decks: [{deck: "main" | "upper", width, length, wing: [first, last], nose: {to, width}, tail: {from, width}, rows: [{row, cabin, y, size: [w, h], angle, facesBack, seats: "A3 B6 C9"}], facilities: [{kind, boxes: [[x, y, w, h], …]}], doors: [{side: "left" | "right", y, length}]}], marks: [{seat, marks: [key, …]}]}]` (mark keys as in `seat_marks`, in the order `noWindow`, `noRecline`, `blocked`, `extraLegroom`). Omitted unless set: `airline`, `name` (each ≤ 60 characters), `typeCode` (≤ 8), `wingShape` (degrees), a deck's `wing` (its cells), `nose`, `tail` (one that can't be read is left out), `angle` (≠ 0), `facesBack` (true); unless non-empty: `facilities`, `doors`, `marks`. A `rows` entry holds the seats of one row number alike in all but where they start across (`seats`: each one's letter and first cell across). A map that breaks the [rules](#seat-map-tables) or has no seat is skipped; what can't be used (unknown kinds and marks, boxes that aren't four numbers, seats over others) is left out.
  - Without `decks`: an [old map](#seat-maps), put on the grid: `{wing: [first, last], upperWing, wingShape, tail and upperTail: {from: row | "back", line, width}, legroom: [{row, extra}], sections: [{cabin, rows: [first, last], seats: "ABC DEF", deck: "upper", halfBack: [block, …], angle, pairs}], places: [{deck, before: "front" | row | "back", lines: [{doors: "left" | "right" | "both"}]}], marks, facilities: [{kind, spots: ["14E" | {deck, before, line, across: [from, to]}]}]}`.
  - Old, without `facilities`: its lines' `items: [{kind, across: [from, to]}]` (those without `across` left out) and the kinds' keys among its seats' `marks` become facilities as in [5 → 6](#migrations).
  - Old, with `features: [{before, kind: "exit" | "galley" | "lavatory"}]` instead of `places` (all on the main deck): a one-line place per `before`, with lavatories over the outer blocks of the row's section and a galley over the blocks between, or across when there are none (two blocks: a lavatory over the first, a galley over the second; one: the lavatory's line, then the galley's), and exit doors in both walls of the first line (exits alone: an empty line).
- `landTravels` (since 0.1.8; only when there are some): `[{id, travelDate, departureIata, departureIcao, departureUtc, arrivalIata, arrivalIcao, arrivalUtc}]`, the [`land_travels`](#land_travels-table) columns; `id`, `departureUtc` and `arrivalUtc` required, codes missing or null read as empty, a missing `travelDate` as the departure's UTC date. A backup without it has none. Not in `flights.csv`.
- `tracks`: `[{flightId, name, file}]` for flights in the backup: the original file, or a regenerated GPX 1.1 without altitudes or times. Entry names: the base name, `:*?"<>|` and control characters as `_`, at most 100 characters, else `track.gpx`.
- `airlineIcons`: `[{airline, file}]`.
- `settings`: groups `appearance`, `units`, `card`, `online` with the [preference keys](#settings-and-stored-state) (`online` without `chosen`; `flighteraKey` only when set), `passport` (`{personal, surname, givenNames, shown: [key, …]}`), and `map` with `view` and `markerColor` (`#RRGGBB`). Missing or unknown values and a blank key keep the current setting; `style` and `lineColor` are ignored.

### Opening and validation

A file starting `PK\x03\x04` is a ZIP. Decompressed size caps: `MAX_ENTRY_BYTES = 256 MiB` (manifest), `Tracks.MAX_FILE_BYTES = 32 MiB` (each track, as large as an attached file can be), `MAX_ICON_BYTES = 1 MiB` (each icon), `MAX_PHOTO_BYTES = 16 MiB` (each aircraft photo; a larger one is skipped). Rejected: unreadable ZIP; no manifest or unknown format; manifest not JSON; `version` > 1 (newer app) or < 1; icon pack without icons; seat map package without any seat map file it lists; oversized manifest. Skipped: tracks of flights not in the backup, oversized or damaged tracks and icons, missing files.

### Restore

Icons come first; then, for a backup, the rest comes in under the [edit history's](#edit-history-undo-and-redo) lock, which is cleared after it.

**Replace all** (also the welcome screen's restore): the backup's icons, if any, replace all the user's. One transaction stores the flights with their ids ([connection rule](#where-the-rule-is-applied)), the land travels (none from a backup without them) and the backup's payment methods, payees, aircraft and seat maps, replacing the user's, ids kept (a map without a type takes that of the first aircraft using it with one); then the aircraft photos; only then are aircraft with nothing but a registration deleted. A backup without `paymentMethods` or `aircraft` keys has none of these: the user's are kept, its prices matched to them as on Add (its flights and land travels still in one transaction). All existing tracks and photos are deleted; `resolvePendingTimes` runs, then, without `connectionsKnown`, the connection rule over all flights; the Dashboard's notes become the backup's; settings are applied (with a `passport` group, the passport's photo becomes the backup's, or none: one over 2048 px on its longer side scaled down to that, written off the main thread whole or not at all, so one that can't be written leaves the photo as it was); each track with at least 2 points is saved and re-measured (the flights' new distances saved together after the tracks, also when one fails).

**Add:** icons only for airlines without one; flights through [`importNow`](#import-merging-and-conflicts), their payments first matched to the user's methods and payees (`FlightRepository.adopt`). A flight's Dashboard note follows it: onto the flight it matched only when that has none, none for a flight in conflict. Conflicts are queued after the tracks are read, together with theirs. Each aircraft fills in what the user's with its registration lacks (one is made if there is none), its photo and seat map only where the user's has none (a map shared in the backup stays shared). A backup map is added unless the user has it or one added before it from the backup is the same (equal but for its id); its aircraft then use that one. One whose airline already has a map of its name (`SeatMaps.withName`; not an unnamed one) is that airline's map that is the same but for its name (`FlightRepository.sameButName`, by `SeatMaps.sameMap`), so adding a backup again adds nothing new, else it is added under the first free name (`SeatMaps.freeName`). Aircraft, maps and the flights' links to them are stored in one transaction; the photos after it, and only then are aircraft with nothing but a registration deleted. Land travels not here already are added (`LandTravels.toAdd`): one is here when its airports (IATA, else ICAO, trimmed, case aside) and both times are those of one of the user's, or of one added before it from the backup; one whose id is in use gets a new one. Settings are not applied.

### Icon packs

Same ZIP and manifest, `format: "arctern-airline-icons"`; only icons are read; keys may share a file. Add fills airlines without icons; Replace swaps all the user's icons, nothing else. Damaged, oversized or invalid-key icons, and any that can't be written (storage full, say), are skipped.

### Seat map packages

Same ZIP and manifest, `format: "arctern-seat-maps"`; `seatMaps: [{file}]` names its entries (each once; missing ones left out), each a [seat map file](#seat-maps), read as one shared from the app. Nothing else is read; flights, icons, settings and the edit history stay. Modes: Add, Replace matching.

Each map, in the package's order, named as in its file (unnamed: as a new map would be), is added unless one of the user's maps has its airline and name (ignoring case and surrounding spaces, `SeatMaps.withName`). Then (`SeatMaps.planPack`): if the two are the same but for their names' case, the user's stays as it is; else Replace matching replaces it with the package's, keeping its id, airline, name, and its type when the package's has none (the aircraft using it keep their seats per cabin); else it is kept. Left out and counted: an unreadable or non-seat-map file, a map without a seat, a second map of a name the package already added or matched. Maps are read, compared and saved one at a time, all in one transaction.

## Airline icons

### Bundled icons

`assets/airline-icons.json` (`util/AirlineIcons.kt`), built by `build_icons.py` from public-domain Wikimedia Commons SVGs: `{"version":1,"icons":[{icao, iata, name, w, h, paths:[{d, fill?, stroke?, strokeWidth?, evenOdd?}], lettering?, dark?, from?, to?}]}`. `dark` (plain, disc, ink) overrides the dark-theme look; `from`/`to` (inclusive/exclusive) date icons of codes that changed hands. Lookup by ICAO code, else IATA; an icon dated for the flight beats an undated one; the user's icon beats both.

### User icons

`filesDir/airline-icons/<KEY>.<png|json|svg>`, one file per `KEY`: the ICAO code, else IATA, upper-cased, 2–4 of A–Z/0–9. A picked SVG (≤ 2 MiB) is kept as is; other images (≤ 20 MiB) become PNG, never enlarged: a center square ≤ 192 px when the aspect ratio is < 1.25, else up to 4:1 wide and 192 px tall. Vector `.json` icons come only from packs.

### Drawing

A one-color icon with contrast below 1.5 against the card surface is drawn in the text color. In the dark theme, an icon with such a color (a user icon: in ≥ 20 % of its pixels) goes on a disc of the text color; a bundled icon's `dark` overrides this. The passport draws logos straight on its pages by the same rule, judged against the page's own color as a card's surface (the design's `page` token, its `text` token as the text color), so a dark page is dark whatever the app's theme. Cards use short names from `airline-short-names.json`. A bundled icon's vector is made once per icon and ink color (the last 256 kept); a user's SVG is drawn once per pixel size into a picture (8 MB of them kept), tinted when drawn in the text color; a user's picture read at start is kept as a hardware bitmap from Android 9 on (before, those take a file descriptor each), its tones read first.

## Tracks (GPX/KML)

### Parsing

`util/Tracks.kt`: a file with `<!DOCTYPE` or `<!ENTITY` (any case) gives no points, unparsed (Android's parser can't be told to refuse a DOCTYPE, so its entities would be expanded); else a SAX parser, external entities disabled; any error, running out of memory too, gives no points. The first source found is used: GPX `trkpt`; GPX `rtept`; KML `gx:Track` (`gx:coord` paired with `<when>` by index); KML `LineString`/`LinearRing` coordinates; KML Point placemarks with `<when>`. Points with invalid coordinates and consecutive duplicates are dropped; a time without zone is ignored.

### Analysis

`util/TrackAnalysis.kt`, on timed points (at least 3):
- A segment is fast at ≥ `FLYING_MPS` (60 m/s). Takeoff: the start of the first fast segment followed by a fast one (or last), unless at the first point. Landing: the end of the last fast segment preceded by a fast one, unless at the last point.
- A stop is a run within `STANDING_RADIUS_M` (30 m) of its first point for ≥ `MIN_STAND_MS` (60 s). Without map data, gate-out is the last time at the first stop (not after takeoff); gate-in mirrored (not before landing).
- With OpenStreetMap data, a stop is TAXIING within 35 m of a taxiway or taxilane center line or 60 m of a holding position or runway center line; GATE within 60 m of a `parking_position`, inside an apron or within 150 m of a `gate` (first match wins). Gate-out: the end of the last GATE stop before takeoff; gate-in: the start of the first after landing. Failing that, a track starting at a GATE leaves it when last beyond 30 m of its start before takeoff; one ending at a GATE arrives when its final run within `ARRIVED_RADIUS_M` (15 m) begins.
- Runway: the nearest runway way (≥ 2 nodes, a `ref`) within 1.5 km whose center line is within 20° of the bearing or its reciprocal; the end whose number × 10° is closest to the bearing. Gate: the nearest `gate` ref within 150 m, else "Stand <ref>" of a `parking_position` within 75 m.

### Attaching a track

1. Files over 32 MiB are refused; fewer than 2 points save nothing. `trackDistance` is set.
2. Times are used only if the track fits the flight: takeoff (or the first stop's end), if any, within 18 h of `depUtc`, else of 12:00 on the flight date.
3. With `osm` on, each end within 15 km of its (date-aware) airport is looked up: the last 6 stops before takeoff and the first point, or the first 6 after landing and the last point, sending only those within 6 km of the airport.
4. Empty time, runway and gate fields are filled; set ones that differ (times by over 3 minutes, text ignoring case) are proposed for review; a time waiting for its zone is left alone.
5. Track and flight are saved as one edit-history step.

### Distance in the air and the one-time re-measure

`Tracks.airLengthKm` sums `geodesicKm` over the timed points from takeoff to landing (open-ended when one is missing), or over the whole track when it has fewer than 3 timed points or the result is 0.

`measureTracksInTheAir` re-measures once (flag `tracksInTheAir`, set after the loop) the tracks attached before 0.1.2 that kept their original file, re-enriching flights whose length changed (each read just before it is written, between edits). Restored tracks are always re-measured.

## Online services

All network use is optional, by `util/Online.kt`'s switches `tiles`, `osm`, `rates`, `photos`, `adsbdb`, `flightera`, off by default. The welcome screen sets all (chosen ones on, the rest off) but doesn't offer `flightera`, which needs the user's key. `adsbdb` and `flightera` both look aircraft up: turning one on turns the other off. `photos`, `adsbdb` and `flightera` send the User-Agent `Arctern (+https://github.com/u8cat/arctern)` and are asked only when the user opens or asks for something; after a 429, once more after `Retry-After` (1–5 s).

| Service | When and what | Hosts |
|---|---|---|
| `tiles` | Map detail from zoom 5 ([Maps and globe](#maps-and-globe)); when off, MapLibre is told it has no network (`MapLibre.setConnected(false)`) and requests nothing. Requests reveal the area viewed; MapLibre's User-Agent. | `tiles.openfreemap.org` |
| `osm` | [Attaching a track](#attaching-a-track): POST `data=` `[out:json][timeout:25];(way["aeroway"="runway"](around:3000,LAT,LON); node["aeroway"~"^(gate\|parking_position\|holding_position)$"](around:250,…); way["aeroway"~"^(parking_position\|taxiway\|taxilane\|apron\|runway)$"](around:250,…);…);out geom;` for each point; only coordinates are sent (6 decimals). User-Agent `Arctern (Android flight logbook)`; timeouts 15 s connect, 30 s read. Only the resulting fields are kept. | `overpass-api.de/api/interpreter`, then `maps.vk.com/osm/tools/overpass/api/interpreter`, each tried twice 3 s apart; 429, 502–504 or a network error retries, other errors move on; a cancelled attach stops the waits and tries |
| `photos` | An aircraft page without the user's photo: GET `/pub/photos/reg/<registration>`, then the first photo's larger thumbnail from the address given ([Aircraft page](#aircraft-page)). | `api.planespotters.net`, images from the host its answer names |
| `adsbdb` | Aircraft lookup: GET `/v0/aircraft/<registration>`. | `api.adsbdb.com` |
| `flightera` | The user's key as `X-Api-Key`. Aircraft lookup: GET `/dapi/v1/aircraft/info?reg=`; flight update: GET `/dapi/v1/flight/info?flnr=&date=` ([Flightera updates](#flightera-updates)). Each answer costs the user a credit. | `www.flightera.net` |
| `rates` | Stats with a currency set and stale rates: GET `/v2/rates.csv?from=1999-01-01&group=month&base=USD&quotes=<48 codes>`, the same for everyone; User-Agent as for `osm`; timeouts 15 s and 60 s. Saved only if it parses; used when it reaches a later month than the bundled rates. | `api.frankfurter.dev` |

Outside the switches: a **Replace all** restore applies the backup's `online` settings without asking (on the welcome screen too); Android's Auto Backup (`allowBackup="true"`, no rules) may copy app data except `cacheDir` and `noBackupFilesDir`, per device settings; links and Share act only when tapped. There is no HTTP client besides MapLibre's.

### Flightera updates

An update asks for the flight number (spaces removed) on its `flightDate` (Flightera files flights under the local departure date) and takes the leg between the flight's airports (`Flightera.pick`): of several, the one leaving (gate out, else takeoff) nearest the flight's planned departure, else Flightera's first. A flight with a stop under one number logged as one (A → C, flown A → B → C) takes the legs from its departure airport to its arrival airport, each leaving where the last arrived and not before it got there, as one: the first leg's departure (terminal, gate, times), the last leg's arrival (terminal, gate, belt, times), the aircraft only when every leg naming one names the same, and any leg's cancellation or diversion. Without such legs, nothing changes.
- Takeoff and landing: Flightera's measured times, else its actual times not marked as estimates (runway times; no actual arrival for a diverted or returned flight). Gate times of quality `rough` are left out, the one left out (or both) named in a note.
- A terminal `Name(T2)` is `T2`; a gate that is really a terminal (`T2`, `Terminal …`, or the terminal itself) is dropped.
- A time waiting for its zone and a known aircraft type are left alone.
- An answer under another airline's number than the user's means a codeshare: Flightera's number and airline become the operating ones (`Flightera.codeshare`). A number's airline is its code, with the other code (IATA or ICAO) the flight, or the answer, gives the airline when one of them is that code: `DLH400` and `LH400` are one airline's. Another number of the same airline is no codeshare.
- Cancellation and diversion are only reported, never set.

Then, as for a [track](#attaching-a-track), empty values are filled in and saved as one edit-history step, `Flightera` added to the data source, and named one by one (a gate on its own, not its airport's terminal, gate and runway; `Flightera.filled`); values that differ (times by over 3 minutes, text by the [import rules](#import-merging-and-conflicts)) are proposed for review. Errors are named: no key; key refused (401, 403); credits used up (402); busy (429); date outside the plan (400 `date_out_of_range`; a free key covers 7 days back); no such flight (404 or an empty answer).

## Maps and globe

**Engine.** MapLibre Native (`ui/map/`), one `MapView` per map, following the screen's lifecycle; the details map draws into a texture, ignoring touches. The Map tab's map draws into a see-through texture over `SpaceBackdrop`: the real stars to magnitude 6.5 (`map/stars.bin`), placed for the current Greenwich mean sidereal time straight on beyond the globe as MapLibre's camera sees it (looking along −c from above the place it faces, north up turned by the bearing, a 36.87° high lens); zooming leaves them still. Size `1.85 − 0.22·mag` dp (0.5–2.4), opacity `1 − (mag + 1.5)/9.5` (≥ 0.18). Style: `MapStyle.build(palette, globe)`, light or dark by the app theme (switching keeps the view); the globe adds `"projection":{"type":"globe"}`. Sources: `world` (`pmtiles://asset://map/world.pmtiles`: Protomaps' basemap, schema 4, zoom 0–4, overzoomed beyond), `openfreemap` (`https://tiles.openfreemap.org/planet`, OpenMapTiles schema; layers from zoom 5, so nothing is fetched below), GeoJSON `routes`, `airports`, `path`, `track`. Glyphs: `asset://map/fonts/{fontstack}/{range}.pbf`. MapLibre needs OpenGL ES 3.0: on a phone whose `ConfigurationInfo.reqGlEsVersion` is below `0x30000` (`MapEngine.supported`), no map is made, and the Map tab and a flight's map say so instead.

**Layers.** World-map water fades out over zoom 6–8 (coastline too coarse); its borders end at 6, where OpenFreeMap's take over. Routes are sorted by band, most flown on top; airport codes by flights. A route's color is the style's, by its feature's `band` (a `match`, one per palette), so switching light and dark restyles the routes without making them anew. A label is `name:en`, else `name:latin`, else `name`; where the name shown has Protomaps' pre-shaped Devanagari form (`pgf:` + the field), that, in `NotoSansDevanagari-Regular-v1`. Local names use Regular, which holds every bundled script; Chinese, Japanese and Korean the phone's font (`localIdeographFontFamily`).

**Map tab** (`ui/screens/MapScreen.kt`). Globe or flat map (`view`). The first map since the app started (`MapLibre.hasInstance()` false) is made once the tab is resumed (when Navigation's fade-in ends), with the spinner meanwhile, as starting MapLibre holds up the main thread; later ones with the screen. One line per airport pair of the non-cancelled flights: its great circle in pieces of at most 1°, cut at ±180°. The routes, their airports and the routes' GeoJSON are worked out off the main thread (`ArcternViewModel.mapLayers`, `MapData.layers`), again only when the flights, the reference data or the set of flights still to come change; after a change, the map shows the last ones until the new are ready. While a flight's details cover the tab, its map is paused. Dot radius `2.5 + min(√flights, 4)·0.6` dp (×0.75 over 50 airports, ×0.55 over 150), ×1.5 by zoom 8. Each dot keeps its room in label placement, which ignores circles: the topmost layer (`airport-dot-room`, on a flight's map too) puts a see-through 8 dp image over each dot, sized to the dot and its 1 dp ring (MapLibre sizes it one zoom level above the tile's, so never smaller than the dot drawn), always placed and kept clear by the labels placed after it: codes, then place names. Codes go busiest first, each on the first side of its dot where its box (2 dp padding) clears every dot's room and the codes placed before it: right, left, above-right, below-right, above-left, below-left, above, below (`text-variable-anchor`); with none, the code isn't shown (on a flight's map, where its one side has no room). On every side, the code starts at the dot's radius at that zoom + 5 dp from the dot's middle, clear of the ring and the code's halo at every size: `text-offset` in ems of the 11 dp code, by zoom and the feature's `r` like the radius (pairs for `r` 0 and 10, interpolated), less the padding, which MapLibre puts between a side it chooses and the code, and up and down plus the 7/24 em it takes off there. First view, once sized: the globe turned to the airports' middle on the sphere (latitude within ±35°, zoom from `MapCamera.globe` held to 1–4); the flat map around all airports (`MapCamera.flat`), the short way across the date line. Taps reach 22 dp around an airport, 11 dp around a route.

**Flight details** (`RouteMapCard`). View per flight shown (`MapCamera.flight`, 28 dp margin, 44 dp at the sides for the codes, zoom ≤ 9): the circle and the track if they fit at zoom ≥ 0, else without the fewest of the circle's points nearest a pole needed, so both airports and the track always show. Flat map: 512 dp wide at zoom 0, doubling per zoom, Web Mercator (latitudes within ±85.05°). An airport's code is as far from its dot as on the Map tab (its radial offset), on the right, but on the left where the great circle leaves the dot to the right, nearer level than upright (`codeSides`), so the line doesn't run through it.

**Route colors** (`util/RouteColors.kt`, Flightradar24's), by the pair's flights that have left ([`departedBy`](#derived-values)), either way: 1 `#F89800`, 2 `#E90000`, 3–4 `#C6005D`, 5–6 `#BF00B9`, 7–8 `#9000BA`, 9–10 `#000B97`, 11+ `#000000`; only upcoming flights: gray `#8E98A6`. Dark maps: lighter, the most flown brightest: `#FFA00D`, `#FF3B30`, `#F2357F`, `#E046DA`, `#B060FF`, `#5C6CFF`, `#9FB4FF`, upcoming white `#FFFFFF`. Width `1.2 + max(band, 1)·0.35` dp; opacity `0.9·√(60/routes)`, 0.35–0.9, alike for all lines.

**Offline.** Without `tiles`: the bundled world map and what MapLibre's ambient cache (default 50 MB) holds of viewed areas. The world map and fonts come from the arctern-data submodule ([Build](#build-tests-and-ci)). Once (flag `osmdroidRemoved`), `OldMapCache` deletes the earlier osmdroid map's leftovers (its tile folders, `<packageName>_preferences`).

## Known issues

- **A waiting time changed in the form is read in the form's one mode.** A flight holding both a UTC time whose airport offset is unknown and a local time waiting for its airport's zone has every time typed in UTC: unchanged times keep what they held, but a waiting local time the user changes is read as UTC.
- **The seat map editor's changes aren't kept when Android ends the app in the background.** The map being edited and its undo steps are held in memory only (`SeatMapDrafts`: a whole map can be too large for the state Android keeps of an app it ends), kept over a tab switch or another screen but not past the app's process, so when Android ends the app to free memory while the user is in another app, the editor opens again on the map as it was when editing began (a new map as it started), without the changes.
- **A flight with only a date sorts at the start of its date, though it counts as taken only when the date ends.** Trips were always chained in that order, so it stays (`departureOrDate`); two date-only flights can't be merged into a trip across a timed flight of the first one's date.
- **Durations kept before 0.1.8 are judged once by their values.** Nothing then said whether the app estimated a duration or it was given, so the one-time judging after the update (and of a backup from before 0.1.8) takes a duration for an estimate only at exactly an old estimate's value ([Duration](#duration)): a given one exactly equal to it is taken for one, once, and estimated again; one estimated from a distance older than the flight's stored one keeps its value, unmarked, as given.

## Build, tests and CI

**Toolchain.** Gradle 8.13, Android Gradle Plugin 8.11.1, KSP 2.2.21-2.0.5. From `android-app/`: `./gradlew build` (APKs, lint, tests), `assembleDebug`, `testDebugUnitTest`; lint errors fail `build`. Release builds are signed with the key in `keystore.properties` at the repository root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`; not in git) and fail without it; they leave out unused code and resources (R8, `proguard-rules.pro`) but keep all names (`-dontobfuscate`). Native code ships for `arm64-v8a`, `armeabi-v7a` and `x86_64` (not 32-bit x86), compressed in the one APK for every phone (`useLegacyPackaging`).

**Map data.** From the arctern-data repository (`github.com/u8cat/arctern-data`), a git submodule at `data/` at the commit this repository records, whose scripts fetch it from its sources as the task classes in `build.gradle.kts` say. The build checks each file and copies it into `build/generated/assets/` (again when it changes); without the submodule it fails, saying how to get it. Nothing is downloaded while building.
- `fetchWorldMap`: `world-map/world.pmtiles`, zoom 0–4 cut from the newest schema-4 Protomaps build (`build.protomaps.com/<date>.pmtiles`, HTTP range requests); zoom levels and schema are checked.
- `fetchMapFonts`: glyph ranges from `map-fonts/`, copies of `protomaps/basemaps-assets` at a fixed commit, each SHA-256-checked: Noto Sans Regular (Latin, Greek, Cyrillic, Hebrew, Arabic with its presentation forms, Devanagari, Thai, punctuation), Medium (Latin) and the pre-shaped Devanagari font.
- `fetchStars`: `stars/stars.bin` as `map/stars.bin`, made from HYG v4.4 (`hyg_v44.csv.gz`, Git LFS on Codeberg) at a fixed commit, SHA-256-checked: the stars to magnitude 6.5, as an Int32 count, then per star, brightest first, a direction (3 × Float32, equatorial, J2000) and magnitude (Int16, hundredths), little-endian; layout and magnitude limit are checked. CC BY-SA 4.0, like HYG.
- `fetchExchangeRates`: the bundled [rates](#spending), `exchange-rates/monthly.csv` as `rates/monthly.csv`, header and size checked. CC BY-SA 4.0, like the TRM in it.

**Licenses.** The AboutLibraries plugin lists the shipped libraries, direct and indirect (no BOMs), into `R.raw.aboutlibraries` on every build, offline; shown by owner (three or more under one license share a row), license texts from `assets/licenses` (`Legal.libraries`). Arctern's own license there (`licenses/Arctern.txt`) is the repository's `LICENSE`, copied in while building (`copyLicense`), never kept as a second copy. Strict mode fails the build on a license other than Apache 2.0, public domain (CC0-1.0, Unlicense) or MapLibre's BSD 2-Clause. Works it can't see (Flybook, `desugar_jdk_libs`) and the data are listed by hand. Public-domain data (OurAirports, Wikidata, BTS, Wikimedia Commons logos, the Federal Reserve Board's and U.S. Treasury's exchange rates) needs no notice and gets none in the app.

**Tests.** JVM unit tests in `android-app/app/src/test/` cover the logic without UI. Test data is made up: no real flights of the app's users in tests or code.

**CI.** `.github/workflows/build.yml`, on pushes to `main`, pull requests and by hand: Temurin JDK 21, `./gradlew assembleDebug lintDebug testDebugUnitTest`, upload of the debug APK and reports. No signing key, so no release APK.
