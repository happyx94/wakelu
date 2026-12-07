'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn } = require('node:child_process');
const { makeFcm, syncBody, validateBody, loopbackEndpoints, FAKE_TOKEN } = require('../src/fcm');

async function stub() {
  const st = { oauth: 0, sends: [], next: [], tokenTtl: 3600 };
  const key = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  st.pub = key.publicKey;
  st.pem = key.privateKey.export({ type: 'pkcs8', format: 'pem' });
  const srv = http.createServer((req, res) => {
    let b = ''; req.on('data', (c) => { b += c; }); req.on('end', () => {
      if (req.url === '/token') {
        st.oauth++;
        const assertion = new URLSearchParams(b).get('assertion');
        const [h, p, sig] = assertion.split('.');
        st.lastClaims = JSON.parse(Buffer.from(p, 'base64url'));
        st.sigOk = crypto.verify('RSA-SHA256', Buffer.from(h + '.' + p), st.pub, Buffer.from(sig, 'base64url'));
        st.grant = new URLSearchParams(b).get('grant_type');
        if (st.oauthFail) { res.writeHead(st.oauthFail, { 'content-type': 'application/json' }); res.end('{"error":"invalid_grant"}'); return; }
        res.writeHead(200, { 'content-type': 'application/json' });
        res.end(JSON.stringify({ access_token: 'ya29.test-' + st.oauth, expires_in: st.tokenTtl, token_type: 'Bearer' }));
        return;
      }
      st.sends.push({ url: req.url, auth: req.headers.authorization, body: b });
      const [code, body] = st.next.shift() || [200, { name: 'projects/example-project/messages/0:123' }];
      res.writeHead(code, { 'content-type': 'application/json' }); res.end(JSON.stringify(body));
    });
  });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  st.base = `http://127.0.0.1:${srv.address().port}`;
  st.close = () => new Promise((r) => srv.close(r));
  return st;
}

test('FCM HTTP v1 sender', async (t) => {
  const st = await stub();
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'fcm-'));
  t.after(async () => { await st.close(); fs.rmSync(dir, { recursive: true, force: true }); });
  const saPath = path.join(dir, 'fcm-sa.json');
  let now = Date.now();
  const mk = () => makeFcm({ saPath, projectId: 'example-project', tokenUrl: st.base + '/token', sendBase: st.base, now: () => now });

  await t.test('not configured without the service-account file', async () => {
    const f = mk();
    assert.equal(f.configured(), false);
    assert.deepEqual(await f.sendSync('tok'), { sent: false, httpStatus: 0, note: 'push not configured' });
  });
  fs.writeFileSync(saPath, JSON.stringify({ type: 'service_account', project_id: 'example-project', client_email: 'sender@example-project.iam.gserviceaccount.com', private_key: st.pem }), { mode: 0o600 });
  const f = mk();
  await t.test('configured once the file exists', () => assert.equal(f.configured(), true));
  await t.test('no push token → skipped', async () => assert.equal((await f.sendSync(null)).note, 'no push token'));
  await t.test('send: body byte-exact to PROTOCOL §6 + v1.4 (ttl 43200s) + v1.5.2 (no collapse_key), bearer from JWT-bearer grant', async () => {
    const r = await f.sendSync('device-token-1');
    assert.deepEqual(r, { sent: true, httpStatus: 200, name: 'projects/example-project/messages/0:123', note: 'sent' });
    const s = st.sends.at(-1);
    assert.equal(s.url, '/v1/projects/example-project/messages:send');
    assert.equal(s.body, '{"message":{"token":"device-token-1","data":{"t":"sync"},"android":{"priority":"HIGH","ttl":"43200s"}}}');
    assert.equal(s.body, syncBody('device-token-1'));
    assert.equal(s.auth, 'Bearer ya29.test-1');
    assert.equal(st.grant, 'urn:ietf:params:oauth:grant-type:jwt-bearer');
    assert.equal(st.sigOk, true);
    assert.equal(st.lastClaims.scope, 'https://www.googleapis.com/auth/firebase.messaging');
    assert.equal(st.lastClaims.iss, 'sender@example-project.iam.gserviceaccount.com');
    assert.equal(st.lastClaims.aud, 'https://oauth2.googleapis.com/token');
    assert.equal(st.lastClaims.exp - st.lastClaims.iat, 3600);
  });
  await t.test('OAuth token cached; refreshed 5 min before expiry', async () => {
    await f.sendSync('device-token-1'); await f.sendSync('device-token-1');
    assert.equal(st.oauth, 1);
    now += 3600e3 - 299e3;
    await f.sendSync('device-token-1');
    assert.equal(st.oauth, 2);
  });
  await t.test('UNREGISTERED (404) → unregistered flag', async () => {
    st.next.push([404, { error: { code: 404, status: 'NOT_FOUND', details: [{ '@type': 'type.googleapis.com/google.firebase.fcm.v1.FcmError', errorCode: 'UNREGISTERED' }] } }]);
    const r = await f.sendSync('dead-token');
    assert.deepEqual(r, { sent: false, httpStatus: 404, unregistered: true, note: 'token unregistered' });
  });
  await t.test('UNREGISTERED inside a 400 also detected; other 400 not', async () => {
    st.next.push([400, { error: { code: 400, details: [{ errorCode: 'UNREGISTERED' }] } }]);
    assert.equal((await f.sendSync('t')).unregistered, true);
    st.next.push([400, { error: { code: 400, details: [{ errorCode: 'INVALID_ARGUMENT' }] } }]);
    assert.equal((await f.sendSync('t')).unregistered, false);
  });
  await t.test('401 → bearer dropped, one retry with a fresh token', async () => {
    const o = st.oauth;
    st.next.push([401, { error: { code: 401 } }]);
    const r = await f.sendSync('t');
    assert.equal(r.sent, true); assert.equal(st.oauth, o + 1);
  });
  await t.test('result never carries the token, key or bearer', async () => {
    const r = await f.sendSync('device-token-secretish');
    assert.ok(!/device-token|ya29|PRIVATE/.test(JSON.stringify(r)));
  });
  await t.test('server: UNREGISTERED clears the device push token', async () => {
    const H = require('./helpers');
    const s = await H.startApp({ waitMs: 50 });
    try {
      const ph = await H.linkPhone(s);
      const fx = mk();
      st.next.push([404, { error: { code: 404, details: [{ errorCode: 'UNREGISTERED' }] } }]);
      s.fcm.sendSync = fx.sendSync;
      const r = await s.tool('alarm_add', { hour: 3, minute: 17, enabled: false });
      assert.equal(r.data.push, 'token unregistered');
      const d = s.db.get('SELECT push_token, push_note FROM devices WHERE id = ?', ph.device.slice(0, 16));
      assert.deepEqual([d.push_token, d.push_note], [null, 'unregistered']);
      assert.equal((await s.tool('device_status', {})).data.push, 'off (token unregistered)');
    } finally { await s.close(); }
  });
});

