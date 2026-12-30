package com.alexdyakin.lexicon

import com.alexdyakin.lexicon.ui.update.RequiredUpdateGate
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import com.alexdyakin.lexicon.data.SessionExpiry
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.alexdyakin.lexicon.data.SessionEnder
import com.alexdyakin.lexicon.data.TokenStore
import com.alexdyakin.lexicon.lexi.LexiService
import com.alexdyakin.lexicon.lexi.LexiSettingsStore
import com.alexdyakin.lexicon.ui.lexi.LexiScreen
import com.alexdyakin.lexicon.ui.weather.WeatherScreen
import com.alexdyakin.lexicon.ui.lights.LightsScreen
import com.alexdyakin.lexicon.ui.components.LaunchSequence
import com.alexdyakin.lexicon.ui.alchemy.AlchemyScreen
import com.alexdyakin.lexicon.ui.alchemy.KnowledgeBookScreen
import com.alexdyakin.lexicon.ui.alchemy.HoldfastScreen
import com.alexdyakin.lexicon.ui.events.EventsScreen
import com.alexdyakin.lexicon.ui.home.HomeScreen
import com.alexdyakin.lexicon.ui.lexicon.LexiconScreen
import com.alexdyakin.lexicon.ui.lexicon.DedicatedMediaMode
import com.alexdyakin.lexicon.ui.lexicon.DedicatedMediaPlayerScreen
import com.alexdyakin.lexicon.ui.lexicon.PlayerScreen
import com.alexdyakin.lexicon.ui.lexicon.PlaylistScreen
import com.alexdyakin.lexicon.ui.lexicon.MediaUploadScreen
import com.alexdyakin.lexicon.ui.lexicon.LiveStreamScreen
import com.alexdyakin.lexicon.ui.lexicon.QueueManagerScreen
import com.alexdyakin.lexicon.ui.lexicon.StorageDashboardScreen
import com.alexdyakin.lexicon.ui.login.LoginScreen
import com.alexdyakin.lexicon.ui.login.RegisterScreen
import com.alexdyakin.lexicon.ui.pokemon.PokemonScreen
import com.alexdyakin.lexicon.ui.pokemon.PokedexScreen
import com.alexdyakin.lexicon.ui.pokemon.PokemonShopScreen
import com.alexdyakin.lexicon.ui.pokemon.EggsScreen
import com.alexdyakin.lexicon.ui.pokemon.PokemonDetailScreen
import com.alexdyakin.lexicon.ui.pokemon.map.PokemonMapScreen
import com.alexdyakin.lexicon.ui.profile.ProfileScreen
import com.alexdyakin.lexicon.ui.notifications.NotificationsScreen
import com.alexdyakin.lexicon.ui.theme.LexiconTheme
import com.alexdyakin.lexicon.ui.voice.VoiceScreen
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Screen transition duration. Short enough not to slow navigation down. */
private const val NAV_ANIM_MS = 200

/** Saved-state key Register uses to hand the new username back to Sign in. */
private const val REGISTERED_USERNAME = "registeredUsername"

object Routes {
    const val LOGIN = "login"
    const val REGISTER = "register"
    const val HOME = "home"
    const val LEXICON = "lexicon"
    const val AUDIO_PLAYER = "audio-player"
    const val AUDIO_PLAYER_MEDIA = "audio-player/{mediaId}"
    const val AUDIO_PLAYER_PLAYLIST = "audio-player/playlist/{playlistId}"
    const val VIDEO_PLAYER = "video-player"
    const val VIDEO_PLAYER_MEDIA = "video-player/{mediaId}"
    const val VIDEO_PLAYER_PLAYLIST = "video-player/playlist/{playlistId}"
    const val AUDIOBOOKS = "audiobooks"
    const val AUDIOBOOKS_MEDIA = "audiobooks/{mediaId}"
    const val AUDIOBOOKS_PLAYLIST = "audiobooks/playlist/{playlistId}"
    const val PLAYER = "player"
    const val MEDIA_UPLOAD = "media-upload"
    const val MUSIC_STREAM = "music-stream"
    const val VIDEO_STREAM = "video-stream"
    const val QUEUE_MANAGER = "queue-manager?channel={channel}"
    const val STORAGE = "storage"
    const val PLAYLISTS = "playlists"
    const val PROFILE = "profile"
    const val ALCHEMY = "alchemy"
    const val KNOWLEDGE = "knowledge"
    const val HOLDFAST = "holdfast"
    const val EVENTS = "events"
    const val NOTIFICATIONS = "notifications"
    const val POKEMON = "pokemon"
    const val POKEDEX = "pokedex"
    const val POKEMON_SHOP = "pokemon-shop"
    const val EGGS = "eggs"
    const val POKEMON_DETAIL = "pokemon-detail/{id}"
    const val POKEMON_MAP = "pokemon-map"
    const val VOICE = "voice"
    const val LEXI = "lexi"
    const val WEATHER = "weather"
    const val LIGHTS = "lights"
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var tokenStore: TokenStore
    @Inject lateinit var lexiSettings: LexiSettingsStore
    @Inject lateinit var sessionEnder: SessionEnder
    @Inject lateinit var sessionExpiry: SessionExpiry

