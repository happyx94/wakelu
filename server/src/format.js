'use strict';
// Formatting + validation helpers shared by the MCP tools (times per PROTOCOL §7).

// The server's default zone: used for times when the phone's zone is unknown. WAKELU_DEFAULT_TZ overrides it (default UTC).
const DEFAULT_TZ = (process.env.WAKELU_DEFAULT_TZ || '').trim() || 'UTC';
const DAY_NAMES = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'];
const LABEL_MAX = 40; // the phone's Rules.LABEL_MAX (UTF-16 units, like the editor's LengthFilter)
// Control chars, line/paragraph separators and bidi overrides (notification spoofing) are refused in labels.
const BAD_TEXT = /[\u0000-\u001f\u007f-\u009f\u2028\u2029\u202a-\u202e\u2066-\u2069\ufeff]/;
// Kotlin String.trim() (Char.isWhitespace = Java isWhitespace || isSpaceChar): the phone trims labels/notes with it BEFORE
// the length check (v1.3 S7 / the v1.2.1 skew). Control chars and LS/PS are refused anyway, so this effectively trims Zs.
const KT_WS = '\\t\\n\\u000b\\f\\r\\u001c-\\u001f\\u2028\\u2029\\p{Zs}';
const KT_TRIM = new RegExp(`^[${KT_WS}]+|[${KT_WS}]+$`, 'gu');
const ktTrim = (s) => s.replace(KT_TRIM, '');
// Unpaired UTF-16 surrogates (JSON "\ud800" escapes): the phone's Rules.cleanText refuses them too.
const LONE_SURROGATE = /[\ud800-\udbff](?![\udc00-\udfff])|(?<![\ud800-\udbff])[\udc00-\udfff]/;

// v1.4 R-N10: a well-formed zone id that this server's ICU does not know is accepted from the phone; every time is then
// formatted in the server's default zone (callers add a note). Cached per id (bounded).
const zoneKnown = new Map();
function knownZone(z) {
  if (typeof z !== 'string' || !z || z.length > 64) return false;
  let v = zoneKnown.get(z);
  if (v === undefined) {
    try { new Intl.DateTimeFormat('en-US', { timeZone: z }); v = true; } catch { v = false; }
    if (zoneKnown.size < 500) zoneKnown.set(z, v);
  }
  return v;
}
/** The zone times are formatted in: the phone's zone when known here, else the server's default zone. */
const fmtZone = (z) => (knownZone(z) ? z : DEFAULT_TZ);

const fmtCache = new Map();
function fmt(zone, withName) {
  const k = zone + (withName ? '|n' : '');
  let f = fmtCache.get(k);
  if (!f) {
    f = new Intl.DateTimeFormat('en-US', { timeZone: zone, weekday: 'short', month: 'short', day: 'numeric', hour: 'numeric',
      minute: '2-digit', hour12: true, ...(withName ? { timeZoneName: 'short' } : {}) });
    fmtCache.set(k, f);
  }
  return f;
}
function wall(ms, zone, withName) {
  const p = Object.fromEntries(fmt(zone, withName).formatToParts(new Date(ms)).map((x) => [x.type, x.value]));
  return `${p.weekday} ${p.month} ${p.day}, ${p.hour}:${p.minute} ${p.dayPeriod}` + (withName ? ' ' + p.timeZoneName : '');
}
/** {epochMs, phone: "Mon Nov 9, 6:30 AM (Europe/Berlin)"} */
function instant(ms, zone) {
  if (!Number.isFinite(ms) || ms <= 0) return null;
  const z = fmtZone(zone || DEFAULT_TZ);
  return { epochMs: ms, phone: `${wall(ms, z, false)} (${z})` };
}
/** v1.5.2 N7: "Mon Nov 9, 6:30 AM" in the phone's zone (the server's default zone when unknown), or null. */
const wallText = (ms, zone) => (Number.isFinite(ms) && ms > 0 ? wall(ms, fmtZone(zone || DEFAULT_TZ), false) : null);
const clock = (h, m) => `${((h + 11) % 12) + 1}:${String(m).padStart(2, '0')} ${h < 12 ? 'AM' : 'PM'}`;

/** Local date "YYYY-MM-DD" in zone, offset by addDays. */
function localDate(ms, zone, addDays = 0) {
  const p = Object.fromEntries(new Intl.DateTimeFormat('en-CA', { timeZone: fmtZone(zone || DEFAULT_TZ), year: 'numeric', month: '2-digit',
    day: '2-digit' }).formatToParts(new Date(ms)).map((x) => [x.type, x.value]));
  const d = new Date(Date.UTC(+p.year, +p.month - 1, +p.day + addDays));
  return d.toISOString().slice(0, 10);
}
function realDate(s) {
  if (typeof s !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(s)) return false;
  const d = new Date(s + 'T00:00:00Z');
  return !Number.isNaN(d.getTime()) && d.toISOString().slice(0, 10) === s;
}
/** null when ok, else reason. Dates must lie within today−1 … today+400 on the phone. */
function checkDate(s, field, now, zone) {
  if (!realDate(s)) return `bad:${field} (use YYYY-MM-DD)`;
  if (s < localDate(now, zone, -1) || s > localDate(now, zone, 400)) return `bad:${field} (must be within yesterday … 400 days ahead)`;
  return null;
}

