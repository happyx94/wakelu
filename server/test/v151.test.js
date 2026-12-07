'use strict';
// PROTOCOL v1.5.1 (lane S6): fix 1 stale-device expiry (72 h without phone contact → Link off, the POST /offline path),
// fix 2 the revoked levelNote names the new agent key, R2-2(2) register binds the device header to the caller's phone
// principal, R2-2(3) stash-setup-key --device, R2-2(4) previous:"replaced", R2-4 a lost first-register reply, R2-6 a failed
// FCM send releases its push slot, and the constant-time key match behind the agent_confirm copy. Every rule has a
// break-it-on-purpose mutation in test/mutate.py (server.md "S6").
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const H = require('./helpers');
const C = require('../src/commands');
const dbm = require('../src/db');
const devices = require('../src/devices');
const { createApp } = require('../src/server');

const USER_ALARM = '11111111-1111-4111-8111-111111111111';
const WHERE = 'Wakelu → Settings → Agent access (Wakelu Link) → Connected agents';
const H72 = 72 * 3600e3;
const AIDE = { name: 'aide', level: 'full' };
const P2 = 'phone2-cid.access'; // a second type=phone principal (live server: phone + phone-preint)
const reg = (s, device, as = 'phone') => s.req('POST', '/v1/phone/register', { as, body: { linkVersion: 1 }, device });
const idOf = (ph) => ph.device.split('.')[0];
const pairOf = (r) => `${r.json.deviceId}.${r.json.deviceKey}`;
const devRow = (s, id) => ({ ...s.db.get('SELECT status, push_token IS NULL AS noToken, last_seen_at FROM devices WHERE id = ?', id) });
const cmd = (s, rid) => ({ ...s.db.get('SELECT status, reason FROM commands WHERE request_id = ?', 'aide:' + rid) });
const mirrors = (s, id) => s.db.get('SELECT COUNT(*) AS n FROM mirror WHERE device_id = ?', id).n;
const addPhone2 = (s) => dbm.addPrincipal(s.db, { type: 'phone', name: 'phone2', clientId: P2, rpm: 600 });
const expiredLogs = (s) => s.logs.filter((l) => l.evt === 'device-expired');

/** queued + delivered + needs_approval commands for the device (C.queue = what the MCP tools call). */
async function inFlight(s, ph) {
  const q = (rid) => C.queue(s.db, AIDE, { type: 'add', hour: 1, minute: rid.length }, rid, null).cmd.id;
  const na = q('na'); const dl = q('dlv');
  const got = await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
  assert.equal(got.status, 200);
  const a = await s.req('POST', `/v1/phone/commands/${na}/ack`, { as: 'phone', device: ph.device, body: { status: 'needs_approval', reason: 'guard:user-alarm' } });
  assert.equal(a.status, 200);
  q('queued');
  return { na, dl };
}

