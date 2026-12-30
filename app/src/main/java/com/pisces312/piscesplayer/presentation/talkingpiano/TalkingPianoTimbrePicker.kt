package com.pisces312.piscesplayer.presentation.talkingpiano

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.talkingpiano.TalkingPianoTimbre
import java.util.Locale

@Composable
internal fun TalkingPianoTimbrePicker(
    current: TalkingPianoTimbre,
    onDismiss: () -> Unit,
    onSelect: (TalkingPianoTimbre) -> Unit,
) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val listState = remember(showAll) { LazyListState() }
    LaunchedEffect(query, listState) {
        listState.scrollToItem(0)
    }
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val names = stringArrayResource(R.array.talking_piano_timbre_names)
    val families = stringArrayResource(R.array.talking_piano_timbre_families)
    val sine = stringResource(R.string.talking_piano_timbre_sine)
    val common = TalkingPianoTimbre.common
    val quick = if (current in common) common else listOf(current) + common

    val searchNames = if (showAll) {
        remember(context, configuration) {
            listOf(Locale.ENGLISH, Locale.SIMPLIFIED_CHINESE).map { locale ->
                val config = Configuration(configuration).apply { setLocale(locale) }
                context.createConfigurationContext(config).resources.getStringArray(R.array.talking_piano_timbre_names)
            }
        }
    } else {
        emptyList()
    }
    val terms = query.trim().split(' ').filter { it.isNotEmpty() }
    val instruments = if (showAll) TalkingPianoTimbre.instruments.filter { timbre ->
        val program = checkNotNull(timbre.program)
        val aliases = if (program == 0) "三角钢琴 acoustic grand" else ""
        val text = searchNames.joinToString(" ") { it[program] } + " " + aliases
        terms.all { text.contains(it, ignoreCase = true) }
    }.groupBy { checkNotNull(it.program) / 8 } else emptyMap()
    val showSine = showAll && terms.all { "$sine 正弦波 sine wave".contains(it, ignoreCase = true) }
    val back = {
        if (showAll) {
            showAll = false
            query = ""
        } else {
            onDismiss()
        }
    }

    Dialog(onDismissRequest = back) {
        Surface(
            Modifier.fillMaxWidth().heightIn(max = configuration.screenHeightDp.dp * 0.85f),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(vertical = 8.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showAll) {
                        IconButton(onClick = back) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.talking_piano_timbre_common))
                        }
                    }
                    Text(
                        stringResource(if (showAll) R.string.talking_piano_timbre_all else R.string.talking_piano_timbre_common),
                        Modifier.padding(horizontal = 8.dp),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                if (showAll) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        placeholder = { Text(stringResource(R.string.talking_piano_timbre_search)) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        singleLine = true,
                    )
                }
                LazyColumn(Modifier.weight(1f, fill = false), state = listState) {
                    if (showAll) {
                        if (showSine) item(TalkingPianoTimbre.SINE.id) {
                            TimbreItem(sine, current == TalkingPianoTimbre.SINE) { onSelect(TalkingPianoTimbre.SINE) }
                        }
                        for ((family, entries) in instruments) {
                            item("family:$family") {
                                Text(
                                    families[family],
                                    Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            items(entries, key = { it.id }) { timbre ->
                                TimbreItem(names[checkNotNull(timbre.program)], current == timbre) { onSelect(timbre) }
                            }
                        }
                        if (instruments.isEmpty() && !showSine) item {
                            Text(
                                stringResource(R.string.talking_piano_timbre_no_results),
                                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        }
                    } else {
                        items(quick, key = { it.id }) { timbre ->
                            TimbreItem(timbre.program?.let(names::get) ?: sine, current == timbre) { onSelect(timbre) }
                        }
                        item {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.talking_piano_timbre_all)) },
                                onClick = { showAll = true },
                                trailingIcon = { Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimbreItem(name: String, isCurrent: Boolean, onSelect: () -> Unit) {
    DropdownMenuItem(
        text = { Text(name) },
        onClick = onSelect,
        modifier = Modifier.semantics { selected = isCurrent },
        trailingIcon = if (isCurrent) {
            { Icon(Icons.Rounded.Check, contentDescription = null) }
        } else null,
    )
}
