package pl.u8cat.arctern

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.Payee
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.PaymentMethod
import pl.u8cat.arctern.ui.screens.age
import pl.u8cat.arctern.ui.screens.toPayment
import pl.u8cat.arctern.ui.screens.PaymentDraft
import pl.u8cat.arctern.ui.screens.builtText
import pl.u8cat.arctern.ui.screens.paymentPickerStart
import pl.u8cat.arctern.ui.screens.payeeLabel
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.ExchangeRates
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Money
import pl.u8cat.arctern.util.NumberStyle
import pl.u8cat.arctern.util.Payments
import pl.u8cat.arctern.util.Units
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PaymentsTest {
    private val book = PaymentBook(
        methods = listOf(
            PaymentMethod(1, "Visa", PaymentMethod.Type.CREDIT_CARD, -0.01),
            PaymentMethod(2, "Mastercard", PaymentMethod.Type.CREDIT_CARD, 0.03),
            PaymentMethod(3, "Flying Blue", PaymentMethod.Type.POINTS, unit = "miles", pointValue = 0.01, pointCurrency = "USD"),
            PaymentMethod(4, "Avios", PaymentMethod.Type.POINTS, unit = "Avios"),
        ),
        payees = Payee.BUILT_IN + listOf(Payee(3, "Trip.com", Payee.Type.OTA), Payee(4, "City Travel", Payee.Type.TRAVEL_AGENT)),
    )

    // Units of each currency per USD: March and April 2026.
    private val rates = ExchangeRates.parse(
        "date,base,quote,rate\n2026-03-01,USD,EUR,0.9\n2026-03-01,USD,CNY,7.2\n2026-04-01,USD,EUR,0.8\n2026-04-01,USD,CNY,7.0\n"
    )!!

    private fun day(iso: String) = Format.parseIso(iso)!!

    private val flight = Flight(
        id = "f", flightDate = day("2026-03-20"), airlineName = "Air France", operatingAirlineName = "KLM",
        departureIata = "CDG", arrivalIata = "AMS",
    )

    @Before
    fun numbers() {
        Units.numbers = NumberStyle.COMMA_POINT
    }

    @Test
    fun aPayment_costsItsAmountWithItsFeeOrCashback() {
        val f = flight.copy(payments = listOf(Payment(100.0, "EUR", 2, 0.03), Payment(50.0, "EUR", 1, -0.01)))
        val total = Money.total(f, book, rates)!!
        assertEquals(152.5, total.amount!!, 1e-9)
        assertEquals("EUR", total.currency)
        assertEquals("EUR 152.50", Payments.format(total))
    }

    @Test
    fun aPaymentOpenedAndSavedUnchanged_keepsItsAmount_inEveryNumberStyle() {
        // 12.345 KWD written into the form as "12.345" read back as 12,345 in the 1.234,5 style.
        val payments = listOf(Payment(12.345, "KWD", adjustment = 0.025), Payment(1234.5, "EUR"), Payment(-80.0, "USD"), Payment(0.5, "GBP"))
        for (style in NumberStyle.entries) {
            Units.numbers = style
            for (p in payments) assertEquals("$style", p, PaymentDraft.of(p).toPayment(PaymentBook()))
        }
        Units.numbers = NumberStyle.POINT_COMMA
        assertEquals("12,345", PaymentDraft.of(payments[0]).amount)
        assertEquals("2,5", PaymentDraft.of(payments[0]).adjustment)
        assertEquals("+2,5\u2006\u2060%", Payments.percentShown(0.025)) // as the screen shows it
        assertEquals("+2.5%", Payments.percent(0.025)) // as files write it, in any style
    }

    @Test
    fun boughtOn_isTheFirstPaymentsDate_notARefunds() {
        val paid = Payment(100.0, "EUR", date = day("2026-02-01"))
        val refund = Payment(-30.0, "EUR", date = day("2026-03-25")) // after the flight
        assertEquals(day("2026-02-01"), Payments.boughtOn(listOf(refund, paid)))
        assertNull(Payments.boughtOn(listOf(refund, paid.copy(date = null)))) // only the refund dated: not known
        assertEquals(day("2026-01-10"), Payments.boughtOn(listOf(refund.copy(date = day("2026-01-10"), amount = 0.0), paid))) // free, but paid then
    }

    @Test
    fun theTotal_isInTheFirstPaymentsCurrency_eachConvertedAtItsOwnDate() {
        // 72 CNY paid in April: at April's rates, 72 / 7.0 × 0.8 EUR.
        val f = flight.copy(payments = listOf(Payment(100.0, "EUR"), Payment(72.0, "CNY", item = Payment.Item.SEAT, date = day("2026-04-10"))))
        val total = Money.total(f, book, rates)!!
        assertEquals(100 + 72 / 7.0 * 0.8, total.amount!!, 1e-9)
        assertEquals("EUR", total.currency)
        // Without a date, a payment converts at the rate of the earliest payment date, else the flight date's (March).
        val undated = f.copy(payments = listOf(Payment(100.0, "EUR"), Payment(72.0, "CNY")))
        assertEquals(100 + 72 / 7.2 * 0.9, Money.total(undated, book, rates)!!.amount!!, 1e-9)
        val bought = f.copy(payments = listOf(Payment(100.0, "EUR", date = day("2026-04-10")), Payment(72.0, "CNY")))
        assertEquals(100 + 72 / 7.0 * 0.8, Money.total(bought, book, rates)!!.amount!!, 1e-9)
    }

    @Test
    fun withoutRates_theTotalShowsItsParts() {
        val f = flight.copy(payments = listOf(Payment(899.0, "CNY"), Payment(35.0, "EUR"), Payment(1.0, "CNY")))
        val total = Money.total(f, book, null)!!
        assertNull(total.amount)
        assertEquals("CNY 900.00 + EUR 35.00", Payments.format(total))
        assertEquals("", Payments.price(flight, book, rates)) // no payments: no price
    }

    @Test
    fun points_countAtTheirProgramsValue_andShowAsPartsWithoutOne() {
        // 25,000 miles at 0.01 USD each make the first payment 250 USD; the taxes, less 1 %, convert into USD.
        val award = flight.copy(payments = listOf(Payment(25_000.0, "", 3), Payment(56.2, "EUR", 1, -0.01, item = Payment.Item.TAXES)))
        val total = Money.total(award, book, rates)!!
        assertEquals("USD", total.currency)
        assertEquals(250 + 56.2 * 0.99 / 0.9, total.amount!!, 1e-9)
        // A program without a value can't be converted: shown as its points.
        val unvalued = flight.copy(payments = listOf(Payment(20_000.0, "", 4), Payment(30.0, "GBP")))
        assertEquals("20,000 Avios + GBP 30.00", Payments.price(unvalued, book, rates))
        assertEquals("Flying Blue miles", Payments.pointsLabel(book.methods[2]))
        assertEquals("100 miles = USD 1.00", Payments.pointsWorth(book.methods[2]))
        assertNull(Payments.pointsWorth(book.methods[3]))
    }

    @Test
    fun aFlightWasBought_onItsEarliestPaymentDate() {
        assertNull(Payments.boughtOn(listOf(Payment(1.0, "EUR"))))
        assertEquals(day("2026-02-01"), Payments.boughtOn(listOf(
            Payment(1.0, "EUR", date = day("2026-02-10")), Payment(2.0, "EUR"), Payment(3.0, "EUR", date = day("2026-02-01")),
        )))
    }

    @Test
    fun aPaymentsDatePicker_startsOnTheLastPaymentDate_elseThePastFlightDate_elseToday() {
        val today = day("2026-12-12")
        val past = day("2026-03-20")
        val future = day("2027-01-05")
        assertEquals(day("2026-02-01"), paymentPickerStart(day("2026-02-01"), listOf(day("2026-01-10")), past, today)) // its own
        assertEquals(day("2026-01-15"), paymentPickerStart(null, listOf(day("2026-01-10"), null, day("2026-01-15"), null), past, today))
        assertEquals(past, paymentPickerStart(null, listOf(null), past, today))
        assertEquals(today, paymentPickerStart(null, emptyList(), future, today))
    }

    @Test
    fun cashback_isAtMost100Percent() {
        assertTrue(Payments.adjustmentOk(-1.0))
        assertTrue(Payments.adjustmentOk(0.5))
        assertTrue(!Payments.adjustmentOk(-1.01))
        assertEquals(0.0, Payment(100.0, "EUR", adjustment = -1.0).cost, 0.0)
    }

    @Test
    fun theBuiltInPayees_standForTheFlightsAirlines() {
        assertEquals("Air France", Payments.payeeName(Payment(1.0, payee = Payee.TICKET_AIRLINE), flight, book))
        assertEquals("KLM", Payments.payeeName(Payment(1.0, payee = Payee.OPERATING_AIRLINE), flight, book))
        // No codeshare: the operating airline is the ticketing one.
        assertEquals("Air France", Payments.payeeName(Payment(1.0, payee = Payee.OPERATING_AIRLINE), flight.copy(operatingAirlineName = ""), book))
        assertEquals("Trip.com", Payments.payeeName(Payment(1.0, payee = 3), flight, book))
        // In the payee menu: the airlines as typed in the form, else the payees' own names.
        val (ticket, operating) = Payee.BUILT_IN
        assertEquals("Air France", payeeLabel(ticket, "Air France", ""))
        assertEquals("[Ticket airline]", payeeLabel(ticket, "", ""))
        assertEquals("Air France", payeeLabel(operating, "Air France", "")) // no codeshare: the ticketing airline
        assertEquals("[Operating airline]", payeeLabel(operating, "", ""))
        assertEquals("Trip.com (OTA)", payeeLabel(book.payee(3)!!, "Air France", "KLM"))
    }

    @Test
    fun theBreakdown_listsEachPayment_andReadsBack() {
        val payments = listOf(
            Payment(412.0, "EUR", 2, 0.03, 3, Payment.Item.TICKET, day("2026-03-02")),
            Payment(35.0, "EUR", 1, -0.01, Payee.TICKET_AIRLINE, Payment.Item.SEAT),
            Payment(25_000.0, "", 3, 0.0, Payee.OPERATING_AIRLINE, Payment.Item.UPGRADE),
            Payment(-412.0, "EUR", null, 0.015, null, Payment.Item.TICKET, day("2026-03-25")),
        )
        val text = Payments.breakdown(payments, book)
        assertEquals(
            "Ticket 412 EUR by \"Mastercard\" (credit card, +3%) to \"Trip.com\" (OTA) on 2026-03-02; " +
                "Seat 35 EUR by \"Visa\" (credit card, -1%) to [Ticket airline]; " +
                "Upgrade 25000 miles by \"Flying Blue\" (points) to [Operating airline]; " +
                "Ticket -412 EUR (+1.5%) on 2026-03-25",
            text,
        )
        val file = Payments.FileBook()
        val back = Payments.parseBreakdown(text, file)
        val read = file.toBook()
        // The same payments, naming the file's own methods, payees and programs.
        assertEquals(payments.size, back.size)
        for ((a, b) in payments.zip(back)) {
            assertEquals(a.amount, b.amount, 0.0)
            assertEquals(a.currency, b.currency)
            assertEquals(a.adjustment, b.adjustment, 1e-12)
            assertEquals(a.item, b.item)
            assertEquals(a.date, b.date)
            assertEquals(book.method(a.method)?.name, read.method(b.method)?.name)
            assertEquals(book.method(a.method)?.type, read.method(b.method)?.type)
            assertEquals(book.payee(a.payee)?.name, read.payee(b.payee)?.name)
        }
        assertEquals("Flying Blue", read.pointsOf(back[2])?.name)
        assertEquals("miles", read.pointsOf(back[2])?.unit)
        assertEquals(Payee.TICKET_AIRLINE, back[1].payee)
        // An airline named as a payee is the ticketing airline; points without a method, those of a method named after them.
        val other = Payments.FileBook()
        val (airline, avios) = Payments.parseBreakdown("Ticket 100 EUR to \"KLM\" (airline); Ticket 20000 Avios", other)
        assertEquals(Payee.TICKET_AIRLINE, airline.payee)
        assertEquals("Avios", other.toBook().pointsOf(avios)?.name)
        assertEquals("", avios.currency)
    }

    @Test
    fun breakdownNames_mayHoldQuotesAndSemicolons() {
        val odd = PaymentBook(methods = listOf(PaymentMethod(1, "Joe's \"Gold\"; card", PaymentMethod.Type.DEBIT_CARD)))
        val text = Payments.breakdown(listOf(Payment(10.0, "USD", 1), Payment(5.0, "USD")), odd)
        val file = Payments.FileBook()
        val back = Payments.parseBreakdown(text, file)
        assertEquals(2, back.size)
        assertEquals("Joe's \"Gold\"; card", file.toBook().method(back[0].method)?.name)
        assertEquals(PaymentMethod.Type.DEBIT_CARD, file.toBook().method(back[0].method)?.type)
    }

    @Test
    fun percentages_readAndWrite() {
        assertEquals("+3%", Payments.percent(0.03))
        assertEquals("-1.5%", Payments.percent(-0.015))
        assertEquals(-0.015, Payments.parsePercent("−1.5 %")!!, 1e-12)
        assertEquals(0.03, Payments.parsePercent("+3")!!, 1e-12)
        assertEquals(-0.025, Payments.parsePercent("-2,5")!!, 1e-12) // a number keyboard's decimal comma
        assertNull(Payments.parsePercent("three"))
    }

    @Test
    fun csv_keepsTheTotal_andRoundTripsTheBreakdown() {
        val f = flight.copy(payments = listOf(Payment(100.0, "EUR", 2, 0.03, 3), Payment(72.0, "CNY", item = Payment.Item.SEAT, date = day("2026-04-10"))))
        val csv = Csv.serialize(listOf(f), book, rates)
        val header = Csv.parse(csv).first()
        val row = Csv.parse(csv)[1]
        // Price: the adjusted total in the first payment's currency, at that currency's decimals.
        assertEquals("111.23", row[header.indexOf("Price")])
        assertEquals("EUR", row[header.indexOf("Price Currency")])
        assertEquals("2026-04-10", row[header.indexOf("Purchase Date")]) // the earliest payment date
        val read = Csv.read(csv)
        val back = read.flights.single()
        assertEquals(2, back.payments.size)
        assertEquals("Mastercard", read.book.method(back.payments[0].method)?.name)
        assertEquals("Trip.com", read.book.payee(back.payments[0].payee)?.name)
        assertEquals(Payee.Type.OTA, read.book.payee(back.payments[0].payee)?.type)
        assertEquals(Payment(72.0, "CNY", item = Payment.Item.SEAT, date = day("2026-04-10")), back.payments[1])
        // A file without a breakdown: its price is one payment, as before.
        val plain = Csv.read("Date,From,To,Price,Price Currency\n2026-03-20,CDG,AMS,99.5,eur\n").flights.single()
        assertEquals(listOf(Payment(99.5, "EUR")), plain.payments)
        // With a purchase date, paid then.
        val dated = Csv.read("Date,From,To,Price,Price Currency,Purchase Date\n2026-03-20,CDG,AMS,99.5,eur,2026-02-01\n").flights.single()
        assertEquals(listOf(Payment(99.5, "EUR", date = day("2026-02-01"))), dated.payments)
    }

    @Test
    fun spending_countsCostsAfterFeesAndCashback_andPointsByProgram() {
        val award = flight.copy(id = "a", payments = listOf(Payment(25_000.0, "", 3), Payment(50.0, "USD", 2, 0.02)))
        val cash = flight.copy(id = "b", flightDate = day("2026-03-25"), payments = listOf(Payment(90.0, "EUR", 1, -0.01)))
        val avios = flight.copy(id = "c", flightDate = day("2026-03-26"), payments = listOf(Payment(10_000.0, "", 4)))
        val spend = Money.spend(listOf(award, cash, avios), "USD", rates, book)!!
        assertEquals(3, spend.trips)
        assertEquals(setOf("EUR", "USD"), spend.byCurrency.keys)
        assertEquals(89.1, spend.byCurrency.getValue("EUR"), 1e-9)
        assertEquals(51.0, spend.byCurrency.getValue("USD"), 1e-9)
        assertEquals(mapOf("Avios" to 10_000.0, "Flying Blue miles" to 25_000.0), spend.byPoints)
        // The Avios trip can't be valued: left out of the total, and named.
        assertEquals(250 + 51.0 + 89.1 / 0.9, spend.total!!, 1e-9)
        assertEquals(setOf("Avios"), spend.unvalued)
        assertTrue(spend.converted)
        // A payment without a currency is said so, not named "?".
        val bare = Money.spend(listOf(flight.copy(id = "d", payments = listOf(Payment(30.0, "")))), "USD", rates, book)!!
        assertTrue(bare.noCurrency)
        assertEquals(emptySet<String>(), bare.unconverted)
    }

    @Test
    fun theBundledRates_reachBackTo1999_forTheMainCurrencies() {
        // Downloaded while building (fetchExchangeRates): checked once they are there.
        val file = File("build/generated/assets/fetchExchangeRates/rates/monthly.csv")
        if (!file.isFile) return
        val history = ExchangeRates.parse(file.readText())!!
        assertEquals(LocalDate.of(1999, 1, 1), history.firstDate)
        assertTrue(history.lastDate.isAfter(LocalDate.of(2026, 1, 1)))
        val last = history.lastDate.toEpochDay()
        for (code in listOf("EUR", "GBP", "JPY", "CNY", "HKD", "AUD", "CAD", "CHF", "SGD", "KRW", "INR")) {
            assertTrue(code, (history.rate(code, last) ?: 0.0) > 0)
        }
        // Every rate in the file is units per USD.
        assertEquals(1.0, history.rate("USD", last)!!, 0.0)
    }

    @Test
    fun anAircraftsBuildDate_isAPartialDate() {
        assertEquals("2007", Aircraft.parseBuilt("2007"))
        assertEquals("2007-11", Aircraft.parseBuilt("2007-11"))
        assertEquals("2007-11-05", Aircraft.parseBuilt("2007-11-5"))
        assertNull(Aircraft.parseBuilt("2007-13"))
        assertNull(Aircraft.parseBuilt("Nov 2007"))
        assertEquals("19 years old", age("2007-11", LocalDate.of(2026, 12, 11)))
        assertEquals("November 2007", builtText("2007-11"))
        assertEquals("2007", builtText("2007"))
        assertEquals("2007-13", builtText("2007-13")) // not a date: as written
        assertEquals("18 years old", age("2007-11", LocalDate.of(2026, 10, 1)))
        assertNull(age("2030", LocalDate.of(2026, 12, 11)))
        assertEquals(" N123AB", " n123ab ".let { " " + Aircraft.key(it) })
    }

    @Test
    fun aBackup_keepsPaymentMethodsPayeesAndAircraft() {
        runBlocking {
            val scratch = File("build/tmp/backup-test").apply { mkdirs() }
            val file = File.createTempFile("payments", ".zip", scratch)
            val photo = byteArrayOf(1, 2, 3, 4)
            val plane = Aircraft(5, "N123AB", model = "Airbus A320-214", typeCode = "A320", serialNumber = "1234", built = "2007-11",
                modeS = "A1B2C3", airline = "Example Air", country = "United States", photo = "5-1.jpg", photoCredit = "A. Photographer",
                seats = "C12 Y150")
            val bare = Aircraft(6, "N123AC")
            val f = flight.copy(registration = "N123AB", aircraftId = 5, payments = listOf(Payment(25_000.0, "", 3, payee = 4)))
            try {
                file.outputStream().use {
                    Backup.write(it, listOf(f), emptyList(), "test", book = book,
                        aircraft = listOf(Backup.AircraftEntry(plane) { photo }, Backup.AircraftEntry(bare)))
                }
                Backup.open(file).use { archive ->
                    assertEquals(listOf(f), archive.flights)
                    assertEquals(book, archive.book)
                    val (a, b) = archive.aircraft
                    assertEquals(plane.copy(photo = a.photo), a)
                    assertTrue(a.photo.isNotEmpty()) // where its photo is in the backup
                    assertArrayEquals(photo, archive.photo(a))
                    assertEquals(bare, b)
                    assertNull(archive.photo(b))
                }
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun olderBackups_dateTheirPayments_andMovePointsIntoTheirMethods() {
        // A flight from before 0.1.4 (one price, a purchase date), and one from an early 0.1.4 backup: a points program
        // kept apart, a payee that is an airline, and a purchase date for the payment without a date.
        val manifest = """{"format":"arctern-backup","version":1,"flights":[
            {"id":"old","flightDate":${day("2026-03-20")},"price":99.5,"priceCurrency":"EUR","purchaseDate":${day("2026-02-01")},"grouped":false},
            {"id":"new","flightDate":${day("2026-03-20")},"purchaseDate":${day("2026-02-02")},"grouped":false,"payments":[
                {"amount":25000,"currency":"","method":1,"adjustment":0,"payee":5,"item":"Ticket"},
                {"amount":30,"currency":"EUR","adjustment":0,"item":"Seat","date":${day("2026-03-01")}}]}],
            "paymentMethods":[{"id":1,"name":"Flying Blue","type":"Points","defaultAdjustment":0,"points":7}],
            "points":[{"id":7,"name":"Flying Blue","unit":"miles","value":0.01,"valueCurrency":"USD"}],
            "payees":[{"id":5,"name":"KLM","type":"Airline"}]}"""
        val scratch = File("build/tmp/backup-test").apply { mkdirs() }
        val file = File.createTempFile("old", ".zip", scratch)
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(Backup.MANIFEST))
                zip.write(manifest.toByteArray())
                zip.closeEntry()
            }
            Backup.open(file).use { archive ->
                val (old, new) = archive.flights
                assertEquals(listOf(Payment(99.5, "EUR", date = day("2026-02-01"))), old.payments)
                assertEquals(listOf(day("2026-02-02"), day("2026-03-01")), new.payments.map { it.date })
                assertEquals(Payee.TICKET_AIRLINE, new.payments[0].payee)
                assertEquals(Payee.BUILT_IN, archive.book.payees)
                val m = archive.book.method(1)!!
                assertEquals(listOf("miles", "USD"), listOf(m.unit, m.pointCurrency))
                assertEquals(0.01, m.pointValue!!, 0.0)
            }
        } finally {
            file.delete()
        }
    }
}
