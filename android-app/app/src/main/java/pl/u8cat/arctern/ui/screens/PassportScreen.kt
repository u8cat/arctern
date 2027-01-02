package pl.u8cat.arctern.ui.screens

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.ArcternTheme
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.ui.isAppInDarkTheme
import pl.u8cat.arctern.util.ExchangeRates
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Milestones
import pl.u8cat.arctern.util.Money
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.Passport
import pl.u8cat.arctern.util.PassportMap
import pl.u8cat.arctern.util.PassportSettings
import pl.u8cat.arctern.util.RouteColors
import pl.u8cat.arctern.util.TimeStats
import pl.u8cat.arctern.util.Units

/** The passport's pages after its cover, in order; page n of [PAGES] is the n-th. */
private val PAGES = listOf(
    "Data page" to "",
    "Countries" to "The countries flown to",
    "Airports" to "Where the flights took off and landed",
    "Airlines" to "Who did the flying",
    "Aircraft" to "What the flights flew on",
    "Seats" to "Where the seats were",
    "Delay report" to "Time lost, and who to blame",
    "Money spent" to "What the flights cost",
    "Emissions" to "A passenger's share of the CO₂",
    "Records" to "The extremes",
    "Flying calendar" to "When the flights were",
    "Milestones" to "Along the way",
)

/** The pages' titles after the cover, in order. */
internal val passportPageTitles: List<String> get() = PAGES.map { it.first }

/**
 * [this] path, in the map's units (fractions of its width, [RouteLines]), as drawn [w] pixels wide. The map's paths are
 * drawn in pixels, not scaled up: Android 8.0 and 8.1 draw a scaled path rasterized at its own size and stretched, blurred.
 */
private fun Path.inPixels(w: Float): Path = Path().also { p ->
    p.addPath(this)
    p.transform(Matrix().apply { scale(w, w) })
}

/**
 * The land of the world map, read once from the bundled `map/world.pmtiles` ([PassportMap.readLand]), as one outline in
 * the map's units ([RouteLines]).
 */
private object PassportLand {
    @Volatile private var land: Path? = null

    /** The land last drawn, the width it was drawn at, and it in pixels: made once per width (on the main thread). */
    private var drawn: Triple<Path, Float, Path>? = null

    /** The land if read already. */
    val cached: Path? get() = land

    /** [land] [w] pixels wide ([inPixels]), as last made when it was for this width. */
    fun inPixels(land: Path, w: Float): Path =
        drawn?.takeIf { it.first === land && it.second == w }?.third ?: land.inPixels(w).also { drawn = Triple(land, w, it) }

    fun get(context: Context): Path = land ?: context.assets.open("map/world.pmtiles").buffered().use { PassportMap.readLand(it) }.let { rings ->
        Path().apply {
            for (ring in rings) {
                for (i in ring.indices step 2) if (i == 0) moveTo(ring[i], ring[i + 1] - PassportMap.top) else lineTo(ring[i], ring[i + 1] - PassportMap.top)
                close()
            }
        }
    }.also { land = it }
}

/**
 * Each route of a passport's map on its flat world map, one path per color band ([RouteColors.band]), least flown first:
 * a book's routes come by how often flown, so drawn so, the most flown are on top as before; a band's one color is
 * opaque, so its routes make one path. In the map's units: x as [PassportMap]'s, y from the map's top ([PassportMap.top]),
 * both fractions of its width. The latest few kept, so a page shown again draws at once.
 */
private object RouteLines {
    private val made = object : LinkedHashMap<Pair<List<Passport.Route>, Double>, List<Pair<RouteColors.Band, Path>>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<List<Passport.Route>, Double>, List<Pair<RouteColors.Band, Path>>>?): Boolean = size > 4
    }

    fun cached(routes: List<Passport.Route>, middle: Double): List<Pair<RouteColors.Band, Path>>? = synchronized(made) { made[routes to middle] }

    /** The routes' paths last drawn, the width they were drawn at, and they in pixels: made once per width (main thread). */
    private var drawn: Triple<List<Pair<RouteColors.Band, Path>>, Float, List<Pair<RouteColors.Band, Path>>>? = null

    /** [lines] [w] pixels wide ([inPixels]), as last made when they were for this width. */
    fun inPixels(lines: List<Pair<RouteColors.Band, Path>>, w: Float): List<Pair<RouteColors.Band, Path>> =
        drawn?.takeIf { it.first === lines && it.second == w }?.third
            ?: lines.map { (band, p) -> band to p.inPixels(w) }.also { drawn = Triple(lines, w, it) }

    /** [routes]' great circles on a map whose middle is [middle], by band: worked out off the main thread. */
    fun of(routes: List<Passport.Route>, middle: Double): List<Pair<RouteColors.Band, Path>> {
        val top = PassportMap.top
        val bands = java.util.EnumMap<RouteColors.Band, Path>(RouteColors.Band::class.java)
        for (r in routes) {
            val path = bands.getOrPut(RouteColors.band(r.flown)) { Path() }
            PassportMap.greatCircle(r.depLat, r.depLon, r.arrLat, r.arrLon, middle = middle).forEach { part ->
                for (i in part.indices step 2) if (i == 0) path.moveTo(part[i], part[i + 1] - top) else path.lineTo(part[i], part[i + 1] - top)
            }
        }
        // In the bands' order, the least flown first.
        return bands.entries.map { it.key to it.value }.also { synchronized(made) { made[routes to middle] = it } }
    }
}

/**
 * A flight passport, of all the flights taken ([ArcternViewModel.pastFlights]) or of [year]'s: its cover, then a page at
 * a time, swiped or stepped through, in its design's look for the theme; each page can be shared as a picture.
 */
