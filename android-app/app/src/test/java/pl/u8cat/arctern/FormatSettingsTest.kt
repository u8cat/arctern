package pl.u8cat.arctern

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.util.ClockStyle
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.DateStyle
import pl.u8cat.arctern.util.DistanceUnit
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.NumberStyle
import pl.u8cat.arctern.util.SpeedUnit
import pl.u8cat.arctern.util.TimeMode
import pl.u8cat.arctern.util.Units
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Settings → Format & Units: how dates, the clock and numbers are written on screen; files keep fixed formats. */
class FormatSettingsTest {
    private val saturday = LocalDate.of(2026, 3, 14).toEpochDay() * 86_400_000L
    private var locale: Locale = Locale.getDefault()

    @Before
    fun englishPhone() {
        locale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After
    fun reset() {
        Units.dates = DateStyle.MONTH_DAY_YEAR
        Units.clock = ClockStyle.H24
        Units.numbers = NumberStyle.COMMA_POINT
        Units.currency = ""
        Locale.setDefault(locale)
    }

    @Test
    fun theFirstLaunch_picksTheStylesNearestThePhones() {
        assertEquals(DateStyle.MONTH_DAY_YEAR, DateStyle.of(Locale.US))
        assertEquals(DateStyle.DAY_MONTH_YEAR, DateStyle.of(Locale.UK))
        assertEquals(DateStyle.DAY_DOT, DateStyle.of(Locale.GERMANY))
        assertEquals(DateStyle.ISO, DateStyle.of(Locale.CHINA))
        assertEquals(NumberStyle.COMMA_POINT, NumberStyle.of(Locale.US))
        assertEquals(NumberStyle.POINT_COMMA, NumberStyle.of(Locale.GERMANY))
        assertEquals(NumberStyle.SPACE_COMMA, NumberStyle.of(Locale.FRANCE))
        assertEquals(NumberStyle.APOSTROPHE_POINT, NumberStyle.of(Locale.forLanguageTag("de-CH")))
    }

    @Test
    fun aPhone_suggestsEverySetting_fromItsRegionClockAndTimeZone() {
        val us = Units.suggested(Locale.US, uses24Hour = false, autoTimeZone = true, zone = ZoneId.of("America/New_York"))
        assertEquals(
            Units.Suggested(DistanceUnit.MI, SpeedUnit.MPH, TimeMode.LOCAL, "USD", DateStyle.MONTH_DAY_YEAR, ClockStyle.H12, NumberStyle.COMMA_POINT),
            us,
        )
        val german = Units.suggested(Locale.GERMANY, uses24Hour = true, autoTimeZone = true, zone = ZoneId.of("Europe/Berlin"))
        assertEquals(
            Units.Suggested(DistanceUnit.KM, SpeedUnit.KMH, TimeMode.LOCAL, "EUR", DateStyle.DAY_DOT, ClockStyle.H24, NumberStyle.POINT_COMMA),
            german,
        )
        // UTC only for a phone whose time zone is set by hand to UTC.
        assertEquals(TimeMode.UTC, Units.suggested(Locale.UK, true, autoTimeZone = false, zone = ZoneId.of("UTC")).time)
        assertEquals(TimeMode.UTC, Units.suggested(Locale.UK, true, autoTimeZone = false, zone = ZoneId.of("Etc/UTC")).time)
        assertEquals(TimeMode.LOCAL, Units.suggested(Locale.UK, true, autoTimeZone = true, zone = ZoneId.of("UTC")).time)
        assertEquals(TimeMode.LOCAL, Units.suggested(Locale.UK, true, autoTimeZone = false, zone = ZoneId.of("Europe/London")).time)
        assertEquals("", Units.suggested(Locale.ENGLISH, true, true, ZoneId.of("UTC")).currency) // a language without a region
    }

    @Test
    fun dates_followTheChosenStyle() {
        assertEquals("Mar 14, 2026", Format.date(saturday))
        Units.dates = DateStyle.DAY_MONTH_YEAR
        assertEquals("14 Mar 2026", Format.date(saturday))
        assertEquals("Sat 14 Mar 2026", Format.dateWithWeekday(saturday))
        Units.dates = DateStyle.ISO
        assertEquals("2026-03-14", Format.date(saturday))
        Units.dates = DateStyle.DAY_DOT
        assertEquals("Sat 14.03.2026", Format.dateWithWeekday(saturday))
    }

    @Test
    fun theClock_is24Or12Hour_andKeptValuesStay24Hour() {
        Units.clock = ClockStyle.H12
        assertEquals("1:05 PM", Format.time(13, 5))
        assertEquals("12:30 AM", Format.time(0, 30))
        assertEquals("12:00 PM", Format.time(12, 0))
        assertEquals("13:05", Format.clock24(13, 5)) // what the edit form keeps
        Units.clock = ClockStyle.H24
        assertEquals("13:05", Format.time(13, 5))
    }

    @Test
    fun numbers_followTheChosenStyle() {
        Units.numbers = NumberStyle.POINT_COMMA
        assertEquals("1.234 ⁠km", Format.distance(1234.0))
        assertEquals("1.234,5", Format.sampleNumber(Units.numbers))
        Units.numbers = NumberStyle.COMMA_POINT
        assertEquals("1,234 ⁠km", Format.distance(1234.0))
    }

    @Test
    fun theSettings_goIntoABackup_andComeBackFromIt() {
        Units.dates = DateStyle.DAY_DOT
        Units.clock = ClockStyle.H12
        Units.currency = "CHF"
        val saved = Units.toJson()
        assertEquals(setOf("distance", "speed", "time", "currency", "dates", "clock", "numbers"), saved.keys().asSequence().toSet())
        Units.dates = DateStyle.ISO
        Units.clock = ClockStyle.H24
        Units.currency = ""
        Units.fromJson(saved)
        assertEquals(DateStyle.DAY_DOT, Units.dates)
        assertEquals(ClockStyle.H12, Units.clock)
        assertEquals("CHF", Units.currency)
        // From a damaged or newer backup: unknown values and missing ones leave the setting as it is.
        Units.fromJson(JSONObject().put("dates", "LUNAR").put("currency", "euros").put("clock", 24))
        assertEquals(DateStyle.DAY_DOT, Units.dates)
        assertEquals(ClockStyle.H12, Units.clock)
        assertEquals("CHF", Units.currency)
        Units.fromJson(JSONObject().put("currency", "")) // none, chosen on purpose
        assertEquals("", Units.currency)
    }

    @Test
    fun files_keepTheirFixedFormats_whateverTheSettings() {
        val f = Flight(id = "1", flightDate = saturday, departureIata = "FRA", arrivalIata = "JFK", distance = 1234.0,
            depUtc = Instant.parse("2026-03-14T13:05:00Z").toEpochMilli())
        val plain = Csv.serialize(listOf(f))
        Units.dates = DateStyle.DAY_DOT
        Units.clock = ClockStyle.H12
        Units.numbers = NumberStyle.POINT_COMMA
        val csv = Csv.serialize(listOf(f))
        assertEquals(plain, csv)
        assertTrue(csv.contains("2026-03-14") && csv.contains("13:05") && csv.contains(",1234,"))
        assertFalse(csv.contains("PM") || csv.contains("14.03.2026"))
    }
}
