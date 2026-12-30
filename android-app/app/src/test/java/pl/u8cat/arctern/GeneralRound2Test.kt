package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.ui.RestoreProgress
import pl.u8cat.arctern.ui.screens.furthest

/** A restore's sheet keeps the furthest step it showed while it closes, instead of the start handed back. */
class GeneralRound2Test {

    /** The steps of a sheet, each handed to [furthest] in turn with what it showed before: what it shows each time. */
    private fun shown(vararg given: RestoreProgress): List<RestoreProgress> {
        var last: RestoreProgress? = null
        return given.map { furthest(last, it).also { p -> last = p } }
    }

    @Test
    fun aSeatMapPackage_keepsItsLastCount_whenTheStartIsHandedBackAsItCloses() {
        // The screen's own progress from the tap, then the view model's, then the screen's again once the view model's
        // is gone.
        val start = RestoreProgress(0, 0, settings = false, seatMapPack = true, seatMaps = 655)
        val steps = shown(start, start, start.copy(seatMapsDone = 271), start.copy(seatMapsDone = 655), start)
        assertEquals(listOf(0, 0, 271, 655, 655), steps.map { it.seatMapsDone })
        assertEquals(1f, steps.last().fraction, 0f)
    }

    @Test
    fun theViewModelsFirstProgress_replacesTheScreensStart_atTheSameFraction() {
        // A package whose file count the view model knows better than the dialog did: nothing done yet in either.
        val screen = RestoreProgress(0, 0, settings = false, seatMapPack = true, seatMaps = 10)
        val model = RestoreProgress(0, 0, settings = false, seatMapPack = true, seatMaps = 12)
        assertSame(model, furthest(screen, model))
    }

    @Test
    fun aBackup_keepsItsTicks_whenTheStartIsHandedBackAsItCloses() {
        val start = RestoreProgress(flights = 40, tracks = 2, settings = true)
        val steps = shown(
            start,
            start.copy(flightsDone = true),
            start.copy(flightsDone = true, settingsDone = true),
            start.copy(flightsDone = true, settingsDone = true, tracksDone = 1),
            start.copy(flightsDone = true, settingsDone = true, tracksDone = 2),
            start,
        )
        val last = steps.last()
        assertTrue(last.flightsDone)
        assertTrue(last.settingsDone)
        assertEquals(2, last.tracksDone)
    }

    @Test
    fun aStepFurtherOn_isShown() {
        val start = RestoreProgress(flights = 3, tracks = 0, settings = false)
        val done = start.copy(flightsDone = true)
        assertSame(done, furthest(start, done))
        assertSame(start, furthest(null, start))
    }

    @Test
    fun aRestoreThatFailsMidway_keepsTheStepItReached() {
        // The view model's progress is gone at once on an error too; the screen's start comes back until the sheet is
        // gone.
        val start = RestoreProgress(0, 0, settings = false, seatMapPack = true, seatMaps = 80)
        val steps = shown(start, start.copy(seatMapsDone = 30), start)
        assertEquals(30, steps.last().seatMapsDone)
    }
}
