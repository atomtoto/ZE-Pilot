package com.atom.zepilot.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import com.atom.zepilot.R
import com.atom.zepilot.model.ValueCategory
import com.atom.zepilot.transport.BluetoothRadio
import com.atom.zepilot.ui.about.AboutMeScreen
import com.atom.zepilot.ui.about.FeedbackScreen
import com.atom.zepilot.ui.about.SupportScreen
import com.atom.zepilot.ui.battery.BatteryScreen
import com.atom.zepilot.ui.connection.ConnectionSheet
import com.atom.zepilot.ui.diagnostics.AdapterScreen
import com.atom.zepilot.ui.diagnostics.ComputerScreen
import com.atom.zepilot.ui.diagnostics.ComputersScreen
import com.atom.zepilot.ui.diagnostics.ConsoleScreen
import com.atom.zepilot.ui.diagnostics.DiagnosticsScreen
import com.atom.zepilot.ui.diagnostics.FaultScreen
import com.atom.zepilot.ui.overview.OverviewScreen
import com.atom.zepilot.ui.recordings.RecordingScreen
import com.atom.zepilot.ui.recordings.RecordingsScreen
import com.atom.zepilot.ui.settings.SettingsScreen
import com.atom.zepilot.ui.settings.SourcesScreen
import com.atom.zepilot.ui.theme.appColors
import com.atom.zepilot.ui.values.AllValuesScreen
import com.atom.zepilot.ui.values.CategoryScreen
import com.atom.zepilot.ui.values.ValueScreen

enum class Tab(
    val route: String,
    @param:StringRes val label: Int,
    @param:DrawableRes val icon: Int,
    @param:DrawableRes val selectedIcon: Int,
) {
    OVERVIEW("overview", R.string.tab_overview, R.drawable.ic_electric_car, R.drawable.ic_electric_car_filled),
    BATTERY(
        "battery", R.string.tab_battery,
        R.drawable.ic_battery_charging_full, R.drawable.ic_battery_charging_full_filled,
    ),
    DIAGNOSTICS("diagnostics", R.string.tab_diagnostics, R.drawable.ic_stethoscope, R.drawable.ic_stethoscope_filled),
    RECORDINGS("recordings", R.string.tab_recordings, R.drawable.ic_monitoring, R.drawable.ic_monitoring_filled),
}

/** The four tabs, each with its own history, and the connection sheet above them. */
@Composable
fun MainScreen(radio: BluetoothRadio, firstTab: Tab, isConnecting: Boolean, onConnecting: (Boolean) -> Unit) {
    val navigation = rememberNavController()
    val entry by navigation.currentBackStackEntryAsState()
    // On a phone held sideways too: a bar at the bottom would take a third of the height.
    val width = LocalWindowInfo.current.containerDpSize.width
    val hasRail = width >= 600.dp
    val labelStyle = rememberLabelStyle(if (hasRail) 72.dp else width / Tab.entries.size - 14.dp)
    NavigationSuiteScaffold(
        layoutType = if (hasRail) NavigationSuiteType.NavigationRail else NavigationSuiteType.NavigationBar,
        navigationSuiteColors = NavigationSuiteDefaults.colors(
            navigationBarContainerColor = MaterialTheme.appColors.bar,
            navigationRailContainerColor = MaterialTheme.appColors.bar,
        ),
        navigationSuiteItems = {
            for (tab in Tab.entries) {
                val isSelected = entry?.destination?.hierarchy?.any { it.route == tab.route } == true
                item(
                    selected = isSelected,
                    onClick = { navigation.show(tab, isSelected) },
                    icon = { Icon(painterResource(if (isSelected) tab.selectedIcon else tab.icon), contentDescription = null) },
                    label = { Text(stringResource(tab.label), style = labelStyle, softWrap = false) },
                )
            }
        },
    ) {
        NavHost(
            navigation,
            startDestination = firstTab.route,
            enterTransition = { fadeIn(tween(FADE_IN)) },
            exitTransition = { fadeOut(tween(FADE_OUT)) },
        ) {
            overview(navigation) { onConnecting(true) }
            battery(navigation) { onConnecting(true) }
            diagnostics(navigation) { onConnecting(true) }
            recordings(navigation) { onConnecting(true) }
        }
    }
    if (isConnecting) ConnectionSheet(radio) { onConnecting(false) }
}

private const val FADE_IN = 220
private const val FADE_OUT = 120

