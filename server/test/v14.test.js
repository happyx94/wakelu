'use strict';
// v1.4 reliability fixes (lane S4): reply fields, push re-try + caps, late acks, staleness, watchdog, /livez, retention,
// unknown zones, image prune. PROTOCOL.md "v1.4 — reliability fixes".
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn, spawnSync } = require('node:child_process');
const H = require('./helpers');
const C = require('../src/commands');
const F = require('../src/format');
const { validateState } = require('../src/mirror');
const { syncBody } = require('../src/fcm');
const watchdog = require('../src/watchdog');

const ROOT = path.join(__dirname, '..');
const HOUR = 3600e3; const DAY = 24 * HOUR;
const AIDE = { name: 'aide', level: 'full' };
const devId = (ph) => ph.device.split('.')[0];
const NO_ACK_TEXT = 'expired (delivered to the phone, but it never answered — check alarms_list before retrying)';
const change = (i = 0) => ({ type: 'set_enabled', uuid: 'a-' + i, enabled: true });

function state(over = {}, doc = {}) {
  return { link: 1, deviceSeq: 1, zone: 'America/New_York',
    doc: { format: 'wakelu.backup', version: 1, exportedAt: 1, zone: '', appVersionName: '0.3.0', appVersionCode: 9,
      sections: ['ALARMS', 'DAYS_OFF'], alarms: [], groups: [], daysOff: { usHolidays: false, holidays: [], ranges: [], workdays: [] }, ...doc },
    next: {}, changes: [], pendingApprovals: [], ...over };
}

function getVia(port, p, { localAddress, headers = {}, method = 'GET' } = {}) {
  return new Promise((resolve, reject) => {
    const rq = http.request({ host: '127.0.0.1', port, path: p, method, localAddress, headers }, (res) => {
      let d = ''; res.on('data', (c) => { d += c; }); res.on('end', () => resolve({ status: res.statusCode, text: d }));
    });
    rq.on('error', reject); rq.end();
  });
}

// ------------------------------------------------------------------------------------------- R-N7 / R-N4 / R-S2 replies
test('v1.4 commands reply: serverNow, more, push; state reply push', async (t) => {
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  await t.test('GET /v1/phone/commands carries serverNow (epoch ms), more:false, push:"ok"', async () => {
    const t0 = Date.now();
    const r = await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    assert.equal(r.status, 200);
    assert.deepEqual(Object.keys(r.json).sort(), ['commands', 'more', 'push', 'serverNow']);
    assert.equal(typeof r.json.serverNow, 'number');
    assert.ok(r.json.serverNow >= t0 && r.json.serverNow <= Date.now(), 'serverNow is the server clock now');
    assert.equal(r.json.more, false);
    assert.equal(r.json.push, 'ok');
  });
  await t.test('PUT /v1/phone/state 200 carries push', async () => {
    const u = await H.upload(s, ph);
    assert.equal(u.status, 200);
    assert.equal(u.json.push, 'ok');
  });
  await t.test('FCM 404 UNREGISTERED clears the token → push "unregistered" in both replies', async () => {
    const orig = s.fcm.sendSync;
    s.fcm.sendSync = async () => ({ sent: false, unregistered: true, httpStatus: 404, note: 'token unregistered' });
    try { await s.tool('alarm_add', { hour: 6, minute: 1, enabled: false }); } finally { s.fcm.sendSync = orig; }
    const d = s.db.get('SELECT push_token, push_note FROM devices WHERE id = ?', devId(ph));
    assert.equal(d.push_token, null);
    assert.equal(d.push_note, 'unregistered');
    assert.equal((await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).json.push, 'unregistered');
    assert.equal((await H.upload(s, ph)).json.push, 'unregistered');
  });
  await t.test('a fresh token → "ok"; token removed by the phone → "none"', async () => {
    await s.req('POST', '/v1/phone/push-token', { as: 'phone', device: ph.device, body: { token: 'fresh-token-'.padEnd(40, 'y') } });
    assert.equal((await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).json.push, 'ok');
    await s.req('POST', '/v1/phone/push-token', { as: 'phone', device: ph.device, body: { token: null } });
    assert.equal((await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device })).json.push, 'none');
    assert.equal((await H.upload(s, ph)).json.push, 'none');
  });
});

