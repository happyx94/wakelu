'use strict';
// PUT /v1/phone/state validation (PROTOCOL §3 + v1.3 S7) + mirror reads. The body is stored as received, after strict
// validation: exact key sets (v1.3 "Upload body"), per-key types / enums / ranges (Rules.kt), labels and notes with
// the phone's cleanText rules, changes / pendingApprovals shapes, a depth cap. A violation → "bad-mirror:<path>".

const F = require('./format');

const UUID_RE = /^[A-Za-z0-9-]{1,64}$/;
const isObj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
const isInt = (v, lo, hi) => Number.isInteger(v) && v >= lo && v <= hi;
const isBool = (v) => v === true || v === false;
const own = (o, k) => Object.hasOwn(o, k);

const MAX_DEPTH = 8; // body → doc → alarms → [i] → series → value is 6; changes[i].before.series.* is 6
const EPOCH_MAX = 1e14;
const TOP_REQUIRED = ['link', 'deviceSeq', 'zone', 'doc'];
const TOP_OPTIONAL = ['next', 'changes', 'pendingApprovals'];
const DOC_REQUIRED = ['format', 'version', 'sections'];
const DOC_OPTIONAL = ['exportedAt', 'zone', 'appVersionName', 'appVersionCode', 'alarms', 'groups', 'daysOff', 'truncated'];
const SECTIONS = new Set(['ALARMS', 'DAYSOFF']);
// v1.3: doc.alarms[] keys exactly (updatedAt only when updatedBy starts with "agent:"; createdAt / order / group never).
const ALARM_KEYS = ['uuid', 'hour', 'minute', 'days', 'date', 'enabled', 'label', 'groupUuid', 'series', 'skipDaysOff',
  'pausedUntil', 'skipOccurrence', 'skipRingAt', 'sound', 'volume', 'vibrate', 'vibrationPattern', 'snoozeMin', 'snoozeMax',
  'gradualSec', 'wakeCheckMin', 'sunriseMin', 'createdBy', 'updatedBy'];
const GROUP_KEYS = ['uuid', 'enabled'];
const DAYS_OFF_KEYS = ['usHolidays', 'holidays', 'ranges', 'workdays'];
const CHANGE_KEYS = ['seq', 'at', 'by', 'action', 'alarmUuid', 'before', 'after', 'requestId', 'status', 'note'];
const CHANGE_REQUIRED = ['seq', 'at', 'by', 'action', 'status'];
const PENDING_KEYS = ['requestId', 'by', 'action', 'alarmUuid', 'at'];
const ACTIONS = new Set(['ADD', 'EDIT', 'ENABLE', 'DISABLE', 'SKIP_NEXT', 'CANCEL_SKIP', 'PAUSE', 'RESUME', 'DELETE', 'DAYS_OFF',
  'RESTORE', 'UNDO']);
const STATUSES = new Set(['APPLIED', 'REJECTED', 'NEEDS_APPROVAL', 'DUPLICATE']);
// LinkWire.sanitizeBy output: user / restore / deeplink / app / other / agent:<name> (phone AGENT_NAME).
const BY_RE = /^(user|restore|deeplink|app|other|agent:[a-z0-9][a-z0-9-]{0,31})$/;
const SOUND_RE = /^(|custom|builtin:[a-z0-9_]{1,32})$/;
const HOLIDAY_RE = /^[a-z]{2}\.[a-z0-9_]{1,40}$/;
const REQUEST_RE = /^[A-Za-z0-9._:-]{0,64}$/; // Rules.REQUEST_ID_MAX 64
const NOTE_RE = /^[\x20-\x7e]{0,1024}$/; // change-log notes: space-separated ASCII tokens
const VERSION_RE = /^[\x20-\x7e]{0,32}$/;
// The phone's Rules.badChar (not U+FEFF — that one is refused only on agent input).
const PHONE_BAD = /[\u0000-\u001f\u007f-\u009f\u2028\u2029\u202a-\u202e\u2066-\u2069]/;
const LABEL_MAX = 40; // Rules.LABEL_MAX
const NOTE_MAX = 40; // Rules.NOTE_MAX (days-off range note)
const WAKE = new Set([0, 3, 5, 10]);
const SUNRISE = new Set([0, 5, 10, 15, 20, 30]);

