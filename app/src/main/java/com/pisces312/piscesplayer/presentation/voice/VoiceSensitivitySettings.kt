package com.pisces312.piscesplayer.presentation.voice

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.voice.VOICE_COMMAND_THRESHOLD_PRESETS
import com.pisces312.piscesplayer.data.voice.VOICE_COMMAND_WINDOW_MS
import com.pisces312.piscesplayer.data.voice.VOICE_DEFAULT_COMMAND_THRESHOLD
import com.pisces312.piscesplayer.data.voice.VOICE_DEFAULT_WAKE_THRESHOLD
import com.pisces312.piscesplayer.data.voice.VOICE_WAKE_THRESHOLD_PRESETS
import com.pisces312.piscesplayer.data.voice.formatVoiceThreshold
import com.pisces312.piscesplayer.presentation.screens.SettingsItem
import com.pisces312.piscesplayer.presentation.screens.ThemeSelectorItem
import com.pisces312.piscesplayer.presentation.settings.search.settingHighlight
import com.pisces312.piscesplayer.presentation.viewmodel.SettingsUiState
import com.pisces312.piscesplayer.presentation.viewmodel.SettingsViewModel

private val wakePresetOptions: List<Float> = VOICE_WAKE_THRESHOLD_PRESETS
private val commandPresetOptions: List<Float> = VOICE_COMMAND_THRESHOLD_PRESETS

private val windowPresetMs = listOf(3_000, 4_000, 5_000, 6_000, 8_000)

