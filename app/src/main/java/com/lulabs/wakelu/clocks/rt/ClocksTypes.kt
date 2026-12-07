package com.lulabs.wakelu.clocks.rt

/*
 * Wakelu 0.4 "Clocks" runtime (lane A1): the facade's value types (FACADE.md), kept in their own PURE file
 * (no android.*) so the JVM tests (test/jvm/clocks_rt) can use them. Same package and signatures as FACADE.md.
 */

/** Outcome of one facade mutation. ok = applied (and persisted, re-armed, notifications + widgets refreshed). */
data class ClocksResult(val ok: Boolean, val refusal: com.lulabs.wakelu.clocks.timer.Refusal? = null, val timerId: String? = null)

/** Per-timer (id) or default (id = null) sound. sound uses the alarm format (engine/Model.kt Alarm.sound):
 *  "" = app default tone, "builtin:<name>" = bundled tone, else a content:// / file URI. volume 0..100. */
data class TimerSound(val sound: String = "", val volume: Int = 70, val vibrate: Boolean = true) {
    companion object {
        /** Longest sound string kept (a content:// URI is far shorter; longer = treated as broken). */
        const val SOUND_MAX = 2048

        /** A clean copy: volume clamped to 0..100, a sound with control characters, over [SOUND_MAX] or outside the
         *  local sound allow-list (1.0 FXR, SEC10-S1: backup.Rules.soundOkLocal — no http(s)/rtsp/ftp, file: only in
         *  the app's files dir) -> "" (the app default tone, which is also the never-silent fallback). */
        fun clean(s: TimerSound): TimerSound {
            val snd = if (s.sound.length > SOUND_MAX || s.sound.any { it.code < 0x20 || it.code == 0x7F } ||
                !com.lulabs.wakelu.backup.Rules.soundOkLocal(s.sound)) "" else s.sound
            return TimerSound(snd, s.volume.coerceIn(0, 100), s.vibrate)
        }
    }
}
