package pl.u8cat.arctern

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import pl.u8cat.arctern.ui.ArcternViewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import pl.u8cat.arctern.data.EditHistory
import pl.u8cat.arctern.ui.ArcternTheme
import pl.u8cat.arctern.ui.TabScreen
import pl.u8cat.arctern.ui.Undo
import pl.u8cat.arctern.ui.isAppInDarkTheme
import androidx.compose.runtime.DisposableEffect
import pl.u8cat.arctern.ui.screens.StartWith
import pl.u8cat.arctern.ui.screens.RemovedFlightsNotice
import pl.u8cat.arctern.ui.screens.WelcomeScreen
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.ui.screens.DashboardScreen
import pl.u8cat.arctern.ui.screens.FlightsScreen
import pl.u8cat.arctern.ui.screens.MapScreen
import pl.u8cat.arctern.ui.screens.SettingsScreen
import pl.u8cat.arctern.ui.screens.StatsScreen

class MainActivity : ComponentActivity() {
    override fun onStop() {
        super.onStop()
        // In the background now: the edit history goes to the cache, in case Android closes the app meanwhile.
        if (!isChangingConfigurations) EditHistory.saveSoon()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The one view model every screen shares, made here rather than while the first screen is drawn: its flows start
        // at once and read app-wide state (exchange rates, payment methods…) that drawing mustn't see being created.
        ViewModelProvider(this)[ArcternViewModel::class.java]
        setContent {
            val dark = isAppInDarkTheme()
            // Status and navigation bar icons follow the app's theme (light icons on dark, dark icons on light).
            DisposableEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(transparent, transparent) { dark },
                    navigationBarStyle = SystemBarStyle.auto(transparent, transparent) { dark },
                )
                onDispose {}
            }
            ArcternTheme(dark) {
                // First launch (and once after updating from a version without it): the welcome screen, which says
                // where the app opens and what message it shows there.
                var start by rememberSaveable { mutableStateOf(StartWith.DASHBOARD) }
                var startMessage by rememberSaveable { mutableStateOf<String?>(null) }
                if (Online.chosen) {
                    ArcternRoot(start, startMessage) {
                        start = StartWith.DASHBOARD
                        startMessage = null
                    }
                } else {
                    WelcomeScreen(onDone = { where, message ->
                        start = where
                        startMessage = message
                    })
                }
            }
        }
    }
}

