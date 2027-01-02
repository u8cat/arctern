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
import org.json.JSONArray
import org.json.JSONObject
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.ReferenceData
import java.io.File
import java.util.Locale

/**
 * The statistics' and passports' cache on the phone: [LogbookEngine]'s facts and finished books and views, in
 * `noBackupFilesDir/logbook/` (never in Android's backup, nor in the app's own backups: rebuilt from the flights when
 * missing). One file per kind and year, its first line the fingerprint (facts: the settings) it holds for.
 */
class LogbookFiles(private val dir: File) : LogbookStore {
    override fun facts(env: String): Map<String, LogbookStore.StoredFact> {
        val out = HashMap<String, LogbookStore.StoredFact>()
        for (file in dir.listFiles().orEmpty().filter { it.name.startsWith("facts-") && it.name.endsWith(".json") }) {
            val year = file.name.removePrefix("facts-").removeSuffix(".json").toIntOrNull() ?: continue
            runCatching {
                val (head, body) = read(file) ?: return@runCatching
                if (head != env) return@runCatching
                val list = JSONArray(body)
                for (i in 0 until list.length()) {
                    val o = list.getJSONObject(i)
                    out[o.getString("id")] = LogbookStore.StoredFact(year, o.getString("hash"), LogbookJson.derived(o.getJSONObject("facts")))
                }
            }
        }
        return out
    }

    override fun book(year: Int?, print: String): Passport.Book? =
        runCatching { read(bookFile(year), print)?.let { LogbookJson.book(JSONObject(it)) } }.getOrNull()

    override fun view(year: Int, print: String): StatsView? =
        runCatching { read(viewFile(year), print)?.let { LogbookJson.view(JSONObject(it)) } }.getOrNull()

    /** Writes what [r] changed, and deletes the files of years that have no flights now. */
    fun write(r: LogbookEngine.Result) {
        dir.mkdirs()
        for ((year, print) in r.bookPrints) r.books[year]?.let { write(bookFile(year), print, LogbookJson.book(it).toString()) }
        for ((year, print) in r.viewPrints) r.views[year]?.let { write(viewFile(year), print, LogbookJson.view(it).toString()) }
        for ((year, facts) in r.facts) {
            val list = JSONArray()
            facts.forEach { list.put(JSONObject().put("id", it.flight.id).put("hash", it.flightHash).put("facts", LogbookJson.derived(it.derived))) }
            write(File(dir, "facts-$year.json"), r.factsEnv, list.toString())
        }
        val years = r.books.keys.filterNotNull().toSet()
        val statsYears = r.views.keys.filter { it != 0 }.toSet()
        for (file in dir.listFiles().orEmpty()) {
            val name = file.name.removeSuffix(".json")
            val gone = when {
                name.startsWith("passport-") -> name.removePrefix("passport-").toIntOrNull()?.let { it !in years } == true
                name.startsWith("stats-") -> name.removePrefix("stats-").toIntOrNull()?.let { it !in statsYears } == true
                name.startsWith("facts-") -> name.removePrefix("facts-").toIntOrNull()?.let { it !in years } == true
                else -> file.name.endsWith(".part")
            }
            if (gone) file.delete()
        }
    }

    /** Deletes everything kept. */
    fun clear() {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }

    private fun bookFile(year: Int?) = File(dir, "passport-${year ?: "all"}.json")

    private fun viewFile(year: Int) = File(dir, "stats-${if (year == 0) "all" else year.toString()}.json")

    /** The file's first line and the rest; null when there is none. */
    private fun read(file: File): Pair<String, String>? {
        if (!file.isFile) return null
        val text = file.readText()
        val cut = text.indexOf('\n').takeIf { it >= 0 } ?: return null
        return text.substring(0, cut) to text.substring(cut + 1)
    }

    /** The file's content when its first line is [print]: the first line alone is read otherwise. */
    private fun read(file: File, print: String): String? {
        if (!file.isFile) return null
        val head = file.bufferedReader().use { it.readLine() } ?: return null
        if (head != print) return null
        return read(file)?.second
    }

    /** Whole or not at all: a file cut short would be read as other data. */
    private fun write(file: File, head: String, body: String) {
        val part = File(file.path + ".part")
        try {
            part.writeText(head + "\n" + body)
            if (!part.renameTo(file)) part.delete()
        } catch (e: java.io.IOException) {
            part.delete()
        }
    }
}

/**
 * The statistics and passports, kept up to date in the background ([follow]) and read by their screens ([result]): from
 * memory when nothing changed, else brought up to date incrementally ([LogbookEngine]), off the main thread. One per view
 * model.
 */
class LogbookCache(context: Context) {
    private val files = LogbookFiles(File(context.noBackupFilesDir, "logbook"))
    private val engine = LogbookEngine()
    private val lock = Mutex()

    /** The newest result, for a screen to show at once while it asks for its own. */
    @Volatile var latest: LogbookEngine.Result? = null
        private set

    /** The app's build, which bundles the reference data: kept facts and views hold for it only. */
    private val refId: String = runCatching {
        val info = if (Build.VERSION.SDK_INT >= 33) context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        "$code-${info.lastUpdateTime}"
    }.getOrDefault("unknown")

    /** The books and views for [inputs]: those of the last update when it had the same, else updated now. */
    suspend fun result(inputs: LogbookInputs): LogbookEngine.Result {
        latest?.takeIf { it.inputs.sameAs(inputs) }?.let { return it }
        return lock.withLock {
            latest?.takeIf { it.inputs.sameAs(inputs) } ?: withContext(Dispatchers.Default) {
                val job = coroutineContext.job
                val r = engine.update(inputs, files) { job.ensureActive() }
                latest = r
                // Kept for the next start; a file not written is worked out again then.
                withContext(Dispatchers.IO) { runCatching { files.write(r) } }
                r
            }
        }
    }

    /**
     * What the statistics and passports are worked out from, as the app's state changes: [flights] taken, [aircraft],
     * [ref] (none until read), [land] travels (those that have left by [now]), and the settings they read.
     */
    fun inputsOf(flights: Flow<List<Flight>>, aircraft: Flow<List<Aircraft>>, ref: Flow<ReferenceData?>, land: Flow<List<LandTravel>>, now: Flow<Long>): Flow<LogbookInputs?> {
        val landTaken = combine(land, now) { l, t -> l.filter { LandTravels.departedBy(it, t) } }.distinctUntilChanged()
        // The day, not the minute: the passports of the current year and all time are redone once a day.
        val settings = combine(
            snapshotFlow { Settings(Units.currency, ExchangeRates.current, Payments.book, CardSettings.codeshare, Units.dates) },
            now.map { Math.floorDiv(it, 86_400_000L) }.distinctUntilChanged(),
        ) { s, _ -> s }
        return combine(flights, aircraft, ref, landTaken, settings) { f, a, r, l, s ->
            r?.let {
                LogbookInputs(f, a, it, refId, s.currency, s.rates, s.payments, s.codeshare, l, System.currentTimeMillis(), s.dates, Locale.getDefault().toLanguageTag())
            }
        }
    }

    private data class Settings(
        val currency: String,
        val rates: ExchangeRates.History?,
        val payments: pl.u8cat.arctern.data.PaymentBook,
        val codeshare: Codeshare,
        val dates: DateStyle,
    )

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
