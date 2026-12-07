package com.lulabs.wakelu.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.lulabs.wakelu.R

/*
 * Ring audio (lane B). MediaPlayer with USAGE_ALARM (follows the alarm volume stream, plays in Do Not Disturb when
 * alarms are allowed). The per-alarm volume is a PLAYER gain (never touches the system stream volume):
 * gain = (v/100)^2 with a floor of 0.02 for v > 0; v = 0 plays silently (still logged, still verifiable).
 * Gradual: the gain ramps from ~0 to the target over gradualSec. Any failure (bad/missing URI, prepare error,
 * zero-length file, not playing 3 s after start, runtime error) switches instantly to the bundled tone_wakelu;
 * if even that fails, ToneGenerator beeps on the alarm stream. Main thread only.
 */
class AlarmPlayer(ctx: Context) {
    private val app = ctx.applicationContext ?: ctx
    private val main = Handler(Looper.getMainLooper())
    private val am = app.getSystemService(AudioManager::class.java)
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private var mp: MediaPlayer? = null
    private var beeper: ToneGenerator? = null
    private var focus: AudioFocusRequest? = null
    private var target = 0f
    private var rampMs = 0L
    private var startedAt = 0L
    private var volume = 70
    private var stopped = false
    var source: String = "none"
        private set

    private val ramp = object : Runnable {
        override fun run() {
            val p = mp ?: return
            val f = if (rampMs <= 0) 1f else ((System.currentTimeMillis() - startedAt).toFloat() / rampMs).coerceIn(0f, 1f)
            val g = if (target <= 0f) 0f else maxOf(0.01f, target * f)
            try { p.setVolume(g, g) } catch (e: Exception) { }
            if (f < 1f) main.postDelayed(this, 200) else Log.i(TAG, "ring audio gain reached ${"%.3f".format(target)} source=$source")
        }
    }

    private val watchdog = Runnable {
        val p = mp
        val ok = try { p != null && p.isPlaying } catch (e: Exception) { false }
        if (!stopped && !ok && source != "fallback" && source != "beep") {
            Log.w(TAG, "ring audio not playing 3s after start (source=$source) -> fallback tone")
            playFallback()
        }
    }

    fun start(sound: String, volume: Int, gradualSec: Int) {
        stopped = false
        this.volume = volume.coerceIn(0, 100)
        target = gainFor(this.volume)
        rampMs = if (gradualSec > 0 && target > 0f) gradualSec * 1000L else 0L
        startedAt = System.currentTimeMillis()
        if (this.volume > 0) requestFocus()
        val tone = Tones.builtinFor(sound)
        val ok = if (tone != null) playRaw(tone.rawRes, "builtin:${tone.key}") else playUri(sound)
        if (!ok) playFallback()
        main.postDelayed(watchdog, 3000)
        Log.i(TAG, "ring audio start sound='${if (tone != null) tone.key else "uri"}' volume=${this.volume} gain=${"%.3f".format(target)} gradualSec=$gradualSec silent=${this.volume == 0}")
    }

    private fun newPlayer(): MediaPlayer = MediaPlayer().apply {
        setAudioAttributes(attrs)
        isLooping = true
        setOnErrorListener { _, what, extra ->
            Log.w(TAG, "ring audio error what=$what extra=$extra source=$source -> fallback")
            main.post { if (!stopped) playFallback() }
            true
        }
    }

    private fun begin(p: MediaPlayer, src: String) {
        source = src
        val g = if (target <= 0f) 0f else if (rampMs > 0) 0.01f else target
        p.setVolume(g, g)
        p.start()
        mp = p
        main.removeCallbacks(ramp)
        if (rampMs > 0) main.postDelayed(ramp, 200)
        Log.i(TAG, "ring audio playing source=$src")
    }