/** Tuning controls hosted in AI settings; local offline KWS only, unrelated to LLM API keys or quotas. */
@Composable
internal fun VoiceSensitivitySettings(
    uiState: SettingsUiState,
    viewModel: SettingsViewModel,
    highlightKey: String?,
    onOpenFullVoiceSettings: () -> Unit,
) {
    Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp)) {
        Text(
            text = stringResource(R.string.voice_tuning_local_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        )

        ThemeSelectorItem(
            label = stringResource(R.string.voice_wake_sens_title),
            description = stringResource(R.string.voice_wake_sens_summary),
            options = mapOf(
                formatVoiceThreshold(VOICE_WAKE_THRESHOLD_PRESETS[0]) to stringResource(R.string.voice_sens_option_sensitive),
                formatVoiceThreshold(VOICE_WAKE_THRESHOLD_PRESETS[1]) to stringResource(R.string.voice_sens_option_standard),
                formatVoiceThreshold(VOICE_WAKE_THRESHOLD_PRESETS[2]) to stringResource(R.string.voice_sens_option_strict),
            ),
            optionDescriptions = mapOf(
                formatVoiceThreshold(VOICE_WAKE_THRESHOLD_PRESETS[0]) to stringResource(R.string.voice_wake_sens_desc_sensitive),
                formatVoiceThreshold(VOICE_WAKE_THRESHOLD_PRESETS[1]) to stringResource(R.string.voice_wake_sens_desc_standard),
                formatVoiceThreshold(VOICE_WAKE_THRESHOLD_PRESETS[2]) to stringResource(R.string.voice_wake_sens_desc_strict),
            ),
            selectedKey = nearestPresetKey(wakePresetOptions, uiState.offlineVoiceWakeThreshold, VOICE_DEFAULT_WAKE_THRESHOLD),
            onSelectionChanged = { key -> key.toFloatOrNull()?.let(viewModel::setOfflineVoiceWakeThreshold) },
            leadingIcon = { Icon(Icons.Rounded.Mic, null, tint = MaterialTheme.colorScheme.secondary) },
            modifier = Modifier.settingHighlight("item_ai_voice_wake_threshold", highlightKey),
        )

        ThemeSelectorItem(
            label = stringResource(R.string.voice_cmd_sens_title),
            description = stringResource(R.string.voice_cmd_sens_summary),
            options = mapOf(
                formatVoiceThreshold(VOICE_COMMAND_THRESHOLD_PRESETS[0]) to stringResource(R.string.voice_sens_option_sensitive),
                formatVoiceThreshold(VOICE_COMMAND_THRESHOLD_PRESETS[1]) to stringResource(R.string.voice_sens_option_standard),
                formatVoiceThreshold(VOICE_COMMAND_THRESHOLD_PRESETS[2]) to stringResource(R.string.voice_sens_option_strict),
            ),
            optionDescriptions = mapOf(
                formatVoiceThreshold(VOICE_COMMAND_THRESHOLD_PRESETS[0]) to stringResource(R.string.voice_cmd_sens_desc_sensitive),
                formatVoiceThreshold(VOICE_COMMAND_THRESHOLD_PRESETS[1]) to stringResource(R.string.voice_cmd_sens_desc_standard),
                formatVoiceThreshold(VOICE_COMMAND_THRESHOLD_PRESETS[2]) to stringResource(R.string.voice_cmd_sens_desc_strict),
            ),
            selectedKey = nearestPresetKey(commandPresetOptions, uiState.offlineVoiceCommandThreshold, VOICE_DEFAULT_COMMAND_THRESHOLD),
            onSelectionChanged = { key -> key.toFloatOrNull()?.let(viewModel::setOfflineVoiceCommandThreshold) },
            leadingIcon = { Icon(Icons.Rounded.Tune, null, tint = MaterialTheme.colorScheme.secondary) },
            modifier = Modifier.settingHighlight("item_ai_voice_command_threshold", highlightKey),
        )

        val windowOptions: Map<String, String> = mapOf(
            "3000" to stringResource(R.string.voice_window_seconds, 3),
            "4000" to stringResource(R.string.voice_window_seconds, 4),
            "5000" to stringResource(R.string.voice_window_seconds, 5),
            "6000" to stringResource(R.string.voice_window_seconds, 6),
            "8000" to stringResource(R.string.voice_window_seconds, 8),
        )
        val windowDescriptions: Map<String, String> = mapOf(
            "3000" to stringResource(R.string.voice_window_desc_3s),
            "4000" to stringResource(R.string.voice_window_desc_4s),
            "5000" to stringResource(R.string.voice_window_desc_5s),
            "6000" to stringResource(R.string.voice_window_desc_6s),
            "8000" to stringResource(R.string.voice_window_desc_8s),
        )
        val windowKey = if (uiState.offlineVoiceWindowMs in windowPresetMs) uiState.offlineVoiceWindowMs else VOICE_COMMAND_WINDOW_MS.toInt()
        ThemeSelectorItem(
            label = stringResource(R.string.voice_window_title),
            description = stringResource(R.string.voice_window_summary),
            options = windowOptions,
            optionDescriptions = windowDescriptions,
            selectedKey = windowKey.toString(),
            onSelectionChanged = { key -> key.toIntOrNull()?.let(viewModel::setOfflineVoiceWindowMs) },
            leadingIcon = { Icon(Icons.Rounded.Schedule, null, tint = MaterialTheme.colorScheme.secondary) },
            modifier = Modifier.settingHighlight("item_ai_voice_window_ms", highlightKey),
        )

        SettingsItem(
            title = stringResource(R.string.voice_full_settings_title),
            subtitle = stringResource(R.string.voice_full_settings_summary),
            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null, tint = MaterialTheme.colorScheme.secondary) },
            trailingIcon = { Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            onClick = onOpenFullVoiceSettings,
        )
    }
}

/** Jump card placed under Playback -> Offline voice assistant pointing at the tuning section in AI settings. */
@Composable
internal fun VoiceTuningJumpItem(
    highlightKey: String?,
    onClick: () -> Unit,
) {
    SettingsItem(
        title = stringResource(R.string.voice_tuning_jump_title),
        subtitle = stringResource(R.string.voice_tuning_jump_summary),
        leadingIcon = { Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.secondary) },
        trailingIcon = { Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        modifier = Modifier.settingHighlight("item_playback_voice_tuning_jump", highlightKey),
        onClick = onClick,
    )
}

private fun nearestPresetKey(presets: List<Float>, current: Float, fallback: Float): String {
    val match = presets.minByOrNull { kotlin.math.abs(it - current) } ?: fallback
    return formatVoiceThreshold(match)
}
