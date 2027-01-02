package pl.u8cat.arctern.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.unit.DpOffset
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.AirplaneTicket
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.AirlineSeatReclineNormal
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.ui.Appearance
import pl.u8cat.arctern.ui.ThemeMode
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Codeshare
import pl.u8cat.arctern.util.ExchangeRates
import pl.u8cat.arctern.util.NumberStyle
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.PassportSettings
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.RestoreProgress
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.DistanceUnit
import pl.u8cat.arctern.util.ClockStyle
import pl.u8cat.arctern.util.DateStyle
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.ImportCheck
import pl.u8cat.arctern.util.SpeedUnit
import pl.u8cat.arctern.util.TimeMode
import pl.u8cat.arctern.util.UnitChoice
import pl.u8cat.arctern.util.Units
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDate
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation

/**
 * A CSV file waiting for the user to confirm the import and say whether its times are UTC; [read] as read already, with
 * the times as [readUtc] says.
 */
private data class PendingImport(val text: String, val count: Int, val utc: Boolean, val read: Csv.Imported? = null, val readUtc: Boolean = utc)

/**
 * An Arctern backup, airline icon pack ([iconsOnly]) or seat map package ([seatMapsOnly], of [seatMaps] files) waiting
 * for the user to choose Add or Replace; [file] is a copy in the app's cache; [icons] counts airlines; [settings]: it
 * holds the app's settings; [seatMaps] counts a backup's maps too; [book]: a backup whose aircraft and seat maps replace
 * the user's (from 0.1.4 on); [passport]: its settings hold the passport's, whose photo then replaces the user's.
 */
internal data class PendingBackup(
    val file: File, val flights: Int, val tracks: Int, val icons: Int, val iconsOnly: Boolean, val settings: Boolean,
    val seatMapsOnly: Boolean = false, val seatMaps: Int = 0, val book: Boolean = false, val passport: Boolean = false,
    val landTravels: Int = 0,
)

/** What a picked file turned out to be. */
internal sealed interface Picked {
    class Text(val text: String) : Picked
    class Archive(val pending: PendingBackup) : Picked
    class Failed(val reason: String) : Picked
}

/** Reads a picked file: a ZIP is copied to the cache and checked as an Arctern backup, anything else is read as text. */
internal fun readPicked(context: Context, uri: Uri): Picked? {
    val input = context.contentResolver.openInputStream(uri) ?: return null
    BufferedInputStream(input).use { stream ->
        stream.mark(16)
        val head = ByteArray(4)
        var n = 0
        while (n < head.size) {
            val read = stream.read(head, n, head.size - n)
            if (read < 0) break
            n += read
        }
        stream.reset()
        if (!Backup.isZip(head)) return stream.bufferedReader(Charsets.UTF_8).readText().takeIf { it.isNotBlank() }?.let { Picked.Text(it) }
        val file = File(context.cacheDir, "import-backup.zip")
        file.outputStream().use { stream.copyTo(it) }
        return try {
            Backup.open(file).use {
                Picked.Archive(
                    PendingBackup(
                        file, it.flights.size, it.tracks.size, it.iconAirlines, it.iconsOnly, it.settings != null, it.seatMapsOnly,
                        if (it.seatMapsOnly) it.seatMapFiles else it.seatMaps.size, it.hasBook,
                        passport = it.settings?.has("passport") == true, landTravels = it.landTravels.size,
                    ),
                )
            }
        } catch (e: Backup.Invalid) {
            file.delete()
            Picked.Failed(e.message ?: "This file isn't an Arctern backup.")
        }
    }
}

/**
 * Why a backup or an export couldn't be written when the memory ran out. Only that is caught: what writing it had
 * taken is let go with it, so the app goes on as it was.
 */
private const val OUT_OF_MEMORY = "there wasn't enough memory. Close Arctern and try again"

/** A reason a file couldn't be written, already in words for the user. */
private class WriteProblem(why: String) : Exception(why)

/**
 * Why writing a file failed, for the user: Arctern's own reasons ([WriteProblem]) as they are, a failure to write
 * ([IOException]) as [io], anything else plainly; never the system's message, with its paths and error codes.
 */
private fun writeFailure(e: Exception, io: String): String = when (e) {
    is WriteProblem -> e.message ?: io
    is IOException -> io
    else -> "something went wrong. Try again"
}

/** Why a file for sharing, in the exports folder, couldn't be written: what usually fails there. */
private const val STORAGE_FULL = "the phone's storage may be full"

/** Why a file saved where the user chose couldn't be written: what usually fails there. */
private const val PLACE_FULL = "the place chosen may be full or unavailable"

/** The exports folder ([exportsDir]); when the phone's storage for it can't be had, a [WriteProblem] saying so. */
private fun exportsFolder(context: Context): File = try {
    exportsDir(context)
} catch (e: IOException) {
    throw WriteProblem(e.message ?: "the phone's storage isn't available")
}

/** Removes the file at [uri] that a save began; whether it is gone (not where the place doesn't allow removing it). */
private fun removeDocument(context: Context, uri: Uri): Boolean =
    runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false) ||
        runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)

/** The groups of Settings: one line each at the top level, a page each (Appearance: a menu on its line). */
private enum class SettingsPage(val title: String, val icon: ImageVector) {
    APPEARANCE("Appearance", Icons.Outlined.Palette),
    UNITS("Format & Units", Icons.Outlined.Straighten),
    CARD("Flight card", Icons.AutoMirrored.Outlined.AirplaneTicket),
    PAYMENTS("Payments", Icons.Outlined.Payments),
    SEAT_MAPS("Seat maps", Icons.Outlined.AirlineSeatReclineNormal),
    PASSPORT("Flight passport", Icons.Outlined.Book),
    ONLINE("Online services", Icons.Outlined.Cloud),
    BACKUP("Backup & Restore", Icons.Outlined.Backup),
    ABOUT("About", Icons.Outlined.Info),
}