@Composable
internal fun PassportScreen(vm: ArcternViewModel, year: Int?, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    // What the book is worked out from: the flights taken, the land travels that have left, the money settings...
    val inputs by vm.logbookInputs.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = isAppInDarkTheme()
    val look = passportLook(year, dark)
    // The money page's currency, rates and payment methods, as on Stats (whose rates it loads, and downloads when due).
    val ratesOn = Online.isOn(Online.Service.EXCHANGE_RATES)
    LaunchedEffect(Units.currency, ratesOn) { vm.refreshExchangeRatesIfNeeded() }
    // From the cache (LogbookCache): at once when nothing changed, else brought up to date off the main thread; worked out
    // afresh here only if that fails. Null while it isn't ready for what is now: the pages wait, nothing older shows.
    var loaded by remember { mutableStateOf<Pair<Passport.Book, pl.u8cat.arctern.util.LogbookInputs>?>(null) }
    LaunchedEffect(inputs, year) {
        val given = inputs ?: return@LaunchedEffect
        val book = try {
            vm.logbookCache.result(given).books[year]
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: withContext(Dispatchers.Default) {
            Passport.Book.of(given.flights, given.aircraft, given.ref, given.ref?.taxiTimes ?: TaxiTimes(), year, given.currency, given.rates, given.payments, given.now, given.landTravels)
        }
        loaded = book to given
    }
    val book = remember(inputs, loaded) {
        val given = inputs
        loaded?.takeIf { given != null && it.second.sameAs(given) }?.first
            ?: vm.logbookCache.latest?.takeIf { given != null && it.inputs.sameAs(given) }?.books?.get(year)
    }
    // It opens on the data page; the cover is one page back.
    val pager = rememberPagerState(initialPage = 1) { PAGES.size + 1 }
    // Each page's drawing, to share as a picture.
    val layers = remember { mutableStateMapOf<Int, GraphicsLayer>() }
    fun pageName(page: Int) = if (page == 0) "Cover" else PAGES[page - 1].first
    fun fileName(page: Int) = "arctern-passport-" + (year?.let { "$it-" } ?: "") + pageName(page).lowercase().replace(' ', '-') + ".png"
    // The page drawn now, shown in a sheet first; from there it is shared, or saved from the share sheet.
    var picture by remember { mutableStateOf<PagePicture?>(null) }
    // Read where the pages are drawn: changed before a picture is taken, so the page is drawn (recorded) afresh first.
    var redraw by remember { mutableIntStateOf(0) }
    fun open() {
        val page = pager.currentPage
        val layer = layers[page] ?: return
        scope.launch {
            redraw++
            withFrameNanos {}
            withFrameNanos {}
            picture = PagePicture(page, layer.toImageBitmap(), dark)
        }
    }
    // For a picture in the other look, the page is drawn off screen ([offLayer]), the one shown staying as it is.
    var offPage by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    val offLayer = rememberGraphicsLayer()
    fun redraw(p: PagePicture, inDark: Boolean) {
        scope.launch {
            val image = if (inDark == dark) {
                layers[p.page]?.toImageBitmap() ?: return@launch
            } else {
                offPage = p.page to inDark
                // Composed, then drawn (recorded).
                withFrameNanos {}
                withFrameNanos {}
                offLayer.toImageBitmap().also { offPage = null }
            }
            picture = PagePicture(p.page, image, inDark)
        }
    }
    fun share(p: PagePicture) {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    File(exportsDir(context), fileName(p.page)).apply {
                        outputStream().use { p.image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                }
                shareFile(context, file, "image/png", "Share the page")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.widget.Toast.makeText(context, "Couldn't share the page: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    picture?.let { p ->
        // On the data page, the user's details when they are on it.
        val details = if (p.page != 1 || !PassportSettings.personal) emptyList() else listOfNotNull(
            "name".takeIf { PassportSettings.Detail.NAME in PassportSettings.shown && (PassportSettings.surname + PassportSettings.givenNames).isNotBlank() },
            "photo".takeIf { PassportSettings.Detail.PHOTO in PassportSettings.shown && PassportSettings.photoFile(context).exists() },
        )
        PagePictureSheet(
            p, pageName(p.page),
            listOfNotNull(
                if (p.page == 0) "The cover" else "Page ${p.page} of ${PAGES.size}",
                "%,d × %,d pixels".format(Format.numberLocale, p.image.width, p.image.height),
                details.takeIf { it.isNotEmpty() }?.joinToString(" and ", prefix = "with the "),
            ).joinToString(" · "),
            onDark = { redraw(p, it) },
            onPicture = { share(p) },
            onDismiss = { picture = null },
        )
    }
    Scaffold(
        topBar = {
            ScreenTopBar(
                title = if (year == null) "Passport" else "Passport $year",
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    IconButton(onClick = ::open) { Icon(Icons.Outlined.Share, contentDescription = "Share or save this page as a picture") }
                },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(bottom = 16.dp)) {
            offPage?.let { (page, inDark) ->
                ArcternTheme(dark = inDark) {
                    // As wide as a page of the pager, taking no room: recorded, never shown.
                    Box(Modifier.offscreen().fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = 480.dp).drawWithContent { offLayer.record { this@drawWithContent.drawContent() } }) {
                            book?.let { PassportPage(page, it, passportLook(year, inDark), year, inDark) }
                        }
                    }
                }
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp), pageSpacing = 16.dp) { i ->
                val layer = rememberGraphicsLayer()
                SideEffect { layers[i] = layer }
                Box(
                    // The cover lower down, outside its picture.
                    Modifier.fillMaxSize().padding(top = if (i == 0) 28.dp else 4.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    // Recorded inside the scroll, so a page shared as a picture is whole, not just the part on screen.
                    Box(
                        Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState())
                            .drawWithContent { redraw; layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) },
                    ) {
                        if (book != null) PassportPage(i, book, look, year, dark) else PassportWaiting(i, year, dark)
                    }
                }
            }
            val page = pager.currentPage
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                // From the page being scrolled to, so quick taps each count.
                OutlinedIconButton(onClick = { scope.launch { pager.animateScrollToPage((pager.targetPage - 1).coerceAtLeast(0)) } }, enabled = page > 0) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous page")
                }
                Text(
                    if (page == 0) "Cover" else "${PAGES[page - 1].first} · $page of ${PAGES.size}",
                    Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedIconButton(onClick = { scope.launch { pager.animateScrollToPage((pager.targetPage + 1).coerceAtMost(PAGES.size)) } }, enabled = page < PAGES.size) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next page")
                }
            }
        }
    }
}

/** Page [i] of the passport ([year]'s, in [look], [dark] or light): the cover, the data page or an inner page. */
@Composable
private fun PassportPage(i: Int, book: Passport.Book, look: PassportLook, year: Int?, dark: Boolean) {
    when (i) {
        0 -> PassportCover(Modifier.fillMaxWidth(0.8f), year, dark)
        1 -> DataPage(book, look)
        else -> InnerPage(i, book, look)
    }
}

/** Laid out at its own size, with no height limit, but taking no room: what it draws is recorded, not shown. */
private fun Modifier.offscreen() = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity))
    layout(0, 0) { placeable.place(0, 0) }
}

// ---------- the data page ----------