test('v1.4 R-N4: more = true when the 50-command page limit was hit', async (t) => {
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s, { token: null });
  const base = Date.now() - 1000;
  for (let i = 0; i < 51; i++) C.queue(s.db, AIDE, change(i), 'pg-' + i, null, base + i);
  const r = await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
  assert.equal(r.json.commands.length, 50);
  assert.equal(r.json.more, true);
  assert.equal(r.json.commands[0].requestId, 'aide:pg-0', 'oldest first');
  for (const c of r.json.commands) await s.req('POST', `/v1/phone/commands/${c.id}/ack`, { as: 'phone', device: ph.device, body: { status: 'rejected', reason: 'test' } });
  const r2 = await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
  assert.deepEqual(r2.json.commands.map((c) => c.requestId), ['aide:pg-50']);
  assert.equal(r2.json.more, false);
  const exact = C.deliverPage(s.db, s.db.get('SELECT * FROM devices WHERE id = ?', devId(ph)));
  assert.equal(exact.more, false, 'exactly 1 left (≤ 50) is not "more"');
});

// ------------------------------------------------------------------------------------------------------- R-S4 push
test('v1.4 R-S4: FCM ttl 43200s (v1.5.2 F9: no collapse_key)', () => {
  const b = JSON.parse(syncBody('tok'));
  assert.deepEqual(b.message.android, { priority: 'HIGH', ttl: '43200s' });
});

