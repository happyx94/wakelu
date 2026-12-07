package com.lulabs.wakelu.test.clocks.world

import com.lulabs.wakelu.clocks.world.CityEntry
import com.lulabs.wakelu.clocks.world.CityExtras
import com.lulabs.wakelu.clocks.world.CityFold

/** 1.0 lane FXA: P2-N5 — the EN label of America/Sao_Paulo is "São Paulo" (ICU 74 gives "Sao Paulo"). */
object V10FxaWorldCases {
    fun run() {
        T.eq("v10fxa.n5.sao-paulo icu", CityExtras.enName("America/Sao_Paulo", "Sao Paulo"), "São Paulo")
        T.eq("v10fxa.n5.sao-paulo fallback", CityExtras.enName("America/Sao_Paulo", CityEntry.zoneCityPart("America/Sao_Paulo")), "São Paulo")
        T.eq("v10fxa.n5.already accented", CityExtras.enName("America/Sao_Paulo", "São Paulo"), "São Paulo")
        T.eq("v10fxa.n5.other words kept", CityExtras.enName("America/Sao_Paulo", "Sampa"), "Sampa")
        T.eq("v10fxa.n5.other zones untouched", listOf("Asia/Tokyo" to "Tokyo", "Europe/Zurich" to "Zurich", "Europe/Prague" to "Prague")
            .map { (z, n) -> CityExtras.enName(z, n) }, listOf("Tokyo", "Zurich", "Prague"))
        // never changes the words: every fixture exemplar folds to the same search form before and after
        val changed = exemplarsEn().filter { (z, n) -> CityExtras.enName(z, n) != n }
        T.eq("v10fxa.n5.fixture: only Sao Paulo changes", changed.map { it.first }, listOf("America/Sao_Paulo"))
        T.check("v10fxa.n5.fold-equal", changed.all { (z, n) -> CityFold.fold(CityExtras.enName(z, n)) == CityFold.fold(n) })
        // wiring (CityCatalog builds every exemplar's EN name through enName): clocks_world_ui V10FxaCases.wiring
    }

    /** (zone id, ICU 74 English exemplar) pairs from the fixture's exemplar table (zone \t en \t zh rows). */
    private fun exemplarsEn(): List<Pair<String, String>> = Fixtures.ICU74.lines().mapNotNull { l ->
        val p = l.split('\t'); if (p.size >= 2 && p[0].contains('/')) p[0].trim() to p[1].trim() else null
    }
}
