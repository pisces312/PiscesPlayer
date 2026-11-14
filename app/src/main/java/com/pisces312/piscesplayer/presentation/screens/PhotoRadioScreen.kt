package com.pisces312.piscesplayer.presentation.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.photo.PhotoPalette
import com.pisces312.piscesplayer.presentation.components.MiniPlayerBottomSpacer
import com.pisces312.piscesplayer.presentation.components.MiniPlayerHeight
import com.pisces312.piscesplayer.presentation.viewmodel.PhotoRadioPhase
import com.pisces312.piscesplayer.presentation.viewmodel.PhotoRadioUiState
import com.pisces312.piscesplayer.presentation.viewmodel.PhotoRadioViewModel
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import com.pisces312.piscesplayer.presentation.viewmodel.PlaylistViewModel
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Photo Radio: pick a photo, read it locally, let the vision model describe it, then let the
 * library pick ten songs.
 *
 * The screen keeps one rule visible throughout: the photo is the input, never the product. What
 * gets uploaded, when, and with which metadata is stated in-place instead of hidden in settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoRadioScreen(
        playerViewModel: PlayerViewModel,
        playlistViewModel: PlaylistViewModel,
        onBack: () -> Unit,
        onOpenAiSettings: () -> Unit,
        viewModel: PhotoRadioViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    val galleryLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                if (uri != null) viewModel.onPhotoSelected(uri)
            }

    // The camera app writes into our cache through the existing FileProvider; no CAMERA
    // permission is requested because the capture itself happens in the system camera.
    val cameraLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
                val uri = pendingCameraUri
                if (saved && uri != null) viewModel.onPhotoSelected(uri) else pendingCameraUri = null
            }

    fun takePhoto() {
        val dir = File(context.cacheDir, "photo_radio").apply { mkdirs() }
        val file = dir.resolve("IMG_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        pendingCameraUri = uri
        runCatching { cameraLauncher.launch(uri) }
                .onFailure {
                    pendingCameraUri = null
                    Toast.makeText(
                                    context,
                                    context.getString(R.string.photo_radio_camera_unavailable),
                                    Toast.LENGTH_SHORT
                            )
                            .show()
                }
    }

    fun pickFromGallery() {
        galleryLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    fun playAll() {
        val songs = state.songs
        if (songs.isEmpty()) return
        playerViewModel.playSongs(
                songsToPlay = songs,
                startSong = songs.first(),
                queueName = context.getString(R.string.photo_radio_title)
        )
    }

    fun playFrom(song: Song) {
        val songs = state.songs
        if (songs.isEmpty()) return
        playerViewModel.playSongs(
                songsToPlay = songs,
                startSong = song,
                queueName = context.getString(R.string.photo_radio_title)
        )
    }

    fun savePlaylist() {
        val songs = state.songs
        if (songs.isEmpty()) return
        val name = viewModel.playlistName(context.getString(R.string.photo_radio_entry_title))
        val cover = viewModel.preparedCoverPath()?.let { "file://$it" }
        playlistViewModel.saveAiMix(
                name = name,
                songs = songs,
                prompt = viewModel.promptForPlaylist(),
                startPlayback = false,
                coverImageUri = cover
        )
        Toast.makeText(context, context.getString(R.string.photo_radio_saved, name), Toast.LENGTH_SHORT)
                .show()
    }

    // Consent is asked once, and only once a vision model exists: there is nothing to warn about
    // before the feature can actually send a photo.
    if (state.visionModel.isNotBlank() && !state.consentHandled) {
        AlertDialog(
                // Back or a tap outside means "not now": leaving is the safe default for a notice
                // about uploading a photo.
                onDismissRequest = onBack,
                title = { Text(stringResource(R.string.photo_radio_consent_title)) },
                text = { Text(stringResource(R.string.photo_radio_consent_body)) },
                confirmButton = {
                    TextButton(onClick = viewModel::acceptConsent) {
                        Text(stringResource(R.string.photo_radio_consent_accept))
                    }
                },
                dismissButton = {
                    TextButton(onClick = onBack) {
                        Text(stringResource(R.string.photo_radio_consent_cancel))
                    }
                }
        )
    }

    Scaffold(
            topBar = {
                TopAppBar(
                        title = { Text(stringResource(R.string.photo_radio_title)) },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = stringResource(R.string.auth_cd_back)
                                )
                            }
                        }
                )
            }
    ) { innerPadding ->
        val errorRes = state.errorRes
        LazyColumn(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentPadding =
                        PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 8.dp,
                                bottom = MiniPlayerHeight + MiniPlayerBottomSpacer + 16.dp
                        ),
                verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (state.visionModel.isBlank()) {
                item { VisionMissingCard(onOpenAiSettings = onOpenAiSettings) }
            }

            item {
                PhotoStage(
                        state = state,
                        onTakePhoto = ::takePhoto,
                        onPickPhoto = ::pickFromGallery
                )
            }

            if (state.hasPhoto) {
                item { MetadataCard(state) }
                item {
                    SendOriginalRow(
                            sendOriginal = state.sendOriginal,
                            onSendOriginalChange = viewModel::setSendOriginal,
                            downgraded = state.originalDowngraded,
                            enabled = !state.isWorking
                    )
                }
            }

            item {
                Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                            onClick = { viewModel.generate() },
                            enabled = state.hasPhoto && !state.isWorking && state.visionModel.isNotBlank(),
                            modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text(
                                text =
                                        stringResource(
                                                if (state.vision != null && state.phase == PhotoRadioPhase.RESULT)
                                                        R.string.photo_radio_again
                                                else R.string.photo_radio_generate
                                        )
                        )
                    }
                    if (state.hasPhoto) {
                        OutlinedButton(
                                onClick = viewModel::clearPhoto,
                                enabled = !state.isWorking,
                                modifier = Modifier.height(48.dp)
                        ) { Text(stringResource(R.string.photo_radio_change_photo)) }
                    }
                }
            }

            if (state.isWorking) {
                item {
                    Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                                text = stringResource(R.string.photo_radio_generating),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (state.visionUnsupported) {
                item {
                    Text(
                            text = stringResource(R.string.photo_radio_vision_unsupported),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            if (errorRes != null) {
                item {
                    Text(
                            text = stringResource(errorRes),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            state.vision?.let { vision ->
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                                text = stringResource(R.string.photo_radio_ai_impression),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                        )
                        Text(
                                text = vision.summaryZh,
                                style = MaterialTheme.typography.bodyMedium
                        )
                        if (vision.moodsZh.isNotEmpty()) {
                            Text(
                                    text = vision.moodsZh.joinToString("  ·  "),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                            )
                        }
                        // A place the model merely guessed is labelled as such; EXIF facts are
                        // shown in the metadata card above and are never mixed in here.
                        if (state.placeLabel == null && vision.locationGuessZh != null) {
                            Text(
                                    text =
                                            stringResource(
                                                    R.string.photo_radio_ai_guess,
                                                    vision.locationGuessZh
                                            ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (state.songs.isNotEmpty()) {
                item {
                    Text(
                            text =
                                    stringResource(
                                            R.string.photo_radio_result_title,
                                            state.songs.size
                                    ),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                    )
                }
                itemsIndexed(state.songs, key = { _, song -> song.id }) { index, song ->
                    SongRow(index = index, song = song, onClick = { playFrom(song) })
                }
                item {
                    Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(onClick = { playAll() }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.photo_radio_play_all))
                        }
                        OutlinedButton(onClick = { savePlaylist() }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.photo_radio_save))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoStage(
        state: PhotoRadioUiState,
        onTakePhoto: () -> Unit,
        onPickPhoto: () -> Unit
) {
    val paletteColor = state.palette?.let { Color(it.argb) } ?: MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
                modifier =
                        Modifier.fillMaxWidth()
                                .height(230.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(paletteColor.copy(alpha = 0.18f))
        ) {
            if (state.photoUri != null) {
                // Blurred copy behind, sharp copy in front: the photo's own colours become the
                // page's background without shipping a second bitmap.
                AsyncImage(
                        model = state.photoUri,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().blur(28.dp).alpha(0.55f)
                )
                AsyncImage(
                        model = state.photoUri,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier =
                                Modifier.fillMaxSize()
                                        .padding(14.dp)
                                        .clip(RoundedCornerShape(18.dp))
                )
            } else {
                Column(
                        modifier = Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                            imageVector = Icons.Rounded.PhotoCamera,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                            text = stringResource(R.string.photo_radio_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 12.dp)
                    )
                    Text(
                            text = stringResource(R.string.photo_radio_empty_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onTakePhoto, modifier = Modifier.weight(1f)) {
                Icon(
                        imageVector = Icons.Rounded.PhotoCamera,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                )
                Text(
                        text = stringResource(R.string.photo_radio_camera),
                        modifier = Modifier.padding(start = 8.dp)
                )
            }
            OutlinedButton(onClick = onPickPhoto, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.photo_radio_gallery))
            }
        }
    }
}

@Composable
private fun MetadataCard(state: PhotoRadioUiState) {
    Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                    text = stringResource(R.string.photo_radio_meta_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
            )
            state.capturedAtMillis?.let { millis ->
                Text(
                        text = stringResource(R.string.photo_radio_captured_at, formatDate(millis)),
                        style = MaterialTheme.typography.bodySmall
                )
            }
                    ?: Text(
                            text = stringResource(R.string.photo_radio_captured_unknown),
                            style = MaterialTheme.typography.bodySmall
                    )
            Text(
                    text =
                            when {
                                state.placeLabel != null ->
                                        stringResource(
                                                R.string.photo_radio_place_label,
                                                state.placeLabel
                                        )
                                state.hasLocation ->
                                        stringResource(R.string.photo_radio_place_unresolved)
                                else -> stringResource(R.string.photo_radio_place_unknown)
                            },
                    style = MaterialTheme.typography.bodySmall
            )
            state.palette?.let { palette ->
                Text(
                        text = stringResource(R.string.photo_radio_palette, paletteLabel(palette)),
                        style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun SendOriginalRow(
        sendOriginal: Boolean,
        onSendOriginalChange: (Boolean) -> Unit,
        downgraded: Boolean,
        enabled: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                        text = stringResource(R.string.photo_radio_send_original),
                        style = MaterialTheme.typography.bodyMedium
                )
                Text(
                        text = stringResource(R.string.photo_radio_send_original_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                    checked = sendOriginal,
                    onCheckedChange = onSendOriginalChange,
                    enabled = enabled
            )
        }
        if (downgraded) {
            Text(
                    text = stringResource(R.string.photo_radio_original_downgraded),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
            )
        }
    }
}

@Composable
private fun VisionMissingCard(onOpenAiSettings: () -> Unit) {
    Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                    text = stringResource(R.string.photo_radio_vision_missing_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
            )
            Text(
                    text = stringResource(R.string.photo_radio_vision_missing_body),
                    style = MaterialTheme.typography.bodyMedium
            )
            TextButton(onClick = onOpenAiSettings) {
                Text(stringResource(R.string.photo_radio_vision_missing_action))
            }
        }
    }
}

@Composable
private fun SongRow(index: Int, song: Song, onClick: () -> Unit) {
    Column {
        Row(
                modifier =
                        Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onClick)
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                    text = (index + 1).toString().padStart(2, '0'),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                        text = song.title,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                )
                Text(
                        text = song.displayArtist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                    text = formatDuration(song.duration),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
    }
}

@Composable
private fun paletteLabel(palette: PhotoPalette): String =
        listOf(
                        when (palette.temperature) {
                            com.pisces312.piscesplayer.data.photo.PaletteTemperature.WARM ->
                                    stringResource(R.string.photo_radio_palette_warm)
                            com.pisces312.piscesplayer.data.photo.PaletteTemperature.COOL ->
                                    stringResource(R.string.photo_radio_palette_cool)
                            else -> stringResource(R.string.photo_radio_palette_neutral)
                        },
                        when (palette.brightness) {
                            com.pisces312.piscesplayer.data.photo.PaletteBrightness.BRIGHT ->
                                    stringResource(R.string.photo_radio_palette_bright)
                            com.pisces312.piscesplayer.data.photo.PaletteBrightness.DIM ->
                                    stringResource(R.string.photo_radio_palette_dim)
                            else -> stringResource(R.string.photo_radio_palette_balanced)
                        },
                        when (palette.saturation) {
                            com.pisces312.piscesplayer.data.photo.PaletteSaturation.VIVID ->
                                    stringResource(R.string.photo_radio_palette_vivid)
                            com.pisces312.piscesplayer.data.photo.PaletteSaturation.MUTED ->
                                    stringResource(R.string.photo_radio_palette_muted)
                            else -> stringResource(R.string.photo_radio_palette_moderate)
                        }
                )
                .joinToString(" · ")

private fun formatDate(millis: Long): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                .format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

private fun formatDuration(millis: Long): String {
    val totalSeconds = millis / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