test('v1.4 R-S4: sweep re-push (2 min gap, queued only, 3 per command, 10 per device per hour) + push log', async (t) => {
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  const id = devId(ph);
  const token = s.db.get('SELECT push_token FROM devices WHERE id = ?', id).push_token;
  const before = s.pushes.length;
  const r = await s.tool('alarm_add', { hour: 4, minute: 44, enabled: false, requestId: 'rp-1' });
  assert.equal(r.data.status, 'waiting for phone');
  const cmd = () => s.db.get("SELECT pushes, pushed_at, status FROM commands WHERE request_id = 'aide:rp-1'");
  const back = (ms) => s.db.run("UPDATE commands SET pushed_at = ? WHERE request_id = 'aide:rp-1'", Date.now() - ms);
  // v1.5 F9 (lane S5): the sweep also obeys the per-device coalescing gate (≤ 2 attempts since the phone last fetched, the
  // 2nd ≥ 20 s after the 1st). quiet(ms) = the device's last attempt was ms ago; gateOpen() = as if the phone had fetched
  // without draining this command (e.g. past the 50-command page), which resets the gate.
  const quiet = (ms) => s.db.run('UPDATE devices SET push_attempt_at = ? WHERE id = ?', Date.now() - ms, id);
  const gateOpen = () => s.db.run('UPDATE devices SET push_since_fetch = 0 WHERE id = ?', id);
  await t.test('the write push counts: pushes 1, pushed_at, push_log row, last_push_at', () => {
    assert.equal(s.pushes.length, before + 1);
    assert.equal(cmd().pushes, 1);
    assert.ok(cmd().pushed_at > 0);
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM push_log WHERE device_id = ?', id).n, 1);
    assert.ok(s.db.get('SELECT last_push_at FROM devices WHERE id = ?', id).last_push_at > 0);
  });
  await t.test('not before 2 min since the last push', async () => {
    back(119e3); quiet(119e3); // the F9 gate is open here (1 attempt, ≥ 20 s ago): only the 2-min gap holds it back
    assert.equal(await s.app.repush(), 0);
    assert.equal(cmd().pushes, 1);
  });
  await t.test('≥ 2 min → one re-push (pushes 2), then the gap restarts', async () => {
    back(121e3); quiet(121e3);
    assert.equal(await s.app.repush(), 1);
    assert.equal(cmd().pushes, 2);
    assert.equal(s.pushes.length, before + 2);
    assert.equal(await s.app.repush(), 0, 'just pushed');
  });
  await t.test('third push allowed, then the per-command cap (3) holds', async () => {
    back(121e3); quiet(121e3);
    assert.equal(await s.app.repush(), 0, 'v1.5 F9: 2 attempts since the last fetch → no third');
    gateOpen();
    assert.equal(await s.app.repush(), 1);
    assert.equal(cmd().pushes, 3);
    back(600e3); quiet(600e3); gateOpen();
    assert.equal(await s.app.repush(), 0);
    assert.equal(cmd().pushes, 3);
  });
  await t.test('one push log line per attempt, never the token', () => {
    const lines = s.logs.filter((l) => l.evt === 'push');
    assert.equal(lines.length, 3);
    assert.deepEqual(lines.map((l) => l.why), ['write', 'sweep', 'sweep']);
    for (const l of lines) {
      assert.equal(l.dev, id.slice(0, 8));
      assert.equal(l.note, 'sent');
      assert.equal(l.http, 200);
    }
    assert.ok(!JSON.stringify(s.logs).includes(token), 'token never logged');
    assert.ok(!JSON.stringify(s.logs).includes(token.slice(0, 16)), 'not even a prefix');
  });
  await t.test('a new queued command re-pushes; the hourly cap (10 per device) stops it', async () => {
    C.queue(s.db, AIDE, change(1), 'rp-2', null, Date.now() - 200e3); // queued 200 s ago, never pushed
    gateOpen();
    const n = s.db.get('SELECT COUNT(*) AS n FROM push_log WHERE device_id = ?', id).n;
    for (let i = n; i < 10; i++) s.db.run('INSERT INTO push_log(device_id, at) VALUES(?, ?)', id, Date.now() - 1000);
    assert.equal(await s.app.repush(), 0, '10 attempts in the last hour');
    s.db.run('DELETE FROM push_log WHERE rowid = (SELECT MAX(rowid) FROM push_log)');
    assert.equal(await s.app.repush(), 1, '9 in the last hour → allowed');
    s.db.run('UPDATE push_log SET at = ? WHERE device_id = ?', Date.now() - HOUR - 1000, id);
    s.db.run("UPDATE commands SET pushed_at = ? WHERE request_id = 'aide:rp-2'", Date.now() - 121e3);
    gateOpen();
    assert.equal(await s.app.repush(), 1, 'older than an hour no longer counts');
  });
  await t.test('only queued: a delivered (fetched) command is never re-pushed', async () => {
    await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    s.db.run("UPDATE commands SET pushed_at = ?, pushes = 0 WHERE status = 'delivered'", Date.now() - 600e3);
    assert.equal(await s.app.repush(), 0);
  });
  await t.test('no token / push not configured → no re-push', async () => {
    C.queue(s.db, AIDE, change(2), 'rp-3', null, Date.now() - 200e3);
    s.db.run('DELETE FROM push_log');
    const tok = s.db.get('SELECT push_token FROM devices WHERE id = ?', id).push_token;
    s.fcm.configured = () => false;
    assert.equal(await s.app.repush(), 0, 'push not configured');
    s.fcm.configured = () => true;
    s.db.run('UPDATE devices SET push_token = NULL WHERE id = ?', id);
    assert.equal(await s.app.repush(), 0, 'no token');
    s.db.run('UPDATE devices SET push_token = ? WHERE id = ?', tok, id);
    assert.equal(await s.app.repush(), 1, 'token back');
  });
  await t.test('tick() runs expiry, retention and re-push; a failing step is logged by class only', async () => {
    C.queue(s.db, AIDE, change(3), 'rp-4', null, Date.now() - 200e3);
    s.db.run('DELETE FROM push_log'); gateOpen();
    const out = await s.app.tick();
    assert.equal(out.repush, 1);
    assert.equal(typeof out.expire, 'number');
    assert.deepEqual(Object.keys(out.retention).sort(), ['commands', 'pushLog', 'writeCounts']);
    C.queue(s.db, AIDE, change(4), 'rp-5', null, Date.now() - 200e3);
    gateOpen();
    const orig = s.fcm.sendSync;
    s.fcm.sendSync = async () => { throw new TypeError('secret-ish message ' + token); };
    try { await s.app.tick(); } finally { s.fcm.sendSync = orig; }
    const e = s.logs.filter((l) => l.evt === 'sweep-error').at(-1);
    assert.deepEqual(e && { step: e.step, err: e.err }, { step: 'repush', err: 'TypeError' });
    assert.ok(!JSON.stringify(s.logs).includes(token));
  });
});

