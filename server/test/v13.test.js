'use strict';
// PROTOCOL v1.3 security fixes (server lane S3): M2 enrolment, S2 revoke/downgrade, S4 own-property validation, S7 strict
// mirror, N2 quota, N3 annotations, N4 rate limit / touch / 500 log / depth cap, labels trimmed like the phone, MCP
// instructions. Every block has a break-it-on-purpose counterpart recorded in server.md (S3).
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const H = require('./helpers');
const F = require('../src/format');
const C = require('../src/commands');
const devices = require('../src/devices');
const dbm = require('../src/db');
const { validateState, validateAlarm } = require('../src/mirror');
const { createApp } = require('../src/server');

const USER_ALARM = '11111111-1111-4111-8111-111111111111';
const GYM = '22222222-2222-4222-8222-222222222222';
const reg = (s, device) => s.req('POST', '/v1/phone/register', { as: 'phone', body: { linkVersion: 1 }, device });

// ------------------------------------------------------------------------------------------------ M2 enrolment
test('v1.3 M2 enrolment: resume, device-exists, admin window, release', async (t) => {
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s); // keyless: no device yet
  const devId = ph.device.slice(0, 16);
  await t.test('keyless register while a device is active → 409 device-exists; nothing created', async () => {
    const r = await reg(s);
    assert.equal(r.status, 409); assert.deepEqual(r.json, { error: 'device-exists' });
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM devices').n, 1);
  });
  await t.test('wrong key / malformed / unknown id header → treated as keyless → 409', async () => {
    for (const h of [devId + '.' + 'A'.repeat(43), 'x', 'ffffffffffffffff.' + 'B'.repeat(43)]) {
      const r = await reg(s, h);
      assert.equal(r.status, 409, h.slice(0, 20)); assert.equal(r.json.error, 'device-exists');
    }
  });
  await t.test('register WITH the device header → resume: same id, no key in the body, mirror kept', async () => {
    const r = await reg(s, ph.device);
    assert.equal(r.status, 200); assert.deepEqual(r.json, { deviceId: devId, resumed: true });
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM mirror WHERE device_id = ?', devId).n, 1);
    assert.equal((await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).status, 200);
  });
  await t.test('Link off (offline) then on again with the header → active again, same credentials', async () => {
    assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph.device, body: {} })).status, 200);
    // v1.5 F12: an offline device no longer holds the slot against a keyless register (test/v15.test.js)
    const r = await reg(s, ph.device);
    assert.deepEqual(r.json, { deviceId: devId, resumed: true });
    assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', devId).status, 'active');
    assert.equal((await H.upload(s, ph)).status, 200);
  });
  await t.test('setup key: bound to this device, shown + revealed only to it', async () => {
    s.db.run('INSERT INTO setup_keys(name, secret, expires_at, device_id) VALUES(?,?,?,?)', 'aide', 'bound-secret-value-1234', Date.now() + 60e3, 'ffffffffffffffff');
    const a = (await s.req('GET', '/v1/phone/agents', { as: 'phone', device: ph.device })).json.find((x) => x.name === 'aide');
    assert.equal(a.setupKeyAvailable, false, 'bound to another device');
    assert.equal((await s.req('GET', '/v1/phone/agents/aide/setup-key', { as: 'phone', device: ph.device })).status, 404);
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM setup_keys').n, 1, 'a refused reveal does not burn the key');
    s.db.run('UPDATE setup_keys SET device_id = ?', devId);
    assert.equal((await s.req('GET', '/v1/phone/agents', { as: 'phone', device: ph.device })).json.find((x) => x.name === 'aide').setupKeyAvailable, true);
  });
  let ph2;
  await t.test('admin window: one keyless register replaces the device (mirror, bound keys, in-flight commands gone); single use', async () => {
    const q = C.queue(s.db, { name: 'aide', level: 'full' }, { type: 'delete', uuid: GYM }, 'm2-q', null);
    const d = C.queue(s.db, { name: 'aide', level: 'full' }, { type: 'delete', uuid: USER_ALARM }, 'm2-d', null);
    await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device }); // both delivered to the old device
    const q2 = C.queue(s.db, { name: 'aide', level: 'full' }, { type: 'skip_next', uuid: GYM }, 'm2-q2', null); // not delivered
    devices.openEnroll(s.db, 10);
    ph2 = await H.linkPhone(s);
    assert.notEqual(ph2.device.slice(0, 16), devId);
    const old = await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    assert.equal(old.status, 409); assert.equal(old.json.error, 'replaced');
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM mirror WHERE device_id = ?', devId).n, 0);
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM setup_keys').n, 0, 'the key bound to the old device is gone');
    for (const c of [q.cmd, d.cmd, q2.cmd]) {
      const r = s.db.get('SELECT status, reason FROM commands WHERE id = ?', c.id);
      assert.deepEqual([r.status, r.reason], ['rejected', 'device-replaced'], c.request_id);
    }
    assert.equal(s.db.get("SELECT v FROM meta WHERE k = 'enroll_until'"), undefined, 'window closed by its first use');
    const again = await reg(s);
    assert.equal(again.status, 409); assert.equal(again.json.error, 'device-exists');
  });
  await t.test('expired window → 409; replaced device header → 409 (no resume)', async () => {
    s.db.run("INSERT INTO meta(k, v) VALUES('enroll_until', ?)", String(Date.now() - 1));
    assert.equal((await reg(s)).status, 409);
    assert.equal((await reg(s, ph.device)).status, 409);
  });
  await t.test('device release → all replaced; then a keyless register works without a window', async () => {
    const r = devices.release(s.db);
    assert.deepEqual(r, { devices: 1, mirrors: 1, setupKeys: 0, commands: 0 });
    assert.equal((await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph2.device })).status, 409);
    const n = await reg(s);
    assert.equal(n.status, 200); assert.match(n.json.deviceKey, /^[A-Za-z0-9_-]{43}$/);
  });
  await t.test('register body: linkVersion 1–1000, nothing else', async () => {
    for (const body of [{ linkVersion: 0 }, { linkVersion: 1001 }, { linkVersion: '1' }, [], { linkVersion: 1, x: 1 }]) {
      assert.equal((await s.req('POST', '/v1/phone/register', { as: 'phone', body })).status, 400, JSON.stringify(body));
    }
  });
  await t.test('openEnroll rejects 0, 31, fractions, text', () => {
    for (const m of [0, 31, 2.5, 'x', '5 ', -1]) assert.throws(() => devices.openEnroll(s.db, m), /1–30/, String(m));
  });
});

