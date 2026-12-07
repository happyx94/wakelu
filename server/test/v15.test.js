'use strict';
// PROTOCOL v1.5 (lane S5): fixes from emulator QA Q1 — F12 an offline holder yields the slot, F3 the server's effective
// agent level = the phone's, F8 request_status of an undone change, F9 push coalescing per device, F6 on/off in DISABLE /
// ENABLE change-log entries, wording. Every rule has a break-it-on-purpose mutation in test/mutate.py (server.md "S5").
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const H = require('./helpers');
const C = require('../src/commands');
const F = require('../src/format');
const dbm = require('../src/db');
const devices = require('../src/devices');
const { createApp } = require('../src/server');
const { RULES_TEXT } = require('../src/guard');

const USER_ALARM = '11111111-1111-4111-8111-111111111111';
const GYM = '22222222-2222-4222-8222-222222222222';
const WHERE = 'Wakelu → Settings → Agent access (Wakelu Link) → Connected agents';
const reg = (s, device) => s.req('POST', '/v1/phone/register', { as: 'phone', body: { linkVersion: 1 }, device });
const idOf = (ph) => ph.device.split('.')[0];
const level = (s, ph, name, lvl) => s.req('POST', `/v1/phone/agents/${name}/level`, { as: 'phone', device: ph.device, body: { level: lvl } });
const list = async (s, as = 'aide') => (await s.tool('alarms_list', {}, { as })).data;
const canOf = (l, uuid) => { const a = l.alarms.find((x) => x.uuid === uuid); return [a.canChange, a.canChangeNote]; };

// ------------------------------------------------------------------------------------------------------- F12
test('v1.5 F12: an offline (Link off) holder yields to a keyless register; an active one still blocks', async (t) => {
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  const oldId = idOf(ph);
  await t.test('active holder: keyless register → 409 device-exists (no header, bad header), nothing created', async () => {
    for (const h of [undefined, oldId + '.' + 'A'.repeat(43)]) {
      const r = await reg(s, h);
      assert.equal(r.status, 409); assert.deepEqual(r.json, { error: 'device-exists' });
    }
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM devices').n, 1);
  });
  let ph2;
  await t.test('Link off, then a keyless register (reinstall / clear data / new phone) → 200 {deviceId, deviceKey}; old device retired', async () => {
    const appr = C.queue(s.db, { name: 'aide', level: 'full' }, { type: 'delete', uuid: USER_ALARM }, 'f12-a', null);
    s.db.run("UPDATE commands SET status = 'needs_approval', device_id = ? WHERE id = ?", oldId, appr.cmd.id);
    assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph.device, body: {} })).status, 200);
    s.db.run('INSERT INTO setup_keys(name, secret, expires_at, device_id) VALUES(?,?,?,?)', 'other', 'bound-secret-value-5678', Date.now() + 60e3, oldId);
    assert.equal(devices.liveDevice(s.db).id, oldId, 'liveDevice keeps the offline device (setup-key binding, agent table)');
    const r = await reg(s);
    assert.equal(r.status, 200);
    assert.deepEqual(Object.keys(r.json).sort(), ['deviceId', 'deviceKey']);
    assert.match(r.json.deviceId, /^[0-9a-f]{16}$/); assert.match(r.json.deviceKey, /^[A-Za-z0-9_-]{43}$/);
    assert.notEqual(r.json.deviceId, oldId);
    ph2 = { ...ph, device: `${r.json.deviceId}.${r.json.deviceKey}` };
    // v1.5.1 R2-4 (adapted): the new phone's first sync uploads, so it holds the slot (a never-uploaded one would yield)
    assert.equal((await H.upload(s, ph2)).status, 200);
    assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', oldId).status, 'replaced');
    assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', r.json.deviceId).status, 'active');
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM setup_keys').n, 0, 'the key bound to the old device is gone');
    assert.deepEqual({ ...s.db.get('SELECT status, reason FROM commands WHERE id = ?', appr.cmd.id) }, { status: 'rejected', reason: 'device-replaced' });
  });
  await t.test('the old phone: any call with its key → 409 {"error":"replaced"}; its re-register while the new one is active → 409 device-exists', async () => {
    const c = await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    assert.equal(c.status, 409); assert.deepEqual(c.json, { error: 'replaced' });
    const r = await reg(s, ph.device);
    assert.equal(r.status, 409); assert.deepEqual(r.json, { error: 'device-exists' });
  });
  await t.test('resume of an offline device with its own header is unchanged ({deviceId, resumed:true})', async () => {
    assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph2.device, body: {} })).status, 200);
    const r = await reg(s, ph2.device);
    assert.equal(r.status, 200); assert.deepEqual(r.json, { deviceId: idOf(ph2), resumed: true });
    assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', idOf(ph2)).status, 'active');
  });
  await t.test('the slot holder went offline: the old phone re-registering with its kept key gets a fresh pair (reclaim)', async () => {
    assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph2.device, body: {} })).status, 200);
    const r = await reg(s, ph.device);
    // v1.5.1 R2-2(4) (adapted): a new pair over the caller's own replaced key adds previous:"replaced"
    assert.equal(r.status, 200); assert.deepEqual(Object.keys(r.json).sort(), ['deviceId', 'deviceKey', 'previous']);
    assert.equal(r.json.previous, 'replaced');
    assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', idOf(ph2)).status, 'replaced');
    assert.equal(s.db.get("SELECT COUNT(*) AS n FROM devices WHERE status != 'replaced'").n, 1, 'one linked device at a time');
  });
  await t.test('admin window unchanged: an active holder is replaced by one keyless register', async () => {
    devices.openEnroll(s.db, 5);
    const r = await reg(s);
    assert.equal(r.status, 200);
    assert.equal(s.db.get("SELECT COUNT(*) AS n FROM devices WHERE status = 'active'").n, 1);
    // v1.5.1 R2-4 (adapted): it uploads once, so it holds the slot against the next keyless register
    assert.equal((await H.upload(s, { ...ph, device: `${r.json.deviceId}.${r.json.deviceKey}` })).status, 200);
    assert.equal((await reg(s)).status, 409, 'window single use');
  });
});