// ----------------------------------------------------------------------------------------- fix 1: stale expiry
test('v1.5.1 fix 1: an active device with no phone contact for 72 h goes offline in the sweep, exactly like POST /offline', async (t) => {
  const s = await H.startApp({ waitMs: 30 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  const id = idOf(ph);
  s.db.run('INSERT INTO setup_keys(name, secret, expires_at, device_id) VALUES(?,?,?,?)', 'aide', 'aide-setup-secret-s6-01', Date.now() + 60e3, id);
  const { dl } = await inFlight(s, ph);
  const T = Date.now() + 1000;
  const confirms = () => s.db.get('SELECT COUNT(*) AS n FROM agent_confirm WHERE device_id = ?', id).n;
  const c0 = confirms();
  assert.ok(c0 > 0);

  await t.test('71 h 59 m since the last contact → untouched (tick reports stale 0)', async () => {
    s.db.run('UPDATE devices SET last_seen_at = ? WHERE id = ?', T - H72 + 60e3, id);
    const out = await s.app.tick(T);
    assert.equal(out.stale, 0);
    assert.equal(devRow(s, id).status, 'active');
    assert.equal(mirrors(s, id), 1);
    assert.equal(expiredLogs(s).length, 0);
  });
  await t.test('exactly 72 h → offline, push token NULL, mirror deleted, queued/delivered → rejected link-off, needs_approval kept', async () => {
    s.db.run('UPDATE devices SET last_seen_at = ? WHERE id = ?', T - H72, id);
    const out = await s.app.tick(T);
    assert.equal(out.stale, 1);
    assert.deepEqual(devRow(s, id), { status: 'offline', noToken: 1, last_seen_at: T - H72 });
    assert.equal(mirrors(s, id), 0);
    assert.deepEqual(cmd(s, 'dlv'), { status: 'rejected', reason: 'link-off' });
    assert.deepEqual(cmd(s, 'queued'), { status: 'rejected', reason: 'link-off' });
    assert.deepEqual(cmd(s, 'na'), { status: 'needs_approval', reason: 'guard:user-alarm' });
    assert.equal(confirms(), c0, 'agent_confirm rows kept (an offline device resumes with its table)');
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM setup_keys WHERE device_id = ?', id).n, 1, 'bound setup key kept');
  });
  await t.test('one log line {t, evt, dev, idleH, rejected}; no key, token or full id', async () => {
    const l = expiredLogs(s);
    assert.equal(l.length, 1);
    assert.deepEqual(Object.keys(l[0]).sort(), ['dev', 'evt', 'idleH', 'rejected', 't']);
    assert.deepEqual({ dev: l[0].dev, idleH: l[0].idleH, rejected: l[0].rejected }, { dev: id.slice(0, 8), idleH: 72, rejected: 2 });
    const all = JSON.stringify(s.logs);
    assert.ok(!all.includes(ph.device.split('.')[1]) && !all.includes(id) && !all.includes('fcm-token-'));
  });
  await t.test('a second tick does nothing (offline is not re-expired)', async () => {
    assert.equal((await s.app.tick(T + 60e3)).stale, 0);
    assert.equal(expiredLogs(s).length, 1);
  });
  await t.test('agents see Link off (the v1.5 note), not a stale copy', async () => {
    const l = (await s.tool('alarms_list', {})).data;
    assert.equal(l.device.linked, false);
    assert.match(l.device.note, /^Wakelu Link is off: no phone is linked\./);
    assert.equal(l.count, 0);
  });
  await t.test('the phone comes back: any keyed call → 409 offline; register with its header → resume; late ack lands; upload restores the mirror', async () => {
    const c = await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    assert.equal(c.status, 409); assert.deepEqual(c.json, { error: 'offline' });
    const r = await reg(s, ph.device);
    assert.equal(r.status, 200); assert.deepEqual(r.json, { deviceId: id, resumed: true });
    assert.equal(devRow(s, id).status, 'active');
    assert.ok(devRow(s, id).last_seen_at >= T - 1000, 'register is phone contact');
    const a = await s.req('POST', `/v1/phone/commands/${dl}/ack`, { as: 'phone', device: ph.device, body: { status: 'applied' } });
    assert.equal(a.status, 200); assert.deepEqual(a.json, { ok: true, status: 'applied', lateAck: true });
    assert.equal((await H.upload(s, ph)).status, 200);
    assert.equal(mirrors(s, id), 1);
    assert.equal((await s.tool('alarms_list', {})).data.device.linked, true);
    assert.equal((await s.app.tick(Date.now())).stale, 0, 'fresh contact → not stale');
  });
});

test('v1.5.1 fix 1: the sweep expiry and POST /offline leave identical rows; the /offline reply is unchanged', async () => {
  const snap = async (viaRoute) => {
    const s = await H.startApp({ waitMs: 30 });
    try {
      const ph = await H.linkPhone(s);
      const id = idOf(ph);
      await inFlight(s, ph);
      const T = Date.now() + 1000;
      let reply = null;
      if (viaRoute) {
        const r = await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph.device, body: {} });
        reply = { status: r.status, json: r.json };
      } else {
        s.db.run('UPDATE devices SET last_seen_at = ? WHERE id = ?', T - H72, id);
        await s.app.tick(T);
      }
      return { reply,
        dev: s.db.get('SELECT status, push_token, push_note, link_version FROM devices WHERE id = ?', id),
        cmds: s.db.all('SELECT request_id, status, reason FROM commands ORDER BY request_id').map((x) => ({ ...x })),
        mirror: mirrors(s, id), confirms: s.db.get('SELECT COUNT(*) AS n FROM agent_confirm').n };
    } finally { await s.close(); }
  };
  const a = await snap(true); const b = await snap(false);
  assert.deepEqual(a.reply, { status: 200, json: { ok: true, rejected: 2 } });
  delete a.reply; delete b.reply;
  assert.deepEqual({ ...b, dev: { ...b.dev } }, { ...a, dev: { ...a.dev } });
});

