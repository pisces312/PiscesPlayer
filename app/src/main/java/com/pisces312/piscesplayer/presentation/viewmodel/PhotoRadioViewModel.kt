package com.pisces312.piscesplayer.presentation.viewmodel

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.ai.AiHandler
import com.pisces312.piscesplayer.data.ai.AiLibrarySampleMode
import com.pisces312.piscesplayer.data.ai.AiPlaylistGenerator
import com.pisces312.piscesplayer.data.ai.photo.PhotoPlaylistComposer
import com.pisces312.piscesplayer.data.ai.photo.PhotoVision
import com.pisces312.piscesplayer.data.ai.photo.PhotoVisionAnalyzer
import com.pisces312.piscesplayer.data.ai.photo.PhotoVisionPrompt
import com.pisces312.piscesplayer.data.ai.photo.VisionModelNotConfigured
import com.pisces312.piscesplayer.data.ai.photo.isVisionUnsupported
import com.pisces312.piscesplayer.data.ai.provider.AiErrorKind
import com.pisces312.piscesplayer.data.ai.provider.AiProviderException
import com.pisces312.piscesplayer.data.ai.serendipity.CityCatalog
import com.pisces312.piscesplayer.data.model.Song
import com.pisces312.piscesplayer.data.photo.PhotoImagePreparer
import com.pisces312.piscesplayer.data.photo.PhotoPalette
import com.pisces312.piscesplayer.data.photo.PreparedPhoto
import com.pisces312.piscesplayer.data.preferences.AiPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the screen is doing right now; one value keeps the UI from drifting out of sync. */
enum class PhotoRadioPhase {
    /** No photo yet. */
    EMPTY,
    /** Decoding / rotating / reading EXIF. */
    PREPARING,
    /** Photo ready, waiting for the user's tap. */
    READY,
    /** Vision request and/or playlist generation in flight. */
    WORKING,
    /** Playlist on screen. */
    RESULT
}

data class PhotoRadioUiState(
        val visionModel: String = "",
        /** False until the notice about what leaves the device has been accepted. */
        val consentHandled: Boolean = false,
        val phase: PhotoRadioPhase = PhotoRadioPhase.EMPTY,
        val photoUri: Uri? = null,
        val palette: PhotoPalette? = null,
        val capturedAtMillis: Long? = null,
        val hasLocation: Boolean = false,
        /** Localized "黄浦区 · 上海"; null when GPS is missing or outside the bundled list. */
        val placeLabel: String? = null,
        val placePromptName: String? = null,
        /** True when the user opted into sending the original file. */
        val sendOriginal: Boolean = false,
        /** Set when the original was too large and had to be re-encoded at 2048 px. */
        val originalDowngraded: Boolean = false,
        val vision: PhotoVision? = null,
        val songs: List<Song> = emptyList(),
        @StringRes val errorRes: Int? = null,
        /** The provider refused the image: the screen explains which setting to change. */
        val visionUnsupported: Boolean = false
) {
    val hasPhoto: Boolean
        get() = photoUri != null && phase != PhotoRadioPhase.EMPTY

    val isWorking: Boolean
        get() = phase == PhotoRadioPhase.WORKING
}

/**
 * State machine for Photo Radio: pick → read locally → analyse → generate.
 *
 * Two properties matter more than the happy path:
 *
 * - leaving the screen cancels the request, so a dismissed photo never keeps paying for tokens;
 * - the stage-1 reading is kept for the current photo, so "换一批" only pays for stage 2.
 */
