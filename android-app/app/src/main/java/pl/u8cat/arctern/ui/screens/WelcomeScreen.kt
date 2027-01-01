package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.RestoreProgress
import pl.u8cat.arctern.ui.statusColors
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.ImportCheck
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.Units
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where the app opens when the welcome screen ends. */
enum class StartWith { DASHBOARD, ADD_FLIGHT, IMPORT }

// The tour's pages, after the first page (new or returning), which is a screen of its own.
private const val FLIGHTS = 0
private const val STATS = 1
private const val ONLINE = 2
private const val READY = 3
private const val TOUR_PAGES = 4

private val servicesSaver = listSaver<Set<Online.Service>, String>(
    save = { set -> set.map { it.name } },
    restore = { names -> names.mapNotNull { n -> Online.Service.entries.find { it.name == n } }.toSet() },
)

/**
 * The welcome screen's restore of a backup, kept apart from the screen: it runs in the view model's scope, so it goes on
 * when the screen is made again meanwhile, and the screen on show once it is done closes the welcome.
 */
private object WelcomeRestore {
    /** The restore's sheet, from the moment the file is picked until the restore ends; null while none runs. */
    var running by mutableStateOf<RestoreProgress?>(null)

    /** A finished restore's message for the app's first screen, until the welcome ends with it. */
    var restored by mutableStateOf<String?>(null)

    /** Why the last restore failed, until the screen shows it. */
    var failed by mutableStateOf<String?>(null)
}

/** "1 flight", "2 flights". */
internal fun count(n: Int, what: String) = "$n $what${if (n == 1) "" else "s"}"

/**
 * Shown once, before the app. The first page asks whether the user is new or has an Arctern backup; restoring one ends
 * the welcome at once. New users get a short tour, choose the online services ([Online]), and see the formats taken
 * from the phone and how to start. Someone updating, who has flights already, sees only the online services.
 * [onDone] says where the app opens, and a message to show there.
 */