test('v1.5.1 fix 1: restart-safe (the decision reads only the database); a replaced or offline device is never touched', async (t) => {
  const s = await H.startApp({ waitMs: 30 });
  let closed = false;
  t.after(async () => { if (!closed) await s.close(); });
  const ph = await H.linkPhone(s);
  const id = idOf(ph);
  const T = Date.now() + 1000;
  s.db.run('UPDATE devices SET last_seen_at = ? WHERE id = ?', T - H72 - 5 * 3600e3, id);
  const boot = (file) => {
    const db2 = dbm.open(file); const logs = [];
    const fcm = { configured: () => true, async sendSync() { return { sent: true, httpStatus: 200, note: 'sent' }; } };
    const app = createApp({ aud: H.AUD, iss: H.ISS, certs: s.certs.url, waitMs: 20, dbFile: '' }, { db: db2, fcm, log: (o) => logs.push(o) });
    return { app, db2, logs };
  };
  await t.test('a fresh process on the same file expires it on its first tick; a second fresh process does not repeat it', async () => {
    const file = path.join(s.dir, 'test.db');
    await new Promise((r) => s.app.server.close(r));
    const one = boot(file);
    assert.equal((await one.app.tick(T)).stale, 1);
    assert.deepEqual(one.logs.filter((l) => l.evt === 'device-expired').map((l) => l.idleH), [77]);
    one.db2.close();
    const two = boot(file);
    assert.equal((await two.app.tick(T + 60e3)).stale, 0);
    assert.equal(two.logs.filter((l) => l.evt === 'device-expired').length, 0);
    two.db2.close();
    assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', id).status, 'offline');
  });
  await t.test('replaced / offline rows with old contact are left alone', async () => {
    s.db.run("INSERT INTO devices(id, principal, key_hash, status, link_version, created_at, last_seen_at) VALUES('00000000000000r1','phone',x'00','replaced',1,1,1)");
    assert.deepEqual(devices.expireStale(s.db, T + 120e3), []);
    assert.equal(s.db.get("SELECT status FROM devices WHERE id = '00000000000000r1'").status, 'replaced');
  });
  await t.test('re-checked inside its transaction: a release by wakelu-admin between the read and the write wins', async () => {
    s.db.run("UPDATE devices SET status = 'active' WHERE id = ?", id);
    const racy = { ...s.db, tx(fn) { s.db.run("UPDATE devices SET status = 'replaced' WHERE id = ?", id); return s.db.tx(fn); } };
    assert.deepEqual(devices.expireStale(racy, T), []);
    assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', id).status, 'replaced', 'never brought back as offline');
  });
  await t.test('created_at counts when last_seen_at is empty', async () => {
    s.db.run("INSERT INTO devices(id, principal, key_hash, status, link_version, created_at) VALUES('00000000000000c1','phone',x'00','active',1,?)", T - H72);
    assert.deepEqual(devices.expireStale(s.db, T).map((x) => x.id), ['00000000000000c1']);
  });
  closed = true;
  s.db.close(); await s.certs.close(); fs.rmSync(s.dir, { recursive: true, force: true });
});

test('v1.5.1 fix 1: after an expiry the phone (same principal) may also link afresh without a key (v1.5 F12 unchanged)', async () => {
  const s = await H.startApp({ waitMs: 30 });
  try {
    const ph = await H.linkPhone(s);
    const T = Date.now() + 1000;
    s.db.run('UPDATE devices SET last_seen_at = ? WHERE id = ?', T - H72, idOf(ph));
    assert.equal((await s.app.tick(T)).stale, 1);
    const r = await reg(s);
    assert.equal(r.status, 200); assert.deepEqual(Object.keys(r.json).sort(), ['deviceId', 'deviceKey']);
    assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', idOf(ph)).status, 'replaced');
  } finally { await s.close(); }
});

