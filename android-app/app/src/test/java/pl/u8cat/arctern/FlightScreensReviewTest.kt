package pl.u8cat.arctern

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.ui.screens.PaymentDraft
import pl.u8cat.arctern.ui.screens.PaymentDraftsSaver
import pl.u8cat.arctern.ui.screens.draftValues
import pl.u8cat.arctern.ui.screens.draftsFromPrice
import pl.u8cat.arctern.ui.screens.fieldCode
import pl.u8cat.arctern.ui.screens.flightDigitsOf
import pl.u8cat.arctern.ui.screens.numberPart
import pl.u8cat.arctern.util.NumberStyle
import pl.u8cat.arctern.util.Units

/** The flight form's and aircraft editor's fixes from the 0.1.7 code review. */
class FlightScreensReviewTest {

    @Before
    fun numbers() {
        Units.numbers = NumberStyle.COMMA_POINT
    }

    @Test
    fun aListEntry_isReadAsTheCodeBeforeTheDot_neverWhatIsInBrackets() {
        assertEquals("MCT", fieldCode("MCT · Muscat (Oman)")) // not OMAN
        assertEquals("B73J", fieldCode("B73J · Boeing BBJ (737)", 2)) // not 737
        assertEquals("AU", fieldCode("AU · Aigle Azur (1946)", 2, 3)) // not 1946
        assertEquals("ZZZZ", fieldCode("ZZZZ · Somewhere (Peru)")) // an airport by its ICAO code
        // Text typed is read as an import reads it.
        assertEquals("FRA", fieldCode("fra"))
        assertEquals("LYS", fieldCode("Lyon (LYS/LFLL)"))
        assertEquals("", fieldCode("Muscat"))
        assertEquals("", fieldCode(""))
    }

    @Test
    fun airlineCodes_have2Or3Characters_longerIsAName() {
        assertEquals("LH", fieldCode("lh", 2, 3))
        assertEquals("DLH", fieldCode("DLH", 2, 3))
        assertEquals("W6", fieldCode("W6 · Wizz Air", 2, 3))
        for (name in listOf("Wizz", "Jet2", "Azul")) assertEquals(name, "", fieldCode(name, 2, 3))
        assertEquals("LS", fieldCode("Jet2 (LS)", 2, 3))
        assertEquals("AU", fieldCode("Aigle Azur (1946) (AU)", 2, 3)) // the year is no airline code
    }

    @Test
    fun flightNumbers_takeALetterAfterTheirDigits() {
        assertEquals("400A", flightDigitsOf("LH400A"))
        assertEquals("1234", flightDigitsOf("AB12345")) // the form shows four digits; the stored number stays when left as it is
        assertEquals("400A", numberPart("400a"))
        assertEquals("1234", numberPart("12345"))
        assertEquals("12", numberPart("a12")) // a letter only after digits
        assertEquals("12A", numberPart("12ab3")) // one letter, which ends it
    }

    @Test
    fun paymentDrafts_comeBackFromSavedState() {
        val drafts = listOf(
            PaymentDraft("1,234.50", "EUR", method = 3L, adjustment = "-1", item = Payment.Item.TICKET, date = 19_000L * 86_400_000L),
            PaymentDraft("12 000", "", payee = 2L, item = Payment.Item.OTHER),
        )
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any) = true
        }
        fun roundTrip(list: List<PaymentDraft>) = PaymentDraftsSaver.restore(with(PaymentDraftsSaver) { scope.save(list) }!!)
        assertEquals(drafts, roundTrip(drafts))
        assertEquals(emptyList<PaymentDraft>(), roundTrip(emptyList()))
        // As values, as the form compares them to tell a change.
        assertEquals(draftValues(drafts), draftValues(drafts.map { it.copy() }))
        assertNotEquals(draftValues(drafts), draftValues(listOf(drafts[0].copy(amount = "1,234.51"), drafts[1])))
    }

    @Test
    fun advanced_takesThePriceAlongAsTyped_readOrNot_withItsDate() {
        val day = 19_500L * 86_400_000L
        assertEquals(listOf(PaymentDraft("ninety", "EUR", date = day)), draftsFromPrice(" ninety ", "eur", day))
        assertEquals(listOf(PaymentDraft("CNY 899", "CNY")), draftsFromPrice("CNY 899", "", null)) // the currency typed with it
        assertEquals(listOf(PaymentDraft("", "EUR", date = day)), draftsFromPrice("", "EUR", day)) // a date alone
        assertEquals(emptyList<PaymentDraft>(), draftsFromPrice(" ", "EUR", null))
    }
}