@Composable
fun WelcomeScreen(vm: ArcternViewModel = viewModel(), onDone: (StartWith, String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var existing by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { if (existing == null) existing = vm.hasFlights() }
    var services by rememberSaveable(stateSaver = servicesSaver) {
        mutableStateOf(Online.Service.entries.filter(Online::isOn).toSet())
    }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val restoring = WelcomeRestore.running
    var reading by remember { mutableStateOf(false) } // a picked file being opened and counted
    val progress by vm.restoreProgress.collectAsStateWithLifecycle()
    var touring by rememberSaveable { mutableStateOf(false) }
    val pager = rememberPagerState(pageCount = { TOUR_PAGES })

    fun finish(start: StartWith, message: String? = null) {
        Online.choose(context, services)
        onDone(start, message)
    }

    fun toggle(service: Online.Service, on: Boolean) {
        services = if (on) services - Online.rivals(service) + service else services - service
    }

    fun restore(backup: PendingBackup) {
        WelcomeRestore.running = RestoreProgress(backup.flights, backup.tracks, backup.settings)
        vm.viewModelScope.launch {
            try {
                val report = vm.restoreBackup(backup.file, replace = true)
                // What there is none of left out: "Restored 71 flights, 3 tracks and 47 seat maps."
                WelcomeRestore.restored =
                    "Restored ${ImportCheck.contents(report.imported, report.tracks, report.seatMaps, settings = false, iconAirlines = 0, landTravels = report.landTravels)}." +
                        if (backup.settings) " The settings are the backup's." else ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                WelcomeRestore.failed = (e as? Backup.Invalid)?.message ?: "Couldn't restore the backup: ${e.message}"
            } finally {
                WelcomeRestore.running = null
            }
        }
    }

    // A restore's end, also of one begun before the screen was made again. Restored: the welcome ends at once with the
    // services as the backup set them, so neither they nor the logbook can be changed by the tour. Failed: the reason
    // shows, and the tour offers the services as they are now (a backup's settings may have come in before the failure).
    val restored = WelcomeRestore.restored
    LaunchedEffect(restored) {
        if (restored == null) return@LaunchedEffect
        WelcomeRestore.restored = null
        Online.confirm(context)
        onDone(StartWith.DASHBOARD, restored)
    }
    val failed = WelcomeRestore.failed
    LaunchedEffect(failed) {
        if (failed == null) return@LaunchedEffect
        WelcomeRestore.failed = null
        error = failed
        services = Online.Service.entries.filter(Online::isOn).toSet()
    }

    fun loadSamples() {
        scope.launch {
            val parsed = withContext(Dispatchers.IO) {
                runCatching {
                    Csv.read(context.assets.open("sample-flights.csv").bufferedReader(Charsets.UTF_8).use { it.readText() })
                }.getOrDefault(Csv.Imported(emptyList()))
            }
            if (parsed.flights.isNotEmpty()) vm.replaceAllFlights(parsed)
            finish(
                StartWith.DASHBOARD,
                if (parsed.flights.isEmpty()) "Couldn't load the sample flights."
                else "Loaded ${parsed.flights.size} sample flights. They are deleted as any other flights are.",
            )
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        error = null
        scope.launch {
            reading = true
            val picked = try {
                withContext(Dispatchers.IO) { runCatching { readPicked(context, uri) }.getOrNull() }
            } finally {
                reading = false
            }
            when {
                picked is Picked.Archive && !picked.pending.iconsOnly && !picked.pending.seatMapsOnly -> restore(picked.pending)
                picked is Picked.Archive -> {
                    withContext(Dispatchers.IO) { picked.pending.file.delete() }
                    val what = if (picked.pending.seatMapsOnly) "a seat map package" else "an airline icon pack"
                    error = "This is $what, not a backup. It can be added later in Settings → Backup & Restore."
                }
                picked is Picked.Failed -> error = "${picked.reason} Nothing was changed."
                else -> error = "This file isn't an Arctern backup, so nothing was changed. " +
                    "A Flightradar24 or CSV export can be imported at the end of the tour."
            }
        }
    }

    BackHandler(enabled = restoring != null) {} // a restore can't stop halfway
    BackHandler(enabled = restoring == null && touring) {
        if (pager.currentPage > FLIGHTS) scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } else touring = false
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val hero = (maxHeight * 0.4f).coerceIn(220.dp, 340.dp)
            when (existing) {
                null -> Unit // a moment, while the logbook is checked
                true -> PageFrame(onBack = null, onSkip = null, position = null, button = "Open Arctern", arrow = false, onButton = {
                    finish(StartWith.DASHBOARD)
                }) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { OnlineContent(services, ::toggle) }
                }
                false -> AnimatedContent(
                    targetState = touring,
                    transitionSpec = {
                        val forward = targetState
                        slideInHorizontally { if (forward) it else -it } togetherWith slideOutHorizontally { if (forward) -it else it }
                    },
                    label = "welcome",
                ) { tour ->
                    if (tour) {
                        Tour(pager, hero, services, ::toggle, onLeave = { touring = false }, onFinish = ::finish, onSamples = ::loadSamples)
                    } else {
                        Box(Modifier.fillMaxSize()) {
                            ChoicePage(
                                error,
                                onNew = {
                                    error = null
                                    touring = true
                                },
                                onBackup = { backupLauncher.launch("*/*") },
                            )
                            // From the moment the file is picked; the view model says how far it is once it starts.
                            (progress ?: restoring)?.let { RestoringSheet(it) }
                            if (reading) ReadingSheet()
                        }
                    }
                }
            }
        }
    }
}

/**
 * The tour: its bars stay put while only the page between them follows the finger, and the dots with it. Back and
 * the back arrow go a page back, and from the first to [onLeave].
 */
