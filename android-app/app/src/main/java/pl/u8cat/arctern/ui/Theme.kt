package pl.u8cat.arctern.ui

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import pl.u8cat.arctern.util.UnitChoice
import org.json.JSONObject

// Deep, technical "aviation nerd" palette
private val Dark = darkColorScheme(
    primary = Color(0xFF60A5FA),        // aviation blue
    onPrimary = Color(0xFF08101F),
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFFF59E0B),      // amber accent
    onSecondary = Color(0xFF08101F),
    tertiary = Color(0xFF22D3EE),       // cyan
    onTertiary = Color(0xFF08101F),
    background = Color(0xFF0B1220),     // very dark navy
    onBackground = Color(0xFFE2E8F0),
    surface = Color(0xFF141D2C),
    onSurface = Color(0xFFE2E8F0),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainer = Color(0xFF111A28),
    surfaceContainerHigh = Color(0xFF1A2434),
    outline = Color(0xFF2C3D55),
    outlineVariant = Color(0xFF233248),
    error = Color(0xFFF87171),
    onError = Color(0xFF08101F),
    // The roles Material's components use on their own (selected segmented buttons, sheets, switches, snackbars),
    // from this palette: Material's defaults are purple.
    secondaryContainer = Color(0xFF1E3A8A),
    onSecondaryContainer = Color(0xFFDBEAFE),
    surfaceContainerLowest = Color(0xFF0B1220),
    surfaceContainerLow = Color(0xFF141D2C),
    surfaceContainerHighest = Color(0xFF1E293B),
    inverseSurface = Color(0xFFE2E8F0),
    inverseOnSurface = Color(0xFF141D2C),
    inversePrimary = Color(0xFF1D4ED8),
)

// The same palette by day: the accents darkened enough to read on white.
private val Light = lightColorScheme(
    primary = Color(0xFF1D4ED8),        // aviation blue
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFFB45309),      // amber accent
    onSecondary = Color(0xFFFFFFFF),
    tertiary = Color(0xFF0E7490),       // cyan
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF4F6FA),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE6EBF2),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainer = Color(0xFFEDF1F7),
    surfaceContainerHigh = Color(0xFFE4E9F1),
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF1E3A8A),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE2E8F0),
    inverseSurface = Color(0xFF1E293B),
    inverseOnSurface = Color(0xFFE2E8F0),
    inversePrimary = Color(0xFF60A5FA),
)

/** Light or dark: as the system is set, or always one of them. */
enum class ThemeMode(override val label: String, override val short: String) : UnitChoice {
    SYSTEM("Same as the system", "System"),
    LIGHT("Light", "Light"),
    DARK("Dark", "Dark"),
}

/** The user's theme choice. Compose state, so the whole app follows a change at once. */
object Appearance {
    private const val PREFS = "appearance_prefs"

    var mode by mutableStateOf(ThemeMode.SYSTEM)

    fun load(context: Context) {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("theme", null)
        mode = ThemeMode.entries.find { it.name == saved } ?: ThemeMode.SYSTEM
    }

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString("theme", mode.name) }
    }

    /** The theme for a backup. */
    fun toJson(): JSONObject = JSONObject().put("theme", mode.name)

    /** Takes the theme a backup holds, if it is one; not saved: see [save]. */
    fun fromJson(o: JSONObject) {
        ThemeMode.entries.find { it.name == o.optString("theme") }?.let { mode = it }
    }
}

/** Whether the app is dark now, by [Appearance.mode] and the system setting. */
@Composable
fun isAppInDarkTheme(): Boolean = when (Appearance.mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/**
 * Colours for how a flight went, beside the Material roles: [late] and [early] times, and the pills that say so
 * ([lateContainer] with [onLateContainer], [earlyContainer] with [onEarlyContainer]).
 */
@Immutable
data class StatusColors(
    val late: Color,
    val early: Color,
    val lateContainer: Color,
    val onLateContainer: Color,
    val earlyContainer: Color,
    val onEarlyContainer: Color,
)

private val LightStatus = StatusColors(
    late = Color(0xFFDC2626), early = Color(0xFF15803D),
    lateContainer = Color(0xFFFEF3C7), onLateContainer = Color(0xFF92400E),
    earlyContainer = Color(0xFFDCFCE7), onEarlyContainer = Color(0xFF166534),
)

private val DarkStatus = StatusColors(
    late = Color(0xFFF87171), early = Color(0xFF4ADE80),
    lateContainer = Color(0xFF422006), onLateContainer = Color(0xFFFCD34D),
    earlyContainer = Color(0xFF052E16), onEarlyContainer = Color(0xFF86EFAC),
)

private val LocalStatusColors = staticCompositionLocalOf { LightStatus }

/** The theme's [StatusColors]. */
val statusColors: StatusColors
    @Composable @ReadOnlyComposable get() = LocalStatusColors.current

@Composable
fun ArcternTheme(dark: Boolean = isAppInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalStatusColors provides if (dark) DarkStatus else LightStatus) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
    }
}