// v1.4 R-N10: malformed zone strings are still refused; a well-formed id this server's ICU doesn't know (newer tzdata on
// the phone) is accepted and formatted in the server's default zone with a note, instead of failing every upload.
const ZONE_CHARS = /^[A-Za-z0-9_+\-/]{1,64}$/;
const ZONE_SHAPE = /^[A-Za-z][A-Za-z0-9_+-]*(\/[A-Za-z][A-Za-z0-9_+-]*){0,2}$/; // Area[/Location[/Sub]], each part starts with a letter
function validZone(z) {
  if (typeof z !== 'string' || !ZONE_CHARS.test(z)) return false;
  return F.knownZone(z) || ZONE_SHAPE.test(z);
}
/** Rules.yearOk + a real calendar date. */
const phoneDate = (s) => F.realDate(s) && s >= '2000-01-01' && s <= '2100-12-31';
/** Rules.cleanText(s, max) != null: Kotlin trim, then ≤ max UTF-16 units, no lone surrogate, no badChar. */
const cleanText = (s, max) => typeof s === 'string' && F.ktTrim(s).length <= max && !F.LONE_SURROGATE.test(s) && !PHONE_BAD.test(s);

class Bad extends Error { constructor(path) { super(path); this.path = path; } }
const fail = (path) => { throw new Bad(path); };

/** Depth of nested objects / arrays, bailing out as soon as it passes cap (bounded recursion). */
function tooDeep(v, cap = MAX_DEPTH, d = 1) {
  if (v === null || typeof v !== 'object') return false;
  if (d > cap) return true;
  for (const x of Array.isArray(v) ? v : Object.values(v)) if (tooDeep(x, cap, d + 1)) return true;
  return false;
}

/** Exact key set: every key in allowed (own keys only), every required key present. */
function keys(o, path, required, optional = []) {
  if (!isObj(o)) fail(path);
  for (const k of Object.keys(o)) if (!required.includes(k) && !optional.includes(k)) fail(`${path}.${String(k).slice(0, 40)}`);
  for (const k of required) if (!own(o, k)) fail(`${path}.${k}`);
}

function checkSeries(s, path) {
  if (s === null) return;
  keys(s, path, ['style', 'intervalMin', 'count']);
  const { style, intervalMin: i, count: c } = s;
  if (style !== 'repeat' && style !== 'hourly') fail(path + '.style');
  if (!Number.isInteger(i)) fail(path + '.intervalMin');
  if (!Number.isInteger(c)) fail(path + '.count');
  if (style === 'repeat') {
    if (i < 1 || i > 120) fail(path + '.intervalMin');
    if (c < 1 || c > 10) fail(path + '.count');
  } else {
    if (i < 60 || i > 720 || i % 30 !== 0) fail(path + '.intervalMin');
    if (c < 1 || c > 23 || i * c > 1439) fail(path + '.count');
  }
}

/** One alarm in the v1.3 Link JSON (doc.alarms[], changes[].before/after, ack "after"). Throws Bad. */
function checkAlarm(a, path) {
  if (!isObj(a)) fail(path);
  const agentEdited = typeof a.updatedBy === 'string' && a.updatedBy.startsWith('agent:');
  keys(a, path, ALARM_KEYS, agentEdited ? ['updatedAt'] : []);
  const p = (k) => `${path}.${k}`;
  if (typeof a.uuid !== 'string' || !UUID_RE.test(a.uuid)) fail(p('uuid'));
  if (!isInt(a.hour, 0, 23)) fail(p('hour'));
  if (!isInt(a.minute, 0, 59)) fail(p('minute'));
  if (!isInt(a.days, 0, 127)) fail(p('days'));
  if (a.date !== null && !phoneDate(a.date)) fail(p('date'));
  if (!isBool(a.enabled)) fail(p('enabled'));
  if (!cleanText(a.label, LABEL_MAX)) fail(p('label'));
  if (typeof a.groupUuid !== 'string' || (a.groupUuid !== '' && !UUID_RE.test(a.groupUuid))) fail(p('groupUuid'));
  checkSeries(a.series, p('series'));
  if (!isBool(a.skipDaysOff)) fail(p('skipDaysOff'));
  if (a.pausedUntil !== null && !phoneDate(a.pausedUntil)) fail(p('pausedUntil'));
  if (!isInt(a.skipOccurrence, 0, EPOCH_MAX)) fail(p('skipOccurrence'));
  if (!isInt(a.skipRingAt, 0, EPOCH_MAX)) fail(p('skipRingAt'));
  if (typeof a.sound !== 'string' || !SOUND_RE.test(a.sound)) fail(p('sound'));
  if (!isInt(a.volume, 0, 100)) fail(p('volume'));
  if (!isBool(a.vibrate)) fail(p('vibrate'));
  if (!isInt(a.vibrationPattern, 0, 3)) fail(p('vibrationPattern'));
  if (!isInt(a.snoozeMin, 0, 60)) fail(p('snoozeMin'));
  if (!(a.snoozeMax === -1 || isInt(a.snoozeMax, 1, 10))) fail(p('snoozeMax'));
  if (!isInt(a.gradualSec, 0, 600)) fail(p('gradualSec'));
  if (!WAKE.has(a.wakeCheckMin)) fail(p('wakeCheckMin'));
  if (!SUNRISE.has(a.sunriseMin)) fail(p('sunriseMin'));
  if (typeof a.createdBy !== 'string' || !BY_RE.test(a.createdBy)) fail(p('createdBy'));
  if (typeof a.updatedBy !== 'string' || !BY_RE.test(a.updatedBy)) fail(p('updatedBy'));
  if (own(a, 'updatedAt') && !isInt(a.updatedAt, 0, EPOCH_MAX)) fail(p('updatedAt'));
}