private data class Dest(
    val route: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

private val destinations = listOf(
    Dest("dashboard", "Dashboard", Icons.Default.BarChart),
    Dest("flights", "My Flights", Icons.AutoMirrored.Filled.List),
    Dest("map", "Map", Icons.Default.Map),
    Dest("stats", "Stats", Icons.Default.Leaderboard),
    Dest("settings", "Settings", Icons.Default.Settings),
)

private val autoHideBottomBarRoutes = setOf("flights", "stats")

@Composable
private fun CompactBottomBar(selectedRoute: String?, onSelect: (String) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            destinations.forEach { dest ->
                val selected = selectedRoute == dest.route
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSelect(dest.route) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        dest.icon,
                        contentDescription = dest.label,
                        modifier = Modifier.size(20.dp),
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        dest.label,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

/** The app's tabs. It opens where the welcome screen said ([start]), showing its [message] once; [onStarted] then. */
@Composable
private fun ArcternRoot(start: StartWith, message: String?, onStarted: () -> Unit) {
    val navController = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    var openForm by remember { mutableStateOf(start == StartWith.ADD_FLIGHT) }
    var openImport by remember { mutableStateOf(start == StartWith.IMPORT) }
    val firstMessage = remember { message }
    val scope = rememberCoroutineScope()
    // A merge of trips, or a flight deleted on the Dashboard, which can be taken back: a snackbar with Undo, in place of
    // an "Are you sure?". It replaces any earlier one; the undo runs here, so it still works after changing tabs.
    fun offerUndo(text: String, undo: Undo) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(text, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }
    fun go(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }
    LaunchedEffect(Unit) {
        onStarted()
        if (openForm) go("flights") else if (openImport) go("settings")
        firstMessage?.let { snackbar.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long) }
    }
    val backStack by navController.currentBackStackEntryAsState()
    val currentDestination = backStack?.destination
    val currentRoute = currentDestination?.route
    val autoHideBottomBar = currentRoute in autoHideBottomBarRoutes
    var bottomBarVisible by remember { mutableStateOf(true) }
    val scrollThreshold = with(LocalDensity.current) { 24.dp.toPx() }
    val scrollConnection = remember(scrollThreshold, autoHideBottomBar) {
        object : NestedScrollConnection {
            private var accumulatedScroll = 0f

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!autoHideBottomBar) return Offset.Zero

                val delta = if (bottomBarVisible) consumed.y else consumed.y + available.y
                if (delta == 0f) return Offset.Zero

                if (accumulatedScroll != 0f && (delta > 0f) != (accumulatedScroll > 0f)) {
                    accumulatedScroll = 0f
                }
                accumulatedScroll += delta

                if (accumulatedScroll <= -scrollThreshold && bottomBarVisible) {
                    bottomBarVisible = false
                    accumulatedScroll = 0f
                } else if (accumulatedScroll >= scrollThreshold && !bottomBarVisible) {
                    bottomBarVisible = true
                    accumulatedScroll = 0f
                }
                return Offset.Zero
            }
        }
    }

    // A snackbar belongs to the tab it was shown on: leaving the tab dismisses it (an Undo it offered is then not taken),
    // so it never covers another tab's buttons. Not the first tab's coming in, which the start-up message may be shown on.
    var shownRoute by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(currentRoute) {
        bottomBarVisible = true
        if (shownRoute != null && currentRoute != shownRoute) snackbar.currentSnackbarData?.dismiss()
        shownRoute = currentRoute
    }

    // The activity's, here outside the NavHost: every tab's screen gets its view model from it, so all share one
    // ArcternViewModel (one reading of the flights, one start-up pass), not one per tab.
    val viewModels = checkNotNull(LocalViewModelStoreOwner.current)

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollConnection),
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            AnimatedVisibility(
                visible = bottomBarVisible,
                enter = slideInVertically(initialOffsetY = { it }) +
                    expandVertically(expandFrom = Alignment.Bottom),
                exit = slideOutVertically(targetOffsetY = { it }) +
                    shrinkVertically(shrinkTowards = Alignment.Bottom),
            ) {
                CompactBottomBar(selectedRoute = currentRoute, onSelect = ::go)
            }
        },
        // My Flights shows the snackbars in its own Scaffold, above its + button.
        snackbarHost = { if (currentRoute != "flights") SnackbarHost(snackbar) },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = "dashboard",
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                // What the tab bar takes is used up, so a screen's keyboard padding only adds what the keyboard
                // covers beyond it.
                .consumeWindowInsets(innerPadding),
        ) {
            composable("dashboard") { TabScreen { Shared(viewModels) { DashboardScreen(onUndoable = ::offerUndo) } } }
            composable("flights") {
                TabScreen { Shared(viewModels) { FlightsScreen(openForm = openForm, onFormOpened = { openForm = false }, snackbar = snackbar, onUndoable = ::offerUndo) } }
            }
            composable("map") { TabScreen { Shared(viewModels) { MapScreen() } } }
            composable("stats") { TabScreen { Shared(viewModels) { StatsScreen() } } }
            composable("settings") { TabScreen { Shared(viewModels) { SettingsScreen(openImport = openImport, onImportOpened = { openImport = false }) } } }
        }
    }
    // Once after the update to 0.1.8: the flights it took out (airports the app doesn't know) and their backup.
    Shared(viewModels) { RemovedFlightsNotice() }
}

/**
 * A tab's [content] with its view models from [owner] (the activity) instead of the tab's own entry, which would make a
 * view model per tab: each with its own reading of the flights, start-up pass and statistics cache.
 */
@Composable
private fun Shared(owner: ViewModelStoreOwner, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
