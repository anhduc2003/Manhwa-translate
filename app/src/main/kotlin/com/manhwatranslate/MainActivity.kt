package com.manhwatranslate

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.di.AppContainer
import com.manhwatranslate.ui.EditorScreen
import com.manhwatranslate.ui.EditorViewModel
import com.manhwatranslate.ui.GroupScreen
import com.manhwatranslate.ui.HomeScreen
import com.manhwatranslate.ui.HomeViewModel
import com.manhwatranslate.ui.JccAssistantScreen
import com.manhwatranslate.ui.LiveScreenTranslateScreen
import com.manhwatranslate.ui.SettingsScreen
import com.manhwatranslate.ui.SettingsViewModel
import com.manhwatranslate.ui.SplashScreen
import com.manhwatranslate.ui.UpdateHost
import com.manhwatranslate.ui.WebReaderScreen
import com.manhwatranslate.ui.WebReaderViewModel
import com.manhwatranslate.ui.theme.ManhwaTranslateTheme
import com.manhwatranslate.ui.theme.Motion
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private var sharedUris by mutableStateOf<List<Uri>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        sharedUris = extractUris(intent)
        val container = (application as ManhwaTranslateApp).container
        setContent {
            // The palette follows the saved choice; until the first settings emission arrives the
            // dark theme is used, which is what every install looked like before the option existed.
            val settings by container.settingsRepository.settings
                .collectAsState(initial = AppSettings())
            val systemDark = isSystemInDarkTheme()
            ManhwaTranslateTheme(darkTheme = settings.themeMode.isDark(systemDark)) {
                AppRoot(
                    container = container,
                    incomingUris = sharedUris,
                    onIncomingConsumed = { sharedUris = emptyList() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val uris = extractUris(intent)
        if (uris.isNotEmpty()) sharedUris = uris
    }

    private fun extractUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.filterNotNull().orEmpty()
            else -> emptyList()
        }
    }
}