function daysToNames(d) {
  if (Array.isArray(d)) return DAY_NAMES.filter((n) => d.map((x) => String(x).toLowerCase().slice(0, 3)).includes(n));
  const m = Number(d) || 0;
  return DAY_NAMES.filter((_, i) => m & (1 << i));
}
function repeatText(names) {
  const s = names.join(',');
  if (!names.length) return 'once';
  if (s === 'mon,tue,wed,thu,fri') return 'weekdays';
  if (s === 'sat,sun') return 'weekends';
  if (names.length === 7) return 'every day';
  return names.map((n) => n[0].toUpperCase() + n.slice(1)).join(', ');
}
const who = (by) => {
  const s = String(by || 'user');
  return s.startsWith('agent:') ? s.slice(6) : 'The user';
};

// ---- tiny JSON-Schema subset validator (the tool schemas are the single source of truth)
function validate(schema, v, path = 'arguments') {
  const types = Array.isArray(schema.type) ? schema.type : [schema.type];
  const t = v === null ? 'null' : Array.isArray(v) ? 'array' : Number.isInteger(v) ? 'integer' : typeof v;
  if (schema.type && !types.includes(t) && !(t === 'integer' && types.includes('number'))) return `${path}: expected ${types.join(' or ')}`;
  if (schema.enum && !schema.enum.includes(v)) return `${path}: must be one of ${schema.enum.join(', ')}`;
  if (t === 'integer' || t === 'number') {
    if (schema.minimum !== undefined && v < schema.minimum) return `${path}: must be ≥ ${schema.minimum}`;
    if (schema.maximum !== undefined && v > schema.maximum) return `${path}: must be ≤ ${schema.maximum}`;
  }
  if (t === 'string') {
    if (schema.maxLength !== undefined && v.length > schema.maxLength) return `${path}: at most ${schema.maxLength} characters`;
    if (schema.minLength !== undefined && v.length < schema.minLength) return `${path}: at least ${schema.minLength} characters`;
    if (schema.pattern && !new RegExp(schema.pattern).test(v)) return `${path}: bad format`;
  }
  if (t === 'array') {
    if (schema.maxItems !== undefined && v.length > schema.maxItems) return `${path}: too many items`;
    if (schema.uniqueItems && new Set(v.map((x) => JSON.stringify(x))).size !== v.length) return `${path}: duplicate items`;
    for (let i = 0; i < v.length && schema.items; i++) { const e = validate(schema.items, v[i], `${path}[${i}]`); if (e) return e; }
  }
  if (t === 'object') {
    // v1.3 S4: own properties only — "constructor", "__proto__", "toString" … are unknown fields, never inherited ones.
    const props = schema.properties || {};
    for (const k of Object.keys(v)) {
      if (!Object.hasOwn(props, k)) { if (schema.additionalProperties === false) return `${path}: unknown field "${String(k).slice(0, 40)}"`; continue; }
      const e = validate(props[k], v[k], `${path}.${k}`); if (e) return e;
    }
    for (const k of schema.required || []) if (!Object.hasOwn(v, k)) return `${path}.${k}: required`;
  }
  return null;
}

/** Semantic checks beyond the schema: label text, series rules, date/days combination. */
function checkAlarmFields(a, now, zone) {
  if (typeof a.label === 'string' && BAD_TEXT.test(a.label)) return 'bad:label (no control or direction characters)';
  if (typeof a.label === 'string' && LONE_SURROGATE.test(a.label)) return 'bad:label (broken character)';
  if (a.series) {
    const { intervalMin: i, count: c, style } = a.series;
    if (style === 'hourly' ? (i < 60 || i > 720 || i % 30 || c < 1 || c > 23) : (i < 1 || i > 120 || c < 1 || c > 10)) {
      return style === 'hourly' ? 'bad:series (hourly: intervalMin 60–720 in steps of 30, count 1–23)'
        : 'bad:series (repeat: intervalMin 1–120, count 1–10)';
    }
    if (i * c > 1439) return 'bad:series (intervalMin × count must stay under 24 h)';
  }
  if (a.date) { const e = checkDate(a.date, 'date', now, zone); if (e) return e; }
  if (a.date && Array.isArray(a.days) && a.days.length) return 'bad:date (a date only applies to a one-off alarm with no days)';
  if (a.snoozeMax !== undefined && a.snoozeMax !== null && a.snoozeMax === 0) return 'bad:snoozeMax (-1 = unlimited, or 1–10)';
  return null;
}

module.exports = { DEFAULT_TZ, DAY_NAMES, LABEL_MAX, BAD_TEXT, LONE_SURROGATE, ktTrim, knownZone, fmtZone, instant, wallText, clock, localDate, realDate, checkDate, daysToNames,
  repeatText, who, validate, checkAlarmFields };
