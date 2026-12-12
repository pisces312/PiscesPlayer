package com.pisces312.piscesplayer.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.analysis.AnalysisVersion
import com.pisces312.piscesplayer.data.analysis.AnalysisVersions
import java.text.DateFormat
import java.util.Date

@Composable
internal fun AnalysisVersion<*>.displayName(): String {
    val date = remember(createdAt) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(Date(createdAt))
    }
    return name.ifBlank { date }
}

@Composable
internal fun <T> AnalysisVersionsDialog(
    versions: AnalysisVersions<T>,
    details: @Composable (T) -> String,
    onDismiss: () -> Unit,
    onChange: ((AnalysisVersions<T>) -> AnalysisVersions<T>) -> Unit,
    inSheet: Boolean = false,
) {
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val rename = versions.entries.firstOrNull { it.id == renaming }
    val delete = versions.entries.firstOrNull { it.id == deleting }
    when {
        rename != null -> AnalysisVersionNameDialog(
            title = R.string.score_version_rename,
            initialName = rename.name,
            onDismiss = { renaming = null },
            onSave = { name ->
                onChange { it.rename(rename.id, name) }
                onDismiss()
            },
        )
        delete != null -> AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.score_version_delete)) },
            text = { Text(stringResource(R.string.score_version_delete_message, delete.displayName())) },
            confirmButton = {
                TextButton(onClick = {
                    onChange { it.delete(delete.id) }
                    onDismiss()
                }) { Text(stringResource(R.string.score_version_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.stem_cancel)) } },
        )
        else -> {
            val list: @Composable () -> Unit = {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(versions.entries, key = { it.id }) { version ->
                        Column {
                            Text(version.displayName(), style = MaterialTheme.typography.titleSmall)
                            Text(details(version.result), style = MaterialTheme.typography.bodySmall)
                            FlowRow {
                                if (versions.activeId == version.id) {
                                    TextButton(enabled = false, onClick = {}) {
                                        Text(stringResource(R.string.score_version_current))
                                    }
                                } else {
                                    TextButton(onClick = {
                                        onChange { it.select(version.id) }
                                        onDismiss()
                                    }) { Text(stringResource(R.string.score_version_select)) }
                                }
                                TextButton(onClick = { renaming = version.id }) {
                                    Text(stringResource(R.string.score_version_rename))
                                }
                                TextButton(onClick = { deleting = version.id }) {
                                    Text(stringResource(R.string.score_version_delete))
                                }
                            }
                        }
                    }
                }
            }
            if (inSheet) list() else AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.score_versions)) },
                text = list,
                confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.score_version_close)) } },
            )
        }
    }
}

@Composable
internal fun AnalysisVersionNameDialog(
    title: Int,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    initialName: String = "",
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(80) },
                label = { Text(stringResource(R.string.score_version_name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.trim()) }) { Text(stringResource(R.string.chord_progression_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.stem_cancel)) } },
    )
}
