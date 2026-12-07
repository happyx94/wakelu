'use strict';
// FCM HTTP v1 "sync" sender (PROTOCOL §6). OAuth2 JWT-bearer token from the service-account JSON, cached until 5 min
// before expiry. Never logs or returns the push token, the key or the bearer token.
const fs = require('node:fs');
const crypto = require('node:crypto');

const SCOPE = 'https://www.googleapis.com/auth/firebase.messaging';
const TOKEN_URL = 'https://oauth2.googleapis.com/token';
const SEND_BASE = 'https://fcm.googleapis.com';
/** An obviously fake registration token for validate_only dry runs. */
const FAKE_TOKEN = 'wakelu-dry-run-not-a-real-fcm-token';

// v1.4 R-S4: TTL = the command lifetime (12 h), so a phone that was offline still gets the ping when it comes back; a late
// ping only starts an idempotent sync.
// v1.5.2 F9: NO collapse key (a non-collapsible data message). FCM delays collapsible messages beyond a burst of 20 per app
// per device, refilled 1 every 3 min (Firebase "Throttling and quotas"; emulator QA Q2b: after 26 pushes in 20.2 min the
// 27th and 28th reached the phone 51.5 s and 23.7 s late) and names non-collapsible messages for high send rates. What
// bounds the stored pings instead: the coalescing gate (server.js pushAllowed) allows at most 2 attempts between two phone
// fetches, so FCM never holds more than 2 of ours for an offline phone (its non-collapsible store limit is 100 per device;
// wakelu-admin fcm-test pings are manual extras); the phone treats any ping or a deleted_messages notice as "sync now",
// and a sync is idempotent.
const ANDROID = { priority: 'HIGH', ttl: '43200s' };
/** The exact request body (PROTOCOL §6 + v1.4 + v1.5.2: no collapse key). */
const syncBody = (token) => JSON.stringify({ message: { token, data: { t: 'sync' }, android: ANDROID } });
/** The same message with validate_only (FCM checks auth + the message, delivers nothing). */
const validateBody = (token = FAKE_TOKEN) => JSON.stringify({ validate_only: true, message: { token, data: { t: 'sync' }, android: ANDROID } });

// FCM / Google error enums only (e.g. INVALID_ARGUMENT, UNREGISTERED, PERMISSION_DENIED); anything else is dropped.
const enumOf = (v) => (typeof v === 'string' && /^[A-Z][A-Z_]{1,39}$/.test(v) ? v : '');
const nameOf = (v) => (typeof v === 'string' && /^projects\/[A-Za-z0-9._-]{1,64}\/messages\/[A-Za-z0-9:%._-]{1,200}$/.test(v) ? v : '');

/** Test-only endpoint overrides from env, accepted for loopback http only (production always talks to Google). */
function loopbackEndpoints(env = process.env) {
  const ok = (u) => typeof u === 'string' && /^http:\/\/127\.0\.0\.1:\d{2,5}(\/[A-Za-z0-9/_-]*)?$/.test(u);
  const o = {};
  if (ok(env.WAKELU_FCM_TOKEN_URL)) o.tokenUrl = env.WAKELU_FCM_TOKEN_URL;
  if (ok(env.WAKELU_FCM_SEND_BASE)) o.sendBase = env.WAKELU_FCM_SEND_BASE;
  return o;
}