@Composable
private fun Tour(
    pager: PagerState,
    hero: Dp,
    services: Set<Online.Service>,
    onToggle: (Online.Service, Boolean) -> Unit,
    onLeave: () -> Unit,
    onFinish: (StartWith) -> Unit,
    onSamples: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == READY
    PageFrame(
        onBack = { if (pager.currentPage > FLIGHTS) scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } else onLeave() },
        onSkip = { scope.launch { pager.animateScrollToPage(ONLINE) } },
        position = { pager.currentPage + pager.currentPageOffsetFraction },
        button = if (last) "Open Arctern" else "Next",
        arrow = !last,
        onButton = { if (last) onFinish(StartWith.DASHBOARD) else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
    ) {
        HorizontalPager(pager, Modifier.fillMaxSize(), verticalAlignment = Alignment.Top) { page ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                when (page) {
                    FLIGHTS -> TourContent(
                        hero,
                        title = "Every detail of every flight",
                        text = "Times, gates, seats, aircraft and price. Airports, airlines and distances fill " +
                            "themselves in. Attach a GPX or KML recording for the real times and the route flown.",
                    ) { FlightHero() }
                    STATS -> TourContent(
                        hero,
                        title = "Watch the travels add up",
                        text = "Delays, time in the air, emissions, records and milestones. Every route on a 3D globe or a 2D map.",
                    ) { StatsHero() }
                    ONLINE -> OnlineContent(services, onToggle)
                    else -> ReadyContent(onFinish, onSamples)
                }
            }
        }
    }
}

/** The first page: new to Arctern, or a backup to restore. */
@Composable
private fun ChoicePage(error: String?, onNew: () -> Unit, onBackup: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        val height = maxHeight
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = height)) {
            Spacer(Modifier.height(40.dp))
            Globe(Modifier.align(Alignment.CenterHorizontally).size((height * 0.34f).coerceIn(150.dp, 270.dp)))
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Welcome to Arctern", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    "A private flight logbook.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                )
            }
            if (error != null) {
                Surface(
                    modifier = Modifier
                        .padding(start = 16.dp, end = 16.dp, top = 20.dp)
                        .fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    shape = RoundedCornerShape(16.dp),
                    color = colors.error.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, colors.error.copy(alpha = 0.45f)),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = colors.error, modifier = Modifier.size(20.dp))
                        Text(error, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(24.dp))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoiceCard(filled = true, Icons.Default.Flight, "I'm new to Arctern", "A short tour, then set it up", onNew)
                ChoiceCard(
                    filled = false, Icons.Outlined.History,
                    if (error == null) "I have an Arctern backup" else "Choose another file",
                    "Restore flights, tracks and settings from a ZIP", onBackup,
                )
            }
            Text(
                "Coming from Flightradar24 or a spreadsheet? Choose “I'm new”: a CSV export can be imported at the end of the tour.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 24.dp),
            )
        }
    }
}

@Composable
private fun ChoiceCard(filled: Boolean, icon: ImageVector, title: String, text: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (filled) colors.primary else colors.surface,
        contentColor = if (filled) colors.onPrimary else colors.onSurface,
        border = if (filled) null else BorderStroke(1.dp, colors.outline),
        modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (filled) colors.onPrimary.copy(alpha = 0.16f) else colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = if (filled) colors.onPrimary else colors.onPrimaryContainer, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (filled) colors.onPrimary.copy(alpha = 0.85f) else colors.onSurfaceVariant,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = if (filled) colors.onPrimary else colors.onSurfaceVariant,
            )
        }
    }
}

/**
 * The bars around a page, which stay put: a back arrow and Skip at the top, the dots for [position] (none when null)
 * and the button at the bottom. Skip fades out on the way to the online services, which can't be skipped.
 */
