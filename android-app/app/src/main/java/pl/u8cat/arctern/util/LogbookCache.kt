package pl.u8cat.arctern.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.ReferenceData
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

/**
 * The statistics' and passports' cache on the phone: [LogbookEngine]'s facts and finished books and views, in
 * `noBackupFilesDir/logbook/` (never in Android's backup, nor in the app's own backups: rebuilt from the flights when
 * missing). One file per kind and year ([LogbookCodec]), headed by its kind and the fingerprint (facts: the settings)
 * it holds for; a flight in it is its place among those the file is about (one that isn't among them whole). The cache
 * is never upgraded: the first time it is used after any update of the app ([build], the app's version code and when it
 * was installed, differs from the one the folder was kept for: [BUILD_FILE]), the whole folder is deleted and rebuilt.
 */
class LogbookFiles(private val dir: File, private val build: String) : LogbookStore {
    /** Once per process, before the folder is first read or written: kept by another build of the app, it all goes. */
    private val fresh: Unit by lazy {
        val stamp = File(dir, BUILD_FILE)
        if (runCatching { stamp.readText() }.getOrNull() != build) {
            dir.listFiles().orEmpty().forEach { it.delete() }
            runCatching {
                dir.mkdirs()
                stamp.writeText(build)
            }
        }
    }

    override fun facts(env: String): Map<String, LogbookStore.StoredFact> {
        fresh
        val out = HashMap<String, LogbookStore.StoredFact>()
        for (file in dir.listFiles().orEmpty()) {
            val name = file.name
            if (!name.startsWith("facts-") || !name.endsWith(EXT)) continue
            val year = name.substring("facts-".length, name.length - EXT.length).toIntOrNull() ?: continue
            val kept = runCatching { read(file, "facts", env) { LogbookCodec.facts(it) } }.getOrNull() ?: continue
            for (x in kept) out[x.id] = LogbookStore.StoredFact(year, x.flightHash, x.derived)
        }
        return out
    }

    override fun book(year: Int?, print: String, flights: List<Flight>): Passport.Book? {
        fresh
        return runCatching { read(bookFile(year), "passport", print) { LogbookCodec.book(it, flights) } }.getOrNull()
    }

    override fun view(year: Int, print: String, flights: List<Flight>): StatsView? {
        fresh
        return runCatching { read(viewFile(year), "stats", print) { LogbookCodec.view(it, flights) } }.getOrNull()
    }

    /** Writes what [r] changed, and deletes every other file but those of the years there are (and the build's). */
    fun write(r: LogbookEngine.Result) {
        fresh
        dir.mkdirs()
        for ((year, print) in r.bookPrints) r.books[year]?.let { b -> write(bookFile(year), "passport", print) { LogbookCodec.book(it, b) } }
        for ((year, print) in r.viewPrints) {
            val v = r.views[year] ?: continue
            val flights = r.viewFlights[year] ?: continue
            write(viewFile(year), "stats", print) { LogbookCodec.view(it, v, flights) }
        }
        for ((year, facts) in r.facts) write(factsFile(year), "facts", r.factsEnv) { LogbookCodec.facts(it, facts) }
        val keep = hashSetOf(BUILD_FILE)
        for (year in r.books.keys) {
            keep += bookFile(year).name
            if (year != null) keep += factsFile(year).name
        }
        for (year in r.views.keys) keep += viewFile(year).name
        for (file in dir.listFiles().orEmpty()) if (file.name !in keep) file.delete()
    }

    /** Deletes everything kept (but which build it is kept for). */
    fun clear() {
        fresh
        dir.listFiles().orEmpty().forEach { if (it.name != BUILD_FILE) it.delete() }
    }

    private fun bookFile(year: Int?) = File(dir, "passport-${year ?: "all"}$EXT")

    private fun viewFile(year: Int) = File(dir, "stats-${if (year == 0) "all" else year.toString()}$EXT")

    private fun factsFile(year: Int) = File(dir, "facts-$year$EXT")

    /** What [body] reads from [file] when it is of [kind] and [key], and read to its end; null when none. */
    private fun <T> read(file: File, kind: String, key: String, body: (Source) -> T): T? {
        if (!file.isFile) return null
        val s = Source(file.readBytes())
        if (s.string() != kind || s.string() != key) return null
        return body(s).takeIf { s.done }
    }

    /** Whole or not at all: a file cut short would be read as other data. */
    private fun write(file: File, kind: String, key: String, body: (Sink) -> Unit) {
        val part = File(file.path + ".part")
        try {
            FileOutputStream(part).use { out ->
                val s = StreamSink(out)
                s.string(kind)
                s.string(key)
                body(s)
                s.flush()
            }
            if (!part.renameTo(file)) part.delete()
        } catch (e: IOException) {
            part.delete()
        }
    }

