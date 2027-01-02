package pl.u8cat.arctern.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Ignore
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "flights",
    foreignKeys = [ForeignKey(entity = Aircraft::class, parentColumns = ["id"], childColumns = ["aircraftId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("aircraftId")],
)
data class Flight @Ignore constructor(
    @PrimaryKey val id: String,
    // The flight's date as flight trackers show it: the local date of the scheduled departure, as epoch millis of that
    // date's UTC midnight. The same in local and UTC time mode, so statistics by date don't move with the setting;
    // "+1"/"−1" day markers count from it.
    val flightDate: Long,
    val flightNumber: String = "",
    val airlineIata: String = "",
    val airlineIcao: String = "",
    val airlineName: String = "",
    val departureIata: String = "",
    val departureIcao: String = "",
    val departureName: String = "",
    val departureCity: String = "",
    val departureCountry: String = "",
    val arrivalIata: String = "",
    val arrivalIcao: String = "",
    val arrivalName: String = "",
    val arrivalCity: String = "",
    val arrivalCountry: String = "",
    val aircraftType: String = "",
    val aircraftName: String = "",
    val registration: String = "",
    val seatNumber: String = "",
    val cabinClass: String = "",
    val seatType: String = "",     // "Window" / "Middle" / "Aisle" (added in DB v2)
    val flightReason: String = "", // "Leisure" / "Business" / "Crew" / "Other" (added in DB v2)
    val notes: String = "",
    // Local times not yet converted to UTC because the airport's time zone is unknown (-1 = none). FlightTimes.resolve
    // converts them into depUtc/arrUtc as soon as the zone is known. The scheduled departure's date is depLocalDate
    // (null: the flight date); the scheduled arrival's is arrLocalDate (null: the first such time after the departure).
    val depHour: Int = -1,
    val depMinute: Int = -1,
    val arrHour: Int = -1,
    val arrMinute: Int = -1,
    // Departure/arrival instants in UTC, epoch millis (null = unknown), and the airport's UTC offset at that instant in
    // minutes (null = time zone unknown). Added in DB v2.
    val depUtc: Long? = null,
    val arrUtc: Long? = null,
    val depUtcOffset: Int? = null,
    val arrUtcOffset: Int? = null,
    val durationMinutes: Int = 0,
    val distance: Double = 0.0,
    val confirmed: Boolean = false, // the user confirmed the data is accurate, which silences ⚠️ warnings (DB v2)
    // DB v2. depUtc/arrUtc above are the SCHEDULED times. Actual gate times and takeoff/landing work the same way:
    // UTC instants, or while the airport's time zone is unknown the local date and time (…Local: the wall clock as
    // epoch millis, written as if it were UTC); they share depUtcOffset/arrUtcOffset. Duration, statistics and checks
    // use actual times when known.
    val actualDepUtc: Long? = null,
    val actualArrUtc: Long? = null,
    val takeoffUtc: Long? = null,
    val landingUtc: Long? = null,
    val actualDepLocal: Long? = null,
    val actualArrLocal: Long? = null,
    val takeoffLocal: Long? = null,
    val landingLocal: Long? = null,
    val depTerminal: String = "",
    val depGate: String = "",
    val depRunway: String = "",
    val arrTerminal: String = "",
    val arrGate: String = "",
    val arrRunway: String = "",
    val baggageBelt: String = "",
    val bookingReference: String = "",
    val cancelled: Boolean = false,       // not flown: kept in the list, left out of statistics, map and checks
    val divertedTo: String = "",          // code of the airport it landed at instead
    val operatingAirlineCode: String = "", // codeshare: the carrier that flew it…
    val operatingAirlineName: String = "",
    val operatingFlightNumber: String = "", // …and its flight number
    val trackDistance: Double? = null,    // km along an attached GPX/KML track (FlightTrack); replaces the airport distance
    val scheduledEstimated: Boolean = false, // the scheduled times are estimates (e.g. old flights logged from memory)
    // Local date of the scheduled arrival while its clock (arrHour/arrMinute) waits for the airport's time zone, as
    // UTC-midnight millis like flightDate; null otherwise, or when not given (then the first such time after departure).
    val arrLocalDate: Long? = null,
    // DB v2: a connection — this flight continues the trip of the flight before it (see util/Groups); that first
    // flight carries the trip's price and booking reference.
    val grouped: Boolean = false,
    // DB v3: where the flight's data came from (trackers, receipts, photos…), kept apart from the user's notes and shown
    // only on request (the details' menu, "View data source").
    val dataSource: String = "",
    // DB v3: local date of the scheduled departure while its clock (depHour/depMinute) waits for the airport's time zone,
    // when it isn't the flight date: the flight date is an anchor the user and the airline give, and each time has its
    // own date around it. UTC-midnight millis like flightDate; null: on the flight date.
    val depLocalDate: Long? = null,
    // DB v4: the aircraft flown ([Aircraft]), linked by the registration when saved (FlightRepository).
    val aircraftId: Long? = null,
    // DB v7: durationMinutes is an estimate the app made (from the distance, or from two clocks while a time zone is
    // unknown), worked out again when what it follows from changes; false for one given (typed, or a file's) or
    // measured, which an estimate never replaces (Enricher).
    val durationEstimated: Boolean = false,
    // DB v4: how the price was paid, in order (table `prices`, read and written with the flight by FlightRepository); a
    // trip's payments are on its first flight. Replaces the single price and currency of earlier versions.
    @Ignore val payments: List<Payment> = emptyList(),
) {
    /**
     * For Room, which reads the columns: every property but [payments], which FlightRepository fills in from the
     * `prices` table. (Room can't use the primary constructor, as [payments] is no column.)
     */
    constructor(
        id: String,
        flightDate: Long,
        flightNumber: String,
        airlineIata: String,
        airlineIcao: String,
        airlineName: String,
        departureIata: String,
        departureIcao: String,
        departureName: String,
        departureCity: String,
        departureCountry: String,
        arrivalIata: String,
        arrivalIcao: String,
        arrivalName: String,
        arrivalCity: String,
        arrivalCountry: String,
        aircraftType: String,
        aircraftName: String,
        registration: String,
        seatNumber: String,
        cabinClass: String,
        seatType: String,
        flightReason: String,
        notes: String,
        depHour: Int,
        depMinute: Int,
        arrHour: Int,
        arrMinute: Int,
        depUtc: Long?,
        arrUtc: Long?,
        depUtcOffset: Int?,
        arrUtcOffset: Int?,
        durationMinutes: Int,
        distance: Double,
        confirmed: Boolean,
        actualDepUtc: Long?,
        actualArrUtc: Long?,
        takeoffUtc: Long?,
        landingUtc: Long?,
        actualDepLocal: Long?,
        actualArrLocal: Long?,
        takeoffLocal: Long?,
        landingLocal: Long?,
        depTerminal: String,
        depGate: String,
        depRunway: String,
        arrTerminal: String,
        arrGate: String,
        arrRunway: String,
        baggageBelt: String,
        bookingReference: String,
        cancelled: Boolean,
        divertedTo: String,
        operatingAirlineCode: String,
        operatingAirlineName: String,
        operatingFlightNumber: String,
        trackDistance: Double?,
        scheduledEstimated: Boolean,
        arrLocalDate: Long?,
        grouped: Boolean,
        dataSource: String,
        depLocalDate: Long?,
        aircraftId: Long?,
        durationEstimated: Boolean,
    ) : this(
        id, flightDate, flightNumber, airlineIata, airlineIcao, airlineName, departureIata, departureIcao, departureName, departureCity, departureCountry, arrivalIata, arrivalIcao, arrivalName, arrivalCity, arrivalCountry, aircraftType, aircraftName, registration, seatNumber, cabinClass, seatType, flightReason, notes, depHour, depMinute, arrHour, arrMinute, depUtc, arrUtc, depUtcOffset, arrUtcOffset, durationMinutes, distance, confirmed, actualDepUtc, actualArrUtc, takeoffUtc, landingUtc, actualDepLocal, actualArrLocal, takeoffLocal, landingLocal, depTerminal, depGate, depRunway, arrTerminal, arrGate, arrRunway, baggageBelt, bookingReference, cancelled, divertedTo, operatingAirlineCode, operatingAirlineName, operatingFlightNumber, trackDistance, scheduledEstimated, arrLocalDate, grouped, dataSource, depLocalDate, aircraftId, durationEstimated,
        emptyList(),
    )
}
