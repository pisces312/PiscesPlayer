/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Original work in 2026 for PiscesPlayer
 * (design/piscesplayer docs/soundscape-pack-download-plan.md §3.4).
 */
package com.pisces312.piscesplayer.presentation.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.noise.SOUNDSCAPE_ZIP_URL
import com.pisces312.piscesplayer.data.noise.SoundscapePackFailureStage
import com.pisces312.piscesplayer.data.noise.SoundscapePackState
import com.pisces312.piscesplayer.presentation.viewmodel.SoundscapeStateHolder

/**
 * On-screen entry point for the optional sleep-soundscape pack on the 入梦
 * main screen. Hidden once the pack is [SoundscapePackState.Ready]; new chips
 * then appear directly inside the sound library's nature section.
 */
@Composable
fun SoundscapePackCard(
    holder: SoundscapeStateHolder,
    modifier: Modifier = Modifier,
) {
    val state by holder.packState.collectAsStateWithLifecycle()
    val current = state
    if (current == SoundscapePackState.Ready) return

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) holder.importSoundscapePack(uri)
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (current) {
                SoundscapePackState.Checking -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                is SoundscapePackState.Downloading -> {
                    Text(
                        text = stringResource(R.string.soundscape_pack_downloading),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    val progress = current.progress
                    if (progress == null) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { holder.cancelSoundscapePackDownload() }) {
                            Text(stringResource(R.string.stem_cancel))
                        }
                        CopyDownloadLinkButton(SOUNDSCAPE_ZIP_URL)
                    }
                }
                SoundscapePackState.Missing, is SoundscapePackState.Failed -> {
                    val failure = current as? SoundscapePackState.Failed
                    Text(
                        text = stringResource(R.string.soundscape_pack_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(
                            when (failure?.stage) {
                                null -> R.string.soundscape_pack_description
                                SoundscapePackFailureStage.DOWNLOAD -> R.string.soundscape_pack_failed_download
                                SoundscapePackFailureStage.IMPORT -> R.string.soundscape_pack_failed_import
                                SoundscapePackFailureStage.INSTALL -> R.string.soundscape_pack_failed_install
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Button(onClick = { holder.downloadSoundscapePack() }) {
                            Text(
                                stringResource(
                                    if (failure != null) R.string.stem_retry
                                    else R.string.soundscape_pack_download,
                                ),
                            )
                        }
                        TextButton(
                            onClick = {
                                fileLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                            },
                        ) {
                            Text(stringResource(R.string.soundscape_pack_import))
                        }
                        CopyDownloadLinkButton(SOUNDSCAPE_ZIP_URL)
                    }
                }
                SoundscapePackState.Ready -> Unit
            }
        }
    }
}