/** The data page: the flight passport's band, the map of every route, the user's details when shown, the totals, the flags and the machine-readable lines. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DataPage(book: Passport.Book, look: PassportLook) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(look.page).drawBehind { paper(look) }.border(1.dp, look.pageEdge, shape)) {
        Box(Modifier.fillMaxWidth().height(64.dp)) {
            Canvas(Modifier.fillMaxSize().clipToBounds()) { drawArt(look.art.band, look.symbols, size.width / 358f, size.height / 64f) }
            Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 14.dp)) {
                Text("FLIGHT PASSPORT" + (book.year?.let { " $it" } ?: ""), color = look.title, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Arctern", color = look.bandText, fontFamily = FontFamily.Serif, fontSize = 14.sp, letterSpacing = 1.sp)
            }
        }
        RouteMap(book.routes, book.mapMiddle, look, Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp))
        if (PassportSettings.personal) Personal(book, look)
        Column(Modifier.padding(horizontal = 14.dp).padding(top = if (PassportSettings.personal) 0.dp else 14.dp)) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(look.line))
            Spacer(Modifier.height(10.dp))
            val hours = book.airMinutes / 60
            val stats = listOf(
                Triple("FLIGHTS", "%,d".format(Format.numberLocale, book.flights.size), ""),
                Triple("DISTANCE", Format.distance(book.km), ""),
                // Minutes under an hour: "0 h" would say the flights never flew.
                if (book.airMinutes in 1L..59L) Triple("IN THE AIR", book.airMinutes.toString(), " m")
                else Triple("IN THE AIR", "%,d".format(Format.numberLocale, hours), " h"),
                Triple("COUNTRIES", book.countries.size.toString(), ""),
                Triple("AIRPORTS", book.airports.size.toString(), ""),
                Triple("AIRLINES", book.airlines.size.toString(), ""),
            )
            stats.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    row.forEach { (k, v, u) ->
                        Column(Modifier.weight(1f)) {
                            Text(k, color = look.label, fontSize = 10.sp, letterSpacing = 0.8.sp)
                            Text(v + u, color = look.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (book.countries.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                    book.countries.take(16).forEach { CountryFlag(it.name, it.iata, height = 15.dp) }
                    if (book.countries.size > 16) Text("+${book.countries.size - 16}", color = look.label, fontSize = 12.sp)
                }
            }
        }
        val named = PassportSettings.personal && PassportSettings.Detail.NAME in PassportSettings.shown
        val (line1, line2) = Passport.mrz(
            if (named) PassportSettings.surname else "", if (named) PassportSettings.givenNames else "",
            book.flights.size, book.km, book.airMinutes / 60, book.countries.size, book.airports.size, book.airlines.size,
        )
        Text(
            line1 + "\n" + line2,
            Modifier.fillMaxWidth().background(look.mrzBackground).padding(horizontal = 14.dp, vertical = 8.dp).semantics { contentDescription = "Machine-readable lines" },
            color = look.mrzText, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, lineHeight = 15.sp, maxLines = 2, softWrap = false,
        )
    }
}

/** The user's photo and details, those shown in Settings → Flight passport. */
@Composable
private fun Personal(book: Passport.Book, look: PassportLook) {
    val context = LocalContext.current
    val shown = PassportSettings.shown
    val version = PassportSettings.photoVersion
    // From the last read when it is that version still, so a page drawn again shows it at once.
    val photo by produceState(PassportPhoto.read?.takeIf { it.first == version }?.second, version) {
        value = withContext(Dispatchers.IO) {
            // Scaled down: the page needs no more, and a huge photo can't run the phone out of memory.
            PassportSettings.readPhoto(context, 1024)?.asImageBitmap()
        }.also { PassportPhoto.read = version to it }
    }
    val details = buildList {
        if (PassportSettings.Detail.NAME in shown) {
            add("SURNAME" to PassportSettings.surname.uppercase().ifBlank { "—" })
            add("GIVEN NAMES" to PassportSettings.givenNames.uppercase().ifBlank { "—" })
        }
        if (PassportSettings.Detail.HOME in shown) add("HOME AIRPORT" to (book.home ?: "—"))
        if (PassportSettings.Detail.MOST_FLOWN in shown) add("MOST FLOWN" to (book.mostFlown ?: "—"))
        if (PassportSettings.Detail.SINCE in shown) add("FLYING SINCE" to (book.since?.let { Format.date(it) } ?: "—"))
        if (PassportSettings.Detail.ISSUED in shown) add("DATE OF ISSUE" to Format.date(System.currentTimeMillis()))
    }
    if (details.isEmpty() && (PassportSettings.Detail.PHOTO !in shown || photo == null)) return
    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (PassportSettings.Detail.PHOTO in shown && photo != null) {
            Box(Modifier.width(88.dp).height(112.dp).clip(RoundedCornerShape(6.dp)).background(look.photo), contentAlignment = Alignment.Center) {
                photo?.let { Image(it, contentDescription = "Photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            details.chunked(2).forEach { pair ->
                Row {
                    pair.forEach { (k, v) ->
                        Column(Modifier.weight(1f)) {
                            Text(k, color = look.label, fontSize = 10.sp, letterSpacing = 0.8.sp)
                            Text(v, color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** The user's photo as last read, with its [PassportSettings.photoVersion]. */
private object PassportPhoto {
    @Volatile var read: Pair<Int, ImageBitmap?>? = null
}

/**
 * Every route on the flat world map, colored by how often it was flown, as the Map tab colors them; the map's middle at
 * longitude [middle], the land moved with it and drawn once more beside itself so it runs on across the edges.
 */
@Composable
private fun RouteMap(routes: List<Passport.Route>, middle: Double, look: PassportLook, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val land by produceState(PassportLand.cached) { value = withContext(Dispatchers.IO) { PassportLand.get(context) } }
    // The routes' paths, worked out off the main thread once for these routes (as kept, when they were lately): none
    // meanwhile, never another book's.
    val lines = remember(routes, middle) { mutableStateOf(RouteLines.cached(routes, middle)) }
    LaunchedEffect(lines) {
        if (lines.value == null) lines.value = withContext(Dispatchers.Default) { RouteLines.of(routes, middle) }
    }
    val top = PassportMap.top
    val height = PassportMap.bottom - top
    Box(
        modifier.fillMaxWidth().aspectRatio(1f / height).clipToBounds()
            .semantics { contentDescription = "Map of the routes" }
            .drawWithCache {
                val w = size.width
                fun at(x: Float, y: Float) = Offset(x * w, (y - top) * w)
                val ends = routes.flatMap { listOf(at(PassportMap.x(it.depLon, middle), PassportMap.y(it.depLat)), at(PassportMap.x(it.arrLon, middle), PassportMap.y(it.arrLat))) }
                    .distinctBy { (it.x * 10).toInt() to (it.y * 10).toInt() }
                // The land and the routes in pixels, made once per width (and again once they are read).
                val shores = land?.let { PassportLand.inPixels(it, w) }
                val bands = lines.value?.let { RouteLines.inPixels(it, w) }
                val stroke = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round)
                // The land's outlines are of a map whose middle is 0°: moved left by the middle's share of the world.
                val shift = (((-middle / 360.0) % 1.0 + 1.0) % 1.0).toFloat() * w
                onDrawBehind {
                    shores?.let {
                        withTransform({ translate(left = shift) }) { drawPath(it, look.land) }
                        withTransform({ translate(left = shift - w) }) { drawPath(it, look.land) }
                    }
                    bands?.forEach { (band, p) -> drawPath(p, Color(band.color(look.dark)), style = stroke) }
                    ends.forEach {
                        drawCircle(look.page, radius = 2.2.dp.toPx(), center = it)
                        drawCircle(look.dot, radius = 1.6.dp.toPx(), center = it)
                    }
                }
            },
    )
}

// ---------- the other pages ----------

/** Page [n] (2 to [PAGES]'s size) in its frame: the head, the content, "ARCTERN" and its number at the foot. */
@Composable
private fun InnerPage(n: Int, book: Passport.Book, look: PassportLook) {
    val (title, subtitle) = PAGES[n - 1]
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(look.page).drawBehind { paper(look) }.border(1.dp, look.pageEdge, shape)) {
        PassportPageHead(title, subtitle, look)
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (book.flights.isEmpty()) {
                Text("Flights fill this page once they have left.", color = look.label, fontSize = 14.sp)
            } else when (n) {
                2 -> CountriesPage(book, look)
                3 -> AirportsPage(book, look)
                4 -> AirlinesPage(book, look)
                5 -> AircraftPage(book, look)
                6 -> SeatsPage(book, look)
                7 -> DelaysPage(book, look)
                8 -> MoneyPage(book, look)
                9 -> EmissionsPage(book, look)
                10 -> RecordsPage(book, look)
                11 -> CalendarPage(book, look)
                12 -> MilestonesPage(book, look)
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) {
            Text("ARCTERN", Modifier.weight(1f), color = look.label, fontSize = 11.sp, letterSpacing = 3.sp)
            Text("$n / ${PAGES.size}", color = look.label, fontSize = 11.sp, letterSpacing = 3.sp)
        }
    }
}

@Composable
private fun Label(text: String, look: PassportLook) =
    Text(text, color = look.label, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.2.sp)

@Composable
private fun Big(value: String, unit: String, sub: String, look: PassportLook, size: TextUnit = 40.sp) {
    Column {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = look.accent, fontSize = size, fontWeight = FontWeight.Bold, lineHeight = (size.value + 4).sp)
            Text(unit, color = look.accent, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 6.dp))
        }
        if (sub.isNotEmpty()) Text(sub, color = look.label, fontSize = 13.sp)
    }
}

@Composable
private fun Fact(label: String, value: String, sub: String, look: PassportLook, modifier: Modifier = Modifier) {
    Column(modifier) {
        Label(label, look)
        Text(value, color = look.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (sub.isNotEmpty()) Text(sub, color = look.label, fontSize = 12.sp)
    }
}

/** Two [Fact]s side by side; a null one leaves its half empty. */
@Composable
private fun Facts(look: PassportLook, a: Triple<String, String, String>?, b: Triple<String, String, String>?) {
    if (a == null && b == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f)) { a?.let { Fact(it.first, it.second, it.third, look) } }
        Box(Modifier.weight(1f)) { b?.let { Fact(it.first, it.second, it.third, look) } }
    }
}

@Composable
private fun BarRow(left: String, right: String, share: Float, look: PassportLook, leading: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        leading?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(left, Modifier.weight(1f), color = look.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(right, color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(look.track)) {
                Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(look.bar))
            }
        }
    }
}

/** Parts of a whole as one bar, with a legend. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Parts(parts: List<Pair<String, Double>>, look: PassportLook, color: (Int, String) -> Int = { i, _ -> i }, value: (Double) -> String) {
    val total = parts.sumOf { it.second }.takeIf { it > 0 } ?: return
    Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        parts.forEachIndexed { i, (k, v) ->
            Box(Modifier.weight((v / total).toFloat().coerceAtLeast(0.005f)).fillMaxHeight().background(look.parts[color(i, k) % look.parts.size]))
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        parts.forEachIndexed { i, (k, v) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(look.parts[color(i, k) % look.parts.size]))
                Text("$k ${value(v)}", color = look.text, fontSize = 12.sp)
            }
        }
    }
}

/** A cabin's color, the same on every page: first, business, premium economy, economy, then any other. */
@Suppress("UNUSED_PARAMETER") // the shape Parts asks for; a cabin's place in the list doesn't matter
private fun cabinColor(index: Int, cabin: String): Int = when (cabin.trim().lowercase()) {
    "first" -> 0
    "business" -> 1
    "premium economy" -> 2
    "economy" -> 3
    else -> 4
}

/** Bars by year or month, the [highlight]ed one red; the first and last [label]ed under them. */
@Composable
private fun YearBars(values: List<Pair<Int, Double>>, highlight: Int?, look: PassportLook, description: String, label: (Int) -> String) {
    if (values.isEmpty()) return
    val top = values.maxOf { it.second }.takeIf { it > 0 } ?: 1.0
    Column {
        Row(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = description }, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
            values.forEach { (y, v) ->
                Box(
                    Modifier.weight(1f).fillMaxHeight((v / top).toFloat().coerceAtLeast(0.03f)).clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                        .background(if (y == highlight) look.highlight else look.bar),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text(label(values.first().first), Modifier.weight(1f), color = look.label, fontSize = 11.sp)
            Text(label(values.last().first), color = look.label, fontSize = 11.sp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CountriesPage(book: Passport.Book, look: PassportLook) {
    val reached = book.continents.count { it.countries.isNotEmpty() }
    val abroad = book.countries.getOrNull(1)
    val new = book.newCountries
    Big(
        book.countries.size.toString(), if (book.countries.size == 1) " country" else " countries",
        "$reached of ${book.continents.size} continents" + when {
            // A year's: the countries first reached that year.
            book.year != null -> if (new.isEmpty()) "" else if (new.size <= 3) " · new: " + new.joinToString(", ") { it.name } else " · ${new.size} new"
            else -> abroad?.let { " · first abroad: ${it.name}, ${Passport.year(it.first.flightDate)}" } ?: ""
        },
        look,
    )
    // All of them in the all-time passport (how far there is to go); a year's only those it reached.
    book.continents.filter { book.year == null || it.countries.isNotEmpty() }.forEach { c ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text(c.name, Modifier.weight(1f), color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(if (c.total > 0) "${c.countries.size} of ${c.total}" else c.countries.size.toString(), color = look.label, fontSize = 13.sp)
            }
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(look.track)) {
                if (c.total > 0) Box(Modifier.fillMaxWidth(c.countries.size.toFloat() / c.total).fillMaxHeight().background(look.bar))
            }
            if (c.countries.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    c.countries.forEach { CountryFlag(it.name, it.iata, height = 15.dp) }
                }
            }
        }
    }
}

private fun place(a: Airport?): String = a?.let { listOf(it.city.ifBlank { it.name }, it.iata.ifBlank { it.icao }).filter { s -> s.isNotBlank() }.joinToString(" · ") }.orEmpty()

private fun latitude(lat: Double) = "%.1f° %s".format(Format.numberLocale, abs(lat), if (lat >= 0) "N" else "S")

@Composable
private fun AirportsPage(book: Passport.Book, look: PassportLook) {
    val home = book.home?.let { h -> book.airports.firstOrNull { it.code == h } }
    Big(book.airports.size.toString(), if (book.airports.size == 1) " airport" else " airports", home?.let { "Home airport: ${it.code}" + if (it.city.isNotBlank()) ", ${it.city}" else "" }.orEmpty(), look)
    Label("MOST VISITED", look)
    val top = book.airports.take(5)
    val most = top.firstOrNull()?.flights ?: 1
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        top.forEach { a -> BarRow(listOf(a.code, a.city).filter { it.isNotBlank() }.joinToString("  "), a.flights.toString(), a.flights.toFloat() / most, look) }
    }
    Facts(
        look,
        book.north?.let { Triple("NORTHERNMOST", place(it), latitude(it.lat)) },
        book.south?.let { Triple("SOUTHERNMOST", place(it), latitude(it.lat)) },
    )
}

@Composable
private fun AirlinesPage(book: Passport.Book, look: PassportLook) {
    // As the aircraft page without a type: a hint, not "0 airlines".
    if (book.airlines.isEmpty()) {
        Text("Flights with an airline show here.", color = look.label, fontSize = 14.sp)
        return
    }
    val rest = book.airlines.drop(5)
    Big(
        book.airlines.size.toString(), if (book.airlines.size == 1) " airline" else " airlines",
        if (rest.isEmpty()) "" else "and ${count(rest.size, "other airline")} (${count(rest.sumOf { it.flights }, "flight")})", look,
    )
    val top = book.airlines.take(5)
    val most = top.firstOrNull()?.flights ?: 1
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        top.forEach { a ->
            // Each logo in a slot of one width, centered, so the names and bars line up whatever its shape; straight on
            // the page, judged by the cards' rule against the page's own color (as a card's surface): a one-color logo
            // that would all but vanish in the page's text color, one with a part that would vanish on a dark page on
            // its light disc, else as it is.
            BarRow(a.name, if (a.flights == 1) "1 flight" else "${a.flights} flights", a.flights.toFloat() / most, look) {
                Box(Modifier.width(64.dp).height(36.dp).clipToBounds(), contentAlignment = Alignment.Center) {
                    ArcternTheme(dark = look.dark) {
                        MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(surface = look.page, onSurface = look.text)) {
                            AirlineIcon(a.sample, size = 28.dp)
                        }
                    }
                }
            }
        }
    }
    val longest = book.airlines.maxByOrNull { it.lastYear - it.firstYear }?.takeIf { it.lastYear > it.firstYear }
    val newest = book.airlines.maxByOrNull { it.firstDate }?.takeIf { book.airlines.size > 1 }
    // Two by two, without a gap for one that's missing (as on the calendar).
    listOfNotNull(
        longest?.let { Triple("LONGEST TOGETHER", it.name, "since ${it.firstYear}, ${count(it.lastYear - it.firstYear, "year")}") },
        newest?.let { Triple("NEWEST", it.name, "first flown in ${it.firstYear}") },
    ).chunked(2).forEach { Facts(look, it[0], it.getOrNull(1)) }
}

