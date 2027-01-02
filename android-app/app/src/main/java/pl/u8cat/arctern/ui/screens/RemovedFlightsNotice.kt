package pl.u8cat.arctern.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.u8cat.arctern.data.RemovedFlights
import pl.u8cat.arctern.ui.ArcternViewModel

/**
 * Once after 0.1.8's update ([ArcternViewModel.removedFlights]): how many flights it took out, for airports the app
 * doesn't know, and that a backup of them was made, offered to share or save (a copy in the exports folder, as every
 * share). Shown until closed with its button; the backup stays in the app's own files.
 */
@Composable
internal fun RemovedFlightsNotice(vm: ArcternViewModel = viewModel()) {
    val removed by vm.removedFlights.collectAsStateWithLifecycle()
    val r = removed ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        // Only its buttons close it: the backup is offered this once.
        onDismissRequest = {},
        title = { Text("Flights taken out") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(removedText(r))
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    val copy = runCatching { withContext(Dispatchers.IO) { exportsDir(context) } }.getOrNull()?.let { vm.removedFlightsCopy(r, it) }
                    if (copy == null) problem = "Couldn't share the backup: the phone's storage isn't available or may be full."
                    else {
                        problem = null
                        runCatching { shareFile(context, copy, "application/zip", "Share the backup of the flights taken out") }
                            .onFailure { problem = "Couldn't share the backup: no app can take it." }
                    }
                }
            }) { Text("Share or save") }
        },
        dismissButton = { TextButton(onClick = vm::closeRemovedFlights) { Text("Close") } },
    )
}

/** What the message says of [r]: "3 flights name airports that aren't in the list of airports (ZZZ, QQQ), so …". */
internal fun removedText(r: RemovedFlights): String {
    val one = r.count == 1
    val codes = r.codes.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
    return if (one) {
        "1 flight names an airport that isn't in the list of airports$codes, so it was taken out of the logbook. A backup of " +
            "it, with its track and payments, was made first: share it or save it to keep it."
    } else {
        "${r.count} flights name airports that aren't in the list of airports$codes, so they were taken out of the logbook. " +
            "A backup of them, with their tracks and payments, was made first: share it or save it to keep them."
    }
}
