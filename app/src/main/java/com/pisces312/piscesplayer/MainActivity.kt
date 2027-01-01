package com.pisces312.piscesplayer

import com.pisces312.piscesplayer.presentation.navigation.navigateSafely

import android.Manifest
import android.content.ComponentName
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import com.pisces312.piscesplayer.utils.traceSection
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.CallSuper
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.window.core.layout.WindowSizeClass
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerSheetState

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.navigation.NavHostController
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.pisces312.piscesplayer.presentation.karaoke.KaraokeStageBackground
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.pisces312.piscesplayer.data.preferences.AppThemeMode
import com.pisces312.piscesplayer.data.preferences.NavBarStyle
import com.pisces312.piscesplayer.data.preferences.sanitizeNavBarCornerRadius
import com.pisces312.piscesplayer.data.preferences.ThemePreferencesRepository
import com.pisces312.piscesplayer.data.preferences.UserPreferencesRepository
import com.pisces312.piscesplayer.data.service.MusicService
import com.pisces312.piscesplayer.data.worker.SyncManager
import com.pisces312.piscesplayer.data.worker.SyncProgress
import com.pisces312.piscesplayer.presentation.components.AllFilesAccessDialog
import com.pisces312.piscesplayer.presentation.components.AppSidebarDrawer
import com.pisces312.piscesplayer.presentation.components.CrashReportDialog
import com.pisces312.piscesplayer.data.database.DatabaseVersionGuard
import com.pisces312.piscesplayer.presentation.components.DatabaseDowngradeScreen
import com.pisces312.piscesplayer.presentation.components.TemporarySessionBanner
import com.pisces312.piscesplayer.presentation.components.clearBlockedDatabaseAndExit
import com.pisces312.piscesplayer.presentation.components.enterTemporarySession
import com.pisces312.piscesplayer.presentation.components.exitTemporarySessionAndRestart
import com.pisces312.piscesplayer.presentation.components.restartForTemporarySession
import com.pisces312.piscesplayer.presentation.components.DismissUndoBar
import com.pisces312.piscesplayer.presentation.components.DrawerDestination
import com.pisces312.piscesplayer.presentation.components.MiniPlayerBottomSpacer
import com.pisces312.piscesplayer.presentation.components.MiniPlayerHeight
import com.pisces312.piscesplayer.presentation.components.PlayerInternalNavigationBar
import com.pisces312.piscesplayer.presentation.components.PlayerNavigationRail
import com.pisces312.piscesplayer.presentation.components.UnifiedPlayerSheetV2
import com.pisces312.piscesplayer.presentation.components.LocalSongTools
import com.pisces312.piscesplayer.presentation.components.SongToolDialogs
import com.pisces312.piscesplayer.presentation.components.SongTools
import com.pisces312.piscesplayer.presentation.model.SettingsCategory
import com.pisces312.piscesplayer.presentation.components.calculatePlayerSheetCollapsedTargetY
import com.pisces312.piscesplayer.presentation.components.resolveNavBarOccupiedHeight
import com.pisces312.piscesplayer.presentation.components.resolveNavBarSurfaceHeight
import com.pisces312.piscesplayer.presentation.components.sanitizeNavigationBarBottomInset
import com.pisces312.piscesplayer.presentation.navigation.AppNavigation
import com.pisces312.piscesplayer.presentation.navigation.Screen
import com.pisces312.piscesplayer.presentation.navigation.consumeHomeCardShortcuts
import com.pisces312.piscesplayer.presentation.screens.SetupScreen
import com.pisces312.piscesplayer.presentation.viewmodel.MainViewModel
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import com.pisces312.piscesplayer.ui.theme.PiscesPlayerTheme
import com.pisces312.piscesplayer.ui.theme.resolveAppWideNowPlayingColorSchemePair
import com.pisces312.piscesplayer.utils.AppLocaleManager
import com.pisces312.piscesplayer.utils.AppShortcutManager
import com.pisces312.piscesplayer.utils.CrashHandler
import com.pisces312.piscesplayer.utils.LogUtils
import com.pisces312.piscesplayer.utils.shouldKeepScreenAwake
import com.pisces312.piscesplayer.data.voice.VoiceModel
import com.pisces312.piscesplayer.presentation.voice.VoiceAssistantButton
import com.pisces312.piscesplayer.presentation.voice.VoiceCommandsGuideDialog
import com.pisces312.piscesplayer.presentation.voice.VoiceAssistantController
import com.pisces312.piscesplayer.presentation.voice.VoiceDownloadDialog
import com.pisces312.piscesplayer.presentation.voice.VoiceListeningOverlay
import com.pisces312.piscesplayer.presentation.voice.VoiceModelDeleteButton
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape
import com.pisces312.piscesplayer.presentation.utils.AppHapticsConfig
import com.pisces312.piscesplayer.presentation.utils.LocalAppHapticsConfig
import com.pisces312.piscesplayer.presentation.utils.NoOpHapticFeedback
import com.pisces312.piscesplayer.utils.CrashLogData
import javax.annotation.concurrent.Immutable
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map


@Immutable
data class BottomNavItem(
    val label: String,
    @DrawableRes val iconResId: Int,
    @DrawableRes val selectedIconResId: Int? = null,
    val screen: Screen
)

private data class DismissUndoBarSlice(
    val isVisible: Boolean = false,
    val durationMillis: Long = 4000L
)

