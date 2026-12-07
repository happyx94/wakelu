package com.lulabs.wakelu.test.clocks.backup

import com.lulabs.wakelu.backup.*
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.test.clocks.backup.v1.Backup as V1

/* Lane B: named cases for backup format v2 (DECISIONS D-B1). V1 = the unchanged 0.2 / Link 0.3 Backup (re-packaged copy,
 * V1Backup.kt) — the byte-for-byte oracle for everything that is not a CLOCKS doc. */
object Cases {
    const val H1 = "{\"format\":\"wakelu.backup\",\"version\":1"
    const val H2 = "{\"format\":\"wakelu.backup\",\"version\":2"

    fun dec(s: String): Decoded = Backup.decode(s)
    fun ok(s: String): Decoded.Ok? = Backup.decode(s) as? Decoded.Ok
    fun err(s: String): DecodeError? = (Backup.decode(s) as? Decoded.Err)?.code
    fun top(s: String): Map<String, JsonValue> = ((MiniJson.parse(s) as JsonParse.Ok).value as JObj).fields
    fun withClocks(doc: BackupDoc, c: JObj = ClocksGen.SAMPLE): BackupDoc = doc.copy(sections = doc.sections + Section.CLOCKS, clocks = c)
    fun restore(doc: BackupDoc, onto: StoreData = StoreData(), mode: RestoreMode = RestoreMode.REPLACE): Pair<StoreData, RestoreReport> =
        Restore.apply(onto, doc, mode, F.NOW, F.ZONE, F.gen())

    /** server/src/mirror.js check() for `doc` (lines 15-25, 170-185), the parts the encoder decides: exact key set
     *  (DOC_REQUIRED + DOC_OPTIONAL; "sections" is added by LinkWire.filterDoc), format, version === 1. */
    val MIRROR_DOC_KEYS = setOf("format", "version", "sections", "exportedAt", "zone", "appVersionName", "appVersionCode",
        "alarms", "groups", "daysOff", "truncated")
    fun mirrorDocOk(wire: String): Boolean {
        val t = top(wire)
        return MIRROR_DOC_KEYS.containsAll(t.keys) && t["format"] == JStr("wakelu.backup") && t["version"] == JLong(1)
    }

    private val st = F.base()
    private val doc = Backup.fromStore(st, F.NOW, F.ZONE, "0.4.0", 40)

    fun run() {
        constants(); versions(); roundTrip(); noClocksV2(); nonObject(); fixtures(); link(); limits()
    }

    // ------------------------------------------------------------------------------------------------ API
    private fun constants() {
        T.eq("const.version-1", Backup.VERSION, 1)
        T.eq("const.version-clocks-2", Backup.VERSION_CLOCKS, 2)
        T.eq("const.max-read-2", Backup.MAX_READ_VERSION, 2)
        T.eq("const.all-unchanged", Backup.ALL, setOf(Section.ALARMS, Section.DAYS_OFF, Section.SETTINGS))
        T.eq("const.sync-unchanged", Backup.SYNC, setOf(Section.ALARMS, Section.DAYS_OFF))
        T.eq("const.max-bytes-unchanged", Backup.MAX_BYTES, 1 shl 20)
        T.eq("const.section-order", Section.values().toList(), listOf(Section.ALARMS, Section.DAYS_OFF, Section.SETTINGS, Section.CLOCKS))
        T.eq("const.v1-oracle-constants", listOf(V1.FORMAT, V1.VERSION, V1.MAX_BYTES, V1.MAX_ALARMS), listOf<Any>(Backup.FORMAT, Backup.VERSION, Backup.MAX_BYTES, Backup.MAX_ALARMS))
        T.test("const.doc-clocks-default-null") { BackupDoc(1, 0, "", "", 0, emptySet()).clocks == null }
        T.test("const.fromstore-no-clocks") { doc.clocks == null && Section.CLOCKS !in doc.sections && doc.version == 1 }
    }