/**
 * What has to be typed to delete all [n] flights: "Delete 1 flight!", "Delete 128 flights!"; with no flights, all [land]
 * travels: "Delete 2 land travels!".
 */
internal fun deletePhrase(n: Int, land: Int = 0) =
    if (n == 0 && land > 0) "Delete ${count(land, "land travel")}!" else "Delete $n flight${if (n == 1) "" else "s"}!"

/** What deleting all [n] flights and [land] travels deletes: "5 flights and 2 land travels", "5 flights", "2 land travels". */
internal fun deletedWhat(n: Int, land: Int): String =
    listOfNotNull(count(n, "flight").takeIf { n > 0 || land == 0 }, count(land, "land travel").takeIf { land > 0 }).joinToString(" and ")

/** What the dialog for a CSV file of [n] flights asks: whether to add them (it, for one) or replace the logbook's flights. */
internal fun importQuestion(n: Int): String =
    "Add ${if (n == 1) "it" else "them"} to the current logbook, or replace all its flights, with their payments and tracks, " +
        "with the file's? Land travels, aircraft details, seat maps and settings stay."

/** What the dialog for a seat map package of [n] maps asks. */
internal fun seatMapPackQuestion(n: Int): String =
    if (n == 1) {
        "It holds 1 seat map. Add it if no saved map has its airline and name, or also replace a saved one that has the " +
            "same airline and name with the package's? Aircraft using a replaced map use the package's. Flights stay as they are."
    } else {
        "It holds ${count(n, "seat map")}. Add those whose airline and name no saved map has, or also replace saved ones " +
            "that have the same airline and name with the package's? Aircraft using a replaced map use the package's. " +
            "Flights stay as they are."
    }

/** What the dialog for an icon pack with icons for [n] airlines asks. */
internal fun iconPackQuestion(n: Int): String =
    if (n == 1) {
        "It holds an icon for 1 airline. Add it if that airline has no icon added yet, or replace all added airline icons " +
            "with it? Flights stay as they are."
    } else {
        "It holds icons for $n airlines. Add them for airlines that have no icon added yet, or replace all added airline " +
            "icons with them? Flights stay as they are."
    }

/**
 * What the dialog for a [backup] (not an icon pack or seat map package) asks: what it holds, everything "Replace all"
 * replaces, and how adding goes. [landHere]: the user's land travels, which Replace all replaces even with a backup that
 * has none.
 */
internal fun restoreQuestion(backup: PendingBackup, landHere: Int = 0): String {
    // A comma before the last of three or more keeps it apart from the one before: the items and clauses hold "and".
    fun list(items: List<String>) = when (items.size) {
        0, 1 -> items.joinToString()
        2 -> items.joinToString(" and ")
        else -> items.dropLast(1).joinToString(", ") + ", and " + items.last()
    }
    val icons = backup.icons > 0
    val holds = ImportCheck.contents(backup.flights, backup.tracks, backup.seatMaps, backup.settings, backup.icons, backup.landTravels)
    // "Replace all" replaces the flights with their tracks, the land travels (even with none in the backup) and the
    // Dashboard's estimates; from 0.1.4 on, the aircraft,
    // payment methods, payees and seat maps (even with none in the backup); the settings, the passport's photo (with the
    // passport's settings) and the airline icons only if the backup has them.
    val replaced = listOfNotNull(
        "flights",
        "tracks",
        "land travels".takeIf { backup.landTravels > 0 || landHere > 0 },
        "aircraft details and photos".takeIf { backup.book },
        "payment methods and payees".takeIf { backup.book },
        "seat maps".takeIf { backup.book },
        "the Dashboard's estimated times",
        "settings".takeIf { backup.settings },
        "the passport photo".takeIf { backup.passport },
        "airline icons".takeIf { icons },
    )
    val adding = listOfNotNull(
        "matching flights are merged",
        "a track goes onto a flight only if it has none".takeIf { backup.tracks > 0 },
        "a land travel already here isn't added again".takeIf { backup.landTravels > 0 },
        "a seat map already here isn't added again".takeIf { backup.seatMaps > 0 },
        "an icon goes only to an airline without an added one".takeIf { icons },
    )
    return "It holds $holds. Replace the current ${list(replaced)} with it, or add to them? " +
        (if (icons) "" else "Airline icons stay as they are. ") +
        "When adding, ${list(adding)}" + (if (backup.settings) "; settings stay as they are." else ".")
}

/**
 * Settings → Backup & Restore → Danger zone: deleting all [total] flights (past and upcoming), and the [land] travels
 * with them (or those alone, without flights), takes typing [deletePhrase] for them, so it can't happen by a slip. [onBackup] saves a full backup first,
 * and [message] says how that goes. Delete waits while a save is [saving], and after a backup [failed] until the failure is acknowledged
 * ([onAcknowledge]), so the flights can't go before a backup of them is safe.
 */
