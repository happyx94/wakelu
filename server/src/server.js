'use strict';
// Wakelu Link API: http server, routing, auth gate, size limits, request log.
const http = require('node:http');
const { makeVerifier, principalFor, deviceFor, HttpError } = require('./auth');
const dbm = require('./db');
const { validateState, tooDeep, MAX_DEPTH, activeDevice } = require('./mirror');
const devices = require('./devices');
const AL = require('./agentlevel');
const C = require('./commands');
const mcp = require('./mcp');
const { makeFcm } = require('./fcm');
const { makeLimiter, burstFor } = require('./ratelimit');

const VERSION = '0.3.0';
const LIMIT = { mcp: 64 * 1024, state: 256 * 1024, other: 16 * 1024 };
// The server's own public origin (e.g. https://wakelu-link.example.com). A request carrying any other Origin header is
// refused; unset = every request that carries an Origin header is refused (phones and MCP clients send none).
const ALLOWED_ORIGIN = (process.env.WAKELU_PUBLIC_ORIGIN || '').trim() || null;
// v1.4 R-S4: sweep re-push limits.
const REPUSH = { gapMs: 120e3, perCommand: 3, perDeviceHour: 10 };
// v1.5 F9: push coalescing per device: at most 2 attempts between two phone fetches. v1.5.2: the "sync" ping is
// non-collapsible (fcm.js; FCM's collapsible budget of 20 per device + 1 per 3 min no longer applies), so this gate is
// what bounds the pings FCM stores for an offline phone (≤ 2).
const COALESCE = { followUpMs: 20e3, maxSinceFetch: 2 };
// v1.4 R-S8: /livez answers only the container's own loopback (the Docker HEALTHCHECK); tunnel traffic comes from the bridge.
const LOOPBACK = new Set(['127.0.0.1', '::1', '::ffff:127.0.0.1']);
const errClass = (e) => String((e && e.constructor && e.constructor.name) || typeof e).slice(0, 40);

function config(env = process.env) {
  return {
    port: Number(env.PORT || 8805), host: env.HOST || '0.0.0.0', dbFile: env.WAKELU_DB || '/data/wakelu.db',
    aud: (env.WAKELU_ACCESS_AUD || '').trim(), iss: (env.WAKELU_ACCESS_ISS || '').trim(),
    certs: (env.WAKELU_ACCESS_CERTS || '').trim() || ((env.WAKELU_ACCESS_ISS || '').trim() ? (env.WAKELU_ACCESS_ISS || '').trim().replace(/\/+$/, '') + '/cdn-cgi/access/certs' : ''),
    saPath: env.WAKELU_FCM_SA_PATH || '', projectId: env.WAKELU_FCM_PROJECT_ID || '', waitMs: Number(env.WAKELU_WAIT_MS || 10000),
  };
}

function readBody(req, max) {
  return new Promise((resolve, reject) => {
    const len = Number(req.headers['content-length'] || 0);
    if (len > max) { reject(new HttpError(413, 'too-large')); req.resume(); return; }
    const chunks = []; let n = 0;
    req.on('data', (c) => { n += c.length; if (n > max) { reject(new HttpError(413, 'too-large')); req.destroy(); } else chunks.push(c); });
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', () => reject(new HttpError(400, 'bad-body')));
  });
}
function parseJson(text) {
  if (!text) return {};
  try { return JSON.parse(text); } catch { throw new HttpError(400, 'bad-json'); }
}
/** v1.3 N4: phone-supplied JSON is depth-capped before any field is read. */
function parsePhone(text) {
  const v = parseJson(text);
  if (tooDeep(v, MAX_DEPTH)) throw new HttpError(400, 'bad:depth');
  return v;
}