/** "3 months", "24 years": months below 24 months, whole years from then on. */
private fun span(months: Int): String = if (months < 24) count(months, "month") else "${months / 12} years"

/** "3 months old", "24 years old". */
private fun age(months: Int): String = span(months) + " old"

@Composable
private fun AircraftPage(book: Passport.Book, look: PassportLook) {
    val most = book.types.firstOrNull()
    if (most != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Label("MOST FLOWN AIRCRAFT", look)
                Text(most.name, color = look.accent, fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp)
                Text(
                    listOfNotNull(if (most.flights == 1) "1 flight" else "${most.flights} flights", (most.minutes / 60).takeIf { it > 0 }?.let { "$it h on board" }).joinToString(" · "),
                    color = look.label, fontSize = 13.sp,
                )
            }
            Icon(Icons.Filled.Flight, contentDescription = null, tint = look.accent.copy(alpha = 0.85f), modifier = Modifier.size(84.dp))
        }
    } else {
        Text("Flights with an aircraft type show here.", color = look.label, fontSize = 14.sp)
    }
    if (book.makers.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Label("${book.types.size} TYPE${if (book.types.size == 1) "" else "S"} FROM ${book.makers.size} MAKER${if (book.makers.size == 1) "" else "S"}", look)
            Parts(book.makers.map { it.first to it.second.toDouble() }, look) { it.toInt().toString() }
        }
    }
    book.tail?.let { t ->
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f)) {
                Label("SAME AIRCRAFT MOST OFTEN", look)
                Text(t.registration, color = look.text, fontFamily = FontFamily.Monospace, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                Text(listOf(t.type, "${t.flights.size} flights").filter { it.isNotBlank() }.joinToString(" · "), color = look.label, fontSize = 12.sp)
            }
            Column {
                t.flights.takeLast(4).forEach { f ->
                    Text(
                        Format.date(f.flightDate) + "  " + Format.code(f.departureIata, f.departureIcao) + " " + Format.code(f.arrivalIata, f.arrivalIcao),
                        color = look.text, fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                    )
                }
            }
        }
    }
    if (book.oldest != null && book.newest != null) {
        Facts(
            look,
            Triple("OLDEST", book.oldest.type, "${age(book.oldest.months)}, in ${Passport.year(book.oldest.flight.flightDate)}"),
            Triple("NEWEST", book.newest.type, "${age(book.newest.months)}, in ${Passport.year(book.newest.flight.flightDate)}"),
        )
    }
}

