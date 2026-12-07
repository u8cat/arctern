package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.util.AirlineIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/**
 * The icon of [f]'s airline: the user's own, else the one bundled with the app, else a plane in a circle. Decorative:
 * the airline's name goes with it.
 */
@Composable
internal fun AirlineIcon(f: Flight, size: Dp = 20.dp) {
    val user = AirlineIcons.user(AirlineIcons.key(f))
    val bundled = if (user == null) AirlineIcons.bundled(f) else null
    when {
        user != null -> Image(
            remember(user) { user.asImageBitmap() },
            contentDescription = null,
            modifier = Modifier.size(size).clip(RoundedCornerShape(size * 0.2f)),
            contentScale = ContentScale.Crop,
        )
        bundled != null -> BundledIcon(bundled, size)
        else -> Box(
            Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Flight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.6f).rotate(45f),
            )
        }
    }
}

/**
 * A bundled icon in its own colours. In the dark theme it sits on a small light disc (the theme's text colour), as many
 * logos have dark navy or black parts that would vanish on a dark card.
 */
@Composable
private fun BundledIcon(icon: AirlineIcons.Bundled, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val behind = if (dark) colors.onSurface else colors.surface
    val ink = if (dark) colors.surface else colors.onSurface
    val vector = remember(icon, behind, ink) { vectorOf(icon, behind, ink) }
    val painter = rememberVectorPainter(vector)
    if (dark) {
        Box(Modifier.size(size).clip(CircleShape).background(behind), contentAlignment = Alignment.Center) {
            Image(painter, contentDescription = null, modifier = Modifier.size(size * 0.68f), contentScale = ContentScale.Fit)
        }
    } else {
        Image(painter, contentDescription = null, modifier = Modifier.size(size), contentScale = ContentScale.Fit)
    }
}

/**
 * A bundled icon as a vector in its own colours. A one-colour icon that would hardly show on [behind] is drawn in
 * [ink] instead.
 */
private fun vectorOf(icon: AirlineIcons.Bundled, behind: Color, ink: Color): ImageVector {
    val colors = icon.shapes.flatMap { listOfNotNull(it.fill, it.stroke) }.distinct().map { Color(it) }
    val recolor = colors.size == 1 && contrast(colors[0], behind) < 2f
    val builder = ImageVector.Builder(
        defaultWidth = icon.width.dp, defaultHeight = icon.height.dp,
        viewportWidth = icon.width, viewportHeight = icon.height,
    )
    for (shape in icon.shapes) {
        fun paint(argb: Long?) = argb?.let { SolidColor(if (recolor) ink.copy(alpha = Color(it).alpha) else Color(it)) }
        builder.addPath(
            pathData = addPathNodes(shape.path),
            pathFillType = if (shape.evenOdd) PathFillType.EvenOdd else PathFillType.NonZero,
            fill = paint(shape.fill),
            stroke = paint(shape.stroke),
            strokeLineWidth = shape.strokeWidth,
        )
    }
    return builder.build()
}

/** WCAG contrast ratio of two colours (1 to 21). */
private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance() + 0.05f
    val lb = b.luminance() + 0.05f
    return max(la, lb) / min(la, lb)
}

/** "Airline   [icon] Lufthansa  >" in a flight's details; a tap opens [AirlineIconSheet] when the airline has a code. */
@Composable
internal fun AirlineDetailRow(f: Flight, onClick: (() -> Unit)?) {
    val name = f.airlineName.ifEmpty { f.airlineIata }
    if (name.isEmpty()) return
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClickLabel = "Airline icon", onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Airline",
            modifier = Modifier.width(120.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AirlineIcon(f)
        Text(
            name,
            modifier = Modifier.padding(start = 6.dp).weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        if (onClick != null) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Choosing the user's own icon for [f]'s airline, or removing it. [f]'s airline must have a code (AirlineIcons.key). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AirlineIconSheet(f: Flight, onDismiss: () -> Unit) {
    val key = AirlineIcons.key(f) ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var unreadable by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch { unreadable = !withContext(Dispatchers.IO) { AirlineIcons.set(context, key, uri) } }
    }
    val hasOwn = AirlineIcons.user(key) != null
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AirlineIcon(f, size = 44.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(f.airlineName.ifEmpty { key }, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    val which = when {
                        hasOwn -> "your icon"
                        AirlineIcons.bundled(f) != null -> "built-in icon"
                        else -> "no icon of its own yet"
                    }
                    Text(
                        (listOf(f.airlineIata, f.airlineIcao).filter { it.isNotBlank() } + which).joinToString(" · "),
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            SheetAction(Icons.Outlined.Image, "Choose an image…", enabled = true) {
                unreadable = false
                picker.launch("image/*")
            }
            SheetAction(Icons.Outlined.Delete, "Remove my icon", enabled = hasOwn) {
                scope.launch(Dispatchers.IO) { AirlineIcons.remove(context, key) }
            }
            if (unreadable) {
                Text("Arctern can't read that file as an image.", style = MaterialTheme.typography.bodySmall, color = colors.error)
            }
            Text(
                "Your icon is shown for every flight with this airline. It stays on this device and goes into your backups.",
                modifier = Modifier.padding(top = 4.dp),
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SheetAction(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) colors.primary else tint, modifier = Modifier.size(20.dp))
        Text(text, fontSize = 15.sp, color = tint)
    }
}