    // ------------------------------------------------------------------------------------------------ (e) versions
    private fun versions() {
        T.eq("ver.3-too-new", err("{\"format\":\"wakelu.backup\",\"version\":3}"), DecodeError.TOO_NEW)
        T.eq("ver.3-detail", dec("{\"format\":\"wakelu.backup\",\"version\":3}"), Decoded.Err(DecodeError.TOO_NEW, "version 3"))
        T.eq("ver.3-with-clocks-too-new", err("{\"format\":\"wakelu.backup\",\"version\":3,\"clocks\":{}}"), DecodeError.TOO_NEW)
        T.eq("ver.max-long-too-new", err("{\"format\":\"wakelu.backup\",\"version\":9223372036854775807}"), DecodeError.TOO_NEW)
        for ((name, v) in listOf("0" to "0", "negative" to "-1", "string" to "\"2\"", "float-2" to "2.0", "float-1.5" to "1.5",
                                 "null" to "null", "bigint" to "9223372036854775808", "object" to "{\"v\":2}")) {
            val s = "{\"format\":\"wakelu.backup\",\"version\":$v}"
            T.eq("ver.as-0.2.$name", dec(s), V1.decode(s))
        }
        T.eq("ver.as-0.2.missing", dec("{\"format\":\"wakelu.backup\"}"), V1.decode("{\"format\":\"wakelu.backup\"}"))
        T.test("ver.2-minimal-ok") { ok("$H2}")!!.let { it.doc.version == 2 && it.doc.sections.isEmpty() && it.doc.clocks == null && it.warnings.isEmpty() } }
        T.test("ver.1-minimal-ok") { ok("$H1}")!!.let { it.doc.version == 1 && it.doc.sections.isEmpty() && it.warnings.isEmpty() } }
        T.eq("ver.2-broken-alarms-still-broken", err("$H2,\"alarms\":{},\"clocks\":{}}"), DecodeError.BROKEN)
        T.eq("ver.2-wrong-format-not-wakelu", err("{\"format\":\"wakelu.changes\",\"version\":2,\"clocks\":{}}"), DecodeError.NOT_WAKELU)
        // D-B1 consequence: a v2 file on a 0.2 / 0.3 phone = "made by a newer Wakelu" (the 0.2 behaviour, unchanged).
        T.eq("ver.2-on-0.2-too-new", (V1.decode("$H2}") as? Decoded.Err)?.code, DecodeError.TOO_NEW)
        T.eq("ver.2-clocks-doc-on-0.2-too-new", (V1.decode(Backup.encode(withClocks(doc))) as? Decoded.Err)?.code, DecodeError.TOO_NEW)
    }

