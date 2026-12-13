package com.pisces312.piscesplayer.presentation.components

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.inference.EngineInstallMode
import com.pisces312.piscesplayer.inference.EngineInstallState
import com.pisces312.piscesplayer.inference.inferenceEntryPoint

@Composable
internal fun InferenceInstallHost() {
    val context = LocalContext.current
    val installer = remember(context) { inferenceEntryPoint(context).inferenceInstaller() }
    val state by installer.state.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { installer.refreshInstalled() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        installer.resumeInstall()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) installer.importApk(uri)
    }
    val confirmation = state as? EngineInstallState.Confirm
    LaunchedEffect(confirmation, lifecycle) {
        if (confirmation != null && lifecycle.isAtLeast(Lifecycle.State.RESUMED)) {
            try {
                context.startActivity(confirmation.intent)
                installer.confirmationOpened()
            } catch (_: ActivityNotFoundException) {
                installer.abandonInstall()
            }
        }
    }
    val current = state
    if (current == EngineInstallState.Idle) return
    val canDismiss = current != EngineInstallState.Installing && current !is EngineInstallState.Confirm
    AlertDialog(
        onDismissRequest = { if (canDismiss) installer.dismiss() },
        title = { Text(stringResource(R.string.inference_engine_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val message = when (current) {
                    EngineInstallState.Checking -> stringResource(R.string.inference_engine_checking)
                    is EngineInstallState.Available -> stringResource(R.string.inference_engine_offer,
                        current.release.version, Formatter.formatFileSize(context, current.release.bytes))
                    is EngineInstallState.Downloading -> stringResource(R.string.inference_engine_downloading)
                    EngineInstallState.InstallPermission -> stringResource(R.string.inference_engine_permission)
                    EngineInstallState.Installing, is EngineInstallState.Confirm -> stringResource(R.string.inference_engine_installing)
                    EngineInstallState.UpToDate -> stringResource(R.string.inference_engine_current)
                    EngineInstallState.Failed -> stringResource(R.string.inference_engine_failed)
                    EngineInstallState.Idle -> ""
                }
                Text(message)
                if (current is EngineInstallState.Downloading) {
                    val progress = current.progress
                    if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
                if (current == EngineInstallState.Failed || current is EngineInstallState.Available) {
                    TextButton(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }) {
                        Text(stringResource(R.string.inference_engine_import))
                    }
                }
            }
        },
        confirmButton = {
            when (current) {
                is EngineInstallState.Available -> TextButton(onClick = { installer.download(current.release) }) {
                    Text(stringResource(R.string.inference_engine_download))
                }
                EngineInstallState.InstallPermission -> TextButton(onClick = {
                    permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")))
                }) { Text(stringResource(R.string.inference_engine_allow)) }
                EngineInstallState.Failed -> TextButton(onClick = installer::retry) {
                    Text(stringResource(R.string.stem_retry))
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (canDismiss) TextButton(onClick = installer::dismiss) {
                Text(stringResource(if (current == EngineInstallState.UpToDate) R.string.inference_engine_close else R.string.stem_cancel))
            }
        },
    )
}

@Composable
internal fun InferenceEngineManagementDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val installer = remember(context) { inferenceEntryPoint(context).inferenceInstaller() }
    val version by installer.installedVersion.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.inference_engine_title)) },
        text = {
            Text(if (version == null) stringResource(R.string.inference_engine_required)
                else stringResource(R.string.inference_engine_installed, version.orEmpty()))
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                installer.request(if (version == null) EngineInstallMode.INSTALL else EngineInstallMode.UPDATE)
            }) { Text(stringResource(if (version == null) R.string.inference_engine_download else R.string.inference_engine_update)) }
        },
        dismissButton = {
            TextButton(onClick = {
                if (version == null) onDismiss() else {
                    onDismiss()
                    installer.request(EngineInstallMode.REINSTALL)
                }
            }) { Text(stringResource(if (version == null) R.string.stem_cancel else R.string.inference_engine_reinstall)) }
        },
    )
}
