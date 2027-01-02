package pl.u8cat.arctern.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.BoxWithConstraints
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Premium rounded card with hairline border and soft elevation.
 */
@Composable
fun PanelCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    val borderColor = if (onClick != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline
    val border = androidx.compose.foundation.BorderStroke(1.dp, borderColor)
    val elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)

    if (onClick != null) {
        val glow = MaterialTheme.colorScheme.primary
        Card(
            onClick = onClick,
            modifier = modifier.shadow(
                elevation = 6.dp,
                shape = shape,
                clip = false,
                ambientColor = glow.copy(alpha = 0.30f),
                spotColor = glow.copy(alpha = 0.30f),
            ),
            shape = shape, colors = colors, border = border, elevation = elevation,
        ) {
            Column(Modifier.padding(contentPadding), content = content)
        }
    } else {
        Card(modifier = modifier, shape = shape, colors = colors, border = border, elevation = elevation) {
            Column(Modifier.padding(contentPadding), content = content)
        }
    }
}

/**
 * Number-first stat tile with a tinted icon chip.
 */
@Composable
fun StatTile(
    value: String,
    label: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    PanelCard(modifier = modifier, contentPadding = PaddingValues(14.dp)) {
        val content = @Composable {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(tint.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    StatValue(value, label)
                }
            }
        }
        if (onClick != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onClick() }
            ) {
                content()
            }
        } else {
            content()
        }
    }
}

/** A tile's value and its label below, as written ("Time in the air", not capitals), each shrunk to fit one line. */
@Composable
private fun StatValue(value: String, label: String) {
    FitText(value, MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold))
    FitText(label, MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant))
}

/** One line of text, made smaller until it fits the width. */
@Composable
fun FitText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    var scale by remember(text, style) { mutableFloatStateOf(1f) }
    var ready by remember(text, style) { mutableStateOf(false) }
    Text(
        text,
        style = style.copy(fontSize = style.fontSize * scale),
        maxLines = 1,
        softWrap = false,
        modifier = modifier.drawWithContent { if (ready) drawContent() },
        onTextLayout = { layout ->
            if (layout.didOverflowWidth && scale > 0.5f) scale *= 0.9f else ready = true
        },
    )
}

/** A count that goes up by one every [periodMillis] while on screen: the beat that [CyclingStatTile]s turn on. */
@Composable
fun rememberBeat(periodMillis: Long = 3000): State<Int> {
    val beat = remember { mutableIntStateOf(0) }
    LaunchedEffect(periodMillis) {
        while (true) {
            delay(periodMillis)
            beat.intValue++
        }
    }
    return beat
}

/**
 * A stat tile that shows its [items] (value to label) in turn, one per [beat] (see [rememberBeat]), fading from one to
 * the next. Tiles on the same beat turn together.
 */
@Composable
fun CyclingStatTile(
    items: List<Pair<String, String>>,
    beat: () -> Int,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val index = if (items.isEmpty()) 0 else beat() % items.size
    PanelCard(modifier = modifier, contentPadding = PaddingValues(14.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            AnimatedContent(
                targetState = index,
                transitionSpec = { fadeIn(tween(400)) togetherWith fadeOut(tween(400)) },
                modifier = Modifier.weight(1f),
                label = "cycling stat",
            ) { i ->
                Column {
                    items.getOrNull(i)?.let { (value, label) -> StatValue(value, label) }
                }
            }
        }
    }
}

/**
 * Pill-style filter chip (year selector etc).
 */
@Composable
fun YearChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/**
 * Consistent section header inside a panel.
 */
@Composable
fun SectionHeader(title: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        trailing?.invoke()
    }
}

/**
 * Standard Material 3 screen header with system-bar insets. [small]: a smaller title, for a long one such as a
 * flight's date and number. [widest]: the widest titles the screen can have; the title's size is then fixed so that
 * every one of them fits the bar on one line, whatever this one says.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenTopBar(
    title: String,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    small: Boolean = false,
    widest: List<String> = emptyList(),
) {
    TopAppBar(
        title = {
            if (small) {
                SizedTitle(title, MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), widest)
            } else {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        },
        navigationIcon = { navigationIcon?.invoke() },
        actions = { actions?.invoke() },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
        ),
    )
}

/** [title] at one size for all titles of its screen: [style], made smaller only if the widest of [widest] wouldn't fit. */
@Composable
private fun SizedTitle(title: String, style: TextStyle, widest: List<String>) {
    BoxWithConstraints {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        // The widest of [widest] measured once for the app (a flight's details show one date of 84 ways each); only the
        // title itself is measured each time.
        val widestWidth = remember(widest, style, density) {
            if (widest.isEmpty()) 0
            else WidestWidths.of(WidestKey(widest, style, density.density, density.fontScale)) {
                widest.maxOf { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width }
            }
        }
        val width = remember(widestWidth, title, style) {
            maxOf(widestWidth, measurer.measure(title, style, maxLines = 1, softWrap = false).size.width)
        }
        val room = constraints.maxWidth
        val fixed = if (width <= room) style else style.copy(fontSize = style.fontSize * (room.toFloat() / width * 0.98f))
        Text(title, style = fixed, maxLines = 1, softWrap = false)
    }
}

/** What [SizedTitle] measured the widest of [titles] at: in [style], at a screen [density] and [fontScale]. */
private data class WidestKey(val titles: List<String>, val style: TextStyle, val density: Float, val fontScale: Float)

/** The widest titles' widths measured so far, the last few kept. */
private object WidestWidths {
    private val widths = object : LinkedHashMap<WidestKey, Int>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WidestKey, Int>?): Boolean = size > 8
    }

    @Synchronized
    fun of(key: WidestKey, measure: () -> Int): Int = widths.getOrPut(key, measure)
}

/**
 * Small pill tag (aircraft type etc).
 */
@Composable
fun TagChip(text: String, tint: Color = MaterialTheme.colorScheme.tertiary) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = 0.12f),
        contentColor = tint,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
