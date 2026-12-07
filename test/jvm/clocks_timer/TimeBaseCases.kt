package com.lulabs.wakelu.test.clocks.timer

import com.lulabs.wakelu.clocks.timer.Anchor
import com.lulabs.wakelu.clocks.timer.Clock
import com.lulabs.wakelu.clocks.timer.Now
import com.lulabs.wakelu.test.clocks.timer.F.W0

/* SPEC §2 time base: elapsedSince / rebase / saturating helpers. */
object TimeBaseCases {
    fun run() {
        val a = Anchor(1_000, W0, 1)
        T.eq("tb.same-boot", Clock.elapsedSince(a, Now(5_000, W0 + 4_000, 1)), 4_000L)
        T.eq("tb.same-boot.wall-jump-forward-ignored", Clock.elapsedSince(a, Now(5_000, W0 + 1_000_000_000, 1)), 4_000L)
        T.eq("tb.same-boot.wall-jump-back-ignored", Clock.elapsedSince(a, Now(5_000, W0 - 1_000_000_000, 1)), 4_000L)
        T.eq("tb.same-boot.zero", Clock.elapsedSince(a, Now(1_000, W0, 1)), 0L)
        T.eq("tb.other-boot.wall", Clock.elapsedSince(a, Now(500, W0 + 60_000, 2)), 60_000L)
        T.eq("tb.other-boot.wall-back-clamped", Clock.elapsedSince(a, Now(500, W0 - 5_000, 2)), 0L)
        // addition to SPEC §2: same boot id but the elapsed clock went backwards = a reboot -> wall rule
        val b = Anchor(100_000, W0, 7)
        T.eq("tb.same-id-elapsed-back.wall-rule", Clock.elapsedSince(b, Now(2_000, W0 + 300_000, 7)), 300_000L)
        T.eq("tb.same-id-elapsed-back.wall-back", Clock.elapsedSince(b, Now(2_000, W0 - 1, 7)), 0L)
        T.eq("tb.sameBoot.true", Clock.sameBoot(a, Now(1_000, 0, 1)), true)
        T.eq("tb.sameBoot.false-id", Clock.sameBoot(a, Now(9_000, 0, 2)), false)
        T.eq("tb.sameBoot.false-back", Clock.sameBoot(a, Now(999, 0, 1)), false)
        T.eq("tb.virtual-negative-elapsed", Clock.elapsedSince(Anchor(-97_000, W0, 2), Now(3_000, W0 + 1, 2)), 100_000L)
        // rebase
        val n1 = Now(5_000, W0 + 999_999, 1)
        T.eq("tb.rebase.same-boot", Clock.rebase(a, n1), Anchor(1_000, W0 + 999_999 - 4_000, 1))
        val c = Anchor(50_000, W0, 1)
        val n2 = Now(3_000, W0 + 100_000, 2)
        val rc = Clock.rebase(c, n2)
        T.eq("tb.rebase.other-boot", rc, Anchor(-97_000, W0, 2))
        T.eq("tb.rebase.preserves.same", Clock.elapsedSince(Clock.rebase(a, n1), n1), Clock.elapsedSince(a, n1))
        T.eq("tb.rebase.preserves.other", Clock.elapsedSince(rc, n2), Clock.elapsedSince(c, n2))
        T.eq("tb.rebase.idempotent", Clock.rebase(rc, n2), rc)
        T.eq("tb.rebase.then-elapsed-rules", Clock.elapsedSince(rc, Now(8_000, W0 + 105_000 + 86_400_000, 2)), 105_000L)
        T.eq("tb.rebase.clamped-wall", Clock.rebase(Anchor(9, W0 + 1_000_000, 1), Now(4_000, W0, 2)), Anchor(4_000, W0, 2))
        T.eq("tb.anchor.of", Anchor.of(Now(1, 2, 3)), Anchor(1, 2, 3))
        T.eq("tb.shift", Clock.shift(Anchor(10, 20, 4), 5), Anchor(15, 25, 4))
        // saturating arithmetic
        T.eq("tb.satSub.plain", Clock.satSub(5, 3), 2L)
        T.eq("tb.satSub.max", Clock.satSub(Long.MAX_VALUE, -1), Long.MAX_VALUE)
        T.eq("tb.satSub.min", Clock.satSub(Long.MIN_VALUE, 1), Long.MIN_VALUE)
        T.eq("tb.satAdd.plain", Clock.satAdd(2, 3), 5L)
        T.eq("tb.satAdd.max", Clock.satAdd(Long.MAX_VALUE, 1), Long.MAX_VALUE)
        T.eq("tb.satAdd.min", Clock.satAdd(Long.MIN_VALUE, -1), Long.MIN_VALUE)
        T.eq("tb.extreme.no-overflow", Clock.elapsedSince(Anchor(Long.MIN_VALUE, Long.MIN_VALUE, 1), Now(Long.MAX_VALUE, Long.MAX_VALUE, 2)), Long.MAX_VALUE)
        T.eq("tb.extreme.negative-clamped", Clock.elapsedSince(Anchor(0, Long.MAX_VALUE, 1), Now(0, Long.MIN_VALUE, 2)), 0L)
    }
}
