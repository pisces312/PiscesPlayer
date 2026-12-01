package com.pisces312.piscesplayer.data.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.pisces312.piscesplayer.MainActivity
import com.pisces312.piscesplayer.MainActivityIntentContract
import com.pisces312.piscesplayer.R
import com.pisces312.piscesplayer.data.metronome.MetronomeEngine
import com.pisces312.piscesplayer.data.metronome.TempoPreset
import com.pisces312.piscesplayer.data.noise.SoundscapeEngine
import com.pisces312.piscesplayer.data.service.player.DualPlayerEngine
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber

@AndroidEntryPoint
class MetronomeService : Service() {
    @Inject lateinit var engine: MetronomeEngine
    @Inject lateinit var soundscape: SoundscapeEngine
    @Inject lateinit var music: Lazy<DualPlayerEngine>

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var audio: AudioManager
    private var focus: AudioFocusRequest? = null
    private var hosting = false
    private var receiverRegistered = false
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) stopPlayback()
        }
    }

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(AudioManager::class.java)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.music_learning_metronome_title),
                NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (!hosting) startPlayback(
                intent.getIntExtra(EXTRA_BPM, TempoPreset.DEFAULT_BPM)
                    .coerceIn(TempoPreset.MIN_BPM, TempoPreset.MAX_BPM),
            )
            ACTION_STOP -> stopPlayback()
            else -> if (!hosting) stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun startPlayback(bpm: Int) {
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (error: RuntimeException) {
            Timber.w(error, "Metronome could not enter foreground")
            engine.reportFailure()
            stopPlayback()
            return
        }
        lateinit var request: AudioFocusRequest
        request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(MetronomeEngine.attributes())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                if (focus === request && engine.phase.value != MetronomeEngine.Phase.STOPPED) {
                    when (change) {
                        AudioManager.AUDIOFOCUS_LOSS -> stopPlayback()
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> engine.suspendPlayback()
                        AudioManager.AUDIOFOCUS_GAIN -> engine.resumePlayback()
                    }
                }
            }, Handler(Looper.getMainLooper()))
            .build()
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            Timber.w("Metronome could not acquire audio focus")
            engine.reportFailure()
            stopPlayback()
            return
        }
        focus = request
        hosting = true
        music.get().pauseForMetronome()
        soundscape.stop(0L)
        ContextCompat.registerReceiver(this, noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        engine.start(bpm)
        scope.launch {
            engine.phase.first { it == MetronomeEngine.Phase.STOPPED }
            stopPlayback()
        }
    }

    private fun stopPlayback() {
        clearPlayback()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun clearPlayback() {
        hosting = false
        if (receiverRegistered) {
            receiverRegistered = false
            unregisterReceiver(noisy)
        }
        focus?.let(audio::abandonAudioFocusRequest)
        focus = null
        engine.stop()
    }

    override fun onDestroy() {
        scope.cancel()
        clearPlayback()
        super.onDestroy()
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.monochrome_player)
        .setContentTitle(getString(R.string.music_learning_metronome_title))
        .setContentIntent(PendingIntent.getActivity(this, NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).apply {
                action = MainActivityIntentContract.ACTION_OPEN_METRONOME
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, getString(R.string.metronome_stop), PendingIntent.getService(this, NOTIFICATION_ID,
            Intent(this, MetronomeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

    internal companion object {
        private const val CHANNEL = "metronome_playback"
        private const val NOTIFICATION_ID = 7112
        private const val ACTION_START = "com.pisces312.piscesplayer.metronome.START"
        private const val ACTION_STOP = "com.pisces312.piscesplayer.metronome.STOP"
        private const val EXTRA_BPM = "bpm"

        fun start(context: Context, bpm: Int) {
            ContextCompat.startForegroundService(context,
                Intent(context, MetronomeService::class.java).setAction(ACTION_START).putExtra(EXTRA_BPM, bpm))
        }
    }
}