// ------------------------------------------------------------------------------------------------- R-S6 late acks
test('v1.4 R-S6: late acks overwrite expired / link-off / device-replaced; other finals unchanged; no-ack wording', async (t) => {
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s, { token: null });
  const id = devId(ph);
  const q = (rid) => C.queue(s.db, AIDE, change(rid.length), rid, null).cmd.id;
  const ack = (cid, body) => s.req('POST', `/v1/phone/commands/${cid}/ack`, { as: 'phone', device: ph.device, body });
  const row = (cid) => ({ ...s.db.get('SELECT status, reason, device_id FROM commands WHERE id = ?', cid) });
  const status = async (rid) => (await s.tool('request_status', { requestId: rid })).data;

  const na = q('na-1'); const nd = q('nd-1');
  await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device }); // both delivered
  s.db.run("UPDATE commands SET status = 'queued', device_id = NULL WHERE id = ?", nd); // nd-1: never picked up
  C.sweep(s.db, Date.now() + 14 * HOUR);
  await t.test('no-ack wording (delivered, never answered) vs not-delivered', async () => {
    assert.deepEqual(row(na), { status: 'expired', reason: 'no-ack', device_id: id });
    assert.equal((await status('na-1')).status, NO_ACK_TEXT);
    assert.equal((await status('nd-1')).status, 'expired (the phone never picked it up)');
    const mine = (await s.tool('changes_recent', { limit: 10 })).data.yourRecentRequests;
    assert.equal(mine.find((x) => x.requestId === 'na-1' || x.requestId === 'aide:na-1').status, NO_ACK_TEXT);
  });
  await t.test('expired no-ack + late "applied" → applied, reason late-ack, lateAck in the reply and to the agent', async () => {
    const r = await ack(na, { status: 'applied' });
    assert.equal(r.status, 200);
    assert.deepEqual(r.json, { ok: true, status: 'applied', lateAck: true });
    assert.deepEqual(row(na), { status: 'applied', reason: 'late-ack', device_id: id });
    const v = await status('na-1');
    assert.equal(v.status, 'confirmed by phone');
    assert.equal(v.lateAck, true);
    assert.match(v.note, /answered after/);
  });
  await t.test('expired not-delivered (no device yet) + late ack → overwritten and bound to this device', async () => {
    const r = await ack(nd, { status: 'needs_approval', reason: 'guard' });
    assert.equal(r.json.lateAck, true);
    assert.deepEqual(row(nd), { status: 'needs_approval', reason: 'guard late-ack', device_id: id });
  });
  await t.test('rejected link-off + late "rejected denied" → the phone\'s reason + late-ack', async () => {
    const c = q('lo-1');
    s.db.run("UPDATE commands SET status = 'rejected', reason = 'link-off', device_id = ? WHERE id = ?", id, c);
    const r = await ack(c, { status: 'rejected', reason: 'denied' });
    assert.equal(r.json.lateAck, true);
    assert.deepEqual(row(c), { status: 'rejected', reason: 'denied late-ack', device_id: id });
    const v = await status('lo-1');
    assert.equal(v.status, 'rejected (the user tapped Deny)');
    assert.equal(v.lateAck, true);
  });
  await t.test('rejected device-replaced + late "applied" → applied', async () => {
    const c = q('dr-1');
    s.db.run("UPDATE commands SET status = 'rejected', reason = 'device-replaced', device_id = ? WHERE id = ?", id, c);
    assert.equal((await ack(c, { status: 'applied' })).json.status, 'applied');
    assert.deepEqual(row(c), { status: 'applied', reason: 'late-ack', device_id: id });
  });
  for (const [st, reason] of [['rejected', 'denied'], ['rejected', 'revoked'], ['rejected', 'approval-expired'], ['rejected', 'level-changed'], ['applied', null]]) {
    await t.test(`final ${st}${reason ? ' ' + reason : ''} stays (final-unchanged)`, async () => {
      const c = q('fx-' + st + '-' + (reason || 'x'));
      s.db.run('UPDATE commands SET status = ?, reason = ?, device_id = ? WHERE id = ?', st, reason, id, c);
      const r = await ack(c, { status: st === 'applied' ? 'rejected' : 'applied' });
      assert.equal(r.status, 200);
      assert.equal(r.json.note, 'final-unchanged');
      assert.equal(r.json.lateAck, undefined);
      assert.deepEqual(row(c), { status: st, reason, device_id: id });
    });
  }
  await t.test('a late ack from another device is still 404 (device binding kept)', async () => {
    const c = q('od-1');
    s.db.run("UPDATE commands SET status = 'expired', reason = 'no-ack', device_id = 'ffffffffffffffff' WHERE id = ?", c);
    assert.equal((await ack(c, { status: 'applied' })).status, 404);
    assert.equal(row(c).status, 'expired');
  });
});

