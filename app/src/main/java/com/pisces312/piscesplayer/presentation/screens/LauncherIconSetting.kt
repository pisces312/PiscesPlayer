package com.pisces312.piscesplayer.presentation.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.BuildConfig
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.utils.LauncherIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import timber.log.Timber

@Composable
internal fun LauncherIconSettingItem(
    onApply: suspend (LauncherIcon) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember(context) { mutableStateOf(LauncherIcon.current(context)) }
    var preview by rememberSaveable { mutableStateOf<LauncherIcon?>(null) }
    var applying by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val title = stringResource(R.string.launcher_icon_title)

    SettingsItem(
        title = title,
        subtitle = stringResource(selected.labelRes),
        leadingIcon = { LauncherIconPreview(selected, Modifier.size(24.dp)) },
        modifier = modifier,
        onClick = {
            selected = LauncherIcon.current(context)
            preview = selected
            failed = false
        },
    )

    preview?.let { choice ->
        AlertDialog(
            onDismissRequest = { if (!applying) preview = null },
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LauncherIconPreview(choice, Modifier.align(Alignment.CenterHorizontally).size(80.dp))
                    Column(Modifier.selectableGroup()) {
                        LauncherIcon.entries.forEach { icon ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .selectable(
                                        selected = icon == choice,
                                        enabled = !applying,
                                        role = Role.RadioButton,
                                        onClick = {
                                            preview = icon
                                            failed = false
                                        },
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                RadioButton(selected = icon == choice, onClick = null, enabled = !applying)
                                Text(stringResource(icon.labelRes))
                            }
                        }
                    }
                    if (failed) {
                        Text(stringResource(R.string.launcher_icon_error), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !applying,
                    onClick = {
                        applying = true
                        failed = false
                        scope.launch {
                            try {
                                onApply(choice)
                                selected = choice
                                preview = null
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: RuntimeException) {
                                Timber.w(error, "Unable to change launcher icon")
                                selected = LauncherIcon.current(context)
                                failed = true
                            } finally {
                                applying = false
                            }
                        }
                    },
                ) { Text(stringResource(R.string.launcher_icon_apply)) }
            },
            dismissButton = {
                TextButton(enabled = !applying, onClick = { preview = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun LauncherIconPreview(icon: LauncherIcon, modifier: Modifier) {
    val background = icon.backgroundRes?.let { colorResource(it) } ?: Color.Transparent
    val whiteNotes = !BuildConfig.DEBUG || icon != LauncherIcon.RAINBOW
    Box(modifier.clip(RoundedCornerShape(22)).background(background)) {
        // Show the center 72dp of the 108dp adaptive icon layers.
        val layer = Modifier.matchParentSize().graphicsLayer {
            scaleX = 1.5f
            scaleY = 1.5f
        }
        if (icon == LauncherIcon.RAINBOW) {
            Image(painterResource(R.mipmap.ic_launcher_background), contentDescription = null, layer)
        }
        Image(
            painter = painterResource(R.mipmap.ic_launcher_foreground),
            contentDescription = null,
            modifier = layer,
            colorFilter = if (whiteNotes) ColorFilter.tint(Color.White) else null,
        )
    }
}
