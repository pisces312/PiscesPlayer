package com.pisces312.piscesplayer.presentation.voice

import android.Manifest
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.preferences.UserPreferencesRepository
import com.pisces312.piscesplayer.data.voice.VOICE_COMMAND_WINDOW_MS
import com.pisces312.piscesplayer.data.voice.VOICE_CUE_SETTLE_MS
import com.pisces312.piscesplayer.data.voice.VOICE_DEFAULT_COMMAND_THRESHOLD
import com.pisces312.piscesplayer.data.voice.VOICE_DEFAULT_WAKE_THRESHOLD
import com.pisces312.piscesplayer.data.voice.VOICE_ZERO_LEVELS
import com.pisces312.piscesplayer.data.voice.VoiceCapture
import com.pisces312.piscesplayer.data.voice.VoiceCommand
import com.pisces312.piscesplayer.data.voice.VoiceCuePlayer
import com.pisces312.piscesplayer.data.voice.VoiceModel
import com.pisces312.piscesplayer.data.voice.VoiceWakePhrase
import com.pisces312.piscesplayer.data.voice.voiceCueLeadInMs
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

internal enum class VoiceStatus { OFF, PREPARING, STANDBY, COMMAND, UNAVAILABLE }
internal enum class VoiceDownloadStatus { OFFER, DOWNLOADING, FAILED }
internal enum class VoiceOverlayStage { CUE, LISTENING, CONFIRMED, TIMEOUT }

internal data class VoiceOverlayState(
    val visible: Boolean = false,
    val turnId: Long = 0L,
    val stage: VoiceOverlayStage = VoiceOverlayStage.CUE,
    val command: VoiceCommand? = null,
    val wasPlaying: Boolean = false,
    val commandWindowMs: Long = VOICE_COMMAND_WINDOW_MS,
    val levels: List<Float> = VOICE_ZERO_LEVELS,
)

internal data class VoiceAssistantState(
    val enabled: Boolean = false,
    val wakePhrase: String = VoiceWakePhrase.DEFAULT,
    val cueSoundEnabled: Boolean = true,
    val wakeThreshold: Float = VOICE_DEFAULT_WAKE_THRESHOLD,
    val commandThreshold: Float = VOICE_DEFAULT_COMMAND_THRESHOLD,
    val commandWindowMs: Long = VOICE_COMMAND_WINDOW_MS,
    val installed: Boolean = false,
    val status: VoiceStatus = VoiceStatus.OFF,
    val download: VoiceDownloadStatus? = null,
    val progress: Float = 0f,
    val showCommandsGuide: Boolean = false,
) {
    val keepAwake get() = status == VoiceStatus.STANDBY || status == VoiceStatus.COMMAND
}

private data class VoiceTuningSnapshot(
    val wakeThreshold: Float,
    val commandThreshold: Float,
    val windowMs: Int,
)

private data class VoicePreferenceInput(
    val enabled: Boolean,
    val phrase: String,
    val cueSound: Boolean,
    val tuning: VoiceTuningSnapshot,
)

