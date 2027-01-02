package pl.u8cat.arctern

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.u8cat.arctern.data.DashboardNotes
import pl.u8cat.arctern.data.EditHistory
import pl.u8cat.arctern.data.FlightRepository
import pl.u8cat.arctern.data.ImportQueue
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.ui.Appearance
import pl.u8cat.arctern.util.AirlineIcons
import pl.u8cat.arctern.util.AirlineNames
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.ExchangeRates
import pl.u8cat.arctern.util.OldMapCache
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.PassportSettings
import pl.u8cat.arctern.util.Payments
import pl.u8cat.arctern.util.Units

class ArcternApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Units.load(this)
        Appearance.load(this)
        Online.load(this)
        CardSettings.load(this)
        DashboardNotes.load(this)
        PassportSettings.load(this)
        // Edits of the last 30 minutes, back after a restart; the copies of track files they keep outside the cache,
        // which Android may clear while a step needs them. Their flights come in as the logbook takes them, which needs
        // the reference data (Backup.flightFromJson).
        val reference: suspend () -> ReferenceData = { ReferenceData.get(this) }
        EditHistory.start(java.io.File(cacheDir, "edit-history.json"), java.io.File(noBackupFilesDir, "edit-history-tracks"), reference)
        ImportQueue.start(java.io.File(filesDir, "import-conflicts.json"), reference) // import conflicts still to settle
        // The airports and airlines, read from now on in the background while the first screen is made.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { ReferenceData.get(this@ArcternApp) } }
        // The payment methods and payees that prices name, wherever they are shown. The database is opened (and checked,
        // AppDatabase.get) off the main thread, at once: the view model finds it open.
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            withContext(Dispatchers.IO) { FlightRepository.get(this@ArcternApp) }.paymentBook.collect { Payments.book = it }
        }
        Thread {
            // The icons and short airline names appear as soon as they are read; the kept exchange rates add up
            // prices paid in several currencies.
            AirlineIcons.load(this)
            AirlineNames.load(this)
            ExchangeRates.load(this)
            OldMapCache.removeOnce(this) // the old 2D map's tiles, after the update to 0.1.3
            // Exports are only on their way out (shared, or saved elsewhere): what is left of them goes after a day.
            runCatching { getExternalFilesDir(null)?.let { removeOldExports(java.io.File(it, "exports"), System.currentTimeMillis()) } }
        }.start()
    }
}

/** How long an export stays in the exports folder: long enough for a share or Save to device to take it. */
internal const val EXPORT_KEEP_MS = 24 * 60 * 60 * 1000L

/** Deletes the files in [dir] last changed over [EXPORT_KEEP_MS] before [now]; a file that can't be deleted stays. */
internal fun removeOldExports(dir: java.io.File, now: Long) {
    dir.listFiles()?.forEach { f -> if (f.isFile && f.lastModified() < now - EXPORT_KEEP_MS) runCatching { f.delete() } }
}
