'use strict';
// Cloudflare Access JWT verification (RS256, node:crypto) + principal + device-key checks.
const crypto = require('node:crypto');

const SKEW_S = 60;
const CACHE_MS = 3600e3;      // certs cached at most 1 h
const MISS_REFETCH_MS = 10e3; // unknown kid / failure: refetch at most every 10 s

class HttpError extends Error {
  constructor(status, code, extra) { super(code); this.status = status; this.code = code; this.extra = extra; }
}

function makeVerifier({ iss, aud, certsUrl, now = Date.now, fetchImpl = globalThis.fetch }) {
  let keys = new Map(); let fetchedAt = 0; let lastTry = 0; let inflight = null;

  function refresh() {
    if (!inflight) {
      lastTry = now();
      inflight = (async () => {
        const res = await fetchImpl(certsUrl, { signal: AbortSignal.timeout(5000), redirect: 'error' });
        if (!res.ok) throw new Error('certs status ' + res.status);
        const body = await res.json();
        const m = new Map();
        for (const k of Array.isArray(body.keys) ? body.keys : []) {
          if (k && typeof k.kid === 'string' && k.kty === 'RSA') {
            try { m.set(k.kid, crypto.createPublicKey({ key: { kty: k.kty, n: k.n, e: k.e }, format: 'jwk' })); } catch { /* skip */ }
          }
        }
        if (!m.size) throw new Error('certs: no usable keys');
        keys = m; fetchedAt = now();
      })().finally(() => { inflight = null; });
    }
    return inflight;
  }

  async function keyFor(kid) {
    const fresh = fetchedAt && now() - fetchedAt < CACHE_MS;
    if ((!fresh || !keys.has(kid)) && (inflight || !lastTry || now() - lastTry >= MISS_REFETCH_MS)) {
      await refresh().catch(() => {});
    }
    if (!fetchedAt || now() - fetchedAt >= CACHE_MS) throw new HttpError(503, 'certs-unavailable');
    return keys.get(kid) || null;
  }

  async function verify(token) {
    if (!aud || !iss || !certsUrl) throw new HttpError(403, 'not-configured');
    if (!token) throw new HttpError(401, 'no-token');
    const bad = () => new HttpError(403, 'bad-token');
    if (typeof token !== 'string' || token.length > 8192) throw bad();
    const parts = token.split('.');
    if (parts.length !== 3) throw bad();
    let h, p;
    try {
      h = JSON.parse(Buffer.from(parts[0], 'base64url').toString('utf8'));
      p = JSON.parse(Buffer.from(parts[1], 'base64url').toString('utf8'));
    } catch { throw bad(); }
    if (!h || h.alg !== 'RS256' || typeof h.kid !== 'string' || !p || typeof p !== 'object') throw bad();
    const key = await keyFor(h.kid);
    if (!key) throw bad();
    const ok = crypto.verify('RSA-SHA256', Buffer.from(parts[0] + '.' + parts[1]), key, Buffer.from(parts[2], 'base64url'));
    if (!ok) throw bad();
    const t = now() / 1000;
    const auds = Array.isArray(p.aud) ? p.aud : [p.aud];
    if (p.iss !== iss || !auds.includes(aud)) throw bad();
    if (typeof p.exp !== 'number' || p.exp < t - SKEW_S) throw new HttpError(403, 'expired-token');
    if (p.nbf !== undefined && (typeof p.nbf !== 'number' || p.nbf > t + SKEW_S)) throw bad();
    if (typeof p.common_name !== 'string' || !p.common_name) throw new HttpError(403, 'no-common-name');
    // Service-token JWTs (measured Nov 8 on this Access app): type "app", sub "" — anything else is not one of our tokens.
    if (p.type !== 'app' || p.sub !== '') throw new HttpError(403, 'not-service-token');
    return p;
  }
  return { verify, _state: () => ({ fetchedAt, size: keys.size }) };
}

const sha256 = (s) => crypto.createHash('sha256').update(s).digest();

function principalFor(db, commonName) {
  const p = db.get('SELECT * FROM principals WHERE client_id = ?', commonName);
  if (!p) throw new HttpError(403, 'unknown-principal');
  if (p.revoked_at) throw new HttpError(403, 'revoked');
  return p;
}

const DEVICE_RE = /^([0-9a-f]{16})\.([A-Za-z0-9_-]{43})$/;
/** X-Wakelu-Device: <deviceId>.<deviceKey>. Key checked (constant time) before any status is revealed. */
function deviceFor(db, header, { allowOffline = false } = {}) {
  const m = DEVICE_RE.exec(header || '');
  const row = m && db.get('SELECT * FROM devices WHERE id = ?', m[1]);
  const want = row ? Buffer.from(row.key_hash) : sha256('no-such-device');
  const got = sha256(m ? m[2] : '');
  if (!crypto.timingSafeEqual(want, got) || !row) throw new HttpError(401, 'device-key');
  if (row.status === 'replaced') throw new HttpError(409, 'replaced');
  if (row.status === 'offline' && !allowOffline) throw new HttpError(409, 'offline');
  return row;
}

/** v1.3 M2 resume: the device row for a header whose key checks out (constant time), any status; null otherwise. */
function deviceIfValid(db, header) {
  const m = DEVICE_RE.exec(typeof header === 'string' ? header : '');
  const row = m && db.get('SELECT * FROM devices WHERE id = ?', m[1]);
  const want = row ? Buffer.from(row.key_hash) : sha256('no-such-device');
  const got = sha256(m ? m[2] : '');
  return crypto.timingSafeEqual(want, got) && row ? row : null;
}

function newDeviceCredentials() {
  const deviceId = crypto.randomBytes(8).toString('hex');
  const deviceKey = crypto.randomBytes(32).toString('base64url');
  return { deviceId, deviceKey, keyHash: sha256(deviceKey) };
}

module.exports = { makeVerifier, principalFor, deviceFor, deviceIfValid, newDeviceCredentials, HttpError, sha256 };
