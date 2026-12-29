# Arctern technical reference

How Arctern works inside: what it stores and where, how every statistic is worked out, what each data check looks for, the file formats it reads and writes, and what it sends over the network. It is written for whoever maintains the app; the README covers what the app does for its users.

It describes version 0.1.6 (version code 106, database version 5). Source paths are relative to `android-app/app/src/main/java/pl/u8cat/arctern/` unless they start with `android-app/` or a top-level folder.

> **Keeping it current.** When a change alters anything described here (the database, a statistic's rule, a data check, a file format, what is sent online, a threshold), update the matching section in the same commit. This document is the specification: where the code disagrees with it, the code has a bug.

## Overview

**Stack.** Kotlin 2.2.21, Jetpack Compose with Material 3 (BOM 2024.12.01), Room 2.8.5 (KSP), kotlinx.coroutines, org.json, MapLibre Native 2026.11.2-globe (OpenGL ES; maps and globe), AndroidSVG 1.4, core library desugaring. No dependency injection, analytics or networking library: the app's own requests use `HttpURLConnection` (MapLibre brings OkHttp for its tiles).

**Targets.** `minSdk` 26, `compileSdk`/`targetSdk` 36, JVM 17. Application id `pl.u8cat.arctern`; debug builds add `.debug` ("Arctern Debug"), so they install beside a release. APKs are named `arctern-<versionName>-<variant>.apk`.

**Structure.** The welcome screen shows until the online-services choice is made (`Online.chosen`). My Flights gets its year handle with 20 trips or more over two years or more. Each tab has its own `ArcternViewModel`, so shared state lives in process-wide singletons (`FlightRepository`, `EditHistory`, the settings, `AirlineIcons`, the import conflict queue). Every change to a flight goes through the view model: the flight is [enriched](#enrichment) and, for user edits, recorded in the [edit history](#edit-history-undo-and-redo).

## Data model

### Database

- `arctern.db` (`data/AppDatabase.kt`), version 5, no destructive fallback, foreign keys on (Room turns them on when the database opens). Flights are written by id with an upsert or an update (`FlightDao.save`), never `INSERT OR REPLACE`: SQLite replaces by deleting, which would delete a flight's payments with it.
- `data/FlightRepository.kt` reads each flight with its payments in one query (`FlightWithPrices`, a Room `@Relation`) and saves them together in one transaction, linking the flight to the aircraft of its registration ([`aircraft`](#aircraft-table)). It keeps `tracks` (no foreign key) and the track files consistent with `flights`: deleting a flight removes its track and files; `clear()` and `replaceAll()` wipe all of them, drop a pending connection pass ([Migrations](#migrations)) and empty the [conflict queue](#import-merging-and-conflicts).
- Encodings: a **date** is epoch millis of 00:00 UTC on that calendar date; an **instant** is epoch millis, UTC; a **wall value** is a local date-time without zone, stored as if UTC; a **clock** is hour and minute in two `Int` columns (`-1` = none); an **offset** is minutes east of UTC.

### `flights` table

`data/Flight.kt`, 64 columns, and `payments` ([`prices`](#prices-table)), which is no column. Strings default to `""` (never null), booleans to `false`, nullable types to null. Room builds flights with a secondary constructor that takes every column; the primary one, which `copy` and equality use, also takes the payments.

| Columns (type) | Meaning |
|---|---|
| `id` (String) | Primary key; imported and restored ids are kept. |
| `flightDate` (Long) | Local date of the scheduled departure, as trackers give it; a fixed [anchor](#flight-times). |
| `flightNumber`; `airlineIata`, `airlineIcao`, `airlineName` | Marketing flight number ("XQ123"); ticketing airline. |
| `operatingAirlineCode`, `operatingAirlineName`, `operatingFlightNumber` | Codeshare: the carrier that flew it (IATA or ICAO code), and its flight number (upper-cased, no spaces, from the form). |
| `departureIata/Icao`, `arrivalIata/Icao` | Airport codes; the form stores a typed code in `…Iata`. Lookups use `iata.ifEmpty { icao }`. |
| `departure…`, `arrival…` `Name`, `City`, `Country` | The airport as on the flight date; the country is the name used in `airports.json`. |
| `divertedTo` | Code of the airport actually landed at (trimmed, upper-cased). |
| `aircraftType`, `aircraftName`, `registration` | Type code, type name, tail number. |
| `seatNumber`, `cabinClass`, `seatType`, `flightReason` | Class: Economy, Premium Economy, Business, First, Private or other text. Seat type: Window, Middle, Aisle. Reason: Leisure, Business, Crew, Other. |
| `depHour`, `depMinute`, `arrHour`, `arrMinute` (Int, −1) | Scheduled clocks, kept only while waiting for the airport's time zone. |
| `depLocalDate`, `arrLocalDate` (Long?) | Date of a waiting clock; `depLocalDate` only when not the flight date; null `arrLocalDate` = the first such time after the departure. |
| `depUtc`, `arrUtc`, `actualDepUtc`, `actualArrUtc`, `takeoffUtc`, `landingUtc` (Long?) | Scheduled, actual gate and runway instants. |
| `actualDepLocal`, `takeoffLocal`, `actualArrLocal`, `landingLocal` (Long?) | Wall values kept while that side's zone is unknown. |
| `depUtcOffset`, `arrUtcOffset` (Int?) | The airport's offset at that side's anchor time; null = zone unknown. Times are shown at the offset of their own instant where the zone is known (see below); these are used where it isn't, and for time zones crossed. |
| `scheduledEstimated` | The scheduled times are estimates. |
| `depTerminal`, `depGate`, `depRunway`, `arrTerminal`, `arrGate`, `arrRunway`, `baggageBelt` | Free text. |
| `bookingReference` | Booking. (When it was bought is its payments' earliest date, [`Payments.boughtOn`](#totals); a `purchaseDate` column until 0.1.4.) |
| `aircraftId` (Long?) | The [aircraft](#aircraft-table) of `registration`, set when the flight is saved; foreign key, set to null when the aircraft goes. |
| `grouped` | Continues the trip of the flight before it ([Trips](#trips-and-connections)). |
| `durationMinutes` (Int, 0) | Gate to gate; 0 = unknown ([Duration](#duration)). |
| `distance` (Double, 0.0); `trackDistance` (Double?) | km: `trackDistance` (the attached track's length in the air, to the metre), else the airport geodesic, else the stored or imported value. |
| `cancelled`; `confirmed` | Not flown (out of statistics and the map, still checked); the user confirmed the data, silencing ⚠️ warnings. |
| `notes`, `dataSource` | The user's notes; where the data came from. |

### `prices` table

How a flight's price was paid (`data/Payments.kt`), one row per transaction: `flightId` (foreign key, cascade delete) and `seq` (1, 2, … in the order given) are the key; `amount` (REAL; negative = money back, such as a refund), `currency` (ISO 4217; empty for points), `method` (foreign key to `payment_methods`, null = not known), `adjustment` (REAL, the method's fee + or cashback − as a fraction, at least −1, cashback of 100 %: the payment costs `amount × (1 + adjustment)`), `payee` (foreign key to `payees`), `item` (`Ticket`, `Taxes & fees`, `Seat`, `Baggage`, `Upgrade`, `Change fee`, `Other`), `date` (null = not known). In memory they are `Flight.payments` (`Payment`). A trip's payments sit on its first flight. Saving a flight replaces its rows; ids of methods or payees that no longer exist become null.

### `payment_methods` and `payees` tables

- `payment_methods`: `id`, `name` (the user's own label), `type` (`Debit card`, `Credit card`, `Bank account`, `Mobile wallet`, `Cash`, `Points`, `Voucher`), `defaultAdjustment` (a new payment with it starts with it; payments keep their own after it changes; at least −1). A `Points` method is a points or miles program, which its name names ("Flying Blue"): `unit` (how its amounts read: "miles"; empty read as "points"), `pointValue` (REAL, what one point is worth; null = not valued) and `pointCurrency`; other methods leave them empty.
- `payees`: `id`, `name`, `type` (`OTA`, `Travel agent`: airlines are only the built-in payees). Ids 1 and 2 are built in, made with the table and kept by every clear or restore: `[Ticket airline]` and `[Operating airline]` (types `Ticket airline`, `Operating airline`), shown as each flight's airline name, the operating one falling back to the ticketing one.

Names are compared trimmed and case-insensitively, methods and payees together with their type. Settings won't delete one in use; it can be merged into another, which takes over its uses: a method only into one of the same kind (points into points, money into money), as an amount's meaning hangs on it. Merges and deletions are not steps of the [edit history](#edit-history-undo-and-redo).

### `aircraft` table

`data/Aircraft.kt`: `id`, `registration` (trimmed, upper-cased; indexed, not unique), `model` ("Airbus A320-214"), `typeCode` (ICAO), `serialNumber` (text: "1234"), `built` (a partial date: `2007`, `2007-11` or `2007-11-15`), `modeS` (hex), `airline`, `airlineCode`, `operator`, `operatorCode`, `country`, `photo` (a file name, below), `photoCredit`, `seats` (by cabin, `F8 C78 W52 Y371`: first, business, premium economy and economy in that order, each its letter and count, none without seats; read from text with any separators, J counting as C; another letter or a cabin twice can't be read) and `seatMapId` (its [seat map](#seat-map-tables), which other aircraft may share; indexed, set to null when the map is deleted): as the user looked them up, not as on each flight's date. Saving a flight links it to the first aircraft with its registration, made with the registration alone when there is none; each flight keeps the registration it flew under. An aircraft that no flight links to and that holds nothing but its registration (no seat map either) is deleted after each save, delete or clear.

### Seat map tables

`data/SeatMap.kt`: `seat_maps` (`id`; `airline` and `name`, what the user calls it: shown together as its label, `Emirates Airline A388A`, empty for maps from before names; `typeCode`, the aircraft type it is of, an ICAO code, upper-cased, empty when not known; `wingSweep` and `wingTrailing`, how far back the wing's leading and trailing edges sweep, in degrees (0 square to the fuselage, less forward; −10 to 60 and −30 to 45), null for its type's, both or neither) and its parts, each with `mapId` (a foreign key, deleted with the map). A map is drawn on a grid of cells, each 1 cm of the real cabin across and front to back (`SeatMap.CELL`, 0.32 dp at 32 dp a metre); positions count cells from a deck's front left corner, `x` across and `y` front to back. `seat_decks` (key `mapId` + `deck`, 0 the main deck, 1 the upper; `width` and `length`, its cells between its walls across and front to back, 40 to 1200 and 40 to 8000; `wingFirst` and `wingLast`, the cells its wing's root spans front to back, null for none; `tailFrom` and `tailWidth`, where its cabin narrows into the tail: from that cell's front on, to that share of its width at its back (0.3 to 1), null for its type's; `noseTo` and `noseWidth`, how its front is in the nose: that share of its width at its front (0.3 to 1; 1 straight walls), the full width from that cell's front on, null for its type's; each pair both or neither), `seat_seats` (key `mapId` + `rowNumber` + `letter`: a seat, `12F`, on `deck`, of `cabin` `F`/`C`/`W`/`Y`, over `w` × `h` cells from `x`, `y`, the size of its solid part (1 to 400 each way), turned `angle` degrees clockwise (−60 to 60), the whole of it about its middle, and round when `facesBack`), `seat_marks` (key all three: `seat` `12F`, `mark` `noWindow`, `noRecline` or `blocked`), the facilities, what stands in the cabin: `seat_facilities` (key `mapId` + `facility`, its place in the map's list from 0, decks in order; `kind` `lavatory`, `accessibleLavatory`, `shower`, `galley`, `closet`, `bar`, `snackBar`, `stairs`, `other` (a box with nothing said of it, drawn without a pictogram), `partition` or `curtain` (thin: lines along the cells' edges, taking no room), `jumpSeat`, `table`, `ottoman` (a padded footrest) or `bassinet`; `deck`) with their `seat_boxes` (`mapId`, `facility`, a foreign key to the facility, deleted with it, indexed; `x`, `y`, `w`, `h`, all the key: `w` × `h` cells from `x`, `y`; a partition's or curtain's a line, `h` 0 across from `x` to `x + w` at `y`, or `w` 0 down from `y` to `y + h` at `x`), and `seat_doors` (key `mapId` + `deck` + `side` + `y`: an exit door in the left (0) or right (1) wall over cells `y` to `y + h`). A new row's seats are, across × front to back in cm (`SeatMap.FOOTPRINTS`), first 80 × 130, business 70 × 100, premium economy 60 × 100 and economy 50 × 80, its aisles 50 (`SeatMap.AISLE`), and a deck leaves 10 between its walls and its widest row (`SeatMap.SIDE`); a type's cabin is as wide as the makers say (`SeatMaps.cabinWidth`: an A320's 3.70 m). A facility is one item however many boxes it has, as the user made it: two lavatories side by side are two facilities; its boxes join up, each meeting another along an edge (side by side or one behind the other), a line touching or crossing a box or another line. Rows are 1–998, numbered across both decks; letters A–Z. A map is saved normalized: each deck's size within bounds; seats within their deck and of a cabin, each seat (`12F`) only once on the map (the first), turned −60 to 60, none whose solid part overlaps an earlier one's (more than a hundredth of a cell, by separating axes: its cells less 3.125 at each side and 15.625 behind its back, in front of it facing backward, each a quarter of its cells at most, turned about its middle by its angle; `SeatMap.Seat.cushion`), in order of row, then across; facilities' boxes within their deck (lines for partitions and curtains, else at least a cell each way), none over a seat's solid part or an earlier box's cells, each facility the parts of its boxes that join up (each one facility), those without boxes going; doors within the walls, those of one wall meeting or overlapping as one; the wing, the taper and the nose within the deck (else going; a nose's cell at least the second), the taper's and the nose's width within bounds, as are the wing's angles. A map needs a seat. Saving a map sets `seats` of every aircraft using it to its counts, blocked seats left out; taking a map from an aircraft keeps its `seats`. A map stays when no aircraft uses it; deleting one leaves the aircraft using it without a map, their `seats` kept.

### `tracks` table

`data/FlightTrack.kt`: `flightId` (primary key; one track per flight), `name` (original file name), `points` (`"lat,lon;lat,lon;…"`, `%.6f`, no altitudes or times).

### Files outside the database

- **Original track files:** `filesDir/tracks/<hex SHA-256 of the UTF-8 flightId>`, as attached.
- **Aircraft photos:** `filesDir/aircraft-photos/<aircraftId>-<millis>.jpg`, a new name for each new photo (the old file is deleted); at most 2048 pixels on the longer side, JPEG quality 90 (on Android 9 and later turned upright by `ImageDecoder`).
- **Track previews:** `noBackupFilesDir/track-previews/<same hash>`, `{"v":2,"points":n,"maxAltitude":m|null,"profile":[…],"path":[lat,lon,…]}`, the profile being up to 240 integer buckets, each its slice's highest altitude in metres, and the path the track cut to at most 500 points by Ramer–Douglas–Peucker (longitude scaled by the cosine of the middle latitude; the tolerance starts at 1e-5° and doubles until few enough remain), 5 decimals, longitudes in −180…180. A missing preview, or one with another `v`, is rebuilt. Never exported.

### Migrations

`data/AppDatabase.kt`.
- **v1**, inherited from Flybook, had 28 columns with local-clock times: `id`, `flightDate`, `flightNumber`, the three airline columns, the ten departure and arrival code/name/city/country columns, `aircraftType`, `aircraftName`, `registration`, `seatNumber`, `cabinClass`, `notes`, the four clock columns, `durationMinutes`, `distance`.
- **1 → 2 (0.1.1)** adds every other column except `dataSource` and `depLocalDate` (strings `TEXT NOT NULL DEFAULT ''`, booleans `INTEGER NOT NULL DEFAULT 0`, others nullable) and creates `tracks`. The connection rule needs UTC times, so the migration only sets `connectionsPending` in the `data-updates` preferences; the start-up pass `judgeConnections` runs `Groups.applyRule` over the whole logbook once the times are converted, then removes the key. Clearing or replacing the logbook removes a pending key, so the rule never overrides a restored or imported logbook's trips.
- **2 → 3 (0.1.2)** adds `dataSource TEXT NOT NULL DEFAULT ''` and `depLocalDate INTEGER`.
- **3 → 4 (0.1.4)** creates `payment_methods`, `payees` (with the two built-in payees) and `aircraft`; one aircraft per distinct `UPPER(TRIM(registration))`; `flights` built anew without `price`, `priceCurrency` and `purchaseDate` (Android 8's SQLite can't drop columns), with `aircraftId` and its index; and one `prices` row per flight with a price: `seq` 1, that amount and currency, item `Ticket`, adjustment 0, no method or payee, dated the flight's `purchaseDate`. A purchase date without a price is not kept. The statements are Room's own for the v4 schema, so the result matches a new database exactly (checked by replaying the migration in SQLite and comparing tables, columns, foreign keys and indices). Foreign keys are off during migrations.
- **4 → 5 (0.1.5)** adds `seats TEXT NOT NULL DEFAULT ''` to `aircraft`, creates the [seat map tables](#seat-map-tables) and adds `aircraft.seatMapId` with its foreign key (`ON DELETE SET NULL`, which SQLite's `ALTER TABLE … ADD COLUMN … REFERENCES` gives as Room declares it) and index. Checked as for 3 → 4.
- **5 → 6 (0.1.6)** puts each seat map on the [grid](#seat-map-tables) as 0.1.5 drew it (`legacy/OldTables.kt`): its sections of rows, the lines of the places between them and their items, and its marks (the kind keys among them standing in seats' places), read as an [old map](#seat-maps) (each item one facility over its squares, units cut to the line's; the same kind in neighboring seats of a block one facility, going on over the same seats in the rows after while no place stands before a row, a table each alone; `OldSeatMap.withLegacy`) and laid out as such, each map keeping its id, airline, name and type (`wingSweep` and `wingTrailing` null); `seat_sections`, `seat_lines`, `seat_items` and the old `seat_marks` go, and `seat_maps` loses its wing's rows. A v6 database still keeping its maps as sections of rows (with facilities over spots, extra legroom, wing shapes, tapers and seat angles, or without some of those), gets them on the grid the same way before it is opened, and Room then checks its schema instead of the identity it recorded (`AppDatabase.upgradeV6`); one with its maps on the grid but `seat_decks` without `noseTo` and `noseWidth` gets those columns (null) the same way.

`Enricher.withoutNullCodes` clears codes stored as the text "null".

## Settings and stored state

Private SharedPreferences, loaded at app start; each group also serialises to JSON for [backups](#manifest-fields).
- `unit_prefs` (`util/Units.kt`): `distance` `KM`/`MI`/`NM` (×1, 1/1.609344, 1/1.852); `speed` `KMH`/`MPH`/`KN`; `time` `LOCAL`/`UTC` (display only; storage is UTC); `currency` (ISO code, `""` = none); `dates` `MONTH_DAY_YEAR`, `DAY_MONTH_YEAR`, `ISO`, `DAY_SLASH`, `MONTH_SLASH`, `DAY_DOT`; `clock` `H24`/`H12`; `numbers` `COMMA_POINT`, `POINT_COMMA`, `SPACE_COMMA`, `APOSTROPHE_POINT`. Defaults come from the locale: miles and mph for US, GB, LR, MM; `UTC` only when automatic time zone is off and the zone is UTC; the locale's currency unless `XXX`.
- `appearance_prefs`: `theme` `SYSTEM` (default), `LIGHT`, `DARK`.
- `card_prefs` (`util/CardSettings.kt`): `price`, `confirmation` (false): show them on cards; `codeshare` `TICKET` (default) or `OPERATING`.
- `online_prefs` (`util/Online.kt`): `tiles`, `osm`, `rates`, `photos`, `adsbdb`, `flightera` (false); `chosen`; `flighteraKey`, the user's Flightera API key, trimmed, removed when blank.
- `map_prefs`: `view` `globe` (default) or `map`; `marker_color` `0xFF22D3EE`. (`tile` and `line_color`, from before 0.1.3, are no longer read.)
- `exchange_rates`: `fetchedAt`, millis of the last download. `data-updates`: `connectionsPending`, `tracksInTheAir`, `osmdroidRemoved`.

**Other files:** `cacheDir/edit-history.json` ([Persistence](#persistence)); `filesDir/import-conflicts.json` ([conflict queue](#import-merging-and-conflicts)); `filesDir/frankfurter-monthly.csv` ([rates](#spending)); `filesDir/airline-icons/` ([User icons](#user-icons)); `cacheDir/import-backup.zip` (a backup being restored); exports in `getExternalFilesDir(null)/exports/`.

## Reference data

`data/ReferenceData.kt` loads the bundled assets once per process:
- `airports.json`: `{id, name, city, country, iata, icao, latitude, longitude, altitude, timezone, dst, tzDatabase, type, source, validFrom?, validTo?}`; rows with neither code are skipped. From OurAirports, mwgg/Airports (zones), Wikidata and OpenTravelData.
- `airlines.json`: `{name, iata, icao, callsign, logo, validFrom?, validTo?}`; `planes.json`: `{name, iata, icao}`.
- `taxi-times.json`: `{"airports": {IATA: [outMin, inMin]}}`, medians for US airports with ≥ 300 flights (US DOT BTS, January and July 2025).
- `continents.json`: country name → `AF`/`AN`/`AS`/`EU`/`NA`/`OC`/`SA` (from OurAirports' countries); `country-codes.json` and `flags/` give each country's flag. Also `sample-flights.csv` (replaces all flights when loaded) and [airline icons](#airline-icons).
- `registration-prefixes.json`: `{"prefixes": {mark: country}}`, the aircraft nationality marks in use, each with its country as `airports.json` names it (Kosovo and San Marino, which have no airport there, as `country-codes.json` does; the aircraft editor offers them with the airports' countries). Adapted from Wikipedia's "List of aircraft registration prefixes" (CC BY-SA 4.0), without marks shared by countries (`PJ`) or a joint agency (`4YB`), no longer used (`CR`), or only for drones, ultralights, police aircraft or balloons (`U`, `DU`, `FA`, `9GR`, Latvia's `LV`, which is Argentina's); `HB` is Switzerland's, `F-O` France's. A registration takes the longest mark that fits: a mark with a dash as it is (`B-H` Hong Kong, `VP-B` Bermuda), `#` standing for a digit (`B-#####` Taiwan, otherwise `B` is China); one without, followed by a dash (`D-` Germany). Typed without a dash, the longest mark that leaves something after it, or a pattern that takes all of it.

### Indexing and lookups

- Each airport or airline row is filed under each non-empty code, upper-cased, in one map for IATA and ICAO, so a code in the wrong column still resolves.
- A row with `validTo` goes to the code's history, latest `validFrom` first; others to the current map, a later row winning. A row is valid on `validFrom ≤ date < validTo`, null bounds open.
- `airport(code)`: the current row, else the historical row with the latest `validTo`. `airportOn(code, date)`/`airlineOn(code, date)`: the first historical row valid on the date, else the current row if valid, else null ("no clear record"). `airline`, `plane` and the by-name lookups (case-insensitive) use current rows.
- Continents: Russia is `AS` east of 60° E, Turkey `EU` west of 29° E; otherwise by country.

Callers use `airportOn(code, flightDate) ?: airport(code)`: names come only from a record clearly valid on the date; position and time zone fall back to today's row.

**Planes** are grouped by type code; a group is named by the common prefix of its names (ignoring `ACJ`/`BBJ` ones), cut to a whole word, if it contains a digit ("Airbus A320"), else by its first name.

**Time zones:** the IANA zone (`tzDatabase`), else a fixed offset from `timezone` hours.

**Taxi times** (`data/TaxiTimes.kt`): by IATA code, else `DEFAULT_OUT = 15` and `DEFAULT_IN = 7` minutes. Cards may show a gate time estimated from a runway time and these, with "~", never stored.

## Enrichment

`data/Enricher.kt`. `enrich` runs on every flight added, edited or imported and whenever a track or conflict changes one; `refreshDerived` on every stored flight at start-up and after a Replace restore.

### `enrich`, in order

1. **Airports:** a code of 4 characters in an IATA field (an ICAO code typed or imported there) moves to the ICAO field when that is empty or the same; then `depOn = airportOn(depCode, flightDate)`, `dep = depOn ?: airport(depCode)`; likewise the arrival.
2. **Times:** [`resolve`](#resolve).
3. **Airline:** the record for `airlineIata` on the date, accepted if `airlineIcao` is empty, the record has no ICAO code, or they match; else the record for `airlineIcao` under the mirror condition; else, only when both codes are empty, the flight number's designator (ICAO `^([A-Z]{3})\s?\d` before IATA `^([A-Z][A-Z0-9]|[0-9][A-Z])\s?\d`); else the airline name.
4. **Aircraft:** by type code, else by name. C Series codes and names (`CS1`, `CS3`, `BCS1`, `BCS3`, CS100, CS300, CSERIES) become Airbus A220-100 (`BCS1`) or A220-300 (`BCS3`).
5. **Distance:** `trackDistance ?: airportDistanceKm(dep, arr) ?: distance`.
6. **Operating airline:** its record on the date, else the current one.
7. **Duration:** `durationOf`; if ≤ 0, `round(distance / 800 · 60)` (800 km/h).

Empty codes are filled from the records. Airport names come only from `depOn`; city and country from `depOn`, else as given, else `dep`; airline names from the record, else as given; an empty aircraft type or name (or a name that is just a code) from `plane`. Normalised:
- `cabinClass`: `0,1,Y,M,ECON,ECO,ECONOMY,TOURIST,COACH` → Economy; `2,B,C,J,R,BIZ,BUSINESS,CLUB,PREMIER` → Business; `3,F,FIRST,SUITE` → First; `4,PE,PY,W,PREMIUM,PREMIUM ECONOMY,PREMIUM Y,ECONOMY+` → Premium Economy; `5,PRIVATE` → Private.
- `seatType`: Flightradar24 1/2/3, OpenFlights W/M/A or names; `flightReason`: Flightradar24 1–4, OpenFlights L/B/C/O or names; `0` → "".

### Distance

- `airportDistanceKm` is null if an airport is unknown or at exactly (0, 0); else `geodesicKm` rounded to the metre.
- `geodesicKm`: Vincenty's inverse formula on WGS-84 (`a = 6378137.0`, `f = 1/298.257223563`), ≤ 200 iterations to |Δλ| < 1e-12; haversine (radius 6371 km) when near-antipodal or not converged.

### Duration

`durationOf` takes the first available: `minutesBetween` of the effective times; the stored `durationMinutes` (the form sends 0, so edits recompute); the two scheduled clocks (both zones known: the arrival is the first such clock after the departure; otherwise both are read in one zone, wrapping past midnight); in `enrich`, the 800 km/h estimate. Only the first, with no estimated end, is exact ([What counts as estimated](#what-counts-as-estimated)).

`refreshDerived` works like `enrich`, but only fills missing airline codes, leaves airport and airline names, cities and countries as stored (the user may have changed them; a flight imported again with names the records now give differs from it, and is a [conflict](#import-merging-and-conflicts)), never estimates the duration from the distance and normalises nothing.

### Start-up passes

Each view model loads the reference data, then runs `resolvePendingTimes` (`refreshDerived` on every flight), `judgeConnections` while `connectionsPending` is set, builds missing track previews and runs the one-time [re-measure](#distance-in-the-air-and-the-one-time-re-measure). These passes run under a process-wide `Mutex`, so view models take turns and none writes back a stale copy. None is recorded in the edit history.

## Flight times

`data/FlightTimes.kt`. Six times, each stored as a UTC instant, or while its airport's zone is unknown as a waiting local value: scheduled departure (`depUtc`, else its clock on `depLocalDate ?: flightDate`), actual gate departure (`actualDepUtc`/`actualDepLocal`), takeoff, landing, scheduled arrival (`arrUtc`, else its clock on `arrLocalDate`) and actual gate arrival. The first three belong to the departure side, the rest to the arrival.

**The flight date is an anchor.** `flightDate` comes from the user or the source and is never rewritten from times. Each time has its own day (in the form, −2…+2 days from it). Lists, sorting and date statistics use `flightDate` (My Flights' trips by date: by `flightDate`, then effective departure).

**Editing in the form.** Saving an edited flight keeps what its airline, airport, aircraft and operating airline fields stood for while their text is as it was: the codes and names behind them, an airport's city, country and UTC offset, the distance while both airports are, and the flight number's airline code; only a field changed is read anew (so a short name, `KLM`, isn't taken for a code). Likewise a time whose clock and date are as they were, at an airport left as it was, on an unchanged flight date, keeps exactly what it held, a UTC instant or a local time still waiting for its zone; only a time changed is read from its clock in the form's mode and the airport's zone on its date. A local clock the airport's clocks skipped that day (they went forward) is read as the same moment an hour later. Each side's offset shown above its times is the one at its first time (the planned first) on that time's date, else at noon on the flight date.

### `resolve`

1. Actual, takeoff and landing: the UTC value, else the wall value converted in that side's zone if known.
2. Scheduled departure, if `depUtc` is null and the zone known: the clock on `depLocalDate ?: flightDate`. Scheduled arrival, if `arrUtc` is null and the zone known: on `arrLocalDate` if given; else, unless the departure still waits, the first instant with that clock after the scheduled departure (or on the flight date without one).
3. A clock or wall value is cleared once its instant is known. A UTC value always wins over a stale clock.
4. Offsets are recomputed every time: the departure zone's at `schedDep ?: actualDep ?: takeoff`, the arrival zone's at `schedArr ?: actualArr ?: landing`; null when zone or anchor is unknown.

**Placement rules** (`place`, for the form and undated imported clocks): scheduled departure on its date; scheduled arrival on its date if given, else first after the departure; actual departure nearest the scheduled one; takeoff first at or after the gate departure; actual arrival nearest the scheduled one, else first after the departure; landing last at or before the gate arrival, else nearest the scheduled arrival, else first after takeoff. Without a reference time, 12:00 on the flight date is the anchor. A clock waits while its zone is unknown or a time it is placed from waits.

A UTC instant is shown at its airport's offset at that very instant, daylight saving time or not, from its zone (the airport by its code on the flight date, `FlightTimes.zoneFor`, once the reference data is read), else at the offset stored for that side; in UTC in UTC mode or when no offset is known. So the times of one side may show at different offsets: a gate departure after the night summer time ends shows an hour earlier than the planned time's offset would make it. A day shift against `flightDate` shows as "+1"/"−1".

### Derived values

- `effectiveDeparture = actualDepUtc ?: depUtc`; `effectiveArrival = actualArrUtc ?: arrUtc`; `departureOrDate = effectiveDeparture ?: flightDate`.
- `leavesAt = actualDepUtc ?: takeoffUtc ?: depUtc ?: actualDepLocal ?: takeoffLocal ?:` the scheduled clock (or midnight) on `depLocalDate ?: flightDate`, wall values read as UTC; a flight has departed when `leavesAt ≤ now`.
- `minutesBetween(f, now)`: effective arrival − effective departure in whole minutes, only when both are known and positive. A flight under way (`underWay`: an actual departure within `UNDER_WAY_MS`, 24 h, of now, and of the arrival only the planned time, no gate arrival or landing) takes its planned departure and arrival instead: its actual departure against its planned arrival isn't a duration. A day after it left, the effective times again.
- `localDepartureHour`: the local hour of the actual, else scheduled, departure; none for a UTC time of unknown offset.

### What counts as estimated

- Scheduled times are estimated when `scheduledEstimated` is set; they show "~".
- `departureEstimated(f) = scheduledEstimated && actualDepUtc == null`; `arrivalEstimated(f) = scheduledEstimated && actualArrUtc == null`. Only UTC times count: an actual time still waiting for its zone doesn't make its side exact.
- A duration is estimated, and shown with "~", unless it is `minutesBetween` of two known UTC times with neither side estimated. Durations from local clocks without a known zone, durations imported without times and the 800 km/h estimate are all estimates.
- A trip card's time has "~" when its first departure or last arrival is estimated.

## Statistics

The Dashboard and Stats compute every figure in memory (`util/`); nothing is stored.

### Which flights count

- Only **past** flights: not cancelled and departed (`leavesAt ≤ now`, re-evaluated every 60 s). Diverted flights count everywhere except delays and speeds.
- The Dashboard and milestones use all past flights; Stats' year filter applies to every Stats panel.
- Year, month and weekday come from `flightDate`.

### Common inputs

- **Airline label** (`CardSettings.airline`): the airline's name, else its IATA code, else its ICAO code; with codeshare `OPERATING`, a codeshare flight's operating airline name, else its code.
- **Airport identity** (`Stats.AirportNames`): codes are compared trimmed and upper-cased (an IATA field holding anything but 3 characters, as an ICAO code typed there, counts as no IATA code), and an end with only an ICAO code takes the IATA code another flight gives that ICAO code, so an airport counts once whichever code a flight has; otherwise an end is named by its IATA code, else its ICAO code. This holds for totals, airport and route rankings, delays by route or airport, drill-down lists and milestones. An end with neither code is skipped.
- **Countries** are compared by stored name. **Distance** mixes track lengths and airport geodesics; only emissions and speed records correct for it.

### Totals

- Flights; distance (also as a ratio to `EARTH_KM = 40_075.017`, `MOON_KM = 384_400.0` and `SUN_KM = 149_597_870.7`); distinct airlines, countries and airports; time in the air (Σ `airTime`).
- Totals carry no "~"; fine print counts flights with estimated air time and flights left out for lack of times.

### Time in the air

`TimeStats.airTime(f, taxi)`:
1. Takeoff and landing known: `landing − takeoff`, exact (null if not positive).
2. Else `start = takeoff ?: (actualDepUtc ?: depUtc) + out`, `end = landing ?: (actualArrUtc ?: arrUtc) − in`, with the airports' taxi minutes. If both exist: `gateToGate = end − start + (out if no takeoff) + (in if no landing)`; null if ≤ 0, else `max(end − start, gateToGate / 2)`, estimated.
3. Else, if `durationMinutes > 0`: `max(duration − out − in, duration / 2)`, estimated.

It uses estimated schedules and diverted flights.

### Average speed

`TimeStats.speed(f, taxi, km = distance)`, km/h: null if `km ≤ 0`, cancelled or diverted. Gate times are actual, else scheduled unless `scheduledEstimated` (both scheduled for a flight under way, as for [`minutesBetween`](#flight-times); `airTime` likewise); `start = takeoffUtc ?: gateOut + out`, `end = landingUtc ?: gateIn − in` (null if missing; no duration fallback). Without both runway times it is estimated and the time in the air is `max(end − start, gateToGate / 2)`; null if ≤ 0.

### Delays

`arrivalDelay`: null if cancelled, `scheduledEstimated`, diverted or no `arrUtc`; `actualArrUtc − arrUtc` rounded to the minute (exact); else `landingUtc + taxi-in − arrUtc` (estimated). Negative = early. Over the flights with a delay:
- average = Σ `max(0, minutes)` / count (early counts as 0); total = that sum;
- on time = `minutes < ON_TIME_MINUTES` (15), early included;
- worst = largest positive; early count and minutes; most early; most delayed (positive, most late first).

Delays grouped by airline label, route (directional) and departure airport are sorted by average descending, then count, and shown with at least 2 groups.

### Emissions

`util/Emissions.kt`: one passenger's share with the DESNZ (UK government) business-travel air factors 2026, kg per passenger-km. None for a cancelled flight or `distance ≤ 0`.
- Band by distance: < `DOMESTIC_KM` (500) domestic, any class; < `SHORT_HAUL_KM` (3,700) short-haul; else long-haul.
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

The last column (1.7 × CO₂ + CH₄ + N₂O) is DESNZ's; the code adds no multiplier. Gas masses are CO₂e divided by `GWP_CH4` (28) and `GWP_N2O` (265).

### Milestones

`Milestones.of` numbers the past flights `n = 1, 2, …` in `departureOrDate` order. Per flight, in this order:
- `NTH_FLIGHT`: n ∈ {1, 10, 25, 50}, or a multiple of 100.
- `DISTANCE`: once per flight when `⌊Σ distance / EARTH_KM⌋` goes up, and once when Σ first reaches `MOON_KM`.
- `NEW_COUNTRY`, `NEW_AIRPORT`: departure, then arrival, not seen before ([airport identity](#common-inputs)).
- `NEW_AIRLINE`: label not seen. `NEW_AIRCRAFT`: `aircraftName`, else `aircraftType`, not seen (exact). `NEW_CLASS`: trimmed class not seen, case-insensitive.
- `SAME_AIRCRAFT`: the trimmed, upper-cased registration seen before, on every repeat ("On REG again").

Flight 1 gets only `NTH_FLIGHT`, but its values count as seen.

### Records

`util/Records.kt`:
- Longest/shortest flight: `distance > 0`. Longest/shortest in time: `durationMinutes > 0`, with "~" when the duration is estimated.
- Fastest/slowest: `speed` with `km = distance` when tracked, else `distance × UPLIFT`; "~" when the speed is estimated or untracked.
- Northernmost/southernmost airport: date-aware positions, (0, 0) skipped; only a strictly higher/lower latitude replaces, so the first flight to use it is kept.
- Most time zones crossed: `d = |arrUtcOffset − depUtcOffset| mod 1440`, `1440 − d` if `d > 720`, in hours; needs both offsets.
- Ties keep the latest `flightDate`.

### Breakdowns and highlights

- Breakdown percentages are of the panel's own sum. Scope: left out if a country is empty; "Domestic" for equal countries; else "International" (a continent unknown), "International, same continent" or "Intercontinental". Continents: each flight counts once per distinct continent of its ends.
- Early: `localDepartureHour` in 5..7; night: ≥ 22 or 0..4. Wide-body: the upper-cased type or name contains one of A30, A33, A34, A35, A38, A310, B74, B76, B77, B78, 747, 767, 777, 787, DC10, MD11, L101, IL86, IL96, or the type is one of 300, 310, 330–333, 338, 339, 30A, 30B, 342, 343, 345, 346, 351, 359, 388, 741–744, 748, 762–764, 772, 773, 778, 779, 77E, 77F, 77L, 77W, 77X, 781, 787, 788, 789, 78J, 78X, D10, DC1, M11, MD1, IL8, IL9.

### Spending

`Money.spend` over the flights in view: trips are rebuilt from them; a trip counts if any flight has payments, and all of them add up, each at what it cost (`amount × (1 + adjustment)`). Money is shown per upper-cased currency ("?" when none) and points per points method (`Payments.pointsLabel`: "Flying Blue miles", or "Avios" when the name has the unit); points count as money at their method's value. Each payment is converted into `Units.currency` at the rate of its `date`, else of the flight's earliest payment date, else of `flightDate`; a trip with a payment that can't be converted (no rate, or points without a value, named apart) is left out of the converted figures. `perTrip` divides by the converted trips, `perKm` by the distance of all their flights, priced or not.

**Rates** (`util/ExchangeRates.kt`): monthly averages since 1999-01-01, base USD, 49 currencies. The app comes with Arctern's own (`assets/rates/monthly.csv`, [from the arctern-data submodule](#build-tests-and-ci), where `tools/cache_exchange_rates.py` makes them from free sources only): per month and currency, each daily source's average, crossed to USD through that source's own USD rate on each day (Federal Reserve Board H.10; ECB euro reference rates; National Bank of Kazakhstan official rates; Colombia's TRM, for COP); the median of those (the mean of two); where none quotes the currency that month, the U.S. Treasury's quarterly reporting rates (each day's rate interpolated on a log scale between the Treasury's dates, but held until a mid-quarter amendment, which marks a jump; the latest one held to today; averaged); and from their start, official pegs instead (AED 3.6725, SAR 3.75 and QAR 3.64 per USD; MOP 1.03 per HKD). With `rates` on, Frankfurter's monthly averages (its blend of over a hundred central banks) are downloaded for the same currencies, and whichever reaches the later month is used (read at start-up). `rate(code, day)`: USD = 1; the day is capped at the last month + 31 days; the month's rate, else earlier months within `MAX_GAP_DAYS = 62`; else null. `convert = amount / rate(from) × rate(to)`. A downloaded CSV (`date,base,quote,rate`) is stale after 24 h.

### Rankings and drill-down

`Stats.rank`: each flight's distinct non-empty keys get +1 and + `distance`; sorted by count and distance (descending), then label, or by distance when chosen. Keys: aircraft name, else type; route "DEP → ARR" (directional, needs both codes); airline label; both airports; registration, trimmed and upper-cased; both countries.

Tapping a figure lists its flights, matched by the same keys as the figure (airport identity, trimmed upper-cased registrations), so the counts agree; a registration opens its [aircraft page](#aircraft-page) instead, which lists them too.

### Display conventions

- "~" marks estimates on single-flight values only; totals and averages never carry it.
- `Format.UNIT_SPACE` (U+2006 + U+2060) separates numbers from units ("8 h 51 m").

## Data checks

`util/Connections.kt`: `Connections.check` returns issues per flight id over the whole logbook (past, upcoming, cancelled). It is empty until the reference data loads.

**Times used.** Unless a rule says otherwise, departure and arrival are the effective gate times (UTC only; waiting local times are ignored). Minutes are millisecond differences / 60 000, truncated.

### Levels and the marker

`ERROR` marks what can't happen in reality, even when it comes from estimated times (an estimate that describes it is wrong), and can't be silenced; `WARNING` marks what is possible but doubtful, and is silenced by `Flight.confirmed`, which hides current and future warnings. A flight's marker is null without issues, `ERROR` if any issue is one, null if confirmed, else `WARNING`. The form offers "Confirm data is accurate" only with a warning or when already confirmed.

### Every `Connections.Kind`

*Timed* flights are those not cancelled with both effective times. `FLIGHT_SPEED` runs on timed flights without `TIME_ORDER`, and `FLIGHT_SLOW` only when `FLIGHT_SPEED` found nothing. Messages are in `issueText` (`ui/screens/FlightsScreen.kt`).

| Kind | Level | Rule |
|---|---|---|
| `TIME_ORDER` | ERROR | Not cancelled; of the actual gate out, takeoff, landing and gate in, a known time before the previous known one, or landing equal to takeoff. |
| `TIME_ORDER` (planned) | ERROR | Not cancelled; `arrUtc ≤ depUtc`. |
| `TAXI` | WARNING | Not cancelled; `takeoffUtc − actualDepUtc > MAX_TAXI_OUT_MINUTES` (180) or `actualArrUtc − landingUtc > MAX_TAXI_IN_MINUTES` (120). |
| `OFF_SCHEDULE` | WARNING | Not cancelled or estimated; `(actualDepUtc ?: takeoffUtc) − depUtc` > `LATE_MINUTES` (1440) or < −`EARLY_MINUTES` (120). |
| `FLIGHT_LONG` | WARNING | Not cancelled; arrival − departure > `LONG_FLIGHT_MINUTES` (1200). |
| `DIVERTED_HOME` | ERROR | Not cancelled; `divertedTo` equals an arrival code. |
| `SAME_AIRPORT` | WARNING | Not cancelled or diverted; both ends are the same airport. |
| `CANCELLED_FLOWN` | WARNING | Cancelled with an actual time (UTC or waiting) or a track. |
| `CANCELLED_DIVERTED` | ERROR | Cancelled (not flown) and diverted (landed elsewhere). |
| `PAID_AFTER` | ERROR over `PAID_AFTER_DAYS` (2) days after; else WARNING | A payment (positive: money back may come any time) dated after the flight date, for a trip's payments its last flight's date (`flightIssues(f, tripLast)`); up to 2 days is possible when the payer's and the departure's time zones are far apart (up to 26 h). |
| `CASHBACK_OVER` | ERROR | A payment's adjustment below −1: cashback over 100 %. |
| `SEAT_TYPE` | WARNING | Seat matches `\d+A` but `seatType` is Middle or Aisle. |
| `FLIGHT_SPEED` | ERROR ≥ `FLIGHT_ERROR_KMH` (2000); WARNING ≥ `FLIGHT_WARNING_KMH` (1000) | `distance > 0`; distance over the effective minutes (∞ when ≤ 0). A flight under way (`FlightTimes.underWay`: an actual departure but only a planned arrival, the departure within `UNDER_WAY_MS` (24 h) of now) is timed by its planned departure and arrival instead (its arrival may not be known yet; not checked without a planned departure). |
| `FLIGHT_SLOW` | WARNING | `distance ≥ SLOW_MIN_KM` (300) and `speed` < `SLOW_KMH` (200). |
| `OVERLAP` | ERROR | Pair gap < 0. |
| `TOO_FAST` | ERROR | Pair at different airports: gap 0, or km / gap hours > `IMPOSSIBLE_KMH` (200). |
| `TOO_SHORT` | WARNING | Pair at one airport: gap < `MIN_CONNECTION_MINUTES` (30); at two: gap < `CHECK_IN_MINUTES` (60) + round(km / `GROUND_KMH` (40) × 60). |
| `TRIP_PAYMENT` | ERROR with payments; WARNING with only a booking reference | A non-cancelled `grouped` flight with payments or a booking reference of its own. |
| `TRIP_BREAK` | ERROR | A non-cancelled `grouped` flight with no flight before it, or whose previous flight lands elsewhere. |

### How flights are paired

In departure order, each timed flight is compared only with `last`, the flight so far that lands latest, which it then replaces if it lands later. The gap is its departure minus `last`'s arrival, in minutes. Same airport (`FlightMerge.sameAirport`: IATA codes match, or ICAO codes do, non-empty, case-insensitive): only `TOO_SHORT`. Different airports: looked up date-aware on each flight's date, skipped if unknown or at (0, 0), km by `geodesicKm`. Both flights get the issue; pair checks ignore `grouped`.

## Needs attention

`util/Attention.kt`: a flight needs attention when its marker isn't null, or when it isn't cancelled and lacks a scheduled departure (`depUtc == null && depHour < 0`), a scheduled arrival (likewise) or an airport name (the code wasn't found). Its count is of flights; its list holds the trips with such a flight, past or upcoming. Optional fields, import conflicts and duration mismatches are left out on purpose.

## Trips and connections

`util/Groups.kt`. Trip order leaves out cancelled flights and sorts by effective departure, else `flightDate`, then `id`. A `grouped` flight joins the trip before it; otherwise it starts one. The trip's first flight carries its price and booking reference.

### The connection rule

`connects(prev, next)` holds when all of these do:
1. neither is cancelled;
2. `next` leaves from where `prev` landed (`sameAirport`);
3. `next` doesn't fly back to where `prev` came from;
4. `0 ≤ next.dep − prev.arr ≤ MAX_CONNECTION_HOURS` (24 h), both known;
5. the trimmed booking references are empty on one side or equal ignoring case.

`applyRule(logbook, ids)` judges neighbouring pairs over the whole logbook but sets `grouped` only on `ids` (all when null).

### Where the rule is applied

- **Adding a flight by hand:** the new flight gets `connects(previous, added)`; the next flight is re-judged with `connects(added, next)`, which can set or clear its flag.
- **Editing:** no rule; `grouped` is kept. Broken trips show as `TRIP_BREAK` or `TRIP_PAYMENT`.
- **CSV import:** a header column with the `connection` alias gives `grouped`; otherwise the rule runs on the added flights only. Merged and existing flights keep their flags.
- **Backup restore:** flags are kept when every flight has a `grouped` key (`connectionsKnown`); otherwise Replace applies the rule to all and Add as for CSV.
- **Sample data:** always the rule. **Keep Both:** the imported flag. **Migration 1 → 2:** a deferred [start-up pass](#migrations).

### Merging trips

"Merge trips" (`Groups.merge`) acts on the trips holding the selected flights. It fails with `CANCELLED` (a selected flight is cancelled), `ONE_TRIP` (fewer than 2 trips), `BETWEEN` (another trip lies between two chosen ones), `AIRPORT` (a trip's last flight doesn't land where the next chosen trip's first flight leaves) or `RETURN` (that flight flies back to where the last one came from). Otherwise each later trip's first flight gets `grouped = true`. There is no gap limit and booking references aren't compared. It is one edit-history step.

### Splitting and deleting

Splitting a trip sets `grouped = false` on the later flight (one history step). Deleting a flight clears `grouped` on the surviving flight right after it, so deleting B of A→B→C leaves trips A and C.

### Trip-level booking and price

A connection flight takes no booking or price of its own in the form: it shows the trip's, and one it already has can only be cleared (its payments with it). Its details show the trip's too, unless it has its own, with "bought … ahead" counted from the trip's first flight. The trip's values are never copied onto it.

## Prices and payments

`util/Money.kt`, `util/Payments.kt`; the tables are in [Data model](#prices-table).

### Totals

`Money.total(flight)`: each payment's cost (`amount × (1 + adjustment)`); a payment with a `Points` method is in that method's points, worth `points × pointValue` in `pointCurrency`. Each converts into the currency of the first payment (the first with money, when that one is points without a value) at the rate of its `date`, else of the earliest date of a payment that isn't money back (`Payments.boughtOn`, when the flight was bought; a refund, often after the flight, isn't), else of `flightDate` ([rates](#spending)). When one can't (no rate, or points without a value), the total is given in parts instead, per currency and per points method in the order they first come ("CNY 899.00 + EUR 35.00"). The kept rates are loaded at start-up. Details, cards and the CSV's Price use this total.

### The form

A flight's payments are edited as one price (Price, Currency, Paid on) while they could be a single payment with no method, payee, adjustment or other item; otherwise, or after "Advanced", as a list. Choosing a method fills in its usual fee or cashback; cashback over 100 %, an amount that can't be read or a currency that isn't 3 letters keeps the flight from being saved. Amounts are read with spaces, thin spaces or apostrophes between digits as grouping (`1 234,50`, `1’234.50`); a lone `.` or `,` is the decimal point after a 0 (`0,125`), when it is the decimal point of the number style in Settings, or when not followed by exactly 3 digits, else grouping (`1.234` is 1234 in the `1.234,5` style); a minus just before the number, after a currency too (`EUR -35`), makes it money back. A stored amount, a fee or cashback and a points value are put back into their fields with the number style's decimal point (`12,345` for 12.345 in the `1.234,5` style), so that reading them again gives the same number. `[Operating airline]` is offered only when another airline operates the flight (a code counts as the airline it names). An undated payment's date picker opens on the last payment's date, else the flight date if it is past, else today. A new payment takes the last one's currency; payments left without an amount are dropped on save. The earliest payment date, money back left out, is shown as when the flight was bought.

### Settings → Payments

Methods and payees are edited, deleted and merged here, by the rules of [their tables](#payment_methods-and-payees-tables). A `Points` method's value is entered for 100 points and stored per point; a method's usual fee or cashback has the payments' limit (no cashback over 100 %).

### The payment breakdown

The CSV's Payment Breakdown and the JSON export's `paymentBreakdown` (`Payments.breakdown`, read by `parseBreakdown`): payments separated by `;`, each

```
<item> <amount> [<currency> | <unit>] [by "<method>" (<type>[, <±n>%])] [(<±n>%)] [to "<payee>" (<type>) | to [Ticket airline] | to [Operating airline]] [on <yyyy-MM-dd>]
```

for example `Ticket 412 EUR by "Mastercard" (credit card, +3%) to "Trip.com" (OTA) on 2026-03-02; Seat 35 EUR by "Visa" (credit card, -1%) to [Ticket airline]; Upgrade 25000 miles by "Flying Blue" (points)`. Names are quoted, a quote inside doubled, and so is a unit of more than one word; `;` inside quotes is kept. Amounts are plain decimals (negative for money back); method types are lower-cased, payee types too except `OTA`; the adjustment goes with the method, or alone in parentheses when there is none. Reading: the words before the first number are the item (an unknown one is `Other`, none `Ticket`); the word after the amount is a currency code (three letters) or, for a `Points` method, its unit; a method's unknown type is `Credit card` (`Points` after a unit that isn't a currency code); a payee of type `airline` is `[Ticket airline]`, one of no known type `OTA`; points without a method ("20000 Avios") get a `Points` method named after their unit.

### Aircraft page

Opened from a flight's Aircraft tile or a registration in Stats → Registrations, by the registration as compared everywhere (trimmed, upper-cased). Its numbers count the flights flown on it (left, not cancelled); its list has every flight linked to it. Age: Built `2007`, `2007-11` or `2007-11-15`, a year alone counting from 1 July and a month from its 1st. The editor keeps changes only with Save, a new or removed photo saved after the details so they can't bring the old photo back; a type or airline picked from its list fills its code too (an airline's IATA code, else ICAO). The country's flag is found by its name in any letter case.

Without a photo of the user's own, and with `photos` on, the page shows Planespotters' photo for the registration: whole, at its own aspect ratio, the photographer named on it, a tap opening its page by the link given. Answers and images are kept in memory only, for at most a day (100 answers, 6 images); a failed request isn't kept. A link to `https://www.jetphotos.com/registration/<registration>` is always there.

With `adsbdb` or `flightera` on, the editor can look the registration up: values found fill the empty fields, and those that differ from the user's (ignoring case) are offered to take or leave; nothing is kept until Save. From adsbdb, the model is the manufacturer and type (`A320 214` becomes `Airbus A320-214`, the maker left out when the type starts with it), the registered owner stands for the airline and its country for the country. From Flightera, the first flight stands for when it was built, and its seat counts by cabin give the seats. When the source gives no country (Flightera never does) and the field is empty, the registration's nationality mark gives it ([Reference data](#reference-data)), and the editor says so. A found airline code becomes the app's own (IATA, else ICAO) as today's airline with that code has it, whose name fills in when the source gave none.

### Seat maps

A seat map ([tables](#seat-map-tables)) stands on its own: each aircraft uses one or none, several may use the same one, and a map may have none. An aircraft's opens from its page, every map from Settings' Seat maps; their screens replace the page (`ui/screens/SeatMapScreens.kt`, `SeatMapEditor.kt`). A map is titled by its label when it has a name; one without (from before names) by its airline and type, else those of the first aircraft using it (by registration) as a new map would take them (`SeatMaps.title`: `Emirates A388`), never the registration. A map's type is its `typeCode`, else that of the first aircraft using it with one (`SeatMaps.typeOf`); opened from Settings, a map without one is shown, edited and saved with that one.

Settings' Seat maps lists every map by its title, alphabetically, and opens one, back returning to the list; its line counts them. With more than 12 maps (`LIST_ALL`), a search field comes first: what is typed (trimmed, case aside) lists the maps with each of its words in their title, airline, name, type code or its model (`planes.json`'s name for the code: `Lufthansa A350` finds Lufthansa's A359s) or the registration of an aircraft using them (`LATAM 77W` finds LATAM Chile's 77W), the 30 it finds best (by relevance, below; alphabetically among equals), then how many more match; with nothing typed, the maps the user's aircraft use come first ("Your aircraft's"), then every map under its airline ("By airline": airlines alphabetically, case aside, maps without one last as "No airline"; each line counts its maps and shows them, as in the list, when tapped, again to hide them). Its Add a seat map asks for the map's airline (suggested from the app's airlines; one picked gives its name), aircraft type (suggested from `planes.json`; one picked gives its ICAO code; upper-cased) and name (until the name is typed in, as a new map's for that airline and type), then opens the start screen, which doesn't ask again; back from it returns to the list, and once saved the map's view opens. Its Open a seat map file adds the file's map as it is, named as in the file (without a name, as a new map), and opens it; when one of the same airline's maps has that name (case aside, `SeatMaps.withName`), the user is told they have it already and can open it when the two are the same in all but their names' case (`SeatMaps.sameMap`), else keeps theirs (nothing is added), replaces it with the file's (keeping its id, airline and name, so the aircraft using it use the file's), or renames the file's, starting from the name with the first number from 2 after it that no map of the airline has (`SeatMaps.freeName`: `A388L 2`). Naming or renaming a map refuses a name another map of the same airline has. The view's menu renames a map (its airline, name and type; a name is needed) and, opened from an aircraft's page, removes it from the aircraft (the map stays), or, opened from Settings, deletes it. The aircraft's edit screen shows the map it uses: Choose another lists every map (of its type first, the type typed there, else its flights', then of its airline, then by title), one picked also setting the aircraft's seats per cabin to the map's counts; Clear leaves it without one; Save keeps the choice; no map changes.

A search's relevance for a map (`SeatMaps.relevance`) is 0.6 × how well its words are found + 0.4 × how the whole search stands in the map's title, at most 1, case and runs of spaces aside. Each word scores at its best place: 1 in the title, airline, name or the registration of an aircraft using the map, 0.8 in the type code, 0.6 in the type's model, times 1 as a whole word (no letter or digit on either side), 0.75 at a word's start and 0.5 inside one; the words' scores are averaged. The search scores 1 when it is the title, 0.75 when the title starts with it (ending where a word does), 0.5 when it is whole words elsewhere in the title, else 0.25 when the title starts with its first word, else 0. A map's full title thus finds it first: `United Airlines 73G` before `China United Airlines 73G`, and `China Southern Airlines 359` before the airline's `350`, whose type is an A359.

**The user's seats.** Flights linked to the aircraft (from Settings, to any aircraft using the map) whose seat number reads as a row (1–998, leading zeros dropped) and a letter, `12F` or `012 f`; a seat is on the map when the map has it. Tapping a seat on the drawing picks it, marked there (tapping it again, or beside the seats, picks none): below the map, its number, cabin and what it is like (described as below, without the cabin), and each of the user's flights in it, which opens that flight. A double-decker's map opens on the deck of the latest of the user's seats on it, else the main deck.

**Describing a seat.** Among its row's seats on its deck, left to right: window, the first or the last; aisle, one beside an aisle (30 cm or more of floor between it and the next seat, nothing but partitions or curtains standing there); both for one at an end beside an aisle (1-2-1's A); otherwise middle. The cabin is named unless it is economy, and the deck when it is the upper one. In front of a seat, across its cells, the nearest seat or box ahead (bassinets, partitions and curtains aside): a facility other than a table, an ottoman or a jump seat at most 40 cm ahead gives "behind a lavatory" ("a shower", "a galley", "a closet", "a bar", "a snack bar", "the stairs", "a wall"), and a partition or curtain across the floor between gives "behind a partition" ("a curtain") whatever is ahead; else, 20 cm or more ahead of it, an exit door in a wall beside that floor gives "extra legroom, behind an exit", and a seat "extra legroom". Every seat of a row whose seats an exit door is beside (in front to back) is in an "exit row". A bassinet on that floor gives "bassinet position". Window seats beside the deck's wing cells are "beside the wing" (in the editor). Marks: no window (window seats only), doesn't recline, blocked (a seat not sold: drawn, not counted); a seat facing backward "faces backward".

**Drawing** (`util/SeatPlan.kt`, in dp, a deck at a time). Each cell is 0.32 across and front to back (1 cm at 32 a metre); the fuselage is as wide as the deck's cells, centered in the frame, with its nose `0.95 ×` its width (at most 200) ahead of the deck's front (unless its nose needs it nearer or further, below), the main deck's tail `1.25 ×` behind its back, and an upper deck ending round over `0.45 ×`, without a tailplane. A deck's cabin narrows into the tail as its taper says (`tailFrom`, `tailWidth`), else as its type's (`SeatMaps.shapeOf`, by type code prefix; an upper deck only for a type with one, the A380 and the 747: the length of the cabin's back that narrows, in meters, at 32 dp a meter, over the back 60% of the cabin at most, and its width at the cabin's back; not without seats), else not: from the front of its cell on, each wall comes in by `d × (0.45 t + 0.55 t²)`, `t` going from 0 there to 1 at the cabin's end and `d` half of the width it loses there; behind the cabin the main deck's tail narrows on over its length to a flat end half way in from where the walls were at the cabin's back (at least 0.22 of the width in from each wall): going on as it came and narrowing faster, or, when it came in faster than that, slowing down to the end (`1 − (1 − x)^p`, `p` at most 2.5, the end coming further in, to 4 from the middle at most, so that the tail goes on as steeply as it came); an upper deck's ends round. A deck's cabin starts in the nose as its own nose says (`noseTo`, `noseWidth`), else, for a type in its table (the upper deck only for the A380 and the 747; not without seats), as its type's: the nose (a half width of `√(1 − (1 − s)^k)` of the half width, `s` from 0 at its tip to 1 where the walls reach the full width) reaches the full width at the nose's cell (else that type's meters behind the cabin's front, over the front 40% of the cabin at most), `k` giving the nose's width at the cabin's front; when that `k` isn't 1.5 to 6, the tip is as far ahead (0.3 to 2 × the fuselage's width, at most 200) as the nearest `k` of those needs to give that width, and `k` is what gives it from there (1.2 to 8). A width of 1 at the front means straight walls there. What stands at a wall where the walls come in is cut along it (1.5 inside), and the windows and doors follow the walls; seats stay in their cells. A seat is a cushion in its cells, 1 in from each side and 5 short of their back (their front when it faces backward; a seat's width and length are its solid part's); a turned one (by its angle, or round, facing backward) that whole cushion turned about its middle; a tap picks the seat drawn there, else the one whose cells are there; its letter upright; its letter shows unless the nearest seat ahead of it over at least half of its cells across has the same letter and cabin. Each row's number is beside the left wall, in the middle of its seats where most of them start (left of the number before it where the two would overlap). Each cabin's run of seats, from a seat's front to the last one's back while no other cabin's seat starts, is a bar at the frame's right edge, named when there is room, the name clear of the exit signs in the right wall. Each facility is drawn as one shape over its boxes on the deck (`SeatPlan.Shape`), each 1 inside its cells where no box of it joins it: one box when they make a rectangle, else their outline, its corners rounded; its pictogram is in the middle of the shape, or, when a 16 square there isn't all in it, of the biggest box its boxes make together (those of one height side by side as one, then those of one span one above the other: a U's bar, or a leg when that is bigger); where the walls come in, the middle of what of that box is inside them. A partition is a 3 wide bar along its lines, a curtain a dashed line, neither with a pictogram; a jump seat a small seat (at most 14 × 12) in the middle of each box; a table a plain board over its cells (several boxes as their outline together); an ottoman a soft box with a dotted seam just inside its edge (several boxes as their outline together, without the seam); a bassinet only its pictogram. Exit doors are frames in the wall over their cells, with a small sign beside seats (on the left, beyond the row's number) and a big one where no seat is. The wing runs from its first cell's front to its last cell's back (its root reaching under the middle of the fuselage), its leading edge curving out of the fuselage over 26 and then swept back as the map's `wingSweep`, its trailing edge as `wingTrailing` (at least 12 behind the leading edge at the frame's edge), else as its type's, else 29 and 0; the tailplane starts `0.22 ×` the tail behind the cabin. The editor draws a line each metre from the deck's front and left wall and, zoomed in, each 10 cm. Drawn smaller when fewer than 50 dp are left beside the fuselage for the signs.

**Old maps** (0.1.5's database and backups, seat map files of version 1, and a v6 database or a file without the grid) were rows in sections, each of one cabin with the same seats across (letters, blocks between aisles), some blocks half a row back, its seats turned toward the aisle by an angle (or, as pairs, toward each other); places before rows (or at a deck's front or back) of lines across the cabin with exit doors; facilities over seats' places and squares of the lines (a unit across: a seat's or an aisle's); marks (missing, an exit beside a seat, faces backward, blocked, no window, doesn't recline); extra legroom by row, a share of its pitch; the rows the wing spans on each deck; a taper from a row or a line. They are put on the grid as they were drawn (`legacy/OldLayout.kt`, `legacy/Regrid.kt`), each deck front to back: seats in whole cm, first 80 × 130, business 70 × 100, premium economy 60 × 100, economy 50 × 80, wider where their rows have room (up to 120, 100, 60 and 50 across; a cabin's seats one size on a deck, as its rows with the least room allow), aisles 50 or more, sharing what room is left (a row without an aisle centered); the fuselage as wide as its type's cabin (`SeatMaps.cabinWidth`), else its type's usual economy row there (the main deck's usual economy, an A380's upper deck 2-4-2, a 747's 3-3) and 10 at each side, but at least as wide as the deck's widest row and 10 at each side; a place's lines 100 deep with a facility other than a bassinet, partition or curtain, else 80 with doors, 40 with bassinets or empty, none with partitions or curtains only; half a row and extra legroom rounded to whole cm; where the walls come in (as the type's, or a taper of the map's), each row's first and last blocks moved in as far as the walls have come in at their seats' narrower end, the aisles beside them narrowing to 20 at the least; squares at the ends of lines reaching the walls; and the old rules of half-back blocks: a section's blocks in `halfBack` half a row lower, with what stands in their seats' places, the section ending that much later (but not before the next section right behind it, its seats under the half-back blocks half a row back as much), a place inside it that much later, but right behind the row's other blocks when no seat stands in the half-back blocks in the row just before it (what stands in the half-back places then beside its first line). Each seat there is (not one marked missing, nor one a facility stands in) keeps its cells, cabin and marks (a turned one, below, its cells those of its cushion as old maps drew it: a seat's proportions, as deep as wide to 1.6 times as deep, in the middle of its cells less their room, smaller where it reached out of its cells when turned, a cell less each way, `Regrid.asDrawn`), its section's turn (toward its nearest aisle, clockwise toward one on its right; none in the middle of a block between two aisles or in a row without an aisle; as pairs toward its block's middle), and, facing backward, turned round less that; each facility its boxes (a partition's or curtain's squares a line across the middle of their line, at its front in a line with doors); the lines' doors and the exits beside seats are doors over the line's or the seat's cells; the wing's rows its cells from 50 before its first row's front to 20 behind its last row's back; a taper of the map's starts at its row's or line's front.

**Starting one.** A new map is named first (Continue opens the editor; from Settings it is named before) and is of the aircraft's type unless it has one (a file's): its airline, the aircraft's `airline`, else the `airlineName` of its latest flight with one, else its `airlineCode` (a file's map keeps its own, else the file's `airline`), and its name, the type code (else the model) followed by the first letter from A that no map of the same airline (case aside) has after it: `A388A`, then `A388B`; `Seat map A` without a type. An aircraft's type here, as in the editor and the drawing, is its `typeCode`, else that of its latest flight with one: the flight's `aircraftType`, or the type its `aircraftName` names in `planes.json` (`SeatMaps.typeCode`), as an ICAO code when `planes.json` has it. From a usual cabin of its type: one from its `seats` when known, and one of economy only (as many seats, else the type's usual rows). Usual letters by ICAO type code prefix (`util/SeatMaps.kt`): 3-3 narrow bodies by default, 2-3 (A220, 717, MD-80, DC-9, Superjet, ARJ21), 2-2 regional jets and turboprops, 1-2 (ERJ-135/145), 2-3-2 (767), 2-4-2 (A300, A310, A330, A340, MD-11), 3-3-3 (A350, 787), 3-4-3 (777, 747, A380), business and first 1-2-1 on wide bodies and 2-2 on narrow ones. An A380's business (type code starting `A38`) is on its upper deck when it has other cabins too. Laid out as an [old map](#seat-maps) and put on the grid the same way: rows are numbered from 1 without a row 13, the main deck's first; a cabin has as many rows as its seats fill, its last row keeping only the seats left (without its last letters); each deck's front gets a line with exit doors in both walls, a lavatory over the first block and a galley over the last, and its back a line with a lavatory over the first block and one over the last, then a galley across between exit doors; the wing where its type's is (`SeatMaps.wingOf`, by type code prefix, the main deck's and an A380's or a 747's upper deck's: the cells its root spans, cm from the cabin's front, the average of the type's scale drawings, an A320's 870 to 1500) when the deck reaches that far, else over each deck's rows a third to three fifths of the way back. Or another map of its airline (case aside), on an aircraft's page shared (the same map), from Settings as a copy: every one of the type (its own, else that of an aircraft using it), else three, of the type first, then by name (its label, else the airline and type of the first aircraft using it); or a seat map file; or ten rows of the type's usual economy. Nothing is kept until the editor saves.

**Editing**, a deck at a time, on its cells: one of Seats, Galleys, lavatories…, Exits, Size, Wing, Nose and Tail at a time (and the decks, on a double-decker); an upper deck starts empty, as wide as its type's upper cabin (else as the main deck), 8 m long. Moves and sizes step by 1 or 10 cm (Steps), and taps on cells snap to the step. Each number with − and + can also be typed in: it is taken when the keyboard's Enter is pressed, kept within its bounds (for seats picked, a row number typed is their first row's, the others keeping their distance; a room at a side typed is that room); leaving the field otherwise keeps it as it was. Seats: a tap picks a seat; a tap on another then picks every seat within the box from the one's cells to the other's; a tap on one picked leaves it out (the only one: none picked); a tap on a free cell picks none and marks it for new rows. The seats picked move a cell at a time across or front to back, or get a cabin, a width or length in cells, an angle in steps of 5 degrees (−60 to 60), facing backward or not, marks, or row numbers one more or less; one seat a letter; all of their rows or their cabin can be picked; Copy behind them copies them right behind themselves (as far back as they reach), numbered as many rows on; they can be taken away. A change that would put a seat's solid part over another's or a box's cells, or a seat past the walls, or give two seats one number and letter, is refused with why. With none picked, Add rows adds rows of a cabin and its seats across (a usual layout, or the letters typed), from a row number (no row 13 unless asked), as many, each seat's width and the row's pitch in cells (the cabin's usual ones), aisles 50, from the cell tapped or behind all on the deck, each row in the middle of the deck (the deck made longer, and wider by both sides alike, when they need it; refused onto taken numbers or something standing there), starting as the cabin at the deck's back, its fullest row's letters. Galleys, lavatories…: a tap on a cell, then another, picks the box between them; a kind picked (a partition or curtain along the box's front, back, left or right edge) adds it there as a new facility, or, when it is of the kind of the facility picked and joins it, to that facility; nothing over something else. A tap on a facility picks it: it moves, gets another kind (a thin one only a thin kind), grows by the cells picked next to it, gets another width or length (one box), or is taken away. Exits: a tap beside a wall picks a door there, or the cell for a new one (80 cm long, in that wall or both); one picked gets longer or shorter, moves a cell at a time, or goes. Size: the room between the deck's walls and what stands on it at each side grows or shrinks by a cell (what is there moving with the front and left, the wing, the nose's and the tail's cells with it), never cutting into it; an upper deck can be taken away. The wing, when drawn (where its type's is when the deck reaches that far, else from a third to three fifths of the way back), moves its front and back edges a cell at a time; its edges' sweep steps by a degree, from its type's until set (back to it with As its type's). The nose (on the deck shown) steps where the walls reach the full width by a cell and the width at the front by a percent, starting from what is drawn (its type's, else, with Narrow it, from 3 m back, to 80%); Straight walls sets the full width at the front (for a type with a nose) or takes the map's own away; As its type's takes it away. The tail's narrowing (on the deck shown) steps where it starts by a cell and its width at the back by a percent, starting from what is drawn (its type's, else from four fifths of the way back, to 80%); Straight walls sets a full width (for a type that narrows) or takes the map's own away; As its type's takes it away. Every change can be undone and redone (200 at most; a new change ends what could be redone). The editor draws a map by the map's type, else the aircraft's. Leaving with changes asks first.

**Sharing.** A seat map file, `<label> seat map.json` (without a name, `<airline> <type> seat map.json`, the map's own, else its aircraft's): `{"format": "arctern-seat-map", "version": 2, "airline", "model", "typeCode", "seatMap": {…}}` (version 2 since 0.1.6, on the grid; version 1 is read too, as an [old map](#seat-maps)) (`airline` and `typeCode` the map's, else its aircraft's; `model` its aircraft's, empty from Settings), the map as in [backups](#manifest-fields), without the registration or the user's seats. Reading one refuses a ZIP (a seat map package or a backup: the message says to add it in Backup & Restore), more than 1 MiB, another format, a newer version or a map that breaks the rules above; a map without an airline or type takes the file's `airline` and `typeCode`. A picture: PNG at 3 pixels per dp, each deck drawn 390 dp wide (wider for a wide cabin), a double-decker's side by side under their names, under its title, the user's seats marked if chosen. Both go out through the exports folder and Android's share sheet; Save as saves either, under the same name, where the user picks in Android's file picker, then says it did or why not. "Use it for" lists the user's other aircraft of the map's type (its own, else its aircraft's), the map's airline first (an aircraft's airline and type as a new map takes them, from its flights when its details have none; five at most), and shares the map with the one picked, which stops using its own (that map stays).

## Import merging and conflicts

`importNow` (CSV imports and backup Add) enriches the parsed flights, sorts them into merged, conflicting and added ones (`FlightMerge.plan`; with Replace, all are added), applies the [connection rule](#where-the-rule-is-applied), saves them and reports.

**The conflict queue** is shared by the whole app and kept in `filesDir/import-conflicts.json` with the backup tracks waiting for those conflicts, so it survives leaving Settings and restarts. Imports add to it; settling a conflict takes it off, and undoing an Add import (while the app runs) takes off the conflicts it brought, redoing it puts them back. A conflict is settled against the existing flight as it is then: one deleted meanwhile is gone for Keep Existing and Edit Flight Info, and gets the import for Override and Keep Both (a backup's track only goes to a flight there). Whatever replaces or clears the logbook empties it: deleting all flights, a Replace import, a Replace restore and loading the sample flights.

### Matching

Two flights match with the same departure and arrival airports (`sameAirport`), the same `flightDate` and overlapping gate-to-gate spans (`ad < ba && bd < aa`; true if any of the four times is missing). Each imported flight, in file order, takes the free matching existing flight with the closest `depUtc` (null as 0); imported flights never match each other. No match: added. A match without conflicting fields: silently merged (`fillGaps`: existing values win, gaps filled). Otherwise: a conflict.

### Compared fields

`util/FlightFields.kt`. Fields consist of parts read as strings (`""` empty). A field *conflicts* when a part is set on both sides and differs. Normalisation: `code` removes spaces and upper-cases; `name` trims and lower-cases; `terminal` is `code` minus "TERMINAL" and a leading T before a digit ("Terminal 4" = "T4" = "4"); UTC times are compared to the minute (an export's 08:55 matches a track's 08:55:23).
- Scheduled departure: `depUtc`, else `"local {depLocalDate ?: flightDate} {h}:{m}"`, plus "estimated" if set; copies `flightDate`, clock, local date, UTC and offset together. Scheduled arrival likewise.
- Actual departure, takeoff, landing, actual arrival: UTC, else `"local {millis}"`, copied together.
- Codes: flight number, registration, belt, seat, booking, airline IATA/ICAO, operating code and number, aircraft type, gates, runways, `divertedTo`. Names: airline, operating airline, aircraft, seat type, class, reason. Terminals.
- Payments, all together (amounts, currencies, methods, payees, adjustments, items and dates; an import's refer to the user's methods and payees by then), copied together; "cancelled"; notes and data source (trimmed); duration, only when `minutesBetween` is null.
- Not compared: airports, distance, `id`, `confirmed`, `grouped`, `trackDistance`, derived names. Flags can't conflict; a gap fill turns them on.

### The user's choices

Each conflict must be settled, one at a time:
- **Keep Existing:** `fillGaps(existing, imported)`.
- **Override:** the import, with the existing `id`, `confirmed`, `trackDistance` and `grouped` (its trip), gaps filled from the existing flight.
- **Keep Both:** the import is added with its own id.
- **Edit Flight Info:** each differing field, Existing or Imported (a one-sided field preselects the side with a value), taken whole; no other gaps are filled. Values a track proposes are reviewed the same way.

On a backup Add, a track goes to its flight if added; for a merged or conflicting flight (once settled), to the entry that is kept, only if that has no track. Backup ids already in use get new UUIDs.

### `ImportCheck`

The report counts imported, merged, conflicting and added flights, tracks, icons, and touched flights with a marker afterwards. After a CSV import from Settings it also lists up to 100 flights whose Duration column differs from their times by more than 1 minute.

## Edit history (undo and redo)

`data/EditHistory.kt`.

### Steps

- Steps are kept in `done` and `undone` with the time they were made. A new step clears `undone`. Undo moves the newest `done` step to `undone`; redo moves the most recently undone back.
- The window is `WINDOW_MS = 30 * 60_000` from when each edit was made. Expired `done` steps are dropped, and if the next redo has expired, all of `undone` is.
- The history republishes its state when the next step to undo or redo expires, so the Undo and Redo buttons turn off exactly when their step leaves the window.

### What a step stores

`Change(label, before, after)` holds snapshots of each touched flight (null when absent) and, where tracks are involved, its track (untouched, none, or kept with original text and preview). `record` runs under one app-wide `Mutex`: it snapshots all flights and the listed tracks, runs the change and snapshots again, keeping only what changed; no change, no step. Undo writes `before`, redo `after`: null snapshots delete the flight and its track.

Recorded: adding, editing and deleting flights, attaching or removing a track, merging or splitting trips, a CSV Add import, settling conflicts and track reviews. Deleting all flights, a Replace import, a backup restore (either mode, not an icon pack or seat map package) and sample data clear the history.

### Persistence

`cacheDir/edit-history.json`, read at app start (deleted if unreadable or `version` ≠ 1; edits made before it loaded stay newest, and saved `undone` steps are then dropped) and written via a `.part` file 2 s after each change (the last of several close together) and on `MainActivity.onStop`, so that it outlasts the app being closed or crashing while open. Format: `{"version":1,"done":[…],"undone":[…]}`; a step is `{at, label, before, after}`; a snapshot `{id, flight, track}`, `flight` as in the backup or null, `track` `{kind: "untouched"|"none"|"kept", name, points, original, preview}`.

## CSV import and export

### Export

`util/Csv.kt` writes every flight, as UTF-8 with `\n` and no BOM, under this fixed 38-column header:

```
Flight Date,Flight Number,Airline,From,To,Aircraft,Seat,Class,Notes,Distance,Registration,
Scheduled Dep Time (UTC),Scheduled Arr Time (UTC),Seat Type,Flight Reason,
Actual Dep Time (UTC),Actual Arr Time (UTC),Takeoff Time (UTC),Landing Time (UTC),
Dep Terminal,Dep Gate,Dep Runway,Arr Terminal,Arr Gate,Arr Runway,Baggage Belt,
Booking Reference,Price,Price Currency,Payment Breakdown,Purchase Date,Cancelled,Diverted To,Operating Airline,Operating Flight Number,
Scheduled Times Estimated,Connection Flight,Data Source
```

Dates are `yyyy-MM-dd`. Airline is `Name (IATA/ICAO)` when the ICAO code has 3 characters, else the name, else IATA. From/To: IATA, else ICAO, else `?`. Aircraft: name, else type. Distance: whole km. Times: `yyyy-MM-dd HH:mm` UTC, or a waiting local time as `yyyy-MM-dd HH:mm local`. Price and Price Currency: the payments' [total](#totals), as a plain decimal rounded to the currency's usual decimals without trailing zeros (`925.97`, `899`), both empty when it can't be worked out. Payment Breakdown: each payment ([format](#the-payment-breakdown)). Purchase Date: the earliest payment date. Flags: `yes` or empty. Operating Airline: code, else name. Fields with `,`, `"`, CR or LF are quoted, quotes doubled.

### Import formats

The reader is RFC-4180-like (line breaks kept inside quotes); all-empty rows are dropped and a leading UTF-8 byte-order mark is stripped. Row 0 is a header if any cell, trimmed and lower-cased, is an alias. With a header, columns are found only by header name (a later duplicate wins; a `(UTC)` column wins over a plain one). Without one, positions 0–9 are date, number, airline, from, to, aircraft, seat, class, notes, distance, and nothing else is read.

Aliases are case-insensitive. Every export header name is one; these are also accepted:
- date: date, departure date, flight date (utc), departure date (utc); flight number: number, flight, flight no, flight no.; from: origin, departure; to: destination, arrival; aircraft: aircraft type, type; registration: reg; seat: seat number; class: cabin class, flight class; reason: reason; notes: note; duration: duration, flight time, duration (min).
- scheduled departure: dep time, departure time, departure_time, time out, scheduled dep time, gate departure (scheduled); in UTC: dep time (utc), departure time (utc). The scheduled arrival has the counterparts (arr time, arrival time, arrival_time, time in, …).
- actual departure: actual dep time, actual departure, gate departure (actual); actual arrival likewise; takeoff: takeoff time, takeoff, take off (actual); landing: landing time, landing, landing (actual). A time cell may use a 12-hour clock (`8:55 PM`, `08:55 a.m.`).
- departure/arrival terminal, gate, runway; baggage claim; booking code, pnr; ticket price, fare, cost; currency; payments (for Payment Breakdown); purchased, booking date, booked on, date booked; canceled; operated by; times estimated, estimated; connecting flight, connection, grouped; data sources.
- arrival date, arr date, arrival_date, arrival date (utc): the date of undated arrival clocks.

### How each cell is parsed

Rows with fewer than 2 cells, an unparseable date or no airport code are skipped. Each row gets a new UUID.
- **Date:** leading `yyyy-MM-dd`, UTC; becomes `flightDate`.
- **Codes** (`extractCode(value, minLen)`): the whole value if `minLen`–4 letters or digits; else the first code inside `(...)` split on `/` or `·`; else the token before ` / ` or `·`; else the first of `A/B`. Airports use 3, airlines and aircraft 2; upper-cased. An airport's ICAO code is taken only from a trailing `(IATA/ICAO)`.
- **Airline:** `^(.*?)\s*\(([0-9A-Z]{0,2})/([A-Z]{3})\)$` gives name, IATA (may be empty) and ICAO; else a code plus the name before it. Placeholders `(/)` and `()` are empty. **Aircraft:** the code is the type, the text before it the name.
- **Duration:** `H:MM`, `H:MM:SS`, `2h 30m` or minutes.
- **Price:** the currency is the first standalone 3-letter token (`RMB` → CNY), else `€` or `£`; a Currency column wins. The amount is the first number; with `.` and `,`, the later is decimal; a lone `,` is decimal unless exactly 3 digits follow; a lone `.` is decimal.
- **Payments:** a Payment Breakdown cell gives the payments ([format](#the-payment-breakdown)) and the Price is ignored; otherwise a price makes one `Ticket` payment in its currency, paid on the purchase date. The methods and payees a file names are numbered per file (`Csv.read` returns them with the flights, `Csv.Imported`) and matched to the user's when imported (`FlightRepository.adopt`: by type and name; made when the user has none).
- **Booleans:** `yes`, `y`, `true`, `1`, `x`, `cancelled`, `canceled`.
- **Times:** a date and time with a UTC offset (`Z`, `+02:00`, `+0200` or `+02`) is an exact instant, offset applied; a malformed offset makes the cell unreadable. One ending in ` local` is a local time on its own date. Otherwise, and for bare `HH:mm[:ss]` clocks, the time is UTC in a `(UTC)` column, else UTC or local as the user chose (defaulting to UTC when any header is a UTC alias). Bare clocks are placed by the [placement rules](#resolve).

A Replace import replaces every flight and deletes all tracks.

### JSON export

`Csv.toJson`: an array of flight objects, which **cannot be imported**. Keys: `id`, `flightDate`, `flightNumber`, `airlineIata`, `airlineName`, `departureIata`, `arrivalIata`, `aircraftType`, `seatNumber`, `cabinClass`, `seatType`, `flightReason`, `notes`, `distance`, `depTimeUtc`, `arrTimeUtc`, `depTimeLocal`, `arrTimeLocal`, `actualDepTimeUtc`, `actualArrTimeUtc`, `takeoffTimeUtc`, `landingTimeUtc`, terminals, gates, runways, `baggageBelt`, `bookingReference`, `divertedTo`, `operatingAirline`, `operatingFlightNumber`, `price` and `priceCurrency` (the [total](#totals), or null and empty), `paymentBreakdown`, `purchaseDate` (the earliest payment date), `cancelled`, `scheduledTimesEstimated`, `connectionFlight`. UTC times are ISO instants or null; `…Local` holds waiting scheduled times as `yyyy-MM-dd HH:mm`. Escaping follows RFC 8259. Exports are named `arctern-export-<date>.csv`/`.json` and `arctern-backup-<date>.zip`.

## Full backup (ZIP)

### Layout

`util/Backup.kt`: a deflated ZIP with `arctern.json` (manifest), `flights.csv` (for spreadsheets, never read back), `tracks/<n>-<name>`, `airline-icons/<KEY>.<png|json|svg>` and `aircraft-photos/<aircraftId>.jpg`.

### Manifest fields

- `format`: `"arctern-backup"`, `"arctern-airline-icons"` for an icon pack, or `"arctern-seat-maps"` for a [seat map package](#seat-map-packages); `version`: 1; `app`: version name; `exported`: ISO UTC.
- `flights`: every `Flight` property by Kotlin name, times as epoch millis, nulls omitted. Missing fields take defaults; `id` and `flightDate` are required. `payments`: `[{amount, currency, method, adjustment, payee, item, date}]` (ids as in this backup; omitted when none); a flight from before 0.1.4 with `price` (and `priceCurrency`) gets that one `Ticket` payment, and its `purchaseDate` becomes the date of its payments without one.
- `paymentMethods` `[{id, name, type, defaultAdjustment, unit, pointValue, pointCurrency}]` (the last three for `Points`; a test build of 0.1.4 kept them apart, in a `points` list `[{id, name, unit, value, valueCurrency}]` that methods named by `points`, read into those methods), `payees` (the user's, not the built-in ones; one of type `Airline`, from that test build, is read as `[Ticket airline]`) `[{id, name, type}]` and `aircraft` `[{id, registration, model, typeCode, serialNumber, built, modeS, airline, airlineCode, operator, operatorCode, country, seats, photoCredit, photoFile, seatMapId}]` (since 0.1.4, `seats` and `seatMapId` since 0.1.5; `photoFile` is the photo's entry, when it has one; `seatMapId` only with a map).
- `seatMaps` (since 0.1.5): `[{id, airline, name, typeCode, wingShape: {sweep, trailing}, decks: [{deck: "main" | "upper", width, length, wing: [first, last], nose: {to, width}, tail: {from, width}, rows: [{row, cabin, y, size: [w, h], angle, facesBack, seats: "A3 B6 C9"}], facilities: [{kind, boxes: [[x, y, w, h], …]}], doors: [{side: "left" | "right", y, length}]}], marks: [{seat, marks: [key, …]}]}]` (since 0.1.6): `airline` and `name` only when set (60 characters at most), `typeCode` only when known (8 at most), `wingShape` (degrees) only when set, a deck's `wing` (its cells), `nose` and `tail` only when set (one that can't be read is left out), `facilities` and `doors` only with any, `marks` only with any; each of `rows` is seats of one row number alike in all but where they start across (`seats`: each one's letter and its first cell across), `angle` only when not 0, `facesBack` only when true. A map that breaks the [rules](#seat-map-tables) or has no seat is skipped; what it holds that can't be used (unknown kinds and marks, boxes that aren't four numbers, seats over others) is left out. One without `decks` is an [old map](#seat-maps), read as its version wrote it and put on the grid: `{wing: [first, last], upperWing, wingShape, tail and upperTail: {from: row | "back", line, width}, legroom: [{row, extra}], sections: [{cabin, rows: [first, last], seats: "ABC DEF", deck: "upper", halfBack: [block, …], angle, pairs}], places: [{deck, before: "front" | row | "back", lines: [{doors: "left" | "right" | "both"}]}], marks, facilities: [{kind, spots: ["14E" | {deck, before, line, across: [from, to]}]}]}`; one without `facilities` (as 0.1.5 wrote it) has its lines' `items: [{kind, across: [from, to]}]` and the kinds' keys among its seats' `marks` turned into facilities as in [5 → 6](#migrations) (items without `across` left out); one with `features: [{before, kind: "exit" | "galley" | "lavatory"}]` instead of `places` (as early 0.1.5 test builds wrote it, all on the main deck) gets a place of one line for each `before`: lavatories over the outer blocks of the row's section and a galley over the blocks between them, or across when there are none (with two blocks a lavatory over the first and a galley over the second; with one, the lavatory's line, then the galley's), exit doors in both walls of the first line (an empty line with exits alone). Seat map files are read the same way.
- `tracks`: `[{flightId, name, file}]`, for flights in the backup: the original file, or a regenerated GPX 1.1 without altitudes or times. Entry names keep the base name, replace `:*?"<>|` and control characters with `_`, are cut to 100 characters and fall back to `track.gpx`.
- `airlineIcons`: `[{airline, file}]`.
- `settings` (since 0.1.2): groups `appearance`, `units`, `card` and `online` with the preference keys above (`online` without `chosen`, and with `flighteraKey` only when there is a key), and `map` with `view` and `markerColor` (`#RRGGBB`). Missing or unknown values keep the current setting, a blank key too; an older backup's `style` and `lineColor` are ignored.

### Opening and validation

A file starting with `PK\x03\x04` is a ZIP; it is staged in `cacheDir/import-backup.zip` during the restore. Decompressed sizes are capped at `MAX_ENTRY_BYTES = 256 MiB` (manifest, each track) `MAX_ICON_BYTES = 1 MiB` (each icon) and `MAX_PHOTO_BYTES = 16 MiB` (each aircraft photo; a larger one is skipped). Rejected: unreadable ZIP, missing manifest or unknown format, manifest not JSON, `version` > 1 (newer app) or < 1, an icon pack without icons, a seat map package without a seat map file it lists, an oversized manifest or icon. Tracks of flights not in the backup, oversized or damaged tracks and missing files are skipped.

### Restore

Icons come first; then, for a backup, the edit history is cleared.

**Replace all** (also the welcome screen's restore): the backup's icons, if any, replace all the user's icons; flights are stored with their ids (the connection rule runs unless every flight has a `grouped` key) in one transaction with the backup's payment methods, payees, aircraft and seat maps, which replace the user's with their ids (a map without a type takes that of the first aircraft using it with one; a backup from before 0.1.4, without `paymentMethods` or `aircraft` keys in its manifest, has none: the user's are kept, and its prices are matched to them as on Add; aircraft with nothing but a registration go only once the photos are in), then the aircraft photos; all existing tracks and photos are deleted and `resolvePendingTimes` runs; the conflict queue is cleared; settings are applied; each track with at least 2 points is saved and re-measured.

**Add:** icons only for airlines without one; flights through [`importNow`](#import-merging-and-conflicts), their payments matched to the user's methods and payees first (`FlightRepository.adopt`); each aircraft fills in what the user's with its registration lacks (one is made when there is none), its photo and seat map only where the user's has none (a map shared in the backup stays shared); every map of the backup is added, one the user has already (the same but for its id) not again, aircraft taking it using the user's; settings are not applied.

### Icon packs

Same ZIP and manifest, `format: "arctern-airline-icons"`; only icons are read, several keys may share a file. Add fills airlines without icons; Replace swaps all the user's icons and touches nothing else. Damaged, oversized or invalid-key icons are skipped.

### Seat map packages

Same ZIP and manifest, `format: "arctern-seat-maps"`, with `seatMaps: [{file}]` naming its entries (each once; one it lacks is left out), each a [seat map file](#seat-maps) read as one shared from the app (at most 1 MiB, the format and version checked, a map without an airline or type taking the file's); nothing else is read. The import dialog counts the files and offers Add or Replace matching; flights, icons, settings and the edit history stay. Each map, in the package's order, named as in its file (without a name, as a new map would be), is added unless one of the user's maps has its airline and name (case and spaces around them aside, `SeatMaps.withName`): then the user's stays as it is when the two are the same in all but their names' case (`SeatMaps.planPack`), else, with Replace matching, it is replaced with the package's (keeping its id, airline and name, and its type when the package's has none; the aircraft using it use the package's, their seats per cabin set to its counts), else it is kept. A file that can't be read or isn't a seat map, a map without a seat and a second map of a name the package already added or matched are left out and counted. The maps are saved in one transaction, a sheet counting them as they are; then the message says how many were added and replaced, how many of the user's were the same already or kept, and how many couldn't be used.

## Airline icons

### Bundled icons

`assets/airline-icons.json` (`util/AirlineIcons.kt`), built by `build_icons.py` from public-domain Wikimedia Commons SVGs: `{"version":1,"icons":[{icao, iata, name, w, h, paths:[{d, fill?, stroke?, strokeWidth?, evenOdd?}], lettering?, dark?, from?, to?}]}`. `dark` (plain, disc, ink) overrides the dark-theme look; `from`/`to` (inclusive/exclusive) date icons for codes that changed hands. Lookup is by ICAO code, else IATA; an icon dated for the flight wins over an undated one; the user's icon wins over both.

### User icons

`filesDir/airline-icons/<KEY>.<png|json|svg>`, `KEY` the ICAO code, else IATA, upper-cased, 2–4 of A–Z/0–9; one file per key. A picked SVG (≤ 2 MiB) is kept as is. Other images (≤ 20 MiB) become PNG: centre square ≤ 192 px when the aspect ratio is < 1.25, else up to 4:1 wide and 192 px tall, never enlarged. Vector `.json` icons come only from packs.

### Drawing

An icon of one colour whose contrast with the card surface is below 1.5 is drawn in the text colour. In the dark theme, an icon with such a low-contrast colour (for a user icon, ≥ 20 % of its pixels) goes on a disc of the text colour; a bundled icon's `dark` value overrides this. Cards use short names from `airline-short-names.json`.

## Tracks (GPX/KML)

### Parsing

`util/Tracks.kt`: a SAX parser with external entities and DOCTYPE disabled; any error gives no points. The first source found is used: GPX `trkpt`, GPX `rtept`, KML `gx:Track` (`gx:coord` paired with `<when>` by index), KML `LineString`/`LinearRing` coordinates, KML Point placemarks with `<when>`. Points outside valid latitude/longitude and consecutive duplicates are dropped; a time without zone is ignored.

### Analysis

`util/TrackAnalysis.kt`, on timed points (at least 3):
- A segment is fast at ≥ `FLYING_MPS` (60 m/s). Takeoff: the start of the first fast segment followed by a fast one (or last), unless it is the first point. Landing: the end of the last fast segment preceded by a fast one, unless it is the last point.
- A stop is a run within `STANDING_RADIUS_M` (30 m) of its first point for at least `MIN_STAND_MS` (60 s). Without map data, gate-out is the last time at the first stop (not after takeoff), gate-in mirrored (not before landing).

With OpenStreetMap data, a stop is TAXIING within 35 m of a taxiway or taxilane centre line, or 60 m of a holding position or runway centre line; GATE within 60 m of a `parking_position`, inside an apron or within 150 m of a `gate` (first match wins). Gate-out is the end of the last GATE stop before takeoff, gate-in the start of the first after landing; failing that, a track starting at a GATE leaves it when last beyond 30 m of its start before takeoff, and one ending at a GATE arrives when its final run within `ARRIVED_RADIUS_M` (15 m) begins.

A runway is the nearest runway way (≥ 2 nodes, a `ref`) within 1.5 km whose centre line is within 20° of the bearing or its reciprocal; the end whose number × 10° is closest to the bearing is chosen. A gate is the nearest `gate` ref within 150 m, else "Stand <ref>" of a `parking_position` within 75 m.

### Attaching a track

1. Files over 32 MiB are refused; fewer than 2 points save nothing. `trackDistance` is set.
2. Times are used only if the track fits the flight: takeoff (or the first stop's end), if any, within 18 h of `depUtc`, else of 12:00 on the flight date.
3. With the `osm` service on, each end within 15 km of its (date-aware) airport is looked up: the last 6 stops before takeoff and the first point, or the first 6 after landing and the last point, sending only those within 6 km of the airport.
4. Empty time, runway and gate fields are filled. Set fields that differ (times by more than 3 minutes, text ignoring case) are proposed for review; a time waiting for its zone is left alone.
5. Track and flight are saved as one edit-history step.

### Distance in the air and the one-time re-measure

`Tracks.airLengthKm` sums `geodesicKm` over the timed points between takeoff and landing (an open end when one is missing), or over the whole track when it has fewer than 3 timed points or the result is 0.

`measureTracksInTheAir` re-measures, once, tracks attached before 0.1.2 that kept their original file, re-enriching flights whose length changed; the `tracksInTheAir` flag is set after the loop. Restored tracks are always re-measured.

## Online services

All network use is optional and controlled by `util/Online.kt`: the switches `tiles`, `osm`, `rates`, `photos`, `adsbdb` and `flightera`, all off by default; the welcome screen sets all of them (the chosen ones on, the rest off) but offers no `flightera`, which needs the user's key. `adsbdb` and `flightera` both look aircraft up, so turning one on turns the other off. `photos`, `adsbdb` and `flightera` name themselves `Arctern (+https://github.com/u8cat/arctern)`, the contact Planespotters asks for; each is asked only when the user opens or asks for something, and a server that answers 429 is asked once more after its `Retry-After` (1–5 s).

| Service | When and what | Hosts |
|---|---|---|
| `tiles` | Map detail from zoom 5 on the globe and maps ([Maps and globe](#maps-and-globe)); off, MapLibre is told it has no network (`MapLibre.setConnected(false)`) and requests nothing. Requests reveal the area viewed; MapLibre's User-Agent. | `tiles.openfreemap.org` |
| `osm` | [Attaching a track](#attaching-a-track): POST `data=` `[out:json][timeout:25];(way["aeroway"="runway"](around:3000,LAT,LON); node["aeroway"~"^(gate\|parking_position\|holding_position)$"](around:250,…); way["aeroway"~"^(parking_position\|taxiway\|taxilane\|apron\|runway)$"](around:250,…);…);out geom;` for each point. Only coordinates are sent (6 decimals). User-Agent `Arctern (Android flight logbook)`; timeouts 15 s connect, 30 s read. Only the resulting fields are kept. | `overpass-api.de/api/interpreter`, then `maps.vk.com/osm/tools/overpass/api/interpreter`, each tried twice 3 s apart; 429, 502–504 or a network error retries, other errors move on |
| `photos` | An aircraft page without the user's photo: GET `/pub/photos/reg/<registration>`, then the first photo's larger thumbnail from the address given ([Aircraft page](#aircraft-page)). | `api.planespotters.net`, images from the host its answer names |
| `adsbdb` | Looking an aircraft up: GET `/v0/aircraft/<registration>`. | `api.adsbdb.com` |
| `flightera` | With the user's key as `X-Api-Key`: looking an aircraft up, GET `/dapi/v1/aircraft/info?reg=`; updating a flight, GET `/dapi/v1/flight/info?flnr=&date=` with its flight number and `flightDate` ([Flightera updates](#flightera-updates)). Each answer costs the user a credit. | `www.flightera.net` |
| `rates` | Stats with a currency set and stale rates: GET `/v2/rates.csv?from=1999-01-01&group=month&base=USD&quotes=<48 codes>`, the same for everyone; User-Agent as for `osm`; timeouts 15 s and 60 s. Saved only if it parses; used when it reaches a later month than the rates the app comes with. | `api.frankfurter.dev` |

Outside these switches: a **Replace all** restore applies the backup's `online` settings (on the welcome screen, without asking), the consent coming from the user's earlier backup; Android's Auto Backup (`allowBackup="true"`, no rules) may copy app data except `cacheDir` and `noBackupFilesDir` per device settings; links and Share act only when tapped. There is no other HTTP client than MapLibre's.

### Flightera updates

A flight's update asks for its flight number (spaces removed) on its `flightDate`, the local departure date Flightera files flights under, and takes the leg between the flight's airports; without one, nothing is changed. Takeoff and landing are Flightera's measured times, else its actual times when not marked as estimates (they are runway times, and an actual arrival isn't used for a diverted or returned flight); gate times are left out when their quality is `rough`. A terminal given as `Name(T2)` is `T2`; a gate that is really a terminal (`T2`, `Terminal …`, or the terminal itself) is dropped. A time waiting for its zone and a known aircraft type are left alone. When Flightera answers under another number than the user's, the flight was a codeshare: Flightera's number and airline become the operating ones. Cancellation and diversion are only reported, never set.

Then, as for a [track](#attaching-a-track): empty values are filled in and saved as one edit-history step, with `Flightera` added to the data source; values that differ (times by more than 3 minutes, text by the [import rules](#import-merging-and-conflicts)) are proposed for review. Flightera's errors are told in words: no key, a key refused (401, 403), credits used up (402), busy (429), a date outside the plan (400 `date_out_of_range`; a free key covers 7 days back), no such flight (404 or an empty answer).

## Maps and globe

**Engine.** MapLibre Native (`ui/map/`): one `MapView` per map, following the screen's lifecycle; the details map draws into a texture and ignores touches. The Map tab's map draws into a see-through texture over a backdrop of space (`SpaceBackdrop`) with the real stars to magnitude 6.5 (`map/stars.bin`). Each is placed for the current time (Greenwich mean sidereal time) straight on beyond the globe as MapLibre's camera sees it (looking along −c from above the place it faces, north up turned by the bearing, a 36.87° high lens), so they move with the globe as a real sky would; zooming leaves them still. Size `1.85 − 0.22·mag` dp (0.5–2.4), opacity `1 − (mag + 1.5)/9.5` (at least 0.18). Switching between light and dark restyles the map and keeps its view. The style comes from `MapStyle.build(palette, globe)`: light or dark by the app theme, `"projection":{"type":"globe"}` for the globe. Sources: `world` (`pmtiles://asset://map/world.pmtiles`: Protomaps' basemap, schema 4, zoom 0–4, overzoomed beyond), `openfreemap` (`https://tiles.openfreemap.org/planet`, OpenMapTiles schema; its layers start at zoom 5, so nothing is fetched below), and GeoJSON `routes`, `airports`, `path`, `track` that the screens fill. Glyphs: `asset://map/fonts/{fontstack}/{range}.pbf`.

**Layers.** The world map's water fades out from zoom 6 to 8, where its coastline is too coarse, and its borders end at 6, where OpenFreeMap's take over; routes are sorted by band, so the most flown are on top, and airport codes by flights. A label is `name:en`, else `name:latin`, else `name`; where the name shown has Protomaps' pre-shaped Devanagari form (`pgf:` + the field), that, in `NotoSansDevanagari-Regular-v1`. A local name uses Regular, which holds every bundled script. Chinese, Japanese and Korean are drawn with the phone's font (`localIdeographFontFamily`).

**Map tab** (`ui/screens/MapScreen.kt`). Globe or flat map (`view`), with one line per airport pair of the non-cancelled flights, coloured as below: its great circle in pieces of at most 1°, cut at ±180°. Dots: radius `2.5 + min(√flights, 4)·0.6` dp (×0.75 over 50 airports, ×0.55 over 150), ×1.5 by zoom 8. First view, once the map has its size: the globe turned to the airports' middle on the sphere (latitude within ±35°, zoom from `MapCamera.globe` held to 1–4); the flat map around all airports (`MapCamera.flat`), the short way across the date line. A tap within 22 dp of an airport, or 11 dp of a route, opens it.

**Flight details** (`RouteMapCard`). View (`MapCamera.flight`, 28 dp margin, zoom ≤ 9): around the circle and the track if they fit at zoom ≥ 0, else without the circle's points nearest a pole, as few as needed, so both airports and the track always show. Placed again for each flight shown. The flat map is 512 dp wide at zoom 0, doubling per zoom, in Web Mercator (latitudes within ±85.05°).

**Route colours** (`util/RouteColors.kt`) follow Flightradar24: by the pair's flights that have left ([`departedBy`](#derived-values)), either way: 1 `#F89800`, 2 `#E90000`, 3–4 `#C6005D`, 5–6 `#BF00B9`, 7–8 `#9000BA`, 9–10 `#000B97`, 11+ `#000000`; a pair with only upcoming flights is gray (`#8E98A6`). On dark maps the colours are lighter so they stay in sight, the most flown brightest: `#FFA00D`, `#FF3B30`, `#F2357F`, `#E046DA`, `#B060FF`, `#5C6CFF`, `#9FB4FF`, upcoming white (`#FFFFFF`). Width `1.2 + max(band, 1)·0.35` dp; opacity `0.9·√(60/routes)`, 0.35–0.9, alike for all lines.

**Offline.** Without `tiles`, the maps show the bundled world map and what MapLibre's ambient cache holds of what was viewed (its default, 50 MB). The world map and fonts come with the app, from the arctern-data submodule ([Build](#build-tests-and-ci)). At the first start of 0.1.3, `OldMapCache` deletes what the earlier osmdroid map left in the app's storage (its tile folders and `<packageName>_preferences`; flag `osmdroidRemoved`).

## Known issues

- **The flight form isn't kept when Android ends the app in the background.** Its fields live only while the app runs (`remember`, not `rememberSaveable`), and the activity handles rotation and dark mode itself but not other changes (font size, language, screen size, split screen). A half-filled form is lost when Android ends the app to free memory while the user is in another app, or recreates it after such a change; the user is back at My Flights.
- **A waiting time changed in the form is read in the form's one mode.** A flight can hold both a UTC time whose airport offset is unknown and a local time still waiting for its airport's zone; the form then types every time in UTC. Times left as they were keep what they held, but a waiting local time the user changes is read as UTC.

## Build, tests and CI

**Toolchain.** Gradle 8.13, Android Gradle Plugin 8.11.1, KSP 2.2.21-2.0.5. From `android-app/`: `./gradlew build` (APKs, lint, tests), `assembleDebug`, `testDebugUnitTest`. Lint errors fail `build`. Release builds are signed with the key in `keystore.properties` at the repository root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`; not in git); without it a release build fails. Release builds leave out unused code and resources (R8, `proguard-rules.pro`) but keep all names (`-dontobfuscate`), so stack traces need no mapping file. Native code ships for `arm64-v8a`, `armeabi-v7a` and `x86_64` (not 32-bit x86), compressed in the APK (`useLegacyPackaging`): one APK serves every phone, so this keeps both the download and the installed size smaller.

**Map data.** From the arctern-data repository, a git submodule at `data/` (`github.com/u8cat/arctern-data`, at the commit this repository records; `git clone --recurse-submodules`, or `git submodule update --init` in a clone), whose scripts fetch it from its sources as the task classes in `build.gradle.kts` say; the build checks each file and copies it into `build/generated/assets/`, again when the submodule's file changes, and without the submodule fails, saying how to get it. Nothing is downloaded while building. `fetchWorldMap` takes `world-map/world.pmtiles`, zoom 0–4 cut out of the newest Protomaps build with schema 4 (`build.protomaps.com/<date>.pmtiles`, by HTTP range requests), and checks its zoom levels and schema; `fetchMapFonts` takes glyph ranges from `map-fonts/`, copies of `protomaps/basemaps-assets` at a fixed commit, each checked against its SHA-256: Noto Sans Regular (Latin, Greek, Cyrillic, Hebrew, Arabic with its presentation forms, Devanagari, Thai, punctuation), Medium (Latin) and the pre-shaped Devanagari font; `fetchStars` takes `stars/stars.bin` as `map/stars.bin`, made from the HYG database v4.4 (`hyg_v44.csv.gz`, Git LFS on Codeberg) at a fixed commit, checked by SHA-256: the stars to magnitude 6.5, as a count (Int32), then each star, brightest first, as a direction (3 × Float32, equatorial, J2000) and magnitude (Int16, hundredths), little-endian; it checks that layout and the magnitude limit. The star file is CC BY-SA 4.0, like HYG. `fetchExchangeRates` takes the [rates](#spending) the app comes with, `exchange-rates/monthly.csv`, as `rates/monthly.csv`, after checking its header and size. The rates file is CC BY-SA 4.0, like the TRM in it.

**Licences.** The AboutLibraries plugin lists the libraries the app ships, direct and indirect (BOMs left out), into `R.raw.aboutlibraries` on every build, offline; Settings → Legal information shows them by owner (three or more under one licence share a row), with licence texts from `assets/licenses` (`Legal.libraries`). Strict mode stops the build on a licence other than Apache 2.0, public domain (CC0-1.0, Unlicense) or MapLibre's BSD 2-Clause. Works the list can't see (Flybook, `desugar_jdk_libs`) and the data are listed by hand. Public-domain data (OurAirports, Wikidata, BTS, Wikimedia Commons logos, the Federal Reserve Board's and U.S. Treasury's exchange rates) needs no notice and gets none in the app.

**Tests.** JVM unit tests in `android-app/app/src/test/` cover the logic without UI. Test data is made up: never put real flights of the app's users into tests or code.

**CI.** `.github/workflows/build.yml` runs on pushes to `main`, pull requests and by hand: Temurin JDK 21, `./gradlew assembleDebug lintDebug testDebugUnitTest`, and upload of the debug APK and reports. It has no signing key, so it builds no release APK.