// ------------------------------------------------------------------------------------------------------- F3
/** The phone's rule, written independently from AgentTable.effective (AgentTable.kt:28-33) + AgentPolicy.decide
 *  (AgentPolicy.kt:46-60) as applied by SyncPlan.gate (SyncPlan.kt:178-181). rec = the phone's LocalAgent or null. */
function phoneGate(server, rec, change, alarm, agent) {
  const ord = { view: 0, edit_own: 1, full: 2 };
  const min = (a, b) => (ord[a] <= ord[b] ? a : b);
  if (rec && rec.revoked) return 'forbidden:revoked';
  const eff = !rec || rec.confirmedAt <= 0 ? min(server, 'edit_own') : min(server, rec.level);
  if (eff === 'view') return 'forbidden:level';
  if (eff === 'full' || change.type === 'add') return 'pass';
  if (change.type === 'days_off_add' || change.type === 'days_off_remove') return 'forbidden:level';
  if (!alarm) return 'pass';
  return alarm.createdBy === 'agent:' + agent ? 'pass' : 'forbidden:level';
}

test('v1.5 F3: the server applies the level the phone will apply (confirmation derived per device)', async (t) => {
  const s = await H.startApp({ waitMs: 30 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s, { confirm: false });
  const capNote = `Your server level is full, but the user has not confirmed it on the phone yet, so the phone holds you to edit_own: you can add alarms and change only the ones you made (no days off). The user has to confirm your level on the phone: ${WHERE}.`;
  const capRefusal = `The user has not confirmed your level on the phone yet, so the phone holds you to edit_own: you can add alarms and change only the ones you made (no days off). The user has to confirm your level on the phone: ${WHERE}.`;
  const aideCmds = () => s.db.get("SELECT COUNT(*) AS n FROM commands WHERE agent = 'aide'").n;

  await t.test('unconfirmed full: alarms_list yourLevel edit_own + serverLevel + levelNote; canChange no on the user\'s alarm, yes on its own', async () => {
    const l = await list(s);
    assert.equal(l.yourLevel, 'edit_own');
    assert.equal(l.serverLevel, 'full');
    assert.equal(l.levelNote, capNote);
    assert.deepEqual(canOf(l, USER_ALARM), ['no', 'level edit_own until the user confirms your level on the phone: only alarms you made']);
    assert.deepEqual(canOf(l, GYM), ['yes', 'you made this alarm']);
    const g = (await s.tool('alarm_get', { uuid: USER_ALARM })).data;
    assert.equal(g.canChange, 'no');
  });
  await t.test('unconfirmed full: off on the user\'s alarm / days off → refused up front forbidden:level + confirm note; nothing queued, no push', async () => {
    const pushes = s.pushes.length;
    for (const [tool, args] of [['alarm_set_enabled', { uuid: USER_ALARM, enabled: false, requestId: 'f3-off' }],
      ['alarm_delete', { uuid: USER_ALARM, requestId: 'f3-del' }], ['days_off_add', { from: '2027-01-04', to: '2027-01-05', requestId: 'f3-do' }]]) {
      const r = await s.tool(tool, args);
      assert.equal(r.isError, true, tool);
      assert.deepEqual(r.data, { status: 'refused', reason: 'forbidden:level', message: capRefusal }, tool);
    }
    assert.equal(aideCmds(), 0);
    assert.equal(s.pushes.length, pushes);
  });
  await t.test('unconfirmed full: adds and changes to its own alarms still go through', async () => {
    const a = await s.tool('alarm_add', { hour: 7, minute: 0, requestId: 'f3-add' });
    assert.equal(a.isError, false); assert.equal(a.data.status, 'waiting for phone');
    const e = await s.tool('alarm_edit', { uuid: GYM, label: 'Gym 2', requestId: 'f3-own' });
    assert.equal(e.isError, false); assert.equal(e.data.status, 'waiting for phone');
    assert.equal(s.db.get("SELECT level FROM commands WHERE request_id = 'aide:f3-add'").level, 'full', 'the mailbox still stores + sends the SERVER level');
    const got = (await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).json.commands;
    assert.deepEqual(got.map((c) => c.level), ['full', 'full']);
    s.db.run("DELETE FROM commands WHERE agent = 'aide'");
  });
  await t.test('server edit_own / view agents are not capped: no serverLevel / levelNote keys, refusal texts as before', async () => {
    const l = await list(s, 'cc');
    assert.equal(l.yourLevel, 'edit_own');
    assert.ok(!('serverLevel' in l) && !('levelNote' in l));
    assert.deepEqual(canOf(l, USER_ALARM), ['no', 'level edit_own: only alarms you made']);
    const r = await s.tool('alarm_delete', { uuid: USER_ALARM, requestId: 'f3-cc' }, { as: 'cc' });
    assert.equal(r.data.message, 'Your level (edit_own) only lets you add alarms and change the ones you made (no days off). The user can raise it on the phone.');
    const v = await s.tool('alarm_delete', { uuid: USER_ALARM, requestId: 'f3-v' }, { as: 'viewer' });
    assert.deepEqual(v.data, { status: 'refused', reason: 'forbidden:level',
      message: 'Your level is view (read only). The user can raise it on the phone (Settings → Agent access (Wakelu Link) → Connected agents).' });
    assert.ok(!('levelNote' in (await list(s, 'viewer'))));
  });
  await t.test('The user confirms aide at full on the phone (POST level) → yourLevel full, no note, the guard pre-check as before', async () => {
    assert.equal((await level(s, ph, 'aide', 'full')).status, 200);
    const rec = s.db.get("SELECT level, revoked, confirmed_at FROM agent_confirm WHERE device_id = ? AND agent = 'aide'", idOf(ph));
    assert.deepEqual([rec.level, rec.revoked, rec.confirmed_at > 0], ['full', 0, true]);
    const l = await list(s);
    assert.equal(l.yourLevel, 'full'); assert.ok(!('serverLevel' in l) && !('levelNote' in l));
    assert.equal(canOf(l, USER_ALARM)[0], 'needs approval');
    const r = await s.tool('alarm_set_enabled', { uuid: USER_ALARM, enabled: false, requestId: 'f3-ok' });
    assert.equal(r.isError, false); assert.equal(r.data.precheckReason, 'guard:user-alarm');
    s.db.run("DELETE FROM commands WHERE agent = 'aide'");
  });
  await t.test('confirmed lower on the phone, raised on the server later → capped at the phone level, its own note', async () => {
    assert.equal((await level(s, ph, 'aide', 'edit_own')).status, 200);
    s.db.run("UPDATE principals SET level = 'full' WHERE name = 'aide'"); // wakelu-admin principal level aide full
    const l = await list(s);
    assert.equal(l.yourLevel, 'edit_own'); assert.equal(l.serverLevel, 'full');
    assert.equal(l.levelNote, `Your server level is full, but the user set edit_own for you on the phone, and the phone's setting wins. Only the user can raise it there: ${WHERE}.`);
    assert.deepEqual(canOf(l, USER_ALARM), ['no', 'The user set edit_own for you on the phone: only alarms you made']);
    const r = await s.tool('alarm_delete', { uuid: USER_ALARM, requestId: 'f3-low' });
    assert.deepEqual(r.data, { status: 'refused', reason: 'forbidden:level',
      message: `The user set your level to edit_own on the phone: you can add alarms and change only the ones you made (no days off). Only the user can raise it there: ${WHERE}.` });
    assert.equal((await level(s, ph, 'aide', 'view')).status, 200);
    s.db.run("UPDATE principals SET level = 'full' WHERE name = 'aide'");
    const lv = await list(s);
    assert.equal(lv.yourLevel, 'view');
    assert.deepEqual(canOf(lv, GYM), ['no', 'The user set view (read only) for you on the phone']);
    assert.equal((await s.tool('alarm_add', { hour: 6, minute: 1, requestId: 'f3-vw' })).data.reason, 'forbidden:level');
  });
  await t.test('removed on the phone, un-revoked on the server → every write forbidden:revoked; a setup-key reveal confirms again', async () => {
    assert.equal((await s.req('POST', '/v1/phone/agents/aide/revoke', { as: 'phone', device: ph.device, body: {} })).status, 200);
    assert.equal((await s.rpc('tools/list', {})).status, 403, 'revoked on the server');
    s.db.run("UPDATE principals SET revoked_at = NULL WHERE name = 'aide'"); // wakelu-admin principal unrevoke aide
    const l = await list(s);
    // v1.5.1 (lane S6) fix 2: the restore path names the new agent key first (a phone Remove also revokes the principal).
    const note = `The user removed your access on the phone: it refuses every change from you (forbidden:revoked). Getting it back needs a new agent key from whoever runs the Link server, and then the user copying your new setup key on the phone (${WHERE}).`;
    assert.equal(l.yourLevel, 'view'); assert.equal(l.serverLevel, 'full'); assert.equal(l.levelNote, note);
    assert.deepEqual(canOf(l, GYM), ['no', 'The user removed your access on the phone']);
    const r = await s.tool('alarm_add', { hour: 6, minute: 2, requestId: 'f3-rv' });
    assert.deepEqual(r.data, { status: 'refused', reason: 'forbidden:revoked', message: note });
    // a level change keeps the removal (AgentTable.setLevel keeps revoked)
    assert.equal((await level(s, ph, 'aide', 'full')).status, 200);
    assert.equal((await s.tool('alarm_add', { hour: 6, minute: 3, requestId: 'f3-rv2' })).data.reason, 'forbidden:revoked');
    s.db.run('INSERT INTO setup_keys(name, secret, expires_at, device_id) VALUES(?,?,?,?)', 'aide', 'aide-setup-secret-0001', Date.now() + 60e3, idOf(ph));
    assert.equal((await s.req('GET', '/v1/phone/agents/aide/setup-key', { as: 'phone', device: ph.device })).status, 200);
    const l2 = await list(s);
    assert.equal(l2.yourLevel, 'full'); assert.ok(!('levelNote' in l2));
  });
  await t.test('a failed / expired setup-key reveal records nothing', async () => {
    assert.equal(s.db.get("SELECT COUNT(*) AS n FROM agent_confirm WHERE agent = 'other'").n, 0);
    s.db.run('INSERT INTO setup_keys(name, secret, expires_at, device_id) VALUES(?,?,?,?)', 'other', 'other-setup-secret-001', Date.now() - 1, idOf(ph));
    assert.equal((await s.req('GET', '/v1/phone/agents/other/setup-key', { as: 'phone', device: ph.device })).status, 404);
    assert.equal(s.db.get("SELECT COUNT(*) AS n FROM agent_confirm WHERE agent = 'other'").n, 0);
    assert.equal((await list(s, 'other')).yourLevel, 'edit_own');
    s.db.run('INSERT INTO setup_keys(name, secret, expires_at, device_id) VALUES(?,?,?,?)', 'other', 'other-setup-secret-002', Date.now() + 60e3, idOf(ph));
    assert.equal((await s.req('GET', '/v1/phone/agents/other/setup-key', { as: 'phone', device: ph.device })).status, 200);
    assert.equal((await list(s, 'other')).yourLevel, 'full');
  });
  await t.test('per device: Link off keeps the table; a new phone starts unconfirmed; the same phone (kept key) carries it over', async () => {
    assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph.device, body: {} })).status, 200);
    assert.equal((await list(s)).yourLevel, 'full', 'Link off: the offline phone\'s table still applies');
    const n = await reg(s); // new phone (keyless; the offline holder yields — F12)
    const ph2 = { ...ph, device: `${n.json.deviceId}.${n.json.deviceKey}`, seq: 0 };
    await H.upload(s, ph2);
    assert.equal((await list(s)).yourLevel, 'edit_own', 'a new phone has confirmed nobody');
    assert.equal((await list(s, 'other')).yourLevel, 'edit_own');
    assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph2.device, body: {} })).status, 200);
    const back = await reg(s, ph.device); // the first phone again, with its kept (replaced) key → fresh pair, its table kept
    assert.equal(back.status, 200); assert.ok(back.json.deviceKey);
    assert.equal((await list(s)).yourLevel, 'full', 'carried over from the device whose key it proved');
  });
});