function makeFcm({ saPath, projectId, tokenUrl = TOKEN_URL, sendBase = SEND_BASE, fetchImpl = globalThis.fetch, now = Date.now }) {
  let sa = null; let saMtime = 0; let bearer = null;

  function loadSa() {
    if (!saPath) return null;
    let st;
    try { st = fs.statSync(saPath); } catch { sa = null; return null; }
    if (sa && st.mtimeMs === saMtime) return sa;
    try {
      const j = JSON.parse(fs.readFileSync(saPath, 'utf8'));
      if (typeof j.client_email !== 'string' || typeof j.private_key !== 'string') throw new Error('bad');
      sa = { email: j.client_email, key: crypto.createPrivateKey(j.private_key), project: j.project_id };
      saMtime = st.mtimeMs; bearer = null;
    } catch { sa = null; }
    return sa;
  }

  const configured = () => { const s = loadSa(); return !!(s && (projectId || s.project)); };

  async function accessToken(s) {
    if (bearer && now() < bearer.exp - 300e3) return bearer.value;
    const iat = Math.floor(now() / 1000);
    const enc = (o) => Buffer.from(JSON.stringify(o)).toString('base64url');
    const unsigned = enc({ alg: 'RS256', typ: 'JWT' }) + '.' + enc({ iss: s.email, scope: SCOPE, aud: TOKEN_URL, iat, exp: iat + 3600 });
    const sig = crypto.sign('RSA-SHA256', Buffer.from(unsigned), s.key).toString('base64url');
    const res = await fetchImpl(tokenUrl, {
      method: 'POST', redirect: 'error', signal: AbortSignal.timeout(8000),
      headers: { 'content-type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: unsigned + '.' + sig }).toString(),
    });
    if (!res.ok) { await res.arrayBuffer().catch(() => {}); const e = new Error('oauth'); e.httpStatus = res.status; throw e; }
    const j = await res.json();
    if (typeof j.access_token !== 'string') { const e = new Error('oauth'); e.httpStatus = res.status; throw e; }
    bearer = { value: j.access_token, exp: now() + (Number(j.expires_in) || 3600) * 1000 };
    return bearer.value;
  }

  /**
   * One messages:send POST with a single 401 retry (fresh OAuth token). Never throws; returns only safe fields:
   * {configured, oauthOk, oauthStatus, httpStatus, ok, name, errorStatus, errorCode, unregistered, network}.
   */
  async function post(body) {
    const s = loadSa();
    const proj = projectId || (s && s.project);
    if (!s || !proj) return { configured: false, oauthOk: false, oauthStatus: 0, httpStatus: 0, ok: false };
    for (let attempt = 0; attempt < 2; attempt++) {
      let at;
      try { at = await accessToken(s); } catch (e) {
        return { configured: true, oauthOk: false, oauthStatus: e.httpStatus || 0, httpStatus: e.httpStatus || 0, ok: false, network: !e.httpStatus };
      }
      let res;
      try {
        res = await fetchImpl(`${sendBase}/v1/projects/${encodeURIComponent(proj)}/messages:send`, {
          method: 'POST', redirect: 'error', signal: AbortSignal.timeout(8000),
          headers: { authorization: 'Bearer ' + at, 'content-type': 'application/json' }, body,
        });
      } catch {
        return { configured: true, oauthOk: true, oauthStatus: 200, httpStatus: 0, ok: false, network: true };
      }
      let j = null;
      try { j = await res.json(); } catch { j = null; }
      if (res.status === 401 && attempt === 0) { bearer = null; continue; }
      const err = j && typeof j.error === 'object' && j.error ? j.error : {};
      const details = Array.isArray(err.details) ? err.details : [];
      const code = details.map((d) => enumOf(d && d.errorCode)).find(Boolean) || '';
      return { configured: true, oauthOk: true, oauthStatus: 200, httpStatus: res.status, ok: res.ok,
        name: res.ok && j ? nameOf(j.name) : '', errorStatus: res.ok ? '' : enumOf(err.status), errorCode: code,
        unregistered: !res.ok && (res.status === 404 || code === 'UNREGISTERED') };
    }
    return { configured: true, oauthOk: true, oauthStatus: 200, httpStatus: 401, ok: false, errorStatus: '', errorCode: '' }; // not reached
  }

  /**
   * Send "sync" to one registration token. Returns {sent, httpStatus, name?, unregistered?, note}.
   * Never throws.
   */
  async function sendSync(pushToken) {
    if (!configured()) return { sent: false, httpStatus: 0, note: 'push not configured' };
    if (!pushToken) return { sent: false, httpStatus: 0, note: 'no push token' };
    const r = await post(syncBody(pushToken));
    if (!r.oauthOk) return { sent: false, httpStatus: r.httpStatus, note: r.httpStatus ? 'oauth failed' : 'network error' };
    if (r.network) return { sent: false, httpStatus: 0, note: 'network error' };
    if (r.ok) return { sent: true, httpStatus: r.httpStatus, name: r.name, note: 'sent' };
    return { sent: false, httpStatus: r.httpStatus, unregistered: r.unregistered, note: r.unregistered ? 'token unregistered' : 'send failed' };
  }

  /** wakelu-admin fcm-test --token-stdin: the exact §6 "sync" message to one token; safe fields only (see post). */
  const sendSyncDetailed = (pushToken) => post(syncBody(pushToken));
  /** wakelu-admin fcm-test --dry-run: validate_only to an obviously fake token; safe fields only (see post). */
  const validate = () => post(validateBody());

  return { configured, sendSync, sendSyncDetailed, validate, _bearerCached: () => !!bearer };
}

module.exports = { makeFcm, syncBody, validateBody, loopbackEndpoints, FAKE_TOKEN, SCOPE };