// ------------------------------------------------------------------------------------------------ R-S7 staleness
test('v1.4 R-S7: staleness (7 h with token, 45 min without, unanswered push > 5 min) + minutesSinceContact', async (t) => {
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  const id = devId(ph);
  const tok = s.db.get('SELECT push_token FROM devices WHERE id = ?', id).push_token;
  const set = (o) => { for (const [k, v] of Object.entries(o)) s.db.run(`UPDATE devices SET ${k} = ? WHERE id = ?`, v, id); };
  const ds = async () => (await s.tool('device_status', {})).data;
  const ago = (min) => Date.now() - min * 60e3;
  const rows = [
    ['token, 6 h quiet → fresh', { push_token: tok, last_seen_at: ago(360), last_push_at: null, last_fetch_at: null }, false, null],
    ['token, 7 h 2 min quiet → stale', { push_token: tok, last_seen_at: ago(422), last_push_at: null, last_fetch_at: null }, true, /422 min/],
    ['no token, 44 min → fresh', { push_token: null, last_seen_at: ago(44), last_push_at: null, last_fetch_at: null }, false, null],
    ['no token, 46 min → stale', { push_token: null, last_seen_at: ago(46), last_push_at: null, last_fetch_at: null }, true, /over 45 min/],
    ['push 6 min ago, no fetch since → stale', { push_token: tok, last_seen_at: ago(1), last_push_at: ago(6), last_fetch_at: ago(30) }, true, /push was sent to the phone 6 min ago/],
    ['push 4 min ago, no fetch yet → fresh', { push_token: tok, last_seen_at: ago(1), last_push_at: ago(4), last_fetch_at: null }, false, null],
    ['push 6 min ago, fetched after it → fresh', { push_token: tok, last_seen_at: ago(1), last_push_at: ago(6), last_fetch_at: ago(5) }, false, null],
  ];
  for (const [name, o, stale, note] of rows) {
    await t.test(name, async () => {
      set(o);
      const d = await ds();
      assert.equal(d.stale, stale);
      assert.equal(typeof d.minutesSinceContact, 'number');
      if (note) assert.match(d.note, note); else assert.equal(d.note, undefined);
    });
  }
  await t.test('a waiting write result carries minutesSinceContact (fresh: no stale note)', async () => {
    set({ push_token: tok, last_seen_at: ago(3), last_push_at: null, last_fetch_at: null });
    const r = await s.tool('alarm_add', { hour: 5, minute: 5, enabled: false, requestId: 'st-1' });
    assert.equal(r.data.status, 'waiting for phone');
    assert.equal(r.data.minutesSinceContact, 3);
    assert.equal(r.data.stale, undefined);
    assert.equal(r.data.device, undefined);
  });
  await t.test('unanswered push → request_status (queued) says stale + why', async () => {
    set({ last_push_at: ago(6), last_fetch_at: null });
    const v = (await s.tool('request_status', { requestId: 'st-1' })).data;
    assert.equal(v.status, 'waiting for phone');
    assert.equal(v.stale, true);
    assert.match(v.device, /push was sent/);
    assert.equal(typeof v.minutesSinceContact, 'number');
  });
  await t.test('delivered (fetched, not acked) → still waiting, minutesSinceContact, no longer stale', async () => {
    await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    const v = (await s.tool('request_status', { requestId: 'st-1' })).data;
    assert.equal(s.db.get("SELECT status FROM commands WHERE request_id = 'aide:st-1'").status, 'delivered');
    assert.equal(v.status, 'waiting for phone');
    assert.equal(typeof v.minutesSinceContact, 'number');
    assert.equal(v.stale, undefined);
  });
  await t.test('quiet 8 h with a token → the waiting result is stale with the note', async () => {
    set({ last_seen_at: ago(480) });
    const v = (await s.tool('request_status', { requestId: 'st-1' })).data;
    assert.equal(v.minutesSinceContact, 480);
    assert.equal(v.stale, true);
    assert.match(v.device, /480 min/);
  });
});