// ----------------------------------------------------------------------------------------- fix 2: revoked note
test('v1.5.1 fix 2: removed on the phone → the refusal and levelNote name the new agent key first', async () => {
  const s = await H.startApp({ waitMs: 30 });
  try {
    const ph = await H.linkPhone(s);
    assert.equal((await s.req('POST', '/v1/phone/agents/aide/revoke', { as: 'phone', device: ph.device, body: {} })).status, 200);
    s.db.run("UPDATE principals SET revoked_at = NULL WHERE name = 'aide'"); // an admin unrevoke alone
    const note = `The user removed your access on the phone: it refuses every change from you (forbidden:revoked). Getting it back needs a new agent key from whoever runs the Link server, and then the user copying your new setup key on the phone (${WHERE}).`;
    const l = (await s.tool('alarms_list', {})).data;
    assert.equal(l.levelNote, note);
    const r = await s.tool('alarm_add', { hour: 6, minute: 2, requestId: 's6-rv' });
    assert.deepEqual(r.data, { status: 'refused', reason: 'forbidden:revoked', message: note });
    assert.ok(!note.includes('until he copies'));
  } finally { await s.close(); }
});

// ----------------------------------------------------------------------------------------- R2-2(2) principal binding
test('v1.5.1 R2-2(2): the device header counts only for its own phone principal; another phone principal needs the window', async (t) => {
  const s = await H.startApp({ waitMs: 30 });
  t.after(() => s.close());
  addPhone2(s);
  const ph = await H.linkPhone(s);
  const id = idOf(ph);
  const seenBefore = () => s.db.get('SELECT last_seen_at FROM devices WHERE id = ?', id).last_seen_at;

  await t.test('another phone principal with the user\'s VALID active header → not a resume: 409 device-exists, the user\'s device untouched', async () => {
    s.db.run('UPDATE devices SET last_seen_at = 5 WHERE id = ?', id);
    const r = await reg(s, ph.device, P2);
    assert.equal(r.status, 409); assert.deepEqual(r.json, { error: 'device-exists' });
    assert.equal(seenBefore(), 5);
    assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', id).status, 'active');
    assert.equal((await reg(s, ph.device)).json.resumed, true, 'the user\'s own principal still resumes');
  });
  await t.test('The user\'s Link off: another phone principal keyless or with the user\'s header → 409 device-exists; the user\'s device stays offline', async () => {
    assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph.device, body: {} })).status, 200);
    for (const hdr of [undefined, ph.device]) {
      const r = await reg(s, hdr, P2);
      assert.equal(r.status, 409); assert.deepEqual(r.json, { error: 'device-exists' });
    }
    assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', id).status, 'offline');
    assert.equal(s.db.get("SELECT COUNT(*) AS n FROM devices WHERE principal = 'phone2'").n, 0);
  });
  let p2 = null;
  await t.test('inside the admin window it may (single use); a header of another principal copies nothing and adds no previous', async () => {
    devices.openEnroll(s.db, 5);
    const r = await reg(s, ph.device, P2);
    assert.equal(r.status, 200); assert.deepEqual(Object.keys(r.json).sort(), ['deviceId', 'deviceKey']);
    p2 = { ...ph, device: pairOf(r), seq: 0 };
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM agent_confirm WHERE device_id = ?', r.json.deviceId).n, 0, 'no confirmations from the user\'s table');
    assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', id).status, 'replaced');
    const again = await reg(s);
    assert.equal(again.status, 409, 'window single use; another principal\'s device blocks even before its first upload');
    assert.deepEqual(again.json, { error: 'device-exists' });
  });
  await t.test('symmetric: the other principal\'s device offline → the user\'s phone keyless or with its replaced key → 409; window → ok', async () => {
    assert.equal((await H.upload(s, p2)).status, 200);
    assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: p2.device, body: {} })).status, 200);
    for (const hdr of [undefined, ph.device]) {
      const r = await reg(s, hdr);
      assert.equal(r.status, 409); assert.deepEqual(r.json, { error: 'device-exists' });
    }
    devices.openEnroll(s.db, 5);
    const r = await reg(s, ph.device);
    assert.equal(r.status, 200); assert.equal(r.json.previous, 'replaced', 'the user\'s own replaced key: previous');
    assert.ok(s.db.get('SELECT COUNT(*) AS n FROM agent_confirm WHERE device_id = ?', r.json.deviceId).n > 0, 'the user\'s own table copied');
  });
  await t.test('replaced devices of any principal never block', async () => {
    assert.equal(devices.slotTaken(s.db, { name: 'phone2' }), true, 'The user\'s new active device blocks phone2');
    s.db.run("UPDATE devices SET status = 'replaced' WHERE status != 'replaced'");
    assert.equal(devices.slotTaken(s.db, { name: 'phone' }), false);
    assert.equal(devices.slotTaken(s.db, { name: 'phone2' }), false);
  });
});

