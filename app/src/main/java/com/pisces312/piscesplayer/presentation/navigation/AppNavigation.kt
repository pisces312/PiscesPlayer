package com.pisces312.piscesplayer.presentation.navigation

import DelimiterConfigScreen
import com.pisces312.piscesplayer.presentation.screens.WordDelimiterConfigScreen
import android.annotation.SuppressLint
import androidx.annotation.OptIn
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.pisces312.piscesplayer.R
import androidx.compose.ui.unit.IntOffset
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.dialog
import androidx.navigation.navArgument
import com.pisces312.piscesplayer.data.preferences.LaunchTab
import com.pisces312.piscesplayer.data.preferences.UserPreferencesRepository
import com.pisces312.piscesplayer.presentation.screens.AlbumDetailScreen
import com.pisces312.piscesplayer.presentation.screens.AudioBookmarkFolderScreen
import com.pisces312.piscesplayer.presentation.screens.AudioBookmarksScreen
import com.pisces312.piscesplayer.presentation.screens.CloudDownloadsScreen
import com.pisces312.piscesplayer.presentation.screens.UpdatesScreen
import com.pisces312.piscesplayer.presentation.model.SettingsCategory
import com.pisces312.piscesplayer.presentation.screens.AccountsScreen
import com.pisces312.piscesplayer.presentation.screens.AiMixesScreen
import com.pisces312.piscesplayer.presentation.screens.ArtistDetailScreen
import com.pisces312.piscesplayer.presentation.screens.ArtistSettingsScreen
import com.pisces312.piscesplayer.presentation.screens.DailyMixScreen
import com.pisces312.piscesplayer.presentation.screens.EditTransitionScreen
import com.pisces312.piscesplayer.presentation.screens.EasterEggScreen
import com.pisces312.piscesplayer.presentation.screens.ExperimentalSettingsScreen
import com.pisces312.piscesplayer.presentation.screens.GenreDetailScreen
import com.pisces312.piscesplayer.presentation.screens.HomeScreen
import com.pisces312.piscesplayer.presentation.screens.LibraryScreen
import com.pisces312.piscesplayer.presentation.screens.MashupScreen
import com.pisces312.piscesplayer.presentation.screens.NavBarCornerRadiusScreen
import com.pisces312.piscesplayer.presentation.screens.PaletteStyleSettingsScreen
import com.pisces312.piscesplayer.presentation.screens.PlaylistDetailScreen
import com.pisces312.piscesplayer.presentation.screens.RecentlyPlayedScreen

import com.pisces312.piscesplayer.presentation.screens.AboutScreen
import com.pisces312.piscesplayer.presentation.screens.SearchScreen
import com.pisces312.piscesplayer.presentation.screens.AiRequestLogScreen
import com.pisces312.piscesplayer.presentation.screens.StatsHotSongsScreen
import com.pisces312.piscesplayer.presentation.screens.StatsTopAlbumsScreen
import com.pisces312.piscesplayer.presentation.screens.StatsTopArtistsScreen
import com.pisces312.piscesplayer.presentation.screens.YearDetailScreen
import com.pisces312.piscesplayer.presentation.screens.DuplicateSongsScreen
import com.pisces312.piscesplayer.presentation.screens.SettingsScreen
import com.pisces312.piscesplayer.presentation.screens.SettingsCategoryScreen
import com.pisces312.piscesplayer.presentation.screens.import.ThirdPartyImportScreen
import com.pisces312.piscesplayer.presentation.screens.EqualizerScreen
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import com.pisces312.piscesplayer.presentation.viewmodel.MainViewModel
import com.pisces312.piscesplayer.data.home.HomeCardType
import com.pisces312.piscesplayer.presentation.viewmodel.StatsViewModel
import com.pisces312.piscesplayer.presentation.viewmodel.PlaylistViewModel
import kotlinx.coroutines.flow.first
import com.pisces312.piscesplayer.presentation.components.ScreenWrapper
import com.pisces312.piscesplayer.presentation.musicquiz.MusicQuizScreen
import com.pisces312.piscesplayer.presentation.screens.SleepSoundscapeScreen
import com.pisces312.piscesplayer.presentation.metronome.MetronomeScreen
import com.pisces312.piscesplayer.presentation.rhythm.MusicGameHubScreen
import com.pisces312.piscesplayer.presentation.talkingpiano.TalkingPianoScreen
import com.pisces312.piscesplayer.presentation.karaoke.KaraokePickerScreen
import com.pisces312.piscesplayer.presentation.chords.ChordProgressionScreen
import com.pisces312.piscesplayer.presentation.chords.MedleyScreen
import com.pisces312.piscesplayer.presentation.score.MelodyScoreScreen
import com.pisces312.piscesplayer.presentation.score.ScoreRequest
import com.pisces312.piscesplayer.presentation.score.ScoreChoiceDialog
import com.pisces312.piscesplayer.presentation.karaoke.KaraokeStageScreen
import com.pisces312.piscesplayer.presentation.musiclearning.MusicLearningScreen
import com.pisces312.piscesplayer.presentation.midilibrary.MidiLibraryScreen
import com.pisces312.piscesplayer.presentation.screens.ClassicalBrowseScreen
import com.pisces312.piscesplayer.presentation.screens.ClassicalComposerDetailScreen
import com.pisces312.piscesplayer.presentation.screens.ClassicalWorkDetailScreen
import com.pisces312.piscesplayer.presentation.rhythm.RhythmGameScreen
import com.pisces312.piscesplayer.presentation.rhythm.GameBenchmarkScreen
import com.pisces312.piscesplayer.presentation.rhythm.RhythmQuickGameScreen
import com.pisces312.piscesplayer.presentation.rhythm.RhythmRecordScreen
import com.pisces312.piscesplayer.presentation.rhythm.RhythmSetupScreen
import com.pisces312.piscesplayer.presentation.rhythm.RhythmSongPickerScreen