/** One size for all the tabs: the largest at which the longest name still has room in [width]. */
@Composable
private fun rememberLabelStyle(width: Dp): TextStyle {
    val style = MaterialTheme.typography.labelMedium
    val names = Tab.entries.map { stringResource(it.label) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(style, names, measurer, density, width) {
        val longest = names.maxOf { measurer.measure(it, style, softWrap = false).size.width }
        val scale = (with(density) { width.toPx() } / longest).coerceAtMost(1f)
        style.copy(
            fontSize = style.fontSize * scale,
            lineHeight = style.lineHeight * scale,
            letterSpacing = style.letterSpacing * scale,
        )
    }
}

/** Another tab comes back as it was left. The present one goes back to its first screen. */
private fun NavController.show(tab: Tab, isSelected: Boolean) {
    if (isSelected) {
        popBackStack(tab.home, inclusive = false)
        return
    }
    navigate(tab.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private val Tab.home: String get() = "$route/home"

/** During a transition, a second tap must neither open a screen twice nor close two of them. */
private val NavController.isSettled: Boolean
    get() = currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED

private fun NavController.back() {
    if (isSettled) popBackStack()
}

private fun NavController.open(route: String) {
    if (isSettled) navigate(route)
}

private fun NavBackStackEntry.argument(name: String): String = arguments?.getString(name).orEmpty()

private fun NavGraphBuilder.overview(navigation: NavController, onConnection: () -> Unit) {
    val tab = Tab.OVERVIEW
    navigation(tab.home, tab.route) {
        composable(tab.home) {
            OverviewScreen(
                onConnection = onConnection,
                onSettings = { navigation.open("${tab.route}/settings") },
                onValue = { navigation.openValue(tab, it) },
                onCategory = { navigation.open("${tab.route}/category/${it.name}") },
                onAllValues = { navigation.open("${tab.route}/values") },
            )
        }
        composable("${tab.route}/values") { AllValuesScreen(navigation::back) { navigation.openValue(tab, it) } }
        composable("${tab.route}/category/{name}") { entry ->
            CategoryScreen(ValueCategory.valueOf(entry.argument("name")), navigation::back) { navigation.openValue(tab, it) }
        }
        composable("${tab.route}/settings") {
            SettingsScreen(
                onBack = navigation::back,
                onSources = { navigation.open("${tab.route}/sources") },
                onAboutMe = { navigation.open("${tab.route}/about") },
                onFeedback = { navigation.open("${tab.route}/feedback") },
                onSupport = { navigation.open("${tab.route}/support") },
            )
        }
        composable("${tab.route}/sources") { SourcesScreen(navigation::back) }
        composable("${tab.route}/about") {
            AboutMeScreen(navigation::back) { navigation.open("${tab.route}/feedback") }
        }
        composable("${tab.route}/feedback") { FeedbackScreen(navigation::back) }
        composable("${tab.route}/support") { SupportScreen(navigation::back) }
        value(tab, navigation)
    }
}

private fun NavGraphBuilder.battery(navigation: NavController, onConnection: () -> Unit) {
    val tab = Tab.BATTERY
    navigation(tab.home, tab.route) {
        composable(tab.home) { BatteryScreen(onConnection) { navigation.openValue(tab, it) } }
        value(tab, navigation)
    }
}

private fun NavGraphBuilder.diagnostics(navigation: NavController, onConnection: () -> Unit) {
    val tab = Tab.DIAGNOSTICS
    navigation(tab.home, tab.route) {
        composable(tab.home) {
            DiagnosticsScreen(
                onConnection = onConnection,
                onFault = { navigation.open("${tab.route}/fault/${it.ecuId}/${it.codeText}") },
                onComputers = { navigation.open("${tab.route}/computers") },
                onConsole = { navigation.open("${tab.route}/console") },
                onAdapter = { navigation.open("${tab.route}/adapter") },
            )
        }
        composable("${tab.route}/fault/{ecu}/{code}") { entry ->
            val fault = LocalApp.current.faults.fault(entry.argument("ecu"), entry.argument("code"))
            // The report it was in is gone, with the connection it belonged to.
            if (fault == null) LaunchedEffect(Unit) { navigation.popBackStack() } else FaultScreen(fault, navigation::back)
        }
        composable("${tab.route}/computers") {
            ComputersScreen(navigation::back) { navigation.open("${tab.route}/computer/${it.id}") }
        }
        composable("${tab.route}/computer/{id}") { entry ->
            LocalApp.current.definition.ecu(entry.argument("id"))?.let { ComputerScreen(it, navigation::back) }
        }
        composable("${tab.route}/console") { ConsoleScreen(navigation::back) }
        composable("${tab.route}/adapter") { AdapterScreen(navigation::back) }
    }
}

private fun NavGraphBuilder.recordings(navigation: NavController, onConnection: () -> Unit) {
    val tab = Tab.RECORDINGS
    navigation(tab.home, tab.route) {
        composable(tab.home) { RecordingsScreen(onConnection) { navigation.open("${tab.route}/recording/$it") } }
        composable("${tab.route}/recording/{id}") { RecordingScreen(it.argument("id"), navigation::back) }
    }
}

/** A value opens inside the tab it was tapped in. */
private fun NavGraphBuilder.value(tab: Tab, navigation: NavController) {
    composable("${tab.route}/value/{id}") { entry ->
        ValueScreen(entry.argument("id"), navigation::back) { navigation.openValue(tab, it) }
    }
}

private fun NavController.openValue(tab: Tab, id: String) = open("${tab.route}/value/$id")