@androidx.annotation.OptIn(UnstableApi::class)
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val playerViewModel: PlayerViewModel by viewModels()
    private val mainViewModel: MainViewModel by viewModels()
    private var isUIVisiblyReady = false
    private var mediaControllerFuture: ListenableFuture<MediaController>? = null
    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository
    @Inject
    lateinit var themePreferencesRepository: ThemePreferencesRepository
    @Inject
    lateinit var syncManager: SyncManager
    @Inject
    lateinit var appShortcutManager: AppShortcutManager
    @Inject
    internal lateinit var voiceModel: VoiceModel
    private lateinit var voiceAssistant: VoiceAssistantController
    private val voiceScreenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = voiceAssistant.refresh()
    }
    private val _pendingPlaylistNavigation = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private val _pendingShuffleAll = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val _pendingUpdatesNavigation = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val _pendingSoundscapeNavigation = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val pendingMetronomeNavigation = kotlinx.coroutines.flow.MutableStateFlow(false)

    private val requestAllFilesAccessLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { _ ->
    }

    @CallSuper
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    @OptIn(ExperimentalPermissionsApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        LogUtils.d(this, "onCreate")
        val splashScreen = installSplashScreen()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        super.onCreate(savedInstanceState)

        // A database written by a newer build cannot be opened by this one, and Room throws from
        // a background thread when anything touches it (see DatabaseVersionGuard). Render the
        // explanation and return before any ViewModel, preference store or player is created.
        // A temporary session is the one exception: the user asked to read a copy of that
        // database so they can export a backup first, and it opens normally.
        val blockedDatabaseState = DatabaseVersionGuard.state?.takeIf { it.isBlocked }
        if (blockedDatabaseState != null && !DatabaseVersionGuard.isTemporarySession) {
            splashScreen.setKeepOnScreenCondition { false }
            setContent {
                PiscesPlayerTheme(darkTheme = isSystemInDarkTheme()) {
                    var preparingTemporarySession by remember { mutableStateOf(false) }
                    DatabaseDowngradeScreen(
                        onDiskVersion = blockedDatabaseState.onDiskVersion,
                        appVersion = blockedDatabaseState.appVersion,
                        isPreparingTemporarySession = preparingTemporarySession,
                        onBrowseTemporarily = {
                            if (!preparingTemporarySession) {
                                preparingTemporarySession = true
                                lifecycleScope.launch {
                                    if (enterTemporarySession(this@MainActivity)) {
                                        restartForTemporarySession(this@MainActivity)
                                    } else {
                                        preparingTemporarySession = false
                                        Toast.makeText(
                                            this@MainActivity,
                                            R.string.db_downgrade_browse_failed,
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                        },
                        onQuit = { finishAffinity() },
                        onResetDatabase = { clearBlockedDatabaseAndExit(this@MainActivity) }
                    )
                }
            }
            return
        }
        val isTemporarySession = DatabaseVersionGuard.isTemporarySession
        lifecycleScope.launch { appShortcutManager.refreshLauncherShortcuts() }
        voiceAssistant = VoiceAssistantController(this, userPreferencesRepository, voiceModel, playerViewModel)
        androidx.core.content.ContextCompat.registerReceiver(this, voiceScreenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                syncManager.syncWhileMainActivityResumed()
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    combine(
                        userPreferencesRepository.keepScreenAwakeWhilePlayingFlow,
                        playerViewModel.stablePlayerState
                            .map { state -> state.isPlaying }
                            .distinctUntilChanged(),
                        voiceAssistant.state.map { it.keepAwake }.distinctUntilChanged(),
                        { enabled, playing, voice -> shouldKeepScreenAwake(enabled, playing) || voice },
                    ).distinctUntilChanged().collect { keepAwake ->
                        if (keepAwake) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                    }
                } finally {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        splashScreen.setKeepOnScreenCondition { false }

        val isBenchmarkMode = intent.getBooleanExtra("is_benchmark", false)
        val shouldBenchmarkRebuildDatabase =
            isBenchmarkMode && intent.getBooleanExtra("benchmark_rebuild_database", false)
        Timber.tag("PiscesBenchmark").i(
            "onCreate benchmark=$isBenchmarkMode rebuildDatabase=$shouldBenchmarkRebuildDatabase"
        )
        if (shouldBenchmarkRebuildDatabase) {
            lifecycleScope.launch {
                userPreferencesRepository.setInitialSetupDone(true)
                Timber.tag("PiscesBenchmark").i("Enqueueing benchmark database rebuild")
                syncManager.rebuildDatabase()
                delay(1_500L)
                playerViewModel.prepareBenchmarkPlayerFromLibrary()
            }
        }

        setContent {
            val systemDarkTheme = isSystemInDarkTheme()
            val appThemeMode by themePreferencesRepository.appThemeModeFlow.collectAsStateWithLifecycle(initialValue = AppThemeMode.FOLLOW_SYSTEM)
            val useDarkTheme = when (appThemeMode) {
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                else -> systemDarkTheme
            }
            val globalNowPlayingThemeEnabled by themePreferencesRepository
                .globalNowPlayingThemeEnabledFlow
                .collectAsStateWithLifecycle(initialValue = false)
            val activePlayerColorSchemePair by playerViewModel
                .activePlayerColorSchemePair
                .collectAsStateWithLifecycle()
            val themedAlbumArtUri by playerViewModel
                .currentThemedAlbumArtUri
                .collectAsStateWithLifecycle()
            val stablePlayerState by playerViewModel
                .stablePlayerState
                .collectAsStateWithLifecycle()
            val currentSongId = stablePlayerState.currentSong?.id
            val currentSongScheme = activePlayerColorSchemePair.takeIf {
                val artworkUri = stablePlayerState.currentSong?.albumArtUriString
                !artworkUri.isNullOrBlank() && artworkUri == themedAlbumArtUri
            }
            var lastValidNowPlayingSongId by remember { mutableStateOf<String?>(null) }
            var lastValidNowPlayingScheme by remember {
                mutableStateOf<com.pisces312.piscesplayer.presentation.viewmodel.ColorSchemePair?>(null)
            }
            LaunchedEffect(currentSongId, currentSongScheme) {
                when {
                    currentSongId == null -> {
                        lastValidNowPlayingSongId = null
                        lastValidNowPlayingScheme = null
                    }
                    currentSongScheme != null -> {
                        lastValidNowPlayingSongId = currentSongId
                        lastValidNowPlayingScheme = currentSongScheme
                    }
                }
            }
            val appWideNowPlayingScheme = resolveAppWideNowPlayingColorSchemePair(
                enabled = globalNowPlayingThemeEnabled,
                currentSongId = currentSongId,
                isPlaying = stablePlayerState.isPlaying,
                currentSongScheme = currentSongScheme,
                lastValidSongId = lastValidNowPlayingSongId,
                lastValidScheme = lastValidNowPlayingScheme
            )
            val isSetupComplete by mainViewModel.isSetupComplete.collectAsStateWithLifecycle()
            
            var showCrashReportDialog by remember { mutableStateOf(false) }
            var crashLogData by remember { mutableStateOf<CrashLogData?>(null) }
            
            // Only media permission gates the main app. Notification permission is
            // requested during setup but must not force re-entry after setup completes.
            val mediaPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                listOf(Manifest.permission.READ_MEDIA_AUDIO)
            } else {
                buildList {
                    add(Manifest.permission.READ_EXTERNAL_STORAGE)
                    // Android 10 (API 29) only: legacy-storage write grant, needed for tag edits
                    // and file deletion (see SetupScreen.MediaPermissionPage). Never request it
                    // above API 29 - the manifest declares it with maxSdkVersion 29.
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                        add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    }
                }
            }
            @OptIn(ExperimentalPermissionsApi::class)
            val mediaPermissionState = rememberMultiplePermissionsState(permissions = mediaPermissions)
            val mediaPermissionsValid = mediaPermissionState.allPermissionsGranted
            val showSetupScreen = remember(isSetupComplete, mediaPermissionsValid, isBenchmarkMode) {
                when {
                    isBenchmarkMode -> false
                    isSetupComplete == null -> null
                    else -> !isSetupComplete!! || !mediaPermissionsValid
                }
            }

            LaunchedEffect(showSetupScreen) {
                if (showSetupScreen == false) {
                     LogUtils.i(this, "Setup complete/skipped and permissions valid. Starting sync.")
                     mainViewModel.startSync()
                }
            }

            LaunchedEffect(Unit) {
                if (!isBenchmarkMode && CrashHandler.hasCrashLog()) {
                    crashLogData = CrashHandler.getCrashLog()
                    showCrashReportDialog = true
                }
            }

            val navController = rememberNavController()
            DisposableEffect(navController) {
                val blockedRoutes = setOf(
                    Screen.KaraokeStage.route, Screen.Metronome.route, Screen.SleepSoundscape.route,
                    Screen.MusicQuiz.route, Screen.RhythmGame.route, Screen.RhythmRecord.route,
                    Screen.RhythmQuick.route, Screen.Medley.route, Screen.MelodyScore.route,
                    Screen.OriginalAudioScore.route, Screen.TalkingPiano.route,
                )
                val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
                    voiceAssistant.setNormalPage(destination.route?.let { it !in blockedRoutes } == true)
                }
                navController.addOnDestinationChangedListener(listener)
                onDispose {
                    navController.removeOnDestinationChangedListener(listener)
                    voiceAssistant.setNormalPage(false)
                }
            }
            val navEntry by navController.currentBackStackEntryAsState()
            val karaokeSystemBarBackground = KaraokeStageBackground.takeIf {
                navEntry?.destination?.route == Screen.KaraokeStage.route
            }
            PiscesPlayerTheme(
                darkTheme = useDarkTheme,
                colorSchemePairOverride = appWideNowPlayingScheme,
                systemBarBackground = karaokeSystemBarBackground,
            ) {
                VoiceDownloadDialog(voiceAssistant)
                VoiceCommandsGuideDialog(voiceAssistant)
                var contentVisible by remember { mutableStateOf(false) }
                val contentAlpha by animateFloatAsState(
                    targetValue = if (contentVisible) 1f else 0f,
                    animationSpec = tween(600, easing = LinearOutSlowInEasing),
                    label = "AppContentAlpha"
                )

                LaunchedEffect(Unit) {
                    delay(100)
                    contentVisible = true
                }

                Surface(
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = contentAlpha }, 
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (showSetupScreen == null) {
                        SetupGateLoadingScreen()
                    } else {
                        AnimatedContent(
                            targetState = showSetupScreen,
                            transitionSpec = {
                                if (targetState) {
                                    fadeIn(animationSpec = tween(400)) togetherWith fadeOut(animationSpec = tween(400))
                                } else {
                                    scaleIn(initialScale = 0.95f, animationSpec = tween(450)) + fadeIn(animationSpec = tween(450)) togetherWith
                                            slideOutHorizontally(targetOffsetX = { -it }, animationSpec = tween(450)) + fadeOut(animationSpec = tween(450))
                                }
                            },
                            label = "SetupTransition"
                        ) { shouldShowSetup ->
                            if (shouldShowSetup) {
                                SetupScreen(onSetupComplete = {
                                })
                            } else {
                                MainAppContent(playerViewModel, mainViewModel, isTemporarySession, navController)
                            }
                        }
                    }

                    if (showCrashReportDialog && crashLogData != null) {
                        CrashReportDialog(
                            crashLog = crashLogData!!,
                            onDismiss = {
                                CrashHandler.clearCrashLog()
                                crashLogData = null
                                showCrashReportDialog = false
                            }
                        )
                    }
                }
            }
        }
        handleIntent(intent, acceptHomeCardShortcut = savedInstanceState == null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?, acceptHomeCardShortcut: Boolean = true) {
        if (intent == null) return

        when {
            intent.action == MainActivityIntentContract.ACTION_OPEN_HOME_CARD -> {
                if (acceptHomeCardShortcut &&
                    (DatabaseVersionGuard.state?.isBlocked != true || DatabaseVersionGuard.isTemporarySession)
                ) {
                    mainViewModel.openHomeCardShortcut(
                        intent.getStringExtra(MainActivityIntentContract.EXTRA_HOME_CARD_TYPE),
                        intent.getStringExtra(MainActivityIntentContract.EXTRA_HOME_CARD_TARGET_ID),
                    )
                }
                intent.action = null
            }

            intent.action == MainActivityIntentContract.ACTION_SHUFFLE_ALL -> {
                Timber.tag("TileDebug").d("handleIntent: ACTION_SHUFFLE_ALL received")
                playerViewModel.triggerShuffleAllFromTile()
                intent.action = null
            }
            
            intent.action == MainActivityIntentContract.ACTION_OPEN_PLAYLIST -> {
                intent.getStringExtra(MainActivityIntentContract.EXTRA_PLAYLIST_ID)?.let { playlistId ->
                    _pendingPlaylistNavigation.value = playlistId
                }
                intent.action = null
            }

            intent.action == MainActivityIntentContract.ACTION_OPEN_UPDATES -> {
                _pendingUpdatesNavigation.value = true
                intent.action = null
            }

            intent.action == MainActivityIntentContract.ACTION_OPEN_SOUNDSCAPE -> {
                _pendingSoundscapeNavigation.value = true
                intent.action = null
            }

            intent.action == MainActivityIntentContract.ACTION_OPEN_METRONOME -> {
                pendingMetronomeNavigation.value = true
                intent.action = null
            }

            intent.getBooleanExtra("ACTION_SHOW_PLAYER", false) -> {
                playerViewModel.showPlayer()
            }

            intent.action == android.content.Intent.ACTION_VIEW && intent.data != null -> {
                intent.data?.let { uri ->
                    persistUriPermissionIfNeeded(intent, uri)
                    playerViewModel.playExternalUri(uri)
                }
                clearExternalIntentPayload(intent)
            }

            intent.action == android.content.Intent.ACTION_SEND && intent.type?.startsWith("audio/") == true -> {
                resolveStreamUri(intent)?.let { uri ->
                    persistUriPermissionIfNeeded(intent, uri)
                    playerViewModel.playExternalUri(uri)
                }
                clearExternalIntentPayload(intent)
            }
            
            intent.action == "com.pisces312.piscesplayer.ACTION_PLAY_SONG" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                     intent.getParcelableExtra("song", com.pisces312.piscesplayer.data.model.Song::class.java)?.let { song ->
                         playerViewModel.playSong(song)
                     }
                } else {
                     @Suppress("DEPRECATION")
                     intent.getParcelableExtra<com.pisces312.piscesplayer.data.model.Song>("song")?.let { song ->
                         playerViewModel.playSong(song)
                     }
                }
                intent.action = null
            }
        }
    }
    
    private fun resolveStreamUri(intent: Intent): android.net.Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java)?.let { return it }
        } else {
            @Suppress("DEPRECATION")
            val legacyUri = intent.getParcelableExtra<android.net.Uri>(android.content.Intent.EXTRA_STREAM)
            if (legacyUri != null) return legacyUri
        }

        intent.clipData?.let { clipData ->
            if (clipData.itemCount > 0) {
                return clipData.getItemAt(0).uri
            }
        }

        return intent.data
    }

    private fun persistUriPermissionIfNeeded(intent: Intent, uri: android.net.Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            val hasPersistablePermission = intent.flags and android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0
            if (hasPersistablePermission) {
                val takeFlags = intent.flags and (android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                if (takeFlags != 0) {
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (securityException: SecurityException) {
                        Timber.tag("MainActivity").w(securityException, "Unable to persist URI permission for $uri")
                    } catch (illegalArgumentException: IllegalArgumentException) {
                        Timber.tag("MainActivity").w(illegalArgumentException, "Persistable URI permission not granted for $uri")
                    }
                }
            }
        }
    }

    private fun clearExternalIntentPayload(intent: Intent) {
        intent.data = null
        intent.clipData = null
        intent.removeExtra(android.content.Intent.EXTRA_STREAM)
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun SetupGateLoadingScreen() {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularWavyProgressIndicator()
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = "Preparing setup…",
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Composable
    private fun MainAppContent(
        playerViewModel: PlayerViewModel,
        mainViewModel: MainViewModel,
        isTemporarySession: Boolean,
        navController: NavHostController,
    ) = traceSection("MainActivity.MainAppContent") {
        val isSyncing by mainViewModel.isSyncing.collectAsStateWithLifecycle()
        val hasCompletedInitialSync by mainViewModel.hasCompletedInitialSync.collectAsStateWithLifecycle()
        val syncProgress by mainViewModel.syncProgress.collectAsStateWithLifecycle()

        LaunchedEffect(navController, mainViewModel) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                navController.consumeHomeCardShortcuts(
                    pending = mainViewModel.pendingHomeCardShortcut,
                    confirm = mainViewModel::confirmHomeCardShortcut,
                    onPageOpened = { playerViewModel.collapsePlayerSheet() },
                )
            }
        }

        val context = LocalContext.current
        LaunchedEffect(Unit) {
            mainViewModel.syncFailed.collect {
                Toast.makeText(
                    context,
                    context.getString(R.string.sync_failed_toast),
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        val isMediaControllerReady by playerViewModel.isMediaControllerReady.collectAsStateWithLifecycle()
        
        val pendingPlaylistNav by _pendingPlaylistNavigation.collectAsStateWithLifecycle()
        var processedPlaylistId by remember { mutableStateOf<String?>(null) }
        
        LaunchedEffect(pendingPlaylistNav, isMediaControllerReady) {
            val playlistId = pendingPlaylistNav
            if (playlistId != null && playlistId != processedPlaylistId && isMediaControllerReady) {
                processedPlaylistId = playlistId
                var success = false
                var attempts = 0
                while (!success && attempts < 50) {
                    try {
                        success = navController.navigateSafely(Screen.PlaylistDetail.createRoute(playlistId))
                        if (success) {
                            _pendingPlaylistNavigation.value = null
                        } else {
                            delay(100)
                            attempts++
                        }
                    } catch (e: IllegalArgumentException) {
                        delay(100)
                        attempts++
                    }
                }
            } else if (playlistId == null) {
                processedPlaylistId = null
            }
        }

        val pendingUpdatesNav by _pendingUpdatesNavigation.collectAsStateWithLifecycle()
        LaunchedEffect(pendingUpdatesNav) {
            if (!pendingUpdatesNav) return@LaunchedEffect
            // The NavHost may not be attached yet when the activity is cold-started from the notification.
            repeat(50) {
                if (navController.navigateSafely(Screen.Updates.route)) {
                    _pendingUpdatesNavigation.value = false
                    return@LaunchedEffect
                }
                delay(100)
            }
            _pendingUpdatesNavigation.value = false
        }

        val pendingSoundscapeNav by _pendingSoundscapeNavigation.collectAsStateWithLifecycle()
        LaunchedEffect(pendingSoundscapeNav) {
            if (!pendingSoundscapeNav) return@LaunchedEffect
            repeat(50) {
                if (navController.navigateSafely(Screen.SleepSoundscape.route)) {
                    _pendingSoundscapeNavigation.value = false
                    return@LaunchedEffect
                }
                delay(100)
            }
            _pendingSoundscapeNavigation.value = false
        }

        val pendingMetronome by pendingMetronomeNavigation.collectAsStateWithLifecycle()
        LaunchedEffect(pendingMetronome) {
            if (!pendingMetronome) return@LaunchedEffect
            repeat(50) {
                if (navController.currentDestination?.route == Screen.Metronome.route ||
                    navController.navigateSafely(Screen.Metronome.route)
                ) {
                    pendingMetronomeNavigation.value = false
                    return@LaunchedEffect
                }
                delay(100)
            }
            pendingMetronomeNavigation.value = false
        }

        var canShowLoadingIndicator by remember { mutableStateOf(false) }
        var loadingShownTimestamp by remember { mutableStateOf(0L) }
        val minimumDisplayDuration = 1500L

        val shouldPotentiallyShowLoading = isSyncing && !hasCompletedInitialSync

        LaunchedEffect(shouldPotentiallyShowLoading) {
            if (shouldPotentiallyShowLoading) {
                delay(300L)
                if (mainViewModel.isSyncing.value && !mainViewModel.hasCompletedInitialSync.value) {
                    canShowLoadingIndicator = true
                    loadingShownTimestamp = System.currentTimeMillis()
                }
            } else {
                if (canShowLoadingIndicator && loadingShownTimestamp > 0) {
                    val elapsed = System.currentTimeMillis() - loadingShownTimestamp
                    val remaining = minimumDisplayDuration - elapsed
                    if (remaining > 0) {
                        delay(remaining)
                    }
                }
                canShowLoadingIndicator = false
                loadingShownTimestamp = 0L
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            MainUI(playerViewModel, navController, isTemporarySession)

            if (canShowLoadingIndicator) {
                LoadingOverlay(syncProgress)
            }
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Composable
    private fun MainUI(
        playerViewModel: PlayerViewModel,
        navController: NavHostController,
        isTemporarySession: Boolean
    ) = traceSection("MainActivity.MainUI") {
        val navLabelHome = stringResource(R.string.nav_label_home)
        val navLabelSearch = stringResource(R.string.nav_label_search)
        val navLabelLibrary = stringResource(R.string.nav_label_library)
        val navLabelGames = stringResource(R.string.nav_label_games)
        val navLabelLearn = stringResource(R.string.nav_label_learn)
        val commonNavItems = remember(navLabelHome, navLabelSearch, navLabelLibrary, navLabelGames, navLabelLearn) {
            persistentListOf(
                BottomNavItem(navLabelHome, R.drawable.rounded_home_24, R.drawable.home_24_rounded_filled, Screen.Home),
                BottomNavItem(navLabelSearch, R.drawable.rounded_search_24, R.drawable.rounded_search_24, Screen.Search),
                BottomNavItem(navLabelLibrary, R.drawable.rounded_library_music_24, R.drawable.round_library_music_24, Screen.Library),
                BottomNavItem(navLabelGames, R.drawable.rounded_sports_esports_24, R.drawable.rounded_sports_esports_24, Screen.MusicGameHub),
                BottomNavItem(navLabelLearn, R.drawable.rounded_school_24, R.drawable.rounded_school_24, Screen.MusicLearning)
            )
        }
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = if (navBackStackEntry?.destination?.route == Screen.ScoreChoice.route) {
            navController.previousBackStackEntry?.destination?.route
        } else navBackStackEntry?.destination?.route
        val suppressPlayerSheet = currentRoute == Screen.KaraokeStage.route || currentRoute == Screen.TalkingPiano.route ||
            currentRoute == Screen.ChordProgression.route || currentRoute == Screen.Medley.route ||
            currentRoute == Screen.MelodyScore.route ||
            currentRoute == Screen.OriginalAudioScore.route
        var isSearchBarActive by remember { mutableStateOf(false) }
        val windowSizeClass = currentWindowAdaptiveInfo().windowSizeClass
        val useNavigationRail =
            windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)

        val routesWithHiddenNavigationBar = remember {
            setOf(
                Screen.Settings.route,
                Screen.Accounts.route,
                Screen.PlaylistDetail.route,
                Screen.DailyMixScreen.route,
                Screen.RecentlyPlayed.route,
                Screen.GenreDetail.route,
                Screen.AlbumDetail.route,
                Screen.ArtistDetail.route,
                Screen.DJSpace.route,
                Screen.NavBarCrRad.route,
                Screen.About.route,
                Screen.EditTransition.route,
                Screen.Experimental.route,
                Screen.ArtistSettings.route,
                Screen.Equalizer.route,
                Screen.SettingsCategory.route,
                Screen.DelimiterConfig.route,
                Screen.PaletteStyle.route,
                Screen.RecentlyPlayed.route,
                Screen.DeviceCapabilities.route,
                Screen.EasterEgg.route,
                Screen.WordDelimiterConfig.route,
                Screen.AudioBookmarks.route,
                Screen.AudioBookmarkFolder.route,
                Screen.MusicQuiz.route,
                Screen.SleepSoundscape.route,
                Screen.Metronome.route,
                Screen.RhythmSongPicker.route,
                Screen.RhythmSetup.route,
                Screen.RhythmGame.route,
                Screen.RhythmQuick.route,
                Screen.RhythmRecord.route,
                Screen.KaraokePicker.route,
                Screen.KaraokeStage.route,
                Screen.TalkingPiano.route,
                Screen.ChordProgression.route,
                Screen.Medley.route,
                Screen.MelodyScore.route,
                Screen.OriginalAudioScore.route,
                Screen.Updates.route,
                Screen.ClassicalBrowse.route,
                Screen.ClassicalComposer.route,
                Screen.ClassicalWork.route,
                Screen.MidiLibrary.route
            )
        }
        val shouldHideNavigationBar by remember(currentRoute, isSearchBarActive) {
            derivedStateOf {
                if (currentRoute == Screen.Search.route && isSearchBarActive) {
                    true
                } else {
                    currentRoute?.let { route ->
                        routesWithHiddenNavigationBar.any { hiddenRoute ->
                            if (hiddenRoute.contains("{")) {
                                route.startsWith(hiddenRoute.substringBefore("{"))
                            } else {
                                route == hiddenRoute
                            }
                        }
                    } ?: false
                }
            }
        }

        val navBarStyle by playerViewModel.navBarStyle.collectAsStateWithLifecycle()
        val navBarCompactMode by playerViewModel.navBarCompactMode.collectAsStateWithLifecycle()
        val navBarCornerRadiusRaw by playerViewModel.navBarCornerRadius.collectAsStateWithLifecycle()
        val navBarCornerRadius = sanitizeNavBarCornerRadius(navBarCornerRadiusRaw)
        val useSmoothCorners by playerViewModel.useSmoothCorners.collectAsStateWithLifecycle()
        val isMiniPlayerDismissing by playerViewModel.isMiniPlayerDismissing.collectAsStateWithLifecycle()
        val hapticsEnabled by playerViewModel.hapticsEnabled.collectAsStateWithLifecycle()
        val rootView = LocalView.current
        val platformHapticFeedback = LocalHapticFeedback.current
        val appHapticsConfig = remember(hapticsEnabled) {
            AppHapticsConfig(enabled = hapticsEnabled)
        }
        val scopedHapticFeedback = remember(platformHapticFeedback, appHapticsConfig.enabled) {
            if (appHapticsConfig.enabled) platformHapticFeedback else NoOpHapticFeedback
        }

        val systemNavBarInset = sanitizeNavigationBarBottomInset(
            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        )

        LaunchedEffect(hapticsEnabled, rootView) {
            rootView.isHapticFeedbackEnabled = hapticsEnabled
            rootView.rootView?.isHapticFeedbackEnabled = hapticsEnabled
        }

        val horizontalPadding = if (navBarStyle == NavBarStyle.DEFAULT) {
            if (systemNavBarInset > 30.dp) 14.dp else systemNavBarInset
        } else {
            0.dp
        }
        val animatedBottomBarPadding by animateDpAsState(
            targetValue = if (navBarStyle == NavBarStyle.FULL_WIDTH) 0.dp else systemNavBarInset,
            animationSpec = tween(400),
            label = "BottomBarPadding"
        )
        val bottomBarPadding = animatedBottomBarPadding
        val navBarHeight = resolveNavBarSurfaceHeight(navBarStyle, systemNavBarInset, navBarCompactMode)
        val navBarOccupiedHeight by remember(systemNavBarInset, navBarCompactMode, useNavigationRail) {
            derivedStateOf {
                if (useNavigationRail) {
                    0.dp
                } else {
                    resolveNavBarOccupiedHeight(systemNavBarInset, navBarCompactMode)
                }
            }
        }
        val navBarVisibilityProgressState = animateFloatAsState(
            targetValue = if (shouldHideNavigationBar) 0f else 1f,
            animationSpec = tween(
                durationMillis = 220,
                easing = LinearOutSlowInEasing
            ),
            label = "NavBarVisibilityProgress"
        )
        val navBarVisibilityProgress by navBarVisibilityProgressState
        val visibleNavBarOccupiedHeight by remember(navBarOccupiedHeight, navBarVisibilityProgress) {
            derivedStateOf { navBarOccupiedHeight * navBarVisibilityProgress }
        }
        val miniPlayerBottomMargin by remember(systemNavBarInset, visibleNavBarOccupiedHeight) {
            derivedStateOf {
                if (visibleNavBarOccupiedHeight > systemNavBarInset) {
                    visibleNavBarOccupiedHeight
                } else {
                    systemNavBarInset
                }
            }
        }
        val shouldRenderNavigationBar by remember(shouldHideNavigationBar, navBarVisibilityProgress) {
            derivedStateOf {
                !shouldHideNavigationBar || navBarVisibilityProgress > 0.01f
            }
        }
        val isNavBarEffectivelyHidden by remember(shouldHideNavigationBar, navBarVisibilityProgress) {
            derivedStateOf {
                shouldHideNavigationBar && navBarVisibilityProgress <= 0.01f
            }
        }

        val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
        val scope = rememberCoroutineScope()

        LaunchedEffect(userPreferencesRepository) {
            userPreferencesRepository.clearDeprecatedPlayerSheetPreference()
        }

        val songTools = remember(navController, playerViewModel) { SongTools(navController, playerViewModel) }
        CompositionLocalProvider(
            LocalAppHapticsConfig provides appHapticsConfig,
            LocalHapticFeedback provides scopedHapticFeedback,
            LocalSongTools provides songTools,
        ) {
            SongToolDialogs(songTools, playerViewModel) {
                navController.navigateSafely(Screen.SettingsCategory.createRoute(SettingsCategory.AI.id))
            }
            AppSidebarDrawer(
                drawerState = drawerState,
                selectedRoute = currentRoute ?: Screen.Home.route,
                onDestinationSelected = { destination ->
                    scope.launch { drawerState.close() }
                    when (destination) {
                        DrawerDestination.Home -> navController.navigateSafely(Screen.Home.route) {
                            popUpTo(Screen.Home.route) { inclusive = true }
                        }
                        DrawerDestination.Equalizer -> navController.navigateSafely(Screen.Equalizer.route)
                        DrawerDestination.Settings -> navController.navigateSafely(Screen.Settings.route)
                    }
                }
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (useNavigationRail) {
                    AnimatedVisibility(
                        visible = !shouldHideNavigationBar,
                        enter = expandHorizontally() + fadeIn(),
                        exit = shrinkHorizontally() + fadeOut()
                    ) {
                        val onRootTabDoubleTap = remember(playerViewModel) {
                            { route: String -> playerViewModel.onRootTabDoubleTapped(route) }
                        }
                        PlayerNavigationRail(
                            navController = navController,
                            navItems = commonNavItems,
                            currentRoute = currentRoute,
                            onRootTabDoubleTap = onRootTabDoubleTap
                        )
                    }
                }

                Scaffold(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                bottomBar = {
                    if (!useNavigationRail && shouldRenderNavigationBar) {
                        val currentSongId by remember {
                            playerViewModel.stablePlayerState
                                .map { it.currentSong?.id }
                                .distinctUntilChanged()
                        }.collectAsStateWithLifecycle(initialValue = null)
                        val showPlayerContentArea = currentSongId != null
                        val navBarElevation = 3.dp

                        val animatedNavBarCornerRadius = animateDpAsState(
                            targetValue = navBarCornerRadius.dp,
                            animationSpec = tween(400),
                            label = "NavBarCornerRadius"
                        )

                        val animatedDefaultTopCornerRadius = animateDpAsState(
                            targetValue = if (showPlayerContentArea && !isMiniPlayerDismissing) 10.dp else navBarCornerRadius.dp,
                            animationSpec = tween(400),
                            label = "NavBarDefaultTopCornerRadius"
                        )

                        var componentHeightPx by remember { mutableStateOf(0) }
                        val density = LocalDensity.current
                        val shadowOverflowPx = remember(navBarElevation, density) {
                            with(density) { (navBarElevation * 8).toPx() }
                        }
                        val bottomBarPaddingPx = remember(bottomBarPadding, density) {
                            with(density) { bottomBarPadding.toPx() }
                        }
                        val navBarElevationPx = remember(navBarElevation, density) {
                            with(density) { navBarElevation.toPx() }
                        }
                        val navBarShapeCache = remember { NavBarShapeCache() }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(navBarOccupiedHeight)
                                .clipToBounds()
                        ) {
                            val onRootTabDoubleTap = remember(playerViewModel) {
                                { route: String -> playerViewModel.onRootTabDoubleTapped(route) }
                            }

                            Surface(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(bottom = bottomBarPadding)
                                    .onSizeChanged { componentHeightPx = it.height }
                                    .graphicsLayer {
                                        val expansionHide = if (showPlayerContentArea) {
                                            playerViewModel.playerContentExpansionFraction.value.coerceIn(0f, 1f)
                                        } else {
                                            0f
                                        }
                                        val routeHide = (1f - navBarVisibilityProgressState.value).coerceIn(0f, 1f)
                                        val hideFraction = maxOf(expansionHide, routeHide)
                                        translationY = (componentHeightPx + shadowOverflowPx + bottomBarPaddingPx) * hideFraction
                                        alpha = 1f
                                    }
                                    .height(navBarHeight)
                                    .padding(horizontal = horizontalPadding)
                                    .graphicsLayer {
                                        val fraction = playerViewModel.playerContentExpansionFraction.value
                                        val topDp = when {
                                            navBarStyle == NavBarStyle.DEFAULT -> animatedDefaultTopCornerRadius.value
                                            navBarStyle == NavBarStyle.FULL_WIDTH -> lerp(navBarCornerRadius.dp, 26.dp, fraction)
                                            showPlayerContentArea -> if (fraction < 0.2f) {
                                                lerp(navBarCornerRadius.dp, 26.dp, (fraction / 0.2f).coerceIn(0f, 1f))
                                            } else {
                                                26.dp
                                            }
                                            else -> navBarCornerRadius.dp
                                        }
                                        val bottomDp = when (navBarStyle) {
                                            NavBarStyle.FULL_WIDTH -> 0.dp
                                            else -> animatedNavBarCornerRadius.value
                                        }
                                        shape = navBarShapeCache.get(this, topDp.toPx(), bottomDp.toPx(), useSmoothCorners)
                                        clip = true
                                        shadowElevation = navBarElevationPx
                                    },
                                color = NavigationBarDefaults.containerColor
                            ) {
                                PlayerInternalNavigationBar(
                                    navController = navController,
                                    navItems = commonNavItems,
                                    currentRoute = currentRoute,
                                    navBarStyle = navBarStyle,
                                    compactMode = navBarCompactMode,
                                    bottomBarPadding = bottomBarPadding,
                                    onRootTabDoubleTap = onRootTabDoubleTap,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
                ) { innerPadding ->
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val density = LocalDensity.current
                        val containerHeight = this.maxHeight
                        val screenHeightPx = remember(containerHeight, density) {
                            with(density) { containerHeight.toPx() }
                        }

                        val showPlayerContentInitially by remember {
                            playerViewModel.stablePlayerState
                                .map { it.currentSong?.id != null }
                                .distinctUntilChanged()
                        }.collectAsStateWithLifecycle(initialValue = false)
                        val routesWithHiddenMiniPlayer = remember {
                            setOf(
                                Screen.NavBarCrRad.route,
                                // The whole rhythm game flow hides the mini player (2026-11-22):
                                // song picker and chart setup included, so "Start" is the only
                                // playback entry while browsing charts.
                                Screen.RhythmSongPicker.route,
                                Screen.RhythmSetup.route,
                                Screen.RhythmGame.route,
                                Screen.RhythmQuick.route,
                                Screen.RhythmRecord.route,
                                Screen.KaraokePicker.route,
                                Screen.KaraokeStage.route,
                                Screen.TalkingPiano.route,
                                Screen.ChordProgression.route,
                                Screen.Medley.route,
                                Screen.MelodyScore.route,
                                Screen.OriginalAudioScore.route,
                                Screen.MusicQuiz.route,
                                // 入梦 is its own mixer: starting it stops music, so a mini
                                // player there would be a dead control.
                                Screen.SleepSoundscape.route,
                                Screen.Metronome.route,
                            )
                        }
                        val shouldHideMiniPlayer by remember(currentRoute) {
                            derivedStateOf { currentRoute in routesWithHiddenMiniPlayer }
                        }
                        LaunchedEffect(currentRoute) {
                            if (currentRoute == Screen.Metronome.route) playerViewModel.collapsePlayerSheet()
                        }

                        val miniPlayerH = with(density) { MiniPlayerHeight.toPx() }
                        val totalSheetHeightWhenContentCollapsedPx = if (showPlayerContentInitially && !shouldHideMiniPlayer) miniPlayerH else 0f

                        val bottomMargin = miniPlayerBottomMargin

                        val spacerPx = with(density) { MiniPlayerBottomSpacer.toPx() }
                        val bottomMarginPx = with(density) { bottomMargin.toPx() }
                        val sheetCollapsedTargetY = calculatePlayerSheetCollapsedTargetY(
                            containerHeightPx = screenHeightPx,
                            collapsedContentHeightPx = totalSheetHeightWhenContentCollapsedPx,
                            bottomMarginPx = bottomMarginPx,
                            bottomSpacerPx = spacerPx
                        )

                        Box(
                            modifier = Modifier.fillMaxSize()
                        ) {
                            AppNavigation(
                                playerViewModel = playerViewModel,
                                mainViewModel = mainViewModel,
                                navController = navController,
                                paddingValues = innerPadding,
                                userPreferencesRepository = userPreferencesRepository,
                                onSearchBarActiveChange = { isSearchBarActive = it },
                                voiceAction = { VoiceAssistantButton(voiceAssistant) },
                                voiceModelAction = { VoiceModelDeleteButton(voiceAssistant) },
                                onOpenSidebar = { scope.launch { drawerState.open() } }
                            )
                        }

                        val isExpandedOrExpanding by remember {
                            derivedStateOf {
                                playerViewModel.playerContentExpansionFraction.value > 0.01f
                            }
                        }
                        androidx.compose.animation.AnimatedVisibility(
                            visible = isExpandedOrExpanding && !suppressPlayerSheet,
                            enter = fadeIn(animationSpec = tween(durationMillis = 350)),
                            exit = fadeOut(animationSpec = tween(durationMillis = 350)),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        MaterialTheme.colorScheme.surfaceContainerLowest.copy(
                                            alpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 0.35f else 0.6f
                                        )
                                    )
                                    .pointerInput(Unit) {
                                        detectTapGestures {
                                            playerViewModel.collapsePlayerSheet()
                                        }
                                    }
                            )
                        }

                        UnifiedPlayerSheetV2(
                            playerViewModel = playerViewModel,
                            sheetCollapsedTargetY = sheetCollapsedTargetY,
                            collapsedStateHorizontalPadding = horizontalPadding,
                            hideMiniPlayer = shouldHideMiniPlayer,
                            containerHeight = containerHeight,
                            navController = navController,
                            isNavBarHidden = isNavBarEffectivelyHidden,
                            suppressPlayerSheet = suppressPlayerSheet,
                        )

                        val dismissUndoBarSlice by remember {
                            playerViewModel.playerUiState
                                .map { state ->
                                    DismissUndoBarSlice(
                                        isVisible = state.showDismissUndoBar,
                                        durationMillis = state.undoBarVisibleDuration
                                    )
                                }
                                .distinctUntilChanged()
                        }.collectAsStateWithLifecycle(initialValue = DismissUndoBarSlice())
                        val onUndoDismissPlaylist = remember(playerViewModel) {
                            { playerViewModel.undoDismissPlaylist() }
                        }
                        val onCloseDismissUndoBar = remember(playerViewModel) {
                            { playerViewModel.hideDismissUndoBar() }
                        }

                        androidx.compose.animation.AnimatedVisibility(
                            visible = dismissUndoBarSlice.isVisible && !suppressPlayerSheet,
                            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                            exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = innerPadding.calculateBottomPadding() + MiniPlayerBottomSpacer)
                                .padding(horizontal = horizontalPadding)
                        ) {
                            DismissUndoBar(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(MiniPlayerHeight)
                                    .padding(horizontal = 14.dp),
                                onUndo = onUndoDismissPlaylist,
                                onClose = onCloseDismissUndoBar,
                                durationMillis = dismissUndoBarSlice.durationMillis
                            )
                        }

                        if (isTemporarySession && !suppressPlayerSheet) {
                            // Sits above the mini player so it covers neither the navigation bar
                            // (where Settings lives) nor the now-playing controls.
                            TemporarySessionBanner(
                                onExit = {
                                    exitTemporarySessionAndRestart(this@MainActivity)
                                },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(
                                        bottom = innerPadding.calculateBottomPadding() +
                                            MiniPlayerHeight +
                                            MiniPlayerBottomSpacer +
                                            8.dp
                                    )
                            )
                        }

                        // Non-modal voice listening card: no scrim, so manual playback taps pass through
                        // and invalidate the turn. Position is locked per turn to avoid mid-turn jumps.
                        val voiceTurnId by remember {
                            voiceAssistant.overlay.map { it.turnId }.distinctUntilChanged()
                        }.collectAsStateWithLifecycle(initialValue = 0L)
                        val voiceAnchorTop = remember(voiceTurnId) {
                            voiceTurnId != 0L && playerViewModel.playerContentExpansionFraction.value > 0.5f
                        }
                        val voiceBottomPadding = if (showPlayerContentInitially && !shouldHideMiniPlayer) {
                            innerPadding.calculateBottomPadding() +
                                MiniPlayerHeight + MiniPlayerBottomSpacer + 8.dp
                        } else {
                            innerPadding.calculateBottomPadding() + MiniPlayerBottomSpacer + 8.dp
                        }
                        VoiceListeningOverlay(
                            assistant = voiceAssistant,
                            anchorTop = voiceAnchorTop,
                            modifier = Modifier
                                .align(if (voiceAnchorTop) Alignment.TopCenter else Alignment.BottomCenter)
                                .then(
                                    if (voiceAnchorTop) {
                                        Modifier.statusBarsPadding()
                                            .padding(top = 72.dp, start = 14.dp, end = 14.dp)
                                    } else {
                                        Modifier.padding(bottom = voiceBottomPadding, start = 14.dp, end = 14.dp)
                                    },
                                ),
                        )
                    }
                }
            }
            }
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun LoadingOverlay(syncProgress: SyncProgress) {
        val animatedProgress by androidx.compose.animation.core.animateFloatAsState(
            targetValue = syncProgress.progress,
            animationSpec = androidx.compose.animation.core.spring(
                dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                stiffness = androidx.compose.animation.core.Spring.StiffnessLow
            ),
            label = "SyncProgressAnimation"
        )
        
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.9f))
                .clickable(enabled = false, onClick = {}),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 32.dp)
            ) {
                CircularWavyProgressIndicator()
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.sync_preparing_library),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                
                if (syncProgress.hasProgress) {
                    Spacer(modifier = Modifier.height(16.dp))
                    androidx.compose.material3.LinearWavyProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(
                            R.string.sync_scanned_count,
                            syncProgress.currentCount,
                            syncProgress.totalCount
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }


    @androidx.annotation.OptIn(UnstableApi::class)
    override fun onStart() {
        super.onStart()
        LogUtils.d(this, "onStart")
        playerViewModel.onMainActivityStart()

        if (intent.getBooleanExtra("is_benchmark", false)) {
        }

        val sessionToken = SessionToken(this, ComponentName(this, MusicService::class.java))
        mediaControllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        mediaControllerFuture?.addListener({
        }, MoreExecutors.directExecutor())
    }

    override fun onStop() {
        super.onStop()
        LogUtils.d(this, "onStop")
        mediaControllerFuture?.let {
            MediaController.releaseFuture(it)
        }
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        if (::voiceAssistant.isInitialized) voiceAssistant.setForeground(isTopResumedActivity)
    }

    override fun onPause() {
        if (::voiceAssistant.isInitialized) voiceAssistant.setForeground(false)
        super.onPause()
    }

    override fun onDestroy() {
        if (::voiceAssistant.isInitialized) {
            voiceAssistant.release()
            unregisterReceiver(voiceScreenReceiver)
        }
        super.onDestroy()
    }


}

/**
 * Returns a cached Shape instance for a quantized (top, bottom) radius pair.
 * Because the instance identity is stable while the radii don't move past a
 * sub-pixel threshold, the graphics layer reuses its cached Outline between
 * frames and only re-clips when the radius actually changes.
 */
private class NavBarShapeCache {
    private var lastTopPx: Float = Float.NaN
    private var lastBottomPx: Float = Float.NaN
    private var lastSmooth: Boolean = true
    private var cached: androidx.compose.ui.graphics.Shape = RectangleShape

    fun get(
        density: androidx.compose.ui.unit.Density,
        topPx: Float,
        bottomPx: Float,
        smooth: Boolean
    ): androidx.compose.ui.graphics.Shape {
        if (smooth == lastSmooth &&
            !lastTopPx.isNaN() &&
            kotlin.math.abs(topPx - lastTopPx) < 0.5f &&
            kotlin.math.abs(bottomPx - lastBottomPx) < 0.5f
        ) {
            return cached
        }
        lastTopPx = topPx
        lastBottomPx = bottomPx
        lastSmooth = smooth
        cached = with(density) {
            DynamicSmoothCornerShape(
                useSmoothCorners = smooth,
                topRadius = topPx.toDp(),
                bottomRadius = bottomPx.toDp()
            )
        }
        return cached
    }
}

/**
 * Fixed-radius corner shape. Swaps AbsoluteSmoothCornerShape for a plain
 * RoundedCornerShape when smooth corners are disabled in settings. The radius
 * values are identical in both branches, so the animated radius behavior is
 * unchanged regardless of which delegate is active. The resulting Outline is
 * cached per (size, layoutDirection) so repeated draws are cheap.
 */
private class DynamicSmoothCornerShape(
    private val useSmoothCorners: Boolean,
    private val topRadius: androidx.compose.ui.unit.Dp,
    private val bottomRadius: androidx.compose.ui.unit.Dp
) : androidx.compose.ui.graphics.Shape {

    private var cachedSize: androidx.compose.ui.geometry.Size =
        androidx.compose.ui.geometry.Size.Unspecified
    private var cachedLayoutDirection: androidx.compose.ui.unit.LayoutDirection? = null
    private var cachedOutline: androidx.compose.ui.graphics.Outline? = null

    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): androidx.compose.ui.graphics.Outline {
        cachedOutline?.let {
            if (cachedSize == size && cachedLayoutDirection == layoutDirection) return it
        }

        val delegate: androidx.compose.ui.graphics.Shape = if (useSmoothCorners) {
            AbsoluteSmoothCornerShape(
                cornerRadiusTL = topRadius,
                smoothnessAsPercentTL = 60,
                cornerRadiusTR = topRadius,
                smoothnessAsPercentTR = 60,
                cornerRadiusBL = bottomRadius,
                smoothnessAsPercentBL = 60,
                cornerRadiusBR = bottomRadius,
                smoothnessAsPercentBR = 60
            )
        } else {
            RoundedCornerShape(
                topStart = topRadius,
                topEnd = topRadius,
                bottomEnd = bottomRadius,
                bottomStart = bottomRadius
            )
        }

        return delegate.createOutline(size, layoutDirection, density).also {
            cachedSize = size
            cachedLayoutDirection = layoutDirection
            cachedOutline = it
        }
    }
}