@OptIn(UnstableApi::class)
@SuppressLint("UnrememberedGetBackStackEntry")
@Composable
fun AppNavigation(
    playerViewModel: PlayerViewModel,
    mainViewModel: MainViewModel,
    navController: NavHostController,
    paddingValues: PaddingValues,
    userPreferencesRepository: UserPreferencesRepository,
    onSearchBarActiveChange: (Boolean) -> Unit,
    voiceAction: @Composable () -> Unit = {},
    voiceModelAction: @Composable () -> Unit = {},
    onOpenSidebar: () -> Unit
) {
    var startDestination by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        startDestination = userPreferencesRepository.launchTabFlow
            .first()
            .toRoute()
    }

    startDestination?.let { initialRoute ->
        NavHost(
            navController = navController,
            startDestination = initialRoute
        ) {
            composable(
                Screen.Home.route,
                enterTransition = {
                    mainRootEnterTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = enterTransition()
                    )
                },
                exitTransition = {
                    mainRootExitTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = exitTransition()
                    )
                },
                popEnterTransition = {
                    mainRootEnterTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = popEnterTransition()
                    )
                },
                popExitTransition = {
                    mainRootExitTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = popExitTransition()
                    )
                },
            ) { homeEntry ->
                val request by mainViewModel.pendingHomeCardShortcut.collectAsStateWithLifecycle()
                val currentEntry by navController.currentBackStackEntryAsState()
                val entryState by homeEntry.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
                val streamingRequestId = request?.takeIf {
                    it.type == HomeCardType.STREAMING && currentEntry == homeEntry &&
                        entryState.isAtLeast(Lifecycle.State.STARTED)
                }?.requestId
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    HomeScreen(
                        navController = navController, 
                        paddingValuesParent = paddingValues, 
                        playerViewModel = playerViewModel,
                        streamingShortcutRequestId = streamingRequestId,
                        onStreamingShortcutOpened = mainViewModel::confirmHomeCardShortcut,
                        voiceAction = voiceAction,
                        onOpenSidebar = onOpenSidebar
                    )
                }
            }
            composable(
                Screen.Search.route,
                enterTransition = {
                    mainRootEnterTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = enterTransition()
                    )
                },
                exitTransition = {
                    mainRootExitTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = exitTransition()
                    )
                },
                popEnterTransition = {
                    mainRootEnterTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = popEnterTransition()
                    )
                },
                popExitTransition = {
                    mainRootExitTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = popExitTransition()
                    )
                },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    SearchScreen(
                        paddingValues = paddingValues,
                        playerViewModel = playerViewModel,
                        navController = navController,
                        onSearchBarActiveChange = onSearchBarActiveChange
                    )
                }
            }
            composable(
                Screen.Library.route,
                enterTransition = {
                    mainRootEnterTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = enterTransition()
                    )
                },
                exitTransition = {
                    mainRootExitTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = exitTransition()
                    )
                },
                popEnterTransition = {
                    mainRootEnterTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = popEnterTransition()
                    )
                },
                popExitTransition = {
                    mainRootExitTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = popExitTransition()
                    )
                },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    LibraryScreen(navController = navController, playerViewModel = playerViewModel)
                }
            }
            composable(
                Screen.Settings.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    SettingsScreen(
                        navController = navController,
                        playerViewModel = playerViewModel,
                        onNavigationIconClick = {
                            navController.popBackStack()
                        }
                    )
                }
            }
            composable(
                route = Screen.Accounts.route,
                arguments = listOf(navArgument("highlightKey") { type = NavType.StringType; nullable = true; defaultValue = null }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    AccountsScreen(
                        onBackClick = { navController.popBackStack() },
                        onOpenNavidromeDashboard = {
                            navController.navigateSafely(Screen.NavidromeDashboard.route)
                        },
                        onOpenJellyfinDashboard = {
                            navController.navigateSafely(Screen.JellyfinDashboard.route)
                        }
                    )
                }
            }
            composable(
                route = Screen.SettingsCategory.route,
                arguments = listOf(
                    navArgument("categoryId") { type = NavType.StringType },
                    navArgument("highlightKey") { type = NavType.StringType; nullable = true; defaultValue = null }
                ),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    val categoryId = backStackEntry.arguments?.getString("categoryId")
                    val highlightKey = backStackEntry.arguments?.getString("highlightKey")
                    if (categoryId != null) {
                        SettingsCategoryScreen(
                            categoryId = categoryId,
                            highlightKey = highlightKey,
                            navController = navController,
                            playerViewModel = playerViewModel,
                            voiceModelAction = voiceModelAction,
                            onBackClick = { navController.popBackStack() }
                        )
                    }
                }
            }
            composable(
                route = Screen.ThirdPartyImport.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    ThirdPartyImportScreen(navController = navController)
                }
            }
            composable(
                route = Screen.PaletteStyle.route,
                arguments = listOf(navArgument("highlightKey") { type = NavType.StringType; nullable = true; defaultValue = null }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    PaletteStyleSettingsScreen(
                        playerViewModel = playerViewModel,
                        onBackClick = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = Screen.Experimental.route,
                arguments = listOf(navArgument("highlightKey") { type = NavType.StringType; nullable = true; defaultValue = null }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    ExperimentalSettingsScreen(
                        navController = navController,
                        playerViewModel = playerViewModel,
                        onNavigationIconClick = { navController.popBackStack() }
                    )
                }
            }
            composable(
                Screen.DailyMixScreen.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    DailyMixScreen(
                        playerViewModel = playerViewModel,
                        navController = navController
                    )
                }
            }
            composable(
                Screen.RecentlyPlayed.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    RecentlyPlayedScreen(
                        playerViewModel = playerViewModel,
                        navController = navController
                    )
                }
            }
            composable(
                route = Screen.AiMixes.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    AiMixesScreen(
                        onBack = { navController.popBackStack() },
                        paddingValues = paddingValues,
                        playerViewModel = playerViewModel
                    )
                }
            }
            // The "show all" stats screens reuse the search tab's StatsViewModel so the
            // selected time range carries over instead of falling back to the default.
            composable(
                route = Screen.StatsHotSongs.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                val statsViewModel: StatsViewModel = showAllStatsViewModel(navController, backStackEntry)
                val hotSongsQueueName = stringResource(R.string.presentation_batch_g_stats_hot_songs)
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    StatsHotSongsScreen(
                        onBack = { navController.popBackStack() },
                        onSongClick = { songId, queueSongIds ->
                            playerViewModel.playSongByIds(
                                startSongId = songId,
                                queueSongIds = queueSongIds,
                                queueName = hotSongsQueueName
                            )
                        },
                        paddingValues = paddingValues,
                        statsViewModel = statsViewModel
                    )
                }
            }
            composable(
                route = Screen.StatsTopArtists.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                val statsViewModel: StatsViewModel = showAllStatsViewModel(navController, backStackEntry)
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    StatsTopArtistsScreen(
                        onBack = { navController.popBackStack() },
                        onArtistClick = { artist ->
                            statsViewModel.resolveArtistId(artist) { artistId ->
                                navController.navigateSafely(Screen.ArtistDetail.createRoute(artistId))
                            }
                        },
                        paddingValues = paddingValues,
                        statsViewModel = statsViewModel
                    )
                }
            }
            composable(
                route = Screen.StatsTopAlbums.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                val statsViewModel: StatsViewModel = showAllStatsViewModel(navController, backStackEntry)
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    StatsTopAlbumsScreen(
                        onBack = { navController.popBackStack() },
                        onAlbumClick = { album ->
                            statsViewModel.resolveAlbumId(album) { albumId ->
                                navController.navigateSafely(Screen.AlbumDetail.createRoute(albumId))
                            }
                        },
                        paddingValues = paddingValues,
                        statsViewModel = statsViewModel
                    )
                }
            }
            composable(
                route = Screen.AiRequestLog.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    AiRequestLogScreen(navController = navController)
                }
            }
            composable(
                route = Screen.Duplicates.route,
                arguments = listOf(navArgument("highlightKey") { type = NavType.StringType; nullable = true; defaultValue = null }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    DuplicateSongsScreen(
                        navController = navController,
                        playerViewModel = playerViewModel
                    )
                }
            }
            composable(
                route = Screen.PlaylistDetail.route,
                arguments = listOf(navArgument(Screen.PlaylistDetail.ARG_PLAYLIST_ID) { type = NavType.StringType }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                val playlistId = backStackEntry.arguments?.getString(Screen.PlaylistDetail.ARG_PLAYLIST_ID)
                val playlistViewModel: PlaylistViewModel = hiltViewModel()
                if (playlistId != null) {
                    ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                        PlaylistDetailScreen(
                            playlistId = playlistId,
                            playerViewModel = playerViewModel,
                            playlistViewModel = playlistViewModel,
                            onBackClick = { navController.popBackStack() },
                            onDeletePlayListClick = { navController.popBackStack() },
                            navController = navController
                        )
                    }
                }
            }

            composable(
                Screen.DJSpace.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    MashupScreen()
                }
            }
            composable(
                route = Screen.GenreDetail.route,
                arguments = listOf(navArgument("genreId") { type = NavType.StringType }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                val genreId = backStackEntry.arguments?.getString("genreId")
                if (genreId != null) {
                    ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                        GenreDetailScreen(
                            navController = navController,
                            genreId = genreId,
                            playerViewModel = playerViewModel
                        )
                    }
                } else {
                    Text(stringResource(R.string.nav_error_genre_id_missing), modifier = Modifier)
                }
            }
            composable(
                route = Screen.AlbumDetail.route,
                arguments = listOf(navArgument("albumId") { type = NavType.StringType }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                val albumId = backStackEntry.arguments?.getString("albumId")
                if (albumId != null) {
                    ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                        AlbumDetailScreen(
                            albumId = albumId,
                            navController = navController,
                            playerViewModel = playerViewModel
                        )
                    }
                }
            }
            composable(
                route = Screen.ArtistDetail.route,
                arguments = listOf(navArgument("artistId") { type = NavType.StringType }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                val artistId = backStackEntry.arguments?.getString("artistId")
                if (artistId != null) {
                    ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                        ArtistDetailScreen(
                            artistId = artistId,
                            navController = navController,
                            playerViewModel = playerViewModel
                        )
                    }
                }
            }
            composable(
                route = Screen.YearDetail.route,
                arguments = listOf(navArgument("year") { type = NavType.IntType }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                val year = backStackEntry.arguments?.getInt("year")
                if (year != null) {
                    ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                        YearDetailScreen(
                            navController = navController,
                            playerViewModel = playerViewModel,
                            paddingValues = paddingValues
                        )
                    }
                }
            }
            composable(
                route = Screen.NavBarCrRad.route,
                arguments = listOf(navArgument("highlightKey") { type = NavType.StringType; nullable = true; defaultValue = null }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    NavBarCornerRadiusScreen(navController)
                }
            }
            composable(
                route = Screen.EditTransition.route,
                arguments = listOf(navArgument("playlistId") {
                    type = NavType.StringType
                    nullable = true
                }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    EditTransitionScreen(navController = navController)
                }
            }
            composable(
                Screen.About.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    AboutScreen(
                        navController = navController,
                        viewModel = playerViewModel,
                        onNavigationIconClick = { navController.popBackStack() }
                    )
                }
            }
            composable(
                Screen.EasterEgg.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    EasterEggScreen(
                        viewModel = playerViewModel,
                        onNavigationIconClick = { navController.popBackStack() },
                    )
                }
            }
            composable(
                route = Screen.ArtistSettings.route,
                arguments = listOf(navArgument("highlightKey") { type = NavType.StringType; nullable = true; defaultValue = null }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    ArtistSettingsScreen(navController = navController)
                }
            }
            composable(
                Screen.DelimiterConfig.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    DelimiterConfigScreen(navController = navController)
                }
            }
            composable(
                Screen.WordDelimiterConfig.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    WordDelimiterConfigScreen(navController = navController)
                }
            }
            composable(
                route = Screen.Equalizer.route,
                arguments = listOf(navArgument("highlightKey") { type = NavType.StringType; nullable = true; defaultValue = null }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    EqualizerScreen(
                        navController = navController,
                        playerViewModel = playerViewModel
                    )
                }
            }
            composable(
                route = Screen.DeviceCapabilities.route,
                arguments = listOf(navArgument("highlightKey") { type = NavType.StringType; nullable = true; defaultValue = null }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    com.pisces312.piscesplayer.presentation.screens.DeviceCapabilitiesScreen(
                        navController = navController,
                        playerViewModel = playerViewModel
                    )
                }
            }
            composable(
                Screen.NavidromeDashboard.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    com.pisces312.piscesplayer.presentation.navidrome.dashboard.NavidromeDashboardScreen(
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                Screen.JellyfinDashboard.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    com.pisces312.piscesplayer.presentation.jellyfin.dashboard.JellyfinDashboardScreen(
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                Screen.CloudDownloads.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    CloudDownloadsScreen(onBack = { navController.popBackStack() })
                }
            }
            composable(
                Screen.Updates.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    UpdatesScreen(
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            // Music games is a root tab now (4th bottom-nav destination), so it uses the
            // main-root tab transitions like Home/Search/Library.
            composable(
                Screen.MusicGameHub.route,
                enterTransition = {
                    mainRootEnterTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = enterTransition()
                    )
                },
                exitTransition = {
                    mainRootExitTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = exitTransition()
                    )
                },
                popEnterTransition = {
                    mainRootEnterTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = popEnterTransition()
                    )
                },
                popExitTransition = {
                    mainRootExitTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = popExitTransition()
                    )
                },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    MusicGameHubScreen(
                        paddingValues = paddingValues,
                        onOpenRhythm = {
                            navController.navigateSafely(Screen.RhythmSongPicker.route)
                        },
                        onOpenMusicQuiz = {
                            navController.navigateSafely(Screen.MusicQuiz.route)
                        },
                        onOpenKaraoke = {
                            navController.navigateSafely(Screen.KaraokePicker.route)
                        },
                        onOpenTalkingPiano = {
                            navController.navigateSafely(Screen.TalkingPiano.route)
                        },
                    )
                }
            }
            composable(Screen.TalkingPiano.route) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    TalkingPianoScreen(
                        playerViewModel = playerViewModel,
                        preferences = userPreferencesRepository,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            composable(Screen.KaraokePicker.route) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    KaraokePickerScreen(
                        playerViewModel = playerViewModel,
                        onBack = { navController.popBackStack() },
                        onSong = { navController.navigateSafely(Screen.KaraokeStage.createRoute(it.id)) },
                        onDraft = { navController.navigateSafely(Screen.KaraokeStage.draftRoute) },
                    )
                }
            }
            composable(
                route = Screen.KaraokeStage.route,
                arguments = listOf(
                    navArgument("songId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("startMs") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("fromPlayer") { type = NavType.BoolType; defaultValue = false },
                ),
            ) { entry ->
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    KaraokeStageScreen(
                        playerViewModel = playerViewModel,
                        songId = entry.arguments?.getString("songId"),
                        startMs = entry.arguments?.getLong("startMs") ?: 0L,
                        onBack = {
                            if (navController.popBackStack() && entry.arguments?.getBoolean("fromPlayer") == true) {
                                playerViewModel.expandPlayerSheet()
                            }
                        },
                    )
                }
            }
            composable(
                route = Screen.ChordProgression.route,
                arguments = listOf(navArgument("songId") { type = NavType.StringType }),
            ) { entry ->
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    ChordProgressionScreen(
                        songId = requireNotNull(entry.arguments?.getString("songId")),
                        playerViewModel = playerViewModel,
                        viewModel = hiltViewModel(),
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            composable(
                route = Screen.Medley.route,
                arguments = listOf(navArgument("songId") { type = NavType.StringType }),
            ) { entry ->
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    MedleyScreen(
                        songId = requireNotNull(entry.arguments?.getString("songId")),
                        playerViewModel = playerViewModel,
                        viewModel = hiltViewModel(),
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            dialog(
                route = Screen.ScoreChoice.route,
                arguments = listOf(navArgument("songId") { type = NavType.StringType }),
            ) { entry ->
                val songId = requireNotNull(entry.arguments?.getString("songId"))
                ScoreChoiceDialog(
                    songId = songId,
                    playerViewModel = playerViewModel,
                    recommendationViewModel = hiltViewModel(),
                    onDismiss = { navController.popBackStack(Screen.ScoreChoice.route, inclusive = true) },
                    onMelody = { navController.navigateSafely(Screen.MelodyScore.createRoute(songId, ScoreRequest.MELODY)) },
                    onOriginal = { piano -> navController.navigateSafely(Screen.OriginalAudioScore.createRoute(songId, piano)) },
                )
            }
            composable(
                route = Screen.MelodyScore.route,
                arguments = listOf(
                    navArgument("songId") { type = NavType.StringType },
                    navArgument("scoreRequest") {
                        type = NavType.StringType
                        defaultValue = ScoreRequest.MELODY.name
                    },
                ),
            ) { entry ->
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    MelodyScoreScreen(
                        songId = requireNotNull(entry.arguments?.getString("songId")),
                        playerViewModel = playerViewModel,
                        viewModel = hiltViewModel(),
                        onBack = { navController.popBackStack() },
                        onOpenChords = { id -> navController.navigateSafely(Screen.ChordProgression.createRoute(id)) },
                    )
                }
            }
            composable(
                route = Screen.OriginalAudioScore.route,
                arguments = listOf(
                    navArgument("songId") { type = NavType.StringType },
                    navArgument("pianoMode") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument("originalAudio") {
                        type = NavType.BoolType
                        defaultValue = true
                    },
                ),
            ) { entry ->
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    MelodyScoreScreen(
                        songId = requireNotNull(entry.arguments?.getString("songId")),
                        playerViewModel = playerViewModel,
                        viewModel = hiltViewModel(),
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            composable(Screen.GameBenchmark.route) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    GameBenchmarkScreen(onBack = { navController.popBackStack() })
                }
            }
            // Music learning is the 5th root tab (classical entry + future ear training /
            // metronome tools), using the same main-root tab transitions.
            composable(
                Screen.MusicLearning.route,
                enterTransition = {
                    mainRootEnterTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = enterTransition()
                    )
                },
                exitTransition = {
                    mainRootExitTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = exitTransition()
                    )
                },
                popEnterTransition = {
                    mainRootEnterTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = popEnterTransition()
                    )
                },
                popExitTransition = {
                    mainRootExitTransition(
                        fromRoute = initialState.destination.route,
                        toRoute = targetState.destination.route,
                        fallback = popExitTransition()
                    )
                },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    MusicLearningScreen(
                        paddingValues = paddingValues,
                        playerViewModel = playerViewModel,
                        onOpenScore = { song ->
                            navController.navigateSafely(Screen.ScoreChoice.createRoute(song.id))
                        },
                        onOpenClassical = {
                            navController.navigateSafely(Screen.ClassicalBrowse.route)
                        },
                        onOpenMidiLibrary = {
                            navController.navigateSafely(Screen.MidiLibrary.route)
                        },
                        onOpenMetronome = {
                            navController.navigateSafely(Screen.Metronome.route)
                        },
                        onComingSoon = { message ->
                            playerViewModel.sendToast(message)
                        },
                    )
                }
            }
            composable(
                Screen.ClassicalBrowse.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    ClassicalBrowseScreen(
                        playerViewModel = playerViewModel,
                        navController = navController,
                        paddingValues = paddingValues,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                Screen.MidiLibrary.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    MidiLibraryScreen(
                        playerViewModel = playerViewModel,
                        paddingValues = paddingValues,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(
                route = Screen.ClassicalComposer.route,
                arguments = listOf(navArgument("albumId") { type = NavType.LongType }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                val albumId = backStackEntry.arguments?.getLong("albumId")
                if (albumId != null) {
                    ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                        ClassicalComposerDetailScreen(
                            playerViewModel = playerViewModel,
                            albumId = albumId,
                            paddingValues = paddingValues,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
            composable(
                route = Screen.ClassicalWork.route,
                arguments = listOf(
                    navArgument("albumId") { type = NavType.LongType },
                    navArgument("workKey") { type = NavType.StringType },
                ),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                val albumId = backStackEntry.arguments?.getLong("albumId")
                val workKey = backStackEntry.arguments?.getString("workKey")
                if (albumId != null && workKey != null) {
                    ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                        ClassicalWorkDetailScreen(
                            playerViewModel = playerViewModel,
                            albumId = albumId,
                            workKey = workKey,
                            paddingValues = paddingValues,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
            composable(
                Screen.MusicQuiz.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                MusicQuizScreen(
                    playerViewModel = playerViewModel,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Screen.Metronome.route) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    MetronomeScreen(playerViewModel = playerViewModel, onBack = { navController.popBackStack() })
                }
            }
            composable(
                Screen.SleepSoundscape.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    SleepSoundscapeScreen(
                        playerViewModel = playerViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            composable(
                Screen.RhythmSongPicker.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    RhythmSongPickerScreen(
                        playerViewModel = playerViewModel,
                        onBack = { navController.popBackStack() },
                        onSongSelected = { songId ->
                            navController.navigateSafely(Screen.RhythmSetup.createRoute(songId))
                        },
                        onQuickStart = { song ->
                            navController.navigateSafely(
                                Screen.RhythmQuick.createRoute(
                                    song.id,
                                    Screen.RhythmQuick.DIFFICULTY_PREPARE,
                                ),
                            )
                        },
                    )
                }
            }
            composable(
                Screen.RhythmSetup.route,
                arguments = listOf(navArgument("songId") { type = NavType.StringType }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    RhythmSetupScreen(
                        songId = backStackEntry.arguments?.getString("songId").orEmpty(),
                        navController = navController,
                        playerViewModel = playerViewModel,
                        onNavigationIconClick = { navController.popBackStack() },
                    )
                }
            }
            composable(
                Screen.RhythmGame.route,
                arguments = listOf(
                    navArgument("songId") { type = NavType.StringType },
                    navArgument("chartId") { type = NavType.StringType },
                ),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                RhythmGameScreen(
                    songId = backStackEntry.arguments?.getString("songId").orEmpty(),
                    chartId = backStackEntry.arguments?.getString("chartId").orEmpty(),
                    playerViewModel = playerViewModel,
                    onExit = { navController.popBackStack() },
                )
            }
            composable(
                Screen.RhythmQuick.route,
                arguments = listOf(
                    navArgument("songId") { type = NavType.StringType },
                    navArgument("difficulty") { type = NavType.StringType },
                ),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                ScreenWrapper(navController = navController, playerViewModel = playerViewModel) {
                    RhythmQuickGameScreen(
                        songId = backStackEntry.arguments?.getString("songId").orEmpty(),
                        difficulty = backStackEntry.arguments?.getString("difficulty")
                            ?: Screen.RhythmQuick.DIFFICULTY_PICK,
                        navController = navController,
                        playerViewModel = playerViewModel,
                    )
                }
            }
            composable(
                Screen.RhythmRecord.route,
                arguments = listOf(navArgument("songId") { type = NavType.StringType }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                RhythmRecordScreen(
                    songId = backStackEntry.arguments?.getString("songId").orEmpty(),
                    playerViewModel = playerViewModel,
                    // Saved charts land in the library; return to the setup screen which
                    // refreshes on resume and shows the new entry.
                    onSaved = { navController.popBackStack() },
                    onExit = { navController.popBackStack() },
                )
            }
            composable(
                Screen.AudioBookmarks.route,
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) {
                AudioBookmarksScreen(
                    navController = navController,
                    playerViewModel = playerViewModel,
                    onOpenSidebar = onOpenSidebar
                )
            }
            composable(
                Screen.AudioBookmarkFolder.route,
                arguments = listOf(navArgument("songId") { type = NavType.StringType }),
                enterTransition = { enterTransition() },
                exitTransition = { exitTransition() },
                popEnterTransition = { popEnterTransition() },
                popExitTransition = { popExitTransition() },
            ) { backStackEntry ->
                AudioBookmarkFolderScreen(
                    songId = backStackEntry.arguments?.getString("songId").orEmpty(),
                    navController = navController,
                    playerViewModel = playerViewModel
                )
            }
        }
    }
}

private fun String.toRoute(): String = when (this) {
    LaunchTab.SEARCH -> Screen.Search.route
    LaunchTab.LIBRARY -> Screen.Library.route
    // Stats is no longer a root tab; a persisted "Stats" value lands on search
    // (the tab whose idle state now hosts the stats content).
    LaunchTab.STATS -> Screen.Search.route
    else -> Screen.Home.route
}

/**
 * ViewModel owner for the stats "show all" screens. The stats content now lives inline in
 * the search tab idle state, so the shared owner is the launching entry — the search tab,
 * whose StatsViewModel carries the selected range. Only when that lookup fails (defensive)
 * does the screen fall back to its own entry.
 */
@Composable
private fun showAllStatsViewModel(
    navController: NavHostController,
    backStackEntry: NavBackStackEntry
): StatsViewModel {
    val owner = remember(backStackEntry) {
        navController.previousBackStackEntry ?: backStackEntry
    }
    return hiltViewModel(owner)
}

private enum class MainRootDirection {
    FORWARD,
    BACKWARD
}

private const val BOTTOM_NAV_TRANSITION_DURATION = 380

private val BottomNavEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private val MAIN_ROOT_TRANSITION_SPEC =
    tween<IntOffset>(durationMillis = BOTTOM_NAV_TRANSITION_DURATION, easing = BottomNavEasing)

private val MAIN_ROOT_FADE_SPEC =
    tween<Float>(durationMillis = BOTTOM_NAV_TRANSITION_DURATION / 2, easing = BottomNavEasing)

private fun mainRootDirection(
    fromRoute: String?,
    toRoute: String?
): MainRootDirection? {
    val fromIndex = mainRootRouteIndex(fromRoute) ?: return null
    val toIndex = mainRootRouteIndex(toRoute) ?: return null
    if (fromIndex == toIndex) return null
    return if (toIndex > fromIndex) MainRootDirection.FORWARD else MainRootDirection.BACKWARD
}

private fun mainRootEnterTransition(
    fromRoute: String?,
    toRoute: String?,
    fallback: EnterTransition
): EnterTransition = when (mainRootDirection(fromRoute, toRoute)) {
    MainRootDirection.FORWARD -> {
        slideInHorizontally(
            animationSpec = MAIN_ROOT_TRANSITION_SPEC,
            initialOffsetX = { (it * 0.5f).toInt() }
        ) + fadeIn(animationSpec = MAIN_ROOT_FADE_SPEC)
    }
    MainRootDirection.BACKWARD -> {
        slideInHorizontally(
            animationSpec = MAIN_ROOT_TRANSITION_SPEC,
            initialOffsetX = { -(it * 0.5f).toInt() }
        ) + fadeIn(animationSpec = MAIN_ROOT_FADE_SPEC)
    }
    null -> fallback
}

private fun mainRootExitTransition(
    fromRoute: String?,
    toRoute: String?,
    fallback: ExitTransition
): ExitTransition = when (mainRootDirection(fromRoute, toRoute)) {
    MainRootDirection.FORWARD -> {
        slideOutHorizontally(
            animationSpec = MAIN_ROOT_TRANSITION_SPEC,
            targetOffsetX = { -(it * 0.5f).toInt() }
        ) + fadeOut(animationSpec = MAIN_ROOT_FADE_SPEC)
    }
    MainRootDirection.BACKWARD -> {
        slideOutHorizontally(
            animationSpec = MAIN_ROOT_TRANSITION_SPEC,
            targetOffsetX = { (it * 0.5f).toInt() }
        ) + fadeOut(animationSpec = MAIN_ROOT_FADE_SPEC)
    }
    null -> fallback
}