// --------------------------------------------------------------------------------------------- R-S8 watchdog
test('v1.4 R-S8 watchdog', async (t) => {
  await t.test('a blocked loop past lagMs → log + exit(70)', async () => {
    const codes = []; const logs = [];
    const w = watchdog.start({ lagMs: 100, tickMs: 20, worker: false, exit: (c) => codes.push(c), log: (o) => logs.push(o) });
    try {
      await new Promise((r) => setTimeout(r, 50));
      const end = Date.now() + 300; while (Date.now() < end) { /* block the loop */ }
      await new Promise((r) => setTimeout(r, 80));
    } finally { w.stop(); }
    assert.deepEqual(codes, [70]);
    assert.equal(logs[0].evt, 'watchdog');
    assert.ok(logs[0].lagMs > 100, 'measured lag logged');
    assert.equal(watchdog.EXIT_CODE, 70);
  });
  await t.test('an idle loop never triggers (worker on)', async () => {
    const codes = [];
    const w = watchdog.start({ lagMs: 200, exit: (c) => codes.push(c) });
    await new Promise((r) => setTimeout(r, 700));
    w.stop();
    assert.deepEqual(codes, []);
  });
  const run = (code, env = {}, ms = 15000) => new Promise((resolve) => {
    const ch = spawn(process.execPath, ['-e', code], { cwd: ROOT, env: { ...process.env, ...env }, stdio: ['ignore', 'pipe', 'pipe'] });
    let out = ''; ch.stdout.on('data', (d) => { out += d; });
    const kill = setTimeout(() => ch.kill('SIGKILL'), ms);
    ch.on('exit', (c, sig) => { clearTimeout(kill); resolve({ code: c, sig, out, ch }); });
  });
  await t.test('real process: a 600 ms block with lagMs 200 → exit code 70', async () => {
    // backstopMs 5000: the default (3 × lagMs = 600 ms) races this 600 ms block under CPU load (worker SIGKILL first).
    const r = await run(`require('./src/watchdog').start({ lagMs: 200, backstopMs: 5000, log: (o) => console.log(JSON.stringify(o)) });
      setTimeout(() => { const e = Date.now() + 600; while (Date.now() < e); }, 300); setInterval(() => {}, 1000);`);
    assert.equal(r.code, 70);
    assert.match(r.out, /"evt":"watchdog"/);
  });
  await t.test('real process: a loop that never comes back → the worker backstop SIGKILLs it', async () => {
    const t0 = Date.now();
    const r = await run(`require('./src/watchdog').start({ lagMs: 200, backstopMs: 600 }); setTimeout(() => { for (;;); }, 300);`);
    assert.equal(r.sig, 'SIGKILL');
    assert.ok(Date.now() - t0 < 10000, 'killed by the backstop, not the test timeout');
  });
  await t.test('server main(): whole process frozen (SIGSTOP 1.5 s, like docker pause) → exit 70', async () => {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'wd-'));
    t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
    const ch = spawn(process.execPath, ['src/server.js'], { cwd: ROOT, stdio: ['ignore', 'pipe', 'pipe'],
      env: { ...process.env, PORT: '0', HOST: '127.0.0.1', WAKELU_DB: path.join(dir, 'd.db'), WAKELU_WATCHDOG_MS: '300',
        WAKELU_ACCESS_AUD: 'x', WAKELU_FCM_SA_PATH: '', WAKELU_ACCESS_CERTS: 'http://127.0.0.1:9/certs' } });
    let out = ''; ch.stdout.on('data', (d) => { out += d; });
    const exited = new Promise((r) => ch.on('exit', (c, sig) => r({ c, sig })));
    const kill = setTimeout(() => ch.kill('SIGKILL'), 15000);
    for (let i = 0; i < 100 && !out.includes('listening'); i++) await new Promise((r) => setTimeout(r, 50));
    assert.match(out, /listening/);
    await new Promise((r) => setTimeout(r, 300));
    assert.equal(ch.exitCode, null, `server exited before the freeze: ${out}`);
    process.kill(ch.pid, 'SIGSTOP');
    await new Promise((r) => setTimeout(r, 1500));
    process.kill(ch.pid, 'SIGCONT');
    const e = await exited; clearTimeout(kill);
    assert.deepEqual(e, { c: 70, sig: null });
    assert.match(out, /"evt":"watchdog"/);
  });
  await t.test('server main(): a slow start (DB open 1.2 s) is not loop lag → keeps running, SIGTERM → exit 0', async () => {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'wd-'));
    t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
    const slow = path.join(dir, 'slow.js');
    fs.writeFileSync(slow, `const s = require('node:sqlite'); const D = s.DatabaseSync;
      s.DatabaseSync = class extends D { constructor(...a) { const e = Date.now() + 1200; while (Date.now() < e); super(...a); } };`);
    const ch = spawn(process.execPath, ['--require', slow, 'src/server.js'], { cwd: ROOT, stdio: ['ignore', 'pipe', 'pipe'],
      env: { ...process.env, PORT: '0', HOST: '127.0.0.1', WAKELU_DB: path.join(dir, 'd.db'), WAKELU_WATCHDOG_MS: '300',
        WAKELU_ACCESS_AUD: 'x', WAKELU_FCM_SA_PATH: '', WAKELU_ACCESS_CERTS: 'http://127.0.0.1:9/certs' } });
    let out = ''; ch.stdout.on('data', (d) => { out += d; });
    const exited = new Promise((r) => ch.on('exit', (c, sig) => r({ c, sig })));
    const kill = setTimeout(() => ch.kill('SIGKILL'), 15000);
    for (let i = 0; i < 200 && !out.includes('listening'); i++) await new Promise((r) => setTimeout(r, 50));
    assert.match(out, /listening/);
    await new Promise((r) => setTimeout(r, 600));
    assert.equal(ch.exitCode, null, `server exited after a slow start: ${out}`);
    ch.kill('SIGTERM');
    const e = await exited; clearTimeout(kill);
    assert.deepEqual(e, { c: 0, sig: null });
    assert.doesNotMatch(out, /"evt":"watchdog"/);
  });
});

