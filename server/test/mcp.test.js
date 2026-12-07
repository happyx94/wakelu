'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const H = require('./helpers');
const F = require('../src/format');

const USER_ALARM = '11111111-1111-4111-8111-111111111111';
const GYM = '22222222-2222-4222-8222-222222222222';
const EXPECTED = ['alarms_list', 'alarm_get', 'alarm_add', 'alarm_edit', 'alarm_set_enabled', 'alarm_skip_next', 'alarm_pause_until',
  'alarm_delete', 'days_off_list', 'days_off_add', 'days_off_remove', 'changes_recent', 'request_status', 'device_status'];

test('MCP handshake + tools/list', async (t) => {
  const s = await H.startApp();
  t.after(() => s.close());
  let session;
  await t.test('initialize 2025-06-18 → session id + capabilities', async () => {
    const r = await s.rpc('initialize', { protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 'c', version: '1' } });
    assert.equal(r.status, 200);
    assert.equal(r.json.result.protocolVersion, '2025-06-18');
    assert.deepEqual(r.json.result.capabilities, { tools: { listChanged: false } });
    session = r.headers.get('mcp-session-id');
    assert.match(session, /^[\x21-\x7e]+$/);
  });
  await t.test('initialize 2025-03-26 negotiated; unknown version → latest', async () => {
    assert.equal((await s.rpc('initialize', { protocolVersion: '2025-03-26' })).json.result.protocolVersion, '2025-03-26');
    assert.equal((await s.rpc('initialize', { protocolVersion: '2099-01-01' })).json.result.protocolVersion, '2025-06-18');
  });
  await t.test('notifications/initialized → 202 empty', async () => {
    const r = await s.req('POST', '/mcp', { headers: { 'mcp-session-id': session }, body: { jsonrpc: '2.0', method: 'notifications/initialized' } });
    assert.equal(r.status, 202); assert.equal(r.text, '');
  });
  await t.test('session accepted; forged / other agent\'s session → 404', async () => {
    assert.equal((await s.rpc('ping', {}, { session })).json.result && 1, 1);
    assert.equal((await s.rpc('ping', {}, { session: session.slice(0, -2) + 'xx' })).status, 404);
    assert.equal((await s.rpc('ping', {}, { session, as: 'other' })).status, 404);
  });
  await t.test('bad MCP-Protocol-Version → 400; non-JSON → 415; >64 KB → 413; bad JSON → 400', async () => {
    assert.equal((await s.rpc('ping', {}, { headers: { 'mcp-protocol-version': '1999-01-01' } })).status, 400);
    assert.equal((await s.req('POST', '/mcp', { raw: 'x', headers: { 'content-type': 'text/plain' } })).status, 415);
    assert.equal((await s.req('POST', '/mcp', { body: { jsonrpc: '2.0', id: 1, method: 'ping', params: { pad: 'x'.repeat(70000) } } })).status, 413);
    assert.equal((await s.req('POST', '/mcp', { raw: '{"jsonrpc":', headers: { 'content-type': 'application/json' } })).status, 400);
  });
  await t.test('unknown method → -32601; invalid request → -32600; unknown tool → -32602', async () => {
    assert.equal((await s.rpc('resources/list', {})).json.error.code, -32601);
    assert.equal((await s.req('POST', '/mcp', { body: { id: 1, method: 'ping' } })).json.error.code, -32600);
    assert.equal((await s.tool('rm_rf', {})).json.error.code, -32602);
  });
  await t.test('tools/list: the 14 tools, strict schemas, phone zone in descriptions', async () => {
    const r = await s.rpc('tools/list', {}, { session });
    const tools = r.json.result.tools;
    assert.deepEqual(tools.map((x) => x.name).sort(), [...EXPECTED].sort());
    for (const x of tools) {
      assert.equal(x.inputSchema.type, 'object', x.name);
      assert.equal(x.inputSchema.additionalProperties, false, x.name);
      assert.ok(x.description.length > 40, x.name);
      for (const k of x.inputSchema.required) assert.ok(k in x.inputSchema.properties, `${x.name}.${k}`);
      if (/^alarm_(add|edit|set|skip|pause|delete)|days_off_(add|remove)/.test(x.name)) assert.ok('requestId' in x.inputSchema.properties, x.name);
    }
    assert.match(tools.find((x) => x.name === 'alarm_add').description, /wall-clock/);
    await H.linkPhone(s, { zone: 'Asia/Taipei' });
    const r2 = await s.rpc('tools/list', {});
    assert.match(r2.json.result.tools.find((x) => x.name === 'alarms_list').description, /Asia\/Taipei right now/);
  });
  await t.test('batch allowed only on 2025-03-26', async () => {
    const b = [{ jsonrpc: '2.0', id: 1, method: 'ping' }, { jsonrpc: '2.0', method: 'notifications/initialized' }];
    const r = await s.req('POST', '/mcp', { body: b, headers: { 'mcp-protocol-version': '2025-03-26' } });
    assert.equal(r.status, 200); assert.equal(r.json.length, 1);
    assert.equal((await s.req('POST', '/mcp', { body: b, headers: { 'mcp-protocol-version': '2025-06-18' } })).status, 400);
  });
});