// ----------------------------------------------------------------------------------------- R2-2(4) previous
test('v1.5.1 R2-2(4): previous:"replaced" only when a new pair is issued over the caller\'s own valid replaced key', async (t) => {
  const s = await H.startApp({ waitMs: 30 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  devices.openEnroll(s.db, 5);
  const r1 = await reg(s); // another install of the same principal takes over inside the window
  assert.equal(r1.status, 200);
  const ph2 = { ...ph, device: pairOf(r1), seq: 0 };
  assert.equal((await H.upload(s, ph2)).status, 200);
  await t.test('slot held → 409 device-exists with the replaced key (unchanged)', async () => {
    const r = await reg(s, ph.device);
    assert.equal(r.status, 409); assert.deepEqual(r.json, { error: 'device-exists' });
  });
  await t.test('resume is unchanged: {deviceId, resumed:true}', async () => {
    const r = await reg(s, ph2.device);
    assert.deepEqual(r.json, { deviceId: idOf(ph2), resumed: true });
  });
  await t.test('the holder goes offline: replaced key → new pair + previous; wrong key / no header → no previous', async () => {
    const wrong = `${idOf(ph)}.${'A'.repeat(43)}`;
    assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph2.device, body: {} })).status, 200);
    const bad = await reg(s, wrong);
    assert.equal(bad.status, 200); assert.deepEqual(Object.keys(bad.json).sort(), ['deviceId', 'deviceKey'], 'a wrong key is keyless');
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM agent_confirm WHERE device_id = ?', bad.json.deviceId).n, 0, 'a wrong key copies nothing');
    // bad.json's device never uploaded (same principal) → yields to the retry below (R2-4)
    const r = await reg(s, ph.device);
    assert.equal(r.status, 200);
    assert.deepEqual(r.json, { deviceId: r.json.deviceId, deviceKey: r.json.deviceKey, previous: 'replaced' });
    assert.ok(s.db.get('SELECT COUNT(*) AS n FROM agent_confirm WHERE device_id = ?', r.json.deviceId).n > 0, 'the same install keeps its table');
    devices.openEnroll(s.db, 5);
    const none = await reg(s);
    assert.deepEqual(Object.keys(none.json).sort(), ['deviceId', 'deviceKey']);
  });
});