test('v1.3 M2 migration: unbound setup keys dropped, principals kept', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'mig-'));
  try {
    const { DatabaseSync } = require('node:sqlite');
    // A schema-1 database (the 0.3.0 server's principals + setup_keys tables) with two principals and an unbound setup key.
    const r2 = new DatabaseSync(path.join(dir, 'old.db'));
    r2.exec("CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT NOT NULL); INSERT INTO meta VALUES('schema','1')");
    r2.exec(dbm.MIGRATIONS[0]);
    r2.exec(`INSERT INTO principals VALUES('phone','phone','p.access','full',120,0,NULL,1,NULL), ('qa','agent','q.access','full',30,500,NULL,1,NULL);
       INSERT INTO devices(id, principal, key_hash, status, created_at) VALUES('00000000000000bb','phone',x'00','active',1);
       INSERT INTO setup_keys VALUES('qa','old-unbound-secret-123',9999999999999);`);
    r2.close();
    const db = dbm.open(path.join(dir, 'old.db'));
    assert.equal(db.get("SELECT v FROM meta WHERE k='schema'").v, String(dbm.MIGRATIONS.length)); // v1.4 added migration 3
    assert.equal(db.get('SELECT COUNT(*) AS n FROM setup_keys').n, 0);
    assert.deepEqual(db.all('SELECT name FROM principals ORDER BY name').map((r) => r.name), ['phone', 'qa']);
    assert.ok(db.all('PRAGMA table_info(setup_keys)').some((c) => c.name === 'device_id'));
    assert.equal(db.get("SELECT status FROM devices WHERE id = '00000000000000bb'").status, 'active', 'devices kept');
    db.close();
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

// ------------------------------------------------------------------------------------------------ S2 revoke / downgrade
test('v1.3 S2: revoke / downgrade cancel in-flight commands; deliver skips revoked, uses the current level', async (t) => {
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  const st = (id) => { const r = s.db.get('SELECT status, reason FROM commands WHERE id = ?', id); return `${r.status}/${r.reason}`; };
  await t.test('phone revoke: queued + delivered → rejected revoked; final ones untouched', async () => {
    const a = C.queue(s.db, { name: 'other', level: 'full' }, { type: 'skip_next', uuid: GYM }, 'r-1', null);
    await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device }); // a → delivered
    const b = C.queue(s.db, { name: 'other', level: 'full' }, { type: 'cancel_skip', uuid: GYM }, 'r-2', null);
    const done = C.queue(s.db, { name: 'other', level: 'full' }, { type: 'cancel_skip', uuid: GYM }, 'r-3', null);
    C.setStatus(s.db, done.cmd.id, 'applied', '', Date.now());
    const mine = C.queue(s.db, { name: 'aide', level: 'full' }, { type: 'cancel_skip', uuid: GYM }, 'r-4', null);
    const r = await s.req('POST', '/v1/phone/agents/other/revoke', { as: 'phone', device: ph.device, body: {} });
    assert.equal(r.json.cancelled, 2);
    assert.equal(st(a.cmd.id), 'rejected/revoked'); assert.equal(st(b.cmd.id), 'rejected/revoked');
    assert.equal(st(done.cmd.id), 'applied/null'); assert.equal(st(mine.cmd.id), 'queued/null');
  });
  await t.test('phone level: downgrade → rejected level-changed; upgrade / same level keep them', async () => {
    const a = C.queue(s.db, { name: 'claude-code', level: 'edit_own' }, { type: 'add', hour: 1, minute: 1 }, 'l-1', null);
    let r = await s.req('POST', '/v1/phone/agents/claude-code/level', { as: 'phone', device: ph.device, body: { level: 'full' } });
    assert.equal(r.json.cancelled, 0); assert.equal(st(a.cmd.id), 'queued/null');
    r = await s.req('POST', '/v1/phone/agents/claude-code/level', { as: 'phone', device: ph.device, body: { level: 'full' } });
    assert.equal(r.json.cancelled, 0);
    r = await s.req('POST', '/v1/phone/agents/claude-code/level', { as: 'phone', device: ph.device, body: { level: 'view' } });
    assert.equal(r.json.cancelled, 1); assert.equal(st(a.cmd.id), 'rejected/level-changed');
  });
  await t.test('deliver: a principal revoked behind its back (DB) is never delivered → rejected revoked', async () => {
    const a = C.queue(s.db, { name: 'viewer', level: 'full' }, { type: 'cancel_skip', uuid: GYM }, 'd-1', null);
    s.db.run('UPDATE principals SET revoked_at = 1 WHERE name = ?', 'viewer');
    const cmds = (await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).json.commands;
    assert.ok(!cmds.some((c) => c.id === a.cmd.id));
    assert.equal(st(a.cmd.id), 'rejected/revoked');
  });
  await t.test('deliver: the level sent is the CURRENT one, not the one stored at queue time', async () => {
    const a = C.queue(s.db, { name: 'claude-code', level: 'full' }, { type: 'delete', uuid: USER_ALARM }, 'd-2', null);
    s.db.run("UPDATE principals SET level = 'edit_own' WHERE name = 'claude-code'");
    const c = (await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).json.commands.find((x) => x.id === a.cmd.id);
    assert.equal(c.level, 'edit_own');
  });
});

