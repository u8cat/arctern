package pl.u8cat.arctern.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import pl.u8cat.arctern.ui.RestoreProgress
import pl.u8cat.arctern.ui.statusColors

/**
 * A backup being restored, from the welcome screen or Settings: a sheet listing what it puts back, each ticked once
 * done, and how far it is in all once that can be counted (the tracks; a seat map package's maps being added: how many
 * are saved), a running bar before. It stays until the restore is done: it can't be swiped away or closed with Back.
 * While it closes it keeps the furthest step it showed.
 */
@Composable
internal fun RestoringSheet(given: RestoreProgress) {
    // As a restore ends, the view model's progress is gone a moment before the sheet, and the screen hands back the
    // progress it opened the sheet with until the sheet has closed: the furthest one given stays shown instead.
    val reached = remember { Reached() }
    val progress = furthest(reached.progress, given)
    SideEffect { reached.progress = progress }
    val shown by animateFloatAsState(progress.fraction, label = "restore")
    // The steps run in this order: flights, then settings, then the tracks one by one.
    val current = when {
        !progress.flightsDone -> 0
        progress.settings && !progress.settingsDone -> 1
        else -> 2
    }
    ProgressSheet(if (progress.seatMapPack) "Adding seat maps" else "Restoring the logbook", fraction = if (measured(progress)) ({ shown }) else null) {
        if (progress.seatMapPack) {
            // Each map read, compared with the user's and saved in turn, counted from the first.
            Step(if (progress.seatMaps == 0) "Reading the package" else "Seat maps: ${progress.seatMapsDone} of ${progress.seatMaps}", done = false, active = true)
        } else {
            Step("${progress.flights} flight${if (progress.flights == 1) "" else "s"}", progress.flightsDone, current == 0)
            if (progress.settings) Step("Settings", progress.settingsDone, current == 1)
            if (progress.tracks > 0) {
                Step("Tracks: ${progress.tracksDone} of ${progress.tracks}", progress.tracksDone == progress.tracks, current == 2)
            }
        }
    }
}

/**
 * Whether a restore's bar shows how far it is ([RestoreProgress.fraction]): once the tracks (a package's maps) are being
 * counted. Before, a step done at once (the flights, the settings) can't say how far it is, so the bar runs meanwhile.
 */
internal fun measured(p: RestoreProgress): Boolean = if (p.seatMapPack) p.seatMaps > 0 else p.flightsDone && (!p.settings || p.settingsDone)

/** The furthest step a [RestoringSheet] has shown. */
private class Reached(var progress: RestoreProgress? = null)

/**
 * What a restore's sheet shows when handed [given], having shown [shown]: a restore only goes forward, so a step
 * before the one shown ([RestoreProgress.fraction]) leaves it as it is.
 */
internal fun furthest(shown: RestoreProgress?, given: RestoreProgress): RestoreProgress =
    if (shown != null && shown.fraction > given.fraction) shown else given

/**
 * A picked file being read until it is known what it holds, which takes seconds for a large backup or seat map
 * package: a sheet like [RestoringSheet], from the moment the file is picked until the choice of what to do with it.
 */
@Composable
internal fun ReadingSheet() {
    ProgressSheet("Reading the file", fraction = null) {
        Step("Checking what it holds", done = false, active = true)
    }
}

/**
 * The sheet of [RestoringSheet] and [ReadingSheet]: [title], its steps ([content]), and a bar filled to [fraction]
 * (running without one). It can't be swiped away or closed with Back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProgressSheet(title: String, fraction: (() -> Float)?, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden })
    ModalBottomSheet(
        onDismissRequest = {},
        sheetState = state,
        dragHandle = null,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
    ) {
        Column(
            Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.History, contentDescription = null, tint = colors.onPrimaryContainer)
            }
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
            if (fraction != null) LinearProgressIndicator(progress = fraction, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

/** One thing the restore puts back: ticked when [done], turning while [active], else a ring while it waits. */
@Composable
private fun Step(text: String, done: Boolean, active: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            when {
                done -> Icon(Icons.Default.Check, contentDescription = "Done", tint = statusColors.early, modifier = Modifier.size(18.dp))
                active -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                else -> Box(Modifier.size(12.dp).border(2.dp, colors.outline, CircleShape))
            }
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (done || active) colors.onSurface else colors.onSurfaceVariant,
        )
    }
}
