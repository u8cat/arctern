package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.ui.SectionHeader
import pl.u8cat.arctern.util.Passport

/** How many years' passports the Dashboard shows under the all-time one. */
private const val SHELF = 3

/** Each year with flights taken (by flight date), the latest first, with how many. */
internal fun passportYears(flights: List<Flight>): List<Pair<Int, Int>> =
    flights.groupingBy { Passport.year(it.flightDate) }.eachCount().toSortedMap(compareByDescending { it }).map { it.key to it.value }

/**
 * The Dashboard's passports: the all-time one, then the latest [SHELF] years' ([years], from [passportYears]), then
 * "More passports" when there are more years. [onOpen] opens one (null: the all-time one).
 */
@Composable
internal fun MyPassports(years: List<Pair<Int, Int>>, onOpen: (Int?) -> Unit, onMore: () -> Unit) {
    SectionHeader("My passports")
    PanelCard(onClick = { onOpen(null) }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PassportCover(Modifier.width(84.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("All time", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Every flight, page by page: countries, aircraft, delays, emissions and more",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
    if (years.isNotEmpty()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (i in 0 until SHELF) {
                Box(Modifier.weight(1f)) { years.getOrNull(i)?.let { (y, n) -> PassportTile(y, y.toString(), count(n, "flight")) { onOpen(y) } } }
            }
        }
    }
    if (years.size > SHELF) {
        OutlinedButton(onClick = onMore, modifier = Modifier.fillMaxWidth()) { Text("More passports") }
    }
}

/** A passport's cover with its [title] and [detail] under it; a tap opens it. */
@Composable
private fun PassportTile(year: Int?, title: String, detail: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PassportCover(Modifier.fillMaxWidth(), year)
        Spacer(Modifier.height(6.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** Every passport: the all-time one ([total] flights), then each year's ([years]), the latest first. */
@Composable
internal fun PassportsScreen(years: List<Pair<Int, Int>>, total: Int, grid: LazyGridState, onOpen: (Int?) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            ScreenTopBar(
                title = "My passports",
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        LazyVerticalGrid(
            GridCells.Fixed(3), Modifier.fillMaxSize().padding(pad), state = grid, contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "all") { PassportTile(null, "All time", count(total, "flight")) { onOpen(null) } }
            items(years, key = { it.first }) { (y, n) -> PassportTile(y, y.toString(), count(n, "flight")) { onOpen(y) } }
        }
    }
}
