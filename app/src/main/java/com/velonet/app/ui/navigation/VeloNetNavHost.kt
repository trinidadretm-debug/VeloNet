package com.velonet.app.ui.navigation

import androidx.annotation.DrawableRes
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.velonet.app.R
import com.velonet.app.ui.compare.CompareScreen
import com.velonet.app.ui.detail.DetailScreen
import com.velonet.app.ui.history.HistoryScreen
import com.velonet.app.ui.monitor.MonitorScreen
import com.velonet.app.ui.quick.StartTestRequest
import com.velonet.app.ui.settings.SettingsScreen
import com.velonet.app.ui.starlink.StarlinkScreen
import com.velonet.app.ui.test.TestScreen
import com.velonet.app.ui.theme.Velo

private enum class Tab(val route: String, val label: String, @DrawableRes val icon: Int) {
    TEST("test", "Prueba", R.drawable.ic_nav_test),
    HISTORY("history", "Historial", R.drawable.ic_nav_history),
    MONITOR("monitor", "Monitor", R.drawable.ic_nav_monitor),
    SETTINGS("settings", "Ajustes", R.drawable.ic_nav_settings),
}

/** Navegación inferior con 4 pestañas + pantalla de detalle. */
@Composable
fun VeloNetNavHost() {
    val nav = rememberNavController()
    val c = Velo.colors
    val backStack by nav.currentBackStackEntryAsState()
    val destination = backStack?.destination

    Scaffold(
        containerColor = c.background,
        bottomBar = {
            Column {
                HorizontalDivider(color = c.gaugeTrack)
                NavigationBar(containerColor = c.navBackground, tonalElevation = 0.dp) {
                    Tab.entries.forEach { tab ->
                        val selected = destination?.hierarchy?.any { it.route == tab.route } == true ||
                            (tab == Tab.HISTORY && (destination?.route?.startsWith("detail") == true || destination?.route == "compare")) ||
                            (tab == Tab.MONITOR && destination?.route == "starlink")
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(painterResource(tab.icon), contentDescription = null, modifier = Modifier.size(22.dp)) },
                            label = { Text(tab.label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = c.cyan, selectedTextColor = c.cyan,
                                unselectedIconColor = c.textMuted, unselectedTextColor = c.textMuted,
                                indicatorColor = c.downloadBg,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Tab.TEST.route,
            modifier = Modifier.fillMaxSize().padding(padding),
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() },
        ) {
            composable(Tab.TEST.route) { TestScreen() }
            composable(Tab.HISTORY.route) { HistoryScreen(onOpenDetail = { id -> nav.navigate("detail/$id") }, onOpenCompare = { nav.navigate("compare") }) }
            composable(Tab.MONITOR.route) { MonitorScreen(onOpenStarlink = { nav.navigate("starlink") }) }
            composable("compare") { CompareScreen(onBack = { nav.popBackStack() }) }
            composable("starlink") { StarlinkScreen(onBack = { nav.popBackStack() }) }
            composable(Tab.SETTINGS.route) { SettingsScreen() }
            composable("detail/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                DetailScreen(onBack = { nav.popBackStack() })
            }
        }
    }

    // Prueba pedida desde fuera: se muestra la pestaña Prueba, que es quien la inicia.
    val startRequested by StartTestRequest.pending.collectAsStateWithLifecycle()
    LaunchedEffect(startRequested) {
        if (startRequested) nav.popBackStack(Tab.TEST.route, inclusive = false)
    }
}
