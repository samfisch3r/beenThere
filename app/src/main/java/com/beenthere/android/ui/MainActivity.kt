package com.beenthere.android.ui

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.beenthere.android.R
import com.beenthere.android.ui.screens.CitiesScreen
import com.beenthere.android.ui.screens.CountriesScreen
import com.beenthere.android.ui.screens.MapScreen
import com.beenthere.android.ui.theme.BeenThereTheme
import kotlinx.serialization.Serializable

@Serializable sealed class Screen
@Serializable object MapScreenRoute : Screen()
@Serializable object CitiesScreenRoute : Screen()
@Serializable object CountriesScreenRoute : Screen()

data class NavigationItem<T : Screen>(
    val route: T,
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false

        setContent {
            BeenThereTheme {
                BeenThereApp()
            }
        }
    }
}

@Composable
fun BeenThereApp() {
    val navController = rememberNavController()
    val viewModel: PlaceViewModel = viewModel()
    val snackbarHostState = remember { SnackbarHostState() }

    val navItems = remember {
        listOf(
            NavigationItem(MapScreenRoute, R.string.nav_map, Icons.Default.Map),
            NavigationItem(CitiesScreenRoute, R.string.nav_cities, Icons.Default.LocationCity),
            NavigationItem(CountriesScreenRoute, R.string.nav_countries, Icons.Default.Public),
        )
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val isMapScreen = currentDestination?.hierarchy?.any { it.hasRoute(MapScreenRoute::class) } != false
    val isDarkTheme = isSystemInDarkTheme()
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            // OSM Mapnik tiles are always light, so keep status bar icons dark on the map screen
            controller.isAppearanceLightStatusBars = if (isMapScreen) true else !isDarkTheme
            controller.isAppearanceLightNavigationBars = !isDarkTheme
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.uiMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar {
                navItems.forEach { (route, labelRes, icon) ->
                    val label = stringResource(labelRes)
                    NavigationBarItem(
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(label) },
                        selected = currentDestination?.hierarchy?.any { it.hasRoute(route::class) } == true,
                        onClick = {
                            navController.navigate(route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(navController, startDestination = MapScreenRoute) {
            composable<MapScreenRoute> {
                val bottomPadding = PaddingValues(bottom = innerPadding.calculateBottomPadding())
                Box(
                    modifier = Modifier
                        .padding(bottomPadding)
                        .consumeWindowInsets(bottomPadding),
                ) {
                    MapScreen(viewModel)
                }
            }
            composable<CitiesScreenRoute> {
                Box(
                    modifier = Modifier
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding),
                ) {
                    CitiesScreen(viewModel)
                }
            }
            composable<CountriesScreenRoute> {
                Box(
                    modifier = Modifier
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding),
                ) {
                    CountriesScreen(viewModel)
                }
            }
        }
    }
}