    // ------------------------------------------------------------------------------------------------ (c) v2 round trip
    private fun roundTrip() {
        val dc = withClocks(doc)
        val text = Backup.encode(dc)
        val compact = Backup.encode(dc, pretty = false)
        val t = top(text)
        T.eq("rt.version-field-2", t["version"], JLong(2))
        T.eq("rt.key-order", t.keys.toList(), listOf("format", "version", "exportedAt", "zone", "appVersionName", "appVersionCode",
            "groups", "alarms", "daysOff", "settings", "clocks"))
        T.eq("rt.clocks-written", t["clocks"], ClocksGen.SAMPLE)
        val d = ok(text)
        T.test("rt.decode-ok-no-warnings") { d != null && d.warnings.isEmpty() }
        T.eq("rt.sections-include-clocks", d?.doc?.sections, Backup.ALL + Section.CLOCKS)
        T.eq("rt.clocks-equal", d?.doc?.clocks, ClocksGen.SAMPLE)
        T.eq("rt.doc-version-2", d?.doc?.version, 2)
        T.eq("rt.doc-equal", d?.doc, dc.copy(version = 2))
        T.eq("rt.compact-doc-equal", ok(compact)?.doc, dc.copy(version = 2))
        T.test("rt.newline-rules") { text.endsWith("}\n") && !compact.endsWith("\n") }
        T.test("rt.reencode-stable") { Backup.encode(d!!.doc) == text && Backup.encode(d.doc, false) == compact }
        // The v2 bytes = the 0.2 bytes with version 2 and "clocks" appended last; nothing else differs.
        val v1c = V1.encode(doc, false)
        T.eq("rt.compact-is-0.2-plus-clocks", compact,
            v1c.dropLast(1).replaceFirst("\"version\":1,", "\"version\":2,") + ",\"clocks\":" + MiniJson.write(ClocksGen.SAMPLE) + "}")
        val inner = MiniJson.write(MiniJson.obj("clocks" to ClocksGen.SAMPLE), true).removePrefix("{\n").removeSuffix("\n}")
        T.eq("rt.pretty-is-0.2-plus-clocks", text,
            V1.encode(doc).removeSuffix("\n}\n").replaceFirst("\"version\": 1,", "\"version\": 2,") + ",\n" + inner + "\n}\n")
        // CLOCKS alone
        val only = Backup.fromStore(st, F.NOW, F.ZONE, "0.4.0", 40, setOf(Section.CLOCKS)).copy(clocks = ClocksGen.SAMPLE)
        T.eq("rt.clocks-only.keys", top(Backup.encode(only)).keys.toList(),
            listOf("format", "version", "exportedAt", "zone", "appVersionName", "appVersionCode", "clocks"))
        T.test("rt.clocks-only.decode") { ok(Backup.encode(only))!!.let { it.doc.sections == setOf(Section.CLOCKS) && it.doc.clocks == ClocksGen.SAMPLE && it.doc.alarms.isEmpty() && it.doc.daysOff == null && it.warnings.isEmpty() } }
        T.eq("rt.clocks-only.restore-touches-nothing", restore(ok(Backup.encode(only))!!.doc, st), restore(only.copy(sections = emptySet(), clocks = null), st))
        T.test("rt.empty-clocks-object") { val s = Backup.encode(withClocks(doc, JObj(emptyMap()))); top(s)["version"] == JLong(2) && "\"clocks\": {}" in s && ok(s)!!.doc.let { it.clocks == JObj(emptyMap()) && Section.CLOCKS in it.sections } }
        val uni = MiniJson.obj("name" to JStr("煮蛋 🥚 \"q\" \\ \u2028 \u0007 </script>"), "neg0" to JDouble(-0.0), "min" to JLong(Long.MIN_VALUE),
            "d" to JDouble(2.5e-300), "nested" to JArr(listOf(JNull, JBool(false), MiniJson.obj("城市" to JArr(listOf(JStr("Asia/Taipei")))))))
        T.eq("rt.unicode-numbers-nested", ok(Backup.encode(withClocks(doc, uni)))?.doc?.clocks, uni)
        T.eq("rt.unicode-compact", ok(Backup.encode(withClocks(doc, uni), false))?.doc?.clocks, uni)
        T.eq("rt.lone-surrogate-written-fffd", ok(Backup.encode(withClocks(doc, MiniJson.obj("n" to JStr("a\uD800b")))))?.doc?.clocks, MiniJson.obj("n" to JStr("a\uFFFDb")))
        T.eq("rt.nan-written-null", ok(Backup.encode(withClocks(doc, MiniJson.obj("x" to JDouble(Double.NaN)))))?.doc?.clocks, MiniJson.obj("x" to JNull))
        // Restore (alarms / days off / settings) is unaffected by the clocks section.
        T.eq("rt.restore-replace-ignores-clocks", restore(d!!.doc), restore(doc))
        T.eq("rt.restore-merge-ignores-clocks", restore(d.doc, F.base(), RestoreMode.MERGE), restore(doc, F.base(), RestoreMode.MERGE))
        // encode decides by sections + clocks, never by doc.version.
        T.eq("rt.doc-version-2-ignored", Backup.encode(doc.copy(version = 2)), V1.encode(doc))
        T.eq("rt.doc-version-7-ignored", Backup.encode(doc.copy(version = 7), false), V1.encode(doc, false))
        T.eq("rt.clocks-without-section-0.2-bytes", Backup.encode(doc.copy(clocks = ClocksGen.SAMPLE)), V1.encode(doc))
        T.eq("rt.section-without-clocks-0.2-bytes", Backup.encode(doc.copy(sections = doc.sections + Section.CLOCKS)), V1.encode(doc))
        T.eq("rt.values-sections-0.2-bytes", Backup.encode(Backup.fromStore(st, F.NOW, F.ZONE, "0.3.0", 31, Section.values().toSet()), false),
            V1.encode(V1.fromStore(st, F.NOW, F.ZONE, "0.3.0", 31, Backup.ALL), false))
    }

