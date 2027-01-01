package com.pisces312.piscesplayer.presentation.settings.search

import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.presentation.model.SettingsCategory
import com.pisces312.piscesplayer.presentation.navigation.Screen
import com.pisces312.piscesplayer.presentation.navigation.navigateSafely

object SettingsRegistry {

    val allSettings: List<SettingSpec> by lazy {
        listOf(
            // --- LIBRARY CATEGORY ---
            SettingSpec(
                id = "library_excluded_directories",
                itemKey = "item_library_excluded_directories",
                titleRes = R.string.setcat_excluded_directories_title,
                subtitleRes = R.string.setcat_excluded_directories_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("folder", "ignore", "exclude", "blacklist", "directories", "hidden")
            ),
            SettingSpec(
                id = "library_artists",
                itemKey = "item_library_artists",
                titleRes = R.string.setcat_artists_title,
                subtitleRes = R.string.setcat_artists_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.ArtistSettings.createRoute(),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("artist", "delimiters", "split", "multi artist", "parsing", "separator")
            ),
            SettingSpec(
                id = "library_min_duration",
                itemKey = "item_library_min_duration",
                titleRes = R.string.setcat_min_song_duration,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("duration", "short songs", "filter", "seconds", "length")
            ),
            SettingSpec(
                id = "library_min_tracks",
                itemKey = "item_library_min_tracks",
                titleRes = R.string.setcat_min_tracks_per_album,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("tracks", "album", "filter", "singles")
            ),
            SettingSpec(
                id = "library_album_art_cache",
                itemKey = "item_library_album_art_cache",
                titleRes = R.string.setcat_album_art_cache_limit,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("cache", "storage", "album art", "artwork", "size", "space")
            ),
            SettingSpec(
                id = "library_refresh",
                itemKey = "item_library_refresh",
                titleRes = R.string.presentation_batch_f_refresh_library_title,
                subtitleRes = R.string.presentation_batch_f_refresh_library_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.ACTION,
                keywordsStatic = listOf("scan", "rescan", "sync", "refresh", "rebuild", "database")
            ),
            SettingSpec(
                id = "library_lyrics_backfill",
                itemKey = "item_library_lyrics_backfill",
                titleRes = R.string.setcat_lyrics_backfill_title,
                subtitleRes = R.string.setcat_lyrics_backfill_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.ACTION,
                keywordsStatic = listOf("lyrics", "backfill", "index", "embedded", "lrc", "scan", "歌词", "索引", "回填")
            ),
            SettingSpec(
                id = "library_m3u_sync",
                itemKey = "item_library_m3u_sync",
                titleRes = R.string.setcat_m3u_sync_title,
                subtitleRes = R.string.setcat_m3u_sync_disabled_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("m3u", "m3u8", "playlist", "sync", "folder", "import", "export")
            ),
            SettingSpec(
                id = "library_m3u_sync_now",
                itemKey = "item_library_m3u_sync_now",
                titleRes = R.string.setcat_m3u_sync_now_title,
                subtitleRes = R.string.setcat_m3u_sync_now_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.ACTION,
                keywordsStatic = listOf("m3u", "playlist", "sync now", "reconcile")
            ),
            SettingSpec(
                id = "library_auto_scan_lrc",
                itemKey = "item_library_auto_scan_lrc",
                titleRes = R.string.setcat_auto_scan_lrc_title,
                subtitleRes = R.string.setcat_auto_scan_lrc_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("lrc", "lyrics", "file", "scan"),
                getValue = { it.autoScanLrcFiles },
                onToggle = { viewModel, checked -> viewModel.setAutoScanLrcFiles(checked) }
            ),
            SettingSpec(
                id = "library_folder_album_art",
                itemKey = "item_library_folder_album_art",
                titleRes = R.string.setcat_folder_album_art_title,
                subtitleRes = R.string.setcat_folder_album_art_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                // Navigates instead of toggling in place: enabling needs a READ_MEDIA_IMAGES
                // prompt, which only the settings screen can launch.
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf(
                    "cover", "cover.jpg", "folder.jpg", "album art", "artwork", "image", "folder",
                    "artist", "artist.jpg", "artist.png", "band.jpg", "band.png", "artist photo"
                )
            ),
            SettingSpec(
                id = "library_find_duplicates",
                itemKey = "item_library_find_duplicates",
                titleRes = R.string.setcat_find_duplicates_title,
                subtitleRes = R.string.setcat_find_duplicates_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.Duplicates.createRoute(),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("duplicate", "cleanup", "copies", "same song")
            ),
            SettingSpec(
                id = "library_external_lyrics",
                itemKey = "item_library_external_lyrics",
                titleRes = R.string.setcat_external_lyrics_title,
                subtitleRes = R.string.setcat_external_lyrics_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("lrclib", "online lyrics", "fetch", "internet", "download lyrics"),
                getValue = { it.externalLyricsEnabled },
                onToggle = { viewModel, checked -> viewModel.setExternalLyricsEnabled(checked) }
            ),
            SettingSpec(
                id = "library_external_artist_images",
                itemKey = "item_library_external_artist_images",
                titleRes = R.string.setcat_external_artist_images_title,
                subtitleRes = R.string.setcat_external_artist_images_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("deezer", "artist image", "artwork", "photos", "pictures"),
                getValue = { it.externalArtistImagesEnabled },
                onToggle = { viewModel, checked -> viewModel.setExternalArtistImagesEnabled(checked) }
            ),
            SettingSpec(
                id = "library_japanese_romanization",
                itemKey = "item_library_japanese_romanization",
                titleRes = R.string.setcat_japanese_romanization_title,
                subtitleRes = R.string.setcat_japanese_romanization_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf(
                    "japanese", "romaji", "romanization", "lyrics", "kuromoji", "dictionary"
                ),
                getValue = { it.japaneseRomanizationEnabled },
                onToggle = { viewModel, checked ->
                    viewModel.setJapaneseRomanizationEnabled(checked)
                }
            ),
            SettingSpec(
                id = "library_allow_delete_songs",
                itemKey = "item_library_allow_delete_songs",
                titleRes = R.string.setcat_allow_delete_songs_title,
                subtitleRes = R.string.setcat_allow_delete_songs_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("delete", "deletion", "protection", "remove", "file", "safety"),
                getValue = { it.songDeletionEnabled },
                onToggle = { viewModel, checked -> viewModel.setSongDeletionEnabled(checked) }
            ),
            SettingSpec(
                id = "library_lyrics_source_priority",
                itemKey = "item_library_lyrics_source_priority",
                titleRes = R.string.setcat_lyrics_source_priority_label,
                subtitleRes = R.string.setcat_lyrics_source_priority_desc,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("lyrics source", "embedded", "online", "priority", "lrc")
            ),
            SettingSpec(
                id = "library_reset_imported_lyrics",
                itemKey = "item_library_reset_imported_lyrics",
                titleRes = R.string.setcat_reset_imported_lyrics_title,
                subtitleRes = R.string.setcat_reset_imported_lyrics_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.SettingsCategory.createRoute("library"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("reset lyrics", "clear", "remove", "delete lyrics")
            ),

            // --- ACCOUNTS (grouped under Library) ---
            SettingSpec(
                id = "accounts_hub",
                itemKey = "item_accounts_hub",
                titleRes = R.string.settings_accounts_row_title,
                subtitleRes = R.string.settings_accounts_row_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.Accounts.createRoute(),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("accounts", "navidrome", "jellyfin", "subsonic", "streaming", "server", "login")
            ),
            SettingSpec(
                id = "cloud_downloads",
                itemKey = "item_cloud_downloads",
                titleRes = R.string.cloud_downloads_title,
                subtitleRes = R.string.cloud_downloads_settings_subtitle,
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.CloudDownloads.route,
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("downloads", "offline", "cloud", "storage", "navidrome", "jellyfin")
            ),
            SettingSpec(
                id = "accounts_listenbrainz",
                itemKey = "item_accounts_listenbrainz",
                titleRes = R.string.accounts_listenbrainz_title,
                subtitleStatic = "Scrobble your listens to ListenBrainz",
                category = SettingsCategory.LIBRARY,
                subscreenRoute = Screen.Accounts.createRoute(),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("scrobble", "scrobbling", "listens", "maloja", "last.fm", "history")
            ),

            // --- APPEARANCE CATEGORY ---
            SettingSpec(
                id = "appearance_app_language",
                itemKey = "item_appearance_app_language",
                titleRes = R.string.setcat_app_language_label,
                subtitleRes = R.string.setcat_app_language_desc,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("language", "locale", "translation", "english", "region")
            ),
            SettingSpec(
                id = "appearance_app_theme",
                itemKey = "item_appearance_app_theme",
                titleRes = R.string.setcat_app_theme_label,
                subtitleRes = R.string.setcat_app_theme_desc,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("dark mode", "light mode", "theme", "system", "night")
            ),
            SettingSpec(
                id = "appearance_launcher_icon",
                itemKey = "item_appearance_launcher_icon",
                titleRes = R.string.launcher_icon_title,
                subtitleRes = R.string.launcher_icon_description,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsRes = listOf(
                    R.string.launcher_icon_rainbow, R.string.launcher_icon_electric_blue, R.string.launcher_icon_deep_purple
                ),
                keywordsStatic = listOf("launcher", "app icon", "home screen icon")
            ),
            SettingSpec(
                id = "appearance_global_now_playing_theme",
                itemKey = "item_appearance_global_now_playing_theme",
                titleRes = R.string.setcat_global_now_playing_theme_title,
                subtitleRes = R.string.setcat_global_now_playing_theme_subtitle,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf(
                    "now playing", "album art", "dynamic colors", "app theme", "palette"
                ),
                getValue = { it.globalNowPlayingThemeEnabled },
                onToggle = { viewModel, checked ->
                    viewModel.setGlobalNowPlayingThemeEnabled(checked)
                }
            ),
            SettingSpec(
                id = "appearance_smooth_corners",
                itemKey = "item_appearance_smooth_corners",
                titleRes = R.string.setcat_smooth_corners_title,
                subtitleRes = R.string.setcat_smooth_corners_subtitle,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("corners", "shape", "rounded", "squircle", "performance")
            ),
            SettingSpec(
                id = "appearance_player_theme",
                itemKey = "item_appearance_player_theme",
                titleRes = R.string.setcat_player_theme_label,
                subtitleRes = R.string.setcat_player_theme_desc,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("player theme", "album art", "dynamic colors", "now playing")
            ),
            SettingSpec(
                id = "appearance_palette_style",
                itemKey = "item_appearance_palette_style",
                titleRes = R.string.setcat_album_art_palette_title,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.PaletteStyle.createRoute(),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("palette", "color", "monet", "material you", "accent", "album colors")
            ),
            SettingSpec(
                id = "appearance_carousel_style",
                itemKey = "item_appearance_carousel_style",
                titleRes = R.string.setcat_carousel_style_label,
                subtitleRes = R.string.setcat_carousel_style_desc,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("carousel", "peek", "album covers", "swipe")
            ),
            SettingSpec(
                id = "appearance_collage_pattern",
                itemKey = "item_appearance_collage_pattern",
                titleRes = R.string.setcat_collage_pattern_label,
                subtitleRes = R.string.setcat_collage_pattern_desc,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("collage", "home", "your mix", "pattern", "grid")
            ),
            SettingSpec(
                id = "appearance_collage_auto_rotate",
                itemKey = "item_appearance_collage_auto_rotate",
                titleRes = R.string.setcat_auto_rotate_patterns_title,
                subtitleRes = R.string.setcat_auto_rotate_patterns_subtitle,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("rotate", "collage", "cycle", "shuffle patterns"),
                getValue = { it.collageAutoRotate },
                onToggle = { viewModel, checked -> viewModel.setCollageAutoRotate(checked) }
            ),
            SettingSpec(
                id = "appearance_navbar_style",
                itemKey = "item_appearance_navbar_style",
                titleRes = R.string.setcat_navbar_style_label,
                subtitleRes = R.string.setcat_navbar_style_desc,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("navbar", "navigation bar", "full width", "bottom bar")
            ),
            SettingSpec(
                id = "appearance_navbar_compact",
                itemKey = "item_appearance_navbar_compact",
                titleRes = R.string.setcat_compact_mode_title,
                subtitleRes = R.string.setcat_compact_mode_subtitle,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("compact", "navbar", "icons", "height", "small"),
                getValue = { it.navBarCompactMode },
                onToggle = { viewModel, checked -> viewModel.setNavBarCompactMode(checked) }
            ),
            SettingSpec(
                id = "appearance_navbar_corner",
                itemKey = "item_appearance_navbar_corner",
                titleRes = R.string.setcat_navbar_corner_title,
                subtitleRes = R.string.setcat_navbar_corner_subtitle,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.NavBarCrRad.createRoute(),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("corner radius", "rounded", "navbar", "roundness")
            ),
            SettingSpec(
                id = "appearance_immersive_lyrics",
                itemKey = "item_appearance_immersive_lyrics",
                titleRes = R.string.setcat_immersive_lyrics_title,
                subtitleRes = R.string.setcat_immersive_lyrics_subtitle,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("immersive", "lyrics", "fullscreen", "auto hide", "controls"),
                getValue = { it.immersiveLyricsEnabled },
                onToggle = { viewModel, checked -> viewModel.setImmersiveLyricsEnabled(checked) }
            ),
            SettingSpec(
                id = "appearance_default_tab",
                itemKey = "item_appearance_default_tab",
                titleRes = R.string.setcat_default_tab_label,
                subtitleRes = R.string.setcat_default_tab_desc,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("launch", "start screen", "default tab", "startup")
            ),
            SettingSpec(
                id = "appearance_library_navigation",
                itemKey = "item_appearance_library_navigation",
                titleRes = R.string.setcat_library_navigation_label,
                subtitleRes = R.string.setcat_library_navigation_desc,
                category = SettingsCategory.APPEARANCE,
                subscreenRoute = Screen.SettingsCategory.createRoute("appearance"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("library tabs", "pill", "navigation mode", "tab row")
            ),

            // --- PLAYBACK CATEGORY ---
            SettingSpec(
                id = "playback_keep_playing",
                itemKey = "item_playback_keep_playing",
                titleRes = R.string.setcat_keep_playing_label,
                subtitleRes = R.string.setcat_keep_playing_desc,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("background", "close app", "swipe away", "recents", "keep playing"),
                getValue = { it.keepPlayingInBackground },
                onToggle = { viewModel, checked -> viewModel.setKeepPlayingInBackground(checked) }
            ),
            SettingSpec(
                id = "playback_keep_screen_awake",
                itemKey = "item_playback_keep_screen_awake",
                titleRes = R.string.setcat_keep_screen_awake_title,
                subtitleRes = R.string.setcat_keep_screen_awake_subtitle,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf(
                    "screen", "awake", "display", "driving", "sleep", "lock"
                ),
                getValue = { it.keepScreenAwakeWhilePlaying },
                onToggle = { viewModel, checked ->
                    viewModel.setKeepScreenAwakeWhilePlaying(checked)
                }
            ),
            SettingSpec(
                id = "playback_offline_voice",
                itemKey = "item_playback_offline_voice",
                titleRes = R.string.voice_assistant_title,
                subtitleRes = R.string.voice_assistant_summary,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("voice", "microphone", "wake", "driving", "语音", "唤醒", "小鱼"),
                getValue = { it.offlineVoiceAssistant },
                onToggle = { viewModel, checked -> viewModel.setOfflineVoiceAssistant(checked) },
            ),
            SettingSpec(
                id = "playback_voice_wake_phrase",
                itemKey = "item_playback_voice_wake_phrase",
                titleRes = R.string.voice_wake_phrase_title,
                subtitleRes = R.string.voice_wake_phrase_help,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("voice", "wake word", "keyword", "语音", "唤醒词", "小鱼"),
            ),
            SettingSpec(
                id = "playback_voice_cue_sound",
                itemKey = "item_playback_voice_cue_sound",
                titleRes = R.string.voice_cue_sound_title,
                subtitleRes = R.string.voice_cue_sound_summary,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("voice", "cue", "chime", "wake sound", "提示音", "唤醒提示音"),
                getValue = { it.offlineVoiceCueSound },
                onToggle = { viewModel, checked -> viewModel.setOfflineVoiceCueSound(checked) },
            ),
            SettingSpec(
                id = "playback_voice_commands",
                itemKey = "item_playback_voice_commands",
                titleRes = R.string.voice_commands_title,
                subtitleRes = R.string.voice_commands_summary,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf(
                    "voice commands", "playback commands", "指令", "支持的指令",
                    "下一首", "上一首", "暂停", "暂停播放", "停止", "停止播放",
                    "重放", "重播", "从头开始", "随机播放", "开始播放", "播放", "继续播放",
                ),
            ),
            SettingSpec(
                id = "ai_voice_wake_sensitivity",
                itemKey = "item_ai_voice_wake_threshold",
                titleRes = R.string.voice_wake_sens_title,
                subtitleRes = R.string.voice_wake_sens_summary,
                category = SettingsCategory.AI,
                subscreenRoute = Screen.SettingsCategory.createRoute(SettingsCategory.AI.id),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("voice", "wake sensitivity", "wakeword", "唤醒灵敏度", "唤醒词", "灵敏度"),
            ),
            SettingSpec(
                id = "ai_voice_command_sensitivity",
                itemKey = "item_ai_voice_command_threshold",
                titleRes = R.string.voice_cmd_sens_title,
                subtitleRes = R.string.voice_cmd_sens_summary,
                category = SettingsCategory.AI,
                subscreenRoute = Screen.SettingsCategory.createRoute(SettingsCategory.AI.id),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf(
                    "voice", "command sensitivity", "播放", "暂停", "指令灵敏度", "灵敏度", "语音助手",
                ),
            ),
            SettingSpec(
                id = "ai_voice_window",
                itemKey = "item_ai_voice_window_ms",
                titleRes = R.string.voice_window_title,
                subtitleRes = R.string.voice_window_summary,
                category = SettingsCategory.AI,
                subscreenRoute = Screen.SettingsCategory.createRoute(SettingsCategory.AI.id),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("voice", "timeout", "command window", "响应时长", "超时", "指令时长", "几秒"),
            ),
            SettingSpec(
                id = "playback_replaygain",
                itemKey = "item_playback_replaygain",
                titleRes = R.string.setcat_replaygain_enable_title,
                subtitleRes = R.string.setcat_replaygain_enable_subtitle,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("replaygain", "volume", "normalization", "gain", "loudness"),
                getValue = { it.replayGainEnabled },
                onToggle = { viewModel, checked -> viewModel.setReplayGainEnabled(checked) }
            ),
            SettingSpec(
                id = "playback_headset_resume",
                itemKey = "item_playback_headset_resume",
                titleRes = R.string.setcat_headphones_resume_title,
                subtitleRes = R.string.setcat_headphones_resume_subtitle,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("headphones", "bluetooth", "resume", "reconnect", "earbuds"),
                getValue = { it.resumeOnHeadsetReconnect },
                onToggle = { viewModel, checked -> viewModel.setResumeOnHeadsetReconnect(checked) }
            ),
            SettingSpec(
                id = "playback_car_lyrics",
                itemKey = "item_playback_car_lyrics",
                titleRes = R.string.setcat_car_lyrics_title,
                subtitleRes = R.string.setcat_car_lyrics_subtitle,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("car", "bluetooth", "avrcp", "lyrics", "title", "head unit", "scroll"),
                getValue = { it.carLyricTitle.enabled },
                onToggle = { viewModel, checked -> viewModel.setCarLyricTitleEnabled(checked) }
            ),
            SettingSpec(
                id = "playback_car_lyrics_lead",
                itemKey = "item_playback_car_lyrics_lead",
                titleRes = R.string.setcat_car_lyrics_lead_title,
                subtitleRes = R.string.setcat_car_lyrics_lead_subtitle,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf(
                    "car", "bluetooth", "lyrics", "lead", "delay", "advance", "ahead", "sync", "title"
                )
            ),
            SettingSpec(
                id = "playback_car_lyrics_split",
                itemKey = "item_playback_car_lyrics_split",
                titleRes = R.string.setcat_car_lyrics_split_title,
                subtitleRes = R.string.setcat_car_lyrics_split_subtitle,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf(
                    "car", "bluetooth", "lyrics", "title", "split", "cut", "segment", "long", "scroll"
                ),
                getValue = { it.carLyricTitle.splitLongLines },
                onToggle = { viewModel, checked -> viewModel.setCarLyricTitleSplitLongLines(checked) }
            ),
            SettingSpec(
                id = "playback_crossfade",
                itemKey = "item_playback_crossfade",
                titleRes = R.string.setcat_crossfade_label,
                subtitleRes = R.string.setcat_crossfade_desc,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("crossfade", "fade", "transition", "smooth", "blend"),
                getValue = { it.isCrossfadeEnabled },
                onToggle = { viewModel, checked -> viewModel.setCrossfadeEnabled(checked) }
            ),
            SettingSpec(
                id = "playback_smart_crossfade",
                itemKey = "item_playback_smart_crossfade",
                titleRes = R.string.setcat_smart_crossfade_title,
                subtitleRes = R.string.setcat_smart_crossfade_subtitle,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("smart", "crossfade", "bpm", "tempo", "beat", "dj", "blend"),
                getValue = { it.smartCrossfadeEnabled },
                onToggle = { viewModel, checked -> viewModel.setSmartCrossfadeEnabled(checked) }
            ),
            SettingSpec(
                id = "playback_speed",
                itemKey = "item_playback_speed",
                titleRes = R.string.setcat_playback_speed,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("speed", "tempo", "rate", "faster", "slower")
            ),
            SettingSpec(
                id = "playback_audio_output_mode",
                itemKey = "item_playback_audio_output_mode",
                titleRes = R.string.setcat_audio_output_mode_title,
                subtitleRes = R.string.setcat_audio_output_mode_description,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf(
                    "audio", "output", "direct", "hifi", "high fidelity",
                    "pcm", "float", "quality", "lossless"
                )
            ),
            SettingSpec(
                id = "playback_persistent_shuffle",
                itemKey = "item_playback_persistent_shuffle",
                titleRes = R.string.setcat_persistent_shuffle_title,
                subtitleRes = R.string.setcat_persistent_shuffle_subtitle,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("shuffle", "remember", "persist", "random"),
                getValue = { it.persistentShuffleEnabled },
                onToggle = { viewModel, checked -> viewModel.setPersistentShuffleEnabled(checked) }
            ),
            SettingSpec(
                id = "playback_show_queue_history",
                itemKey = "item_playback_show_queue_history",
                titleRes = R.string.setcat_show_queue_history_title,
                subtitleRes = R.string.setcat_show_queue_history_subtitle,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("queue", "history", "previous songs", "played"),
                getValue = { it.showQueueHistory },
                onToggle = { viewModel, checked -> viewModel.setShowQueueHistory(checked) }
            ),

            SettingSpec(
                id = "playback_stats_unlimited",
                itemKey = "item_playback_stats_ranking_limit",
                titleRes = R.string.setcat_stats_ranking_unlimited_title,
                subtitleRes = R.string.setcat_stats_ranking_unlimited_subtitle,
                category = SettingsCategory.PLAYBACK,
                subscreenRoute = Screen.SettingsCategory.createRoute("playback"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("stats", "ranking", "top songs", "hot songs", "limit", "listening", "100", "unlimited"),
                getValue = { it.statsRankingLimit == 0 },
                onToggle = { viewModel, checked -> viewModel.setStatsRankingUnlimited(checked) }
            ),

            // --- BEHAVIOR CATEGORY ---
            SettingSpec(
                id = "behavior_folder_back_gesture",
                itemKey = "item_behavior_folder_back_gesture",
                titleRes = R.string.setcat_folder_back_gesture_title,
                subtitleRes = R.string.setcat_folder_back_gesture_subtitle,
                category = SettingsCategory.BEHAVIOR,
                subscreenRoute = Screen.SettingsCategory.createRoute("behavior"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("back gesture", "folders", "navigation", "system back"),
                getValue = { it.folderBackGestureNavigation },
                onToggle = { viewModel, checked -> viewModel.setFolderBackGestureNavigation(checked) }
            ),
            SettingSpec(
                id = "behavior_tap_bg_closes",
                itemKey = "item_behavior_tap_bg_closes",
                titleRes = R.string.setcat_tap_bg_closes_title,
                subtitleRes = R.string.setcat_tap_bg_closes_subtitle,
                category = SettingsCategory.BEHAVIOR,
                subscreenRoute = Screen.SettingsCategory.createRoute("behavior"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("tap", "background", "close player", "gesture", "dismiss"),
                getValue = { it.tapBackgroundClosesPlayer },
                onToggle = { viewModel, checked -> viewModel.setTapBackgroundClosesPlayer(checked) }
            ),
            SettingSpec(
                id = "behavior_haptics",
                itemKey = "item_behavior_haptics",
                titleRes = R.string.setcat_haptic_feedback_title,
                subtitleRes = R.string.setcat_haptic_feedback_subtitle,
                category = SettingsCategory.BEHAVIOR,
                subscreenRoute = Screen.SettingsCategory.createRoute("behavior"),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("vibration", "haptic", "feedback", "buzz"),
                getValue = { it.hapticsEnabled },
                onToggle = { viewModel, checked -> viewModel.setHapticsEnabled(checked) }
            ),

            // --- BACKUP & RESTORE CATEGORY ---
            SettingSpec(
                id = "backup_export",
                itemKey = "item_backup_export",
                titleRes = R.string.setcat_export_backup_title,
                category = SettingsCategory.BACKUP_RESTORE,
                subscreenRoute = Screen.SettingsCategory.createRoute("backup_restore"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("backup", "export", "save", "pxpl", "transfer")
            ),
            SettingSpec(
                id = "backup_import",
                itemKey = "item_backup_import",
                titleRes = R.string.setcat_import_backup_title,
                subtitleRes = R.string.setcat_import_backup_subtitle,
                category = SettingsCategory.BACKUP_RESTORE,
                subscreenRoute = Screen.SettingsCategory.createRoute("backup_restore"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("restore", "import", "backup", "recover")
            ),
            SettingSpec(
                id = "backup_creative",
                itemKey = "item_backup_creative",
                titleRes = R.string.creative_backup_title,
                subtitleRes = R.string.creative_backup_subtitle,
                category = SettingsCategory.BACKUP_RESTORE,
                subscreenRoute = Screen.SettingsCategory.createRoute("backup_restore"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("backup", "restore", "stems", "scores", "rhythm", "karaoke", "pxpc", "备份", "恢复", "分轨", "五线谱", "节奏谱"),
            ),
            SettingSpec(
                id = "backup_import_third_party",
                itemKey = "item_backup_import_third_party",
                titleRes = R.string.import_entry_title,
                subtitleRes = R.string.import_entry_subtitle,
                category = SettingsCategory.BACKUP_RESTORE,
                subscreenRoute = Screen.SettingsCategory.createRoute("backup_restore"),
                type = SettingType.ACTION,
                keywordsStatic = listOf("import", "poweramp", "third party", "backup", "playlist", "rating", "history", "play count"),
                onAction = { navController -> navController.navigateSafely(Screen.ThirdPartyImport.route) }
            ),

            SettingSpec(
                id = "hugging_face_endpoint",
                itemKey = "item_hugging_face_endpoint",
                titleRes = R.string.hugging_face_endpoint_title,
                subtitleRes = R.string.hugging_face_endpoint_description,
                category = SettingsCategory.AI,
                subscreenRoute = Screen.SettingsCategory.createRoute(SettingsCategory.AI.id),
                type = SettingType.ACTION,
                keywordsStatic = listOf("Hugging Face", "huggingface.co", "hf-mirror", "ChordMini", "mirror", "模型下载", "镜像", "网址"),
            ),
            SettingSpec(
                id = "stem_compress_existing",
                itemKey = "item_stem_compress_existing",
                titleRes = R.string.stem_compress_existing,
                subtitleRes = R.string.stem_compress_existing_subtitle,
                category = SettingsCategory.AI,
                subscreenRoute = Screen.SettingsCategory.createRoute(SettingsCategory.AI.id),
                type = SettingType.ACTION,
                keywordsStatic = listOf("stems", "compress", "storage", "MP3", "分轨", "压缩", "空间")
            ),
            SettingSpec(
                id = "karaoke_compress_recordings",
                itemKey = "item_karaoke_compress_recordings",
                titleRes = R.string.karaoke_compress_recordings,
                subtitleRes = R.string.karaoke_compress_recordings_subtitle,
                category = SettingsCategory.AI,
                subscreenRoute = Screen.SettingsCategory.createRoute(SettingsCategory.AI.id),
                type = SettingType.SWITCH,
                keywordsStatic = listOf("karaoke", "recording", "compress", "MP3", "K 歌", "录音", "压缩"),
                getValue = { it.karaokeCompressNewRecordings },
                onToggle = { viewModel, enabled -> viewModel.setKaraokeCompressNewRecordings(enabled) }
            ),
            SettingSpec(
                id = "ai_stem_models",
                itemKey = "item_ai_stem_models",
                titleRes = R.string.stem_model_manage,
                subtitleRes = R.string.stem_model_manage_subtitle,
                category = SettingsCategory.AI,
                subscreenRoute = Screen.SettingsCategory.createRoute(SettingsCategory.AI.id),
                type = SettingType.ACTION,
                keywordsStatic = listOf(
                    "track separation", "vocal separation", "accompaniment separation",
                    "model", "storage", "Spleeter", "RoFormer",
                    "音轨分离", "人声分离", "伴奏分离", "模型", "占用空间"
                )
            ),

            // --- DEVELOPER CATEGORY ---
            SettingSpec(
                id = "developer_experimental",
                itemKey = "item_developer_experimental",
                titleRes = R.string.setcat_experimental_title,
                subtitleRes = R.string.setcat_experimental_subtitle,
                category = SettingsCategory.DEVELOPER,
                subscreenRoute = Screen.Experimental.createRoute(),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("experimental", "labs", "tweaks", "beta")
            ),
            SettingSpec(
                id = "developer_daily_mix",
                itemKey = "item_developer_daily_mix",
                titleRes = R.string.setcat_force_daily_mix_title,
                subtitleRes = R.string.setcat_force_daily_mix_subtitle,
                category = SettingsCategory.DEVELOPER,
                subscreenRoute = Screen.SettingsCategory.createRoute("developer"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("daily mix", "regenerate", "playlist")
            ),
            SettingSpec(
                id = "developer_stats_regen",
                itemKey = "item_developer_stats_regen",
                titleRes = R.string.setcat_force_stats_title,
                subtitleRes = R.string.setcat_force_stats_subtitle,
                category = SettingsCategory.DEVELOPER,
                subscreenRoute = Screen.SettingsCategory.createRoute("developer"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("statistics", "stats", "recalculate", "listening")
            ),
            SettingSpec(
                id = "developer_palette_regen",
                itemKey = "item_developer_palette_regen",
                titleRes = R.string.setcat_force_palette_title,
                subtitleRes = R.string.setcat_force_palette_subtitle,
                category = SettingsCategory.DEVELOPER,
                subscreenRoute = Screen.SettingsCategory.createRoute("developer"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("palette", "regenerate", "colors", "album art")
            ),
            SettingSpec(
                id = "developer_test_setup",
                itemKey = "item_developer_test_setup",
                titleRes = R.string.setcat_test_setup_title,
                subtitleRes = R.string.setcat_test_setup_subtitle,
                category = SettingsCategory.DEVELOPER,
                subscreenRoute = Screen.SettingsCategory.createRoute("developer"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("onboarding", "setup", "first run", "welcome")
            ),
            SettingSpec(
                id = "developer_test_crash",
                itemKey = "item_developer_test_crash",
                titleRes = R.string.setcat_trigger_crash_title,
                subtitleRes = R.string.setcat_trigger_crash_subtitle,
                category = SettingsCategory.DEVELOPER,
                subscreenRoute = Screen.SettingsCategory.createRoute("developer"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("crash", "test", "diagnostics", "debug")
            ),

            // --- EQUALIZER & DEVICE ---
            SettingSpec(
                id = "equalizer_main",
                itemKey = "item_equalizer_main",
                titleRes = R.string.settings_category_equalizer_title,
                subtitleRes = R.string.settings_category_equalizer_subtitle,
                category = SettingsCategory.EQUALIZER,
                subscreenRoute = Screen.Equalizer.createRoute(),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("equalizer", "eq", "bass", "treble", "bands", "frequencies")
            ),
            SettingSpec(
                id = "device_capabilities",
                itemKey = "item_device_capabilities",
                titleRes = R.string.settings_category_device_capabilities_title,
                subtitleRes = R.string.settings_category_device_capabilities_subtitle,
                category = SettingsCategory.DEVICE_CAPABILITIES,
                subscreenRoute = Screen.DeviceCapabilities.createRoute(),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("device", "audio output", "capabilities", "formats", "hardware")
            ),
            SettingSpec(
                id = "device_capabilities_performance_diagnostics",
                itemKey = "item_device_capabilities_performance_diagnostics",
                titleRes = R.string.device_capabilities_advanced_diagnostics_title,
                subtitleRes = R.string.device_capabilities_advanced_diagnostics_description,
                category = SettingsCategory.DEVICE_CAPABILITIES,
                subscreenRoute = Screen.DeviceCapabilities.createRoute(),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("performance", "diagnostics", "lag", "stall", "report", "beta", "debug")
            ),

            // --- ABOUT ---
            SettingSpec(
                id = "about_app",
                itemKey = "item_about_app",
                titleRes = R.string.setcat_about_piscesplayer_title,
                subtitleRes = R.string.setcat_about_piscesplayer_subtitle,
                category = SettingsCategory.ABOUT,
                subscreenRoute = Screen.SettingsCategory.createRoute("about"),
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("version", "credits", "about", "info", "app")
            ),
            SettingSpec(
                id = "updates",
                itemKey = "item_updates",
                titleRes = R.string.updates_title,
                subtitleRes = R.string.updates_settings_subtitle,
                category = SettingsCategory.ABOUT,
                subscreenRoute = Screen.Updates.route,
                type = SettingType.NAVIGABLE_CARD,
                keywordsStatic = listOf("update", "upgrade", "version", "github")
            )
        )
    }
}