    private fun playRaw(res: Int, src: String): Boolean {
        release()
        return try {
            val afd = app.resources.openRawResourceFd(res) ?: return false
            if (afd.length <= 0L) { afd.close(); return false }
            val p = newPlayer()
            afd.use { p.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            p.prepare()
            begin(p, src)
            true
        } catch (e: Exception) {
            Log.w(TAG, "ring audio raw failed ($src): ${e.javaClass.simpleName}")
            false
        }
    }

    /** 1.0 FXR (SEC10-S1): only a LOCAL sound URI ever reaches MediaPlayer (backup.Rules.soundUriOk: content://,
     *  android.resource://com.lulabs.wakelu/, file: in the app's files dir / the OS tone dirs). Anything else (an
     *  http(s) / rtsp stream from an old backup or a hand-edited store, an unknown builtin:) returns false before a
     *  player exists, so start() plays the bundled fallback tone at once (never silence, never a network socket). */
    private fun playUri(sound: String): Boolean {
        release()
        return try {
            if (!com.lulabs.wakelu.backup.Rules.soundUriOk(sound)) {
                Log.w(TAG, "ring audio uri refused (not a local sound URI) -> fallback tone")
                return false
            }
            val p = newPlayer()
            p.setDataSource(app, Uri.parse(sound))
            p.setOnPreparedListener { pp -> if (!stopped && mp == null) begin(pp, "uri") else pp.release() }
            p.prepareAsync()
            source = "uri(preparing)"
            pendingAsync = p
            true
        } catch (e: Exception) {
            Log.w(TAG, "ring audio uri failed: ${e.javaClass.simpleName}")
            false
        }
    }

    private var pendingAsync: MediaPlayer? = null

    private fun playFallback() {
        if (source == "fallback") { playBeeps(); return }
        if (!playRaw(R.raw.tone_wakelu, "fallback")) playBeeps()
        else source = "fallback"
    }

    private fun playBeeps() {
        release()
        source = "beep"
        if (volume <= 0) { Log.w(TAG, "ring audio: no playable sound; silent alarm so no beeps"); return }
        try {
            val tg = ToneGenerator(AudioManager.STREAM_ALARM, (volume).coerceIn(10, 100))
            beeper = tg
            beepLoop.run()
            Log.e(TAG, "ring audio: bundled tone failed -> ToneGenerator beeps")
        } catch (e: Exception) {
            Log.e(TAG, "ring audio: ToneGenerator failed too: ${e.javaClass.simpleName}")
        }
    }

    private val beepLoop = object : Runnable {
        override fun run() {
            val tg = beeper ?: return
            try { tg.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600) } catch (e: Exception) { }
            main.postDelayed(this, 1200)
        }
    }

    private fun requestFocus() {
        try {
            val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener { c -> Log.i(TAG, "ring audio focus change $c (keeps ringing)") }
                .build()
            focus = r
            val res = am.requestAudioFocus(r)
            if (res != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) Log.w(TAG, "ring audio focus not granted ($res); ringing anyway")
        } catch (e: Exception) { }
    }

    private fun release() {
        main.removeCallbacks(ramp)
        main.removeCallbacks(beepLoop)
        pendingAsync?.let { try { it.release() } catch (e: Exception) { } }
        pendingAsync = null
        mp?.let { try { it.stop() } catch (e: Exception) { }; try { it.release() } catch (e: Exception) { } }
        mp = null
        beeper?.let { try { it.release() } catch (e: Exception) { } }
        beeper = null
    }

    fun isSounding(): Boolean = try { mp?.isPlaying == true || beeper != null } catch (e: Exception) { false }

    /** Change the gain of the running player at once (no restart, no ramp). Used by the editor's volume slider. */
    fun setVolume(volume: Int) {
        if (stopped) return
        val v = volume.coerceIn(0, 100)
        if (v > 0 && focus == null) requestFocus()
        this.volume = v
        target = gainFor(v)
        rampMs = 0
        main.removeCallbacks(ramp)
        try { mp?.setVolume(target, target) } catch (e: Exception) { }
    }

    fun stop() {
        if (stopped) return
        stopped = true
        main.removeCallbacks(watchdog)
        release()
        focus?.let { try { am.abandonAudioFocusRequest(it) } catch (e: Exception) { } }
        focus = null
        Log.i(TAG, "ring audio stop source=$source")
    }

    companion object {
        private const val TAG = "Wakelu"

        /** Per-alarm player gain: 0 -> silent, else (v/100)^1.5 with a 0.06 floor. R1 S7: the old square curve made
         *  20-30 % nearly inaudible (0.04-0.09); now 20 % = 0.089, 30 % = 0.164, 50 % = 0.354, 100 % = 1. */
        fun gainFor(volume: Int): Float {
            val v = volume.coerceIn(0, 100)
            if (v == 0) return 0f
            val x = v / 100.0
            return maxOf(0.06f, Math.pow(x, 1.5).toFloat())
        }
    }
}
