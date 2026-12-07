package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.clocks.timer.DurationFormat
import com.lulabs.wakelu.clocks.timer.Hms
import com.lulabs.wakelu.clocks.timer.KeypadEntry
import com.lulabs.wakelu.clocks.timer.TimerEngine.MAX_MS
import com.lulabs.wakelu.clocks.timer.WheelEntry

/* Duration text, keypad entry, wheel entry. */
object FormatCases {
    fun run() {
        hms()
        stopwatch()
        keypad()
        wheel()
    }

    private fun hms() {
        val f = DurationFormat
        T.eq("f.hms.0", f.hms(0), "0:00")
        T.eq("f.hms.negative", f.hms(-5), "0:00")
        T.eq("f.hms.1ms-ceil", f.hms(1), "0:01")
        T.eq("f.hms.999ms", f.hms(999), "0:01")
        T.eq("f.hms.1000", f.hms(1_000), "0:01")
        T.eq("f.hms.1001-ceil", f.hms(1_001), "0:02")
        T.eq("f.hms.9s", f.hms(9_000), "0:09")
        T.eq("f.hms.5:09", f.hms(309_000), "5:09")
        T.eq("f.hms.59.999-ceil", f.hms(59_999), "1:00")
        T.eq("f.hms.1:05:09", f.hms(3_909_000), "1:05:09")
        T.eq("f.hms.10h", f.hms(36_000_000), "10:00:00")
        T.eq("f.hms.max", f.hms(MAX_MS), "99:59:59")
        T.eq("f.hms.floor", f.hms(1_999, roundUp = false), "0:01")
        T.eq("f.hms.floor-59.999", f.hms(59_999, roundUp = false), "0:59")
        T.eq("f.hms.long-overflow-safe", f.hms(Long.MAX_VALUE).isNotEmpty(), true)
        T.eq("f.parts", f.parts(3_909_001), Hms(1, 5, 10))
        T.eq("f.parts.floor", f.parts(3_909_001, roundUp = false), Hms(1, 5, 9))
        T.eq("f.parts.zero", f.parts(0), Hms(0, 0, 0))
        T.eq("f.overtime", f.overtime(12_345), "-0:12")
        T.eq("f.overtime.hour", f.overtime(3_605_999), "-1:00:05")
        T.eq("f.overtime.zero", f.overtime(0), "-0:00")
    }

    private fun stopwatch() {
        val f = DurationFormat
        T.eq("f.sw.0", f.stopwatch(0), "00:00.00")
        T.eq("f.sw.9ms-floor", f.stopwatch(9), "00:00.00")
        T.eq("f.sw.10ms", f.stopwatch(10), "00:00.01")
        T.eq("f.sw.5129", f.stopwatch(5_129), "00:05.12")
        T.eq("f.sw.5999", f.stopwatch(5_999), "00:05.99")
        T.eq("f.sw.minute", f.stopwatch(61_230), "01:01.23")
        T.eq("f.sw.59:59.99", f.stopwatch(3_599_999), "59:59.99")
        T.eq("f.sw.hour", f.stopwatch(3_600_000), "1:00:00.00")
        T.eq("f.sw.123h", f.stopwatch(123 * 3_600_000L + 4 * 60_000L + 5_060L), "123:04:05.06")
        T.eq("f.sw.negative", f.stopwatch(-1), "00:00.00")
    }

    private fun keypad() {
        val e = KeypadEntry.EMPTY
        T.test("k.empty") { e.isEmpty && e.text() == "00:00:00" && e.toMs() == 0L && !e.overMax }
        T.eq("k.leading-zero-ignored", e.press(0), e)
        val k130 = e.press(1).press(3).press(0)
        T.eq("k.130.text", k130.text(), "00:01:30")
        T.eq("k.130.ms", k130.toMs(), 90_000L)
        T.eq("k.130.fields", Triple(k130.hours, k130.minutes, k130.seconds), Triple(0, 1, 30))
        val k90 = e.press(9).press(0)
        T.eq("k.90.text-as-typed", k90.text(), "00:00:90")
        T.eq("k.90.ms", k90.toMs(), 90_000L)
        T.eq("k.90.normalized", k90.normalized().text(), "00:01:30")
        T.eq("k.inner-zero-kept", e.press(1).press(0).press(0).text(), "00:01:00")
        val six = KeypadEntry.of("123456")
        T.eq("k.6-digits", six.text(), "12:34:56")
        T.eq("k.7th-ignored", six.press(7), six)
        T.eq("k.backspace", six.backspace().text(), "01:23:45")
        T.eq("k.backspace.empty", e.backspace(), e)
        T.eq("k.clear", six.clear(), e)
        T.eq("k.press.10-ignored", e.press(10), e)
        T.eq("k.press.-1-ignored", e.press(-1), e)
        val big = KeypadEntry.of("999999")
        T.test("k.over-max") { big.overMax && big.toMs() == MAX_MS && big.text() == "99:99:99" }
        T.test("k.max-exact") { KeypadEntry.of("995959").let { !it.overMax && it.toMs() == MAX_MS } }
        T.eq("k.of.mixed", KeypadEntry.of("1h30").digits, "130")
        T.eq("k.of.leading-zeros", KeypadEntry.of("0005").digits, "5")
        T.eq("k.of.first-6", KeypadEntry.of("12345678").digits, "123456")
        T.eq("k.fromMs.90s", KeypadEntry.fromMs(90_000).digits, "130")
        T.eq("k.fromMs.max", KeypadEntry.fromMs(MAX_MS).digits, "995959")
        T.eq("k.fromMs.over-max", KeypadEntry.fromMs(MAX_MS * 2).digits, "995959")
        T.eq("k.fromMs.zero", KeypadEntry.fromMs(0), e)
        T.eq("k.fromMs.floor", KeypadEntry.fromMs(1_500).digits, "1")
        T.eq("k.fromMs.1h", KeypadEntry.fromMs(3_600_000).text(), "01:00:00")
        T.test("k.equals-hash") { KeypadEntry.of("12") == e.press(1).press(2) && KeypadEntry.of("12").hashCode() == e.press(1).press(2).hashCode() }
        T.eq("k.toString", KeypadEntry.of("5").toString(), "KeypadEntry(00:00:05)")
    }

    private fun wheel() {
        T.eq("w.ms", WheelEntry(1, 2, 3).toMs(), 3_723_000L)
        T.eq("w.normalized", WheelEntry(100, 60, -1).normalized(), WheelEntry(99, 59, 0))
        T.eq("w.clamped-ms", WheelEntry(100, 60, -1).toMs(), (99 * 3600L + 59 * 60L) * 1000L)
        T.eq("w.max", WheelEntry(99, 59, 59).toMs(), MAX_MS)
        T.eq("w.fromMs.max", WheelEntry.fromMs(MAX_MS), WheelEntry(99, 59, 59))
        T.eq("w.fromMs.over", WheelEntry.fromMs(Long.MAX_VALUE), WheelEntry(99, 59, 59))
        T.eq("w.fromMs.floor", WheelEntry.fromMs(3_723_999), WheelEntry(1, 2, 3))
        T.eq("w.isZero", WheelEntry().isZero, true)
        T.eq("w.isZero.false", WheelEntry(s = 1).isZero, false)
    }
}