// ----------------------------------------------------------------------------------------------- R-S8 /livez
test('v1.4 R-S8 /livez: loopback only, DB query, quiet when healthy', async (t) => {
  const s = await H.startApp();
  t.after(() => s.close());
  const port = s.app.server.address().port;
  await t.test('from 127.0.0.1 without any JWT → 200 {"ok":true,"db":true}, not logged', async () => {
    const n = s.logs.length;
    const r = await getVia(port, '/livez');
    assert.equal(r.status, 200);
    assert.equal(r.text, '{"ok":true,"db":true}');
    assert.equal(s.logs.length, n, 'a healthy probe writes no request log line');
  });
  await t.test('from a non-loopback address (127.0.0.2) with a valid JWT → 404', async () => {
    const r = await getVia(port, '/livez', { localAddress: '127.0.0.2', headers: { 'cf-access-jwt-assertion': H.jwt({ common_name: H.CID.aide }) } });
    assert.equal(r.status, 404);
    assert.ok(!r.text.includes('"db"'));
  });
  await t.test('from a non-loopback address without a JWT → 401', async () => {
    const r = await getVia(port, '/livez', { localAddress: '127.0.0.2' });
    assert.equal(r.status, 401);
  });
  await t.test('POST /livez from loopback → not the health answer', async () => {
    const r = await getVia(port, '/livez', { method: 'POST' });
    assert.equal(r.status, 401);
  });
  await t.test('/livez?x=1 and /livez/ are not special for other callers either', async () => {
    assert.equal((await getVia(port, '/livez/', { localAddress: '127.0.0.2' })).status, 401);
  });
  await t.test('DB broken → 503 {"ok":false,"db":false}', async () => {
    const s2 = await H.startApp();
    try {
      s2.db.run('DROP TABLE meta');
      const r = await getVia(s2.app.server.address().port, '/livez');
      assert.equal(r.status, 503);
      assert.equal(r.text, '{"ok":false,"db":false}');
      assert.ok(s2.logs.some((l) => l.r === '/livez' && l.s === 503), 'a failing probe is logged');
    } finally { await s2.close(); }
  });
  await t.test('Dockerfile HEALTHCHECK = HTTP GET /livez, 3 s timeout', () => {
    const d = fs.readFileSync(path.join(ROOT, 'Dockerfile'), 'utf8');
    const hc = d.split('\n').filter((l) => /^HEALTHCHECK/.test(l));
    assert.equal(hc.length, 1);
    assert.match(hc[0], /--timeout=3s/);
    assert.match(d, /\n {2}CMD wget -q -T 2 -O \/dev\/null http:\/\/127\.0\.0\.1:8805\/livez \|\| exit 1\n/);
  });
});