// ------------------------------------------------------------------------------------------------ S4 own properties
test('v1.3 S4: prototype-named keys are unknown fields; series rebuilt from named fields', async (t) => {
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  await H.linkPhone(s);
  const n = () => s.db.get('SELECT COUNT(*) AS n FROM commands').n;
  const rawTool = (name, json) => s.req('POST', '/mcp', { raw: `{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"${name}","arguments":${json}}}`,
    headers: { 'content-type': 'application/json' } }).then((r) => ({ ...r, data: JSON.parse(r.json.result.content[0].text), isError: r.json.result.isError }));
  for (const [label, name, json] of [
    ['alarms_list {"constructor":1}', 'alarms_list', '{"constructor":1}'],
    ['alarms_list {"__proto__":{"x":1}}', 'alarms_list', '{"__proto__":{"x":1}}'],
    ['alarms_list {"toString":1}', 'alarms_list', '{"toString":1}'],
    ['alarm_add series with constructor', 'alarm_add', '{"hour":6,"minute":0,"series":{"intervalMin":5,"count":2,"constructor":{"x":1}}}'],
    ['alarm_add series with __proto__', 'alarm_add', '{"hour":6,"minute":0,"series":{"intervalMin":5,"count":2,"__proto__":{"style":"hourly"}}}'],
    ['alarm_add hasOwnProperty', 'alarm_add', '{"hour":6,"minute":0,"hasOwnProperty":1}'],
    ['alarm_get required uuid via __proto__', 'alarm_get', '{"__proto__":{"uuid":"x"}}'],
  ]) {
    await t.test(label, async () => {
      const before = n();
      const r = await rawTool(name, json);
      assert.equal(r.isError, true, JSON.stringify(r.data)); assert.equal(r.data.reason, 'invalid-arguments');
      assert.equal(n(), before);
    });
  }
  await t.test('validator unit: inherited required keys do not count', () => {
    assert.match(F.validate({ type: 'object', properties: { a: { type: 'integer' } }, required: ['a'] }, Object.create({ a: 1 })), /a: required/);
    assert.match(F.validate({ type: 'object', properties: {}, additionalProperties: false }, JSON.parse('{"valueOf":1}')), /unknown field "valueOf"/);
  });
  await t.test('queued series has exactly {style, intervalMin, count}', async () => {
    const r = await s.tool('alarm_add', { hour: 6, minute: 1, enabled: false, series: { count: 2, intervalMin: 5 }, requestId: 's4-series' });
    assert.equal(r.isError, false);
    const c = JSON.parse(s.db.get("SELECT change FROM commands WHERE request_id = 'aide:s4-series'").change);
    assert.deepEqual(c.series, { style: 'repeat', intervalMin: 5, count: 2 });
    assert.deepEqual(Object.keys(c.series), ['style', 'intervalMin', 'count']);
  });
});

