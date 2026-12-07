package com.lulabs.wakelu.ui.edit

/**
 * 1.0 lane FXB (OBS-18-1, QA-EMU-18): dragging the editor's volume slider DOWN toward 0 used to play a ~0.8 s preview at
 * every level passed through ("silent" was the goal, the speaker spoke first). Rule: a drag that starts downward plays
 * nothing while it moves; when the finger lifts at a level > 0 one short preview plays at that final level (so a
 * picked 30 % is still heard). A drag that starts upward (or a tap / keyboard step, not a drag) previews live as before.
 * A preview already playing keeps following the thumb (TonePreview.setVolume). Pure (JVM-tested in test/c2).
 */
object VolumePreviewRule {
    /** Start a preview now? [startP] = the value when the finger went down (-1 = not a drag). */
    fun startNow(dragging: Boolean, startP: Int, p: Int, playing: Boolean): Boolean =
        p > 0 && !playing && !(dragging && startP >= 0 && p < startP)

    /** On release: play one short preview at [p]? Only when the drag held it back (it went down and never played). */
    fun startOnRelease(deferred: Boolean, p: Int, playing: Boolean): Boolean = deferred && p > 0 && !playing
}