    // ------------------------------------------------------------------------------------------------ (d) v2, no clocks
    private fun noClocksV2() {
        val v1text = V1.encode(doc)
        val v2text = v1text.replaceFirst("\"version\": 1,", "\"version\": 2,")
        val a = ok(v2text)
        val b = V1.decode(v1text) as? Decoded.Ok
        T.test("v2noclk.text-differs-only-in-version") { v2text != v1text && v2text.length == v1text.length }
        T.test("v2noclk.ok-no-warnings") { a != null && a.warnings.isEmpty() }
        T.eq("v2noclk.version-2", a?.doc?.version, 2)
        T.eq("v2noclk.sections-all", a?.doc?.sections, Backup.ALL)
        T.eq("v2noclk.same-doc-as-0.2", a?.doc, b?.doc?.copy(version = 2))
        T.eq("v2noclk.reencode-is-v1-bytes", a?.let { Backup.encode(it.doc) }, v1text)
        T.eq("v2noclk.restore-same", a?.let { restore(it.doc) }, b?.let { restore(it.doc) })
        val al = ",\"groups\":[],\"alarms\":[{\"hour\":7,\"minute\":0,\"days\":31}]}"
        T.test("v2noclk.alarms-only") { ok("$H2$al")!!.doc.let { it.sections == setOf(Section.ALARMS) && it.alarms.single().hour == 7 && it.clocks == null } }
        T.eq("v2noclk.alarms-only-same-as-0.2", ok("$H2$al")?.doc?.copy(version = 1), (V1.decode("$H1$al") as? Decoded.Ok)?.doc)
    }

