'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { makeVerifier } = require('../src/auth');
const H = require('./helpers');

test('JWT verification', async (t) => {
  const certs = await H.certsServer([H.jwk(H.KEY.publicKey, 'k1')]);
  t.after(() => certs.close());
  const v = makeVerifier({ iss: H.ISS, aud: H.AUD, certsUrl: certs.url });
  const reject = (tok, code) => assert.rejects(v.verify(tok), (e) => e.code === code);

  await t.test('good token → claims with common_name', async () => {
    const c = await v.verify(H.jwt({ common_name: 'abc.access' }));
    assert.equal(c.common_name, 'abc.access');
  });
  await t.test('aud as a plain string also accepted', async () => { await v.verify(H.jwt({ aud: H.AUD })); });
  await t.test('bad signature (other key, same kid)', () => reject(H.jwt({}, { key: H.OTHER.privateKey }), 'bad-token'));
  await t.test('tampered payload', () => {
    const [h, , s] = H.jwt().split('.');
    const p = Buffer.from(JSON.stringify({ iss: H.ISS, aud: [H.AUD], exp: 9e9, common_name: 'evil' })).toString('base64url');
    return reject(`${h}.${p}.${s}`, 'bad-token');
  });
  await t.test('wrong aud', () => reject(H.jwt({ aud: ['other-aud'] }), 'bad-token'));
  await t.test('wrong iss', () => reject(H.jwt({ iss: 'https://evil.cloudflareaccess.com' }), 'bad-token'));
  await t.test('expired (beyond 60 s skew)', () => reject(H.jwt({ exp: Math.floor(Date.now() / 1000) - 120 }), 'expired-token'));
  await t.test('expired within skew still ok', () => v.verify(H.jwt({ exp: Math.floor(Date.now() / 1000) - 30 })));
  await t.test('nbf in the future', () => reject(H.jwt({ nbf: Math.floor(Date.now() / 1000) + 600 }), 'bad-token'));
  await t.test('missing exp', () => reject(H.jwt({ exp: undefined }), 'expired-token'));
  await t.test('alg none / HS256 refused', async () => {
    const enc = (o) => Buffer.from(JSON.stringify(o)).toString('base64url');
    await reject(`${enc({ alg: 'none', kid: 'k1' })}.${enc({ iss: H.ISS, aud: [H.AUD], exp: 9e9, common_name: 'x' })}.`, 'bad-token');
    await reject(`${enc({ alg: 'HS256', kid: 'k1' })}.${enc({ iss: H.ISS, aud: [H.AUD], exp: 9e9, common_name: 'x' })}.abc`, 'bad-token');
  });
  await t.test('missing common_name', () => reject(H.jwt({ common_name: undefined }), 'no-common-name'));
  await t.test('identity login JWT (non-empty sub / email) → not-service-token', () => reject(H.jwt({ sub: 'u-123', email: 'x@y.z' }), 'not-service-token'));
  await t.test('missing sub → not-service-token', () => reject(H.jwt({ sub: undefined }), 'not-service-token'));
  await t.test('global session token (type org) → not-service-token', () => reject(H.jwt({ type: 'org' }), 'not-service-token'));
  await t.test('garbage / empty', async () => { await reject('a.b', 'bad-token'); await reject('', 'no-token'); await reject('x.y.z', 'bad-token'); });
  await t.test('unknown kid → refetch → accepted after key rotation', async () => {
    const before = certs.hits;
    certs.keys = [H.jwk(H.KEY.publicKey, 'k1'), H.jwk(H.OTHER.publicKey, 'k2')];
    const v2 = makeVerifier({ iss: H.ISS, aud: H.AUD, certsUrl: certs.url });
    await v2.verify(H.jwt()); // primes cache with both
    certs.keys = [H.jwk(H.OTHER.publicKey, 'k3')];
    let now = Date.now() + 11e3;
    const v3 = makeVerifier({ iss: H.ISS, aud: H.AUD, certsUrl: certs.url, now: () => now });
    certs.keys = [H.jwk(H.KEY.publicKey, 'k1')];
    await v3.verify(H.jwt()); // first fetch
    certs.keys = [H.jwk(H.KEY.publicKey, 'k1'), H.jwk(H.OTHER.publicKey, 'k9')];
    now += 11e3;
    const c = await v3.verify(H.jwt({}, { kid: 'k9', key: H.OTHER.privateKey }));
    assert.ok(c.common_name);
    assert.ok(certs.hits >= before + 3);
  });
  await t.test('unknown kid never in certs → bad-token, refetch throttled', async () => {
    const hits = certs.hits;
    await reject(H.jwt({}, { kid: 'nope' }), 'bad-token');
    await reject(H.jwt({}, { kid: 'nope' }), 'bad-token');
    assert.ok(certs.hits - hits <= 1, 'at most one refetch within 10 s');
  });
  await t.test('certs cached (no fetch per request)', async () => {
    const hits = certs.hits;
    for (let i = 0; i < 5; i++) await v.verify(H.jwt());
    assert.equal(certs.hits, hits);
  });
  await t.test('certs unreachable → 503 certs-unavailable', async () => {
    const vx = makeVerifier({ iss: H.ISS, aud: H.AUD, certsUrl: 'http://127.0.0.1:9/certs' });
    await assert.rejects(vx.verify(H.jwt()), (e) => e.status === 503);
  });
  await t.test('empty AUD → fail closed', async () => {
    const vx = makeVerifier({ iss: H.ISS, aud: '', certsUrl: certs.url });
    await assert.rejects(vx.verify(H.jwt()), (e) => e.status === 403 && e.code === 'not-configured');
  });
});

