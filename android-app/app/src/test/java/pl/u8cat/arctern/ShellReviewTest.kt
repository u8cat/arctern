package pl.u8cat.arctern

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.ui.map.MapEngine
import pl.u8cat.arctern.ui.screens.PendingBackup
import pl.u8cat.arctern.ui.screens.restoreQuestion
import pl.u8cat.arctern.util.PassportSettings
import java.io.File
import java.nio.file.Files

/** 0.1.7 review: exports cleaned up at start, maps only with OpenGL ES 3.0, passport names capped, the restore question. */
class ShellReviewTest {
    @Test
    fun oldExports_goAfterADay_newerOnesStay() {
        // Under the build folder: some machines' temporary folder can't be written to.
        val dir = Files.createTempDirectory(File("build").apply { mkdirs() }.toPath(), "exports").toFile()
        try {
            val now = 1_800_000_000_000L
            val old = File(dir, "arctern-export-old.csv").apply { writeText("x"); setLastModified(now - EXPORT_KEEP_MS - 60_000) }
            val fresh = File(dir, "arctern-backup-new.zip").apply { writeText("x"); setLastModified(now - EXPORT_KEEP_MS + 60_000) }
            val folder = File(dir, "folder").apply { mkdir(); setLastModified(now - 10 * EXPORT_KEEP_MS) }
            removeOldExports(dir, now)
            assertFalse(old.exists())
            assertTrue(fresh.exists())
            assertTrue(folder.exists()) // only files go
            removeOldExports(File(dir, "missing"), now) // no folder yet: nothing happens
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun maps_needOpenGlEs3() {
        assertFalse(MapEngine.drawsMaps(0x20000))
        assertTrue(MapEngine.drawsMaps(0x30000))
        assertTrue(MapEngine.drawsMaps(0x30002))
    }

    @Test
    fun passportNames_fromABackup_cappedAt40() {
        val before = PassportSettings.toJson()
        try {
            PassportSettings.fromJson(JSONObject().put("surname", "S".repeat(55)).put("givenNames", "Ann"))
            assertEquals("S".repeat(PassportSettings.MAX_NAME), PassportSettings.surname)
            assertEquals("Ann", PassportSettings.givenNames)
        } finally {
            PassportSettings.fromJson(before)
        }
    }

    @Test
    fun passportPhoto_readScaledDown_neverBelowTheSizeAsked() {
        assertEquals(1, PassportSettings.sampleSize(400, 512)) // smaller: whole
        assertEquals(1, PassportSettings.sampleSize(1023, 512))
        assertEquals(2, PassportSettings.sampleSize(1024, 512))
        assertEquals(8, PassportSettings.sampleSize(6000, 512)) // 750 px
        assertTrue(PassportSettings.sampleSize(1000, 0) >= 1) // ends even when asked for nothing
    }

    @Test
    fun restoreQuestion_namesEverythingReplaceAllReplaces() {
        val full = PendingBackup(
            File("backup.zip"), flights = 71, tracks = 3, icons = 2, iconsOnly = false, settings = true,
            seatMaps = 47, book = true, passport = true,
        )
        val text = restoreQuestion(full)
        assertTrue(
            text,
            "Replace the current flights, tracks, aircraft details and photos, payment methods and payees, seat maps, " +
                "the Dashboard's estimated times, settings, the passport photo, and airline icons with it, or add to them?" in text,
        )
        assertFalse(text, "Airline icons stay" in text)
        assertTrue(text, text.endsWith("; settings stay as they are."))

        // A backup from before 0.1.4, without settings or icons: its aircraft, payments and seat maps aren't replaced.
        val old = PendingBackup(File("old.zip"), flights = 12, tracks = 0, icons = 0, iconsOnly = false, settings = false)
        assertEquals(
            "It holds 12 flights. Replace the current flights, tracks, and the Dashboard's estimated times with it, or add " +
                "to them? Airline icons stay as they are. When adding, matching flights are merged.",
            restoreQuestion(old),
        )
    }
}
