package dev.yomochi.app

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute
@Serializable data object AddRoute
@Serializable data class StatsRoute(val kobo: String)
@Serializable data class LibraryRoute(val kobo: String)
@Serializable data class BookRoute(val kobo: String, val id: String, val title: String)
@Serializable data class SettingsRoute(val kobo: String)
@Serializable data class SourcesRoute(val kobo: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { YomochiTheme { App(YomochiApp.app.home) } }
    }

    override fun onPause() {
        super.onPause()
        SendingService.leaving()
    }
}

/** Finds Kobos while the screen is showing, asking for permission first. */
@Composable
fun FindKobos(finder: KoboFinder) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        scope.launch { finder.permissionChanged() }
    }
    LaunchedEffect(Unit) {
        if (!finder.hasPermission()) ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { finder.search() }
    }
}

@Composable
private fun App(model: HomeModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val selected = model.selected
    FindKobos(model.finder)
    LaunchedEffect(selected?.id, selected?.address, selected?.let(model.finder::isAsleep)) {
        if (selected != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.follow(selected) }
    }

    val nav = rememberNavController()
    LaunchedEffect(nav) {
        nav.currentBackStackEntryFlow.collect { entry ->
            val shows = entry.destination.hasRoute<SettingsRoute>() || entry.destination.hasRoute<SourcesRoute>()
            if (model.showsSettings && !shows) model.settingsClosed()
            model.showsSettings = shows
        }
    }
    fun open(route: Any) = nav.navigate(route) { launchSingleTop = true }
    fun openBook(kobo: String) = { id: String, title: String -> open(BookRoute(kobo, id, title)) }

    NavHost(
        nav, HomeRoute, Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        enterTransition = { slideInHorizontally { it / 8 } + fadeIn() }, exitTransition = { fadeOut() },
        popEnterTransition = { fadeIn() }, popExitTransition = { slideOutHorizontally { it / 8 } + fadeOut() },
    ) {
        composable<HomeRoute> { HomeScreen(model, ::open) }
        composable<AddRoute> {
            AddKoboScreen(close = nav::navigateUp) { link, name ->
                model.add(link, name)
                nav.popBackStack(HomeRoute, inclusive = false)
            }
        }
        composable<StatsRoute> {
            val kobo = it.toRoute<StatsRoute>().kobo
            StatsScreen(model, kobo, openBook(kobo), nav::navigateUp)
        }
        composable<LibraryRoute> {
            val kobo = it.toRoute<LibraryRoute>().kobo
            LibraryScreen(model, kobo, openBook(kobo), nav::navigateUp)
        }
        composable<BookRoute> { BookScreen(model, it.toRoute(), nav::navigateUp) }
        composable<SettingsRoute> {
            val kobo = it.toRoute<SettingsRoute>().kobo
            SettingsScreen(remember(kobo) { model.settings(kobo) }, openSources = { open(SourcesRoute(kobo)) }, openAdd = { open(AddRoute) }, close = nav::navigateUp)
        }
        composable<SourcesRoute> {
            val kobo = it.toRoute<SourcesRoute>().kobo
            SourcesScreen(remember(kobo) { model.settings(kobo) }, nav::navigateUp)
        }
    }

    model.pinPrompt?.let { kobo ->
        PINDialog(
            "Enter PIN", "${model.name(kobo)} has a PIN. You can see it under Yomochi status in the Kobo’s menu.", "Unlock",
            submit = { model.unlock(kobo, it) }, close = { model.pinPrompt = null },
        )
    }
    model.alert?.let {
        AlertDialog(
            onDismissRequest = { model.alert = null },
            text = { Text(it) },
            confirmButton = { TextButton({ model.alert = null }) { Text("OK") } },
        )
    }
}
