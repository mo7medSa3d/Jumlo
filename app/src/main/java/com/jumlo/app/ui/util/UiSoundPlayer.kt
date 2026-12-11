package com.jumlo.app.ui.util

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import com.jumlo.app.R

/**
 * Modern Paper Atelier sonic identity using 7 preloaded mono PCM WAV cues
 * synthesized in D Major Pentatonic (-3 dBFS peak, soft attack, zero clipping).
 * Respects in-app sound toggle, ringer mode, Do Not Disturb (interruption filter),
 * media mute/volume, and active voice calls.
 */
class UiSoundPlayer(context: Context) {
    enum class Cue { TAP, TOGGLE, CAPTURE, CONFIRM, SUCCESS, ERROR, DELETE }

    private val audio = runCatching {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }.getOrNull()

    private val notifications = runCatching {
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    }.getOrNull()

    // USAGE_ASSISTANCE_SONIFICATION / CONTENT_TYPE_SONIFICATION tags brief UI cues cleanly
    // without stealing AudioFocus from music or podcasts.
    private val pool: SoundPool? = if (audio == null) null else runCatching {
        SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
    }.getOrNull()

    private val loaded = mutableSetOf<Int>()
    @Volatile private var released = false
    private val soundIds: Map<Cue, Int>

    init {
        val activePool = pool
        soundIds = if (activePool == null) emptyMap() else runCatching {
            activePool.setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0 && !released) synchronized(loaded) { loaded += sampleId }
            }
            mapOf(
                Cue.TAP to activePool.load(context, R.raw.jumlo_tap, 1),
                Cue.TOGGLE to activePool.load(context, R.raw.jumlo_toggle, 1),
                Cue.CAPTURE to activePool.load(context, R.raw.jumlo_capture, 1),
                Cue.CONFIRM to activePool.load(context, R.raw.jumlo_confirm, 1),
                Cue.SUCCESS to activePool.load(context, R.raw.jumlo_success, 1),
                Cue.ERROR to activePool.load(context, R.raw.jumlo_error, 1),
                Cue.DELETE to activePool.load(context, R.raw.jumlo_delete, 1)
            )
        }.getOrDefault(emptyMap())
    }

    private fun isDndSilencingUi(): Boolean = runCatching {
        val filter = notifications?.currentInterruptionFilter
            ?: NotificationManager.INTERRUPTION_FILTER_ALL
        filter == NotificationManager.INTERRUPTION_FILTER_NONE ||
            filter == NotificationManager.INTERRUPTION_FILTER_ALARMS
    }.getOrDefault(false)

    private fun isCallActive(manager: AudioManager): Boolean = runCatching {
        manager.mode == AudioManager.MODE_IN_CALL ||
            manager.mode == AudioManager.MODE_IN_COMMUNICATION ||
            manager.mode == AudioManager.MODE_RINGTONE
    }.getOrDefault(false)

    fun play(cue: Cue, enabled: Boolean = true) {
        if (released || !enabled) return
        val activePool = pool ?: return
        val manager = audio ?: return
        if (isDndSilencingUi() || isCallActive(manager)) return
        val audible = runCatching {
            manager.ringerMode == AudioManager.RINGER_MODE_NORMAL &&
                !manager.isStreamMute(AudioManager.STREAM_MUSIC) &&
                manager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0
        }.getOrDefault(false)
        if (!audible) return
        val sample = soundIds[cue] ?: return
        val gain = when (cue) {
            Cue.TAP -> 0.24f
            Cue.TOGGLE -> 0.28f
            Cue.CAPTURE -> 0.42f
            Cue.CONFIRM -> 0.38f
            Cue.SUCCESS -> 0.48f
            Cue.ERROR -> 0.40f
            Cue.DELETE -> 0.34f
        }
        if (synchronized(loaded) { !released && sample in loaded }) {
            runCatching { activePool.play(sample, gain, gain, 1, 0, 1f) }
        }
    }

    fun release() {
        if (released) return
        released = true
        synchronized(loaded) { loaded.clear() }
        pool?.let { activePool ->
            runCatching { activePool.setOnLoadCompleteListener(null) }
            runCatching { activePool.release() }
        }
    }
}