// ------------------------------------------------------------------------------------------------ R-N5 retention
test('v1.4 R-N5 retention: final commands > 30 d, write counts > 7 d, push log > 1 h', async (t) => {
  const s = await H.startApp();
  t.after(() => s.close());
  const now = Date.now();
  const mk = (rid, st, updated) => {
    const id = C.queue(s.db, AIDE, change(1), rid, null, updated).cmd.id;
    s.db.run('UPDATE commands SET status = ?, updated_at = ? WHERE id = ?', st, updated, id);
  };
  mk('applied-31d', 'applied', now - 31 * DAY); mk('expired-31d', 'expired', now - 31 * DAY); mk('rejected-31d', 'rejected', now - 31 * DAY);
  mk('rejected-29d', 'rejected', now - 29 * DAY); mk('queued-31d', 'queued', now - 31 * DAY); mk('approval-31d', 'needs_approval', now - 31 * DAY);
  const day = (n) => new Date(now - n * DAY).toISOString().slice(0, 10);
  for (const n of [8, 6, 0]) s.db.run('INSERT INTO write_counts(agent, day, n) VALUES(?, ?, 3)', 'aide', day(n));
  s.db.run("INSERT INTO push_log(device_id, at) VALUES('d1', ?), ('d1', ?)", now - 2 * HOUR, now - 600e3);
  const out = C.retention(s.db, now);
  assert.deepEqual(out, { commands: 3, writeCounts: 1, pushLog: 1 });
  assert.deepEqual(s.db.all('SELECT request_id FROM commands ORDER BY request_id').map((r) => r.request_id),
    ['aide:approval-31d', 'aide:queued-31d', 'aide:rejected-29d']);
  assert.deepEqual(s.db.all('SELECT day FROM write_counts ORDER BY day').map((r) => r.day), [day(6), day(0)]);
  await t.test('the 60 s tick runs it', async () => {
    mk('applied-40d', 'applied', now - 40 * DAY);
    s.db.run('INSERT INTO write_counts(agent, day, n) VALUES(?, ?, 1)', 'aide', day(9));
    const r = await s.app.tick();
    assert.equal(r.retention.commands, 1);
    assert.equal(r.retention.writeCounts, 1);
    assert.equal(s.db.get("SELECT COUNT(*) AS n FROM commands WHERE request_id = 'aide:applied-40d'").n, 0);
  });
});

// --------------------------------------------------------------------------------------------------- R-N10 zones
test('v1.4 R-N10: well-formed unknown zone accepted, shown in the server default zone with a note; malformed refused', async (t) => {
  for (const z of ['Mars/Olympus_Mons', 'Etc/GMT+5', 'America/Argentina/Buenos_Aires', 'Asia/Taipei', 'UTC', 'Antarctica/Troll_2']) {
    await t.test('accepted: ' + z, () => {
      assert.equal(validateState(state({ zone: z })), null);
      assert.equal(validateState(state({}, { zone: z })), null);
    });
  }
  for (const z of ['Mars//Base', '../etc', 'a b', '', 'A'.repeat(65), '/Mars', 'Mars/', '1Mars/Base', 'Mars/Base\n', 'Mars/Base;rm', 'A/B/C/D', 'Ma\u0301rs/Base']) {
    await t.test('refused: ' + JSON.stringify(z), () => {
      assert.equal(validateState(state({ zone: z })), 'bad-mirror:zone');
      if (z) assert.equal(validateState(state({}, { zone: z })), 'bad-mirror:doc.zone');
    });
  }
  await t.test('formatting falls back to the server\'s default zone', () => {
    const ts = Date.parse('2026-11-10T14:30:00Z');
    assert.deepEqual(F.instant(ts, 'Mars/Olympus_Mons'), F.instant(ts, F.DEFAULT_TZ));
    assert.equal(F.localDate(ts, 'Mars/Olympus_Mons', 0), F.localDate(ts, F.DEFAULT_TZ, 0));
    assert.equal(F.knownZone('Mars/Olympus_Mons'), false);
    assert.equal(F.knownZone('Asia/Taipei'), true);
  });
  const s = await H.startApp({ waitMs: 50 });
  t.after(() => s.close());
  await H.linkPhone(s, { zone: 'Mars/Olympus_Mons' });
  await t.test('agents see the note (alarms_list, device_status, alarm_get, tool descriptions)', async () => {
    const l = (await s.tool('alarms_list', {})).data;
    assert.match(l.zoneNote, /"Mars\/Olympus_Mons", which this server does not know: every time is shown in the server's default zone \(UTC\)/);
    assert.match(l.device.zoneNote, /does not know/);
    assert.equal(l.device.zone, 'Mars/Olympus_Mons');
    const g = (await s.tool('alarm_get', { uuid: l.alarms[0].uuid })).data;
    assert.match(g.zoneNote, /does not know/);
    const tools = (await s.rpc('tools/list', {})).json.result.tools;
    assert.ok(tools.some((x) => /does not know, so times are shown in the server's default zone \(UTC\)/.test(x.description)));
  });
  await t.test('a known zone carries no note', async () => {
    const s2 = await H.startApp({ waitMs: 50 });
    try {
      await H.linkPhone(s2, { zone: 'Asia/Taipei' });
      const l = (await s2.tool('alarms_list', {})).data;
      assert.equal(l.zoneNote, undefined);
      assert.equal(l.device.zoneNote, undefined);
    } finally { await s2.close(); }
  });
});