    // ------------------------------------------------------------------------------------------------ (f) bad clocks values
    private fun nonObject() {
        val body = ",\"groups\":[],\"alarms\":[{\"uuid\":\"${F.U1}\",\"hour\":6,\"minute\":45,\"days\":31,\"label\":\"Work\"}]"
        val ref = (V1.decode("$H1$body}") as Decoded.Ok).doc
        T.test("nonobj.ref-has-alarm") { ref.alarms.single().let { it.hour == 6 && it.minute == 45 } }
        for ((name, v) in listOf("array" to "[1,{\"a\":2}]", "string" to "\"clocks\"", "null" to "null", "number" to "7",
                                 "bool" to "true", "empty-array" to "[]")) {
            val r = ok("$H2$body,\"clocks\":$v}")
            T.test("nonobj.$name.ok-warned") { r != null && r.warnings.any { "doc.clocks" in it } }
            T.test("nonobj.$name.ignored") { r != null && r.doc.clocks == null && Section.CLOCKS !in r.doc.sections }
            T.eq("nonobj.$name.alarms-intact", r?.doc?.copy(version = 1), ref)
        }
        T.eq("nonobj.array.restore-same", ok("$H2$body,\"clocks\":[]}")?.let { restore(it.doc) }, restore(ref))
        T.test("nonobj.not-truncated") { ok("$H2$body,\"clocks\":[]}")!!.doc.truncated == false }
        // lenient: a version 1 file that carries a clocks object is read too, with a warning
        val v1c = ok("$H1$body,\"clocks\":${MiniJson.write(ClocksGen.SAMPLE)}}")
        T.eq("lenient.v1-clocks.read", v1c?.doc?.clocks, ClocksGen.SAMPLE)
        T.eq("lenient.v1-clocks.sections", v1c?.doc?.sections, setOf(Section.ALARMS, Section.CLOCKS))
        T.test("lenient.v1-clocks.warned") { v1c!!.warnings.any { "doc.clocks" in it && "version 1" in it } }
        T.eq("lenient.v1-clocks.version-kept-1", v1c?.doc?.version, 1)
        T.eq("lenient.v1-clocks.alarms-intact", v1c?.doc?.copy(sections = setOf(Section.ALARMS), clocks = null), ref)
        T.test("lenient.v1-clocks.0.2-ignored-it") { (V1.decode("$H1$body,\"clocks\":{\"x\":1}}") as Decoded.Ok).doc == ref }
        T.test("lenient.v1-clocks-array-ignored") { ok("$H1$body,\"clocks\":[]}")!!.let { it.doc.clocks == null && it.warnings.any { w -> "doc.clocks" in w } } }
        T.eq("lenient.dup-clocks-key-not-json", err("$H2,\"clocks\":{},\"clocks\":{}}"), DecodeError.NOT_JSON)
        T.test("lenient.opaque-inner-no-warnings") { ok("$H2,\"clocks\":{\"timers\":\"x\",\"version\":99}}")!!.let { it.warnings.isEmpty() && it.doc.clocks == MiniJson.obj("timers" to JStr("x"), "version" to JLong(99)) } }
        T.test("lenient.v2-clocks-no-warning") { ok("$H2,\"clocks\":{}}")!!.let { it.warnings.isEmpty() && it.doc.sections == setOf(Section.CLOCKS) } }
    }

    // ------------------------------------------------------------------------------------------------ (b) 0.2 golden files
    private fun fixtures() {
        for ((name, text) in Fixtures.ALL_V1) {
            val a = dec(text)
            T.test("fx.$name.ok") { a is Decoded.Ok }
            T.eq("fx.$name.same-as-0.2", a, V1.decode(text))
            T.test("fx.$name.v1-no-clocks") { (a as? Decoded.Ok)?.doc?.let { it.clocks == null && Section.CLOCKS !in it.sections && it.version == 1 } == true }
            T.test("fx.$name.reencode-same-as-0.2") { (a as Decoded.Ok).doc.let { Backup.encode(it) == V1.encode(it) && Backup.encode(it, false) == V1.encode(it, false) } }
        }
        val full = ok(Fixtures.FULL)!!
        T.eq("fx.full.sections-all", full.doc.sections, Backup.ALL)
        T.eq("fx.full.no-warnings", full.warnings, emptyList<String>())
        T.test("fx.full.values") {
            full.doc.alarms.single().let { it.hour == 6 && it.minute == 30 && it.days == 31 && it.series?.count == 3 && it.updatedBy == "agent:aide" } &&
                full.doc.groups.single().name == "Work" && full.doc.groupUuidOf.size == 1 && full.doc.daysOff!!.ranges.size == 1 &&
                full.doc.settings!!.upcomingLeadMin == 30
        }
        T.eq("fx.full.reencode-golden-bytes", Backup.encode(full.doc), Fixtures.FULL)
        T.test("fx.full.restores") { restore(full.doc).second.let { it.added == 1 && it.daysOffRestored && it.settingsRestored } }
        val up = Backup.encode(withClocks(full.doc))
        T.test("fx.full.upgrade-to-v2-keeps-everything") { ok(up)!!.doc.let { it.version == 2 && it.copy(version = 1, sections = it.sections - Section.CLOCKS, clocks = null) == full.doc } }
        T.eq("fx.full.upgraded-on-0.2-too-new", (V1.decode(up) as? Decoded.Err)?.code, DecodeError.TOO_NEW)
        T.test("fx.truncated.flag") { ok(Fixtures.TRUNCATED)!!.doc.truncated }
        T.test("fx.with-warnings.warned") { ok(Fixtures.WITH_WARNINGS)!!.let { it.warnings.size >= 2 && it.doc.alarms.size == 2 } }
    }