    internal companion object {
        const val EXT = ".bin"

        /** The file naming the build the folder is kept for ([build]). */
        const val BUILD_FILE = "build"
    }
}

/**
 * The statistics and passports, kept up to date in the background ([follow]) and read by their screens ([result]): from
 * memory when nothing changed, else brought up to date incrementally ([LogbookEngine]), off the main thread. However many
 * are made, they share one engine, its newest result and its files: one per process, updated and written by one at a time.
 */
class LogbookCache(context: Context) {
    private val shared = Shared.of(context)

    /** The newest result, for a screen to show at once while it asks for its own. */
    val latest: LogbookEngine.Result? get() = shared.latest

    /** The books and views for [inputs]: those of the last update when it had the same, else updated now. */
    suspend fun result(inputs: LogbookInputs): LogbookEngine.Result {
        shared.latest?.takeIf { it.inputs.sameAs(inputs) }?.let { return it }
        return shared.lock.withLock {
            shared.latest?.takeIf { it.inputs.sameAs(inputs) } ?: withContext(Dispatchers.Default) {
                val job = coroutineContext.job
                val r = shared.engine.update(inputs, shared.files) { job.ensureActive() }
                shared.latest = r
                // Kept for the next start; a file not written is worked out again then.
                withContext(Dispatchers.IO) { runCatching { shared.files.write(r) } }
                r
            }
        }
    }

    /**
     * What the statistics and passports are worked out from, as the app's state changes: [flights] taken, [aircraft],
     * [ref], [land] travels (those that have left by [now]), and the settings they read. Null until the reference data,
     * the flights, the aircraft and the land travels are read (each null until then): never an empty logbook, whose
     * update would delete the kept files.
     */
    fun inputsOf(flights: Flow<List<Flight>?>, aircraft: Flow<List<Aircraft>?>, ref: Flow<ReferenceData?>, land: Flow<List<LandTravel>?>, now: Flow<Long>): Flow<LogbookInputs?> =
        inputsOf(flights, aircraft, ref, land, now, shared.refId)

    /** The process's engine, its files and newest result, and the lock one update at a time holds. */
    private class Shared(context: Context) {
        /** The app's build, which bundles the reference data: the kept facts and views hold for it only ([LogbookFiles]). */
        val refId: String = runCatching {
            val info = if (Build.VERSION.SDK_INT >= 33) context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            else @Suppress("DEPRECATION") context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            "$code-${info.lastUpdateTime}"
        }.getOrDefault("unknown")

        val files = LogbookFiles(File(context.noBackupFilesDir, "logbook"), refId)
        val engine = LogbookEngine()
        val lock = Mutex()

        @Volatile var latest: LogbookEngine.Result? = null

        companion object {
            @Volatile private var instance: Shared? = null

            fun of(context: Context): Shared =
                instance ?: synchronized(this) { instance ?: Shared(context.applicationContext).also { instance = it } }
        }
    }

    private data class Settings(
        val currency: String,
        val rates: ExchangeRates.History?,
        val payments: pl.u8cat.arctern.data.PaymentBook,
        val codeshare: Codeshare,
        val dates: DateStyle,
    )

    internal companion object {
        /** [LogbookCache.inputsOf] for the build [refId]. */
        fun inputsOf(
            flights: Flow<List<Flight>?>, aircraft: Flow<List<Aircraft>?>, ref: Flow<ReferenceData?>, land: Flow<List<LandTravel>?>, now: Flow<Long>,
            refId: String,
        ): Flow<LogbookInputs?> {
            val landTaken = combine(land, now) { l, t -> l?.filter { LandTravels.departedBy(it, t) } }.distinctUntilChanged()
            // The day, not the minute: the passports of the current year and all time are redone once a day.
            val settings = combine(
                snapshotFlow { Settings(Units.currency, ExchangeRates.current, Payments.book, CardSettings.codeshare, Units.dates) },
                now.map { Math.floorDiv(it, 86_400_000L) }.distinctUntilChanged(),
            ) { s, _ -> s }
            return combine(flights, aircraft, ref, landTaken, settings) { f, a, r, l, s ->
                if (f == null || a == null || r == null || l == null) null
                else LogbookInputs(f, a, r, refId, s.currency, s.rates, s.payments, s.codeshare, l, System.currentTimeMillis(), s.dates, Locale.getDefault().toLanguageTag())
            }
        }
    }

    /** Keeps the cache up to date with [inputs] in [scope]: 2 s after the last change, a newer change stopping an update. */
    @OptIn(FlowPreview::class)
    fun follow(scope: CoroutineScope, inputs: Flow<LogbookInputs?>) {
        scope.launch {
            inputs.filterNotNull().debounce(2_000).collectLatest { i ->
                try {
                    result(i)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Worked out again at the next change, or when a screen asks.
                }
            }
        }
    }
}