@HiltViewModel
class PhotoRadioViewModel
@Inject
constructor(
        @ApplicationContext private val context: Context,
        private val preparer: PhotoImagePreparer,
        private val cityCatalog: CityCatalog,
        private val analyzer: PhotoVisionAnalyzer,
        private val generator: AiPlaylistGenerator,
        private val preferences: AiPreferencesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(PhotoRadioUiState())
    val uiState: StateFlow<PhotoRadioUiState> = _uiState.asStateFlow()

    private var workJob: Job? = null

    /** Kept for the whole session with this photo: it is also the playlist cover source. */
    private var prepared: PreparedPhoto? = null

    init {
        // Collected rather than read once: the user commonly leaves for AI settings to fill in
        // the vision model and comes straight back, and the screen must unblock itself then.
        viewModelScope.launch {
            preferences.providerFlow
                    .flatMapLatest { provider -> preferences.getVisionModel(provider) }
                    .collect { model -> _uiState.update { it.copy(visionModel = model) } }
        }
        viewModelScope.launch {
            preferences.photoRadioConsent.collect { accepted ->
                _uiState.update { it.copy(consentHandled = accepted) }
            }
        }
    }

    fun acceptConsent() {
        viewModelScope.launch {
            preferences.setPhotoRadioConsent(true)
            _uiState.value = _uiState.value.copy(consentHandled = true)
        }
    }

    /** Local path used as the playlist cover; null until a photo is prepared. */
    fun preparedCoverPath(): String? = prepared?.file?.absolutePath

    fun setSendOriginal(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(sendOriginal = enabled, originalDowngraded = false)
    }

    /** Reads the picked photo: EXIF, place name, palette, compressed copy. */
    fun onPhotoSelected(uri: Uri) {
        workJob?.cancel()
        workJob =
                viewModelScope.launch {
                    _uiState.value =
                            _uiState.value.copy(
                                    phase = PhotoRadioPhase.PREPARING,
                                    photoUri = uri,
                                    errorRes = null,
                                    visionUnsupported = false,
                                    vision = null,
                                    songs = emptyList(),
                                    originalDowngraded = false
                            )
                    val ready =
                            runCatching { preparer.prepare(uri) }
                                    .getOrNull()
                    if (ready == null) {
                        prepared = null
                        _uiState.value =
                                _uiState.value.copy(
                                        phase = PhotoRadioPhase.EMPTY,
                                        photoUri = null,
                                        errorRes = R.string.photo_radio_error_decode
                                )
                        return@launch
                    }
                    prepared = ready
                    val city =
                            if (ready.exif.hasLocation) {
                                cityCatalog.nearest(ready.exif.latitude!!, ready.exif.longitude!!)
                            } else null
                    _uiState.value =
                            _uiState.value.copy(
                                    phase = PhotoRadioPhase.READY,
                                    palette = ready.palette,
                                    capturedAtMillis = ready.exif.capturedAtMillis,
                                    hasLocation = ready.exif.hasLocation,
                                    placeLabel = city?.label,
                                    placePromptName = city?.promptName,
                                    errorRes = null
                            )
                }
    }

    /** Drops the current photo; an already generated playlist stays on screen until reset. */
    fun clearPhoto() {
        workJob?.cancel()
        prepared = null
        _uiState.value =
                PhotoRadioUiState(
                        visionModel = _uiState.value.visionModel,
                        consentHandled = _uiState.value.consentHandled
                )
    }

    /**
     * Stage 1 (once per photo) followed by stage 2.
     *
     * Calling this again for the same photo reuses the stored reading, which is exactly what
     * "换一批" needs: one new playlist, no second image request.
     */
    fun generate(maxLength: Int = DEFAULT_PHOTO_PLAYLIST_LENGTH) {
        val state = _uiState.value
        val uri = state.photoUri ?: return
        val palette = state.palette ?: return
        val ready = prepared ?: return
        if (state.visionModel.isBlank()) {
            _uiState.value = state.copy(visionUnsupported = true, errorRes = null)
            return
        }
        workJob?.cancel()
        workJob =
                viewModelScope.launch {
                    _uiState.value =
                            _uiState.value.copy(
                                    phase = PhotoRadioPhase.WORKING,
                                    errorRes = null,
                                    visionUnsupported = false
                            )
                    val vision =
                            try {
                                state.vision
                                        ?: run {
                                            val payload =
                                                    preparer.uploadPayload(
                                                            uri = uri,
                                                            prepared = ready,
                                                            sendOriginal = state.sendOriginal
                                                    )
                                                            ?: run {
                                                                fail(R.string.photo_radio_error_decode)
                                                                return@launch
                                                            }
                                            if (state.sendOriginal && !payload.isOriginal) {
                                                _uiState.value =
                                                        _uiState.value.copy(originalDowngraded = true)
                                            }
                                            analyzer.analyze(
                                                    payload = payload,
                                                    placePromptName = state.placePromptName,
                                                    capturedAtMillis = state.capturedAtMillis,
                                                    palette = palette
                                            )
                                        }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (error: Throwable) {
                                failWith(error)
                                return@launch
                            }

                    val description =
                            PhotoPlaylistComposer.describe(
                                    vision = vision,
                                    placePromptName = _uiState.value.placePromptName,
                                    capturedAtMillis = _uiState.value.capturedAtMillis,
                                    palette = palette
                            )
                    val songs =
                            try {
                                generator.generate(
                                        description = description,
                                        maxLength = maxLength,
                                        sampleMode = AiLibrarySampleMode.RANDOM,
                                        sampleSize = preferences.getSerendipitySampleSize().first(),
                                        promptType = AiHandler.PROMPT_TYPE_PHOTO_PLAYLIST,
                                        useCache = false
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (error: Throwable) {
                                failWith(error)
                                return@launch
                            }

                    _uiState.value =
                            _uiState.value.copy(
                                    phase = PhotoRadioPhase.RESULT,
                                    vision = vision,
                                    songs = songs,
                                    errorRes =
                                            if (songs.isEmpty()) R.string.photo_radio_error_no_match
                                            else null
                            )
                }
    }

    /** Default playlist name for the current result, e.g. `照片点歌 · 黄浦区 · 2025-11-14`. */
    fun playlistName(prefix: String): String {
        val state = _uiState.value
        val date =
                state.capturedAtMillis?.let { PhotoVisionPrompt.formatCaptureTime(it).substringBefore(' ') }
                        ?: PhotoPlaylistComposer.todayLabel(System.currentTimeMillis())
        return PhotoPlaylistComposer.playlistName(prefix, state.placeLabel, date)
    }

    /** The text stored with the playlist: the reading, never the image or the coordinates. */
    fun promptForPlaylist(): String {
        val vision = _uiState.value.vision ?: return ""
        return listOf(vision.summaryZh, vision.promptEn)
                .filter { it.isNotBlank() }
                .joinToString("\n")
    }

    private fun fail(@StringRes res: Int) {
        _uiState.value = _uiState.value.copy(phase = PhotoRadioPhase.READY, errorRes = res)
    }

    private fun failWith(error: Throwable) {
        val unsupported = isVisionUnsupported(error) || error is VisionModelNotConfigured
        _uiState.value =
                _uiState.value.copy(
                        phase = PhotoRadioPhase.READY,
                        visionUnsupported = unsupported,
                        errorRes = if (unsupported) null else mapError(error)
                )
    }

    @StringRes
    private fun mapError(error: Throwable): Int =
            when ((error as? AiProviderException)?.kind) {
                AiErrorKind.UNAUTHORIZED -> R.string.ai_error_unauthorized
                AiErrorKind.QUOTA_EXCEEDED -> R.string.ai_error_quota
                AiErrorKind.MODEL_NOT_FOUND -> R.string.ai_error_model_not_found
                AiErrorKind.RATE_LIMITED -> R.string.ai_error_rate_limited
                AiErrorKind.SERVER -> R.string.ai_error_server
                AiErrorKind.NETWORK -> R.string.ai_error_network
                AiErrorKind.RESPONSE_PARSE -> R.string.ai_error_parse
                else -> R.string.ai_error_unknown
            }

    companion object {
        /** Ten, not fifteen: a photo's description is broader, so a shorter list hits more often. */
        const val DEFAULT_PHOTO_PLAYLIST_LENGTH = 10
    }
}
