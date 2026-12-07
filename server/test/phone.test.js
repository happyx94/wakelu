'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const H = require('./helpers');
const C = require('../src/commands');
const { validateState } = require('../src/mirror');
const devices = require('../src/devices');

const alarm = (extra = {}) => ({ ...H.fixtureAlarms()[0], ...extra });

const doc = (extra = {}) => ({ format: 'wakelu.backup', version: 1, sections: ['ALARMS', 'DAYS_OFF'], alarms: [], ...extra });
const state = (extra = {}, d = {}) => ({ link: 1, deviceSeq: 1, zone: 'America/New_York', doc: doc(d), next: {}, changes: [], pendingApprovals: [], ...extra });

test('state upload validation (PROTOCOL §3 + v1.3 S7: bad-mirror:<path>)', async (t) => {
  const rows = [
    ['good', state(), null],
    ['good with the fixture alarms', state({}, { alarms: H.fixtureAlarms() }), null],
    ['good, Asia/Taipei', state({ zone: 'Asia/Taipei' }), null],
    ['lowercase section names tolerated', state({}, { sections: ['alarms', 'daysOff'] }), null],
    ['extra top-level key', state({ deviceName: 'Galaxy' }), 'bad-mirror:body.deviceName'],
    ['imei smuggled at top level', state({ imei: '35' }), 'bad-mirror:body.imei'],
    ['wrong format', state({}, { format: 'other' }), 'bad-mirror:doc.format'],
    ['version 2', state({}, { version: 2 }), 'bad-mirror:doc.version'],
    ['settings section listed', state({}, { sections: ['ALARMS', 'SETTINGS'] }), 'bad-mirror:doc.sections[1]'],
    ['settings key present', state({}, { settings: { theme: 1 } }), 'bad-mirror:doc.settings'],
    ['link != 1', state({ link: 2 }), 'bad-mirror:link'],
    ['bad zone', state({ zone: '../etc' }), 'bad-mirror:zone'],
    ['unknown but well-formed zone accepted (v1.4 R-N10)', state({ zone: 'Mars/Base' }), null],
    ['malformed zone: empty segment', state({ zone: 'Mars//Base' }), 'bad-mirror:zone'],
    ['malformed zone: space', state({ zone: 'Mars Base' }), 'bad-mirror:zone'],
    ['malformed zone: empty', state({ zone: '' }), 'bad-mirror:zone'],
    ['negative seq', state({ deviceSeq: -1 }), 'bad-mirror:deviceSeq'],
    ['alarm hour 24', state({}, { alarms: [alarm({ hour: 24 })] }), 'bad-mirror:doc.alarms[0].hour'],
    ['alarm uuid injection', state({}, { alarms: [alarm({ uuid: "'; DROP TABLE mirror;--" })] }), 'bad-mirror:doc.alarms[0].uuid'],
    ['next not epoch', state({ next: { a: 'soon' } }), 'bad-mirror:next.a'],
    ['51 changes', state({ changes: Array.from({ length: 51 }, () => ({})) }), 'bad-mirror:changes'],
    ['array body', [], 'bad-mirror:body'],
  ];
  for (const [name, s, want] of rows) await t.test(name, () => assert.equal(validateState(s), want));

  const s = await H.startApp();
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  await t.test('HTTP: good upload 200, bad 400, too big 413, stale seq 409', async () => {
    assert.equal((await s.req('PUT', '/v1/phone/state', { as: 'phone', device: ph.device, body: state({ deviceSeq: 5 }) })).status, 200);
    const bad = await s.req('PUT', '/v1/phone/state', { as: 'phone', device: ph.device, body: state({ deviceSeq: 6, extra: 1 }) });
    assert.equal(bad.status, 400); assert.equal(bad.json.error, 'bad-mirror:body.extra');
    const big = await s.req('PUT', '/v1/phone/state', { as: 'phone', device: ph.device, body: state({ deviceSeq: 7 }, { alarms: [alarm({ label: 'x'.repeat(300 * 1024) })] }) });
    assert.equal(big.status, 413);
    const stale = await s.req('PUT', '/v1/phone/state', { as: 'phone', device: ph.device, body: state({ deviceSeq: 2 }) });
    assert.equal(stale.status, 409); assert.equal(stale.json.error, 'stale-seq');
    const nj = await s.req('PUT', '/v1/phone/state', { as: 'phone', device: ph.device, raw: '{not json', headers: { 'content-type': 'application/json' } });
    assert.equal(nj.status, 400);
  });
});

