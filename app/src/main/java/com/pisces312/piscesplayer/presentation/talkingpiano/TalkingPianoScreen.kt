package com.pisces312.piscesplayer.presentation.talkingpiano

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.preferences.UserPreferencesRepository
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoClip
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoMode
import com.pisces312.piscesplayer.data.talkingpiano.talkingPianoExportName
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import java.time.LocalDateTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TalkingPianoScreen(
    playerViewModel: PlayerViewModel,
    preferences: UserPreferencesRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val resources by rememberUpdatedState(LocalResources.current)
    val scope = rememberCoroutineScope()
    val session = remember(scope, playerViewModel, preferences) {
        TalkingPianoSession(
            context = context.applicationContext,
            scope = scope,
            separation = playerViewModel.stemSeparation,
            preferences = preferences,
            findSong = { uri -> playerViewModel.allSongsFlow.value.firstOrNull { it.contentUriString == uri } },
            pauseMusic = playerViewModel::pauseForForegroundAudioTool,
        ) { playerViewModel.sendToast(resources.getString(it)) }
    }
    var showAudioPicker by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showTimbres by rememberSaveable { mutableStateOf(false) }
    val fullscreen = remember(activity) {
        TalkingPianoFullscreen(
            readOrientation = { activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED },
            requestOrientation = { activity?.requestedOrientation = it },
        )
    }
    val phase = session.phase
    val clip = session.clip
    val wide = fullscreen.isActive && clip != null
    val viewport = remember(clip?.midi) { PianoViewport() }

    DisposableEffect(session) { onDispose(session::close) }
    DisposableEffect(fullscreen) { onDispose(fullscreen::exit) }
    val view = LocalView.current
    DisposableEffect(view, wide) {
        val previous = view.keepScreenOn
        if (wide) view.keepScreenOn = true
        onDispose { if (wide) view.keepScreenOn = previous }
    }

    BackHandler(enabled = fullscreen.isActive || phase == TalkingPianoPhase.RECORDING) {
        if (fullscreen.isActive) fullscreen.exit() else session.cancelRecording()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.background() }
    val ticking = session.playing || session.previewing
    LaunchedEffect(session, ticking) {
        while (session.playing || session.previewing) withFrameNanos { session.updatePosition() }
    }

    val recordPermission = Manifest.permission.RECORD_AUDIO
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && ContextCompat.checkSelfPermission(context, recordPermission) == PackageManager.PERMISSION_GRANTED) {
            session.record()
        } else {
            playerViewModel.sendToast(resources.getString(R.string.talking_piano_mic_permission))
        }
    }
    val openLocalAudio = remember {
        object : ActivityResultContracts.OpenDocument() {
            override fun createIntent(context: Context, input: Array<String>): Intent =
                super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }
    }
    val createLocalMidi = remember {
        object : ActivityResultContracts.CreateDocument("audio/midi") {
            override fun createIntent(context: Context, input: String): Intent =
                super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }
    }
    val importAudio = rememberLauncherForActivityResult(openLocalAudio) { uri ->
        if (uri != null) session.importAudio(uri)
    }
    val exportMidi = rememberLauncherForActivityResult(createLocalMidi) { uri ->
        if (uri != null) session.save(uri)
    }
    val export = {
        session.pause()
        val fallback = resources.getString(R.string.talking_piano_history_recording)
        exportMidi.launch(talkingPianoExportName(session.title, fallback, LocalDateTime.now()))
    }

    if (showAudioPicker) {
        TalkingPianoAudioPicker(
            playerViewModel = playerViewModel,
            onDismiss = { showAudioPicker = false },
            onOpenFile = {
                showAudioPicker = false
                importAudio.launch(arrayOf("audio/*"))
            },
            onPickVocals = { song ->
                showAudioPicker = false
                session.openVocals(song)
            },
        )
    }
    if (showHistory) TalkingPianoHistorySheet(session) { showHistory = false }
    TalkingPianoVocalEditor(session)
    if (showTimbres && clip != null) {
        TalkingPianoTimbrePicker(
            current = clip.timbre,
            onDismiss = { showTimbres = false },
            onSelect = {
                showTimbres = false
                session.selectTimbre(it)
            },
        )
    }

    Scaffold(topBar = {
        if (!wide) {
            TopAppBar(
                title = { Text(stringResource(R.string.talking_piano_title)) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (phase == TalkingPianoPhase.RECORDING) {
                            session.cancelRecording()
                        } else {
                            fullscreen.exit()
                            onBack()
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.talking_piano_back))
                    }
                },
                actions = {
                    TextButton(onClick = { showHistory = true }, enabled = phase == TalkingPianoPhase.READY) {
                        Text(stringResource(R.string.talking_piano_history))
                    }
                },
            )
        }
    }) { padding ->
        if (wide) {
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 10.dp, vertical = 4.dp)) {
                TalkingPianoPreview(
                    clip, session, viewport, wide = true, export = export,
                    toggleFullscreen = fullscreen::exit,
                    chooseTimbre = { showTimbres = true },
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (phase == TalkingPianoPhase.RECORDING) {
                    TalkingPianoRecording(session)
                } else {
                    if (clip == null) {
                        Text(
                            stringResource(R.string.talking_piano_intro),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (ContextCompat.checkSelfPermission(context, recordPermission) ==
                                    PackageManager.PERMISSION_GRANTED
                                ) {
                                    session.record()
                                } else {
                                    permission.launch(recordPermission)
                                }
                            },
                            enabled = phase == TalkingPianoPhase.READY,
                            modifier = Modifier.weight(1f),
                        ) {
                            ActionLabel(Icons.Rounded.Mic, R.string.talking_piano_record)
                        }
                        OutlinedButton(
                            onClick = { showAudioPicker = true },
                            enabled = phase == TalkingPianoPhase.READY,
                            modifier = Modifier.weight(1f),
                        ) {
                            ActionLabel(Icons.Rounded.FolderOpen, R.string.talking_piano_import)
                        }
                    }
                    val status = when (phase) {
                        TalkingPianoPhase.SAVING -> R.string.talking_piano_saving
                        TalkingPianoPhase.OPENING_RESULT -> R.string.talking_piano_opening_result
                        TalkingPianoPhase.CONVERTING -> R.string.talking_piano_converting
                        TalkingPianoPhase.TITLING -> R.string.talking_piano_titling
                        else -> null
                    }
                    if (status != null) {
                        Text(stringResource(status), style = MaterialTheme.typography.labelLarge)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    if (clip != null) {
                        session.title?.let {
                            Text(it, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TalkingPianoPreview(
                            clip, session, viewport, wide = false, export = export,
                            toggleFullscreen = fullscreen::enter,
                            chooseTimbre = { showTimbres = true },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.TalkingPianoPreview(
    clip: TalkingPianoClip,
    session: TalkingPianoSession,
    viewport: PianoViewport,
    wide: Boolean,
    export: () -> Unit,
    toggleFullscreen: () -> Unit,
    chooseTimbre: () -> Unit,
) {
    val enabled = session.phase == TalkingPianoPhase.READY
    val duration = clip.durationMs.toFloat()
    var dragPosition by remember(clip.midi) { mutableStateOf<Float?>(null) }
    val playLabel = if (session.playing) R.string.talking_piano_pause else R.string.talking_piano_play
    val playIcon = if (session.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow
    val seekDescription = stringResource(R.string.talking_piano_seek)
    val seek: @Composable (Modifier) -> Unit = { modifier ->
        Slider(
            value = dragPosition ?: session.positionMs,
            onValueChange = { dragPosition = it },
            onValueChangeFinished = {
                dragPosition?.let(session::seek)
                dragPosition = null
            },
            valueRange = 0f..duration,
            enabled = enabled,
            modifier = modifier.semantics { contentDescription = seekDescription },
        )
    }
    if (wide) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = toggleFullscreen) {
                ActionLabel(Icons.Rounded.FullscreenExit, R.string.talking_piano_exit_practice)
            }
            IconButton(onClick = session::togglePlayback, enabled = enabled) {
                Icon(playIcon, stringResource(playLabel))
            }
            IconButton(onClick = { session.seek(0f) }, enabled = enabled) {
                Icon(Icons.Rounded.RestartAlt, stringResource(R.string.talking_piano_restart))
            }
            ModeButtons(clip, session, enabled, chooseTimbre, Modifier.weight(1f))
            if (viewport.zoom > 1f) {
                IconButton(onClick = viewport::reset) {
                    Icon(Icons.Rounded.ZoomOutMap, stringResource(R.string.talking_piano_reset_zoom))
                }
            }
            IconButton(onClick = export, enabled = enabled) {
                Icon(Icons.Rounded.SaveAlt, stringResource(R.string.talking_piano_export))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            seek(Modifier.weight(1f))
            Text(
                stringResource(R.string.talking_piano_time, (dragPosition ?: session.positionMs) / 1_000),
                Modifier.padding(horizontal = 8.dp),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        Column(Modifier.fillMaxWidth().weight(1f)) {
            TalkingPianoRoll(notes = clip.notes, viewport = viewport, session = session,
                positionMs = { dragPosition ?: session.positionMs }, modifier = Modifier.fillMaxSize(), keyboardHeight = 82.dp)
        }
    } else {
        TalkingPianoRoll(notes = clip.notes, viewport = viewport, session = session,
            positionMs = { dragPosition ?: session.positionMs }, modifier = Modifier.fillMaxWidth().height(290.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(when (session.keysAvailable) {
                    true -> R.string.talking_piano_practice_hint
                    false -> R.string.talking_piano_keys_error
                    null -> R.string.talking_piano_preparing_keys
                }),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            IconButton(onClick = viewport::reset, enabled = viewport.zoom > 1f) {
                Icon(Icons.Rounded.ZoomOutMap, stringResource(R.string.talking_piano_reset_zoom))
            }
            IconButton(onClick = toggleFullscreen, enabled = enabled) {
                Icon(Icons.Rounded.Fullscreen, stringResource(R.string.talking_piano_practice))
            }
        }
        ModeButtons(clip, session, enabled, chooseTimbre, Modifier.fillMaxWidth())
        Column {
            seek(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.talking_piano_time, (dragPosition ?: session.positionMs) / 1000),
                    style = MaterialTheme.typography.labelMedium)
                Text(stringResource(R.string.talking_piano_time, duration / 1000), style = MaterialTheme.typography.labelMedium)
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = session::togglePlayback, enabled = enabled, modifier = Modifier.weight(1f)) {
                ActionLabel(playIcon, playLabel)
            }
            IconButton(onClick = { session.seek(0f) }, enabled = enabled) {
                Icon(Icons.Rounded.RestartAlt, stringResource(R.string.talking_piano_restart))
            }
            OutlinedButton(onClick = export, enabled = enabled, modifier = Modifier.weight(1.25f)) {
                ActionLabel(Icons.Rounded.SaveAlt, R.string.talking_piano_export)
            }
        }
    }
}

@Composable
private fun ModeButtons(
    clip: TalkingPianoClip,
    session: TalkingPianoSession,
    enabled: Boolean,
    chooseTimbre: () -> Unit,
    modifier: Modifier,
) {
    val names = stringArrayResource(R.array.talking_piano_timbre_names)
    val pending = session.pendingTimbre
    val timbre = pending ?: clip.timbre
    val label = timbre.program?.let(names::get) ?: stringResource(R.string.talking_piano_timbre_sine)
    val chooseLabel = stringResource(
        if (pending == null) R.string.talking_piano_timbre_choose else R.string.talking_piano_timbre_loading,
        label,
    )
    SingleChoiceSegmentedButtonRow(modifier) {
        SegmentedButton(
            shape = SegmentedButtonDefaults.itemShape(0, 2),
            selected = session.mode == TalkingPianoMode.SYNTHESIZED,
            onClick = chooseTimbre,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = chooseLabel },
            icon = {},
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (pending == null) {
                    Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
                } else {
                    CircularProgressIndicator(Modifier.padding(start = 4.dp).size(16.dp), strokeWidth = 2.dp)
                }
            }
        }
        SegmentedButton(
            shape = SegmentedButtonDefaults.itemShape(1, 2),
            selected = session.mode == TalkingPianoMode.ORIGINAL,
            onClick = session::selectOriginal,
            enabled = enabled && clip.hasOriginal,
        ) {
            Text(stringResource(R.string.talking_piano_original), maxLines = 1)
        }
    }
}

@Composable
private fun ActionLabel(icon: ImageVector, label: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null)
        Text(stringResource(label), maxLines = 1)
    }
}
