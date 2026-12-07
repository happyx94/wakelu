'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { spawnSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const BIN = path.join(__dirname, '..', 'bin', 'wakelu-admin');
const dbm = require('../src/db');
const C = require('../src/commands');

test('wakelu-admin CLI', async (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'adm-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const env = { PATH: process.env.PATH, WAKELU_DB: path.join(dir, 'a.db') };
  const run = (args, input) => spawnSync(process.execPath, [BIN, ...args], { env, input, encoding: 'utf8' });

  await t.test('principal add phone + agents (launch levels)', () => {
    assert.equal(run(['principal', 'add', '--type', 'phone', '--name', 'phone', '--client-id', 'p1.access']).status, 0);
    const r = run(['principal', 'add', '--type', 'agent', '--name', 'aide', '--client-id', 'm1.access', '--level', 'full']);
    assert.equal(r.status, 0); assert.match(r.stdout, /added agent aide level=full rpm=30 writes\/day=500/);
    assert.match(run(['principal', 'add', '--type', 'agent', '--name', 'main-server', '--client-id', 'l1.access', '--level', 'edit_own', '--rpm', '20', '--writes-per-day', '200']).stdout, /rpm=20 writes\/day=200/);
  });
  await t.test('rejects bad names, levels, duplicate client ids', () => {
    assert.notEqual(run(['principal', 'add', '--type', 'agent', '--name', 'Bad Name', '--client-id', 'x.access']).status, 0);
    assert.notEqual(run(['principal', 'add', '--type', 'agent', '--name', 'x', '--client-id', 'x.access', '--level', 'root']).status, 0);
    assert.notEqual(run(['principal', 'add', '--type', 'agent', '--name', 'dup', '--client-id', 'm1.access']).status, 0);
    assert.notEqual(run(['principal', 'add', '--type', 'agent', '--name', 'y', '--client-id', "'; DROP TABLE principals;--"]).status, 0);
  });
  const withDb = (fn) => { const db = dbm.open(env.WAKELU_DB); try { return fn(db); } finally { db.close(); } };
  await t.test('stash-setup-key without a linked phone → no-device (v1.3 M2)', () => {
    // v1.5.1 R2-2(3): --device is now required (adapted; its own rules are in v151.test.js)
    const r = run(['stash-setup-key', 'aide', '--device', '00000000000000aa'], JSON.stringify({ clientSecret: 'abcdef0123456789abcdef0123456789' }));  // synthetic test value gitleaks:allow
    assert.notEqual(r.status, 0); assert.match(r.stderr, /no-device/);
    assert.equal(withDb((db) => db.get('SELECT COUNT(*) AS n FROM setup_keys').n), 0);
  });
  await t.test('stash-setup-key reads STDIN, never echoes the secret; bound to the current phone', () => {
    withDb((db) => db.run("INSERT INTO devices(id, principal, key_hash, status, link_version, created_at) VALUES('00000000000000aa','phone',x'00','active',1,1)"));
    const secret = 'ab'.repeat(32); // obviously fake fixture (1.0 coord, RV-SEC N4)
    const D = ['--device', '00000000000000aa']; // v1.5.1 R2-2(3): --device is now required (adapted)
    const r = run(['stash-setup-key', 'aide', ...D], JSON.stringify({ clientSecret: secret }));
    assert.equal(r.status, 0, r.stderr); assert.match(r.stdout, /stored setup key for aide/);
    assert.equal(withDb((db) => db.get("SELECT device_id FROM setup_keys WHERE name = 'aide'").device_id), '00000000000000aa');
    assert.ok(!r.stdout.includes(secret) && !r.stderr.includes(secret));
    assert.notEqual(run(['stash-setup-key', 'aide', ...D], 'not json').status, 0);
    assert.notEqual(run(['stash-setup-key', 'phone', ...D], JSON.stringify({ clientSecret: secret })).status, 0);
    assert.notEqual(run(['stash-setup-key', 'aide', ...D], JSON.stringify({ clientSecret: secret, extra: 1 })).status, 0);
    const list = run(['principal', 'list']);
    assert.match(list.stdout, /aide\tagent\tfull.*waiting/);
    assert.ok(!list.stdout.includes(secret));
  });
  await t.test('revoke / downgrade cancel in-flight commands (v1.3 S2); upgrade does not', () => {
    const q = (rid) => withDb((db) => C.queue(db, { name: 'main-server', level: 'edit_own' }, { type: 'add', hour: 1, minute: 1 }, rid, null).cmd.id);
    const st = (id) => withDb((db) => { const r = db.get('SELECT status, reason FROM commands WHERE id = ?', id); return `${r.status}/${r.reason}`; });
    const a = q('adm-1');
    assert.match(run(['principal', 'level', 'main-server', 'full']).stdout, /^main-server level=full\n$/);
    assert.equal(st(a), 'queued/null', 'upgrade keeps it');
    assert.match(run(['principal', 'level', 'main-server', 'view']).stdout, /cancelled 1 in-flight command\b/);
    assert.equal(st(a), 'rejected/level-changed');
    const b = q('adm-2');
    assert.match(run(['principal', 'revoke', 'main-server']).stdout, /revoked main-server \(cancelled 1 in-flight command\)/);
    assert.equal(st(b), 'rejected/revoked');
    assert.match(run(['principal', 'unrevoke', 'main-server']).stdout, /unrevoked/);
    run(['principal', 'level', 'main-server', 'edit_own']);
  });
  await t.test('enroll --minutes: 1–30 only, prints the end time only', () => {
    for (const bad of [['enroll'], ['enroll', '--minutes', '0'], ['enroll', '--minutes', '31'], ['enroll', '--minutes', '2.5'], ['enroll', '--minutes', 'x'], ['enroll', '--minutes', '5', 'extra']]) {
      assert.notEqual(run(bad).status, 0, bad.join(' '));
    }
    const r = run(['enroll', '--minutes', '10']);
    assert.equal(r.status, 0, r.stderr); assert.match(r.stdout, /^enrolment open until 20\d\d-\d\d-\d\dT\d\d:\d\d:\d\dZ \(one keyless register\)\n$/);
    const until = withDb((db) => Number(db.get("SELECT v FROM meta WHERE k = 'enroll_until'").v));
    assert.ok(Math.abs(until - (Date.now() + 10 * 60e3)) < 10e3);
  });
  await t.test('device release: every device replaced + mirrors, bound setup keys, in-flight commands; prints counts only', () => {
    withDb((db) => {
      db.run("INSERT INTO mirror(device_id, device_seq, zone, body, received_at) VALUES('00000000000000aa', 1, 'UTC', '{}', 1)");
      C.queue(db, { name: 'aide', level: 'full' }, { type: 'add', hour: 1, minute: 1 }, 'rel-1', null);
    });
    const r = run(['device', 'release']);
    assert.equal(r.status, 0, r.stderr);
    assert.equal(r.stdout, 'released: devices=1 mirrors=1 setup_keys=1 commands=1\n');
    withDb((db) => {
      assert.equal(db.get("SELECT status FROM devices WHERE id = '00000000000000aa'").status, 'replaced');
      assert.equal(db.get('SELECT COUNT(*) AS n FROM mirror').n, 0);
      assert.equal(db.get('SELECT COUNT(*) AS n FROM setup_keys').n, 0);
      assert.equal(db.get("SELECT reason FROM commands WHERE request_id = 'aide:rel-1'").reason, 'device-replaced');
    });
    assert.equal(run(['device', 'release']).stdout, 'released: devices=0 mirrors=0 setup_keys=0 commands=0\n');
  });
  await t.test('revoke / unrevoke / level', () => {
    assert.match(run(['principal', 'revoke', 'main-server']).stdout, /revoked main-server/);
    assert.match(run(['principal', 'list']).stdout, /main-server\tagent\tedit_own\t20\t200\t20\d\d-/);
    assert.match(run(['principal', 'unrevoke', 'main-server']).stdout, /unrevoked/);
    assert.match(run(['principal', 'level', 'main-server', 'full']).stdout, /level=full/);
    assert.notEqual(run(['principal', 'level', 'phone', 'view']).status, 0);
    assert.notEqual(run(['principal', 'revoke', 'nobody']).status, 0);
  });
  await t.test('device list + fcm-test without a device / without config', () => {
    assert.equal(run(['device', 'list']).status, 0);
    const r = run(['fcm-test']);
    assert.notEqual(r.status, 0); assert.match(r.stderr, /no active device/);
    assert.equal(run(['bogus']).status, 2);
  });
});