test('phone routes: register, push token, agents, setup key, offline', async (t) => {
  const s = await H.startApp();
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  await t.test('register returns 16-hex id + 43-char key; key stored only as SHA-256', () => {
    const [id, key] = ph.device.split('.');
    assert.match(id, /^[0-9a-f]{16}$/); assert.equal(key.length, 43);
    const row = s.db.get('SELECT * FROM devices WHERE id = ?', id);
    assert.equal(Buffer.from(row.key_hash).length, 32);
    assert.ok(!JSON.stringify(s.db.all('SELECT * FROM devices')).includes(key));
  });
  await t.test('register with unknown key → 400', async () => {
    assert.equal((await s.req('POST', '/v1/phone/register', { as: 'phone', body: { linkVersion: 1, model: 'SM-S926' } })).status, 400);
  });
  await t.test('push token: bad → 400, null clears', async () => {
    assert.equal((await s.req('POST', '/v1/phone/push-token', { as: 'phone', device: ph.device, body: { token: '$(id)' } })).status, 400);
    assert.equal((await s.req('POST', '/v1/phone/push-token', { as: 'phone', device: ph.device, body: { token: null } })).json.push, 'off');
    assert.equal((await s.req('POST', '/v1/phone/push-token', { as: 'phone', device: ph.device, body: { token: 'tok-'.padEnd(30, 'y') } })).json.push, 'on');
  });
  await t.test('agents list + level change', async () => {
    const r = await s.req('GET', '/v1/phone/agents', { as: 'phone', device: ph.device });
    assert.equal(r.status, 200);
    const cc = r.json.find((a) => a.name === 'claude-code');
    assert.deepEqual(Object.keys(cc).sort(), ['clientId', 'lastSeenAt', 'level', 'name', 'revoked', 'setupKeyAvailable']);
    assert.equal((await s.req('POST', '/v1/phone/agents/claude-code/level', { as: 'phone', device: ph.device, body: { level: 'root' } })).status, 400);
    assert.equal((await s.req('POST', '/v1/phone/agents/claude-code/level', { as: 'phone', device: ph.device, body: { level: 'full' } })).json.level, 'full');
    assert.equal((await s.req('POST', '/v1/phone/agents/..%2f..%2fetc/level', { as: 'phone', device: ph.device, body: { level: 'full' } })).status, 404);
    assert.equal((await s.req('POST', '/v1/phone/agents/phone/revoke', { as: 'phone', device: ph.device, body: {} })).status, 404);
  });
  await t.test('setup key is revealed exactly once, expired key never', async () => {
    const devId = ph.device.slice(0, 16);
    s.db.run('INSERT INTO setup_keys(name, secret, expires_at, device_id) VALUES(?,?,?,?)', 'aide', 'test-secret-value-1234', Date.now() + 60e3, devId);
    let a = (await s.req('GET', '/v1/phone/agents', { as: 'phone', device: ph.device })).json.find((x) => x.name === 'aide');
    assert.equal(a.setupKeyAvailable, true);
    const r1 = await s.req('GET', '/v1/phone/agents/aide/setup-key', { as: 'phone', device: ph.device });
    assert.deepEqual(r1.json, { clientId: H.CID.aide, clientSecret: 'test-secret-value-1234' });
    assert.equal((await s.req('GET', '/v1/phone/agents/aide/setup-key', { as: 'phone', device: ph.device })).status, 404);
    s.db.run('INSERT INTO setup_keys(name, secret, expires_at, device_id) VALUES(?,?,?,?)', 'viewer', 'old-secret-value-1234', Date.now() - 1, devId);
    assert.equal((await s.req('GET', '/v1/phone/agents/viewer/setup-key', { as: 'phone', device: ph.device })).status, 404);
    a = (await s.req('GET', '/v1/phone/agents', { as: 'phone', device: ph.device })).json.find((x) => x.name === 'viewer');
    assert.equal(a.setupKeyAvailable, false);
  });
  await t.test('v1.3 M2: a second keyless register → 409 device-exists, old device untouched', async () => {
    const r = await s.req('POST', '/v1/phone/register', { as: 'phone', body: { linkVersion: 1 } });
    assert.equal(r.status, 409); assert.deepEqual(r.json, { error: 'device-exists' });
    assert.equal((await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).status, 200);
    assert.equal(s.db.get("SELECT COUNT(*) AS n FROM devices WHERE status = 'active'").n, 1);
  });
  await t.test('v1.3 M2: inside an admin window a keyless register replaces the old device (409 replaced) and drops its mirror', async () => {
    devices.openEnroll(s.db, 5);
    const ph2 = await H.linkPhone(s);
    const r = await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    assert.equal(r.status, 409); assert.equal(r.json.error, 'replaced');
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM mirror').n, 1);
    ph.device = ph2.device;
  });
  await t.test('offline: queued → rejected link-off, token + mirror deleted, later calls 409', async () => {
    const q = await s.tool('alarm_add', { hour: 3, minute: 17, requestId: 'off-1' }); // nobody answers → waits
    assert.equal(q.data.status, 'waiting for phone');
    const r = await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph.device, body: {} });
    assert.equal(r.status, 200); assert.equal(r.json.rejected, 1);
    const st = await s.tool('request_status', { requestId: 'off-1' });
    assert.match(st.data.status, /Link was switched off/);
    const dev = s.db.get("SELECT * FROM devices WHERE status = 'offline'");
    assert.equal(dev.push_token, null);
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM mirror').n, 0);
    assert.equal((await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).status, 409);
    assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph.device, body: {} })).status, 200, 'offline is idempotent');
    const ds = await s.tool('device_status', {});
    assert.equal(ds.data.linked, false);
  });
});