@Composable
private fun PageFrame(
    onBack: (() -> Unit)?,
    onSkip: (() -> Unit)?,
    position: (() -> Float)?,
    button: String,
    arrow: Boolean,
    onButton: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Spacer(Modifier.weight(1f))
            if (onSkip != null && position != null) {
                val skippable by remember { derivedStateOf { position() < ONLINE - 0.5f } }
                TextButton(
                    onClick = onSkip,
                    enabled = skippable,
                    modifier = Modifier.graphicsLayer { alpha = (ONLINE - position()).coerceIn(0f, 1f) },
                ) { Text("Skip") }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), content = content)
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (position != null) Dots(position)
            Spacer(Modifier.weight(1f))
            Button(
                onClick = onButton,
                modifier = Modifier.height(52.dp).animateContentSize(),
                contentPadding = PaddingValues(start = 28.dp, end = if (arrow) 22.dp else 28.dp),
            ) {
                Text(button, style = MaterialTheme.typography.titleSmall)
                if (arrow) {
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** Where the tour is, as the page under the finger moves: the long dot slides from one page's dot to the next. */
@Composable
private fun Dots(position: () -> Float) {
    val colors = MaterialTheme.colorScheme
    val at = position()
    Row(
        Modifier.semantics { contentDescription = "Page ${at.roundToInt() + 1} of $TOUR_PAGES" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(TOUR_PAGES) { i ->
            val near = (1f - abs(at - i)).coerceIn(0f, 1f)
            Box(
                Modifier
                    .size(8.dp + 14.dp * near, 8.dp)
                    .clip(CircleShape)
                    .background(lerp(colors.outline, colors.primary, near)),
            )
        }
    }
}

/** A tour page: a picture [heroHeight] tall, then its [title] and [text]. */
@Composable
private fun TourContent(heroHeight: Dp, title: String, text: String, hero: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(heroHeight)
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center,
        content = hero,
    )
    Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The first tour page's picture: a flight card with its altitude profile, and an attached recording. */
@Composable
private fun BoxScope.FlightHero() {
    val colors = MaterialTheme.colorScheme
    val example = remember { LocalDate.of(2025, 3, 14).toEpochDay() * 86_400_000L }
    Surface(
        modifier = Modifier.align(Alignment.Center).width(272.dp).rotate(-3f),
        shape = RoundedCornerShape(18.dp),
        color = colors.surface,
        shadowElevation = 10.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "LH 400",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onPrimaryContainer,
                    modifier = Modifier.background(colors.primaryContainer, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 3.dp),
                )
                Text(
                    Format.dateWithWeekday(example),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Text("${Format.duration(12)} early", style = MaterialTheme.typography.labelMedium, color = statusColors.early)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("FRA", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                DashedLine(Modifier.weight(1f))
                Icon(Icons.Default.Flight, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp).rotate(90f))
                DashedLine(Modifier.weight(1f))
                Text("JFK", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (t in listOf(Format.time(10, 18), Format.duration(500), Format.time(13, 38))) {
                    Text(t, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            val profile = colors.tertiary
            Canvas(Modifier.fillMaxWidth().height(40.dp)) {
                val points = listOf(0 to 62, 14 to 50, 26 to 30, 40 to 14, 60 to 9, 120 to 9, 124 to 6, 220 to 6, 226 to 9, 280 to 10, 296 to 26, 310 to 46, 320 to 62)
                val line = Path()
                points.forEachIndexed { i, (x, y) ->
                    val px = x / 320f * size.width
                    val py = y / 64f * size.height
                    if (i == 0) line.moveTo(px, py) else line.lineTo(px, py)
                }
                drawPath(Path().apply { addPath(line); close() }, profile.copy(alpha = 0.14f))
                drawPath(line, profile, style = Stroke(2.dp.toPx()))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (chip in listOf("32K · Window", "A350-900")) {
                    Text(
                        chip,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.background(colors.surfaceVariant, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
    Surface(
        modifier = Modifier.align(Alignment.BottomStart).offset(x = 22.dp, y = (-22).dp).rotate(4f),
        shape = CircleShape,
        color = colors.surface,
        shadowElevation = 4.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Default.Route, contentDescription = null, tint = colors.tertiary, modifier = Modifier.size(14.dp))
            Text("Recording attached", style = MaterialTheme.typography.labelMedium, color = colors.tertiary)
        }
    }
}

@Composable
private fun DashedLine(modifier: Modifier) {
    val color = MaterialTheme.colorScheme.outline
    Canvas(modifier.height(2.dp)) {
        drawLine(
            color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
        )
    }
}

/** The second tour page's picture: a few totals, and routes on a sketch of a map. */
@Composable
private fun StatsHero() {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("FLIGHTS", "214", Modifier.weight(1f))
            StatTile("ROUND THE EARTH", "×" + "%.1f".format(Format.numberLocale, 13.4), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("IN THE AIR", "18${Format.UNIT_SPACE}days", Modifier.weight(1f))
            StatTile("ON TIME", "78%", Modifier.weight(1f))
        }
        val land = colors.outlineVariant
        val sea = colors.surface
        val dot = colors.onSurface
        val arcs = listOf(colors.secondary, colors.primary, colors.tertiary)
        Canvas(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(sea)) {
            val sx = size.width / 318f
            val sy = size.height / 120f
            fun p(x: Int, y: Int) = Offset(x * sx, y * sy)
            for (shape in listOf(
                listOf(0 to 70, 30 to 58, 52 to 66, 60 to 90, 44 to 120, 0 to 120),
                listOf(96 to 0, 170 to 0, 176 to 20, 150 to 40, 120 to 36, 104 to 18),
                listOf(210 to 30, 262 to 18, 318 to 24, 318 to 120, 262 to 120, 248 to 92, 262 to 70, 240 to 52),
            )) {
                drawPath(Path().apply {
                    shape.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * sx, y * sy) else lineTo(x * sx, y * sy) }
                    close()
                }, land)
            }
            val routes = listOf(Triple(p(40, 84), p(110, 4), p(236, 62)), Triple(p(40, 84), p(130, 40), p(280, 92)), Triple(p(140, 30), p(200, 10), p(262, 40)))
            routes.forEachIndexed { i, (a, c, b) ->
                drawPath(Path().apply { moveTo(a.x, a.y); quadraticTo(c.x, c.y, b.x, b.y) }, arcs[i], style = Stroke(2.dp.toPx()))
            }
            for (end in routes.flatMap { listOf(it.first, it.third) }.distinct()) {
                drawCircle(sea, 4.dp.toPx(), end)
                drawCircle(dot, 4.dp.toPx(), end, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, letterSpacing = 0.6.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** A globe with a few routes on it, for the first page. */
@Composable
private fun Globe(modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val plane = rememberVectorPainter(Icons.Default.Flight)
    val fill = colors.primary.copy(alpha = 0.08f)
    val rim = colors.primary.copy(alpha = 0.25f)
    val grid = colors.primary.copy(alpha = 0.14f)
    val arcs = listOf(colors.secondary, colors.primary, colors.tertiary)
    val ground = colors.background
    val tint = colors.onBackground
    Canvas(modifier) {
        val s = size.minDimension / 270f
        fun p(x: Int, y: Int) = Offset(x * s, y * s)
        val centre = p(135, 135)
        drawCircle(fill, 116 * s, centre)
        drawCircle(rim, 116 * s, centre, style = Stroke(1.5f * s))
        for (rx in listOf(42, 84)) {
            drawOval(grid, topLeft = p(135 - rx, 19), size = Size(2 * rx * s, 232 * s), style = Stroke(s))
        }
        drawLine(grid, p(19, 135), p(251, 135), s)
        drawLine(grid, p(35, 77), p(235, 77), s)
        drawLine(grid, p(35, 193), p(235, 193), s)
        val routes = listOf(Triple(p(70, 158), p(128, 52), p(204, 98)), Triple(p(96, 200), p(160, 150), p(218, 176)), Triple(p(58, 112), p(104, 52), p(168, 70)))
        routes.forEachIndexed { i, (a, c, b) ->
            drawPath(Path().apply { moveTo(a.x, a.y); quadraticTo(c.x, c.y, b.x, b.y) }, arcs[i], style = Stroke(2.5f * s, cap = StrokeCap.Round))
            for (end in listOf(a, b)) {
                drawCircle(ground, 5 * s, end)
                drawCircle(arcs[i], 5 * s, end, style = Stroke(2.5f * s))
            }
        }
        translate(120 * s, 82 * s) {
            rotate(62f, pivot = Offset(12 * s, 12 * s)) {
                with(plane) { draw(Size(24 * s, 24 * s), colorFilter = ColorFilter.tint(tint)) }
            }
        }
    }
}

/** The online services, each off until turned on; for someone updating, the only page. */
@Composable
private fun OnlineContent(services: Set<Online.Service>, onToggle: (Online.Service, Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(colors.primary.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.VerifiedUser, contentDescription = null, tint = colors.primary, modifier = Modifier.size(32.dp))
        }
        Text(
            "Private by design",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            "Your logbook stays on this phone: no account, no cloud, no tracking. A few open services can add to it. " +
                "Each stays off until you turn it on.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
        )
    }
    PanelCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp), contentPadding = PaddingValues(0.dp)) {
        // A service that needs the user's own key is set up later, in Settings.
        Online.Service.entries.filterNot { it.needsKey }.forEachIndexed { i, service ->
            if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant)
            val on = service in services
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = on, role = Role.Switch, onValueChange = { onToggle(service, it) })
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(service.title, style = MaterialTheme.typography.titleSmall)
                    Text(service.description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Switch(checked = on, onCheckedChange = null)
            }
        }
    }
    Row(
        Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (services.isEmpty()) Icons.Outlined.WifiOff else Icons.Outlined.Wifi,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Text(
            if (services.isEmpty()) "All off: Arctern is fully offline. Change this any time in Settings."
            else "${count(services.size, "service")} on. Change this any time in Settings.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

/** The last page: the formats and units taken from the phone, and how to start. */
@Composable
private fun ReadyContent(onStart: (StartWith) -> Unit, onSamples: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(statusColors.earlyContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Check, contentDescription = null, tint = statusColors.onEarlyContainer, modifier = Modifier.size(20.dp))
            }
            Text("All set", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        Text(
            "Formats and units come from the phone's language and region. Change them any time in Settings.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
        )
    }
    PanelCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
        FormatRow("Date", dateChoice(Units.dates))
        FormatRow("Clock", Units.clock.short)
        FormatRow("Numbers", numberChoice(Units.numbers))
        FormatRow("Distance and speed", "${Units.distance.short} · ${Units.speed.short}")
        FormatRow("Currency", Units.currency.ifEmpty { "None" })
    }
    Text(
        "Start with",
        style = MaterialTheme.typography.labelLarge,
        color = colors.onSurfaceVariant,
        modifier = Modifier.padding(start = 24.dp, top = 18.dp, bottom = 8.dp),
    )
    PanelCard(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), contentPadding = PaddingValues(0.dp)) {
        StartRow(Icons.Default.Add, colors.primary, "Add the first flight", "Its date, flight number and airports") {
            onStart(StartWith.ADD_FLIGHT)
        }
        HorizontalDivider(Modifier.padding(start = 62.dp), color = colors.outlineVariant)
        StartRow(Icons.Outlined.UploadFile, colors.tertiary, "Import from Flightradar24 or CSV", "All past flights in one go") {
            onStart(StartWith.IMPORT)
        }
        HorizontalDivider(Modifier.padding(start = 62.dp), color = colors.outlineVariant)
        StartRow(Icons.Outlined.AutoAwesome, colors.secondary, "Explore with sample flights", "Delete them any time", onSamples)
    }
}

@Composable
private fun FormatRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun StartRow(icon: ImageVector, accent: androidx.compose.ui.graphics.Color, title: String, text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = onClick).padding(start = 14.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
