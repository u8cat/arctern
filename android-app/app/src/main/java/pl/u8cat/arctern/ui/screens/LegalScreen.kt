package pl.u8cat.arctern.ui.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.ScreenTopBar

/**
 * What the Legal information screen lists: Arctern's own licence, then each third-party work the app ships whose
 * licence asks for a notice. The licence texts are plain-text assets (assets/licenses/, flag-icons' in assets/flags/).
 */
internal object Legal {
    /** A third-party work: its licence text is the asset [text], or null where a [link] to the licence is enough. */
    class Notice(val name: String, val license: String, val text: String?, val about: String, val link: String? = null)

    const val ARCTERN = "licenses/Arctern.txt"
    private const val APACHE = "licenses/Apache-2.0.txt"
    private const val APACHE_2 = "Apache License 2.0"
    private const val JETBRAINS = "Copyright JetBrains s.r.o. and contributors."

    val software = listOf(
        Notice(
            "Flybook", "MIT License", "licenses/Flybook.txt",
            "The initial version of Arctern is based on Flybook by Luchowl.",
        ),
        Notice(
            "Android Jetpack (AndroidX)", APACHE_2, APACHE,
            "Jetpack Compose, Room, Navigation, Lifecycle and the other Android Jetpack libraries. Copyright " +
                "The Android Open Source Project.",
        ),
        Notice(
            "Kotlin standard library", APACHE_2, APACHE,
            "Copyright JetBrains s.r.o. and Kotlin Programming Language contributors.",
        ),
        Notice("kotlinx.coroutines", APACHE_2, APACHE, JETBRAINS),
        Notice("kotlinx.serialization", APACHE_2, APACHE, JETBRAINS),
        Notice("JetBrains Java Annotations", APACHE_2, APACHE, JETBRAINS),
        Notice(
            "Guava: ListenableFuture", APACHE_2, APACHE,
            "Used by the Android Jetpack libraries. Copyright The Guava Authors.",
        ),
        Notice(
            "MapLibre Native", "BSD 2-Clause License", "licenses/MapLibre-Native-Android.txt",
            "Draws the globe and the map. The notice also covers the libraries built into it, and MapLibre's gesture " +
                "library.",
        ),
        Notice("MapLibre Java", APACHE_2, APACHE, "GeoJSON and geometry for the map. Copyright MapLibre contributors and Mapbox."),
        Notice("OkHttp and Okio", APACHE_2, APACHE, "The map's downloads. Copyright Square, Inc."),
        Notice("Gson", APACHE_2, APACHE, "Used by the map. Copyright Google LLC."),
        Notice("Timber", APACHE_2, APACHE, "Used by the map. Copyright Jake Wharton."),
        Notice("AndroidSVG", APACHE_2, APACHE, "Draws airline icons you add as SVG files."),
        Notice(
            "desugar_jdk_libs",
            "GNU GPL v2 with the Classpath Exception",
            "licenses/GPL-2.0-with-Classpath-Exception.txt",
            "Lets the app use newer Java features on older Android versions. Based on OpenJDK, Copyright " +
                "Oracle and/or its affiliates.",
        ),
    )

    val data = listOf(
        Notice("mwgg/Airports", "MIT License", "licenses/mwgg-Airports.txt", "Airport time zones."),
        Notice("flag-icons", "MIT License", "flags/LICENSE", "Country flags."),
        Notice(
            "OpenStreetMap", "Open Database License", null,
            "Map data © OpenStreetMap contributors: the world map that comes with the app (from Protomaps) and the " +
                "map detail from OpenFreeMap (© OpenMapTiles) shown when Map detail is on.",
            link = "https://www.openstreetmap.org/copyright",
        ),
        Notice(
            "Noto Sans", "SIL Open Font License 1.1", "licenses/Noto-Sans-OFL.txt",
            "The map's labels. Copyright 2022 The Noto Project Authors.",
        ),
        Notice(
            "OpenTravelData", "CC BY 4.0", null,
            "The cities airports are sold under (such as New York for Newark) are adapted from OpenTravelData.",
            link = "https://creativecommons.org/licenses/by/4.0/",
        ),
        Notice(
            "UK greenhouse gas conversion factors", "Open Government Licence v3.0", null,
            "Emission estimates. Contains public sector information licensed under the Open Government Licence v3.0.",
            link = "https://www.nationalarchives.gov.uk/doc/open-government-licence/version/3/",
        ),
    )

    /**
     * A licence text as paragraphs that wrap to the screen: the lines of a paragraph are joined, except after a short
     * line (a title, an address) and before a numbered or lettered item, which keep their line break.
     */
    fun paragraphs(text: String): List<String> =
        text.replace("\r\n", "\n").split(Regex("\n[ \t]*\n")).mapNotNull { block ->
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) return@mapNotNull null
            val out = StringBuilder(lines[0])
            for (i in 1 until lines.size) {
                val keep = lines[i - 1].length < 40 || ITEM.containsMatchIn(lines[i])
                out.append(if (keep) '\n' else ' ').append(lines[i])
            }
            out.toString()
        }

    private val ITEM = Regex("^(\\d+\\.|[a-z]\\)|\\([a-z0-9]+\\))\\s")
}

/** Legal information: Arctern's licence in a box at the top, then a page for each third-party licence. */
@Composable
fun LegalScreen(onBack: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val notice = (Legal.software + Legal.data).firstOrNull { it.name == open }
    val listScroll = rememberScrollState()
    fun back() {
        if (notice != null) open = null else onBack()
    }
    BackHandler { back() }
    Scaffold(
        topBar = {
            ScreenTopBar(
                title = notice?.name ?: "Legal information",
                navigationIcon = {
                    IconButton(onClick = { back() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        if (notice == null) {
            LegalList(listScroll, Modifier.padding(pad)) { open = it.name }
        } else {
            NoticePage(notice, Modifier.padding(pad))
        }
    }
}

@Composable
private fun LegalList(scroll: ScrollState, modifier: Modifier, onOpen: (Legal.Notice) -> Unit) {
    val context = LocalContext.current
    val own = remember { Legal.paragraphs(readAsset(context, Legal.ARCTERN)) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Arctern's own licence, in a box of its own, apart from the buttons to the other licences.
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Arctern", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "BSD 2-Clause License",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LicenceText(own)
            }
        }
        NoticeGroup("Software", Legal.software, onOpen)
        NoticeGroup("Data", Legal.data, onOpen)
    }
}

@Composable
private fun NoticeGroup(title: String, notices: List<Legal.Notice>, onOpen: (Legal.Notice) -> Unit) {
    if (notices.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Text(
        title,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = colors.onSurfaceVariant,
    )
    PanelCard(contentPadding = PaddingValues(0.dp)) {
        notices.forEachIndexed { i, notice ->
            if (i > 0) HorizontalDivider(color = colors.outlineVariant)
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable(onClickLabel = "Open ${notice.name}") { onOpen(notice) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(notice.name, style = MaterialTheme.typography.bodyLarge)
                    Text(notice.license, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun NoticePage(notice: Legal.Notice, modifier: Modifier) {
    val context = LocalContext.current
    val text = remember(notice.text) { notice.text?.let { Legal.paragraphs(readAsset(context, it)) } }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PanelCard {
            Text(notice.license, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                notice.about,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            notice.link?.let { url ->
                Text(
                    "Read the licence online",
                    modifier = Modifier
                        .clickable { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
                        .padding(top = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        text?.let { PanelCard { LicenceText(it) } }
    }
}

@Composable
private fun LicenceText(paragraphs: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun readAsset(context: Context, path: String): String =
    context.assets.open(path).bufferedReader().use { it.readText() }