function checkDaysOff(d, path) {
  keys(d, path, DAYS_OFF_KEYS);
  if (!isBool(d.usHolidays)) fail(path + '.usHolidays');
  if (!Array.isArray(d.holidays) || d.holidays.length > 200) fail(path + '.holidays');
  d.holidays.forEach((h, i) => { if (typeof h !== 'string' || !HOLIDAY_RE.test(h)) fail(`${path}.holidays[${i}]`); });
  if (!Array.isArray(d.ranges) || d.ranges.length > 1000) fail(path + '.ranges');
  d.ranges.forEach((r, i) => {
    const q = `${path}.ranges[${i}]`;
    keys(r, q, ['start', 'end'], ['note']);
    if (!phoneDate(r.start)) fail(q + '.start');
    if (!phoneDate(r.end) || r.end < r.start) fail(q + '.end');
    if (own(r, 'note') && !cleanText(r.note, NOTE_MAX)) fail(q + '.note');
  });
  if (!Array.isArray(d.workdays) || d.workdays.length > 2000) fail(path + '.workdays');
  d.workdays.forEach((w, i) => { if (!phoneDate(w)) fail(`${path}.workdays[${i}]`); });
}

function checkChange(c, path) {
  keys(c, path, CHANGE_REQUIRED, CHANGE_KEYS.filter((k) => !CHANGE_REQUIRED.includes(k)));
  if (!isInt(c.seq, 0, Number.MAX_SAFE_INTEGER)) fail(path + '.seq');
  if (!isInt(c.at, 0, EPOCH_MAX)) fail(path + '.at');
  if (typeof c.by !== 'string' || !BY_RE.test(c.by)) fail(path + '.by');
  if (!ACTIONS.has(c.action)) fail(path + '.action');
  if (!STATUSES.has(c.status)) fail(path + '.status');
  if (own(c, 'alarmUuid') && c.alarmUuid !== null && (typeof c.alarmUuid !== 'string' || (c.alarmUuid !== '' && !UUID_RE.test(c.alarmUuid)))) fail(path + '.alarmUuid');
  if (own(c, 'requestId') && c.requestId !== null && (typeof c.requestId !== 'string' || !REQUEST_RE.test(c.requestId))) fail(path + '.requestId');
  if (own(c, 'note') && c.note !== null && (typeof c.note !== 'string' || !NOTE_RE.test(c.note))) fail(path + '.note');
  for (const k of ['before', 'after']) if (own(c, k) && c[k] !== null) checkAlarm(c[k], `${path}.${k}`);
}

function checkPending(p, path) {
  keys(p, path, PENDING_KEYS);
  if (typeof p.requestId !== 'string' || !REQUEST_RE.test(p.requestId)) fail(path + '.requestId');
  if (typeof p.by !== 'string' || !BY_RE.test(p.by)) fail(path + '.by');
  if (!ACTIONS.has(p.action)) fail(path + '.action');
  if (typeof p.alarmUuid !== 'string' || (p.alarmUuid !== '' && !UUID_RE.test(p.alarmUuid))) fail(path + '.alarmUuid');
  if (!isInt(p.at, 0, EPOCH_MAX)) fail(path + '.at');
}

