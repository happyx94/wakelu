package com.lulabs.wakelu.clocks.timer

import java.util.Locale

/*
 * Wakelu 0.4 "Clocks" (lane E1): timer presets (one-tap chips, SPEC §3) and the ordered world-clock city list
 * (opaque keys owned by lane E2). PURE KOTLIN; pure list transitions returning [ListStep].
 */

/** Result of a list transition: the new list, why it was refused (null = applied) and the item concerned (the new
 *  preset id for add; the existing one for DUPLICATE). */
data class ListStep<T>(val items: List<T>, val refusal: Refusal? = null, val id: String? = null) {
    val ok: Boolean get() = refusal == null
}

/** A timer preset. [name] "" = shown as its duration (e.g. "5:00"). [lengthMs] whole seconds, 1 s..99:59:59. */
data class Preset(val id: String, val name: String = "", val lengthMs: Long)

/** Preset list rules: at most [MAX], unique ids, no two presets with the same length AND name (names compared
 *  case-insensitively after cleaning). */
object Presets {
    const val MAX = 24

    /** 1, 3, 5, 10, 15, 30 min, unnamed, with fixed ids (so a MERGE restore never duplicates them). */
    val DEFAULTS: List<Preset> = listOf(1, 3, 5, 10, 15, 30).map { Preset("default-${it}m", "", it * 60_000L) }

    /** Dedupe key: same length and the same name ignoring case. */
    fun sameAs(a: Preset, lengthMs: Long, name: String): Boolean =
        a.lengthMs == lengthMs && a.name.lowercase(Locale.ROOT) == name.lowercase(Locale.ROOT)

    fun find(list: List<Preset>, id: String): Preset? = list.firstOrNull { it.id == id }

    /** Add a preset at the end (e.g. "add current as preset"). Refused: BAD_LENGTH, DUPLICATE (id = the existing one),
     *  TOO_MANY (24), BAD_ID. */
    fun add(list: List<Preset>, lengthMs: Long, name: String, newId: () -> String = TimerEngine::randomId): ListStep<Preset> {
        if (!TimerEngine.lengthOk(lengthMs)) return ListStep(list, Refusal.BAD_LENGTH)
        val n = TimerEngine.cleanName(name)
        list.firstOrNull { sameAs(it, lengthMs, n) }?.let { return ListStep(list, Refusal.DUPLICATE, it.id) }
        if (list.size >= MAX) return ListStep(list, Refusal.TOO_MANY)
        var id: String? = null
        for (k in 0 until 3) {
            val c = newId()
            if (TimerEngine.idOk(c) && list.none { it.id == c }) { id = c; break }
        }
        if (id == null) return ListStep(list, Refusal.BAD_ID)
        return ListStep(list + Preset(id, n, lengthMs), null, id)
    }

    /** Rename (cleaned). DUPLICATE when another preset of the same length already has that name. */
    fun rename(list: List<Preset>, id: String, name: String): ListStep<Preset> {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return ListStep(list, Refusal.NOT_FOUND, id)
        val p = list[i]
        val n = TimerEngine.cleanName(name)
        list.firstOrNull { it.id != id && sameAs(it, p.lengthMs, n) }?.let { return ListStep(list, Refusal.DUPLICATE, it.id) }
        return ListStep(list.replacedAt(i, p.copy(name = n)), null, id)
    }

    fun delete(list: List<Preset>, id: String): ListStep<Preset> {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return ListStep(list, Refusal.NOT_FOUND, id)
        return ListStep(list.filterIndexed { k, _ -> k != i }, null, id)
    }

    /** Move preset [id] to position [toIndex] (0-based, in the list without it — i.e. its final index). */
    fun move(list: List<Preset>, id: String, toIndex: Int): ListStep<Preset> = moveItem(list, list.indexOfFirst { it.id == id }, toIndex, id)
}

/** The ordered world-clock city list: opaque keys (lane E2 defines them), the user's order, no duplicates, <= 30. */
object CityKeys {
    const val MAX = 30
    const val KEY_MAX = 64

    /** 1..64 chars, no surrounding spaces, no control / bidi characters, no lone surrogates. */
    fun keyOk(key: String): Boolean = key.length <= KEY_MAX && TimerEngine.idOk(key)

    /** Append [key]. Refused: BAD_ID (malformed), DUPLICATE, TOO_MANY. */
    fun add(list: List<String>, key: String): ListStep<String> {
        if (!keyOk(key)) return ListStep(list, Refusal.BAD_ID, key)
        if (key in list) return ListStep(list, Refusal.DUPLICATE, key)
        if (list.size >= MAX) return ListStep(list, Refusal.TOO_MANY, key)
        return ListStep(list + key, null, key)
    }

    fun remove(list: List<String>, key: String): ListStep<String> =
        if (key !in list) ListStep(list, Refusal.NOT_FOUND, key) else ListStep(list - key, null, key)

    /** Remove every key in [keys] (multi-select delete); keys not in the list are ignored. */
    fun removeAll(list: List<String>, keys: Collection<String>): ListStep<String> {
        val drop = keys.toHashSet()
        return ListStep(list.filter { it !in drop })
    }

    /** Move [key] to final index [toIndex]. */
    fun move(list: List<String>, key: String, toIndex: Int): ListStep<String> = moveItem(list, list.indexOf(key), toIndex, key)

    /** A clean list from any input: invalid keys and later duplicates dropped, cut at [MAX]. */
    fun sanitize(keys: List<String>): List<String> {
        val seen = LinkedHashSet<String>()
        for (k in keys) { if (seen.size >= MAX) break; if (keyOk(k)) seen += k }
        return seen.toList()
    }
}

private fun <T> moveItem(list: List<T>, from: Int, toIndex: Int, id: String): ListStep<T> {
    if (from < 0) return ListStep(list, Refusal.NOT_FOUND, id)
    if (toIndex < 0 || toIndex >= list.size) return ListStep(list, Refusal.BAD_INDEX, id)
    val out = ArrayList(list)
    val x = out.removeAt(from)
    out.add(toIndex, x)
    return ListStep(out, null, id)
}