// ----------------------------------------------------------------------------------------- R2-4 lost reply
test('v1.5.1 R2-4: a lost first-register reply no longer strands the phone; an uploaded device or another principal still blocks', async (t) => {
  await t.test('lost reply (never uploaded) → the keyless retry gets a new pair; the orphan is replaced; the new pair works', async () => {
    const s = await H.startApp({ waitMs: 30 });
    try {
      const lost = await reg(s);
      assert.equal(lost.status, 200);
      const r = await reg(s);
      assert.equal(r.status, 200); assert.deepEqual(Object.keys(r.json).sort(), ['deviceId', 'deviceKey']);
      assert.equal(s.db.get('SELECT status FROM devices WHERE id = ?', lost.json.deviceId).status, 'replaced');
      const ph = { device: pairOf(r), seq: 0, zone: 'America/New_York', ranges: [], changes: [], pending: [], alarms: H.fixtureAlarms() };
      assert.equal((await H.upload(s, ph)).status, 200);
      assert.ok(s.db.get('SELECT first_upload_at FROM devices WHERE id = ?', r.json.deviceId).first_upload_at > 0);
      assert.equal((await reg(s)).status, 409, 'once it uploaded it holds the slot');
    } finally { await s.close(); }
  });
  await t.test('a lost reply on a re-link with a kept replaced key → retry with the same key gets previous + the table again', async () => {
    const s = await H.startApp({ waitMs: 30 });
    try {
      const ph = await H.linkPhone(s);
      devices.openEnroll(s.db, 5);
      const other = await reg(s); // takes the slot, uploads, goes offline
      const o = { ...ph, device: pairOf(other), seq: 0 };
      assert.equal((await H.upload(s, o)).status, 200);
      assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: o.device, body: {} })).status, 200);
      const lost = await reg(s, ph.device);
      assert.equal(lost.json.previous, 'replaced');
      const again = await reg(s, ph.device);
      assert.equal(again.status, 200); assert.equal(again.json.previous, 'replaced');
      assert.notEqual(again.json.deviceId, lost.json.deviceId);
      assert.ok(s.db.get('SELECT COUNT(*) AS n FROM agent_confirm WHERE device_id = ?', again.json.deviceId).n > 0);
    } finally { await s.close(); }
  });
  await t.test('uploaded once, Link off and on (mirror deleted, not yet re-uploaded) → still blocks a keyless register', async () => {
    const s = await H.startApp({ waitMs: 30 });
    try {
      const ph = await H.linkPhone(s);
      assert.equal((await s.req('POST', '/v1/phone/offline', { as: 'phone', device: ph.device, body: {} })).status, 200);
      assert.equal((await reg(s, ph.device)).json.resumed, true);
      assert.equal(mirrors(s, idOf(ph)), 0);
      const r = await reg(s);
      assert.equal(r.status, 409); assert.deepEqual(r.json, { error: 'device-exists' });
    } finally { await s.close(); }
  });
  await t.test('a never-uploaded device of ANOTHER phone principal still blocks', async () => {
    const s = await H.startApp({ waitMs: 30 });
    try {
      addPhone2(s);
      assert.equal((await reg(s)).status, 200);
      const r = await reg(s, undefined, P2);
      assert.equal(r.status, 409); assert.deepEqual(r.json, { error: 'device-exists' });
    } finally { await s.close(); }
  });
  await t.test('migration 5: devices that existed before count as uploaded (an old never-uploaded active device keeps blocking)', async () => {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 's6-m5-'));
    try {
      const file = path.join(dir, 'm.db');
      let db = dbm.open(file);
      db.raw.exec(`ALTER TABLE devices DROP COLUMN first_upload_at; UPDATE meta SET v = '4' WHERE k = 'schema';
        INSERT INTO devices(id, principal, key_hash, status, link_version, created_at) VALUES('00000000000000a1','phone',x'00','active',1,111);
        INSERT INTO devices(id, principal, key_hash, status, link_version, created_at) VALUES('00000000000000a2','phone',x'00','replaced',1,222);
        INSERT INTO devices(id, principal, key_hash, status, link_version, created_at) VALUES('00000000000000a3','phone',x'00','offline',1,333);
        INSERT INTO mirror(device_id, device_seq, zone, body, received_at) VALUES('00000000000000a3', 1, 'UTC', '{}', 444);`);
      db.close();
      db = dbm.open(file);
      try {
        assert.equal(db.get("SELECT v FROM meta WHERE k = 'schema'").v, '5');
        assert.deepEqual(db.all('SELECT id, first_upload_at AS f FROM devices ORDER BY id').map((x) => [x.id, x.f]),
          [['00000000000000a1', 111], ['00000000000000a2', 222], ['00000000000000a3', 444]]);
        assert.equal(devices.slotTaken(db, { name: 'phone' }), true);
        // a device a v1.5 image created during a rollback: no stamp, but it uploaded (mirror row) → still blocks
        db.run("UPDATE devices SET status = 'replaced'");
        db.run("INSERT INTO devices(id, principal, key_hash, status, link_version, created_at) VALUES('00000000000000a4','phone',x'00','active',1,555)");
        assert.equal(devices.slotTaken(db, { name: 'phone' }), false, 'never uploaded → yields to the same principal');
        db.run("INSERT INTO mirror(device_id, device_seq, zone, body, received_at) VALUES('00000000000000a4', 1, 'UTC', '{}', 666)");
        assert.equal(devices.slotTaken(db, { name: 'phone' }), true, 'its mirror row counts as uploaded');
      } finally { db.close(); }
    } finally { fs.rmSync(dir, { recursive: true, force: true }); }
  });
});