/**
 * The flights the seats page's window, middle and aisle leave out, so that all add up to the book's: [withoutSeat]
 * without a seat, [withoutType] with a seat given as none of those ("3 flights without a seat; 1 with a seat not given as
 * window, middle or aisle"); null when none is left out.
 */
internal fun seatsLeftOut(withoutSeat: Int, withoutType: Int): String? {
    val typeless = "with a seat not given as window, middle or aisle"
    return when {
        withoutSeat > 0 && withoutType > 0 -> "${count(withoutSeat, "flight")} without a seat; $withoutType $typeless"
        withoutSeat > 0 -> "${count(withoutSeat, "flight")} without a seat"
        withoutType > 0 -> "${count(withoutType, "flight")} $typeless"
        else -> null
    }
}

@Composable
private fun SeatsPage(book: Passport.Book, look: PassportLook) {
    book.favoriteSeat?.takeIf { book.favoriteSeatTimes > 1 }?.let { seat ->
        Column {
            Label("FAVORITE SEAT", look)
            Text(seat, color = look.accent, fontFamily = FontFamily.Monospace, fontSize = 44.sp, fontWeight = FontWeight.Medium)
            Text("${book.favoriteSeatTimes} times", color = look.label, fontSize = 13.sp)
        }
    }
    val positions = book.positions.filter { it.label.isNotBlank() }
    if (positions.isNotEmpty()) {
        val most = positions.maxOf { it.count }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            positions.forEach { BarRow(it.label, it.count.toString(), it.count.toFloat() / most, look) }
        }
    }
    seatsLeftOut(book.withoutSeat, book.seatWithoutType)?.let { Text(it, color = look.label, fontSize = 12.sp) }
    val cabins = book.cabins.filter { it.label.isNotBlank() }
    if (book.favoriteSeatTimes <= 1 && positions.isEmpty() && cabins.isEmpty()) {
        Text("Flights with a seat by the window, in the middle or on the aisle, or a cabin, show here.", color = look.label, fontSize = 14.sp)
    }
    if (cabins.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Label("CABIN", look)
            Parts(cabins.map { it.label to it.count.toDouble() }, look, ::cabinColor) { it.toInt().toString() }
        }
    }
}

