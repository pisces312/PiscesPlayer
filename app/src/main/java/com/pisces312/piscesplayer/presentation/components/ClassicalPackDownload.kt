package com.pisces312.piscesplayer.presentation.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.classical.CLASSICAL_ZIP_URL
import com.pisces312.piscesplayer.data.classical.ClassicalPackState
import com.pisces312.piscesplayer.presentation.viewmodel.ClassicalLibraryViewModel

@Composable
internal fun ClassicalPackDownload(viewModel: ClassicalLibraryViewModel) {
    val state by viewModel.packState.collectAsStateWithLifecycle()
    val current = state
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) viewModel.importPack(it)
    }
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (current) {
            ClassicalPackState.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is ClassicalPackState.Downloading -> {
                Text(stringResource(R.string.classical_pack_downloading))
                val progress = current.progress
                if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = viewModel::cancelPackDownload) { Text(stringResource(R.string.stem_cancel)) }
                CopyDownloadLinkButton(CLASSICAL_ZIP_URL)
            }
            ClassicalPackState.Missing, ClassicalPackState.Failed -> {
                Text(stringResource(if (current == ClassicalPackState.Failed) R.string.classical_pack_failed
                    else R.string.classical_pack_description), textAlign = TextAlign.Center)
                Button(onClick = viewModel::downloadPack) {
                    Text(stringResource(if (current == ClassicalPackState.Failed) R.string.stem_retry
                        else R.string.classical_pack_download))
                }
                CopyDownloadLinkButton(CLASSICAL_ZIP_URL)
                TextButton(onClick = { file.launch(arrayOf("application/zip", "application/octet-stream")) }) {
                    Text(stringResource(R.string.classical_pack_import))
                }
                ClassicalLicenseButton()
            }
            ClassicalPackState.Ready -> Unit
        }
    }
}