function createApp(cfg, deps = {}) {
  const db = deps.db || dbm.open(cfg.dbFile);
  const verifier = deps.verifier || makeVerifier({ iss: cfg.iss, aud: cfg.aud, certsUrl: cfg.certs, fetchImpl: deps.fetchImpl });
  const fcm = deps.fcm || makeFcm({ saPath: cfg.saPath, projectId: cfg.projectId });
  const limiter = makeLimiter();
  const sess = mcp.sessions(db.get("SELECT v FROM meta WHERE k='session_key'").v);
  const log = deps.log || ((o) => process.stdout.write(JSON.stringify(o) + '\n'));
  const seen = new Map();
  const shapes = new Set();
  const touch = (table, key, now) => { // last_seen_at at most every 30 s per row
    if ((seen.get(table + key) || 0) > now - 30e3) return;
    seen.set(table + key, now);
    db.run(`UPDATE ${table === 'p' ? 'principals' : 'devices'} SET last_seen_at = ? WHERE ${table === 'p' ? 'name' : 'id'} = ?`, now, key);
  };

  /**
   * Push "sync" to one device (v1.4 R-S4). One log line per call: {evt:"push", dev:<first 8 of id>, why, note, http}, never
   * the token. A real attempt (push configured + a token on file) counts for the re-push caps (push_log + pushes /
   * pushed_at on every queued command) and, when FCM accepted it, stamps last_push_at with the time it STARTED (staleness: a
   * push with no fetch after it; a fetch can land before FCM's reply). FCM 404 / UNREGISTERED clears the token and marks the
   * device push_note "unregistered" (the phone learns it from the `push` field of its replies).
   * v1.5 F9: a real attempt the coalescing gate refuses sends nothing, logs note "coalesced" and returns note "already pushed".
   */
  async function push(dev, why = 'write') {
    const d = db.get('SELECT push_token FROM devices WHERE id = ?', dev.id);
    const token = (d && d.push_token) || null;
    const attempt = !!token && fcm.configured();
    const t0 = Date.now();
    if (attempt) { // v1.5 F9: the gate check and the slot reservation run before any await (no two callers both pass)
      if (!pushAllowed(dev.id, t0)) {
        const dev8 = String(dev.id).slice(0, 8); // never the token (as below)
        log({ t: new Date().toISOString(), evt: 'push', dev: dev8, why, note: 'coalesced', http: 0 });
        return { sent: false, httpStatus: 0, note: 'already pushed', coalesced: true };
      }
      db.run('UPDATE devices SET push_since_fetch = push_since_fetch + 1, push_attempt_at = ? WHERE id = ?', t0, dev.id);
    }
    let r;
    try { r = await fcm.sendSync(token); } catch (e) { if (attempt) releasePush(dev.id); throw e; }
    if (attempt && !r.sent && !r.unregistered) releasePush(dev.id); // v1.5.1 R2-6: a failed send keeps no slot
    if (r.unregistered) db.run("UPDATE devices SET push_token = NULL, push_note = 'unregistered' WHERE id = ?", dev.id);
    if (attempt) {
      db.run('INSERT INTO push_log(device_id, at) VALUES(?, ?)', dev.id, t0);
      db.run("UPDATE commands SET pushes = pushes + 1, pushed_at = ? WHERE status = 'queued' AND (device_id IS NULL OR device_id = ?)", t0, dev.id);
      if (r.sent) db.run('UPDATE devices SET last_push_at = ? WHERE id = ?', t0, dev.id);
    }
    log({ t: new Date().toISOString(), evt: 'push', dev: String(dev.id).slice(0, 8), why, note: r.note, http: r.httpStatus || 0 });
    return r;
  }

  /** v1.5.1 R2-6: give back the slot a failed attempt reserved (never below 0); push_attempt_at stays. */
  const releasePush = (devId) => db.run('UPDATE devices SET push_since_fetch = MAX(push_since_fetch - 1, 0) WHERE id = ?', devId);

  /**
   * v1.5 F9: at most one outstanding push per device. A push (write or sweep) goes out only if none was attempted since the
   * phone last fetched commands (GET /v1/phone/commands resets the count), or as the ONE follow-up ≥ 20 s after the
   * previous attempt; then nothing until the phone fetches. Persisted in devices (push_since_fetch, push_attempt_at), so a
   * restart cannot start a push storm. Only real attempts (a token on file + push configured) count, as in push_log.
   */
  function pushAllowed(devId, now) {
    const d = db.get('SELECT push_since_fetch AS n, push_attempt_at AS at FROM devices WHERE id = ?', devId);
    if (!d || !d.n) return true;
    return d.n < COALESCE.maxSinceFetch && now - (d.at || 0) >= COALESCE.followUpMs;
  }

  /**
   * v1.4 R-S4 sweep re-push: the active device has a token, push is configured, some command is still `queued` (never
   * `delivered`, not expired) with < 3 pushes and its last push (or, if none was attempted, its creation) ≥ 2 min ago, and
   * the device had < 10 push attempts in the last hour (write pushes included) → one more "sync". Returns 1 if it pushed.
   */
  let repushBusy = false;
  async function repush(now = Date.now()) {
    if (repushBusy || !fcm.configured()) return 0;
    const dev = activeDevice(db);
    if (!dev || !dev.push_token) return 0;
    const due = db.get(`SELECT COUNT(*) AS n FROM commands WHERE status = 'queued' AND (device_id IS NULL OR device_id = ?) AND expires_at >= ?
       AND pushes < ? AND COALESCE(pushed_at, created_at) <= ?`, dev.id, now, REPUSH.perCommand, now - REPUSH.gapMs).n;
    if (!due) return 0;
    const lastHour = db.get('SELECT COUNT(*) AS n FROM push_log WHERE device_id = ? AND at > ?', dev.id, now - 3600e3).n;
    if (lastHour >= REPUSH.perDeviceHour) return 0;
    if (!pushAllowed(dev.id, Date.now())) return 0; // v1.5 F9: the sweep obeys the coalescing gate too
    repushBusy = true;
    try { await push(dev, 'sweep'); return 1; } finally { repushBusy = false; }
  }

  /** v1.4 R-S2: what the server holds for this device: a token / no token / token cleared after FCM 404 UNREGISTERED. */
  function pushState(devId) {
    const d = db.get('SELECT push_token, push_note FROM devices WHERE id = ?', devId);
    if (d && d.push_token) return 'ok';
    return d && d.push_note === 'unregistered' ? 'unregistered' : 'none';
  }

  const send = (res, status, body, headers = {}) => {
    const h = { 'cache-control': 'no-store', 'x-content-type-options': 'nosniff', ...headers };
    // Always an explicit Content-Length (never a chunked body from the origin): empty bodies (202) say 0.
    if (body === null || body === undefined) { res.writeHead(status, { ...h, 'content-length': 0 }); res.end(); return; }
    const s = JSON.stringify(body);
    res.writeHead(status, { ...h, 'content-type': 'application/json; charset=utf-8', 'content-length': Buffer.byteLength(s) });
    res.end(s);
  };

  async function phoneRoute(req, p, path, now) {
    const seg = path.split('/').slice(3); // ['', 'v1', 'phone', ...]
    const r0 = seg[0]; const M = req.method;
    if (r0 === 'register' && M === 'POST' && seg.length === 1) {
      const b = parsePhone(await readBody(req, LIMIT.other));
      if (!b || typeof b !== 'object' || Array.isArray(b) || !Number.isInteger(b.linkVersion) || b.linkVersion < 1 || b.linkVersion > 1000
        || Object.keys(b).some((k) => k !== 'linkVersion')) throw new HttpError(400, 'bad:body');
      // v1.3 M2: resume with the device header, or keyless only when no device holds Link / inside the admin window.
      return devices.register(db, p, req.headers['x-wakelu-device'], b.linkVersion, now);
    }
    const dev = deviceFor(db, req.headers['x-wakelu-device'], { allowOffline: r0 === 'offline' });
    touch('d', dev.id, now);
    if (r0 === 'state' && M === 'PUT' && seg.length === 1) {
      const text = await readBody(req, LIMIT.state);
      const s = parseJson(text);
      const bad = validateState(s); // v1.3 S7: strict, depth-capped → 400 bad-mirror:<path>
      if (bad) throw new HttpError(400, bad);
      const cur = db.get('SELECT device_seq FROM mirror WHERE device_id = ?', dev.id);
      if (cur && s.deviceSeq < cur.device_seq) return [409, { error: 'stale-seq', storedSeq: cur.device_seq }];
      db.run(`INSERT INTO mirror(device_id, device_seq, zone, body, received_at) VALUES(?,?,?,?,?)
              ON CONFLICT(device_id) DO UPDATE SET device_seq = excluded.device_seq, zone = excluded.zone, body = excluded.body,
              received_at = excluded.received_at`, dev.id, s.deviceSeq, s.zone, text, now);
      db.run('UPDATE devices SET first_upload_at = ? WHERE id = ? AND first_upload_at IS NULL', now, dev.id); // v1.5.1 R2-4
      C.events.emit('state');
      return [200, { ok: true, deviceSeq: s.deviceSeq, push: pushState(dev.id) }];
    }
    if (r0 === 'push-token' && M === 'POST' && seg.length === 1) {
      const b = parsePhone(await readBody(req, LIMIT.other));
      const t = b && b.token;
      if (!b || Object.keys(b).some((k) => k !== 'token') || !(t === null || (typeof t === 'string' && /^[A-Za-z0-9_:.-]{20,4096}$/.test(t)))) throw new HttpError(400, 'bad:token');
      const was = db.get('SELECT push_token AS t FROM devices WHERE id = ?', dev.id);
      db.run('UPDATE devices SET push_token = ?, push_note = NULL WHERE id = ?', t, dev.id);
      // v1.5 F9: a changed token (Link on again, FCM token refresh) has no push waiting on it: the coalescing gate reopens.
      if (!was || was.t !== t) db.run('UPDATE devices SET push_since_fetch = 0 WHERE id = ?', dev.id);
      return [200, { ok: true, push: t ? 'on' : 'off' }];
    }
    if (r0 === 'commands' && M === 'GET' && seg.length === 1) { // v1.4: + more (page limit hit), serverNow, push
      const pg = C.deliverPage(db, dev, now);
      return [200, { commands: pg.commands, more: pg.more, serverNow: Date.now(), push: pushState(dev.id) }];
    }
    if (r0 === 'commands' && M === 'POST' && seg.length === 3 && seg[2] === 'ack') {
      const r = C.ack(db, dev, seg[1], parsePhone(await readBody(req, LIMIT.other)), now);
      return [r.code, r.body];
    }
    if (r0 === 'offline' && M === 'POST' && seg.length === 1) {
      await readBody(req, LIMIT.other);
      const n = devices.linkOff(db, dev.id, now); // v1.5.1: the same code path as the 72 h stale-device expiry
      return [200, { ok: true, rejected: n }];
    }
    if (r0 === 'agents') {
      if (seg.length === 1 && M === 'GET') {
        // v1.3 M2: a setup key shows as available only to the device it is bound to.
        return [200, db.all("SELECT p.name, p.client_id, p.level, p.last_seen_at, p.revoked_at, s.expires_at AS sk FROM principals p LEFT JOIN setup_keys s ON s.name = p.name AND s.device_id = ? WHERE p.type = 'agent' ORDER BY p.name", dev.id)
          .map((a) => ({ name: a.name, clientId: a.client_id, level: a.level, lastSeenAt: a.last_seen_at || 0, revoked: !!a.revoked_at,
            setupKeyAvailable: !!(a.sk && a.sk > now) }))];
      }
      const name = seg[1];
      if (!dbm.NAME_RE.test(name || '') || seg.length !== 3) throw new HttpError(404, 'not-found');
      const a = db.get("SELECT * FROM principals WHERE name = ? AND type = 'agent'", name);
      if (!a) throw new HttpError(404, 'unknown-agent');
      if (seg[2] === 'revoke' && M === 'POST') {
        await readBody(req, LIMIT.other);
        const cancelled = db.tx(() => { // v1.3 S2: revocation also cancels its in-flight commands
          db.run('UPDATE principals SET revoked_at = COALESCE(revoked_at, ?) WHERE name = ?', now, name);
          AL.record(db, dev.id, name, 'revoke', null, now); // v1.5 F3: = AgentTable.revoke on this phone
          return C.cancelForAgent(db, name, 'revoked', now);
        });
        return [200, { ok: true, name, revoked: true, cancelled }];
      }
      if (seg[2] === 'level' && M === 'POST') {
        const b = parsePhone(await readBody(req, LIMIT.other));
        if (!b || typeof b !== 'object' || Object.keys(b).some((k) => k !== 'level') || !dbm.LEVELS.includes(b.level)) throw new HttpError(400, 'bad:level');
        const cancelled = db.tx(() => { // v1.3 S2: a downgrade cancels its in-flight commands (level-changed)
          db.run('UPDATE principals SET level = ? WHERE name = ?', b.level, name);
          AL.record(db, dev.id, name, 'level', b.level, now); // v1.5 F3: = AgentTable.setLevel on this phone
          return C.levelChanged(db, name, a.level, b.level, now);
        });
        return [200, { ok: true, name, level: b.level, cancelled }];
      }
      if (seg[2] === 'setup-key' && M === 'GET') {
        const k = db.tx(() => { // v1.3 M2: revealed (once) only to the device it was bound to at stash time
          const row = db.get('SELECT * FROM setup_keys WHERE name = ? AND device_id = ?', name, dev.id);
          if (row) db.run('DELETE FROM setup_keys WHERE name = ?', name);
          if (row && row.expires_at > now) AL.record(db, dev.id, name, 'setup-key', a.level, now); // v1.5 F3: = confirmOnSetupKey
          return row;
        });
        if (!k || k.expires_at <= now) throw new HttpError(404, 'no-setup-key');
        return [200, { clientId: a.client_id, clientSecret: k.secret }];
      }
    }
    throw new HttpError(404, 'not-found');
  }

  async function route(req, res, ctx) {
    const now = Date.now();
    const path = (req.url || '/').split('?')[0];
    // v1.4 R-S8: the Docker HEALTHCHECK target (a DB query, no data). Only the container's own loopback gets it; any other
    // caller (tunnel traffic arrives from the Docker bridge) falls through to the normal auth chain and its 404.
    if (path === '/livez' && req.method === 'GET' && LOOPBACK.has(req.socket.remoteAddress)) {
      let ok = false;
      try { ok = !!db.get("SELECT v FROM meta WHERE k = 'schema'"); } catch { ok = false; }
      ctx.r = '/livez'; ctx.quiet = ok; // a healthy probe every minute is not logged
      return send(res, ok ? 200 : 503, { ok, db: ok });
    }
    if (req.headers.origin !== undefined && req.headers.origin !== ALLOWED_ORIGIN) throw new HttpError(403, 'bad-origin');
    const claims = await verifier.verify(req.headers['cf-access-jwt-assertion']);
    const p = principalFor(db, claims.common_name);
    ctx.p = p.name;
    if (!shapes.has(p.name)) { // once per principal per process: claim NAMES only, never values
      shapes.add(p.name);
      log({ t: new Date().toISOString(), msg: 'jwt-shape', p: p.name, claims: Object.keys(claims).sort(), subEmpty: claims.sub === '', type: String(claims.type).slice(0, 8) });
    }
    // v1.3 N4: rate check first; last_seen only for requests that pass it; /mcp bodies are never read when limited.
    const wait = limiter.take(p.name, p.rpm, burstFor(p));
    if (!wait) touch('p', p.name, now);
    if (path === '/healthz' && req.method === 'GET') {
      if (wait) throw new HttpError(429, 'rate-limited', { 'retry-after': String(wait) });
      return send(res, 200, { ok: true, version: VERSION });
    }
    if (path === '/mcp' && p.type === 'agent') {
      ctx.r = '/mcp';
      if (req.method !== 'POST') return send(res, 405, { error: 'method-not-allowed' }, { allow: 'POST' });
      if (wait) { // JSON-RPC error with id null: the body is drained unread, the connection closed after the reply
        req.resume();
        return send(res, 200, { jsonrpc: '2.0', id: null, error: { code: -32029, message: 'rate-limited', data: { retryAfterSec: wait } } },
          { 'retry-after': String(wait), connection: 'close' });
      }
      const ct = String(req.headers['content-type'] || '');
      if (!ct.toLowerCase().startsWith('application/json')) throw new HttpError(415, 'json-only');
      const msg = parseJson(await readBody(req, LIMIT.mcp));
      const r = await mcp.handle({ db, agent: p, fcm, push, waitMs: cfg.waitMs, sess, now }, req.headers, msg);
      return send(res, r.status, r.body, r.headers);
    }
    if (path.startsWith('/v1/phone/') && p.type === 'phone') {
      ctx.r = '/v1/phone/' + path.split('/')[3];
      if (wait) throw new HttpError(429, 'rate-limited', { 'retry-after': String(wait) });
      const [status, body] = await phoneRoute(req, p, path, now);
      return send(res, status, body);
    }
    throw new HttpError(404, 'not-found');
  }

  const server = http.createServer({ requestTimeout: 30e3, headersTimeout: 15e3, maxHeaderSize: 16384 }, (req, res) => {
    const t0 = process.hrtime.bigint();
    const ctx = { p: null, r: (req.url || '').startsWith('/v1/phone/') ? '/v1/phone/*' : ((req.url || '').split('?')[0] === '/healthz' ? '/healthz' : (req.url || '').startsWith('/mcp') ? '/mcp' : 'other') };
    res.on('finish', () => { if (!ctx.quiet) log({ t: new Date().toISOString(), p: ctx.p, m: req.method, r: ctx.r, s: res.statusCode,
      ms: Math.round(Number(process.hrtime.bigint() - t0) / 1e5) / 10 }); });
    route(req, res, ctx).catch((e) => {
      if (res.headersSent) { res.destroy(); return; }
      if (e instanceof HttpError) return send(res, e.status, { error: e.code }, e.extra || {});
      // v1.3 N4: the error class only — messages can carry request data.
      log({ t: new Date().toISOString(), err: errClass(e) });
      send(res, 500, { error: 'internal' });
    });
  });
  server.keepAliveTimeout = 5e3;
  /** v1.5.1 fix 1: active devices with no phone contact for 72 h → offline (= POST /offline); one log line each, no secrets. */
  function expireDevices(now) {
    const gone = devices.expireStale(db, now);
    for (const e of gone) {
      log({ t: new Date().toISOString(), evt: 'device-expired', dev: String(e.id).slice(0, 8), idleH: Math.floor(e.idleMs / 3600e3), rejected: e.rejected });
    }
    return gone.length;
  }

  /** The 60 s sweep: expiry, retention (v1.4 R-N5), stale devices (v1.5.1), re-push (v1.4 R-S4). Never throws; a failing
   *  step logs its class. */
  async function tick(now = Date.now()) {
    const out = {};
    for (const [step, fn] of [['expire', () => C.sweep(db, now)], ['retention', () => C.retention(db, now)], ['stale', () => expireDevices(now)]]) {
      try { out[step] = fn(); } catch (e) { log({ t: new Date().toISOString(), evt: 'sweep-error', step, err: errClass(e) }); }
    }
    try { out.repush = await repush(now); } catch (e) { log({ t: new Date().toISOString(), evt: 'sweep-error', step: 'repush', err: errClass(e) }); }
    return out;
  }
  const sweeper = setInterval(() => { tick(); }, 60e3);
  sweeper.unref();
  server.on('close', () => clearInterval(sweeper));
  return { server, db, fcm, limiter, push, repush, tick, pushState };
}

