package com.pisces312.piscesplayer.presentation.rhythm

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.game.GameBenchmarkResult
import com.pisces312.piscesplayer.data.game.GameStage
import com.pisces312.piscesplayer.data.game.gameBenchmarkReport
import com.pisces312.piscesplayer.data.game.runGameBenchmark
import com.pisces312.piscesplayer.presentation.components.MiniPlayerHeight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GameBenchmarkScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var modelTree by rememberSaveable { mutableStateOf<Uri?>(null) }
    var wav by rememberSaveable { mutableStateOf<Uri?>(null) }
    var origin by rememberSaveable { mutableStateOf("0") }
    var task by remember { mutableStateOf<Job?>(null) }
    var saving by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf(Triple(GameStage.IMPORT, 0, 0)) }
    var result by remember { mutableStateOf<GameBenchmarkResult?>(null) }
    var hasReport by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    val busy = task != null || saving
    val originMs = origin.toLongOrNull()?.takeIf { it in 0..Long.MAX_VALUE - 600_000 }

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) {
            modelTree = it
            result = null
            hasReport = false
            error = null
        }
    }
    val wavPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) {
            wav = it
            result = null
            hasReport = false
            error = null
        }
    }
    val reportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null && hasReport) {
            saving = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        gameBenchmarkReport(context).inputStream().use { report ->
                            requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                                report.copyTo(it)
                            }
                        }
                    }
                    saved = true
                    error = null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: e.javaClass.simpleName
                } finally {
                    saving = false
                }
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.game_benchmark_title)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.game_benchmark_back))
                }
            },
        )
    }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = MiniPlayerHeight + 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.game_benchmark_input), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(enabled = !busy, onClick = { modelPicker.launch(null) }) {
                Text(stringResource(R.string.game_benchmark_pick_models))
            }
            modelTree?.let { uri ->
                val name by produceState("", uri) {
                    value = withContext(Dispatchers.IO) {
                        DocumentFile.fromTreeUri(context, uri)?.name ?: uri.lastPathSegment.orEmpty()
                    }
                }
                Text(name)
            }
            OutlinedButton(enabled = !busy, onClick = { wavPicker.launch(arrayOf("audio/*", "application/octet-stream")) }) {
                Text(stringResource(R.string.game_benchmark_pick_wav))
            }
            wav?.let { uri ->
                val name by produceState("", uri) {
                    value = withContext(Dispatchers.IO) {
                        DocumentFile.fromSingleUri(context, uri)?.name ?: uri.lastPathSegment.orEmpty()
                    }
                }
                Text(name)
            }
            OutlinedTextField(
                value = origin,
                onValueChange = {
                    origin = it
                    result = null
                    hasReport = false
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.game_benchmark_origin)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                enabled = !busy,
                singleLine = true,
                isError = originMs == null,
            )
            if (task == null) {
                Button(enabled = !busy && modelTree != null && wav != null && originMs != null, onClick = {
                    val models = modelTree ?: return@Button
                    val audio = wav ?: return@Button
                    val offset = originMs ?: return@Button
                    stage = Triple(GameStage.IMPORT, 0, 0)
                    result = null
                    hasReport = false
                    error = null
                    saved = false
                    task = scope.launch {
                        try {
                            result = coroutineScope {
                                val updates = Channel<Triple<GameStage, Int, Int>>(Channel.CONFLATED)
                                val progress = launch { for (update in updates) stage = update }
                                try {
                                    runGameBenchmark(context, models, audio, offset) { phase, done, total ->
                                        updates.trySend(Triple(phase, done, total))
                                    }
                                } finally {
                                    progress.cancel()
                                }
                            }
                            hasReport = true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: e.javaClass.simpleName
                        } finally {
                            task = null
                            cancelling = false
                        }
                    }
                }) {
                    Text(stringResource(if (error == null) R.string.game_benchmark_run else R.string.game_benchmark_retry))
                }
            } else {
                val (phase, done, total) = stage
                val status = when {
                    cancelling -> stringResource(R.string.game_benchmark_cancelling)
                    phase == GameStage.IMPORT -> stringResource(R.string.game_benchmark_importing)
                    phase == GameStage.AUDIO -> stringResource(R.string.game_benchmark_reading)
                    phase == GameStage.LOAD -> stringResource(R.string.game_benchmark_loading)
                    else -> stringResource(R.string.game_benchmark_inferring, done, total)
                }
                Text(status)
                if (total > 0 && !cancelling) {
                    LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                OutlinedButton(enabled = !cancelling, onClick = {
                    cancelling = true
                    task?.cancel()
                }) { Text(stringResource(R.string.game_benchmark_cancel)) }
            }
            error?.let { Text(stringResource(R.string.game_benchmark_error, it), color = MaterialTheme.colorScheme.error) }
            result?.let {
                Text(
                    stringResource(R.string.game_benchmark_result, it.noteCount, it.loadMs, it.inferenceMs, it.totalMs, it.peakPssKiB),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            if (hasReport) {
                OutlinedButton(enabled = !busy, onClick = { reportPicker.launch("game-android.json") }) {
                    Text(stringResource(R.string.game_benchmark_export))
                }
                if (saved) Text(stringResource(R.string.game_benchmark_saved))
            }
        }
    }
}