// wakelu-admin fcm-test --dry-run / --token-stdin against the local stub (env endpoint overrides are loopback-only).
const BIN = path.join(__dirname, '..', 'bin', 'wakelu-admin');
function runAdmin(args, env, input) {
  return new Promise((resolve) => {
    const c = spawn(process.execPath, [BIN, ...args], { env, stdio: ['pipe', 'pipe', 'pipe'] });
    let out = ''; let err = '';
    c.stdout.on('data', (d) => { out += d; }); c.stderr.on('data', (d) => { err += d; });
    c.on('close', (status) => resolve({ status, stdout: out, stderr: err }));
    if (input !== undefined) c.stdin.end(input); else c.stdin.end();
  });
}

test('wakelu-admin fcm-test --dry-run / --token-stdin', async (t) => {
  const st = await stub();
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'fcmcli-'));
  t.after(async () => { await st.close(); fs.rmSync(dir, { recursive: true, force: true }); });
  const saPath = path.join(dir, 'fcm-sa.json');
  fs.writeFileSync(saPath, JSON.stringify({ type: 'service_account', project_id: 'example-project', client_email: 'sender@example-project.iam.gserviceaccount.com', private_key: st.pem }), { mode: 0o600 });
  const env = { PATH: process.env.PATH, WAKELU_DB: path.join(dir, 'a.db'), WAKELU_FCM_SA_PATH: saPath,
    WAKELU_FCM_TOKEN_URL: st.base + '/token', WAKELU_FCM_SEND_BASE: st.base };
  const clean = (r) => { // never the bearer, the key, the client email or a push token
    const all = r.stdout + r.stderr;
    assert.ok(!/ya29|PRIVATE KEY|BEGIN|sender@|device-token|realish/.test(all), all);
  };

  await t.test('--dry-run: validate_only body to the fake token; 400 INVALID_ARGUMENT = auth works (exit 0)', async () => {
    st.next.push([400, { error: { code: 400, status: 'INVALID_ARGUMENT', message: 'The registration token is not a valid FCM registration token',
      details: [{ '@type': 'type.googleapis.com/google.firebase.fcm.v1.FcmError', errorCode: 'INVALID_ARGUMENT' }] } }]);
    const r = await runAdmin(['fcm-test', '--dry-run'], env);
    assert.equal(r.status, 0, r.stderr);
    assert.match(r.stdout, /^oauth token mint: ok$/m);
    assert.match(r.stdout, /^fcm validate_only: HTTP 400 INVALID_ARGUMENT \(INVALID_ARGUMENT\) → auth works/m);
    const s = st.sends.at(-1);
    assert.equal(s.body, validateBody()); assert.equal(JSON.parse(s.body).validate_only, true);
    assert.equal(JSON.parse(s.body).message.token, FAKE_TOKEN); assert.deepEqual(JSON.parse(s.body).message.data, { t: 'sync' });
    assert.ok(!r.stdout.includes('not a valid FCM'), 'FCM free-text messages are not printed');
    clean(r);
  });
  await t.test('--dry-run: 403 PERMISSION_DENIED → credential problem (exit 1)', async () => {
    st.next.push([403, { error: { code: 403, status: 'PERMISSION_DENIED' } }]);
    const r = await runAdmin(['fcm-test', '--dry-run'], env);
    assert.equal(r.status, 1); assert.match(r.stdout, /HTTP 403 PERMISSION_DENIED → CREDENTIAL PROBLEM/); clean(r);
  });
  await t.test('--dry-run: 401 twice (one retry with a fresh token) → credential problem', async () => {
    const o = st.oauth;
    st.next.push([401, { error: { code: 401, status: 'UNAUTHENTICATED' } }], [401, { error: { code: 401, status: 'UNAUTHENTICATED' } }]);
    const r = await runAdmin(['fcm-test', '--dry-run'], env);
    assert.equal(r.status, 1); assert.match(r.stdout, /HTTP 401 UNAUTHENTICATED → CREDENTIAL PROBLEM/);
    assert.equal(st.oauth, o + 2); clean(r);
  });
  await t.test('--dry-run: OAuth mint refused → "oauth token mint: FAILED (HTTP 400)" (exit 1), nothing sent', async () => {
    const n = st.sends.length; st.oauthFail = 400;
    const r = await runAdmin(['fcm-test', '--dry-run'], env);
    st.oauthFail = 0;
    assert.equal(r.status, 1); assert.match(r.stdout, /^oauth token mint: FAILED \(HTTP 400\)$/m);
    assert.equal(st.sends.length, n); clean(r);
  });
  await t.test('--dry-run without the service-account file → not configured (exit 1)', async () => {
    const r = await runAdmin(['fcm-test', '--dry-run'], { ...env, WAKELU_FCM_SA_PATH: path.join(dir, 'missing.json') });
    assert.equal(r.status, 1); assert.match(r.stderr, /push not configured/);
  });
  await t.test('--token-stdin: exact §6 "sync" body; prints HTTP status + message name only', async () => {
    const tok = 'device-token-realish:' + 'A'.repeat(140);
    const r = await runAdmin(['fcm-test', '--token-stdin'], env, tok + '\n');
    assert.equal(r.status, 0, r.stderr);
    assert.equal(r.stdout.trim(), 'HTTP 200 projects/example-project/messages/0:123');
    assert.equal(st.sends.at(-1).body, syncBody(tok));
    assert.equal(st.sends.at(-1).url, '/v1/projects/example-project/messages:send');
    clean(r);
  });
  await t.test('--token-stdin: 404 UNREGISTERED → "HTTP 404 NOT_FOUND (UNREGISTERED)" (exit 1)', async () => {
    st.next.push([404, { error: { code: 404, status: 'NOT_FOUND', details: [{ errorCode: 'UNREGISTERED' }] } }]);
    const r = await runAdmin(['fcm-test', '--token-stdin'], env, 'device-token-realish-' + 'b'.repeat(40));
    assert.equal(r.status, 1); assert.equal(r.stdout.trim(), 'HTTP 404 NOT_FOUND (UNREGISTERED)'); clean(r);
  });
  await t.test('--token-stdin: bad / empty stdin refused, nothing sent; a token on argv is never accepted', async () => {
    const n = st.sends.length;
    for (const bad of ['', 'short', 'has spaces in it but is long enough', 'x'.repeat(5000)]) {
      const r = await runAdmin(['fcm-test', '--token-stdin'], env, bad);
      assert.equal(r.status, 1, JSON.stringify(bad.slice(0, 20))); clean(r);
    }
    const a = await runAdmin(['fcm-test', '--token-stdin', 'device-token-realish-on-argv-xxxxxxxx'], env);
    assert.equal(a.status, 2); assert.ok(!a.stderr.includes('device-token'));
    assert.equal((await runAdmin(['fcm-test', 'device-token-realish-on-argv-xxxxxxxx'], env)).status, 2);
    assert.equal(st.sends.length, n);
  });
  await t.test('endpoint overrides are loopback-http only', () => {
    assert.deepEqual(loopbackEndpoints({ WAKELU_FCM_TOKEN_URL: 'https://evil.example/token', WAKELU_FCM_SEND_BASE: 'http://10.0.0.5:80' }), {});
    assert.deepEqual(loopbackEndpoints({ WAKELU_FCM_TOKEN_URL: 'http://127.0.0.1:9999/token', WAKELU_FCM_SEND_BASE: 'http://127.0.0.1:9999' }),
      { tokenUrl: 'http://127.0.0.1:9999/token', sendBase: 'http://127.0.0.1:9999' });
    assert.deepEqual(loopbackEndpoints({ WAKELU_FCM_SEND_BASE: 'http://127.0.0.1:99@evil.example' }), {});
  });
});
