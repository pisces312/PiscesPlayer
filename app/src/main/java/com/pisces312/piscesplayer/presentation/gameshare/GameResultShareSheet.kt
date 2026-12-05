package com.pisces312.piscesplayer.presentation.gameshare

import android.content.ClipData
import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.presentation.components.rememberModalSheetState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GameResultShareSheet(
    result: GameResultShare,
    recordPending: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var showQr by remember { mutableStateOf(true) }
    var showSong by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }
    val includeSong = showSong
    val includeQr = showQr
    val poster = if (includeSong) result else result.withoutSong()
    val image by key(poster, context, locale, includeQr, attempt) {
        produceState<Result<Bitmap>?>(null) {
            value = gameShareOperation {
                withContext(Dispatchers.Default) { renderGameResultPoster(context, poster, locale, includeQr) }
            }
        }
    }
    val bitmap = image?.getOrNull()
    val canExport = bitmap != null && !working && !recordPending
    val scoreText = String.format(locale, "%,d", result.score)

    fun export(@StringRes failure: Int, @StringRes success: Int = 0, action: suspend (Bitmap) -> Unit) {
        if (working || recordPending || bitmap == null || includeSong != showSong || includeQr != showQr) return
        working = true
        status = 0
        scope.launch {
            try {
                status = if (gameShareOperation { action(bitmap) }.isSuccess) success else failure
            } finally {
                working = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.game_share_title),
                modifier = Modifier.align(Alignment.Start),
                style = MaterialTheme.typography.titleLarge,
            )
            Surface(
                modifier = Modifier.widthIn(max = 344.dp).fillMaxWidth().aspectRatio(GAME_POSTER_ASPECT_RATIO),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                        contentDescription = stringResource(result.game) + ", " + result.mode + ", " +
                            stringResource(R.string.game_share_score) + " " + scoreText,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        if (image == null) {
                            CircularProgressIndicator()
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(R.string.game_share_render_failed))
                                TextButton(onClick = { attempt++ }) {
                                    Text(stringResource(R.string.music_quiz_retry))
                                }
                            }
                        }
                    }
                }
            }
            if (result.song != null) {
                ShareOption(R.string.game_share_show_song, showSong, !working) {
                    if (!working) {
                        showSong = it
                        status = 0
                    }
                }
            }
            ShareOption(R.string.game_share_show_qr, showQr, !working) {
                if (!working) {
                    showQr = it
                    status = 0
                }
            }
            if (recordPending) {
                Text(stringResource(R.string.game_share_saving_record), style = MaterialTheme.typography.bodySmall)
            }
            if (status != 0) {
                Text(
                    text = stringResource(status),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status == R.string.game_share_save_failed || status == R.string.game_share_send_failed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = {
                        export(R.string.game_share_save_failed, R.string.game_share_saved) {
                            saveGameResultImage(context, it)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = canExport,
                ) { Text(stringResource(R.string.game_share_save)) }
                Button(
                    onClick = {
                        export(R.string.game_share_send_failed) {
                            val uri = cacheGameResultImage(context, it)
                            context.startActivity(gameResultShareIntent(uri))
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = canExport,
                ) { Text(stringResource(R.string.game_share_send)) }
            }
            TextButton(onClick = {
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("PiscesPlayer", GAME_SHARE_DOWNLOAD_URL)))
                    status = R.string.game_share_link_copied
                }
            }) {
                Text(stringResource(R.string.game_share_copy_link))
            }
        }
    }
}

@Composable
private fun ShareOption(
    @StringRes label: Int,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(stringResource(label), modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

private suspend fun <T> gameShareOperation(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Timber.e(error, "Game result image operation failed")
    Result.failure(error)
}
