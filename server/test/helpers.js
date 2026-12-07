'use strict';
// Test helpers: local RSA key + stub Access certs server, JWT minting, app instance, simulated phone.
const http = require('node:http');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { createApp } = require('../src/server');
const dbm = require('../src/db');

const ISS = 'https://your-team.cloudflareaccess.com';
const AUD = 'test-aud-0123456789abcdef';

function rsa() { return crypto.generateKeyPairSync('rsa', { modulusLength: 2048 }); }
const KEY = rsa(); const OTHER = rsa();

function jwk(pub, kid) { const j = pub.export({ format: 'jwk' }); return { kid, kty: 'RSA', alg: 'RS256', use: 'sig', n: j.n, e: j.e }; }

/** A stub certs server; keys can be swapped at runtime. */
async function certsServer(keys = [jwk(KEY.publicKey, 'k1')]) {
  const st = { keys, hits: 0 };
  const srv = http.createServer((req, res) => { st.hits++; res.writeHead(200, { 'content-type': 'application/json' }); res.end(JSON.stringify({ keys: st.keys })); });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  st.url = `http://127.0.0.1:${srv.address().port}/cdn-cgi/access/certs`;
  st.close = () => new Promise((r) => srv.close(r));
  return st;
}

function jwt(claims = {}, { kid = 'k1', key = KEY.privateKey, alg = 'RS256' } = {}) {
  const t = Math.floor(Date.now() / 1000);
  const enc = (o) => Buffer.from(JSON.stringify(o)).toString('base64url');
  const body = { iss: ISS, aud: [AUD], iat: t, nbf: t, exp: t + 3600, type: 'app', sub: '', common_name: 'aide-cid.access', ...claims };
  for (const k of Object.keys(body)) if (body[k] === undefined) delete body[k];
  const u = enc({ alg, kid, typ: 'JWT' }) + '.' + enc(body);
  return u + '.' + crypto.sign('RSA-SHA256', Buffer.from(u), key).toString('base64url');
}

const CID = { phone: 'phone-cid.access', aide: 'aide-cid.access', cc: 'cc-cid.access', viewer: 'viewer-cid.access',
  gone: 'gone-cid.access', other: 'other-cid.access' };

/** Start an app with principals phone, aide (full), cc (edit_own), viewer (view), gone (revoked), other (full). */
async function startApp({ waitMs = 1500, rpm = 600, writesPerDay, aud = AUD, host = '127.0.0.1' } = {}) {
  const certs = await certsServer();
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'dbk-'));
  const db = dbm.open(path.join(dir, 'test.db'));
  dbm.addPrincipal(db, { type: 'phone', name: 'phone', clientId: CID.phone, rpm: 600 });
  dbm.addPrincipal(db, { type: 'agent', name: 'aide', clientId: CID.aide, level: 'full', rpm, writesPerDay });
  dbm.addPrincipal(db, { type: 'agent', name: 'claude-code', clientId: CID.cc, level: 'edit_own', rpm: 600 });
  dbm.addPrincipal(db, { type: 'agent', name: 'viewer', clientId: CID.viewer, level: 'view', rpm: 600 });
  dbm.addPrincipal(db, { type: 'agent', name: 'gone', clientId: CID.gone, level: 'full' });
  dbm.addPrincipal(db, { type: 'agent', name: 'other', clientId: CID.other, level: 'full', rpm: 600 });
  db.run('UPDATE principals SET revoked_at = 1 WHERE name = ?', 'gone');
  const pushes = [];
  const fcm = { configured: () => true, onPush: null,
    async sendSync(token) { pushes.push(token); if (fcm.onPush) setImmediate(fcm.onPush); return token ? { sent: true, httpStatus: 200, name: 'projects/p/messages/1', note: 'sent' } : { sent: false, httpStatus: 0, note: 'no push token' }; } };
  const logs = [];
  const app = createApp({ aud, iss: ISS, certs: certs.url, waitMs, dbFile: '' }, { db, fcm, log: (o) => logs.push(o) });
  await new Promise((r) => app.server.listen(0, host, r));
  const base = `http://127.0.0.1:${app.server.address().port}`;
  async function req(method, p, { as = 'aide', body, device, headers = {}, raw } = {}) {
    const h = { ...headers };
    if (as) h['cf-access-jwt-assertion'] = jwt({ common_name: CID[as] || as });
    if (device) h['x-wakelu-device'] = device;
    let b;
    if (raw !== undefined) b = raw; else if (body !== undefined) { b = JSON.stringify(body); h['content-type'] = h['content-type'] || 'application/json'; }
    const res = await fetch(base + p, { method, headers: h, body: b });
    const text = await res.text();
    let json = null; try { json = text ? JSON.parse(text) : null; } catch { json = null; }
    return { status: res.status, json, text, headers: res.headers };
  }
  let rpcId = 0;
  async function rpc(method, params, { as = 'aide', session, headers = {} } = {}) {
    const h = { accept: 'application/json, text/event-stream', ...headers };
    if (session) h['mcp-session-id'] = session;
    return req('POST', '/mcp', { as, headers: h, body: { jsonrpc: '2.0', id: ++rpcId, method, params } });
  }
  async function tool(name, args, opts) {
    const r = await rpc('tools/call', { name, arguments: args }, opts);
    if (r.json && r.json.result) { r.data = JSON.parse(r.json.result.content[0].text); r.isError = r.json.result.isError; }
    return r;
  }
  return { app, db, base, req, rpc, tool, fcm, pushes, logs, certs, dir,
    async close() { await new Promise((r) => app.server.close(r)); app.server.closeAllConnections?.(); db.close(); await certs.close(); fs.rmSync(dir, { recursive: true, force: true }); } };
}

