package com.pisces312.piscesplayer.presentation.components

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.pisces312.piscesplayer.R

@Composable
internal fun CopyDownloadLinkButton(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val label = stringResource(R.string.copy_download_link)
    TextButton(
        onClick = {
            context.getSystemService(ClipboardManager::class.java)?.let { clipboard ->
                clipboard.setPrimaryClip(ClipData.newPlainText(label, url))
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, R.string.download_link_copied, Toast.LENGTH_SHORT).show()
                }
            }
        },
        modifier = modifier,
    ) { Text(label) }
}