@Composable
private fun AppRoot(
    container: AppContainer,
    incomingUris: List<Uri>,
    onIncomingConsumed: () -> Unit,
) {
    val navController = rememberNavController()
    val application = androidx.compose.ui.platform.LocalContext.current.applicationContext
        as android.app.Application
    var showSplash by remember { mutableStateOf(true) }

    // One view model for the library, shared by the home screen and a group screen. A share that
    // arrives while the editor is open used to sit in `incomingUris` until the home screen was
    // composed again, which looked like a share that did nothing; owning the model here lets the
    // import start from whichever screen is on top.
    val homeViewModel: HomeViewModel = viewModel(
        factory = remember(container) {
            viewModelFactory { initializer { HomeViewModel(application, container) } }
        },
    )
    LaunchedEffect(incomingUris) {
        if (incomingUris.isNotEmpty()) {
            homeViewModel.translate(incomingUris)
            onIncomingConsumed()
        }
    }

    LaunchedEffect(Unit) {
        delay(350)
        showSplash = false
    }
    BackHandler(enabled = showSplash) { }

    val updateState by container.updateRepository.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val resumedBefore = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    LaunchedEffect(Unit) {
        // Let the splash settle before asking GitHub, so the first frame is never waiting on a
        // network round trip.
        delay(900)
        container.updateRepository.checkOnForeground()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                container.updateRepository.onResume()
                container.jccMetaRepository.refreshIfStale()
                // Coming back from the background is another time the reader enters the app: a
                // release published while it was away is offered without a manual check. The
                // first resume is the launch, which the delayed check above already covers.
                if (resumedBefore.getAndSet(true)) container.updateRepository.checkOnForeground()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(
        modifier = androidx.compose.ui.Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        NavHost(
            navController = navController,
            startDestination = "home",
            enterTransition = { Motion.screenEnter() },
            exitTransition = { Motion.screenExit() },
            popEnterTransition = { Motion.screenPopEnter() },
            popExitTransition = { Motion.screenPopExit() },
        ) {
            composable("home") {
                HomeScreen(
                    viewModel = homeViewModel,
                    onOpenPage = { pageId -> navController.navigate("editor/$pageId") },
                    onOpenGroup = { groupId -> navController.navigate("group/$groupId") },
                    onOpenSettings = { navController.navigate("settings") },
                    onOpenWebReader = { navController.navigate("web") },
                    onOpenLiveScreen = { navController.navigate("live") },
                    onOpenJccAssistant = { navController.navigate("jcc") },
                    onOpenChapter = { url -> navController.navigate("web?url=" + Uri.encode(url)) },
                    updateState = updateState,
                    onOpenUpdate = { container.updateRepository.openDialog() },
                )
            }

            composable("live") {
                LiveScreenTranslateScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onOpenSettings = { navController.navigate("settings") },
                )
            }

            composable("jcc") {
                JccAssistantScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onOpenSettings = { navController.navigate("settings") },
                )
            }

            composable(
                route = "group/{groupId}",
                arguments = listOf(navArgument("groupId") { type = NavType.StringType }),
            ) { entry ->
                GroupScreen(
                    viewModel = homeViewModel,
                    groupId = entry.arguments?.getString("groupId").orEmpty(),
                    onBack = { navController.popBackStack() },
                    onOpenPage = { pageId -> navController.navigate("editor/$pageId") },
                )
            }

            composable(
                route = "editor/{pageId}",
                arguments = listOf(navArgument("pageId") { type = NavType.StringType }),
            ) { entry ->
                val pageId = entry.arguments?.getString("pageId").orEmpty()
                val factory = remember(pageId) {
                    viewModelFactory { initializer { EditorViewModel(application, container, pageId) } }
                }
                val editorViewModel: EditorViewModel = viewModel(key = pageId, factory = factory)
                EditorScreen(
                    viewModel = editorViewModel,
                    onBack = { navController.popBackStack() },
                    onNavigateToPage = { nextId ->
                        navController.navigate("editor/$nextId") {
                            popUpTo("editor/{pageId}") { inclusive = true }
                        }
                    },
                )
            }

            composable(
                route = "canvas/{pageId}",
                arguments = listOf(navArgument("pageId") { type = NavType.StringType }),
            ) { entry ->
                val pageId = entry.arguments?.getString("pageId").orEmpty()
                val factory = remember(pageId) {
                    viewModelFactory { initializer { EditorViewModel(application, container, pageId) } }
                }
                val canvasViewModel: EditorViewModel = viewModel(key = "canvas-$pageId", factory = factory)
                EditorScreen(
                    viewModel = canvasViewModel,
                    onBack = { navController.popBackStack() },
                    onNavigateToPage = { nextId ->
                        navController.navigate("canvas/$nextId") {
                            popUpTo("canvas/{pageId}") { inclusive = true }
                        }
                    },
                    studioMode = true,
                )
            }

            composable(
                route = "web?url={url}",
                arguments = listOf(navArgument("url") {
                    type = NavType.StringType
                    defaultValue = ""
                }),
            ) { entry ->
                val factory = remember(container) {
                    viewModelFactory { initializer { WebReaderViewModel(application, container) } }
                }
                val webViewModel: WebReaderViewModel = viewModel(factory = factory)
                WebReaderScreen(
                    viewModel = webViewModel,
                    onBack = { navController.popBackStack() },
                    onOpenEditor = { pageId -> navController.navigate("canvas/$pageId") },
                    startUrl = entry.arguments?.getString("url")?.takeIf { it.isNotBlank() },
                )
            }

            composable("settings") {
                val factory = remember(container) {
                    viewModelFactory { initializer { SettingsViewModel(application, container) } }
                }
                val settingsViewModel: SettingsViewModel = viewModel(factory = factory)
                val fontPicker = androidx.activity.compose.rememberLauncherForActivityResult(
                    contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                ) { uri -> uri?.let(settingsViewModel::importFont) }
                SettingsScreen(
                    viewModel = settingsViewModel,
                    onBack = { navController.popBackStack() },
                    onPickFont = {
                        fontPicker.launch(
                            arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/octet-stream"),
                        )
                    },
                    updateState = updateState,
                    onCheckUpdate = { container.updateRepository.checkManually() },
                    onOpenUpdate = { container.updateRepository.openDialog() },
                )
            }
        }

        AnimatedVisibility(
            visible = showSplash,
            enter = fadeIn(tween(Motion.Panel, easing = Motion.Standard)),
            exit = slideOutVertically(tween(Motion.Screen, easing = Motion.Emphasized)) { -it / 10 } +
                scaleOut(tween(Motion.Screen, easing = Motion.Emphasized), targetScale = 1.06f) +
                fadeOut(tween(Motion.Screen, easing = Motion.Standard)),
        ) {
            SplashScreen()
        }

        UpdateHost(container.updateRepository)
    }
}