    // Android 13+ will not show notifications until the user grants this.
    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* no-op */ }

    /** The screen a notification asked for: read at launch, and again when one is tapped while the app runs. */
    private val requestedRoute = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Not again after a rotation, which recreates the activity with the same intent.
        if (savedInstanceState == null) requestedRoute.value = intent?.getStringExtra(EXTRA_ROUTE)

        askForNotificationPermission()

        resumeLexi()

        setContent {
            LexiconTheme {
                LexiconApp(
                    tokenStore = tokenStore,
                    sessionEnder = sessionEnder,
                    sessionExpiry = sessionExpiry,
                    requestedRoute = requestedRoute,
                    skipLaunchSequence = intent?.getBooleanExtra(EXTRA_SKIP_LAUNCH, false) == true,
                    onSignedOut = {
                        // Lexi speaks to the brain as the signed-in user, so it must not
                        // carry on listening for whoever picks the phone up next.
                        lexiSettings.setEnabled(false)
                        LexiService.stop(this)
                    },
                )
            }
        }
    }

    // Reached when a notification's intent asks for single-top delivery (push notifications do).
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_ROUTE)?.let { requestedRoute.value = it }
    }

    /**
     * Picks Lexi back up if the user left it on. A microphone foreground service can only be
     * started while the app is in the foreground, so this, rather than boot, is where Lexi
     * comes back after a restart.
     */
    private fun resumeLexi() {
        val micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (lexiSettings.settings.value.enabled && tokenStore.isLoggedIn && micGranted) {
            LexiService.start(this)
        }
    }

    private fun askForNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    companion object {
        /**
         * A route to open on launch. Used by Lexi's notification, and by
         * `adb shell am start -n …/.MainActivity -e route <route>` when sweeping the app for
         * screenshots. Any route the nav graph holds is accepted; anything else is ignored.
         */
        const val EXTRA_ROUTE = "route"

        /**
         * Skips the launch animation. Only for tooling — a screenshot sweep that sat through
         * the sequence on every one of 30 routes would spend most of its time watching a logo.
         */
        const val EXTRA_SKIP_LAUNCH = "skipLaunch"
    }
}