@Composable
private fun DangerZoneScreen(
    total: Int,
    land: Int,
    message: String?,
    saving: Boolean,
    failed: Boolean,
    onBack: () -> Unit,
    onBackup: () -> Unit,
    onAcknowledge: () -> Unit,
    onDelete: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val colors = MaterialTheme.colorScheme
    val phrase = deletePhrase(total, land)
    var typed by rememberSaveable { mutableStateOf("") }
    Scaffold(
        topBar = {
            ScreenTopBar(
                title = "Danger zone",
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PanelCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (total == 0 && land > 0) "Delete all land travels" else "Delete all flights",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.error,
                    )
                    if (total == 0 && land == 0) {
                        Text("There are no flights or land travels to delete.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        val lands = if (land == 1) "the land travel" else "all $land land travels"
                        Text(
                            (if (total == 0) "This deletes $lands"
                            else "This deletes all ${count(total, "flight")}, past and upcoming, with their payments and attached tracks" +
                                (if (land > 0) ", and $lands" else "")) +
                                ". It can't be undone. Aircraft details, seat maps and settings stay.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedButton(onClick = onBackup, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("Save a full backup first") }
                        Text("To delete them, type “$phrase”", style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(
                            value = typed, onValueChange = { typed = it }, singleLine = true, placeholder = { Text(phrase) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = onDelete, enabled = typed.trim() == phrase && !saving && !failed, modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                        ) { Text("Delete ${deletedWhat(total, land)}") }
                    }
                }
            }
            // Below the buttons, so its coming and going doesn't move them.
            message?.let { MessageCard(it, error = failed, onAcknowledge = onAcknowledge.takeIf { failed }) }
        }
    }
}

/**
 * What a save, share or import says, as wide as the other cards. [onAcknowledge] adds an OK that puts it away. Shown
 * below the buttons that start these, so its coming, changing and going never moves them under a finger.
 */
@Composable
private fun MessageCard(text: String, error: Boolean = false, onAcknowledge: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    PanelCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
        Text(text, color = if (error) colors.error else colors.primary, fontWeight = FontWeight.Medium)
        if (onAcknowledge != null) TextButton(onClick = onAcknowledge, modifier = Modifier.align(Alignment.End)) { Text("OK") }
    }
}

/** A group at Settings' top level: its icon and name, and on the right what it is set to now. */
@Composable
private fun GroupLine(icon: ImageVector, title: String, summary: String, danger: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClickLabel = "Open $title", onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (danger) colors.error else colors.primary, modifier = Modifier.size(22.dp))
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = if (danger) colors.error else colors.onSurface, maxLines = 1)
        if (summary.isNotEmpty()) {
            Text(
                summary, Modifier.widthIn(max = 180.dp), style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant)
    }
}