test('command lifecycle, idempotency, expiry', async (t) => {
  const s = await H.startApp({ waitMs: 300 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  const agent = { name: 'aide', level: 'full' };
  await t.test('same requestId twice → one command', async () => {
    const a = await s.tool('alarm_add', { hour: 3, minute: 17, requestId: 'dup-1' });
    const b = await s.tool('alarm_add', { hour: 3, minute: 17, requestId: 'dup-1' });
    assert.equal(a.data.commandId, b.data.commandId); assert.equal(b.data.duplicate, true);
    assert.equal(s.db.get("SELECT COUNT(*) AS n FROM commands WHERE request_id = 'aide:dup-1'").n, 1);
    assert.equal(a.data.requestId, 'aide:dup-1');
  });
  await t.test('requestIds are namespaced per agent', () => {
    const x = C.queue(s.db, { name: 'other', level: 'full' }, { type: 'delete', uuid: 'x' }, 'dup-1', null);
    assert.equal(x.duplicate, false); assert.equal(x.cmd.request_id, 'other:dup-1');
  });
  await t.test('no requestId → srv-<12hex>', () => {
    const x = C.queue(s.db, agent, { type: 'delete', uuid: 'y' }, '', null);
    assert.match(x.cmd.request_id, /^aide:srv-[0-9a-f]{12}$/);
  });
  await t.test('delivery marks delivered and redelivers until acked; ack is final', async () => {
    const cmds = (await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).json.commands;
    assert.ok(cmds.length >= 3);
    const c = cmds[0];
    assert.deepEqual(Object.keys(c).sort(), ['by', 'change', 'createdAt', 'expiresAt', 'id', 'level', 'requestId']);
    assert.equal(c.by, 'agent:aide'); assert.equal(c.expiresAt - c.createdAt, 12 * 3600e3);
    assert.equal(s.db.get('SELECT status FROM commands WHERE id = ?', c.id).status, 'delivered');
    const again = (await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).json.commands;
    assert.ok(again.some((x) => x.id === c.id));
    const bad = await s.req('POST', `/v1/phone/commands/${c.id}/ack`, { as: 'phone', device: ph.device, body: { status: 'done' } });
    assert.equal(bad.status, 400);
    const ok = await s.req('POST', `/v1/phone/commands/${c.id}/ack`, { as: 'phone', device: ph.device, body: { status: 'rejected', reason: 'bad:hour' } });
    assert.equal(ok.json.status, 'rejected');
    const late = await s.req('POST', `/v1/phone/commands/${c.id}/ack`, { as: 'phone', device: ph.device, body: { status: 'applied' } });
    assert.equal(late.json.status, 'rejected'); assert.equal(late.json.note, 'final-unchanged');
    assert.equal((await s.req('POST', '/v1/phone/commands/c_0000000000000000/ack', { as: 'phone', device: ph.device, body: { status: 'applied' } })).status, 404);
    assert.equal((await s.req('POST', '/v1/phone/commands/..%2f/ack', { as: 'phone', device: ph.device, body: { status: 'applied' } })).status, 404);
  });
  await t.test('needs_approval → Allow → applied; Deny → rejected denied', async () => {
    const x = C.queue(s.db, agent, { type: 'set_enabled', uuid: '11111111-1111-4111-8111-111111111111', enabled: false }, 'appr-1', null);
    const y = C.queue(s.db, agent, { type: 'delete', uuid: '11111111-1111-4111-8111-111111111111' }, 'appr-2', null);
    await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    for (const c of [x.cmd, y.cmd]) await s.req('POST', `/v1/phone/commands/${c.id}/ack`, { as: 'phone', device: ph.device, body: { status: 'needs_approval', reason: 'guard:user-alarm' } });
    assert.equal((await s.tool('request_status', { requestId: 'appr-1' })).data.status, 'needs approval on the phone');
    await s.req('POST', `/v1/phone/commands/${x.cmd.id}/ack`, { as: 'phone', device: ph.device, body: { status: 'applied' } });
    await s.req('POST', `/v1/phone/commands/${y.cmd.id}/ack`, { as: 'phone', device: ph.device, body: { status: 'rejected', reason: 'denied' } });
    assert.equal((await s.tool('request_status', { requestId: 'aide:appr-1' })).data.status, 'confirmed by phone');
    assert.equal((await s.tool('request_status', { requestId: 'appr-2' })).data.status, 'rejected (the user tapped Deny)');
  });
  await t.test('duplicate ack maps to the earlier status', async () => {
    const x = C.queue(s.db, agent, { type: 'cancel_skip', uuid: 'z' }, 'dupack', null);
    await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    const r = await s.req('POST', `/v1/phone/commands/${x.cmd.id}/ack`, { as: 'phone', device: ph.device, body: { status: 'duplicate', reason: 'dup:APPLIED' } });
    assert.equal(r.json.status, 'applied');
  });
  await t.test('expiry: undelivered after 12 h → expired; approval after 24 h → approval-expired; not delivered later', async () => {
    const now = Date.now();
    const x = C.queue(s.db, agent, { type: 'skip_next', uuid: 'q' }, 'exp-1', null, now - 13 * 3600e3);
    const y = C.queue(s.db, agent, { type: 'delete', uuid: 'q' }, 'exp-2', null, now - 30 * 3600e3);
    s.db.run("UPDATE commands SET status = 'needs_approval', updated_at = ?, expires_at = ? WHERE id = ?", now - 25 * 3600e3, now + 1e6, y.cmd.id);
    const cmds = (await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).json.commands;
    assert.ok(!cmds.some((c) => c.id === x.cmd.id));
    assert.equal(s.db.get('SELECT status FROM commands WHERE id = ?', x.cmd.id).status, 'expired');
    const yy = s.db.get('SELECT status, reason FROM commands WHERE id = ?', y.cmd.id);
    assert.deepEqual([yy.status, yy.reason], ['rejected', 'approval-expired']);
    assert.match((await s.tool('request_status', { requestId: 'exp-1' })).data.status, /^expired/);
  });
  await t.test('waitFor resolves on ack and times out pending', async () => {
    const x = C.queue(s.db, agent, { type: 'cancel_skip', uuid: 'w' }, 'wait-1', null);
    const p = C.waitFor(s.db, x.cmd.id, 2000);
    setTimeout(() => C.ack(s.db, { id: ph.device.slice(0, 16) }, x.cmd.id, { status: 'applied' }), 50);
    const t0 = Date.now(); const r = await p;
    assert.equal(r.status, 'applied'); assert.ok(Date.now() - t0 < 1500);
    const y = C.queue(s.db, agent, { type: 'cancel_skip', uuid: 'w' }, 'wait-2', null);
    const t1 = Date.now(); const r2 = await C.waitFor(s.db, y.cmd.id, 200);
    assert.equal(r2.status, 'queued'); assert.ok(Date.now() - t1 >= 190);
  });
});