test('auth matrix over HTTP', async (t) => {
  const s = await H.startApp();
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  const init = { jsonrpc: '2.0', id: 1, method: 'initialize', params: { protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 't', version: '1' } } };
  const cases = [
    ['no token → 401', () => s.req('GET', '/healthz', { as: null }), 401, 'no-token'],
    ['no token on /mcp → 401', () => s.req('POST', '/mcp', { as: null, body: init }), 401, 'no-token'],
    ['no token on unknown path → 401 (no route leak)', () => s.req('GET', '/admin', { as: null }), 401, 'no-token'],
    ['bad token → 403', () => s.req('GET', '/healthz', { as: null, headers: { 'cf-access-jwt-assertion': 'x.y.z' } }), 403, 'bad-token'],
    ['unknown principal → 403', () => s.req('GET', '/healthz', { as: 'stranger.access' }), 403, 'unknown-principal'],
    ['revoked agent → 403', () => s.req('POST', '/mcp', { as: 'gone', body: init }), 403, 'revoked'],
    ['revoked agent on /healthz → 403', () => s.req('GET', '/healthz', { as: 'gone' }), 403, 'revoked'],
    ['phone /healthz → 200', () => s.req('GET', '/healthz', { as: 'phone' }), 200],
    ['agent /healthz → 200', () => s.req('GET', '/healthz', { as: 'aide' }), 200],
    ['phone without device key → 401', () => s.req('GET', '/v1/phone/commands', { as: 'phone' }), 401, 'device-key'],
    ['phone with wrong device key → 401', () => s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device.slice(0, 17) + 'A'.repeat(43) }), 401, 'device-key'],
    ['phone with malformed device header → 401', () => s.req('GET', '/v1/phone/commands', { as: 'phone', device: "x'; DROP TABLE devices;--" }), 401, 'device-key'],
    ['phone with device key → 200', () => s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device }), 200],
    ['phone → /mcp → 404', () => s.req('POST', '/mcp', { as: 'phone', body: init }), 404],
    ['agent → /v1/phone/commands → 404', () => s.req('GET', '/v1/phone/commands', { as: 'aide', device: ph.device }), 404],
    ['agent → /v1/phone/register → 404', () => s.req('POST', '/v1/phone/register', { as: 'aide', body: { linkVersion: 1 } }), 404],
    ['agent → /v1/phone/agents/x/setup-key → 404', () => s.req('GET', '/v1/phone/agents/aide/setup-key', { as: 'aide' }), 404],
    ['agent unknown path → 404', () => s.req('GET', '/etc/passwd', { as: 'aide' }), 404],
    ['agent GET /mcp → 405', () => s.req('GET', '/mcp', { as: 'aide' }), 405],
    ['foreign Origin → 403', () => s.req('POST', '/mcp', { as: 'aide', body: init, headers: { origin: 'https://evil.example' } }), 403, 'bad-origin'],
    ['view agent initialize → 200', () => s.req('POST', '/mcp', { as: 'viewer', body: init }), 200],
  ];
  for (const [name, fn, code, err] of cases) {
    await t.test(name, async () => {
      const r = await fn();
      assert.equal(r.status, code, r.text);
      if (err) assert.equal(r.json.error, err);
    });
  }
  await t.test('view agent write → refused forbidden:level, nothing queued', async () => {
    const r = await s.tool('alarm_add', { hour: 7, minute: 0 }, { as: 'viewer' });
    assert.equal(r.isError, true); assert.equal(r.data.reason, 'forbidden:level');
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM commands').n, 0);
  });
  await t.test('revocation is instant (phone revoke → next request 403)', async () => {
    assert.equal((await s.req('GET', '/healthz', { as: 'other' })).status, 200);
    const r = await s.req('POST', '/v1/phone/agents/other/revoke', { as: 'phone', device: ph.device, body: {} });
    assert.equal(r.status, 200);
    const r2 = await s.req('POST', '/mcp', { as: 'other', body: init });
    assert.equal(r2.status, 403); assert.equal(r2.json.error, 'revoked');
  });
  await t.test('request log has no headers, bodies or tokens', () => {
    const text = JSON.stringify(s.logs);
    assert.ok(s.logs.length > 10);
    assert.ok(!/eyJ|fcm-token|deviceKey|Work|Gym/.test(text));
    for (const l of s.logs) {
      if (l.msg === 'jwt-shape') { assert.ok(l.claims.includes('common_name')); assert.ok(!JSON.stringify(l).includes('.access')); continue; }
      if (!l.err) assert.deepEqual(Object.keys(l).sort(), ['m', 'ms', 'p', 'r', 's', 't']);
    }
  });
});

test('fail closed while WAKELU_ACCESS_AUD is empty', async (t) => {
  const s = await H.startApp({ aud: '' });
  t.after(() => s.close());
  for (const [m, p] of [['GET', '/healthz'], ['POST', '/mcp'], ['POST', '/v1/phone/register']]) {
    const r = await s.req(m, p, { as: 'phone', body: m === 'POST' ? {} : undefined });
    assert.equal(r.status, 403); assert.equal(r.json.error, 'not-configured');
  }
});
