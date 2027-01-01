package pl.u8cat.arctern.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.OpenStreetMap
import pl.u8cat.arctern.util.Tracks

/** What a screen showing a flight can start: attaching a track ([attach]), Flightera's update ([updateOnline], when that service is on). */
internal class FlightActions(val attach: () -> Unit, val updateOnline: (() -> Unit)?)

/**
 * Attaching a track to [flight] (a file picked) and updating it from Flightera, with what they report: [content] gets
 * the [FlightActions] to start them. While values from the track or Flightera that differ from the user's are chosen
 * field by field, that screen shows instead of [content].
 */
@Composable
internal fun FlightActionsHost(flight: Flight, vm: ArcternViewModel, content: @Composable (FlightActions) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var trackResult by remember(flight.id) { mutableStateOf<ArcternViewModel.TrackResult?>(null) }
    var trackReview by remember(flight.id) { mutableStateOf<FlightMerge.Conflict?>(null) }
    var trackTooLarge by remember(flight.id) { mutableStateOf(false) }
    // A file that couldn't be read or attached, said in a dialog rather than taking the app down.
    var trackFailed by remember(flight.id) { mutableStateOf<String?>(null) }
    fun attach(name: String, text: String) {
        scope.launch {
            val result = try {
                vm.attachTrack(flight.id, name, text, online = OpenStreetMap.allowed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                trackFailed = "Something went wrong while attaching it. Try again."
                return@launch
            }
            trackReview = result.review // values that differ from the user's: decide them first
            trackResult = result
        }
    }
    // Flightera's update: asking, then what it filled in, and its values that differ, to choose field by field.
    var updating by remember(flight.id) { mutableStateOf(false) }
    var onlineResult by remember(flight.id) { mutableStateOf<ArcternViewModel.OnlineUpdate?>(null) }
    fun updateOnline() {
        updating = true
        scope.launch {
            val result = vm.updateFromFlightera(flight.id)
            updating = false
            trackReview = result.review // values that differ from the user's: decide them first
            onlineResult = result
        }
    }
    val trackPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            // Null when the file can't be read: gone meanwhile, refused or broken off by the app that has it, or too
            // big for the memory left.
            val read = withContext(Dispatchers.IO) {
                try {
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: uri.lastPathSegment ?: "track"
                    val stream = context.contentResolver.openInputStream(uri)
                    // null: over Tracks.MAX_FILE_BYTES; "" when the file can't be opened (then no track is found in it)
                    name to (stream?.use { Tracks.readFile(it) } ?: if (stream == null) "" else null)
                } catch (e: Exception) {
                    null
                } catch (e: OutOfMemoryError) {
                    null
                }
            }
            val text = read?.second
            when {
                read == null -> trackFailed = "The file couldn't be read."
                text == null -> trackTooLarge = true
                else -> attach(read.first, text)
            }
        }
    }
    // The track or Flightera disagrees with values already in the flight: compare and choose, field by field.
    BackHandler(enabled = trackReview != null) { trackReview = null }
    val review = trackReview
    if (review != null) {
        ConflictScreen(
            conflict = review,
            otherLabel = if (onlineResult != null) "From Flightera" else "From track",
            onSave = { keys ->
                vm.resolveConflict(review, keys)
                trackReview = null
            },
            onCancel = { trackReview = null },
        )
        return
    }
    trackFailed?.let { why ->
        AlertDialog(
            onDismissRequest = { trackFailed = null },
            title = { Text("Couldn't attach the track") },
            text = { Text(why) },
            confirmButton = { TextButton(onClick = { trackFailed = null }) { Text("OK") } },
        )
    }
    if (trackTooLarge) {
        AlertDialog(
            onDismissRequest = { trackTooLarge = false },
            title = { Text("File too large") },
            text = { Text("Track files of up to ${Tracks.MAX_FILE_BYTES shr 20} MB can be attached. A flight's GPX or KML track is much smaller.") },
            confirmButton = { TextButton(onClick = { trackTooLarge = false }) { Text("OK") } },
        )
    }
    trackResult?.let { r ->
        AlertDialog(
            onDismissRequest = { trackResult = null },
            title = { Text(if (r.points == 0) "No track found" else "Track attached") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (r.points == 0) {
                        Text("The file has no GPX or KML track points.")
                    } else {
                        Text("${r.points} points. Its length in the air is now the flight's distance.")
                        if (r.filled.isNotEmpty()) {
                            Text("Filled in from the track", style = MaterialTheme.typography.labelLarge)
                            r.filled.forEach { (label, value) -> Text("$label: $value", style = MaterialTheme.typography.bodySmall) }
                        }
                        if (r.review != null) {
                            Text(
                                "Values that differed from the flight's: " + r.review.fields.joinToString { it.label.lowercase() } + ".",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        r.notes.forEach {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { trackResult = null }) { Text("OK") } },
        )
    }
    if (updating) {
        AlertDialog(
            onDismissRequest = {},
            text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text("Asking Flightera…")
                }
            },
            confirmButton = {},
        )
    }
    onlineResult?.let { r ->
        AlertDialog(
            onDismissRequest = { onlineResult = null },
            title = {
                Text(when {
                    r.failed != null -> "Couldn't update"
                    r.filled.isEmpty() && r.review == null -> "Nothing new from Flightera"
                    else -> "Updated from Flightera"
                })
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    r.failed?.let { Text(it) }
                    if (r.filled.isNotEmpty()) Text("Filled in: " + r.filled.joinToString { it.lowercase() } + ".")
                    if (r.review != null) {
                        Text(
                            "Values that differed from the flight's: " + r.review.fields.joinToString { it.label.lowercase() } + ".",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    r.notes.forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { onlineResult = null }) { Text("OK") } },
        )
    }
    content(FlightActions(attach = { trackPicker.launch("*/*") }, updateOnline = if (Online.isOn(Online.Service.FLIGHTERA)) ::updateOnline else null))
}