@Composable
private fun LexiconApp(
    tokenStore: TokenStore,
    sessionEnder: SessionEnder,
    sessionExpiry: SessionExpiry,
    requestedRoute: MutableStateFlow<String?>,
    skipLaunchSequence: Boolean = false,
    onSignedOut: () -> Unit,
) {
    val navController = rememberNavController()

    // Shown once per cold start, over the app rather than as a nav destination, so it
    // never lands on the back stack and cannot be returned to.
    var launching by rememberSaveable { mutableStateOf(!skipLaunchSequence) }

    // A stored bearer token means the session survived the app being killed
    val start = remember { if (tokenStore.isLoggedIn) Routes.HOME else Routes.LOGIN }
    // Re-read on every sign-in; read once, it kept greeting the previous user.
    var displayName by remember { mutableStateOf(tokenStore.username ?: "traveller") }
    val scope = rememberCoroutineScope()
    var signingOut by remember { mutableStateOf(false) }

    fun signOut() {
        if (signingOut) return
        signingOut = true
        onSignedOut()
        scope.launch {
            try {
                sessionEnder.signOut()
            } finally {
                signingOut = false
                sessionExpiry.reset()
                navController.navigate(Routes.LOGIN) { popUpTo(0) { inclusive = true } }
            }
        }
    }

    // The server stopped accepting this sign-in (expired, revoked, or the password changed
    // elsewhere). Said once, then the sign-in screen, instead of every screen failing alone.
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        sessionExpiry.events.collect {
            if (tokenStore.isLoggedIn) {
                Toast.makeText(context, "Your session has expired. Please sign in again.", Toast.LENGTH_LONG).show()
                signOut()
            }
        }
    }

    // Applied to every destination: forward navigation slides in from the right and
    // back pops the other way, so the stack has a sense of direction.
    RequiredUpdateGate {
    Box(Modifier.fillMaxSize()) {
    NavHost(
        navController = navController,
        startDestination = start,
        // Slide plus fade, and nothing else. This used to also scale both screens, so every
        // navigation ran three simultaneous animations for 340ms while the incoming screen was
        // still decoding its background bitmap. The scale did almost no work at 0.94-1.0 and
        // cost a relayout; dropping it and shortening the tween makes the app feel immediate
        // without losing the sense of direction.
        enterTransition = {
            slideInHorizontally(animationSpec = tween(NAV_ANIM_MS, easing = FastOutSlowInEasing)) { it / 3 } +
                fadeIn(animationSpec = tween(NAV_ANIM_MS))
        },
        exitTransition = {
            slideOutHorizontally(animationSpec = tween(NAV_ANIM_MS, easing = FastOutSlowInEasing)) { -it / 5 } +
                fadeOut(animationSpec = tween(NAV_ANIM_MS))
        },
        popEnterTransition = {
            slideInHorizontally(animationSpec = tween(NAV_ANIM_MS, easing = FastOutSlowInEasing)) { -it / 5 } +
                fadeIn(animationSpec = tween(NAV_ANIM_MS))
        },
        popExitTransition = {
            slideOutHorizontally(animationSpec = tween(NAV_ANIM_MS, easing = FastOutSlowInEasing)) { it / 3 } +
                fadeOut(animationSpec = tween(NAV_ANIM_MS))
        },
    ) {
        composable(Routes.LOGIN) { entry ->
            // Set by Register on success, so Sign in can say the account was created.
            val registered by entry.savedStateHandle
                .getStateFlow<String?>(REGISTERED_USERNAME, null)
                .collectAsState()
            LoginScreen(
                onLoggedIn = {
                    sessionExpiry.reset()
                    displayName = tokenStore.username ?: "traveller"
                    navController.navigate(Routes.HOME) {
                        popUpTo(Routes.LOGIN) { inclusive = true }
                    }
                },
                onRegister = { navController.navigate(Routes.REGISTER) },
                registeredUsername = registered,
                onRegisteredShown = { entry.savedStateHandle[REGISTERED_USERNAME] = null },
            )
        }
        composable(Routes.REGISTER) {
            RegisterScreen(
                onBackToLogin = { navController.popBackStack() },
                onRegistered = { username ->
                    navController.previousBackStackEntry?.savedStateHandle?.set(REGISTERED_USERNAME, username)
                    navController.popBackStack()
                },
            )
        }

        composable(Routes.HOME) {
            HomeScreen(
                displayName = displayName,
                onOpen = { key -> navController.navigate(key) },
                onLogout = ::signOut,
            )
        }

        composable(Routes.LEXICON) {
            // Card routes come straight from the dashboard definition, mirroring the web's
            // `<Link to>` values — see LexiconScreen's SECTIONS.
            LexiconScreen(
                onBack = { navController.popBackStack() },
                onOpen = { route -> navController.navigate(route) },
                onOpenProfile = { navController.navigate(Routes.PROFILE) },
                displayName = displayName,
            )
        }
        composable(Routes.MEDIA_UPLOAD) { MediaUploadScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.AUDIO_PLAYER) {
            DedicatedMediaPlayerScreen(
                mode = DedicatedMediaMode.AUDIO,
                onBack = { navController.popBackStack() },
                onOpenPlayer = { navController.navigate(Routes.PLAYER) },
            )
        }
        composable(Routes.AUDIO_PLAYER_MEDIA) { entry ->
            DedicatedMediaPlayerScreen(
                mode = DedicatedMediaMode.AUDIO,
                onBack = { navController.popBackStack() },
                onOpenPlayer = { navController.navigate(Routes.PLAYER) },
                initialMediaId = entry.arguments?.getString("mediaId")?.toIntOrNull(),
            )
        }
        composable(Routes.AUDIO_PLAYER_PLAYLIST) { entry ->
            DedicatedMediaPlayerScreen(
                mode = DedicatedMediaMode.AUDIO,
                onBack = { navController.popBackStack() },
                onOpenPlayer = { navController.navigate(Routes.PLAYER) },
                initialPlaylistId = entry.arguments?.getString("playlistId")?.toIntOrNull(),
            )
        }
        composable(Routes.VIDEO_PLAYER) {
            DedicatedMediaPlayerScreen(
                mode = DedicatedMediaMode.VIDEO,
                onBack = { navController.popBackStack() },
                onOpenPlayer = { navController.navigate(Routes.PLAYER) },
            )
        }
        composable(Routes.VIDEO_PLAYER_MEDIA) { entry ->
            DedicatedMediaPlayerScreen(
                mode = DedicatedMediaMode.VIDEO,
                onBack = { navController.popBackStack() },
                onOpenPlayer = { navController.navigate(Routes.PLAYER) },
                initialMediaId = entry.arguments?.getString("mediaId")?.toIntOrNull(),
            )
        }
        composable(Routes.VIDEO_PLAYER_PLAYLIST) { entry ->
            DedicatedMediaPlayerScreen(
                mode = DedicatedMediaMode.VIDEO,
                onBack = { navController.popBackStack() },
                onOpenPlayer = { navController.navigate(Routes.PLAYER) },
                initialPlaylistId = entry.arguments?.getString("playlistId")?.toIntOrNull(),
            )
        }
        composable(Routes.AUDIOBOOKS) {
            DedicatedMediaPlayerScreen(
                mode = DedicatedMediaMode.AUDIOBOOK,
                onBack = { navController.popBackStack() },
                onOpenPlayer = { navController.navigate(Routes.PLAYER) },
            )
        }
        composable(Routes.AUDIOBOOKS_MEDIA) { entry ->
            DedicatedMediaPlayerScreen(
                mode = DedicatedMediaMode.AUDIOBOOK,
                onBack = { navController.popBackStack() },
                onOpenPlayer = { navController.navigate(Routes.PLAYER) },
                initialMediaId = entry.arguments?.getString("mediaId")?.toIntOrNull(),
            )
        }
        composable(Routes.AUDIOBOOKS_PLAYLIST) { entry ->
            DedicatedMediaPlayerScreen(
                mode = DedicatedMediaMode.AUDIOBOOK,
                onBack = { navController.popBackStack() },
                onOpenPlayer = { navController.navigate(Routes.PLAYER) },
                initialPlaylistId = entry.arguments?.getString("playlistId")?.toIntOrNull(),
            )
        }
        // Two fixed-channel stream routes, matching /music-stream and /video-stream on the web.
        // There is no combined "live stream" hub — the web's /live-stream is only a redirect.
        composable(Routes.MUSIC_STREAM) {
            LiveStreamScreen(
                channel = "music",
                onBack = { navController.popBackStack() },
                onOpenQueueManager = { channel -> navController.navigate("queue-manager?channel=$channel") },
            )
        }
        composable(Routes.VIDEO_STREAM) {
            LiveStreamScreen(
                channel = "video",
                onBack = { navController.popBackStack() },
                onOpenQueueManager = { channel -> navController.navigate("queue-manager?channel=$channel") },
            )
        }
        composable(
            Routes.QUEUE_MANAGER,
            arguments = listOf(navArgument("channel") { defaultValue = "video" }),
        ) { entry ->
            QueueManagerScreen(
                channel = entry.arguments?.getString("channel") ?: "video",
                onBack = { navController.popBackStack() },
                onOpenStream = { channel ->
                    navController.navigate(if (channel == "music") Routes.MUSIC_STREAM else Routes.VIDEO_STREAM)
                },
            )
        }
        composable(Routes.STORAGE) { StorageDashboardScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.PLAYER) { PlayerScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.PLAYLISTS) { PlaylistScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.PROFILE) { ProfileScreen(onBack = { navController.popBackStack() }) }

        composable(Routes.ALCHEMY) { AlchemyScreen(onBack = { navController.popBackStack() }, onOpenKnowledge = { navController.navigate(Routes.KNOWLEDGE) }) }
        composable(Routes.KNOWLEDGE) { KnowledgeBookScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.HOLDFAST) { HoldfastScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.EVENTS) { EventsScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.NOTIFICATIONS) { NotificationsScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.POKEMON) { PokemonScreen(onBack = { navController.popBackStack() }, onOpenMap = { navController.navigate(Routes.POKEMON_MAP) }, onOpenPokedex = { navController.navigate(Routes.POKEDEX) }, onOpenShop = { navController.navigate(Routes.POKEMON_SHOP) }, onOpenEggs = { navController.navigate(Routes.EGGS) }, onOpenPokemon = { id -> navController.navigate("pokemon-detail/$id") }) }
        composable(Routes.POKEMON_MAP) { PokemonMapScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.POKEDEX) { PokedexScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.POKEMON_SHOP) { PokemonShopScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.EGGS) { EggsScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.POKEMON_DETAIL) { entry -> PokemonDetailScreen(entry.arguments?.getString("id")?.toLongOrNull() ?: 0, onBack = { navController.popBackStack() }) }
        composable(Routes.VOICE) { VoiceScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.LEXI) { LexiScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.WEATHER) { WeatherScreen(onBack = { navController.popBackStack() }) }
        composable(Routes.LIGHTS) { LightsScreen(onBack = { navController.popBackStack() }) }
    }

    // Deep link from a notification, or from the screenshot sweep. Honoured only for a
    // signed-in user, and only for a route the graph actually holds — an unknown or
    // malformed extra is ignored rather than throwing.
    val route by requestedRoute.collectAsState()
    LaunchedEffect(route) {
        val wanted = route ?: return@LaunchedEffect
        requestedRoute.value = null
        if (wanted.isBlank() || wanted == Routes.HOME || !tokenStore.isLoggedIn) return@LaunchedEffect
        runCatching { navController.navigate(wanted) }
    }

        if (launching) {
            LaunchSequence(onFinished = { launching = false })
        }
    }
    }
}