/**
 * What the delay report says under the time lost, in Stats' terms: that time is every minute late added up (Stats' total
 * delay); late flights are those not on time, [TimeStats.ON_TIME_MINUTES] or more late.
 */
internal fun delayLines(d: TimeStats.Delays): List<String> {
    val late = d.count - d.onTimeCount
    return listOf(
        "All delays of ${count(d.count, "flight")} added up",
        "$late of ${d.count} arrived ${TimeStats.ON_TIME_MINUTES} minutes or more late",
    )
}

/** Stats' average delay: per flight, early arrivals as none ("0 m" without any delay). */
internal fun averageDelay(d: TimeStats.Delays): String =
    Format.duration(d.averageLateMinutes.roundToInt()).let { if (it == "—") "0${Format.UNIT_SPACE}m" else it }

@Composable
private fun DelaysPage(book: Passport.Book, look: PassportLook) {
    val d = book.delays
    if (d.count == 0) {
        Text("Flights with both their planned and actual arrival times show here.", color = look.label, fontSize = 14.sp)
        return
    }
    val lost = d.totalLateMinutes
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label("LOST TO DELAYS", look)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            "%02d".format(lost / 60).forEach { Flap(it, look) }
            Text("h", color = look.label, fontSize = 15.sp, modifier = Modifier.padding(start = 2.dp, end = 8.dp, bottom = 4.dp))
            "%02d".format(lost % 60).forEach { Flap(it, look) }
            Text("m", color = look.label, fontSize = 15.sp, modifier = Modifier.padding(start = 2.dp, bottom = 4.dp))
        }
        for (line in delayLines(d)) Text(line, color = look.label, fontSize = 13.sp)
    }
    Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (d.onTimeCount > 0) Box(Modifier.weight(d.onTimeCount.toFloat()).fillMaxHeight().background(look.bar))
        if (d.count > d.onTimeCount) Box(Modifier.weight((d.count - d.onTimeCount).toFloat()).fillMaxHeight().background(look.highlight))
    }
    Facts(
        look,
        // Rounded and spaced as on Stats.
        Triple("ON TIME", Format.percent(d.onTimeShare), "less than ${TimeStats.ON_TIME_MINUTES} minutes late"),
        Triple("AVERAGE DELAY", averageDelay(d), "per flight, early ones as none"),
    )
    d.worst?.let { w ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Label("WORST DELAY", look)
            val f = w.flight
            Text(
                listOf(Format.duration(w.minutes).uppercase(), f.flightNumber, "${Format.code(f.departureIata, f.departureIcao)}-${Format.code(f.arrivalIata, f.arrivalIcao)}")
                    .filter { it.isNotBlank() }.joinToString("   "),
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(look.board).padding(horizontal = 12.dp, vertical = 10.dp),
                color = look.boardText, fontFamily = FontFamily.Monospace, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            // The date below the board: on it, it would be cut off.
            Text(Format.dateWithWeekday(f.flightDate), color = look.label, fontSize = 12.sp)
        }
    }
    val best = book.punctual.maxByOrNull { it.delays.onTimeShare }
    val worst = book.punctual.minByOrNull { it.delays.onTimeShare }?.takeIf { it != best }
    Facts(
        look,
        best?.let { Triple("MOST PUNCTUAL", it.label, "${Format.percent(it.delays.onTimeShare)} on time") },
        worst?.let { Triple("LEAST PUNCTUAL", it.label, "${Format.percent(it.delays.onTimeShare)} on time") },
    )
}

