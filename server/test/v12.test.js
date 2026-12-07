'use strict';
// PROTOCOL v1.2 end to end: levels + the phone's guard rail through MCP against the simulated phone (helpers.phoneDecide,
// written independently of src/guard.js), canChange in results, label limit 40, tool schemas, explicit Content-Length.
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const H = require('./helpers');
const F = require('../src/format');

const USER_ALARM = '11111111-1111-4111-8111-111111111111';
const GYM = '22222222-2222-4222-8222-222222222222'; // aide-made

test('v1.2 levels + guard rail through MCP (simulated phone)', async (t) => {
  const s = await H.startApp({ waitMs: 1500 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  s.fcm.onPush = () => H.phoneSync(s, ph).catch(() => {});
  const count = () => s.db.get('SELECT COUNT(*) AS n FROM commands').n;
  let ccAlarm;

  await t.test('edit_own (claude-code): alarm_add → confirmed, createdBy claude-code', async () => {
    const r = await s.tool('alarm_add', { hour: 7, minute: 5, days: ['sat'], label: 'CC', requestId: 'cc-add' }, { as: 'cc' });
    assert.equal(r.data.status, 'confirmed by phone', JSON.stringify(r.data));
    assert.equal(r.data.alarm.createdBy, 'claude-code'); assert.equal(r.data.alarm.canChange, 'yes');
    ccAlarm = r.data.alarm.uuid;
  });
  await t.test('edit_own: risky edit of its own alarm → confirmed (own alarms are never guarded)', async () => {
    const r = await s.tool('alarm_edit', { uuid: ccAlarm, hour: 8, volume: 10, requestId: 'cc-edit' }, { as: 'cc' });
    assert.equal(r.data.status, 'confirmed by phone'); assert.equal(r.data.alarm.time, '8:05 AM');
  });
  await t.test('edit_own: The user\'s alarm / aide\'s alarm / days off → forbidden:level, nothing queued', async () => {
    const n = count();
    for (const [name, args] of [['alarm_edit', { uuid: USER_ALARM, label: 'x' }], ['alarm_set_enabled', { uuid: USER_ALARM, enabled: true }],
      ['alarm_delete', { uuid: GYM }], ['alarm_skip_next', { uuid: GYM, cancel: true }],
      ['days_off_add', { from: F.localDate(Date.now(), 'America/New_York', 40), to: F.localDate(Date.now(), 'America/New_York', 40) }],
      ['days_off_remove', { from: F.localDate(Date.now(), 'America/New_York', 40), to: F.localDate(Date.now(), 'America/New_York', 40) }]]) {
      const r = await s.tool(name, args, { as: 'cc' });
      assert.equal(r.isError, true, name); assert.equal(r.data.reason, 'forbidden:level', name);
    }
    assert.equal(count(), n);
  });
  await t.test('view: every write → forbidden:level, nothing queued; reads work with canChange "no"', async () => {
    const n = count();
    for (const [name, args] of [['alarm_add', { hour: 6, minute: 0 }], ['alarm_edit', { uuid: GYM, label: 'x' }],
      ['alarm_set_enabled', { uuid: GYM, enabled: true }], ['alarm_delete', { uuid: GYM }],
      ['days_off_remove', { from: F.localDate(Date.now(), 'America/New_York', 40), to: F.localDate(Date.now(), 'America/New_York', 40) }]]) {
      const r = await s.tool(name, args, { as: 'viewer' });
      assert.equal(r.isError, true, name); assert.equal(r.data.reason, 'forbidden:level', name);
    }
    assert.equal(count(), n);
    const l = await s.tool('alarms_list', {}, { as: 'viewer' });
    assert.ok(l.data.alarms.every((a) => a.canChange === 'no')); assert.equal(l.data.yourLevel, 'view');
  });
  await t.test('canChange per calling agent in alarms_list / alarm_get', async () => {
    const byUuid = async (as) => Object.fromEntries((await s.tool('alarms_list', {}, { as })).data.alarms.map((a) => [a.uuid, a.canChange]));
    assert.deepEqual(await byUuid('aide'), { [USER_ALARM]: 'needs approval', [GYM]: 'yes', [ccAlarm]: 'needs approval' });
    assert.deepEqual(await byUuid('cc'), { [USER_ALARM]: 'no', [GYM]: 'no', [ccAlarm]: 'yes' });
    const g = await s.tool('alarm_get', { uuid: ccAlarm });
    assert.equal(g.data.canChange, 'needs approval'); assert.match(g.data.canChangeNote, /another agent \(claude-code\)/i);
    assert.match(g.data.changeRules, /need the user's tap/);
    assert.match((await s.tool('alarms_list', {})).data.changeRules, /edit_own: only alarms you made/);
  });
  await t.test('full (aide) on the user\'s alarm: label edit → confirmed; time edit → needs approval', async () => {
    assert.equal((await s.tool('alarm_edit', { uuid: USER_ALARM, label: 'Office', requestId: 'l-label' })).data.status, 'confirmed by phone');
    const r = await s.tool('alarm_edit', { uuid: USER_ALARM, hour: 7, requestId: 'l-hour' });
    assert.equal(r.data.status, 'needs approval on the phone'); assert.equal(r.data.reason, 'guard:user-alarm');
    for (const [rid, args] of [['l-vol', { volume: 20 }], ['l-vib', { vibrate: false }], ['l-days', { days: ['mon'] }], ['l-sdo', { skipDaysOff: false }]]) {
      assert.equal((await s.tool('alarm_edit', { uuid: USER_ALARM, ...args, requestId: rid })).data.status, 'needs approval on the phone', rid);
    }
    assert.equal((await s.tool('alarm_edit', { uuid: USER_ALARM, volume: 95, snoozeMin: 5, sunriseMin: 10, requestId: 'l-safe' })).data.status, 'confirmed by phone');
  });
  await t.test('full (aide) on another agent\'s alarm: off / delete → needs approval (guard:not-own); label → confirmed', async () => {
    const off = await s.tool('alarm_set_enabled', { uuid: ccAlarm, enabled: false, requestId: 'cc-off' });
    assert.equal(off.data.status, 'needs approval on the phone'); assert.equal(off.data.reason, 'guard:not-own');
    assert.equal((await s.tool('alarm_delete', { uuid: ccAlarm, requestId: 'cc-del' })).data.status, 'needs approval on the phone');
    assert.equal((await s.tool('alarm_edit', { uuid: ccAlarm, label: 'Renamed', requestId: 'cc-lbl' })).data.status, 'confirmed by phone');
    assert.equal((await s.tool('alarm_skip_next', { uuid: ccAlarm, cancel: true, requestId: 'cc-cs' })).data.status, 'confirmed by phone');
  });
  await t.test('phone silent: the server pre-check says why the phone will ask (precheck + precheckReason)', async () => {
    s.fcm.onPush = null;
    const r = await s.tool('alarm_pause_until', { uuid: ccAlarm, until: F.localDate(Date.now(), 'America/New_York', 5), requestId: 'cc-pause' });
    assert.equal(r.data.status, 'waiting for phone'); assert.equal(r.data.precheckReason, 'guard:not-own'); assert.match(r.data.precheck, /the user/);
    const d = await s.tool('days_off_add', { from: F.localDate(Date.now(), 'America/New_York', 50), to: F.localDate(Date.now(), 'America/New_York', 51), requestId: 'do-pre' });
    assert.equal(d.data.status, 'waiting for phone'); assert.equal(d.data.precheckReason, 'guard:days-off');
    const ok = await s.tool('alarm_edit', { uuid: USER_ALARM, label: 'Work', requestId: 'l-label2' });
    assert.equal(ok.data.status, 'waiting for phone'); assert.equal(ok.data.precheck, undefined, 'allowed by the pre-check: no note');
    await H.phoneSync(s, ph);
    assert.equal((await s.tool('request_status', { requestId: 'cc-pause' })).data.status, 'needs approval on the phone');
    assert.equal((await s.tool('request_status', { requestId: 'l-label2' })).data.status, 'confirmed by phone');
    s.fcm.onPush = () => H.phoneSync(s, ph).catch(() => {});
  });
  await t.test('the phone\'s answer wins over the pre-check (stale mirror)', async () => {
    // The mirror says the user's alarm; the phone (source of truth) has it as aide's own, never edited by the user → applied
    // directly. (Since R5c, updatedBy "user" stays sticky through aide's label edit above, so the phone copy
    // gets updatedBy "agent:aide" too — else it is aide's own alarm the user edited, which is guarded.)
    const real = ph.alarms.find((x) => x.uuid === USER_ALARM);
    assert.equal(real.updatedBy, 'user', 'R5c: an outside label edit never launders updatedBy "user"');
    const mirrorCopy = { ...real }; real.createdBy = 'agent:aide'; real.updatedBy = 'agent:aide'; real.updatedAt = Date.now();
    const r = await s.tool('alarm_delete', { uuid: USER_ALARM, requestId: 'stale-del' });
    assert.equal(r.data.status, 'confirmed by phone'); // pre-check said needs approval; the phone applied
    ph.alarms.push(mirrorCopy); await H.upload(s, ph);
  });
});

test('label limit 40 (phone Rules.LABEL_MAX) + tool schemas', async (t) => {
  const s = await H.startApp({ waitMs: 800 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  s.fcm.onPush = () => H.phoneSync(s, ph).catch(() => {});
  await t.test('40 chars accepted on add and edit; 41 refused, nothing queued', async () => {
    const r = await s.tool('alarm_add', { hour: 4, minute: 40, enabled: false, label: 'L'.repeat(40), requestId: 'l40' });
    assert.equal(r.isError, false); assert.equal(r.data.status, 'confirmed by phone'); assert.equal(r.data.alarm.label.length, 40);
    assert.equal((await s.tool('alarm_edit', { uuid: GYM, label: 'G'.repeat(40), requestId: 'g40' })).data.status, 'confirmed by phone');
    const n = s.db.get('SELECT COUNT(*) AS n FROM commands').n;
    for (const [name, args] of [['alarm_add', { hour: 4, minute: 41, label: 'L'.repeat(41) }], ['alarm_edit', { uuid: GYM, label: 'G'.repeat(41) }]]) {
      const x = await s.tool(name, args);
      assert.equal(x.isError, true); assert.match(x.data.message, /at most 40 characters/);
    }
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM commands').n, n);
    assert.equal((await s.tool('alarm_add', { hour: 4, minute: 42, enabled: false, label: '😀'.repeat(20) })).isError, false, '20 emoji = 40 UTF-16 units');
    assert.equal((await s.tool('alarm_add', { hour: 4, minute: 43, enabled: false, label: '😀'.repeat(21) })).isError, true, '21 emoji = 42 units');
  });
  await t.test('tools/list: label maxLength 40 in alarm_add + alarm_edit; guard wording; series style strings', async () => {
    const r = await s.rpc('tools/list', {});
    const tools = Object.fromEntries(r.json.result.tools.map((x) => [x.name, x]));
    for (const n of ['alarm_add', 'alarm_edit']) {
      assert.equal(tools[n].inputSchema.properties.label.maxLength, 40, n);
      assert.match(tools[n].inputSchema.properties.label.description, /≤ 40 characters/);
      assert.deepEqual(tools[n].inputSchema.properties.series.properties.style.enum, ['repeat', 'hourly']);
    }
    assert.match(tools.alarm_edit.description, /edits that could make it ring less need the user's tap/);
    assert.match(tools.alarm_delete.description, /alarm you did not make \(the user's or another agent's\)/);
    assert.match(tools.days_off_add.description, /Level full only/);
    assert.ok(!JSON.stringify(r.json).includes('60 characters'));
  });
});

test('every response carries an explicit Content-Length (never chunked)', async (t) => {
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  const port = new URL(s.base).port;
  const raw = (method, p, { as = 'aide', body, device, headers = {} } = {}) => new Promise((resolve, reject) => {
    const h = { connection: 'keep-alive', ...headers };
    if (as) h['cf-access-jwt-assertion'] = H.jwt({ common_name: H.CID[as] });
    if (device) h['x-wakelu-device'] = device;
    const b = body === undefined ? undefined : JSON.stringify(body);
    if (b !== undefined) { h['content-type'] = 'application/json'; h['content-length'] = Buffer.byteLength(b); }
    const rq = http.request({ host: '127.0.0.1', port, method, path: p, headers: h, agent: false }, (res) => {
      const chunks = []; res.on('data', (c) => chunks.push(c));
      res.on('end', () => resolve({ status: res.statusCode, headers: res.headers, body: Buffer.concat(chunks) }));
    });
    rq.on('error', reject); rq.end(b);
  });
  const big = Array.from({ length: 6 }, (_, i) => ({ jsonrpc: '2.0', id: i + 1, method: 'tools/list', params: {} }));
  const cases = [
    ['GET /healthz', 'GET', '/healthz', {}, 200],
    ['GET /healthz no token (401)', 'GET', '/healthz', { as: null }, 401],
    ['POST /mcp tools/list (16 KB+)', 'POST', '/mcp', { body: { jsonrpc: '2.0', id: 1, method: 'tools/list', params: {} } }, 200],
    ['POST /mcp batch (~100 KB)', 'POST', '/mcp', { body: big, headers: { 'mcp-protocol-version': '2025-03-26' } }, 200],
    ['POST /mcp notification (202, empty)', 'POST', '/mcp', { body: { jsonrpc: '2.0', method: 'notifications/initialized' } }, 202],
    ['GET /mcp (405)', 'GET', '/mcp', {}, 405],
    ['unknown route (404)', 'GET', '/nope', {}, 404],
    ['phone GET /v1/phone/commands', 'GET', '/v1/phone/commands', { as: 'phone', device: ph.device }, 200],
    ['phone without device key (401)', 'GET', '/v1/phone/agents', { as: 'phone' }, 401],
  ];
  for (const [label, m, p, o, want] of cases) {
    await t.test(label, async () => {
      const r = await raw(m, p, o);
      assert.equal(r.status, want);
      assert.equal(r.headers['transfer-encoding'], undefined, 'not chunked');
      assert.ok(r.headers['content-length'] !== undefined, 'has content-length');
      assert.equal(Number(r.headers['content-length']), r.body.length);
    });
  }
});
