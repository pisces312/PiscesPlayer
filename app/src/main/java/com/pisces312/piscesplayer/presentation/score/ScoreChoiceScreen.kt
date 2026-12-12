package com.pisces312.piscesplayer.presentation.score

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScoreChoiceScreen(
    onBack: () -> Unit,
    onMelody: () -> Unit,
    onOriginal: (piano: Boolean) -> Unit,
) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.score_choice_title)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.chord_progression_back))
                }
            },
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Text(
                stringResource(R.string.score_choice_general),
                Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            ScoreChoiceItem(R.string.score_choice_melody, R.string.score_choice_melody_summary,
                Icons.Rounded.LibraryMusic, onMelody)
            ScoreChoiceItem(R.string.score_choice_original, R.string.score_choice_original_summary,
                Icons.Rounded.GraphicEq) { onOriginal(false) }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            ScoreChoiceItem(R.string.piano_solo, R.string.score_choice_piano_summary,
                Icons.Rounded.Piano) { onOriginal(true) }
        }
    }
}

@Composable
private fun ScoreChoiceItem(title: Int, summary: Int, icon: ImageVector, onClick: () -> Unit) {
    ListItem(
        supportingContent = { Text(stringResource(summary)) },
        leadingContent = { Icon(icon, contentDescription = null) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    ) { Text(stringResource(title)) }
}
