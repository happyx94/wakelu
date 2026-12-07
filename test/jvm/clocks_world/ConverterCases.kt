package com.lulabs.wakelu.test.clocks.world

import com.lulabs.wakelu.clocks.world.Converter
import java.time.LocalDate
import java.time.LocalDateTime

/* Converter (drag strip) table cases: snapping, clamping, LA's DST gap/overlap, Lord Howe's 30-minute gap. */
object ConverterCases {
    private fun u(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0, s: Int = 0, ms: Int = 0): Long = W.u(y, mo, d, h, mi, s, ms)

    fun run() {
        val la = W.LA

        // Off grid: Mon 2026-11-09 14:07 PST.
        val now = u(2026, 11, 9, 22, 7)
        val s = Converter.steps(now, la)
        T.eq("conv.offgrid onGrid", s.onGrid, false)
        T.eq("conv.offgrid base", s.gridBaseEpochMs, u(2026, 11, 9, 22, 0))
        T.eq("conv.offgrid max", s.maxSteps, 96)
        T.eq("conv.offgrid min", s.minSteps, -96)
        T.eq("conv.offgrid count", s.count, 193)
        T.eq("conv.offgrid at0", s.instantAt(0), now)
        T.eq("conv.offgrid at-1", s.instantAt(-1), u(2026, 11, 9, 22, 0))
        T.eq("conv.offgrid at1", s.instantAt(1), u(2026, 11, 9, 22, 15))
        T.eq("conv.offgrid at96", s.instantAt(96), u(2026, 11, 10, 22, 0))
        T.eq("conv.offgrid at-96", s.instantAt(-96), u(2026, 11, 8, 22, 15))
        T.eq("conv.offgrid clamp hi", s.instantAt(1000), u(2026, 11, 10, 22, 0))
        T.eq("conv.offgrid clamp lo", s.instantAt(-1000), u(2026, 11, 8, 22, 15))
        T.eq("conv.offgrid label-1", s.homeTimeAt(-1), LocalDateTime.of(2026, 11, 9, 14, 0))
        T.eq("conv.offgrid label1", s.homeTimeAt(1), LocalDateTime.of(2026, 11, 9, 14, 15))
        T.eq("conv.offgrid label0", s.homeTimeAt(0), LocalDateTime.of(2026, 11, 9, 14, 7))
        T.eq("conv.offgrid minutes1", s.minutesFromNow(1), 8L)
        T.eq("conv.offgrid minutes-1", s.minutesFromNow(-1), -7L)
        T.eq("conv.offgrid isNow", Pair(s.isNow(0), s.isNow(1)), Pair(true, false))
        T.eq("conv.offgrid clamp", Pair(s.clamp(500), s.clamp(-500)), Pair(96, -96))
        T.eq("conv.offgrid nearest now", s.nearestStep(now), 0)
        T.eq("conv.offgrid nearest 14:01", s.nearestStep(u(2026, 11, 9, 22, 1)), -1)
        T.eq("conv.offgrid nearest 14:12", s.nearestStep(u(2026, 11, 9, 22, 12)), 1)
        T.eq("conv.offgrid nearest far", s.nearestStep(u(2027, 1, 1)), 96)
        T.eq("conv.offgrid nearest past", s.nearestStep(u(2026, 1, 1)), -96)

        // On grid and with seconds.
        val g = Converter.steps(u(2026, 11, 9, 22, 0), la)
        T.eq("conv.ongrid", Triple(g.onGrid, g.maxSteps, g.minSteps), Triple(true, 96, -96))
        T.eq("conv.ongrid at-1", g.instantAt(-1), u(2026, 11, 9, 21, 45))
        val sec = Converter.steps(u(2026, 11, 9, 22, 7, 30, 500), la)
        T.eq("conv.seconds base", Pair(sec.onGrid, sec.gridBaseEpochMs), Pair(false, u(2026, 11, 9, 22, 0)))

        // LA spring-forward gap: 01:30 PST -> 01:45 -> 03:00 PDT (no fake 02:xx marks).
        val gap = Converter.steps(u(2026, 3, 8, 9, 30), la)
        T.eq("conv.gap label1", gap.homeTimeAt(1), LocalDateTime.of(2026, 3, 8, 1, 45))
        T.eq("conv.gap label2", gap.homeTimeAt(2), LocalDateTime.of(2026, 3, 8, 3, 0))
        T.eq("conv.gap label3", gap.homeTimeAt(3), LocalDateTime.of(2026, 3, 8, 3, 15))
        T.eq("conv.gap instant2", gap.instantAt(2), u(2026, 3, 8, 10, 0))
        T.eq("conv.gap spacing", gap.instantAt(3) - gap.instantAt(2), 15 * W.MIN)

        // LA fall-back overlap: 01:30 PDT ... 01:45 PDT -> 01:00 PST -> ... -> 02:00 PST.
        val ov = Converter.steps(u(2026, 11, 1, 8, 30), la)
        T.eq("conv.overlap label1", ov.homeTimeAt(1), LocalDateTime.of(2026, 11, 1, 1, 45))
        T.eq("conv.overlap label2", ov.homeTimeAt(2), LocalDateTime.of(2026, 11, 1, 1, 0))
        T.eq("conv.overlap label6", ov.homeTimeAt(6), LocalDateTime.of(2026, 11, 1, 2, 0))
        T.eq("conv.overlap instant2", ov.instantAt(2), u(2026, 11, 1, 9, 0))
        T.eq("conv.overlap monotonic", (ov.minSteps until ov.maxSteps).all { ov.instantAt(it) < ov.instantAt(it + 1) }, true)
        T.eq("conv.overlap count", ov.count, 193)

        // Lord Howe 30-minute gap: 01:50 (+10:30) -> mark 1 lands on 02:30 (+11:00).
        val lh = Converter.steps(u(2026, 10, 3, 15, 20), W.z("Australia/Lord_Howe"))
        T.eq("conv.lordhowe base", lh.gridBaseEpochMs, u(2026, 10, 3, 15, 15))
        T.eq("conv.lordhowe label1", lh.homeTimeAt(1), LocalDateTime.of(2026, 10, 4, 2, 30))
        T.eq("conv.lordhowe label-1", lh.homeTimeAt(-1), LocalDateTime.of(2026, 10, 4, 1, 45))

        // Kathmandu +5:45 grid follows local wall clock (14:07 local -> base 14:00 local).
        val kt = Converter.steps(u(2026, 1, 1, 8, 22), W.z("Asia/Kathmandu"))
        T.eq("conv.kathmandu base label", kt.homeTimeAt(-1), LocalDateTime.of(2026, 1, 1, 14, 0))

        // Other steps / ranges.
        val h = Converter.steps(now, la, 60, 1)
        T.eq("conv.60/1 bounds", Triple(h.maxSteps, h.minSteps, h.count), Triple(1, -1, 3))
        T.eq("conv.60/1 at-1", h.instantAt(-1), u(2026, 11, 9, 22, 0))
        T.eq("conv.60/1 at1", h.instantAt(1), u(2026, 11, 9, 23, 0))
        val five = Converter.steps(now, la, 5, 24)
        T.eq("conv.5/24 bounds", Pair(five.maxSteps, five.minSteps), Pair(288, -288))
        T.eq("conv.5/24 at-1", five.instantAt(-1), u(2026, 11, 9, 22, 5))
        T.test("conv.bad step 7") { try { Converter.steps(now, la, 7); false } catch (e: IllegalArgumentException) { true } }
        T.test("conv.bad step 0") { try { Converter.steps(now, la, 0); false } catch (e: IllegalArgumentException) { true } }
        T.test("conv.bad step 1440") { try { Converter.steps(now, la, 1440); false } catch (e: IllegalArgumentException) { true } }
        T.test("conv.bad range 0") { try { Converter.steps(now, la, 15, 0); false } catch (e: IllegalArgumentException) { true } }
        T.test("conv.bad range 169") { try { Converter.steps(now, la, 15, 169); false } catch (e: IllegalArgumentException) { true } }

        // alarmFor.
        val a1 = Converter.alarmFor(u(2026, 11, 1, 9, 0), la)
        T.eq("conv.alarm overlap later", listOf<Any>(a1.date, a1.hour, a1.minute, a1.laterOfOverlap), listOf<Any>(LocalDate.of(2026, 11, 1), 1, 0, true))
        val a2 = Converter.alarmFor(u(2026, 11, 1, 8, 30), la)
        T.eq("conv.alarm overlap earlier", listOf<Any>(a2.hour, a2.minute, a2.laterOfOverlap), listOf<Any>(1, 30, false))
        val a3 = Converter.alarmFor(u(2026, 3, 8, 10, 0), la)
        T.eq("conv.alarm after gap", listOf<Any>(a3.date, a3.hour, a3.minute, a3.laterOfOverlap), listOf<Any>(LocalDate.of(2026, 3, 8), 3, 0, false))
        val a4 = Converter.alarmFor(u(2026, 11, 9, 22, 7, 30), la)
        T.eq("conv.alarm ceil minute", listOf<Any>(a4.hour, a4.minute, a4.epochMs), listOf<Any>(14, 8, u(2026, 11, 9, 22, 8)))
        val a5 = Converter.alarmFor(u(2026, 11, 9, 22, 7), la)
        T.eq("conv.alarm exact minute", Pair(a5.minute, a5.epochMs), Pair(7, u(2026, 11, 9, 22, 7)))
        val a6 = Converter.alarmFor(u(2026, 11, 10, 7, 45), la)
        T.eq("conv.alarm crosses date", listOf<Any>(a6.date, a6.hour, a6.minute), listOf<Any>(LocalDate.of(2026, 11, 9), 23, 45))
        val a7 = Converter.alarmFor(u(2026, 11, 9, 22, 0), W.TPE)
        T.eq("conv.alarm taipei", listOf<Any>(a7.date, a7.hour, a7.minute), listOf<Any>(LocalDate.of(2026, 11, 10), 6, 0))
    }
}