@Composable
fun SettingsScreen(vm: ArcternViewModel = viewModel(), openImport: Boolean = false, onImportOpened: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val storedFlights by vm.storedFlights.collectAsStateWithLifecycle() // null until read
    val flights = storedFlights.orEmpty()
    val flightsLoaded = storedFlights != null
    val landTravels by vm.landTravels.collectAsStateWithLifecycle()
    // Null until read: sample flights are offered only once it is known there are none.
    val storedLand by vm.storedLandTravels.collectAsStateWithLifecycle()
    val paymentBook by vm.paymentBook.collectAsStateWithLifecycle()
    // How many seat maps there are, counted without reading them; the list reads them on its page.
    val seatMapCount by vm.seatMapCount.collectAsStateWithLifecycle()
    val aircraft by vm.aircraft.collectAsStateWithLifecycle()
    val ref by vm.refData.collectAsStateWithLifecycle()
    val conflicts by vm.importConflicts.collectAsStateWithLifecycle()
    val restoreProgress by vm.restoreProgress.collectAsStateWithLifecycle()
    var resolvingConflict by rememberSaveable { mutableStateOf(false) }
    // Settings → Backup & Restore → Danger zone, a page of its own.
    var dangerZone by rememberSaveable { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<PendingImport?>(null) }
    var pendingBackup by remember { mutableStateOf<PendingBackup?>(null) }
    var importReport by remember { mutableStateOf<ImportCheck.Report?>(null) }
    var confirmSample by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // Saves to a file on the phone still running, and whether the last full backup saved failed: the Danger zone's
    // Delete waits for them, and for such a failure to be acknowledged.
    var saving by remember { mutableIntStateOf(0) }
    var backupFailed by remember { mutableStateOf(false) }
    // Shares still writing their file; the export buttons wait for them as for saves.
    var writing by remember { mutableIntStateOf(0) }
    // A picked file being read until it is known what it holds (seconds for a large backup), and a backup from the
    // moment Add or Replace is tapped until the restore says how far it is: a sheet shows each at once.
    var reading by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf<RestoreProgress?>(null) }
    // null: the top level; Backup & Restore when the welcome screen asks to import
    var page by rememberSaveable { mutableStateOf(if (openImport) SettingsPage.BACKUP else null) }
    // Where the page is scrolled to, kept while a screen of its own (a seat map, a conflict, legal information) shows instead.
    val scroll = rememberScrollState()
    // The seat map list's place (a lazy list of its own), kept as well while one of its maps shows; from its top when its
    // page opens again, as the page's scroll is.
    val seatMapList = rememberSaveable(page == SettingsPage.SEAT_MAPS, saver = LazyListState.Saver) { LazyListState() }
    // The seat map list's search and the airlines opened in it, kept as well while one of its maps shows.
    var seatMapQuery by rememberSaveable { mutableStateOf("") }
    var seatMapAirlines by rememberSaveable { mutableStateOf(listOf<String>()) }
    var themeMenu by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    val versionName = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "1.0.0"
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        message = null // what an earlier export or import said
        reading = true
        scope.launch {
            try {
                val read = withContext(Dispatchers.IO) { runCatching { readPicked(context, uri) } }
                when (val picked = read.getOrElse { e -> Picked.Failed("Couldn't read the file: ${e.message ?: e.javaClass.simpleName}") }) {
                    is Picked.Archive -> pendingBackup = picked.pending
                    is Picked.Failed -> message = picked.reason
                    is Picked.Text -> {
                        // Read once, as the file says its times are; the import takes this unless the user chooses the
                        // other time mode (how many flights there are doesn't depend on it).
                        val utc = Csv.declaresUtc(picked.text)
                        val read = withContext(Dispatchers.Default) { Csv.read(picked.text, utc) }
                        val count = read.flights.size
                        if (count > 0) pendingImport = PendingImport(picked.text, count, utc = utc, read = read)
                        else message = "No valid flights found in file"
                    }
                    null -> message = "No valid flights found in file"
                }
            } finally {
                reading = false
            }
        }
    }
    LaunchedEffect(Unit) {
        if (openImport) {
            onImportOpened()
            importLauncher.launch("*/*")
        }
    }

    fun share(file: File, mime: String) = shareFile(context, file, mime, "Export Arctern data")

    /**
     * Writes all flights, as [content] makes them into [what] (a CSV or JSON file), and offers to send it; all of them,
     * from the database, even before this screen has them.
     */
    fun export(fileName: String, what: String, mime: String, content: (List<Flight>) -> String) {
        writing++
        scope.launch {
            try {
                val file = try {
                    withContext(Dispatchers.IO) {
                        val text = content(vm.allFlights())
                        File(exportsFolder(context), fileName).also { f ->
                            try {
                                f.writeText(text)
                            } catch (e: Throwable) {
                                f.delete() // what was written of it is no export
                                throw e
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    message = "Couldn't write the $what: ${writeFailure(e, STORAGE_FULL)}"
                    return@launch
                } catch (e: OutOfMemoryError) {
                    message = "Couldn't write the $what: $OUT_OF_MEMORY"
                    return@launch
                }
                message = null
                share(file, mime)
            } finally {
                writing--
            }
        }
    }

    /** Writes the full backup (flights and tracks) and offers to send it. */
    fun exportBackup() {
        writing++
        scope.launch {
            try {
                message = "Writing the backup…" // seconds with many seat maps
                val file = try {
                    withContext(Dispatchers.IO) {
                        val dir = exportsFolder(context)
                        dir.listFiles { f -> f.name.startsWith("arctern-backup") }?.forEach { it.delete() } // keep only the latest here
                        File(dir, "arctern-backup-${LocalDate.now()}.zip").also { f ->
                            try {
                                f.outputStream().use { vm.writeBackup(it) }
                            } catch (e: Throwable) {
                                f.delete() // what was written of it is no backup
                                throw e
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    message = "Couldn't write the backup: ${writeFailure(e, STORAGE_FULL)}"
                    return@launch
                } catch (e: OutOfMemoryError) {
                    message = "Couldn't write the backup: $OUT_OF_MEMORY"
                    return@launch
                }
                message = null
                share(file, "application/zip")
            } finally {
                writing--
            }
        }
    }

    // Saving to a file on the phone: Android asks where (Downloads, a folder, a cloud drive) and under what name. A save
    // that fails (or is stopped) removes the file it began, where the place allows that, and says why. Whether a full
    // backup failed is kept for the Danger zone.
    fun save(uri: Uri?, what: String, backup: Boolean = false, write: suspend (OutputStream) -> Unit) {
        if (uri == null) return
        saving++
        if (backup) backupFailed = false
        scope.launch {
            try {
                message = "Saving the $what…" // a backup with many seat maps takes seconds
                var saved = false
                val failure = try {
                    withContext(Dispatchers.IO) {
                        val out = context.contentResolver.openOutputStream(uri) ?: throw WriteProblem("the file can't be opened")
                        out.use { write(it) }
                        saved = true
                    }
                    null
                } catch (e: CancellationException) {
                    if (!saved) withContext(NonCancellable + Dispatchers.IO) { removeDocument(context, uri) }
                    throw e
                } catch (e: Exception) {
                    writeFailure(e, PLACE_FULL)
                } catch (e: OutOfMemoryError) {
                    OUT_OF_MEMORY
                }
                if (backup) backupFailed = failure != null
                message = if (failure == null) "Saved the $what." else {
                    val removed = withContext(Dispatchers.IO) { removeDocument(context, uri) }
                    "Couldn't save the $what: $failure" + if (removed) "" else ". The unfinished file is still there: delete it."
                }
            } finally {
                saving--
            }
        }
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        save(uri, "CSV file") { it.write(Csv.serialize(vm.allFlights()).toByteArray(Charsets.UTF_8)) }
    }
    val saveJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        save(uri, "JSON file") { it.write(Csv.toJson(vm.allFlights()).toByteArray(Charsets.UTF_8)) }
    }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        save(uri, "backup", backup = true) { vm.writeBackup(it) }
    }


    // "Edit flight info" on a conflict: compare the two versions field by field.
    val conflict = conflicts.firstOrNull()
    BackHandler(enabled = resolvingConflict && conflict != null) { resolvingConflict = false }
    if (resolvingConflict && conflict != null) {
        ConflictScreen(
            conflict = conflict,
            onSave = { keys ->
                vm.resolveConflict(conflict, keys)
                resolvingConflict = false
            },
            onCancel = { resolvingConflict = false },
        )
        return
    }

    // Legal information: a screen of its own, with a page for each licence.
    if (dangerZone) {
        DangerZoneScreen(
            total = flights.size,
            land = landTravels.size,
            message = message,
            saving = saving > 0,
            failed = backupFailed,
            onBack = { dangerZone = false },
            onBackup = { saveBackup.launch("arctern-backup-${LocalDate.now()}.zip") },
            onAcknowledge = {
                backupFailed = false
                message = null
            },
            onDelete = {
                val n = flights.size
                val m = landTravels.size
                vm.clearAll()
                dangerZone = false
                message = "Deleted ${deletedWhat(n, m)}"
            },
        )
        return
    }
    var legal by rememberSaveable { mutableStateOf(false) }
    if (legal) {
        LegalScreen(onBack = { legal = false })
        return
    }

    // A seat map opened from its page (by id), or a new one being made there (its airline, name and type), back to the list.
    var seatMapOpen by rememberSaveable { mutableStateOf<Long?>(null) }
    var seatMapNew by rememberSaveable { mutableStateOf<List<String>?>(null) }
    if (seatMapOpen != null || seatMapNew != null) {
        val new = seatMapNew?.let { (airline, name, type) -> SeatMap(airline = airline, name = name, typeCode = type) }
        SeatMapPage(seatMapOpen, new, onBack = { seatMapOpen = null; seatMapNew = null }, vm = vm)
        return
    }

    // Settings in groups: the top level is one line per group, each opening a page of its own.
    BackHandler(enabled = page != null) { page = null }
    val shown = page
    Scaffold(
        topBar = {
            if (shown == null) {
                ScreenTopBar(title = "Settings")
            } else {
                ScreenTopBar(
                    title = shown.title,
                    navigationIcon = {
                        IconButton(onClick = { page = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                )
            }
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        if (shown == SettingsPage.SEAT_MAPS) {
            // Every seat map: a lazy list of its own, the same 16 dp in and 12 dp between its parts.
            SeatMapList(
                vm, aircraft, flights, ref,
                query = seatMapQuery, onQuery = { seatMapQuery = it },
                opened = seatMapAirlines, onOpened = { seatMapAirlines = it },
                onOpen = { seatMapOpen = it },
                onAdd = { seatMapNew = listOf(it.airline, it.name, it.typeCode) },
                // A file's map, new or in place of one of the user's, then open.
                onImport = { m -> vm.saveSeatMap(null, m) { seatMapOpen = it } },
                state = seatMapList,
                modifier = Modifier.fillMaxSize().padding(pad),
            )
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(scroll)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (shown) {
                null -> PanelCard(contentPadding = PaddingValues(0.dp)) {
                    SettingsPage.entries.forEachIndexed { i, group ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        // Appearance has three choices: a menu on its line rather than a page of its own.
                        Box {
                            GroupLine(
                                group.icon, group.title,
                                summary = when (group) {
                                    SettingsPage.APPEARANCE -> Appearance.mode.short
                                    SettingsPage.UNITS -> "" // too many settings to list on one line
                                    SettingsPage.CARD -> listOfNotNull(
                                        "Price".takeIf { CardSettings.showPrice },
                                        "Confirmation".takeIf { CardSettings.showConfirmation },
                                    ).joinToString(" · ")
                                    SettingsPage.PAYMENTS -> listOfNotNull(
                                        paymentBook.methods.size.takeIf { it > 0 }?.let { "$it method${if (it == 1) "" else "s"}" },
                                        paymentBook.payees.count { !it.builtIn }.takeIf { it > 0 }?.let { "$it payee${if (it == 1) "" else "s"}" },
                                    ).joinToString(" · ")
                                    SettingsPage.SEAT_MAPS -> when (val n = seatMapCount) {
                                        null -> "" // not read yet
                                        0 -> "None"
                                        else -> "$n map${if (n == 1) "" else "s"}"
                                    }
                                    SettingsPage.PASSPORT -> if (PassportSettings.personal) "Name shown" else ""
                                    SettingsPage.ONLINE -> if (Online.allOff) "Off" else "${Online.Service.entries.count(Online::isOn)} on"
                                    SettingsPage.BACKUP -> if (flightsLoaded) "${flights.size} flight${if (flights.size == 1) "" else "s"}" else "" // not read yet
                                    SettingsPage.ABOUT -> "v$versionName"
                                },
                            ) {
                                if (group == SettingsPage.APPEARANCE) {
                                    themeMenu = true
                                } else {
                                    page = group
                                    message = null
                                }
                            }
                            if (group == SettingsPage.APPEARANCE) {
                                DropdownMenu(expanded = themeMenu, onDismissRequest = { themeMenu = false }, offset = DpOffset(56.dp, 0.dp)) {
                                    for (mode in ThemeMode.entries) {
                                        DropdownMenuItem(
                                            text = { Text(mode.label) },
                                            leadingIcon = {
                                                if (mode == Appearance.mode) Icon(Icons.Default.Check, contentDescription = "Chosen")
                                                else Spacer(Modifier.size(24.dp))
                                            },
                                            onClick = {
                                                Appearance.mode = mode
                                                Appearance.save(context)
                                                themeMenu = false
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                SettingsPage.APPEARANCE -> Unit // chosen from its menu on the top level

                SettingsPage.UNITS -> {
                    PanelCard {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            // How dates, the clock and numbers are written; files keep fixed formats.
                            ChoiceRow("Date", DateStyle.entries, Units.dates, text = ::dateChoice) {
                                Units.dates = it
                                Units.save(context)
                            }
                            UnitRow("Clock", ClockStyle.entries, Units.clock) {
                                Units.clock = it
                                Units.save(context)
                            }
                            ChoiceRow("Numbers", NumberStyle.entries, Units.numbers, text = ::numberChoice) {
                                Units.numbers = it
                                Units.save(context)
                            }
                            UnitRow("Distance", DistanceUnit.entries, Units.distance) {
                                Units.distance = it
                                Units.save(context)
                            }
                            UnitRow("Speed", SpeedUnit.entries, Units.speed) {
                                Units.speed = it
                                Units.save(context)
                            }
                            UnitRow("Time zone", TimeMode.entries, Units.time) {
                                Units.time = it
                                Units.save(context)
                            }
                            CurrencyRow(
                                selected = Units.currency,
                                used = remember(flights) { flights.flatMap { f -> f.payments.map { it.currency } }.filter { it.length == 3 }.toSet() },
                            ) {
                                Units.currency = it
                                Units.save(context)
                            }
                        }
                    }

                    PanelCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Danger zone", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                            // Back to what this phone suggests, from its language, region, clock and time zone; asks first.
                            OutlinedButton(onClick = { confirmReset = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Reset", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                }

                SettingsPage.CARD -> {
                    PanelCard {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Shown at the bottom of each card in My Flights, after the trip time:",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SwitchRow("Price", "In the currency it was bought in", CardSettings.showPrice) {
                                CardSettings.showPrice = it
                                CardSettings.save(context)
                            }
                            SwitchRow("Confirmation", "The booking's confirmation code", CardSettings.showConfirmation) {
                                CardSettings.showConfirmation = it
                                CardSettings.save(context)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            UnitRow("For codeshare flights, show", Codeshare.entries, CardSettings.codeshare) {
                                CardSettings.codeshare = it
                                CardSettings.save(context)
                            }
                            Text(
                                "The airline and flight number shown where there is room for one, as on the cards, and the airline the flight counts under in statistics. A flight's details show both airlines.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                SettingsPage.PAYMENTS -> {
                    val used = remember(flights) {
                        flights.flatMap { f -> f.payments.map { it.currency } }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
                            .entries.sortedByDescending { it.value }.map { it.key }
                    }
                    PaymentSettings(vm, paymentBook, remember(used) { currencySuggestions(used) })
                }

                SettingsPage.PASSPORT -> PassportSettingsPage()

                SettingsPage.SEAT_MAPS -> {} // above, a lazy list of its own

                SettingsPage.ONLINE -> {
                    PanelCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (Online.allOff) "Arctern is fully offline. Each of these open services is optional:"
                                else "Arctern uses only the services turned on here:",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            for (service in Online.Service.entries) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .toggleable(
                                            value = Online.isOn(service),
                                            onValueChange = { Online.set(context, service, it) },
                                            role = Role.Switch,
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    // Long descriptions would otherwise run up to the switch.
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(service.title)
                                        Text(
                                            service.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Switch(checked = Online.isOn(service), onCheckedChange = null)
                                }
                                if (service.needsKey && Online.isOn(service)) FlighteraKeyField()
                            }
                            if (!Online.allOff) {
                                OutlinedButton(
                                    onClick = { for (service in Online.Service.entries) Online.set(context, service, false) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("Stay fully offline") }
                            }
                        }
                    }

                }

                SettingsPage.BACKUP -> {
                    PanelCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Export", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Back up or move the logbook: save a file on this phone, or send it with the share button beside. " +
                                    "CSV and JSON hold the flights; the ZIP backup holds everything, attached tracks and settings included, and restores it exactly.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val today = LocalDate.now()
                            // One file at a time: while one is written, none of them can be started.
                            val idle = saving == 0 && writing == 0
                            ExportRow("Save as CSV", filled = true, enabled = idle, onSave = { saveCsv.launch("arctern-export-$today.csv") }, shareLabel = "Share as CSV") {
                                export("arctern-export-$today.csv", "CSV file", "text/csv") { Csv.serialize(it) }
                            }
                            ExportRow("Save as JSON", filled = false, enabled = idle, onSave = { saveJson.launch("arctern-export-$today.json") }, shareLabel = "Share as JSON") {
                                export("arctern-export-$today.json", "JSON file", "application/json") { Csv.toJson(it) }
                            }
                            ExportRow("Save full backup (ZIP)", filled = false, enabled = idle, onSave = { saveBackup.launch("arctern-backup-$today.zip") }, shareLabel = "Share full backup") {
                                exportBackup()
                            }
                        }
                    }

                    // Under the export buttons, above the import one (it tells of both): when it shows at a tap on
                    // Share ("Writing the backup…"), it moves no button that finger could be on.
                    message?.let { MessageCard(it) }

                    PanelCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Import", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Import flights from a CSV file following the my.flightradar24.com export format (also compatible with this app's own export), restore an Arctern backup (ZIP), or add an airline icon pack or a seat map package (ZIP).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(onClick = { importLauncher.launch("*/*") }, modifier = Modifier.fillMaxWidth()) {
                                Text("Import CSV or ZIP")
                            }
                        }
                    }

                    // Only while there are neither flights nor land travels: loading them replaces the logbook; next to
                    // real land travels they would be errors, and deleting them in the Danger zone would delete those too.
                    if (flightsLoaded && flights.isEmpty() && storedLand?.isEmpty() == true) {
                        PanelCard {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Sample data", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Don't have any flights yet? Load a bundled set of sample flights to explore Arctern, then delete them any time.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    onClick = { confirmSample = true },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Load sample flights")
                                }
                            }
                        }
                    }

                    PanelCard(contentPadding = PaddingValues(0.dp)) {
                        GroupLine(Icons.Outlined.DeleteForever, "Danger zone", "Delete all flights", danger = true) {
                            dangerZone = true
                            // What the page says from here on is about its own backup.
                            message = null
                            backupFailed = false
                        }
                    }

                }

                SettingsPage.ABOUT -> {
                    PanelCard {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Arctern v$versionName · BSD 2-Clause License",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "Your logbook stays on this device; there is no account.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "The initial version of this app is based on Flybook by Luchowl.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.padding(top = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(20.dp),
                            ) {
                                Text(
                                    "Legal information",
                                    modifier = Modifier.clickable { legal = true },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    "Source code",
                                    modifier = Modifier.clickable { openLink(context, "https://github.com/u8cat/arctern") },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
            // What an export or import still under way says once done, after Back to the groups: below them.
            if (shown == null) message?.let { MessageCard(it) }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset format and units?") },
            text = {
                Text(
                    "This resets format and unit settings to the default values " +
                        "based on the device's language and region. " +
                        "Flights won't change.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Units.reset(context)
                    confirmReset = false
                }) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }

    pendingImport?.let { pending ->
        fun startImport(replace: Boolean) {
            pendingImport = null
            scope.launch {
                // Read (again only in the other time mode) and imported in the view model's scope.
                val report = vm.importCsv(pending.text, pending.utc, replace, pending.read?.takeIf { pending.readUtc == pending.utc })
                message = ImportCheck.summary(report, replace, backup = false)
                if (report.durationMismatches.isNotEmpty()) importReport = report
            }
        }
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Import ${pending.count} flight${if (pending.count == 1) "" else "s"}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Replace replaces only the flights (with their payments and tracks): what isn't in a CSV file stays.
                    Text(importQuestion(pending.count))
                    Text("Times in this file are", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        for (mode in TimeMode.entries) {
                            val utc = mode == TimeMode.UTC
                            Row(
                                Modifier.selectable(
                                    selected = pending.utc == utc,
                                    onClick = { pendingImport = pending.copy(utc = utc) },
                                    role = Role.RadioButton,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = pending.utc == utc, onClick = null)
                                Text(mode.label, modifier = Modifier.padding(start = 4.dp))
                            }
                        }
                    }
                    Text(
                        "Arctern's own exports are in UTC. For other files, check a flight with known times.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { startImport(replace = false) }) { Text("Add") }
                    TextButton(onClick = { startImport(replace = true) }) { Text("Replace all") }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) { Text("Cancel") }
            },
        )
    }

    // From the moment Add or Replace is tapped; the view model says how far it is once the file is open.
    (restoreProgress ?: restoring)?.let { RestoringSheet(it) }
    if (reading) ReadingSheet()

    pendingBackup?.let { backup ->
        fun dismiss() {
            pendingBackup = null
            backup.file.delete()
        }
        fun restore(replace: Boolean) {
            pendingBackup = null
            restoring = when {
                backup.seatMapsOnly -> RestoreProgress(0, 0, settings = false, seatMapPack = true, seatMaps = backup.seatMaps)
                backup.iconsOnly -> null // the sheet has no steps for icons
                else -> RestoreProgress(backup.flights, backup.tracks, settings = replace && backup.settings)
            }
            scope.launch {
                val report = try {
                    vm.restoreBackup(backup.file, replace)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    message = (e as? Backup.Invalid)?.message ?: (if (backup.seatMapsOnly) "Couldn't add the seat maps: " else "Couldn't restore the backup: ") + e.message
                    return@launch
                } finally {
                    restoring = null
                }
                fun airlines(n: Int) = "$n airline${if (n == 1) "" else "s"}"
                val pack = report.seatMapPack
                message = if (pack != null) {
                    buildString {
                        append(
                            when {
                                pack.added > 0 && pack.replaced > 0 -> "Added ${count(pack.added, "seat map")} and replaced ${pack.replaced} with the package's."
                                pack.added > 0 -> "Added ${count(pack.added, "seat map")}."
                                pack.replaced > 0 -> "Replaced ${count(pack.replaced, "seat map")} with the package's."
                                else -> "No seat maps were added."
                            },
                        )
                        fun were(n: Int) = if (n == 1) "was" else "were"
                        val same = "${pack.same} ${were(pack.same)} already here"
                        val kept = "${pack.kept} existing ${if (pack.kept == 1) "one" else "ones"} with the same name${if (pack.kept == 1) "" else "s"} stayed as ${if (pack.kept == 1) "it is" else "they are"}"
                        when {
                            pack.same > 0 && pack.kept > 0 -> append(" $same, and $kept.")
                            pack.same > 0 -> append(" $same.")
                            pack.kept > 0 -> append(" $kept.")
                        }
                        if (pack.skipped > 0) append(" ${count(pack.skipped, "seat map")} in the package couldn't be used.")
                    }
                } else if (backup.iconsOnly) {
                    if (replace) "The airline icons are now the pack's: ${airlines(report.icons)}."
                    else "Added ${if (report.icons == 1) "an icon" else "icons"} for ${airlines(report.icons)}. Airlines with an icon added earlier kept it."
                } else {
                    ImportCheck.summary(report, replace, backup = true, settings = replace && backup.settings)
                }
            }
        }
        AlertDialog(
            onDismissRequest = { dismiss() },
            title = { Text(if (backup.seatMapsOnly) "Add seat maps?" else if (backup.iconsOnly) "Add airline icons?" else "Restore an Arctern backup?") },
            text = {
                Text(
                    if (backup.seatMapsOnly) {
                        seatMapPackQuestion(backup.seatMaps)
                    } else if (backup.iconsOnly) {
                        iconPackQuestion(backup.icons)
                    } else {
                        restoreQuestion(backup, landTravels.size)
                    },
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { restore(replace = false) }) { Text("Add") }
                    TextButton(onClick = { restore(replace = true) }) {
                        Text(if (backup.seatMapsOnly) "Replace matching" else if (backup.iconsOnly) "Replace all icons" else "Replace all")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { dismiss() }) { Text("Cancel") }
            },
        )
    }

    if (conflict != null) {
        ConflictDialog(
            conflict = conflict,
            remaining = conflicts.size,
            onChoice = { vm.resolveConflict(conflict, it) },
            onEdit = { resolvingConflict = true },
        )
    } else {
        importReport?.let { report ->
            ImportReportDialog(report, onDismiss = { importReport = null })
        }
    }

    if (confirmSample) {
        AlertDialog(
            onDismissRequest = { confirmSample = false },
            title = { Text("Load sample flights?") },
            text = { Text("This adds a bundled set of sample flights to explore Arctern with. They are deleted as any other flights are: one by one, or with all flights in the Danger zone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmSample = false
                    scope.launch {
                        val parsed = withContext(Dispatchers.IO) {
                            Csv.read(context.assets.open("sample-flights.csv").bufferedReader(Charsets.UTF_8).use { it.readText() })
                        }
                        if (parsed.flights.isNotEmpty()) {
                            vm.replaceAllFlights(parsed)
                            message = "Loaded ${parsed.flights.size} sample flights"
                        } else {
                            message = "Failed to load sample data"
                        }
                    }
                }) { Text("Load") }
            },
            dismissButton = {
                TextButton(onClick = { confirmSample = false }) { Text("Cancel") }
            },
        )
    }
}

/** One unit preference as a row of segmented buttons. */
@OptIn(ExperimentalMaterial3Api::class)
/** A date written in [style], for its choice in Settings: "Mar 14, 2026", "14 Mar 2026"… */
internal fun dateChoice(style: DateStyle): String = Format.date(LocalDate.of(2026, 3, 14).toEpochDay() * 86_400_000L, style)

/** A number written in [style], for its choice in Settings: "1,234.5", "1.234,5"… */
internal fun numberChoice(style: NumberStyle): String = Format.sampleNumber(style)

/** A setting that is on or off: its [title] and what it means, and a switch; the whole row toggles it. */
@Composable
private fun SwitchRow(title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, onValueChange = onChange, role = Role.Switch),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp), // a gap however long the text
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * An export: saved to a file on the phone with the button, or sent elsewhere with the share button beside it; neither
 * unless [enabled].
 */
@Composable
private fun ExportRow(text: String, filled: Boolean, enabled: Boolean, onSave: () -> Unit, shareLabel: String, onShare: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (filled) Button(onClick = onSave, enabled = enabled, modifier = Modifier.weight(1f)) { Text(text) }
        else OutlinedButton(onClick = onSave, enabled = enabled, modifier = Modifier.weight(1f)) { Text(text) }
        OutlinedIconButton(onClick = onShare, enabled = enabled) { Icon(Icons.Default.Share, contentDescription = shareLabel) }
    }
}

/** One of [options], picked from a menu that shows each as [text] does. */
@Composable
private fun <T> ChoiceRow(title: String, options: List<T>, selected: T, text: (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(text(selected)) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (option in options) {
                    DropdownMenuItem(text = { Text(text(option)) }, onClick = { onSelect(option); open = false })
                }
            }
        }
    }
}

@Composable
private fun <T : UnitChoice> UnitRow(title: String, options: List<T>, selected: T, onSelect: (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, option ->
                SegmentedButton(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                ) { Text(option.short) }
            }
        }
    }
}

/**
 * The currency statistics show prices in: none (totals per currency), or one of the major currencies with exchange rates
 * ([ExchangeRates.CURRENCIES]) or one the logbook uses. Converting needs the exchange-rate service (Online services).
 */
@Composable
private fun CurrencyRow(selected: String, used: Set<String>, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val options = (ExchangeRates.CURRENCIES + used).toSortedSet().toList()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Currency for prices", style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                Text(selected.ifEmpty { "None: totals in each currency" })
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text("None: totals in each currency") }, onClick = { onSelect(""); open = false })
                for (code in options) DropdownMenuItem(text = { Text(code) }, onClick = { onSelect(code); open = false })
            }
        }
        if (selected.isNotEmpty() && !Online.isOn(Online.Service.EXCHANGE_RATES)) {
            Text(
                "Prices in other currencies are converted with the exchange rates that come with the app; turn on Exchange rates under Online services for the latest months.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Entries whose Duration column disagrees with their times: worth fixing in the source and importing again. */
@Composable
private fun ImportReportDialog(report: ImportCheck.Report, onDismiss: () -> Unit) {
    val limit = 100
    val count = report.durationMismatches.size
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Check $count duration${if (count == 1) "" else "s"}") },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("The Duration column of these flights disagrees with their times. Arctern uses the times; fix the source if they are wrong.")
                report.durationMismatches.take(limit).forEach { m ->
                    ReportItem(
                        flightLabel(m.flight),
                        "The file says ${Format.duration(m.fileMinutes)}; departure to arrival is ${Format.duration(m.timesMinutes)}.",
                    )
                }
                MoreLine(report.durationMismatches.size - limit)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
    )
}

@Composable
private fun ReportItem(title: String, detail: String) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MoreLine(more: Int) {
    if (more > 0) Text("…and $more more", style = MaterialTheme.typography.bodySmall)
}

/** The user's Flightera API key, hidden unless shown, kept as it is typed (and in backups, with the settings). */
@Composable
private fun FlighteraKeyField() {
    val context = LocalContext.current
    var key by remember { mutableStateOf(Online.flighteraKey) }
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = key,
        onValueChange = { key = it; Online.setFlighteraKey(context, it) },
        label = { Text("Flightera API key") },
        singleLine = true,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(onClick = { shown = !shown }) {
                Icon(if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = if (shown) "Hide the key" else "Show the key")
            }
        },
        supportingText = {
            Text(if (key.isBlank()) "Get one at flightera.net/en/data. A free key covers the last 7 days." else "Kept in backups, with the settings.")
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
