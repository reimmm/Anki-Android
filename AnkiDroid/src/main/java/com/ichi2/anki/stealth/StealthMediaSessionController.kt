// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.ichi2.anki.common.utils.android.isRobolectric
import com.ichi2.anki.common.utils.ext.getParcelableExtraCompat
import timber.log.Timber

/**
 * Registers an active [MediaSession] while studying so Bluetooth earbuds / glasses (such as
 * Huawei Eyewear wear-detection removal sending AVRCP `Pause`/`Stop`) immediately halt card
 * playback and Auto Advance. Putting glasses back on (`onPlay()` / resume) is intentionally
 * ignored ("stop-only" behavior).
 */
class StealthMediaSessionController(
    context: Context,
    private val onStopStudyRequested: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var mediaSession: MediaSession? = null
    private var isCurrentlyActivePlayback = false
    private var activeSilentTrack: AudioTrack? = null
    private var silentTrackReleaseRunnable: Runnable? = null

    private val sessionCallback =
        object : MediaSession.Callback() {
            override fun onPause() {
                Timber.i("StealthMediaSession: onPause -> stopping study")
                onStopStudyRequested()
            }

            override fun onStop() {
                Timber.i("StealthMediaSession: onStop -> stopping study")
                onStopStudyRequested()
            }

            override fun onPlay() {
                // Intentionally ignore onPlay so putting Huawei Eyewear back on does NOT auto-resume.
                Timber.d("StealthMediaSession: ignoring onPlay (stop-only mode)")
            }

            override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                val event =
                    mediaButtonIntent.getParcelableExtraCompat<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                        ?: return super.onMediaButtonEvent(mediaButtonIntent)
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_PAUSE,
                        KeyEvent.KEYCODE_MEDIA_STOP,
                        -> {
                            Timber.i("StealthMediaSession: media pause/stop key -> stopping study")
                            onStopStudyRequested()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        KeyEvent.KEYCODE_HEADSETHOOK,
                        -> {
                            if (isCurrentlyActivePlayback) {
                                Timber.i("StealthMediaSession: play_pause/hook while active -> stopping study")
                                onStopStudyRequested()
                            } else {
                                Timber.d("StealthMediaSession: ignoring play_pause/hook while paused (stop-only)")
                            }
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY -> {
                            Timber.d("StealthMediaSession: ignoring KEYCODE_MEDIA_PLAY (stop-only)")
                            return true
                        }
                    }
                }
                return super.onMediaButtonEvent(mediaButtonIntent)
            }
        }

    fun updatePlaybackActive(isStudyingActive: Boolean) {
        val enabled = StealthStudyManager.getSettings(appContext).eyewearPauseOnRemoveEnabled
        if (!enabled) {
            deactivate()
            return
        }

        val session = ensureSession() ?: return
        val transitionedToActive = isStudyingActive && !isCurrentlyActivePlayback
        isCurrentlyActivePlayback = isStudyingActive

        session.isActive = true
        val stateCode = if (isStudyingActive) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val state =
            PlaybackState
                .Builder()
                .setActions(
                    PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_PLAY_PAUSE,
                ).setState(stateCode, 0L, if (isStudyingActive) 1.0f else 0.0f)
                .build()
        session.setPlaybackState(state)

        if (transitionedToActive) {
            nudgeBluetoothMediaRoutingWithSilence()
        }
    }

    fun deactivate() {
        isCurrentlyActivePlayback = false
        mediaSession?.let { session ->
            runCatching {
                val state =
                    PlaybackState
                        .Builder()
                        .setState(PlaybackState.STATE_PAUSED, 0L, 0.0f)
                        .build()
                session.setPlaybackState(state)
                session.isActive = false
            }
        }
    }

    fun release() {
        releaseSilentTrack()
        isCurrentlyActivePlayback = false
        mediaSession?.let { session ->
            runCatching {
                session.isActive = false
                session.release()
            }
        }
        mediaSession = null
    }

    private fun ensureSession(): MediaSession? {
        if (mediaSession != null) return mediaSession
        if (isRobolectric) return null
        return runCatching {
            MediaSession(appContext, SESSION_TAG).apply {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    @Suppress("DEPRECATION")
                    setFlags(
                        MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                            MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS,
                    )
                }
                setCallback(sessionCallback, handler)
            }
        }.onFailure { e ->
            Timber.w(e, "Failed to create Stealth MediaSession")
        }.getOrNull()
            .also { mediaSession = it }
    }

    private fun nudgeBluetoothMediaRoutingWithSilence() {
        if (isRobolectric || StealthStudyManager.shouldBlockSpeakerAudio(appContext)) return
        if (!StealthStudyManager.isExternalAudioOutputConnected(appContext)) return
        releaseSilentTrack()
        runCatching {
            val sampleRate = 44_100
            val numSamples = sampleRate / 50 // 20 ms
            val silentPcm = ByteArray(numSamples * 2)
            val attrs =
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            val format =
                AudioFormat
                    .Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            val track =
                AudioTrack
                    .Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(silentPcm.size)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
            track.write(silentPcm, 0, silentPcm.size)
            track.play()
            activeSilentTrack = track
            val releaseTask = Runnable { releaseSilentTrack() }
            silentTrackReleaseRunnable = releaseTask
            handler.postDelayed(releaseTask, 80L)
        }.onFailure { e ->
            Timber.d(e, "Optional silent AudioTrack routing pulse failed")
        }
    }

    private fun releaseSilentTrack() {
        silentTrackReleaseRunnable?.let { handler.removeCallbacks(it) }
        silentTrackReleaseRunnable = null
        activeSilentTrack?.let { track ->
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
                track.release()
            }
        }
        activeSilentTrack = null
    }

    companion object {
        private const val SESSION_TAG = "AnkiDroidStealth"
    }
}