/** A split-flap digit. */
@Composable
private fun Flap(c: Char, look: PassportLook) {
    Box(
        Modifier.width(34.dp).height(46.dp).clip(RoundedCornerShape(6.dp))
            .background(look.flap)
            .then(if (look.flapEdge.alpha > 0f) Modifier.border(1.dp, look.flapEdge, RoundedCornerShape(6.dp)) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(c.toString(), color = look.flapText, fontFamily = FontFamily.Monospace, fontSize = 28.sp)
    }
}

/**
 * The money page's fine print, as Stats' on spending: that fees and cashback count, and why trips with a price are left
 * out of the total ([added] of [Money.Spend.trips] are in it); [ratesOn]: exchange rates may be downloaded.
 */
internal fun moneyNote(s: Money.Spend, added: Int, ratesOn: Boolean): String = buildString {
    append("Each payment counts with its fee or cashback.")
    val left = s.trips - added
    if (s.target.isNotEmpty() && left > 0) {
        append(if (added == 0) " No trip with a price can be added up in ${s.target}." else " ${count(left, "trip")} with a price ${if (left == 1) "is" else "are"} left out of the total.")
    }
    if (s.unvalued.isNotEmpty()) append(" ${s.unvalued.joinToString()} ${if (s.unvalued.size == 1) "has" else "have"} no value: set one in Settings → Payments.")
    if (s.noCurrency) append(" A payment without a currency can't be converted: give it one.")
    if (s.unconverted.isNotEmpty()) {
        if (s.target !in ExchangeRates.CURRENCIES) {
            append(" There are no exchange rates for ${s.target}: choose another currency in Settings → Format & Units to see a total.")
        } else {
            append(" No exchange rate for ${s.unconverted.joinToString()}.")
            if (!ratesOn && s.unconverted.any { it in ExchangeRates.CURRENCIES }) append(" Turn on Exchange rates in Settings → Online services.")
        }
    }
    if (s.target.isEmpty()) append(" Choose a currency in Settings → Format & Units to see a total in it.")
}

/** A trip's airports in order, each connection's once: "PEK → FRA → JFK". */
internal fun tripRoute(trip: List<pl.u8cat.arctern.data.Flight>): String =
    trip.flatMap { listOf(Format.code(it.departureIata, it.departureIcao), Format.code(it.arrivalIata, it.arrivalIcao)) }
        .fold(mutableListOf<String>()) { out, code -> out.apply { if (lastOrNull() != code) add(code) } }
        .joinToString(" → ")

/** The big figure's size: smaller for a long amount, so it keeps to one line. */
private fun bigSize(value: String): TextUnit = when {
    value.length <= 10 -> 40.sp
    value.length <= 13 -> 32.sp
    else -> 26.sp
}

@Composable
private fun MoneyPage(book: Passport.Book, look: PassportLook) {
    val m = book.spending
    if (m == null) {
        Text("Flights with a price show here.", color = look.label, fontSize = 14.sp)
        return
    }
    val s = m.spend
    val total = s.total
    if (total != null) {
        // Whole units: the cents of a total say nothing.
        val text = Format.money(total, s.target, decimals = 0, sign = true)
        Big(text, "", if (m.flights == m.trips) count(m.flights, "flight") else "${count(m.flights, "flight")} on ${count(m.trips, "trip")}", look, bigSize(text))
        val unit = Units.distance
        // Side by side, without a gap for one that's missing (a single trip's average is the total).
        listOfNotNull(
            s.perTrip?.takeIf { m.trips > 1 }?.let { Triple("A TRIP ON AVERAGE", Format.money(it, s.target, sign = true), "") },
            s.perKm?.let { Triple("PER ${unit.short.uppercase()}", Format.money(it / unit.perKm, s.target, sign = true), "") },
        ).takeIf { it.isNotEmpty() }?.let { Facts(look, it[0], it.getOrNull(1)) }
    } else if (s.byCurrency.isNotEmpty()) {
        // Without a total, what was paid in each currency, as Stats lists it.
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Label("PAID", look)
            for ((code, sum) in s.byCurrency) {
                Row {
                    Text(if (code == "?") "No currency given" else code, Modifier.weight(1f), color = look.text, fontSize = 14.sp)
                    Text(Format.money(sum, if (code == "?") "" else code, sign = true), color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
    if (m.overTime.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // By year, the latest red; in a year's book by month, the most red (as CO₂).
            val bars = m.overTime
            if (book.year == null) {
                Label("SPENT PER YEAR", look)
                YearBars(bars, bars.lastOrNull()?.first, look, "Money spent per year") { it.toString() }
            } else {
                Label("SPENT PER MONTH", look)
                YearBars(bars, bars.maxByOrNull { it.second }?.first, look, "Money spent per month", ::monthShort)
            }
        }
    }
    if (m.byCabin.size > 1) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Label("BY CABIN", look)
            Parts(m.byCabin, look, ::cabinColor) { Format.money(it, s.target, decimals = 0, sign = true) }
        }
    }
    val most = m.most?.takeIf { m.trips > 1 }?.let { (trip, cost) ->
        Triple("THE MOST FOR ONE TRIP", Format.money(cost, s.target, sign = true), tripRoute(trip) + " · " + Format.date(trip.first().flightDate))
    }
    val points = s.byPoints.map { (label, n) ->
        Triple(label.uppercase(), java.text.NumberFormat.getNumberInstance(Format.numberLocale).apply { maximumFractionDigits = 0 }.format(n), "")
    }
    // The trip that cost the most across the page, its airports and date on one line where they fit; the points two by
    // two, without a gap for one that's missing (as on the calendar).
    most?.let { (label, value, sub) -> Fact(label, value, sub, look, Modifier.fillMaxWidth()) }
    points.chunked(2).forEach { Facts(look, it[0], it.getOrNull(1)) }
    Text(moneyNote(s, m.trips, Online.isOn(Online.Service.EXCHANGE_RATES)), color = look.label, fontSize = 11.5.sp, lineHeight = 16.sp)
}

@Composable
private fun EmissionsPage(book: Passport.Book, look: PassportLook) {
    val e = book.emissions
    if (e.flights == 0) {
        Text("Flights with a distance show here.", color = look.label, fontSize = 14.sp)
        return
    }
    Big(Format.mass(e.co2), " CO₂", "a passenger's share, ${count(e.flights, "flight")}", look)
    Facts(
        look,
        Triple("CLIMATE IMPACT", Format.mass(e.withNonCo2) + " CO₂e", "with contrails and other effects at altitude"),
        Triple("A FLIGHT ON AVERAGE", Format.mass(e.co2 / e.flights) + " CO₂", ""),
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // By year, the latest red; in a year's book by month, the most red.
        val bars = book.emissionsOverTime
        if (book.year == null) {
            Label("CO₂ PER YEAR", look)
            YearBars(bars, bars.lastOrNull()?.first, look, "CO₂ per year") { it.toString() }
        } else {
            Label("CO₂ PER MONTH", look)
            YearBars(bars, bars.maxByOrNull { it.second }?.first, look, "CO₂ per month", ::monthShort)
        }
    }
    if (book.emissionsByCabin.size > 1) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Label("BY CABIN", look)
            Parts(book.emissionsByCabin, look, ::cabinColor) { Format.mass(it) }
        }
    }
    Facts(
        look,
        book.mostEmissions?.let { (f, kg) ->
            Triple("THE MOST IN ONE FLIGHT", Format.mass(kg) + " CO₂", "${Format.code(f.departureIata, f.departureIcao)} → ${Format.code(f.arrivalIata, f.arrivalIcao)}" + if (f.cabinClass.isNotBlank()) ", ${Milestones.cabinInText(f.cabinClass)}" else "")
        },
        Triple("METHANE · NITROUS OXIDE", Format.mass(e.ch4Mass, significant = 2) + " · " + Format.mass(e.n2oMass, significant = 3), "as gases, not CO₂e"),
    )
    Text("Estimated by distance and class with the UK government’s emission factors.", color = look.label, fontSize = 11.5.sp, lineHeight = 16.sp)
}

@Composable
private fun RecordsPage(book: Passport.Book, look: PassportLook) {
    val r = book.records
    @Composable
    fun record(label: String, value: String, sub: String) {
        Column(Modifier.fillMaxWidth()) {
            Label(label, look)
            Text(value, color = look.accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = look.label, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(look.line))
        }
    }
    fun route(f: pl.u8cat.arctern.data.Flight) = "${Format.code(f.departureIata, f.departureIcao)} → ${Format.code(f.arrivalIata, f.arrivalIcao)}"
    r.longestDistance?.let { record("LONGEST FLIGHT", Format.distance(it.value), route(it.flight) + " · " + Format.date(it.flight.flightDate)) }
    r.shortestDistance?.let { record("SHORTEST FLIGHT", Format.distance(it.value), route(it.flight) + " · " + Format.date(it.flight.flightDate)) }
    book.farthest?.let { (a, km) -> record("FARTHEST FROM HOME", Format.distance(km), place(a)) }
    r.mostTimeZones?.let { record("MOST TIME ZONES IN ONE FLIGHT", Format.duration((it.value * 60).toInt()), route(it.flight)) }
    r.fastest?.let { record("FASTEST", (if (it.estimated) "~" else "") + Format.speed(it.value), route(it.flight) + " · " + Format.date(it.flight.flightDate)) }
}

/**
 * A month's days side by side, a cell each in its [shades]' color (see-through: none), 2 dp apart, their corners rounded
 * 1.5 dp: drawn at once, where and as large as a [Row] of them at equal weights would lay them out (its room shared out
 * in whole pixels, the pixels left over one each to the first), rather than as a box each.
 */