// -------------------------------------------------------------------------------------- simulated phone
function upload(ctx, ph) {
  ph.seq++;
  const next = {};
  for (const a of ph.alarms) if (a.enabled) next[a.uuid] = Date.parse('2026-11-10T11:30:00Z');
  return ctx.req('PUT', '/v1/phone/state', { as: 'phone', device: ph.device, body: { link: 1, deviceSeq: ph.seq, zone: ph.zone,
    doc: { format: 'wakelu.backup', version: 1, exportedAt: Date.now(), zone: '', appVersionName: '0.3.0', appVersionCode: 9,
      sections: ['ALARMS', 'DAYS_OFF'], alarms: ph.alarms, groups: ph.groups || [], daysOff: { usHolidays: false, holidays: [], ranges: ph.ranges, workdays: [] } },
    next, changes: ph.changes.slice(-50), pendingApprovals: ph.pending.slice(-50) } });
}

/** Per-alarm settings as the v1.3 Link JSON carries them (the phone's defaults). */
const SETTINGS = { groupUuid: '', sound: '', volume: 80, vibrate: true, vibrationPattern: 0, snoozeMin: 10, snoozeMax: 3,
  gradualSec: 0, wakeCheckMin: 0, sunriseMin: 0, skipRingAt: 0 };
const BITS = (d) => (Array.isArray(d) ? d.reduce((m, n) => m | (1 << ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'].indexOf(n)), 0) : d);
const SKEY = (x) => (x ? `${x.style || 'repeat'}/${x.intervalMin}/${x.count}` : '');
const FEWER = (b, a) => (b === a ? false : a === -1 ? false : b === -1 ? true : a < b);

/**
 * The phone's rule (PROTOCOL v1.3 §5 = ExternalCheck / ExternalRun / ExternalDaysOff + AgentPolicy), written
 * independently of src/guard.js: (a) level, then (b) guarded = createdBy != by || updatedBy == "user"; riskyEdit on the
 * merged alarm; every days_off_add guarded. Returns an ack to send now, or null = apply.
 */
function phoneDecide(c, a) {
  const ch = c.change; const by = c.by; const lvl = c.level;
  if (lvl === 'view') return { status: 'rejected', reason: 'forbidden:level' };
  if (ch.type === 'add') return null;
  if (ch.type === 'days_off_add' || ch.type === 'days_off_remove') {
    if (lvl !== 'full') return { status: 'rejected', reason: 'forbidden:level' };
    return ch.type === 'days_off_add' ? { status: 'needs_approval', reason: 'guard:days-off' } : null;
  }
  if (!a) return { status: 'rejected', reason: 'unknown-alarm' };
  if (a.createdBy !== by && lvl !== 'full') return { status: 'rejected', reason: 'forbidden:level', alarmUuid: a.uuid };
  if (a.createdBy === by && a.updatedBy !== 'user') return null;
  let risky;
  if (ch.type === 'edit') {
    const p = ch.patch; const m = { ...a, ...p, days: 'days' in p ? BITS(p.days) : a.days };
    risky = m.hour !== a.hour || m.minute !== a.minute || m.days !== a.days || (m.date || null) !== (a.date || null)
      || SKEY(m.series) !== SKEY(a.series) || m.skipDaysOff !== a.skipDaysOff || m.volume < a.volume || (a.vibrate && !m.vibrate)
      || m.gradualSec > a.gradualSec || (a.wakeCheckMin > 0 && (m.wakeCheckMin === 0 || m.wakeCheckMin > a.wakeCheckMin))
      || (m.snoozeMin !== a.snoozeMin && (m.snoozeMin === 0 || m.snoozeMin > a.snoozeMin)) || FEWER(a.snoozeMax, m.snoozeMax)
      || m.sound !== a.sound || String(m.groupUuid).toLowerCase() !== String(a.groupUuid).toLowerCase();
  } else {
    risky = ch.type === 'delete' || ch.type === 'skip_next' || (ch.type === 'set_enabled' && !ch.enabled && a.enabled) || (ch.type === 'pause_until' && !!ch.until);
  }
  const reason = a.createdBy === 'user' || a.updatedBy === 'user' ? 'guard:user-alarm' : 'guard:not-own';
  return risky ? { status: 'needs_approval', reason, alarmUuid: a.uuid } : null;
}

/** ExternalCheck.stamp (R5c SHOULD-1): updatedBy "user" is sticky against EVERY outside source; only the user's own
 *  change sets it. The Link JSON carries updatedAt only when updatedBy is "agent:*" (LinkWire.sendsUpdatedAt). */
function stamp(a, by) {
  if (by !== 'user' && a.updatedBy === 'user') { delete a.updatedAt; return; }
  a.updatedBy = by;
  if (by.startsWith('agent:')) a.updatedAt = Date.now(); else delete a.updatedAt;
}
const copy = (a) => (a ? JSON.parse(JSON.stringify(a)) : null);
const ACTION = (ch) => ({ add: 'ADD', edit: 'EDIT', set_enabled: ch.enabled ? 'ENABLE' : 'DISABLE', skip_next: 'SKIP_NEXT',
  cancel_skip: 'CANCEL_SKIP', pause_until: ch.until ? 'PAUSE' : 'RESUME', delete: 'DELETE', days_off_add: 'DAYS_OFF',
  days_off_remove: 'DAYS_OFF' })[ch.type] || 'EDIT';

/** A the user-made alarm (6:30 weekdays, skipDaysOff) and a aide-made alarm, in the v1.3 Link JSON key set. */
function fixtureAlarms() {
  return [
    { uuid: '11111111-1111-4111-8111-111111111111', hour: 6, minute: 30, days: 31, date: null, enabled: true, label: 'Work',
      skipDaysOff: true, createdBy: 'user', updatedBy: 'user', skipOccurrence: 0, pausedUntil: null, series: null, ...SETTINGS },
    { uuid: '22222222-2222-4222-8222-222222222222', hour: 5, minute: 15, days: 0, date: null, enabled: true, label: 'Gym',
      skipDaysOff: false, createdBy: 'agent:aide', updatedBy: 'agent:aide', updatedAt: 0, skipOccurrence: 0, pausedUntil: null, series: null, ...SETTINGS },
  ];
}

/** v1.5 F3: The user confirms every non-revoked agent on this phone at its current server level (Connected agents → Change
 *  access → the same level; the server records it per device), so the effective level = the server level. */
async function confirmAgents(ctx, ph) {
  for (const a of ctx.db.all("SELECT name, level FROM principals WHERE type = 'agent' AND revoked_at IS NULL ORDER BY name")) {
    const r = await ctx.req('POST', `/v1/phone/agents/${a.name}/level`, { as: 'phone', device: ph.device, body: { level: a.level } });
    if (r.status !== 200) throw new Error('confirm failed: ' + r.status + ' ' + r.text);
  }
}

/** Registers a phone (keyless: no device holds Link yet) with the fixture alarms. confirm: The user confirmed every agent on
 *  it (v1.5 F3; default true, so the effective level = the server level as before v1.5). */
async function linkPhone(ctx, { zone = 'America/New_York', token = 'fcm-token-'.padEnd(40, 'x'), confirm = true } = {}) {
  const r = await ctx.req('POST', '/v1/phone/register', { as: 'phone', body: { linkVersion: 1 } });
  if (r.status !== 200) throw new Error('register failed: ' + r.status + ' ' + r.text);
  const ph = { device: `${r.json.deviceId}.${r.json.deviceKey}`, seq: 0, zone, ranges: [], changes: [], pending: [], alarms: fixtureAlarms() };
  if (confirm) await confirmAgents(ctx, ph);
  if (token) await ctx.req('POST', '/v1/phone/push-token', { as: 'phone', device: ph.device, body: { token } });
  const u = await upload(ctx, ph);
  if (u.status !== 200) throw new Error('upload failed: ' + u.status + ' ' + u.text);
  return ph;
}

/** One sync: fetch commands, decide like the phone (§5 v1.3), ack, upload. mode: auto | approve (the user taps Allow) | ignore. */
async function phoneSync(ctx, ph, { mode = 'auto' } = {}) {
  const r = await ctx.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
  for (const c of r.json.commands) {
    const ch = c.change; const by = c.by;
    const a = ph.alarms.find((x) => x.uuid === ch.uuid);
    const before = copy(a);
    let ack = phoneDecide(c, a);
    if (ack && ack.status === 'needs_approval' && mode === 'approve') ack = null;
    if (ack) { /* refused or waiting for the user's tap */ }
    else if (ch.type === 'add') {
      const n = { ...SETTINGS, uuid: crypto.randomUUID(), hour: ch.hour, minute: ch.minute, days: BITS(ch.days),
        date: ch.date, enabled: ch.enabled, label: ch.label, skipDaysOff: !!ch.skipDaysOff, createdBy: by, updatedBy: by, updatedAt: Date.now(),
        skipOccurrence: 0, pausedUntil: null, series: ch.series };
      for (const k of ['sound', 'volume', 'vibrate', 'snoozeMin', 'snoozeMax', 'gradualSec', 'wakeCheckMin', 'sunriseMin']) if (ch[k] !== null && ch[k] !== undefined) n[k] = ch[k];
      ph.alarms.push(n); ack = { status: 'applied', alarmUuid: n.uuid, after: copy(n) };
    } else if (ch.type === 'delete') { ph.alarms = ph.alarms.filter((x) => x !== a); ack = { status: 'applied', alarmUuid: a.uuid, after: null }; }
    else if (ch.type === 'set_enabled') { a.enabled = ch.enabled; stamp(a, by); ack = { status: 'applied', alarmUuid: a.uuid, after: copy(a) }; }
    else if (ch.type === 'edit') { Object.assign(a, ch.patch, 'days' in ch.patch ? { days: BITS(ch.patch.days) } : {}); stamp(a, by); ack = { status: 'applied', alarmUuid: a.uuid, after: copy(a) }; }
    else if (ch.type === 'days_off_add') { ph.ranges.push({ start: ch.from, end: ch.to, note: '' }); ack = { status: 'applied' }; }
    else if (ch.type === 'days_off_remove') { ph.ranges = ph.ranges.filter((x) => !(x.start === ch.from && x.end === ch.to)); ack = { status: 'applied' }; }
    else if (a) {
      if (ch.type === 'pause_until') a.pausedUntil = ch.until;
      if (ch.type === 'skip_next') a.skipOccurrence = Date.now() + 86400e3;
      if (ch.type === 'cancel_skip') a.skipOccurrence = 0;
      stamp(a, by); ack = { status: 'applied', alarmUuid: a.uuid, after: copy(a) };
    }
    if (mode === 'ignore') continue;
    const status = ack.status.toUpperCase();
    ph.changes.push({ seq: ph.changes.length + 1, at: Date.now(), by, action: ACTION(ch), alarmUuid: ack.alarmUuid || '',
      before: status === 'APPLIED' ? before : null, after: status === 'APPLIED' ? copy(ack.after) : null,
      requestId: c.requestId, status, note: ack.reason || '' });
    if (status === 'NEEDS_APPROVAL') ph.pending.push({ requestId: c.requestId, by, action: ACTION(ch), alarmUuid: ack.alarmUuid || '', at: Date.now() });
    await ctx.req('POST', `/v1/phone/commands/${c.id}/ack`, { as: 'phone', device: ph.device, body: ack });
  }
  if (mode !== 'ignore') await upload(ctx, ph);
  return r.json.commands;
}

module.exports = { ISS, AUD, KEY, OTHER, CID, jwk, jwt, certsServer, startApp, linkPhone, confirmAgents, phoneSync, phoneDecide, upload,
  SETTINGS, fixtureAlarms, stamp };