test('MCP tools against a simulated phone', async (t) => {
  const s = await H.startApp({ waitMs: 1500 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  s.fcm.onPush = () => H.phoneSync(s, ph).catch(() => {});

  await t.test('alarms_list: both alarms, times in the phone zone, createdBy, canChange', async () => {
    const r = await s.tool('alarms_list', {});
    assert.equal(r.isError, false);
    assert.equal(r.data.count, 2);
    const w = r.data.alarms.find((a) => a.uuid === USER_ALARM);
    assert.equal(w.time, '6:30 AM'); assert.deepEqual(w.days, ['mon', 'tue', 'wed', 'thu', 'fri']); assert.equal(w.repeat, 'weekdays');
    assert.equal(w.createdBy, 'The user'); assert.equal(w.canChange, 'needs approval');
    assert.equal(w.nextRing.phone, 'Tue Nov 10, 6:30 AM (America/New_York)');
    assert.equal(w.nextRing.la, undefined, 'no second fixed-zone field');
    assert.equal(r.data.alarms.find((a) => a.uuid === GYM).createdBy, 'aide');
    assert.equal(r.data.device.linked, true); assert.equal(r.data.device.push, 'on');
    assert.equal(r.json.result.structuredContent, undefined, 'no structuredContent on 2025-03-26 (default without a header)');
    const r2 = await s.tool('alarms_list', {}, { headers: { 'mcp-protocol-version': '2025-06-18' } });
    assert.equal(r2.json.result.structuredContent.count, 2);
  });
  await t.test('alarm_get', async () => {
    const r = await s.tool('alarm_get', { uuid: GYM });
    assert.equal(r.data.label, 'Gym'); assert.equal(r.data.canChange, 'yes');
    assert.equal((await s.tool('alarm_get', { uuid: 'ffffffff-0000-4000-8000-000000000000' })).data.reason, 'unknown-alarm');
  });
  let added;
  await t.test('alarm_add → push → phone acks → "confirmed by phone" with next ring', async () => {
    const n = s.pushes.length; const t0 = Date.now();
    const r = await s.tool('alarm_add', { hour: 5, minute: 15, days: ['mon', 'wed'], label: 'Run', requestId: 'add-1' });
    assert.equal(r.data.status, 'confirmed by phone', JSON.stringify(r.data));
    assert.ok(Date.now() - t0 < 1500);
    assert.equal(s.pushes.length, n + 1);
    assert.equal(r.data.alarm.time, '5:15 AM'); assert.equal(r.data.alarm.createdBy, 'aide'); assert.ok(r.data.alarm.nextRing);
    assert.equal(r.data.push, 'sent');
    added = r.data.alarm.uuid;
  });
  await t.test('alarm_edit own alarm → confirmed', async () => {
    const r = await s.tool('alarm_edit', { uuid: added, minute: 20, label: 'Run!', requestId: 'edit-1' });
    assert.equal(r.data.status, 'confirmed by phone'); assert.equal(r.data.alarm.time, '5:20 AM');
  });
  await t.test('alarm_set_enabled off on the user\'s alarm → "needs approval on the phone"', async () => {
    const r = await s.tool('alarm_set_enabled', { uuid: USER_ALARM, enabled: false, requestId: 'off-userAlarm' });
    assert.equal(r.data.status, 'needs approval on the phone');
  });
  await t.test('alarm_skip_next own + cancel', async () => {
    assert.equal((await s.tool('alarm_skip_next', { uuid: GYM, requestId: 'skip-1' })).data.status, 'confirmed by phone');
    assert.equal((await s.tool('alarm_skip_next', { uuid: GYM, cancel: true, requestId: 'skip-2' })).data.status, 'confirmed by phone');
  });
  await t.test('alarm_pause_until own + resume', async () => {
    const until = F.localDate(Date.now(), 'America/New_York', 10);
    assert.equal((await s.tool('alarm_pause_until', { uuid: GYM, until, requestId: 'p-1' })).data.status, 'confirmed by phone');
    assert.equal((await s.tool('alarm_pause_until', { uuid: GYM, until: null, requestId: 'p-2' })).data.status, 'confirmed by phone');
  });
  await t.test('days_off_add while the user\'s skip-days-off alarm is on → "needs approval on the phone" (guard:days-off)', async () => {
    const from = F.localDate(Date.now(), 'America/New_York', 30); const to = F.localDate(Date.now(), 'America/New_York', 31);
    const r = await s.tool('days_off_add', { from, to, requestId: 'do-0' });
    assert.equal(r.data.status, 'needs approval on the phone'); assert.equal(r.data.reason, 'guard:days-off');
  });
  await t.test('days_off_add always asks the user (v1.3), even with no skip-days-off alarm; Allow → applied; days_off_list + days_off_remove', async () => {
    const work = ph.alarms.find((x) => x.uuid === USER_ALARM); work.skipDaysOff = false; await H.upload(s, ph);
    const from = F.localDate(Date.now(), 'America/New_York', 20); const to = F.localDate(Date.now(), 'America/New_York', 22);
    const r = await s.tool('days_off_add', { from, to, requestId: 'do-1' });
    assert.equal(r.data.status, 'needs approval on the phone'); assert.equal(r.data.reason, 'guard:days-off');
    s.fcm.onPush = () => H.phoneSync(s, ph, { mode: 'approve' }).catch(() => {});
    const r2 = await s.tool('days_off_add', { from, to, requestId: 'do-1b' });
    assert.equal(r2.data.status, 'confirmed by phone');
    s.fcm.onPush = () => H.phoneSync(s, ph).catch(() => {});
    assert.deepEqual((await s.tool('days_off_list', {})).data.ranges, [{ from, to, note: '' }]);
    work.skipDaysOff = true; await H.upload(s, ph);
    assert.equal((await s.tool('days_off_remove', { from, to, requestId: 'do-2' })).data.status, 'confirmed by phone', 'remove is never guarded');
  });
  await t.test('alarm_delete own → confirmed, alarm null', async () => {
    const r = await s.tool('alarm_delete', { uuid: added, requestId: 'del-1' });
    assert.equal(r.data.status, 'confirmed by phone'); assert.equal(r.data.alarm, null);
  });
  await t.test('changes_recent + request_status + device_status', async () => {
    const c = await s.tool('changes_recent', { limit: 5, agentOnly: true });
    assert.equal(c.data.changes.length, 5); assert.equal(c.data.changes[0].by, 'aide');
    assert.ok(c.data.yourRecentRequests.length >= 5);
    assert.equal((await s.tool('request_status', { requestId: 'add-1' })).data.status, 'confirmed by phone');
    assert.equal((await s.tool('request_status', { requestId: 'add-1' }, { as: 'other' })).data.reason, 'unknown-request', 'other agents cannot read it');
    const d = await s.tool('device_status', {});
    assert.equal(d.data.linked, true); assert.equal(d.data.zone, 'America/New_York'); assert.equal(d.data.appVersion, '0.3.0');
  });
  await t.test('edit_own agent: cannot touch the user\'s alarm (refused, nothing queued)', async () => {
    const n = s.db.get('SELECT COUNT(*) AS n FROM commands').n;
    const r = await s.tool('alarm_delete', { uuid: USER_ALARM }, { as: 'cc' });
    assert.equal(r.isError, true); assert.equal(r.data.reason, 'forbidden:level');
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM commands').n, n);
  });
  await t.test('phone silent → "waiting for phone" after the wait, then confirmed via request_status', async () => {
    s.fcm.onPush = null;
    const t0 = Date.now();
    const r = await s.tool('alarm_add', { hour: 3, minute: 17, date: F.localDate(Date.now(), 'America/New_York', 300), enabled: false, requestId: 'slow-1' });
    assert.equal(r.data.status, 'waiting for phone'); assert.ok(Date.now() - t0 >= 1400);
    await H.phoneSync(s, ph);
    assert.equal((await s.tool('request_status', { requestId: 'slow-1' })).data.status, 'confirmed by phone');
    s.fcm.onPush = () => H.phoneSync(s, ph).catch(() => {});
  });

  const bad = [
    ['hour 24', 'alarm_add', { hour: 24, minute: 0 }],
    ['minute -1', 'alarm_add', { hour: 6, minute: -1 }],
    ['hour as string', 'alarm_add', { hour: '6', minute: 0 }],
    ['hour fractional', 'alarm_add', { hour: 6.5, minute: 0 }],
    ['label 41 chars (phone LABEL_MAX 40)', 'alarm_add', { hour: 6, minute: 0, label: 'x'.repeat(41) }],
    ['edit label 41 chars', 'alarm_edit', { uuid: GYM, label: 'y'.repeat(41) }],
    ['label lone surrogate', 'alarm_add', { hour: 6, minute: 0, label: 'a\ud800b' }],
    ['label control char', 'alarm_add', { hour: 6, minute: 0, label: 'a\nb' }],
    ['label bidi override', 'alarm_add', { hour: 6, minute: 0, label: 'abc\u202edef' }],
    ['unknown field', 'alarm_add', { hour: 6, minute: 0, ringtonePath: '/sdcard/x' }],
    ['bad day name', 'alarm_add', { hour: 6, minute: 0, days: ['monday'] }],
    ['duplicate day', 'alarm_add', { hour: 6, minute: 0, days: ['mon', 'mon'] }],
    ['date + days', 'alarm_add', { hour: 6, minute: 0, days: ['mon'], date: F.localDate(Date.now(), 'America/New_York', 3) }],
    ['date too far', 'alarm_add', { hour: 6, minute: 0, date: F.localDate(Date.now(), 'America/New_York', 401) }],
    ['date in the past', 'alarm_add', { hour: 6, minute: 0, date: '2020-01-01' }],
    ['date not real', 'alarm_add', { hour: 6, minute: 0, date: '2026-02-30' }],
    ['series too long', 'alarm_add', { hour: 6, minute: 0, series: { intervalMin: 120, count: 12 } }],
    ['hourly series off-step', 'alarm_add', { hour: 6, minute: 0, series: { intervalMin: 75, count: 3, style: 'hourly' } }],
    ['volume 101', 'alarm_add', { hour: 6, minute: 0, volume: 101 }],
    ['wakeCheckMin 4', 'alarm_add', { hour: 6, minute: 0, wakeCheckMin: 4 }],
    ['sound path', 'alarm_add', { hour: 6, minute: 0, sound: 'file:///etc/passwd' }],
    ['requestId too long', 'alarm_add', { hour: 6, minute: 0, requestId: 'r'.repeat(41) }],
    ['edit with nothing', 'alarm_edit', { uuid: GYM }],
    ['pause in the past', 'alarm_pause_until', { uuid: GYM, until: F.localDate(Date.now(), 'America/New_York', 0) }],
    ['days off reversed', 'days_off_add', { from: F.localDate(Date.now(), 'America/New_York', 5), to: F.localDate(Date.now(), 'America/New_York', 2) }],
    ['set_enabled missing enabled', 'alarm_set_enabled', { uuid: GYM }],
    ['changes limit 51', 'changes_recent', { limit: 51 }],
  ];
  for (const [label, name, args] of bad) {
    await t.test(`validation: ${label} → isError, nothing queued`, async () => {
      const n = s.db.get('SELECT COUNT(*) AS n FROM commands').n;
      const r = await s.tool(name, args);
      assert.equal(r.isError, true, JSON.stringify(r.data));
      assert.equal(s.db.get('SELECT COUNT(*) AS n FROM commands').n, n);
    });
  }

  const probes = ["'; DROP TABLE commands;--", '$(id)', '`reboot`', '../../etc/passwd', '%00', 'a"; ATTACH DATABASE \'/tmp/x\' AS x;--'];
  for (const p of probes) {
    await t.test(`injection probe ${JSON.stringify(p)}`, async () => {
      for (const [name, args] of [['alarm_get', { uuid: p }], ['alarm_delete', { uuid: p }], ['request_status', { requestId: p }],
        ['alarm_add', { hour: 6, minute: 0, requestId: p }]]) {
        const r = await s.tool(name, args);
        assert.equal(r.isError, true, name);
      }
      // As a label the text is just data: stored and returned verbatim, tables intact.
      const r = await s.tool('alarm_add', { hour: 4, minute: 4, label: p.slice(0, 60).replace(/\0/g, ''), enabled: false });
      assert.equal(r.isError, false);
      assert.ok(s.db.get('SELECT COUNT(*) AS n FROM commands').n > 0);
      assert.ok(s.db.get("SELECT COUNT(*) AS n FROM sqlite_master WHERE name = 'commands'").n === 1);
    });
  }
});

test('rate limits → JSON-RPC rate-limited (HTTP 200), daily write cap', async (t) => {
  const s = await H.startApp({ waitMs: 50, rpm: 6, writesPerDay: 1 }); // burst 2
  t.after(() => s.close());
  await H.linkPhone(s);
  const a = await s.tool('alarm_add', { hour: 3, minute: 17, enabled: false });
  assert.equal(a.data.status, 'waiting for phone');
  const b = await s.tool('alarm_add', { hour: 3, minute: 18, enabled: false });
  assert.equal(b.status, 200); assert.equal(b.json.error.message, 'rate-limited'); assert.equal(b.json.error.data.reason, 'daily write limit reached');
  const c = await s.rpc('ping', {});
  assert.equal(c.status, 200); assert.equal(c.json.error.message, 'rate-limited'); // bucket of 2 used up
  assert.ok(Number(c.headers.get('retry-after')) >= 1);
});

test('time formatting', () => {
  const ms = Date.parse('2026-11-09T14:30:00Z');
  assert.deepEqual(F.instant(ms, 'America/New_York'), { epochMs: ms, phone: 'Mon Nov 9, 9:30 AM (America/New_York)' });
  assert.equal(F.instant(ms, 'Asia/Taipei').phone, 'Mon Nov 9, 10:30 PM (Asia/Taipei)');
  assert.equal(F.instant(Date.parse('2026-07-01T19:05:00Z'), 'America/New_York').phone, 'Wed Jul 1, 3:05 PM (America/New_York)');
  assert.equal(F.DEFAULT_TZ, process.env.WAKELU_DEFAULT_TZ || 'UTC', 'the server default zone is UTC unless configured');
  assert.equal(F.instant(ms, '').phone, `${F.instant(ms, F.DEFAULT_TZ).phone}`);
  assert.equal(F.clock(0, 5), '12:05 AM'); assert.equal(F.clock(12, 0), '12:00 PM'); assert.equal(F.clock(23, 59), '11:59 PM');
  assert.deepEqual(F.daysToNames(65), ['mon', 'sun']); assert.equal(F.repeatText(F.daysToNames(127)), 'every day');
});