@Composable
private fun DayCells(shades: List<Color>, modifier: Modifier) {
    Canvas(modifier) {
        val space = 2.dp.roundToPx()
        // As Row measures children of weight 1: the room less the gaps, shared out, rounded, the rest one by one.
        val room = (size.width.roundToInt() - (shades.size - 1) * space).coerceAtLeast(0)
        val each = room.toFloat() / shades.size
        var left = room - shades.size * each.roundToInt()
        val corner = 1.5.dp.toPx()
        var x = 0
        for (shade in shades) {
            val one = left.sign
            left -= one
            val w = maxOf(0, each.roundToInt() + one)
            if (shade.alpha > 0f) {
                drawRoundRect(shade, Offset(x.toFloat(), 0f), Size(w.toFloat(), size.height), CornerRadius(minOf(corner, minOf(w.toFloat(), size.height) / 2f)))
            }
            x += w + space
        }
    }
}

@Composable
private fun CalendarPage(book: Passport.Book, look: PassportLook) {
    val most = book.days.values.maxOrNull() ?: 1
    // A year's has 29 February only in a leap year.
    val february = if (book.year == null || java.time.Year.isLeap(book.year.toLong())) 29 else 28
    val lengths = listOf(31, february, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(if (book.year == null) "THE DAYS FLOWN, ALL YEARS" else "THE DAYS FLOWN IN ${book.year}", look)
        Column(Modifier.semantics { contentDescription = "The days of the year flown on" }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            "JFMAMJJASOND".forEachIndexed { m, letter ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(letter.toString(), Modifier.width(12.dp), color = look.label, fontSize = 9.sp)
                    val shades = (1..31).map { day ->
                        val n = book.days[(m + 1) * 100 + day] ?: 0
                        when {
                            day > lengths[m] -> Color.Transparent
                            n == 0 -> look.shades[0]
                            n * 3 <= most -> look.shades[1]
                            n * 3 <= most * 2 -> look.shades[2]
                            else -> look.shades[3]
                        }
                    }
                    DayCells(shades, Modifier.weight(1f).height(7.dp))
                }
            }
        }
    }
    val bars = book.flightsOverTime.map { it.first to it.second.toDouble() }
    // The busiest bar as the busiest month is: ties to the latest.
    val busiest = Passport.busiest(book.flightsOverTime)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (book.year == null) {
            Label("FLIGHTS PER YEAR", look)
            YearBars(bars, busiest?.first, look, "Flights per year") { it.toString() }
        } else {
            Label("FLIGHTS PER MONTH", look)
            YearBars(bars, busiest?.first, look, "Flights per month", ::monthShort)
        }
    }
    val month = book.busiestMonth?.let { Triple("BUSIEST MONTH", it.label, count(it.flights, "flight")) }
    val day = book.busiestDay?.let { Triple("BUSIEST DAY", count(it.flights, "flight"), it.label) }
    val gap = book.longestGap?.let { (a, b) ->
        val days = ((b.flightDate - a.flightDate) / 86_400_000L).toInt()
        val months = Passport.monthsBetween(a.flightDate, b.flightDate)
        // Days below two months, then months, then years (as an aircraft's age).
        Triple("LONGEST ON THE GROUND", if (months >= 2) span(months) else count(days, "day"), Format.date(a.flightDate) + " – " + Format.date(b.flightDate))
    }
    // As the busiest month and day: only with 2 flights or more.
    val year = busiest?.takeIf { book.year == null && it.second > 1 }?.let { Triple("BUSIEST YEAR", it.first.toString(), count(it.second, "flight")) }
    // Two by two, without a gap for one that's missing.
    listOfNotNull(year, month, day, gap).chunked(2).forEach { Facts(look, it[0], it.getOrNull(1)) }
}

@Composable
private fun MilestonesPage(book: Passport.Book, look: PassportLook) {
    // The round numbers of flights, the distances, each new country and cabin, and the latest flight; the others (a new
    // airport, airline, type or the same aircraft again) show in each flight's details.
    val kinds = setOf(Milestones.Kind.NTH_FLIGHT, Milestones.Kind.DISTANCE, Milestones.Kind.NEW_COUNTRY, Milestones.Kind.NEW_CLASS)
    // A year's opens with its first flight and ends with its last ("Latest" while the year lasts), numbered among all.
    val year = book.year
    val current = year == null || year >= java.time.LocalDate.now().year
    // A flight already there with a milestone isn't listed again as the first or last.
    val reached = book.milestones.filter { it.kind in kinds }
    val listed = reached.map { it.flight.id }.toSet()
    val picked = buildList {
        if (year != null && book.flights.size > 1) {
            book.flights.firstOrNull()?.takeIf { it.id !in listed }?.let { add("First of $year, the ${Milestones.ordinal(book.number - book.flights.size + 1)}" to it) }
        }
        reached.forEach { m -> add(m.text to m.flight) }
        book.flights.lastOrNull()?.takeIf { it.id !in listed }?.let { add((if (current) "Latest" else "Last of $year") + ", the ${Milestones.ordinal(book.number)}" to it) }
    }.distinctBy { it.second.id to it.first }
    Column {
        picked.forEachIndexed { i, (text, f) ->
            val last = i == picked.lastIndex
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.width(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.padding(top = 3.dp).size(12.dp).clip(RoundedCornerShape(6.dp)).background(if (i == 0 || last) look.highlight else look.bar))
                    if (!last) Box(Modifier.width(2.dp).height(36.dp).background(look.line))
                }
                Column(Modifier.padding(bottom = if (last) 0.dp else 8.dp)) {
                    Text(text, color = look.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        Format.date(f.flightDate) + " · ${Format.code(f.departureIata, f.departureIcao)} → ${Format.code(f.arrivalIata, f.arrivalIcao)}",
                        color = look.label, fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

/** "Jan" … "Dec" for 1 … 12. */
private fun monthShort(month: Int): String = Passport.MONTHS[month - 1].take(3)

/** Page [page] of the passport drawn as a picture, in the [dark] look or the light one. */
private class PagePicture(val page: Int, val image: ImageBitmap, val dark: Boolean)

/** [p] shown first, as it will go out, with what it is ([title], [detail]); the Picture item shares it (or saves it, from the share sheet). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PagePictureSheet(p: PagePicture, title: String, detail: String, onDark: (Boolean) -> Unit, onPicture: () -> Unit, onDismiss: () -> Unit) {
    // Open all the way, no half-open step: one Back closes it.
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(seatPalette().background).padding(14.dp)) {
                Image(
                    p.image, contentDescription = "$title as a picture",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp), contentScale = ContentScale.Fit,
                )
                Spacer(Modifier.height(8.dp))
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // The page in the dark design or the light one; it opens in the theme's.
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp).toggleable(value = p.dark, role = Role.Switch, onValueChange = onDark)
                    .padding(horizontal = 24.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(Icons.Outlined.DarkMode, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                Text("Dark design", Modifier.weight(1f), fontSize = 15.sp)
                Switch(checked = p.dark, onCheckedChange = null)
            }
            SheetItem(Icons.Outlined.Image, "Picture", "To an app, or saved to this phone") {
                onPicture()
                scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() }
            }
        }
    }
}