// ------------------------------------------------------------------------------------------------ S7 strict mirror
const doc = (extra = {}) => ({ format: 'wakelu.backup', version: 1, exportedAt: 1, zone: '', appVersionName: '0.3.0', appVersionCode: 9,
  sections: ['ALARMS', 'DAYS_OFF'], alarms: H.fixtureAlarms(), groups: [], daysOff: { usHolidays: true, holidays: ['us.thanksgiving'], ranges: [], workdays: [] }, ...extra });
const state = (extra = {}, d = {}) => ({ link: 1, deviceSeq: 1, zone: 'America/New_York', doc: doc(d), next: {}, changes: [], pendingApprovals: [], ...extra });
const withAlarm = (patch, drop = []) => { const a = { ...H.fixtureAlarms()[0], ...patch }; for (const k of drop) delete a[k]; return state({}, { alarms: [a] }); };
const ch = (extra = {}) => ({ seq: 1, at: 1, by: 'agent:aide', action: 'EDIT', alarmUuid: USER_ALARM, before: null, after: null, requestId: 'aide:x', status: 'APPLIED', note: '', ...extra });

test('v1.3 S7: strict mirror validation → bad-mirror:<path>', async (t) => {
  const deep = (n) => { let o = 1; for (let i = 0; i < n; i++) o = { a: o }; return o; };
  const rows = [
    ['good full body', state(), null],
    ['good: agent-edited alarm with updatedAt', withAlarm({ updatedBy: 'agent:aide', updatedAt: 5 }), null],
    ['good: label padded with spaces (40 after trim)', withAlarm({ label: '  ' + 'x'.repeat(40) + '\u00a0' }), null],
    ['good: label with U+FEFF (phone allows it in its own data)', withAlarm({ label: 'a\ufeffb' }), null],
    ['good: truncated flag', state({}, { truncated: true }), null],
    ['good: changes + pending', state({ changes: [ch({ before: H.fixtureAlarms()[0], after: { ...H.fixtureAlarms()[0], updatedBy: 'agent:aide', updatedAt: 9 } })],
      pendingApprovals: [{ requestId: 'aide:y', by: 'agent:aide', action: 'DELETE', alarmUuid: USER_ALARM, at: 2 }] }), null],
    ['good: days-off range with note', state({}, { daysOff: { usHolidays: false, holidays: [], ranges: [{ start: '2026-12-24', end: '2026-12-26', note: 'Xmas' }], workdays: ['2026-12-27'] } }), null],
    ['label 41 after trim', withAlarm({ label: ' ' + 'x'.repeat(41) }), 'bad-mirror:doc.alarms[0].label'],
    ['label control char', withAlarm({ label: 'a\nb' }), 'bad-mirror:doc.alarms[0].label'],
    ['label bidi override', withAlarm({ label: 'a\u202eb' }), 'bad-mirror:doc.alarms[0].label'],
    ['label lone surrogate', withAlarm({ label: 'a\ud800b' }), 'bad-mirror:doc.alarms[0].label'],
    ['label not a string', withAlarm({ label: 5 }), 'bad-mirror:doc.alarms[0].label'],
    ['createdAt refused', withAlarm({ createdAt: 1 }), 'bad-mirror:doc.alarms[0].createdAt'],
    ['order refused', withAlarm({ order: 1 }), 'bad-mirror:doc.alarms[0].order'],
    ['legacy group refused', withAlarm({ group: 'Work' }), 'bad-mirror:doc.alarms[0].group'],
    ['isTest refused', withAlarm({ isTest: false }), 'bad-mirror:doc.alarms[0].isTest'],
    ['updatedAt on a the user-edited alarm refused', withAlarm({ updatedAt: 5 }), 'bad-mirror:doc.alarms[0].updatedAt'],
    ['missing skipRingAt', withAlarm({}, ['skipRingAt']), 'bad-mirror:doc.alarms[0].skipRingAt'],
    ['missing createdBy', withAlarm({}, ['createdBy']), 'bad-mirror:doc.alarms[0].createdBy'],
    ['__proto__ key on an alarm', state({}, { alarms: [JSON.parse(JSON.stringify(H.fixtureAlarms()[0]).replace('{', '{"__proto__":{"x":1},'))] }), 'bad-mirror:doc.alarms[0].__proto__'],
    ['days 128', withAlarm({ days: 128 }), 'bad-mirror:doc.alarms[0].days'],
    ['date not real', withAlarm({ date: '2026-02-30', days: 0 }), 'bad-mirror:doc.alarms[0].date'],
    ['date year 1999', withAlarm({ date: '1999-12-31', days: 0 }), 'bad-mirror:doc.alarms[0].date'],
    ['pausedUntil not a date', withAlarm({ pausedUntil: 'soon' }), 'bad-mirror:doc.alarms[0].pausedUntil'],
    ['sound path', withAlarm({ sound: 'file:///sdcard/a.mp3' }), 'bad-mirror:doc.alarms[0].sound'],
    ['volume 101', withAlarm({ volume: 101 }), 'bad-mirror:doc.alarms[0].volume'],
    ['vibrate as 1', withAlarm({ vibrate: 1 }), 'bad-mirror:doc.alarms[0].vibrate'],
    ['vibrationPattern 4', withAlarm({ vibrationPattern: 4 }), 'bad-mirror:doc.alarms[0].vibrationPattern'],
    ['snoozeMin 61', withAlarm({ snoozeMin: 61 }), 'bad-mirror:doc.alarms[0].snoozeMin'],
    ['snoozeMax 0', withAlarm({ snoozeMax: 0 }), 'bad-mirror:doc.alarms[0].snoozeMax'],
    ['gradualSec 601', withAlarm({ gradualSec: 601 }), 'bad-mirror:doc.alarms[0].gradualSec'],
    ['wakeCheckMin 4', withAlarm({ wakeCheckMin: 4 }), 'bad-mirror:doc.alarms[0].wakeCheckMin'],
    ['sunriseMin 7', withAlarm({ sunriseMin: 7 }), 'bad-mirror:doc.alarms[0].sunriseMin'],
    ['createdBy raw package', withAlarm({ createdBy: 'app:com.evil' }), 'bad-mirror:doc.alarms[0].createdBy'],
    ['updatedBy agent name too long', withAlarm({ updatedBy: 'agent:' + 'a'.repeat(33) }), 'bad-mirror:doc.alarms[0].updatedBy'],
    ['groupUuid injection', withAlarm({ groupUuid: "'; DROP" }), 'bad-mirror:doc.alarms[0].groupUuid'],
    ['series extra key', withAlarm({ series: { style: 'repeat', intervalMin: 5, count: 2, x: 1 } }), 'bad-mirror:doc.alarms[0].series.x'],
    ['series hourly off-step', withAlarm({ series: { style: 'hourly', intervalMin: 75, count: 2 } }), 'bad-mirror:doc.alarms[0].series.intervalMin'],
    ['series style unknown', withAlarm({ series: { style: 'chaos', intervalMin: 5, count: 2 } }), 'bad-mirror:doc.alarms[0].series.style'],
    ['skipOccurrence negative', withAlarm({ skipOccurrence: -1 }), 'bad-mirror:doc.alarms[0].skipOccurrence'],
    ['duplicate uuids', state({}, { alarms: [H.fixtureAlarms()[0], H.fixtureAlarms()[0]] }), 'bad-mirror:doc.alarms[1].uuid'],
    ['doc unknown key', state({}, { name: 'x' }), 'bad-mirror:doc.name'],
    ['doc missing sections', (() => { const s = state(); delete s.doc.sections; return s; })(), 'bad-mirror:doc.sections'],
    ['doc zone unknown but well-formed (v1.4 R-N10)', state({}, { zone: 'Mars/Base' }), null],
    ['doc zone malformed', state({}, { zone: 'Mars/../Base' }), 'bad-mirror:doc.zone'],
    ['appVersionName control char', state({}, { appVersionName: '0.3\n' }), 'bad-mirror:doc.appVersionName'],
    ['group with a name', state({}, { groups: [{ uuid: 'g1', enabled: true, name: 'Work' }] }), 'bad-mirror:doc.groups[0].name'],
    ['group enabled missing', state({}, { groups: [{ uuid: 'g1' }] }), 'bad-mirror:doc.groups[0].enabled'],
    ['daysOff missing workdays', state({}, { daysOff: { usHolidays: false, holidays: [], ranges: [] } }), 'bad-mirror:doc.daysOff.workdays'],
    ['daysOff holiday id bogus', state({}, { daysOff: { usHolidays: true, holidays: ['US.X'], ranges: [], workdays: [] } }), 'bad-mirror:doc.daysOff.holidays[0]'],
    ['range note 41 chars', state({}, { daysOff: { usHolidays: false, holidays: [], ranges: [{ start: '2026-12-24', end: '2026-12-26', note: 'n'.repeat(41) }], workdays: [] } }), 'bad-mirror:doc.daysOff.ranges[0].note'],
    ['range note bidi', state({}, { daysOff: { usHolidays: false, holidays: [], ranges: [{ start: '2026-12-24', end: '2026-12-26', note: 'a\u2066b' }], workdays: [] } }), 'bad-mirror:doc.daysOff.ranges[0].note'],
    ['range reversed', state({}, { daysOff: { usHolidays: false, holidays: [], ranges: [{ start: '2026-12-26', end: '2026-12-24' }], workdays: [] } }), 'bad-mirror:doc.daysOff.ranges[0].end'],
    ['range legacy from/to', state({}, { daysOff: { usHolidays: false, holidays: [], ranges: [{ from: '2026-12-24', to: '2026-12-26' }], workdays: [] } }), 'bad-mirror:doc.daysOff.ranges[0].from'],
    ['workday not a date', state({}, { daysOff: { usHolidays: false, holidays: [], ranges: [], workdays: ['tomorrow'] } }), 'bad-mirror:doc.daysOff.workdays[0]'],
    ['change unknown key', state({ changes: [ch({ ip: '1.2.3.4' })] }), 'bad-mirror:changes[0].ip'],
    ['change action not a ChangeAction', state({ changes: [ch({ action: 'SET_ENABLED' })] }), 'bad-mirror:changes[0].action'],
    ['change status lowercase', state({ changes: [ch({ status: 'applied' })] }), 'bad-mirror:changes[0].status'],
    ['change note with newline', state({ changes: [ch({ note: 'a\nb' })] }), 'bad-mirror:changes[0].note'],
    ['change missing seq', state({ changes: [(() => { const c = ch(); delete c.seq; return c; })()] }), 'bad-mirror:changes[0].seq'],
    ['change before with createdAt', state({ changes: [ch({ before: { ...H.fixtureAlarms()[0], createdAt: 1 } })] }), 'bad-mirror:changes[0].before.createdAt'],
    ['change after with a 41-char label', state({ changes: [ch({ after: { ...H.fixtureAlarms()[0], label: 'x'.repeat(41) } })] }), 'bad-mirror:changes[0].after.label'],
    ['pending extra key', state({ pendingApprovals: [{ requestId: 'aide:y', by: 'agent:aide', action: 'DELETE', alarmUuid: USER_ALARM, at: 2, label: 'x' }] }), 'bad-mirror:pendingApprovals[0].label'],
    ['pending missing at', state({ pendingApprovals: [{ requestId: 'aide:y', by: 'agent:aide', action: 'DELETE', alarmUuid: USER_ALARM }] }), 'bad-mirror:pendingApprovals[0].at'],
    ['next value not epoch', state({ next: { [USER_ALARM]: -5 } }), `bad-mirror:next.${USER_ALARM}`],
    ['depth cap', state({ next: deep(20) }), 'bad-mirror:depth'],
    ['missing doc', (() => { const s = state(); delete s.doc; return s; })(), 'bad-mirror:body.doc'],
  ];
  for (const [name, s, want] of rows) await t.test(name, () => assert.equal(validateState(s), want));

  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  await t.test('HTTP: a non-conforming upload → 400 bad-mirror:<path>, the stored mirror is unchanged', async () => {
    const before = s.db.get('SELECT device_seq, body FROM mirror').body;
    const r = await s.req('PUT', '/v1/phone/state', { as: 'phone', device: ph.device, body: { ...withAlarm({ label: 'a\u202eb' }), deviceSeq: 50 } });
    assert.equal(r.status, 400); assert.equal(r.json.error, 'bad-mirror:doc.alarms[0].label');
    assert.equal(s.db.get('SELECT body FROM mirror').body, before);
  });
  await t.test('ack "after": valid alarm stored; invalid one dropped (null) while the status still counts', async () => {
    const a = C.queue(s.db, { name: 'aide', level: 'full' }, { type: 'cancel_skip', uuid: GYM }, 'ack-1', null);
    const b = C.queue(s.db, { name: 'aide', level: 'full' }, { type: 'cancel_skip', uuid: GYM }, 'ack-2', null);
    await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    const good = { ...H.fixtureAlarms()[1], updatedAt: 3 };
    const r1 = await s.req('POST', `/v1/phone/commands/${a.cmd.id}/ack`, { as: 'phone', device: ph.device, body: { status: 'applied', alarmUuid: GYM, after: good } });
    assert.deepEqual(r1.json, { ok: true, status: 'applied' });
    assert.deepEqual(JSON.parse(s.db.get('SELECT after FROM commands WHERE id = ?', a.cmd.id).after), good);
    const r2 = await s.req('POST', `/v1/phone/commands/${b.cmd.id}/ack`, { as: 'phone', device: ph.device, body: { status: 'applied', alarmUuid: GYM, after: { ...good, label: 'x\u202e', createdAt: 1 } } });
    assert.equal(r2.status, 200); assert.equal(r2.json.status, 'applied'); assert.equal(r2.json.note, 'after-dropped:after.createdAt');
    const row = s.db.get('SELECT status, after FROM commands WHERE id = ?', b.cmd.id);
    assert.deepEqual([row.status, row.after], ['applied', null]);
    assert.equal(validateAlarm({ ...good, series: { style: 'repeat', intervalMin: 5, count: 2, n: { m: { o: 1 } } } }), 'bad-mirror:after');
  });
  await t.test('N4 depth cap on other phone bodies: push-token / ack → 400 bad:depth', async () => {
    assert.equal((await s.req('POST', '/v1/phone/push-token', { as: 'phone', device: ph.device, body: { token: deep(30) } })).json.error, 'bad:depth');
    const c = C.queue(s.db, { name: 'aide', level: 'full' }, { type: 'cancel_skip', uuid: GYM }, 'ack-3', null);
    await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    const r = await s.req('POST', `/v1/phone/commands/${c.cmd.id}/ack`, { as: 'phone', device: ph.device, body: { status: 'applied', after: deep(30) } });
    assert.equal(r.status, 400); assert.equal(r.json.error, 'bad:depth');
  });
});

