package com.lulabs.wakelu.clocks.rt

/*
 * Wakelu 1.0 lane FXR (REL N3): the autosize floor of a ringing timer's overtime ("−1:02:03"), PURE (no android.*;
 * JVM-tested in test/jvm/v10_fxr). TimerRingActivity sizes the overtime between [floorPx] and maxPx inside a box of
 * boxH px (ring_time_h; 2/3 of it when several timers ring = 64 dp on screens under 720 dp tall). The floor was
 * min(40 sp, 3/4 max); with LINEAR font scaling (API 31-33) 40 sp is 69 dp at font scale 1.73 and 80 dp at 2.0, taller
 * than the 64 dp box, so the digits' bottoms were cut (a TextView whose text is taller than the view gets no offset).
 * Now the floor is also capped at 80 % of the box: Roboto digits end at the baseline (~0.93 em), so a floor <= 0.8 box
 * keeps them whole at any font scale; autosize still grows the text up to maxPx whenever it fits.
 */
object OvertimeFit {
    /** Share of the box the floor may take (digits end ~0.93 em down: 0.8 box -> ~0.74 box, room to spare). */
    const val BOX_SHARE = 0.8f

    /** The autosize floor (px) for [minPx] (40 sp), [maxPx] (ring_time_max, compact 2/3) in a [boxH] px tall box.
     *  The caller keeps the platform guard: autosize only when floor in 1 until maxPx, else a fixed maxPx size. */
    fun floorPx(minPx: Int, maxPx: Int, boxH: Int): Int = minOf(minPx, maxPx * 3 / 4, (boxH * BOX_SHARE).toInt())
}
