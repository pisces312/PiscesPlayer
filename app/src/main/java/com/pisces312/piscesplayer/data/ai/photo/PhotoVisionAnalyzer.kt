package com.pisces312.piscesplayer.data.ai.photo

import com.pisces312.piscesplayer.data.ai.AiHandler
import com.pisces312.piscesplayer.data.ai.provider.AiProviderException
import com.pisces312.piscesplayer.data.photo.PhotoPalette
import com.pisces312.piscesplayer.data.photo.UploadPayload
import com.pisces312.piscesplayer.data.preferences.AiPreferencesRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Stage 1 of Photo Radio: one photo in, one short reading out.
 *
 * The vision model is required, not optional: with no model configured this refuses to send
 * anything, which is what "block when the model cannot read images" means at this layer. The
 * screen blocks earlier, on the entry point, so this is the second line of defence.
 */
@Singleton
class PhotoVisionAnalyzer
@Inject
constructor(
        private val handler: AiHandler,
        private val preferences: AiPreferencesRepository
) {

    /** The configured vision model, or blank when the user never set one. */
    suspend fun visionModel(): String {
        val provider = preferences.getProvider()
        return preferences.getVisionModel(provider).first()
    }

    /**
     * Sends [payload] with the local facts attached and parses the answer.
     *
     * @throws VisionModelNotConfigured when the user has not picked a vision model, so nothing is
     *   ever sent to a model that would reject it.
     */
    suspend fun analyze(
            payload: UploadPayload,
            placePromptName: String?,
            capturedAtMillis: Long?,
            palette: PhotoPalette
    ): PhotoVision {
        val model = visionModel()
        if (model.isBlank()) throw VisionModelNotConfigured()
        val raw =
                handler.generateVision(
                        model = model,
                        systemPrompt = PhotoVisionPrompt.systemPrompt(),
                        userPrompt =
                                PhotoVisionPrompt.userPrompt(
                                        placePromptName = placePromptName,
                                        capturedAtMillis = capturedAtMillis,
                                        palette = palette
                                ),
                        imageDataUrl = payload.dataUrl,
                        imageLabel = payload.logLabel
                )
        return PhotoVisionPrompt.parse(raw)
    }
}

/**
 * Raised when Photo Radio is reached without a vision model configured.
 *
 * Its own type, not a generic `check()` failure: the screen has to tell this apart from a network
 * error, because the fix is a setting, not a retry.
 */
class VisionModelNotConfigured : IllegalStateException("Vision model is not configured")

/**
 * True when the provider rejected the request because the model cannot take images.
 *
 * Providers disagree on both the status and the wording — 400 with "does not support image", 422
 * with "invalid content type", 415 plainly — so this looks for the shape of the complaint rather
 * than a single string. Everything else keeps its normal error mapping.
 */
fun isVisionUnsupported(error: Throwable): Boolean {
    val providerError = error as? AiProviderException ?: return false
    if (providerError.statusCode !in VISION_REJECTION_STATUS) return false
    val text = providerError.message?.lowercase() ?: return false
    return VISION_HINTS.any { it in text }
}

private val VISION_REJECTION_STATUS = setOf(400, 415, 422)

private val VISION_HINTS = listOf("image", "vision", "multimodal", "modality", "content type")