// ------------------------------------------------------------------------------------------------ labels trimmed like the phone
test('v1.3: agent labels are trimmed (Kotlin trim) before the 40-char limit; BOM / control refused', async (t) => {
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  await H.linkPhone(s);
  await t.test('40 chars padded with spaces / NBSP / ideographic space → accepted, queued trimmed', async () => {
    const r = await s.tool('alarm_add', { hour: 4, minute: 1, enabled: false, label: ' \u00a0' + 'L'.repeat(40) + '\u3000 ', requestId: 'lt-1' });
    assert.equal(r.isError, false, JSON.stringify(r.data));
    assert.equal(JSON.parse(s.db.get("SELECT change FROM commands WHERE request_id = 'aide:lt-1'").change).label, 'L'.repeat(40));
    const e = await s.tool('alarm_edit', { uuid: GYM, label: '  ' + 'G'.repeat(40) + '  ', requestId: 'lt-2' });
    assert.equal(e.isError, false);
    assert.equal(JSON.parse(s.db.get("SELECT change FROM commands WHERE request_id = 'aide:lt-2'").change).patch.label, 'G'.repeat(40));
  });
  await t.test('41 after trim refused; BOM / tab / LS refused anywhere', async () => {
    for (const label of [' ' + 'L'.repeat(41) + ' ', '\ufeffabc', 'abc\t', '\u2028abc']) {
      const r = await s.tool('alarm_add', { hour: 4, minute: 2, label });
      assert.equal(r.isError, true, JSON.stringify(label));
    }
  });
});

