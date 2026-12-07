package com.lulabs.wakelu.alarm

import android.content.Context
import com.lulabs.wakelu.R

/*
 * Bundled tones + vibration patterns. CONTRACT FILE: names/signatures frozen. Lane E makes the audio files
 * (res/raw/tone_*.ogg|wav), lane B implements [TonePreview] and the ring audio, lane C2 lists these in the editor.
 * Alarm.sound: "" = default (tone_wakelu); "builtin:<key>"; otherwise a content:// / file URI string.
 */
data class BuiltinTone(val key: String, val rawRes: Int, val nameRes: Int)

object Tones {
    /** The default tone AND the never-silent fallback (played when any other sound fails). */
    const val DEFAULT_KEY = "wakelu"

    val builtin: List<BuiltinTone> = listOf(
        BuiltinTone("wakelu", R.raw.tone_wakelu, R.string.tone_wakelu),
        BuiltinTone("chime", R.raw.tone_chime, R.string.tone_chime),
        BuiltinTone("pulse", R.raw.tone_pulse, R.string.tone_pulse),
    )

    fun builtinFor(sound: String): BuiltinTone? = when {
        sound.isEmpty() -> builtin[0]
        sound.startsWith("builtin:") -> builtin.firstOrNull { it.key == sound.removePrefix("builtin:") }
        else -> null
    }

    /** Display name for any Alarm.sound value (a URI resolves to its title via RingtoneManager / the document
     *  provider; falls back to a generic "Custom sound"). Lane B implements. */
    fun displayName(ctx: Context, sound: String): String {
        builtinFor(sound)?.let { return ctx.getString(it.nameRes) }
        if (sound.startsWith("builtin:")) return ctx.getString(builtin[0].nameRes)
        // 1.0 FXR (SEC10-S1): only a local sound URI is looked up. RingtoneManager.getRingtone prepares a MediaPlayer
        // on the URI on older platforms, so a non-local value (only a pre-1.0 restore could have stored one) would
        // open a network stream just to show its name; it shows "Custom sound" and rings the fallback tone instead.
        if (!com.lulabs.wakelu.backup.Rules.soundUriOk(sound)) return ctx.getString(R.string.tone_custom)
        return try {
            val uri = android.net.Uri.parse(sound)
            android.media.RingtoneManager.getRingtone(ctx, uri)?.getTitle(ctx)?.takeIf { it.isNotBlank() }
                ?: queryName(ctx, uri) ?: ctx.getString(R.string.tone_custom)
        } catch (t: Throwable) { ctx.getString(R.string.tone_custom) }
    }

    private fun queryName(ctx: Context, uri: android.net.Uri): String? = try {
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } else null
        }
    } catch (t: Throwable) { null }
}

/** Vibration patterns; Alarm.vibrationPattern indexes this list. Lane B defines the waveforms. */
object Vibes {
    val nameRes: List<Int> = listOf(R.string.vibe_basic, R.string.vibe_heartbeat, R.string.vibe_ticktock, R.string.vibe_waltz)
}

/** Short preview while choosing a sound / volume in the editor (USAGE_ALARM, the given player gain, stops itself
 *  after a few seconds). Lane B implements. */
object TonePreview {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var player: AlarmPlayer? = null
    private val stopper = Runnable { stop() }

    /** Always restarts cleanly: any running preview (same sound or not) is stopped and released first. */
    fun start(ctx: Context, sound: String, volume: Int) {
        stop()
        try {
            player = AlarmPlayer(ctx).also { it.start(sound, volume, 0) }
            handler.postDelayed(stopper, 4_000L)
        } catch (t: Throwable) { player = null }
    }

    /** Change the running preview's gain without restarting it (no-op when nothing is playing). Keeps the preview
     *  alive for another 4 s, so it keeps sounding while the slider is dragged. */
    fun setVolume(volume: Int) {
        val p = player ?: return
        try { p.setVolume(volume) } catch (t: Throwable) { }
        handler.removeCallbacks(stopper)
        handler.postDelayed(stopper, 4_000L)
    }

    fun stop() {
        handler.removeCallbacks(stopper)
        player?.let { try { it.stop() } catch (t: Throwable) { } }
        player = null
    }

    /** One short vibration of pattern [pattern] (editor preview). */
    fun vibrate(ctx: Context, pattern: Int) = AlarmVibe.once(ctx, pattern)
}
