package pl.u8cat.arctern.ui.screens

import android.content.Context
import android.content.Intent
import org.json.JSONObject
import pl.u8cat.arctern.R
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
 * licence asks for a notice. The libraries are listed while building ([libraries], from AboutLibraries' list in
 * R.raw.aboutlibraries); [software] holds what that list can't see. The licence texts are plain-text assets
 * (assets/licenses/, flag-icons' in assets/flags/).
 */
internal object Legal {
    /** A third-party work: its licence text is the asset [text], or null where a [link] to the licence is enough. */
    class Notice(val name: String, val license: String, val text: String?, val about: String, val link: String? = null)

    const val ARCTERN = "licenses/Arctern.txt"
    private const val APACHE = "licenses/Apache-2.0.txt"
    private const val MAPLIBRE = "licenses/MapLibre-Native-Android.txt"

    /** Works the build's library list doesn't hold: where Arctern began, and what Android adds to the build itself. */
    val software = listOf(
        Notice(
            "Flybook", "MIT License", "licenses/Flybook.txt",
            "The initial version of Arctern is based on Flybook by Luchowl.",
        ),
        Notice(
            "desugar_jdk_libs",
            "GNU GPL v2 with the Classpath Exception",
            "licenses/GPL-2.0-with-Classpath-Exception.txt",
            "Lets the app use newer Java features on older Android versions. Based on OpenJDK, Copyright " +
                "Oracle and/or its affiliates.",
        ),
    )

    /** Licence texts the app holds, by licence id; and the libraries whose notice is a file of their own. */
    private val texts = mapOf("Apache-2.0" to APACHE)
    private val ownTexts = mapOf(
        // MapLibre's notice also holds those of the C++ libraries built into it, and its gesture library's licence.
        "org.maplibre.gl:android-sdk-opengl" to MAPLIBRE,
        "org.maplibre.gl:maplibre-android-gestures" to MAPLIBRE,
    )
    private val licenseNames = mapOf("Apache-2.0" to "Apache License 2.0", "BSD-2-Clause" to "BSD 2-Clause License")

    /** Licences that put a work in the public domain (by id or name, any case): they ask for no notice. */
    private val publicDomain = setOf("public domain", "cc0-1.0", "unlicense")

    /** Whether [notice] needs neither a licence text nor a link: a work in the public domain. */
    fun isPublicDomain(notice: Notice) = notice.license == PUBLIC_DOMAIN
    private const val PUBLIC_DOMAIN = "Public domain"

    /** A library in the build's list. */
    private class Library(val id: String, val name: String, val version: String, val owner: String?, val licenses: List<String>)

    /**
     * The notices for the libraries in AboutLibraries' [json]: one for each owner with three libraries or more under
     * the same licence (their names listed), one for each other library, by name.
     */
    fun libraries(json: String): List<Notice> {
        val root = JSONObject(json)
        val licenses = root.optJSONObject("licenses") ?: JSONObject()
        val array = root.getJSONArray("libraries")
        val libs = (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            val owner = o.optJSONObject("organization")?.optString("name")?.takeIf { it.isNotBlank() }
                ?: o.optJSONArray("developers")?.optJSONObject(0)?.optString("name")?.takeIf { it.isNotBlank() }
            val ids = o.optJSONArray("licenses")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            Library(o.getString("uniqueId"), o.optString("name").ifBlank { o.getString("uniqueId") }, o.optString("artifactVersion"), owner, ids)
        }
        fun licenseName(id: String): String {
            val name = licenses.optJSONObject(id)?.optString("name").orEmpty()
            return when {
                id.lowercase() in publicDomain || name.lowercase() in publicDomain -> PUBLIC_DOMAIN
                else -> licenseNames[id] ?: name.ifBlank { id }
            }
        }
        fun notice(name: String, members: List<Library>, about: String): Notice {
            val ids = members.flatMap { it.licenses }.distinct()
            val text = members.firstNotNullOfOrNull { ownTexts[it.id] } ?: ids.firstNotNullOfOrNull { texts[it] }
            val link = ids.firstNotNullOfOrNull { licenses.optJSONObject(it)?.optString("url")?.takeIf { u -> u.isNotBlank() } }
            return Notice(name, ids.joinToString(", ") { licenseName(it) }.ifEmpty { "License not stated" }, text, about, link)
        }
        val groups = libs.groupBy { it.owner to it.licenses }
        val out = mutableListOf<Notice>()
        for ((key, members) in groups) {
            val owner = key.first
            if (owner != null && members.size >= 3) {
                out += notice(owner, members, "${members.size} libraries: " + members.sortedBy { it.name.lowercase() }.joinToString(", ") { "${it.name} ${it.version}".trim() } + ".")
            } else {
                for (m in members) out += notice(m.name, listOf(m), listOfNotNull("${m.id} ${m.version}".trim(), owner?.let { "by $it" }).joinToString(", ") + ".")
            }
        }
        return out.sortedBy { it.name.lowercase() }
    }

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
            "HYG star database", "CC BY-SA 4.0", null,
            "The stars behind the globe: positions and magnitudes of the stars to magnitude 6.5 from the HYG " +
                "database v4.4 by David Nash (astronexus), cut down and converted. That star data is shared under " +
                "the same license.",
            link = "https://creativecommons.org/licenses/by-sa/4.0/",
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
            "Aircraft registration prefixes", "CC BY-SA 4.0", null,
            "The country of each aircraft registration prefix, adapted from Wikipedia's \"List of aircraft registration " +
                "prefixes\" (Wikipedia contributors). That table is shared under the same license.",
            link = "https://creativecommons.org/licenses/by-sa/4.0/",
        ),
        Notice(
            "Exchange rates", "CC BY-SA 4.0", null,
            "The monthly exchange rates the app comes with include rates from the European Central Bank (ECB), the " +
                "National Bank of Kazakhstan and, for the Colombian peso, the Superintendencia Financiera de Colombia " +
                "(TRM, from datos.gov.co, CC BY-SA 4.0). Arctern averages them by month, combines them with other " +
                "sources and converts them to US dollars, so they differ from the published figures. These rates are " +
                "shared under the same license.",
            link = "https://creativecommons.org/licenses/by-sa/4.0/",
        ),
        Notice(
            "Frankfurter", "Frankfurter's terms", null,
            "With Exchange rates on: Frankfurter's monthly averages of rates from central banks, which keep the " +
                "exchange rates up to date.",
            link = "https://frankfurter.dev/license/",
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

/** Opens [url] in a browser; says so when the phone has none, rather than crashing. */
internal fun openLink(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (e: android.content.ActivityNotFoundException) {
        android.widget.Toast.makeText(context, "No app on this phone opens web links.", android.widget.Toast.LENGTH_LONG).show()
    }
}

/** Legal information: Arctern's licence in a box at the top, then a page for each third-party licence. */
@Composable
fun LegalScreen(onBack: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    // The libraries as the build listed them, after the works that list can't see.
    val software = remember {
        Legal.software + Legal.libraries(context.resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() })
    }
    val notice = (software + Legal.data).firstOrNull { it.name == open }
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
            LegalList(software, listScroll, Modifier.padding(pad)) { open = it.name }
        } else {
            NoticePage(notice, Modifier.padding(pad))
        }
    }
}

@Composable
private fun LegalList(software: List<Legal.Notice>, scroll: ScrollState, modifier: Modifier, onOpen: (Legal.Notice) -> Unit) {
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
        NoticeGroup("Software", software, onOpen)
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
                    "Read the license online",
                    modifier = Modifier
                        .clickable { openLink(context, url) }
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