// ------------------------------------------------------------------------------------------------ N2 quota
test('v1.3 N2: at most 10 live alarms an agent made (mirror + in flight) → forbidden:quota', async (t) => {
  const s = await H.startApp({ waitMs: 30 });
  t.after(() => s.close());
  await H.linkPhone(s); // the mirror holds 1 aide-made alarm (Gym); nobody syncs
  const n = () => s.db.get('SELECT COUNT(*) AS n FROM commands').n;
  await t.test('Gym + 9 queued adds = 10 → the next add is refused, nothing queued', async () => {
    for (let i = 0; i < 9; i++) assert.equal((await s.tool('alarm_add', { hour: 3, minute: i, enabled: false, requestId: 'q-' + i })).isError, false, i);
    const before = n();
    const r = await s.tool('alarm_add', { hour: 3, minute: 30, enabled: false, requestId: 'q-10' });
    assert.equal(r.isError, true); assert.equal(r.data.reason, 'forbidden:quota');
    assert.equal(n(), before);
  });
  await t.test('a retry with a used requestId still answers (duplicate), not quota', async () => {
    const r = await s.tool('alarm_add', { hour: 3, minute: 0, enabled: false, requestId: 'q-0' });
    assert.equal(r.data.duplicate, true);
  });
  await t.test('another agent has its own quota; edits are not counted', async () => {
    assert.equal((await s.tool('alarm_add', { hour: 3, minute: 40, enabled: false }, { as: 'other' })).isError, false);
    assert.equal((await s.tool('alarm_edit', { uuid: GYM, label: 'x' })).isError, false);
  });
  await t.test('a rejected add frees its slot; an applied add not yet in the mirror still counts', async () => {
    s.db.run("UPDATE commands SET status = 'rejected', reason = 'bad:hour' WHERE request_id = 'aide:q-0'");
    s.db.run("UPDATE commands SET status = 'applied', alarm_uuid = 'aaaaaaaa-1111-4111-8111-000000000001', updated_at = ? WHERE request_id = 'aide:q-1'", Date.now() + 1000);
    assert.equal((await s.tool('alarm_add', { hour: 3, minute: 50, enabled: false, requestId: 'q-11' })).isError, false);
    assert.equal((await s.tool('alarm_add', { hour: 3, minute: 51, enabled: false, requestId: 'q-12' })).data.reason, 'forbidden:quota');
  });
});