// ----------------------------------------------------------------------------------------- R2-6 push slot release
test('v1.5.1 R2-6: a failed FCM send gives its push slot back; UNREGISTERED and a sent push keep it', async (t) => {
  const s = await H.startApp({ waitMs: 20 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  const id = idOf(ph);
  const slots = () => s.db.get('SELECT push_since_fetch AS n FROM devices WHERE id = ?', id).n;
  const fetch = () => s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
  await fetch();
  const orig = s.fcm.sendSync;
  t.after(() => { s.fcm.sendSync = orig; });
  let calls = 0;
  await t.test('two FCM 503s (agent writes) → slot back to 0 each time; the sweep still pushes after its 2-min gap', async () => {
    s.fcm.sendSync = async () => { calls++; return { sent: false, httpStatus: 503, note: 'send failed' }; };
    for (const i of [1, 2]) {
      const r = await s.tool('alarm_add', { hour: 7, minute: i, enabled: false, requestId: 'r6-' + i });
      assert.equal(r.data.push, 'send failed');
      assert.equal(slots(), 0);
    }
    assert.equal(calls, 2);
    s.fcm.sendSync = orig;
    const n0 = s.pushes.length;
    assert.equal(await s.app.repush(Date.now() + 121e3), 1, 'not shut out by the failed attempts');
    assert.equal(s.pushes.length - n0, 1);
    assert.equal(slots(), 1, 'a sent push keeps its slot');
  });
  await t.test('a throw from the FCM client (sweep) also gives the slot back', async () => {
    await fetch();
    C.queue(s.db, AIDE, { type: 'add', hour: 7, minute: 9 }, 'r6-t', null, Date.now() - 200e3);
    let threw = 0;
    s.fcm.sendSync = async () => { threw++; throw new TypeError('boom'); };
    await assert.rejects(s.app.repush(Date.now()), TypeError);
    assert.equal(threw, 1);
    assert.equal(slots(), 0);
    s.fcm.sendSync = orig;
  });
  await t.test('never below 0: a fetch while the send is in flight, then a failure → 0', async () => {
    await fetch();
    s.fcm.sendSync = async () => { s.db.run('UPDATE devices SET push_since_fetch = 0 WHERE id = ?', id); return { sent: false, httpStatus: 500, note: 'send failed' }; };
    await s.tool('alarm_add', { hour: 7, minute: 10, enabled: false, requestId: 'r6-z' });
    assert.equal(slots(), 0);
    s.fcm.sendSync = orig;
  });
  await t.test('UNREGISTERED keeps the slot (token cleared as before)', async () => {
    await fetch();
    s.fcm.sendSync = async () => ({ sent: false, unregistered: true, httpStatus: 404, note: 'token unregistered' });
    await s.tool('alarm_add', { hour: 7, minute: 11, enabled: false, requestId: 'r6-u' });
    assert.equal(slots(), 1);
    assert.equal(s.db.get('SELECT push_token IS NULL AS n FROM devices WHERE id = ?', id).n, 1);
    s.fcm.sendSync = orig;
  });
});

// ----------------------------------------------------------------------------------------- R2-2(3) stash --device
test('v1.5.1 R2-2(3): stash-setup-key needs --device = the current phone and prints its full id, status, created, last seen', async (t) => {
  const BIN = path.join(__dirname, '..', 'bin', 'wakelu-admin');
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 's6-adm-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const env = { PATH: process.env.PATH, WAKELU_DB: path.join(dir, 'a.db') };
  const run = (args, input) => spawnSync(process.execPath, [BIN, ...args], { env, input, encoding: 'utf8' });
  const withDb = (fn) => { const db = dbm.open(env.WAKELU_DB); try { return fn(db); } finally { db.close(); } };
  const secret = 'S6setupSecretValue-0123456789abcdefABCDEF';
  const IN = JSON.stringify({ clientSecret: secret });
  const stored = () => withDb((db) => db.get('SELECT COUNT(*) AS n FROM setup_keys').n);
  assert.equal(run(['principal', 'add', '--type', 'agent', '--name', 'aide', '--client-id', 'm1.access', '--level', 'full']).status, 0);
  withDb((db) => {
    db.run("INSERT INTO devices(id, principal, key_hash, status, link_version, created_at, last_seen_at) VALUES('0123456789abcdef','phone',x'00','replaced',1,1000,2000)");
    db.run("INSERT INTO devices(id, principal, key_hash, status, link_version, created_at, last_seen_at) VALUES('fedcba9876543210','phone',x'00','active',1,1762650000000,1762653600000)");
  });
  const quiet = (r) => assert.ok(!r.stdout.includes(secret) && !r.stderr.includes(secret), 'never echoes the secret');
  await t.test('no --device, a short or malformed id, an extra flag → refused, nothing stored', () => {
    for (const a of [['stash-setup-key', 'aide'], ['stash-setup-key', 'aide', '--device', 'fedc'], ['stash-setup-key', 'aide', '--device', 'FEDCBA9876543210'],
      ['stash-setup-key', 'aide', '--device', 'fedcba9876543210', '--x', '1'], ['stash-setup-key', 'aide', '--device', 'fedcba9876543210', 'extra']]) {
      const r = run(a, IN);
      assert.notEqual(r.status, 0, a.join(' ')); quiet(r);
    }
    assert.match(run(['stash-setup-key', 'aide'], IN).stderr, /^error: usage: wakelu-admin stash-setup-key N --device <device id from `device list`>/);
    assert.equal(stored(), 0);
  });
  await t.test('--device of another (replaced) device → device-mismatch naming the current phone in full; nothing stored', () => {
    const r = run(['stash-setup-key', 'aide', '--device', '0123456789abcdef'], IN);
    assert.notEqual(r.status, 0); quiet(r);
    assert.match(r.stderr, /device-mismatch: --device 0123456789abcdef is not the current phone, which is fedcba9876543210 \(status active, created 2025-11-09T01:00:00Z, last seen 2025-11-09T02:00:00Z\); nothing stored/);
    assert.equal(stored(), 0);
  });
  await t.test('--device = the current phone → stored and bound; the output names it in full', () => {
    const r = run(['stash-setup-key', 'aide', '--device', 'fedcba9876543210'], IN);
    assert.equal(r.status, 0, r.stderr); quiet(r);
    assert.match(r.stdout, /^stored setup key for aide \(one reveal on phone fedcba9876543210 \(status active, created 2025-11-09T01:00:00Z, last seen 2025-11-09T02:00:00Z\), expires 20\d\d-\d\d-\d\dT\d\d:\d\d:\d\dZ\)\n$/);
    assert.equal(withDb((db) => db.get("SELECT device_id FROM setup_keys WHERE name = 'aide'").device_id), 'fedcba9876543210');
  });
  await t.test('Link off (offline) is still the current phone; no device at all → no-device', () => {
    withDb((db) => db.run("UPDATE devices SET status = 'offline' WHERE id = 'fedcba9876543210'"));
    const r = run(['stash-setup-key', 'aide', '--device', 'fedcba9876543210'], IN);
    assert.equal(r.status, 0, r.stderr); assert.match(r.stdout, /status offline/);
    withDb((db) => db.run("UPDATE devices SET status = 'replaced'"));
    const n = run(['stash-setup-key', 'aide', '--device', 'fedcba9876543210'], IN);
    assert.notEqual(n.status, 0); assert.match(n.stderr, /no-device/);
  });
  await t.test('help text names --device', () => {
    assert.match(run([]).stderr, /stash-setup-key N --device ID/);
  });
});
