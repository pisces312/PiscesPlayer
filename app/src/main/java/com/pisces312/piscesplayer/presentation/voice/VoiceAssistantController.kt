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
import com.pisces312.piscesplayer.data.voice.VoiceCapture
import com.pisces312.piscesplayer.data.voice.VoiceCommand
import com.pisces312.piscesplayer.data.voice.VoiceModel
import com.pisces312.piscesplayer.data.voice.VoiceWakePhrase
import com.pisces312.piscesplayer.presentation.viewmodel.PlayerViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

internal enum class VoiceStatus { OFF, PREPARING, STANDBY, COMMAND, UNAVAILABLE }
internal enum class VoiceDownloadStatus { OFFER, DOWNLOADING, FAILED }

internal data class VoiceAssistantState(
    val enabled: Boolean = false,
    val wakePhrase: String = VoiceWakePhrase.DEFAULT,
    val installed: Boolean = false,
    val status: VoiceStatus = VoiceStatus.OFF,
    val download: VoiceDownloadStatus? = null,
    val progress: Float = 0f,
) {
    val keepAwake get() = status == VoiceStatus.STANDBY || status == VoiceStatus.COMMAND
}

/** Main-activity owner of the foreground microphone and the single pending command window. */
internal class VoiceAssistantController(
    private val activity: ComponentActivity,
    private val preferences: UserPreferencesRepository,
    private val model: VoiceModel,
    private val player: PlayerViewModel,
) {
    private val scope = activity.lifecycleScope
    private val capture = VoiceCapture(activity.applicationContext, scope)
    private val power = activity.getSystemService(PowerManager::class.java)
    private val keyguard = activity.getSystemService(KeyguardManager::class.java)
    private val mutableState = MutableStateFlow(VoiceAssistantState(installed = model.isInstalled()))
    val state = mutableState.asStateFlow()
    private var foreground = false
    private var normalPage = false
    private var recording = false
    private var captureFailed = false
    private var permissionRequested = false
    private var downloadJob: Job? = null
    private var timeout: Job? = null
    private var turn: Long? = null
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
            combine(preferences.offlineVoiceAssistantFlow, preferences.offlineWakePhraseFlow, ::Pair)
                .collect { (enabled, phrase) ->
                    if (state.value.wakePhrase != phrase) {
                        stopCapture()
                        captureFailed = false
                        mutableState.update { it.copy(wakePhrase = phrase) }
                    }
                    if (state.value.enabled != enabled) updateEnabled(enabled) else refresh()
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
        if (!value) finishTurn(restore = false)
        refresh()
    }

    fun toggle() {
        val current = state.value
        if (current.status == VoiceStatus.UNAVAILABLE && captureFailed) {
            captureFailed = false
            refresh()
        } else {
            setEnabled(!current.enabled)
        }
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
        capture.start(model.directory, current.wakePhrase,
            onReady = { status(VoiceStatus.STANDBY) },
            onWake = ::wake,
            onCommand = { finishTurn(it) },
            onInputUnavailable = { blocked ->
                if (blocked) finishTurn(restore = false)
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

    private fun isInteractive() = foreground && power.isInteractive && !keyguard.isKeyguardLocked

    private fun setEnabled(enabled: Boolean) {
        updateEnabled(enabled)
        scope.launch { preferences.setOfflineVoiceAssistant(enabled) }
    }

    private fun updateEnabled(enabled: Boolean) {
        if (enabled == state.value.enabled) return
        if (!enabled) {
            downloadJob?.cancel()
            permissionRequested = false
        }
        captureFailed = false
        mutableState.update { it.copy(enabled = enabled, download = it.download.takeIf { enabled }) }
        refresh()
    }

    private fun wake() {
        if (state.value.status != VoiceStatus.STANDBY || !isInteractive()) {
            capture.awaitWake()
            return
        }
        turn = player.beginVoicePlaybackTurn()
        commandDeadline = SystemClock.elapsedRealtime() + COMMAND_WINDOW_MS
        status(VoiceStatus.COMMAND)
        activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        player.sendToast(activity.getString(R.string.voice_say_command))
        capture.awaitCommand()
        timeout = scope.launch {
            delay(COMMAND_WINDOW_MS)
            finishTurn()
        }
    }

    private fun finishTurn(command: VoiceCommand? = null, restore: Boolean = true) {
        val active = turn ?: return
        turn = null
        timeout?.cancel()
        timeout = null
        val accepted = command.takeIf { isInteractive() && normalPage && SystemClock.elapsedRealtime() < commandDeadline }
        if (accepted != null) Log.i(TAG, "Accepted playback command: ${accepted.name}")
        player.finishVoicePlaybackTurn(active, accepted, restore)
        if (recording) {
            capture.awaitWake()
            status(VoiceStatus.STANDBY)
        }
    }

    private fun stopCapture() {
        recording = false
        capture.stop()
        finishTurn()
    }

    private fun status(status: VoiceStatus) {
        if (state.value.status != status) {
            Log.i(TAG, "State: ${status.name}")
            mutableState.update { it.copy(status = status) }
        }
    }

    private companion object {
        const val TAG = "OfflineVoice"
        const val COMMAND_WINDOW_MS = 4_000L
    }
}