function check(s) {
  if (!isObj(s)) fail('body');
  if (tooDeep(s)) fail('depth');
  keys(s, 'body', TOP_REQUIRED, TOP_OPTIONAL);
  if (s.link !== 1) fail('link');
  if (!isInt(s.deviceSeq, 0, Number.MAX_SAFE_INTEGER)) fail('deviceSeq');
  if (!validZone(s.zone)) fail('zone');
  const d = s.doc;
  keys(d, 'doc', DOC_REQUIRED, DOC_OPTIONAL);
  if (d.format !== 'wakelu.backup') fail('doc.format');
  if (d.version !== 1) fail('doc.version');
  if (!Array.isArray(d.sections) || !d.sections.length || d.sections.length > 4) fail('doc.sections');
  d.sections.forEach((x, i) => { if (typeof x !== 'string' || x.length > 16 || !SECTIONS.has(x.toUpperCase().replace(/[^A-Z]/g, ''))) fail(`doc.sections[${i}]`); });
  if (own(d, 'exportedAt') && !isInt(d.exportedAt, 0, EPOCH_MAX)) fail('doc.exportedAt');
  if (own(d, 'zone') && d.zone !== '' && !validZone(d.zone)) fail('doc.zone');
  if (own(d, 'appVersionName') && (typeof d.appVersionName !== 'string' || !VERSION_RE.test(d.appVersionName))) fail('doc.appVersionName');
  if (own(d, 'appVersionCode') && !isInt(d.appVersionCode, 0, 2100000000)) fail('doc.appVersionCode');
  if (own(d, 'truncated') && !isBool(d.truncated)) fail('doc.truncated');
  if (own(d, 'alarms')) {
    if (!Array.isArray(d.alarms) || d.alarms.length > 500) fail('doc.alarms');
    const seen = new Set();
    d.alarms.forEach((a, i) => {
      checkAlarm(a, `doc.alarms[${i}]`);
      if (seen.has(a.uuid)) fail(`doc.alarms[${i}].uuid`);
      seen.add(a.uuid);
    });
  }
  if (own(d, 'groups')) {
    if (!Array.isArray(d.groups) || d.groups.length > 200) fail('doc.groups');
    d.groups.forEach((g, i) => {
      keys(g, `doc.groups[${i}]`, GROUP_KEYS);
      if (typeof g.uuid !== 'string' || !UUID_RE.test(g.uuid)) fail(`doc.groups[${i}].uuid`);
      if (!isBool(g.enabled)) fail(`doc.groups[${i}].enabled`);
    });
  }
  if (own(d, 'daysOff')) checkDaysOff(d.daysOff, 'doc.daysOff');
  if (own(s, 'next')) {
    if (!isObj(s.next) || Object.keys(s.next).length > 500) fail('next');
    for (const [k, v] of Object.entries(s.next)) if (!UUID_RE.test(k) || !isInt(v, 0, EPOCH_MAX)) fail(`next.${String(k).slice(0, 64)}`);
  }
  if (own(s, 'changes')) {
    if (!Array.isArray(s.changes) || s.changes.length > 50) fail('changes');
    s.changes.forEach((c, i) => checkChange(c, `changes[${i}]`));
  }
  if (own(s, 'pendingApprovals')) {
    if (!Array.isArray(s.pendingApprovals) || s.pendingApprovals.length > 50) fail('pendingApprovals');
    s.pendingApprovals.forEach((p, i) => checkPending(p, `pendingApprovals[${i}]`));
  }
}

const run = (fn) => { try { fn(); return null; } catch (e) { if (e instanceof Bad) return 'bad-mirror:' + e.path; throw e; } };
/** Returns null when valid, else "bad-mirror:<path>" (e.g. "bad-mirror:doc.alarms[2].label"). */
const validateState = (s) => run(() => check(s));
/** One alarm in Link JSON (ack "after"): null when valid, else "bad-mirror:<path>". */
const validateAlarm = (a, path = 'after') => run(() => { if (tooDeep(a, 3)) fail(path); checkAlarm(a, path); });

function activeDevice(db) {
  return db.get("SELECT * FROM devices WHERE status = 'active' ORDER BY created_at DESC LIMIT 1") || null;
}

let parsed = { key: '', value: null };
/** The active device's mirror: { device, state, receivedAt } or null. */
function getMirror(db) {
  const dev = activeDevice(db);
  if (!dev) return null;
  const row = db.get('SELECT device_seq, received_at, body FROM mirror WHERE device_id = ?', dev.id);
  if (!row) return { device: dev, state: null, receivedAt: 0 };
  const key = dev.id + ':' + row.received_at + ':' + row.device_seq;
  if (parsed.key !== key) parsed = { key, value: JSON.parse(row.body) };
  return { device: dev, state: parsed.value, receivedAt: row.received_at };
}

function alarmsOf(m) { return (m && m.state && Array.isArray(m.state.doc.alarms)) ? m.state.doc.alarms : []; }

module.exports = { validateState, validateAlarm, tooDeep, validZone, getMirror, activeDevice, alarmsOf, UUID_RE, isObj, isInt,
  ALARM_KEYS, MAX_DEPTH };
