package com.lulabs.wakelu.ui.x02

/*
 * Sunrise math (0.2, lane U). PURE KOTLIN — no android.* imports — so it can be unit-tested on the JVM and so the
 * contrast script (ui_contrast_02.py) can read the exact colour keyframes from this file.
 *
 *  - brightnessAt: the window's own brightness (WindowManager.LayoutParams.screenBrightness, NEVER Settings.System)
 *    on a quadratic ease-in from MIN_BRIGHTNESS to 1.0 over the sunrise: dim for most of it, bright at the end.
 *  - sky / horizon: the gradient's top and bottom colours, deep red → amber → soft daylight as p goes 0 → 1.
 *  - inkOn: the text colour (warm white or deep brown) with the higher WCAG contrast on a given background, so the
 *    time and labels stay readable while the background turns light: >= 3:1, the large-text bar (1.0 FXU N2, UX_10:
 *    worst chosen ink 3.71 over its own span, best-of-two floor 4.04; every Sunrise text is >= 19 sp bold or 24 sp).
 */
object SunriseCurve {
    const val MIN_BRIGHTNESS = 0.01f

    /** Gradient keyframes at p = 0, 0.25, 0.5, 0.75, 1 (ARGB). Top of the screen (sky) and bottom (horizon). */
    val SKY: IntArray = intArrayOf(0xFF12040A.toInt(), 0xFF4A1410.toInt(), 0xFFA34A22.toInt(), 0xFFEFB97C.toInt(), 0xFFFFF0D8.toInt())
    val HORIZON: IntArray = intArrayOf(0xFF3A0A0C.toInt(), 0xFF8E2A12.toInt(), 0xFFE07B25.toInt(), 0xFFFFC978.toInt(), 0xFFFFF6E6.toInt())

    /** The two text inks. */
    const val INK_LIGHT: Int = 0xFFFFF6EA.toInt()
    const val INK_DARK: Int = 0xFF2A1405.toInt()
    /** "Stop sunrise" pill: solid fill + text (same on every frame), outlined in the current ink. */
    const val PILL_FILL: Int = 0xFF2A1405.toInt()
    const val PILL_TEXT: Int = 0xFFFFF6EA.toInt()

    /** 0..1 progress of the sunrise; totalMs <= 0 = already full. */
    fun progress(elapsedMs: Long, totalMs: Long): Float =
        if (totalMs <= 0L) 1f else (elapsedMs.toDouble() / totalMs.toDouble()).coerceIn(0.0, 1.0).toFloat()

    /** Window brightness at [elapsedMs] of [totalMs]: MIN_BRIGHTNESS + (1 - MIN) * t², t = progress. Monotonic, 0.01 at
     *  the start (and before it), exactly 1.0 at and after the end. */
    fun brightnessAt(elapsedMs: Long, totalMs: Long): Float {
        val t = progress(elapsedMs, totalMs)
        return (MIN_BRIGHTNESS + (1f - MIN_BRIGHTNESS) * t * t).coerceIn(MIN_BRIGHTNESS, 1f)
    }

    fun sky(p: Float): Int = keyframe(SKY, p)
    fun horizon(p: Float): Int = keyframe(HORIZON, p)

    /** Background colour at vertical fraction [y] (0 = top, 1 = bottom) of the gradient at progress [p]. */
    fun colorAt(p: Float, y: Float): Int = lerp(sky(p), horizon(p), y.coerceIn(0f, 1f))

    fun inkOn(bg: Int): Int = if (contrast(INK_LIGHT, bg) >= contrast(INK_DARK, bg)) INK_LIGHT else INK_DARK

    /** Ink for text spanning vertical fractions [yTop]..[yBottom] at progress [p]: the ink whose WORST contrast over the
     *  span (top, middle, bottom of it) is higher. */
    fun inkFor(p: Float, yTop: Float, yBottom: Float): Int {
        val ys = floatArrayOf(yTop, (yTop + yBottom) / 2f, yBottom)
        var minLight = Double.MAX_VALUE; var minDark = Double.MAX_VALUE
        for (y in ys) {
            val bg = colorAt(p, y)
            minLight = Math.min(minLight, contrast(INK_LIGHT, bg))
            minDark = Math.min(minDark, contrast(INK_DARK, bg))
        }
        return if (minLight >= minDark) INK_LIGHT else INK_DARK
    }

    // ------------------------------------------------------------------ colour math (WCAG 2.x)

    fun keyframe(frames: IntArray, p: Float): Int {
        val x = p.coerceIn(0f, 1f) * (frames.size - 1)
        val i = Math.min(x.toInt(), frames.size - 2)
        return lerp(frames[i], frames[i + 1], x - i)
    }

    fun lerp(a: Int, b: Int, f: Float): Int {
        val t = f.coerceIn(0f, 1f)
        fun ch(c: Int, s: Int) = (c ushr s) and 0xFF
        fun mix(s: Int) = Math.round(ch(a, s) + (ch(b, s) - ch(a, s)) * t)
        return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    fun luminance(c: Int): Double {
        fun f(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
        return 0.2126 * f((c ushr 16) and 0xFF) + 0.7152 * f((c ushr 8) and 0xFF) + 0.0722 * f(c and 0xFF)
    }

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a); val lb = luminance(b)
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05)
    }
}