    // ------------------------------------------------------------------------------------------------ (g) Link wire shape
    private fun link() {
        val sync = Backup.fromStore(st, F.NOW, F.ZONE, "0.4.0", 40, Backup.SYNC)
        val wire = Backup.encode(sync.copy(clocks = ClocksGen.SAMPLE), pretty = false)
        val t = top(wire)
        T.eq("link.version-1", t["version"], JLong(1))
        T.test("link.no-clocks-key") { "clocks" !in t && "\"clocks\"" !in wire }
        T.test("link.keys-allowed-by-mirror") { MIRROR_DOC_KEYS.containsAll(t.keys) }
        T.test("link.mirror-check") { mirrorDocOk(wire) }
        T.eq("link.bytes-as-0.3", wire, V1.encode(V1.fromStore(st, F.NOW, F.ZONE, "0.4.0", 40, Backup.SYNC), pretty = false))
        T.eq("link.pretty-bytes-as-0.3", Backup.encode(sync.copy(clocks = ClocksGen.SAMPLE)), V1.encode(V1.fromStore(st, F.NOW, F.ZONE, "0.4.0", 40, Backup.SYNC)))
        T.test("link.zone-blank-as-0.3") { t["zone"] == JStr("") }
        // Documents the constraint: adding CLOCKS to Link's sections would break the server check (never do it).
        T.test("link.sync-plus-clocks-would-be-rejected") { !mirrorDocOk(Backup.encode(sync.copy(sections = Backup.SYNC + Section.CLOCKS, clocks = ClocksGen.SAMPLE), false)) }
        // Property over random stores: SYNC + a stray clocks object -> mirror-acceptable and the 0.3 bytes.
        var bad = 0
        var first = ""
        val r = java.util.Random(31)
        for (k in 0 until 300) {
            val d = RandStore(3000L + k).store()
            val w = Backup.encode(Backup.fromStore(d, F.NOW, F.ZONE, "0.4.0", 40, Backup.SYNC).copy(clocks = ClocksGen.clocks(r)), pretty = false)
            val w0 = V1.encode(V1.fromStore(d, F.NOW, F.ZONE, "0.4.0", 40, Backup.SYNC), pretty = false)
            if (!mirrorDocOk(w) || w != w0) { bad++; if (first.isEmpty()) first = "seed ${3000L + k}" }
        }
        T.check("link.prop-300-random-stores", bad == 0) { "$bad bad, first $first" }
    }

    // ------------------------------------------------------------------------------------------------ limits
    private fun limits() {
        // Depth: the doc is level 1, the clocks object level 2, MiniJson.MAX_DEPTH = 32 -> clocks may nest 31 levels.
        T.eq("limit.depth-31-levels-ok", ok(Backup.encode(withClocks(doc, ClocksGen.nest(31)), false))?.doc?.clocks, ClocksGen.nest(31))
        T.eq("limit.depth-32-levels-not-json", err(Backup.encode(withClocks(doc, ClocksGen.nest(32)), false)), DecodeError.NOT_JSON)
        // Size: MAX_BYTES (1 MiB) is for the whole file, clocks included (unchanged rule).
        fun pad(n: Int) = MiniJson.obj("pad" to JStr("x".repeat(n)))
        val room = Backup.MAX_BYTES - MiniJson.utf8Length(Backup.encode(withClocks(doc, pad(0)), false)).toInt()
        val atMax = Backup.encode(withClocks(doc, pad(room)), false)
        T.test("limit.size-exactly-max-ok") { MiniJson.utf8Length(atMax) == Backup.MAX_BYTES.toLong() && ok(atMax) != null }
        T.eq("limit.size-max-plus-1-too-big", err(Backup.encode(withClocks(doc, pad(room + 1)), false)), DecodeError.TOO_BIG)
    }
}