if (require.main === module) {
  process.umask(0o077);
  const cfg = config();
  // v1.4 R-S8: a > 10 s event-loop lag exits 70 (Docker restarts the container); see src/watchdog.js. WAKELU_WATCHDOG_MS
  // is a test hook bounded to 100–10000 ms: it can only make the watchdog stricter, never switch it off.
  // It starts once the server is listening: the synchronous startup (DB open, schema) is not loop lag. Started earlier, a
  // slow start (cold disk, busy CI runner) exited 70 right after "listening", or the worker backstop SIGKILLed it.
  const wd = Number(process.env.WAKELU_WATCHDOG_MS);
  const app = createApp(cfg);
  app.server.listen(cfg.port, cfg.host, () => {
    require('./watchdog').start({ lagMs: Number.isInteger(wd) && wd >= 100 && wd <= 10000 ? wd : 10000,
      log: (o) => process.stdout.write(JSON.stringify(o) + '\n') });
    process.stdout.write(JSON.stringify({ t: new Date().toISOString(), msg: 'listening',
      port: cfg.port, accessConfigured: !!(cfg.aud && cfg.iss && cfg.certs), pushConfigured: app.fcm.configured(), version: VERSION }) + '\n');
  });
  const stop = () => { app.server.close(() => { app.db.close(); process.exit(0); }); setTimeout(() => process.exit(0), 3000).unref(); };
  process.on('SIGTERM', stop); process.on('SIGINT', stop);
}

module.exports = { createApp, config, VERSION, LIMIT };