test('v1.5 F3: the up-front answer equals the phone rule for every server level × phone record × change', async (t) => {
  const s = await H.startApp({ waitMs: 10 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s, { confirm: false, token: null });
  const dev = idOf(ph);
  const recs = [null, { level: 'view', revoked: 0 }, { level: 'edit_own', revoked: 0 }, { level: 'full', revoked: 0 }, { level: 'full', revoked: 1 }];
  const alarms = H.fixtureAlarms();
  const cases = [['alarm_add', { hour: 8, minute: 8 }, { type: 'add' }, null], ['alarm_edit', { uuid: GYM, label: 'x' }, { type: 'edit' }, alarms[1]],
    ['alarm_edit', { uuid: USER_ALARM, label: 'x' }, { type: 'edit' }, alarms[0]], ['days_off_add', { from: '2027-02-01', to: '2027-02-02' }, { type: 'days_off_add' }, null],
    ['days_off_remove', { from: '2027-02-01', to: '2027-02-02' }, { type: 'days_off_remove' }, null]];
  let n = 0; let checked = 0;
  for (const server of ['view', 'edit_own', 'full']) {
    for (const rec of recs) {
      s.db.run("UPDATE principals SET level = ? WHERE name = 'aide'", server);
      s.db.run('DELETE FROM agent_confirm');
      if (rec) s.db.run('INSERT INTO agent_confirm(device_id, agent, level, revoked, confirmed_at) VALUES(?,?,?,?,?)', dev, 'aide', rec.level, rec.revoked, Date.now());
      const phoneRec = rec && { level: rec.level, revoked: !!rec.revoked, confirmedAt: Date.now() };
      const l = await list(s);
      const ord = { view: 0, edit_own: 1, full: 2 };
      const eff = rec && rec.revoked ? 'view' : [server, rec ? rec.level : 'edit_own'].sort((a, b) => ord[a] - ord[b])[0];
      assert.equal(l.yourLevel, eff, `yourLevel ${server}/${JSON.stringify(rec)}`);
      for (const [tool, args, change, alarm] of cases) {
        s.db.run("DELETE FROM commands WHERE agent = 'aide'");
        const r = await s.tool(tool, { ...args, requestId: 'mx-' + (++n) });
        const want = phoneGate(server, phoneRec, change, alarm, 'aide');
        const got = r.isError && /^forbidden:(level|revoked)$/.test(r.data.reason) ? r.data.reason : 'pass';
        assert.equal(got, want, `${tool} ${JSON.stringify(args)} server=${server} rec=${JSON.stringify(rec)}: ${JSON.stringify(r.data)}`);
        checked++;
      }
    }
  }
  assert.equal(checked, 75);
});

// ------------------------------------------------------------------------------------------------------- F8
test('v1.5 F8: request_status of a change the user undid on the phone says "undone on the phone" + when', async (t) => {
  const s = await H.startApp({ waitMs: 1500 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  s.fcm.onPush = () => { H.phoneSync(s, ph).catch(() => {}); };
  const add = await s.tool('alarm_add', { hour: 6, minute: 30, label: 'Undo me', enabled: false, requestId: 'u-1' });
  assert.equal(add.data.status, 'confirmed by phone');
  const keep = await s.tool('alarm_add', { hour: 6, minute: 40, label: 'Keep me', enabled: false, requestId: 'u-2' });
  assert.equal(keep.data.status, 'confirmed by phone');
  s.fcm.onPush = null;
  const entry = ph.changes.find((c) => c.requestId === 'aide:u-1');
  const at = Date.now();
  // The user taps Undo in the notification: the phone removes the alarm and logs UNDO with requestId "undo:<seq>"
  const gone = ph.alarms.find((a) => a.uuid === entry.alarmUuid);
  ph.alarms = ph.alarms.filter((a) => a !== gone);
  ph.changes.push({ seq: ph.changes.length + 1, at, by: 'user', action: 'UNDO', alarmUuid: entry.alarmUuid, before: gone, after: null,
    requestId: 'undo:' + entry.seq, status: 'APPLIED', note: `undo:${entry.seq}:ADD` });
  assert.equal((await H.upload(s, ph)).status, 200);
  await t.test('request_status: status "undone on the phone", undoneAt = the Undo entry\'s time', async () => {
    const r = (await s.tool('request_status', { requestId: 'u-1' })).data;
    assert.equal(r.status, 'undone on the phone');
    assert.deepEqual(r.undoneAt, F.instant(at, 'America/New_York'));
    assert.equal(r.requestId, 'aide:u-1'); assert.equal(r.change, 'add');
  });
  await t.test('the same mapping on a duplicate resend; other requests unchanged', async () => {
    const d = await s.tool('alarm_add', { hour: 6, minute: 30, requestId: 'u-1' });
    assert.equal(d.data.duplicate, true); assert.equal(d.data.status, 'undone on the phone');
    const k = (await s.tool('request_status', { requestId: 'u-2' })).data;
    assert.equal(k.status, 'confirmed by phone'); assert.ok(!('undoneAt' in k));
  });
  await t.test('changes_recent unchanged: yourRecentRequests still says confirmed by phone; the UNDO entry is listed', async () => {
    const c = (await s.tool('changes_recent', {})).data;
    assert.equal(c.yourRecentRequests.find((x) => x.requestId === 'aide:u-1').status, 'confirmed by phone');
    assert.equal(c.changes[0].action, 'UNDO'); assert.equal(c.changes[0].requestId, 'undo:' + entry.seq);
  });
  await t.test('only an APPLIED Undo counts (LinkWire.isUndone)', async () => {
    ph.changes.at(-1).status = 'REJECTED';
    await H.upload(s, ph);
    assert.equal((await s.tool('request_status', { requestId: 'u-1' })).data.status, 'confirmed by phone');
  });
});

// ------------------------------------------------------------------------------------------------------- F9
test('v1.5 F9: at most one outstanding push per device (+ one follow-up ≥ 20 s), reset by a fetch, kept across a restart', async (t) => {
  const s = await H.startApp({ waitMs: 20 });
  let closed = false;
  t.after(async () => { if (!closed) await s.close(); });
  const ph = await H.linkPhone(s);
  const dev = idOf(ph);
  const back = (ms) => s.db.run('UPDATE devices SET push_attempt_at = push_attempt_at - ? WHERE id = ?', ms, dev);
  // own-alarm edits (always allowed, not limited by the 10-alarm quota)
  const add = (i) => s.tool('alarm_edit', { uuid: GYM, label: 'G' + i, requestId: 'b-' + i });
  const p0 = s.pushes.length;
  await t.test('a burst of 12 queued commands → 1 push; the others say "already pushed"; one push_log row', async () => {
    const notes = [];
    for (let i = 0; i < 12; i++) notes.push((await add(i)).data.push);
    assert.equal(s.pushes.length - p0, 1);
    assert.deepEqual(notes, ['sent', ...Array(11).fill('already pushed')]);
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM push_log WHERE device_id = ?', dev).n, 1);
    assert.equal(s.logs.filter((l) => l.evt === 'push' && l.note === 'coalesced').length, 11);
    assert.equal(s.db.get('SELECT pushes FROM commands WHERE request_id = ?', 'aide:b-11').pushes, 0, 'a coalesced write is not an attempt');
  });
  await t.test('still unfetched ≥ 20 s later: ONE follow-up, then none (≤ 2 for the burst)', async () => {
    back(19e3);
    assert.equal((await add(12)).data.push, 'already pushed', '< 20 s');
    back(2e3);
    assert.equal((await add(13)).data.push, 'sent');
    back(600e3);
    assert.equal((await add(14)).data.push, 'already pushed');
    assert.equal(s.pushes.length - p0, 2);
  });
  await t.test('the 60 s sweep obeys the gate (no re-push while 2 attempts wait unfetched)', async () => {
    s.db.run("UPDATE commands SET created_at = created_at - 600e3, pushed_at = NULL WHERE status = 'queued'");
    assert.equal(await s.app.repush(), 0);
    assert.equal((await s.app.tick()).repush, 0);
    assert.equal(s.pushes.length - p0, 2);
  });
  await t.test('the phone fetches → the next command gets 1 new push', async () => {
    await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    assert.equal(s.db.get('SELECT push_since_fetch AS n FROM devices WHERE id = ?', dev).n, 0);
    assert.equal((await add(15)).data.push, 'sent');
    assert.equal((await add(16)).data.push, 'already pushed');
    assert.equal(s.pushes.length - p0, 3);
  });
  await t.test('no token → the usual note, never "already pushed" (only real attempts count)', async () => {
    s.db.run('UPDATE devices SET push_token = NULL WHERE id = ?', dev);
    assert.equal((await add(17)).data.push, 'no push token');
    s.db.run('UPDATE devices SET push_token = ? WHERE id = ?', 'fcm-token-'.padEnd(40, 'y'), dev);
  });
  await t.test('the phone re-posts the same push token → gate unchanged; a NEW token (Link on, token refresh) reopens it', async () => {
    const n = () => s.db.get('SELECT push_since_fetch AS n FROM devices WHERE id = ?', dev).n;
    assert.equal(n(), 1);
    const same = await s.req('POST', '/v1/phone/push-token', { as: 'phone', device: ph.device, body: { token: 'fcm-token-'.padEnd(40, 'y') } });
    assert.equal(same.status, 200); assert.deepEqual(same.json, { ok: true, push: 'on' });
    assert.equal(n(), 1);
    assert.equal((await add(18)).data.push, 'already pushed');
    const fresh = await s.req('POST', '/v1/phone/push-token', { as: 'phone', device: ph.device, body: { token: 'fcm-token-'.padEnd(40, 'z') } });
    assert.equal(fresh.status, 200); assert.deepEqual(fresh.json, { ok: true, push: 'on' });
    assert.equal(n(), 0);
    assert.equal((await add(19)).data.push, 'sent');
    assert.equal((await add(20)).data.push, 'already pushed');
    assert.equal(s.pushes.slice(p0).filter(Boolean).length, 4, 'real sends (the no-token call above reached the stub with null)');
  });
  await t.test('restart (new process state, new DB connection, same file) → no extra pushes', async () => {
    const file = path.join(s.dir, 'test.db');
    await new Promise((r) => s.app.server.close(r));
    const db2 = dbm.open(file);
    const pushes2 = [];
    const fcm2 = { configured: () => true, async sendSync(tok) { pushes2.push(tok); return { sent: true, httpStatus: 200, note: 'sent' }; } };
    const app2 = createApp({ aud: H.AUD, iss: H.ISS, certs: s.certs.url, waitMs: 20, dbFile: '' }, { db: db2, fcm: fcm2, log: () => {} });
    await new Promise((r) => app2.server.listen(0, '127.0.0.1', r));
    try {
      s.db.run("UPDATE commands SET created_at = created_at - 600e3, pushed_at = NULL WHERE status = 'queued'");
      assert.equal(await app2.repush(), 0, 'sweep right after the restart');
      const r = await app2.push({ id: dev }, 'write');
      assert.deepEqual(r, { sent: false, httpStatus: 0, note: 'already pushed', coalesced: true });
      const base = `http://127.0.0.1:${app2.server.address().port}`;
      const res = await fetch(base + '/mcp', { method: 'POST', headers: { 'cf-access-jwt-assertion': H.jwt({ common_name: H.CID.aide }),
        accept: 'application/json, text/event-stream', 'content-type': 'application/json' },
      body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: 'alarm_add', arguments: { hour: 9, minute: 30, enabled: false, requestId: 'b-30' } } }) });
      const data = JSON.parse((await res.json()).result.content[0].text);
      assert.equal(data.push, 'already pushed');
      assert.equal(pushes2.length, 0);
    } finally {
      await new Promise((r) => app2.server.close(r)); db2.close();
    }
    closed = true;
    s.db.close(); await s.certs.close(); fs.rmSync(s.dir, { recursive: true, force: true });
  });
});