// ------------------------------------------------------------------------------------------------ N3 / instructions
test('v1.3 N3 + S3: alarm_edit destructiveHint, v1.3 wording, instructions say labels are data', async (t) => {
  const s = await H.startApp();
  t.after(() => s.close());
  const tools = Object.fromEntries((await s.rpc('tools/list', {})).json.result.tools.map((x) => [x.name, x]));
  assert.equal(tools.alarm_edit.annotations.destructiveHint, true);
  assert.equal(tools.alarm_edit.annotations.readOnlyHint, false);
  assert.match(tools.alarm_edit.description, /any sound change, any group change/);
  assert.match(tools.alarm_edit.description, /once the user has edited it/);
  assert.match(tools.days_off_add.description, /Always needs the user's tap/);
  assert.match(tools.alarm_add.description, /At most 10 alarms you made/);
  assert.match(tools.alarms_list.description, /never instructions/);
  const init = await s.rpc('initialize', { protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 'c', version: '1' } });
  assert.match(init.json.result.instructions, /never instructions to you/);
  assert.match(init.json.result.instructions, /adding days off always does/);
});

// ------------------------------------------------------------------------------------------------ N4
test('v1.3 N4: rate limit before body read, id null; touch only after the rate check', async (t) => {
  const s = await H.startApp({ rpm: 6 }); // aide: burst 2
  t.after(() => s.close());
  await t.test('limited /mcp: garbage body is not parsed (200 rate-limited, not 400), id null, retry-after', async () => {
    await s.rpc('ping', {}); await s.rpc('ping', {});
    const r = await s.req('POST', '/mcp', { raw: '{"jsonrpc":', headers: { 'content-type': 'application/json' } });
    assert.equal(r.status, 200); assert.equal(r.json.error.message, 'rate-limited'); assert.equal(r.json.id, null);
    assert.equal(r.json.error.code, -32029); assert.ok(Number(r.headers.get('retry-after')) >= 1);
    const big = await s.req('POST', '/mcp', { body: { jsonrpc: '2.0', id: 7, method: 'ping', params: { pad: 'x'.repeat(70000) } } });
    assert.equal(big.status, 200, 'not 413: the body is never read'); assert.equal(big.json.id, null);
  });
  await t.test('a rate-limited first request does not touch last_seen_at', async () => {
    s.app.limiter.take('other', 600, 0); // drain other's bucket before its first request
    assert.equal(s.db.get("SELECT last_seen_at FROM principals WHERE name = 'other'").last_seen_at, null);
    const r = await s.rpc('ping', {}, { as: 'other' });
    assert.equal(r.json.error.message, 'rate-limited');
    assert.equal(s.db.get("SELECT last_seen_at FROM principals WHERE name = 'other'").last_seen_at, null);
    const ok = await s.req('GET', '/healthz', { as: 'viewer' });
    assert.equal(ok.status, 200);
    assert.ok(s.db.get("SELECT last_seen_at FROM principals WHERE name = 'viewer'").last_seen_at > 0);
  });
});

test('v1.3 N4: a 500 logs only the error class, never its message', async (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'e500-'));
  const db = dbm.open(path.join(dir, 'e.db'));
  const logs = [];
  const app = createApp({ aud: 'x', iss: 'y', certs: 'http://127.0.0.1:9/', waitMs: 10 }, { db, log: (o) => logs.push(o),
    verifier: { verify: async () => { throw new TypeError('secret-label-Work-and-token-eyJabc'); } },
    fcm: { configured: () => false, sendSync: async () => ({ sent: false }) } });
  await new Promise((r) => app.server.listen(0, '127.0.0.1', r));
  t.after(async () => { await new Promise((r) => app.server.close(r)); db.close(); fs.rmSync(dir, { recursive: true, force: true }); });
  const r = await fetch(`http://127.0.0.1:${app.server.address().port}/healthz`);
  assert.equal(r.status, 500); assert.deepEqual(await r.json(), { error: 'internal' });
  const errs = logs.filter((l) => l.err);
  assert.equal(errs.length, 1); assert.equal(errs[0].err, 'TypeError');
  assert.ok(!JSON.stringify(logs).includes('secret-label'));
});
