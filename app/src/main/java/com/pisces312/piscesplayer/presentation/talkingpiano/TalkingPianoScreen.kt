package com.pisces312.piscesplayer.presentation.talkingpiano

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.talkingpiano.SpeechMidi
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoClip
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoMode
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TalkingPianoScreen(playerViewModel: PlayerViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources by rememberUpdatedState(LocalResources.current)
    val scope = rememberCoroutineScope()
    val session = remember(context, scope, playerViewModel) {
        TalkingPianoSession(
            context = context.applicationContext,
            scope = scope,
            separation = playerViewModel.stemSeparation,
            pauseMusic = playerViewModel::pauseForForegroundAudioTool,
        ) {
            playerViewModel.sendToast(resources.getString(it))
        }
    }
    var showAudioPicker by rememberSaveable { mutableStateOf(false) }
    val phase = session.phase
    DisposableEffect(session) { onDispose(session::close) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.background() }
    LaunchedEffect(session, session.playing) {
        while (session.playing) withFrameNanos { session.updatePosition() }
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
                session.importVocals(song)
            },
        )
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.talking_piano_title)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.talking_piano_back))
                }
            },
        )
    }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                pluralStringResource(R.plurals.talking_piano_input_hint, SpeechMidi.MAX_SECONDS, SpeechMidi.MAX_SECONDS),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val recording = phase == TalkingPianoPhase.RECORDING
                Button(
                    onClick = {
                        if (recording) {
                            session.finishRecording()
                        } else if (ContextCompat.checkSelfPermission(context, recordPermission) == PackageManager.PERMISSION_GRANTED) {
                            session.record()
                        } else {
                            permission.launch(recordPermission)
                        }
                    },
                    enabled = recording || phase == TalkingPianoPhase.READY,
                    modifier = Modifier.weight(1f),
                ) {
                    ActionLabel(
                        if (recording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        if (recording) R.string.talking_piano_finish_recording else R.string.talking_piano_record,
                    )
                }
                OutlinedButton(
                    onClick = { showAudioPicker = true },
                    enabled = phase == TalkingPianoPhase.READY,
                    modifier = Modifier.weight(1f),
                ) {
                    ActionLabel(Icons.Rounded.FolderOpen, R.string.talking_piano_import)
                }
            }
            if (phase != TalkingPianoPhase.READY) {
                val label = when (phase) {
                    TalkingPianoPhase.RECORDING -> R.string.talking_piano_recording
                    TalkingPianoPhase.SAVING -> R.string.talking_piano_saving
                    else -> R.string.talking_piano_converting
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            session.clip?.let { clip ->
                TalkingPianoPreview(clip, session, export = {
                    session.pause()
                    exportMidi.launch("talking-piano.mid")
                })
            }
        }
    }
}

@Composable
private fun TalkingPianoPreview(clip: TalkingPianoClip, session: TalkingPianoSession, export: () -> Unit) {
    val enabled = session.phase == TalkingPianoPhase.READY
    val duration = clip.durationMs.toFloat()
    var dragPosition by remember(clip) { mutableStateOf<Float?>(null) }
    TalkingPianoRoll(clip.notes) { dragPosition ?: session.positionMs }

    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        TalkingPianoMode.entries.forEachIndexed { index, mode ->
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(index, TalkingPianoMode.entries.size),
                selected = session.mode == mode,
                onClick = { session.select(mode) },
                enabled = enabled,
            ) {
                Text(stringResource(when (mode) {
                    TalkingPianoMode.PIANO -> R.string.talking_piano_piano
                    TalkingPianoMode.SINE -> R.string.talking_piano_sine
                    TalkingPianoMode.ORIGINAL -> R.string.talking_piano_original
                }), maxLines = 1)
            }
        }
    }

    val position = dragPosition ?: session.positionMs
    val seekDescription = stringResource(R.string.talking_piano_seek)
    Column {
        Slider(
            value = position,
            onValueChange = { dragPosition = it },
            onValueChangeFinished = {
                dragPosition?.let(session::seek)
                dragPosition = null
            },
            valueRange = 0f..duration,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = seekDescription },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.talking_piano_time, position / 1000), style = MaterialTheme.typography.labelMedium)
            Text(stringResource(R.string.talking_piano_time, duration / 1000), style = MaterialTheme.typography.labelMedium)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(onClick = session::togglePlayback, enabled = enabled, modifier = Modifier.weight(1f)) {
            ActionLabel(
                if (session.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                if (session.playing) R.string.talking_piano_pause else R.string.talking_piano_play,
            )
        }
        IconButton(onClick = { session.seek(0f) }, enabled = enabled) {
            Icon(Icons.Rounded.RestartAlt, contentDescription = stringResource(R.string.talking_piano_restart))
        }
        OutlinedButton(onClick = export, enabled = enabled, modifier = Modifier.weight(1.25f)) {
            ActionLabel(Icons.Rounded.SaveAlt, R.string.talking_piano_export)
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