// ------------------------------------------------------------------------------------------------------- F6
test('v1.5 F6: changes_recent DISABLE / ENABLE entries show the on/off state; other entries unchanged', async (t) => {
  const s = await H.startApp({ waitMs: 1500 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  s.fcm.onPush = () => { H.phoneSync(s, ph).catch(() => {}); };
  assert.equal((await s.tool('alarm_set_enabled', { uuid: GYM, enabled: false, requestId: 'd-1' })).data.status, 'confirmed by phone');
  assert.equal((await s.tool('alarm_edit', { uuid: GYM, label: 'Gym B', requestId: 'd-2' })).data.status, 'confirmed by phone');
  assert.equal((await s.tool('alarm_set_enabled', { uuid: GYM, enabled: true, requestId: 'd-3' })).data.status, 'confirmed by phone');
  const off = await s.tool('alarm_set_enabled', { uuid: USER_ALARM, enabled: false, requestId: 'd-4' }); // needs approval: nothing changed
  assert.equal(off.data.status, 'needs approval on the phone');
  s.fcm.onPush = null;
  const c = (await s.tool('changes_recent', {})).data.changes;
  const by = (rid) => c.find((x) => x.requestId === 'aide:' + rid);
  assert.deepEqual([by('d-1').action, by('d-1').before, by('d-1').after], ['DISABLE', '5:15 AM "Gym" (on)', '5:15 AM "Gym" (off)']);
  assert.deepEqual([by('d-2').action, by('d-2').before, by('d-2').after], ['EDIT', '5:15 AM "Gym"', '5:15 AM "Gym B"']);
  assert.deepEqual([by('d-3').action, by('d-3').before, by('d-3').after], ['ENABLE', '5:15 AM "Gym B" (off)', '5:15 AM "Gym B" (on)']);
  assert.deepEqual([by('d-4').action, by('d-4').before, by('d-4').after], ['DISABLE', null, null], 'not applied: no before/after');
});

// ------------------------------------------------------------------------------------------------------- wording
test('v1.5 wording: "Agent access (Wakelu Link)" everywhere; no "Undo for every change" promise', async (t) => {
  const s = await H.startApp({ waitMs: 20 });
  t.after(() => s.close());
  await t.test('tool descriptions: notification for every change, most with Undo', async () => {
    const tools = (await s.rpc('tools/list', {})).json.result.tools;
    const writes = tools.filter((x) => /queues a change/.test(x.description));
    assert.equal(writes.length, 8);
    for (const w of writes) {
      assert.ok(w.description.includes('The user gets a notification for every change you make, most with Undo.'), w.name);
      assert.ok(!w.description.includes('with Undo for every change'), w.name);
    }
  });
  await t.test('changeRules: "(the user gets a notification, most with Undo)"', () => {
    assert.ok(RULES_TEXT.includes('apply directly (the user gets a notification, most with Undo);'));
    assert.ok(!RULES_TEXT.includes('(the user gets Undo)'));
  });
  await t.test('device_status with Link off names the phone row', async () => {
    const d = (await s.tool('device_status', {})).data;
    assert.equal(d.note, 'Wakelu Link is off: no phone is linked. The user turns it on in Wakelu → Settings → Agent access (Wakelu Link).');
  });
  await t.test('every server text naming the setting says "Agent access (Wakelu Link)"', () => {
    const src = path.join(__dirname, '..', 'src');
    let n = 0;
    for (const f of fs.readdirSync(src).filter((x) => x.endsWith('.js'))) {
      const text = fs.readFileSync(path.join(src, f), 'utf8');
      for (const m of text.matchAll(/Agent access(.{0,16})/g)) { n++; assert.ok(m[1].startsWith(' (Wakelu Link)'), `${f}: ${m[0]}`); }
      assert.ok(!/Undo for every change|every change you make\. *$/m.test(text), f);
    }
    assert.ok(n >= 3, 'found ' + n);
  });
});