/** Main-activity owner of the foreground microphone and the single pending command window. */
internal class VoiceAssistantController(
    private val activity: ComponentActivity,
    private val preferences: UserPreferencesRepository,
    private val model: VoiceModel,
    private val player: PlayerViewModel,
) {
    private val scope = activity.lifecycleScope
    private val capture = VoiceCapture(activity.applicationContext, scope)
    private val cuePlayer = VoiceCuePlayer(activity.applicationContext)
    private val power = activity.getSystemService(PowerManager::class.java)
    private val keyguard = activity.getSystemService(KeyguardManager::class.java)
    private val mutableState = MutableStateFlow(VoiceAssistantState(installed = model.isInstalled()))
    val state = mutableState.asStateFlow()
    private val mutableOverlay = MutableStateFlow(VoiceOverlayState())
    val overlay: StateFlow<VoiceOverlayState> = combine(mutableOverlay, capture.commandLevels) { current, levels ->
        current.copy(levels = if (current.visible && current.stage == VoiceOverlayStage.LISTENING) levels else VOICE_ZERO_LEVELS)
    }.stateIn(scope, SharingStarted.Eagerly, VoiceOverlayState())

    private var foreground = false
    private var normalPage = false
    private var recording = false
    private var captureFailed = false
    private var permissionRequested = false
    private var pendingCommandsGuide = false
    private var downloadJob: Job? = null
    private var turnJob: Job? = null
    private var feedbackJob: Job? = null
    private var turn: Long? = null
    private var turnWasPlaying = false
    private var commandDeadline = 0L

    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!state.value.enabled) return@registerForActivityResult
        if (granted) refresh() else {
            player.sendToast(activity.getString(R.string.voice_microphone_required))
            setEnabled(false)
        }
    }

    init {
        scope.launch {
            val tuningFlow = combine(
                preferences.offlineVoiceWakeThresholdFlow,
                preferences.offlineVoiceCommandThresholdFlow,
                preferences.offlineVoiceWindowMsFlow,
            ) { wakeThr, cmdThr, windowMs -> VoiceTuningSnapshot(wakeThr, cmdThr, windowMs) }
            combine(
                preferences.offlineVoiceAssistantFlow,
                preferences.offlineWakePhraseFlow,
                preferences.offlineVoiceCueSoundFlow,
                tuningFlow,
            ) { enabled, phrase, cueSound, tuning -> VoicePreferenceInput(enabled, phrase, cueSound, tuning) }
                .collect { (enabled, phrase, cueSound, tuning) ->
                    val (wakeThr, cmdThr, windowMs) = tuning
                    val thresholdsChanged = state.value.wakeThreshold != wakeThr || state.value.commandThreshold != cmdThr
                    if (state.value.wakePhrase != phrase) {
                        stopCapture()
                        captureFailed = false
                    }
                    capture.updateThresholds(wakeThr, cmdThr)
                    mutableState.update {
                        it.copy(
                            wakePhrase = phrase,
                            cueSoundEnabled = cueSound,
                            wakeThreshold = wakeThr,
                            commandThreshold = cmdThr,
                            commandWindowMs = windowMs.toLong(),
                        )
                    }
                    if (thresholdsChanged) capture.refreshActiveStream()
                    if (state.value.enabled != enabled) updateEnabled(enabled) else refresh()
                }
        }
        scope.launch {
            player.voiceTurnInvalidated.collect {
                // External transport/focus action already invalidated the engine turn; close UI and mic window.
                if (turn != null) endTurn(command = null, restore = false, silent = true)
            }
        }
    }

    fun setForeground(value: Boolean) {
        foreground = value
        if (value) captureFailed = false
        refresh()
    }

    fun setNormalPage(value: Boolean) {
        normalPage = value
        if (!value) endTurn(command = null, restore = false, silent = true)
        refresh()
    }

    fun toggle() {
        val current = state.value
        if (current.status == VoiceStatus.UNAVAILABLE && captureFailed) {
            captureFailed = false
            pendingCommandsGuide = true
            refresh()
        } else {
            pendingCommandsGuide = !current.enabled
            setEnabled(!current.enabled)
        }
    }

    fun dismissCommandsGuide() {
        pendingCommandsGuide = false
        mutableState.update { it.copy(showCommandsGuide = false) }
    }

    fun cancelTurn() {
        feedbackJob?.cancel()
        feedbackJob = null
        endTurn(command = null, restore = true, silent = true)
    }

    fun cancelDownload() = setEnabled(false)

    fun download() {
        if (downloadJob?.isActive == true || !state.value.enabled) return
        mutableState.update { it.copy(download = VoiceDownloadStatus.DOWNLOADING, progress = 0f) }
        downloadJob = scope.launch {
            try {
                model.download { percentage ->
                    mutableState.update { if (it.download == VoiceDownloadStatus.DOWNLOADING) it.copy(progress = percentage) else it }
                }
                mutableState.update { it.copy(installed = true, download = null) }
                if (isInteractive()) refresh() else setEnabled(false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Voice model download failed")
                mutableState.update { it.copy(download = VoiceDownloadStatus.FAILED) }
            }
        }
    }

    fun deleteModel() {
        setEnabled(false)
        mutableState.update { it.copy(installed = false) }
        scope.launch {
            capture.awaitStopped()
            model.delete()
            mutableState.update { it.copy(installed = model.isInstalled()) }
            refresh()
        }
    }

    fun release() {
        stopCapture()
        cuePlayer.release()
    }

    fun refresh() {
        val current = state.value
        if (!current.enabled || !normalPage || !isInteractive()) {
            stopCapture()
            status(if (current.enabled) VoiceStatus.UNAVAILABLE else VoiceStatus.OFF)
            return
        }
        if (!current.installed) {
            stopCapture()
            status(VoiceStatus.PREPARING)
            if (current.download == null) mutableState.update { it.copy(download = VoiceDownloadStatus.OFFER) }
            return
        }
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopCapture()
            status(VoiceStatus.UNAVAILABLE)
            if (!permissionRequested) {
                permissionRequested = true
                permission.launch(Manifest.permission.RECORD_AUDIO)
            }
            return
        }
        if (recording || captureFailed) return
        status(VoiceStatus.PREPARING)
        recording = true
        capture.start(
            model.directory,
            current.wakePhrase,
            wakeThreshold = current.wakeThreshold,
            commandThreshold = current.commandThreshold,
            onReady = ::onCaptureReady,
            onWake = ::wake,
            onCommand = { endTurn(command = it, restore = true, silent = false) },
            onInputUnavailable = { blocked ->
                if (blocked) endTurn(command = null, restore = false, silent = true)
                capture.awaitWake()
                status(if (blocked) VoiceStatus.UNAVAILABLE else VoiceStatus.STANDBY)
            },
            onFailure = {
                captureFailed = true
                stopCapture()
                status(VoiceStatus.UNAVAILABLE)
                player.sendToast(activity.getString(R.string.voice_unavailable))
            },
        )
    }

    private fun onCaptureReady() {
        status(VoiceStatus.STANDBY)
        // Show the command cheat-sheet only once capture is genuinely listening, never stacked
        // on top of the model-download prompt or the system microphone permission dialog.
        if (pendingCommandsGuide && state.value.enabled && isInteractive() && normalPage) {
            pendingCommandsGuide = false
            mutableState.update { it.copy(showCommandsGuide = true) }
        }
    }

    private fun isInteractive() = foreground && power.isInteractive && !keyguard.isKeyguardLocked

    private fun setEnabled(enabled: Boolean) {
        updateEnabled(enabled)
        scope.launch { preferences.setOfflineVoiceAssistant(enabled) }
    }

    private fun updateEnabled(enabled: Boolean) {
        if (enabled == state.value.enabled) return
        if (!enabled) {
            pendingCommandsGuide = false
            downloadJob?.cancel()
            permissionRequested = false
        }
        captureFailed = false
        mutableState.update {
            it.copy(
                enabled = enabled,
                download = it.download.takeIf { enabled },
                showCommandsGuide = if (enabled) it.showCommandsGuide else false,
            )
        }
        refresh()
    }

    private fun wake() {
        if (state.value.status != VoiceStatus.STANDBY || !isInteractive() || turn != null) {
            if (turn == null) capture.awaitWake()
            return
        }
        // If the user tries a command straight from the cheat-sheet dialog, get it out of the
        // way immediately so the non-modal listening card underneath is visible.
        if (state.value.showCommandsGuide || pendingCommandsGuide) {
            pendingCommandsGuide = false
            mutableState.update { it.copy(showCommandsGuide = false) }
        }
        feedbackJob?.cancel()
        feedbackJob = null
        turnJob?.cancel()
        cuePlayer.stop()
        val soundEnabled = state.value.cueSoundEnabled
        val windowMs = state.value.commandWindowMs
        val start = player.beginVoicePlaybackTurn()
        turn = start.id
        turnWasPlaying = start.wasPlaying
        commandDeadline = 0L

        if (player.hapticsEnabled.value) {
            activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        }
        mutableOverlay.value = VoiceOverlayState(
            visible = true,
            turnId = start.id,
            stage = VoiceOverlayStage.CUE,
            wasPlaying = start.wasPlaying,
            commandWindowMs = windowMs,
        )
        status(VoiceStatus.COMMAND)

        turnJob = scope.launch {
            val leadInMs = voiceCueLeadInMs(soundEnabled)
            if (soundEnabled) {
                delay(VOICE_CUE_SETTLE_MS)
                if (!isTurnActive(start.id)) return@launch
                cuePlayer.play()
                delay(leadInMs - VOICE_CUE_SETTLE_MS)
            } else {
                delay(leadInMs)
            }
            if (!isTurnActive(start.id)) return@launch

            commandDeadline = SystemClock.elapsedRealtime() + windowMs
            mutableOverlay.update {
                it.copy(stage = VoiceOverlayStage.LISTENING, command = null, commandWindowMs = windowMs)
            }
            capture.awaitCommand()
            delay(windowMs)
            if (isTurnActive(start.id)) {
                turnJob = null
                endTurn(command = null, restore = true, silent = false)
            }
        }
    }

    private fun isTurnActive(id: Long): Boolean =
        turn == id && state.value.enabled && isInteractive() && normalPage

    private fun endTurn(command: VoiceCommand?, restore: Boolean, silent: Boolean) {
        val active = turn
        if (active == null) {
            if (silent) hideOverlay()
            return
        }
        turn = null
        turnJob?.cancel()
        turnJob = null
        cuePlayer.stop()
        val accepted = command.takeIf {
            it != null && isInteractive() && normalPage && commandDeadline > 0L &&
                SystemClock.elapsedRealtime() < commandDeadline
        }
        if (accepted != null) Log.i(TAG, "Accepted playback command: ${accepted.name}")
        val wasPlaying = turnWasPlaying
        player.finishVoicePlaybackTurn(active, accepted, restore)
        if (recording) {
            capture.awaitWake()
            status(if (isInteractive() && normalPage) VoiceStatus.STANDBY else VoiceStatus.UNAVAILABLE)
        }

        feedbackJob?.cancel()
        feedbackJob = null
        when {
            silent -> hideOverlay()
            accepted != null -> {
                mutableOverlay.value = VoiceOverlayState(
                    visible = true, turnId = active, stage = VoiceOverlayStage.CONFIRMED,
                    command = accepted, wasPlaying = wasPlaying,
                )
                feedbackJob = scope.launch {
                    delay(CONFIRMED_FEEDBACK_MS)
                    mutableOverlay.update { current ->
                        if (current.turnId == active && current.stage == VoiceOverlayStage.CONFIRMED) {
                            current.copy(visible = false)
                        } else {
                            current
                        }
                    }
                }
            }
            else -> {
                mutableOverlay.value = VoiceOverlayState(
                    visible = true, turnId = active, stage = VoiceOverlayStage.TIMEOUT,
                    wasPlaying = wasPlaying,
                )
                feedbackJob = scope.launch {
                    delay(TIMEOUT_FEEDBACK_MS)
                    mutableOverlay.update { current ->
                        if (current.turnId == active && current.stage == VoiceOverlayStage.TIMEOUT) {
                            current.copy(visible = false)
                        } else {
                            current
                        }
                    }
                }
            }
        }
    }

    private fun hideOverlay() {
        mutableOverlay.update { it.copy(visible = false, levels = VOICE_ZERO_LEVELS) }
    }

    private fun stopCapture() {
        feedbackJob?.cancel()
        feedbackJob = null
        recording = false
        capture.stop()
        endTurn(command = null, restore = true, silent = true)
        cuePlayer.stop()
        hideOverlay()
    }

    private fun status(status: VoiceStatus) {
        if (state.value.status != status) {
            Log.i(TAG, "State: ${status.name}")
            mutableState.update { it.copy(status = status) }
        }
    }

    private companion object {
        const val TAG = "OfflineVoice"
        const val CONFIRMED_FEEDBACK_MS = 600L
        const val TIMEOUT_FEEDBACK_MS = 700L
    }
}
