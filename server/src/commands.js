'use strict';
// Command mailbox: queue (idempotent per agent), delivery, acks, expiry, and in-process waiting for the phone's ack.
const crypto = require('node:crypto');
const { EventEmitter } = require('node:events');
const { validateAlarm, tooDeep } = require('./mirror');

const H = 3600e3;
const DAY = 24 * H;
const EXPIRY_MS = 12 * H;
const APPROVAL_MS = 24 * H;
const PAGE = 50; // commands per GET /v1/phone/commands (v1.4 R-N4: the reply says `more` when there are further ones)
// v1.4 R-N5 retention (run by the 60 s sweep): final commands after 30 days, daily write counters after 7 days.
const KEEP_FINAL_MS = 30 * DAY;
const KEEP_WRITE_DAYS = 7;
// v1.4 R-S6: a late ack may overwrite these final rows with the phone's own answer (reason "late-ack").
const LATE_ACK_REASONS = new Set(['link-off', 'device-replaced']);
const lateAckable = (r) => r.status === 'expired' || (r.status === 'rejected' && LATE_ACK_REASONS.has(r.reason));
const REQ_RE = /^[A-Za-z0-9._:-]{1,40}$/;
const FINAL = new Set(['applied', 'rejected', 'expired']);
const ACK_STATUS = new Set(['applied', 'rejected', 'needs_approval', 'duplicate']);
const REASON_RE = /^[A-Za-z0-9._:\- ]{0,80}$/;

const events = new EventEmitter();
events.setMaxListeners(1000);

function rowOut(r) {
  return r && { ...r, change: JSON.parse(r.change), after: r.after ? JSON.parse(r.after) : null };
}

const fullRequestId = (agent, rid) => agent + ':' + rid;

function findByRequest(db, agent, rid) {
  return rowOut(db.get('SELECT * FROM commands WHERE agent = ? AND request_id = ?', agent, fullRequestId(agent, rid)));
}

/** Queue a change for the phone. Returns {cmd, duplicate}. requestId must already be validated (REQ_RE) or ''. */
function queue(db, agent, change, requestId, deviceId, now = Date.now()) {
  return db.tx(() => {
    if (requestId) {
      const prev = findByRequest(db, agent.name, requestId);
      if (prev) return { cmd: prev, duplicate: true };
    }
    const id = 'c_' + crypto.randomBytes(8).toString('hex');
    const rid = fullRequestId(agent.name, requestId || 'srv-' + crypto.randomBytes(6).toString('hex'));
    db.run(`INSERT INTO commands(id, agent, request_id, level, change, status, device_id, created_at, expires_at, updated_at)
            VALUES(?,?,?,?,?,'queued',?,?,?,?)`, id, agent.name, rid, agent.level, JSON.stringify(change), deviceId,
    now, now + EXPIRY_MS, now);
    return { cmd: rowOut(db.get('SELECT * FROM commands WHERE id = ?', id)), duplicate: false };
  });
}

function setStatus(db, id, status, reason, now, extra = {}) {
  db.run(`UPDATE commands SET status = ?, reason = ?, updated_at = ?, alarm_uuid = COALESCE(?, alarm_uuid),
          after = COALESCE(?, after) WHERE id = ?`, status, reason || null, now, extra.alarmUuid || null,
  extra.after ? JSON.stringify(extra.after) : null, id);
  events.emit('cmd:' + id);
}

/** Expiry: never-delivered past expiresAt; delivered-but-never-acked 1 h past it; approvals after 24 h. */
function sweep(db, now = Date.now()) {
  const rows = db.all(`SELECT id, status FROM commands WHERE (status = 'queued' AND expires_at < ?)
     OR (status = 'delivered' AND expires_at < ?) OR (status = 'needs_approval' AND updated_at < ?)`,
  now, now - H, now - APPROVAL_MS);
  for (const r of rows) {
    if (r.status === 'needs_approval') setStatus(db, r.id, 'rejected', 'approval-expired', now);
    else setStatus(db, r.id, 'expired', r.status === 'queued' ? 'not-delivered' : 'no-ack', now);
  }
  return rows.length;
}

const RANK = { view: 0, edit_own: 1, full: 2 };

/**
 * v1.3 S2: an agent revoked (reason "revoked") or downgraded (reason "level-changed") loses its in-flight commands:
 * queued + delivered → rejected. Returns how many.
 */
function cancelForAgent(db, name, reason, now = Date.now()) {
  const rows = db.all("SELECT id FROM commands WHERE agent = ? AND status IN ('queued','delivered')", name);
  for (const r of rows) setStatus(db, r.id, 'rejected', reason, now);
  return rows.length;
}
/** Level change: cancels in-flight commands only when the new level is lower. Returns how many were cancelled. */
function levelChanged(db, name, from, to, now = Date.now()) {
  return (RANK[to] ?? 0) < (RANK[from] ?? 0) ? cancelForAgent(db, name, 'level-changed', now) : 0;
}

/**
 * GET /v1/phone/commands: queued + delivered-unacked for this device, oldest first, at most PAGE; marks them delivered.
 * v1.3 S2: commands of revoked (or deleted) principals are rejected "revoked" instead of delivered; the level sent is the
 * CURRENT one. v1.4: returns {commands, more} (more = further commands wait beyond this page) and records the fetch time
 * (staleness: a push with no fetch after it).
 */
function deliverPage(db, dev, now = Date.now()) {
  sweep(db, now);
  return db.tx(() => {
    db.run('UPDATE devices SET last_fetch_at = ? WHERE id = ?', now, dev.id);
    db.run('UPDATE devices SET push_since_fetch = 0 WHERE id = ?', dev.id); // v1.5 F9: the phone fetched: the next push may go
    const found = db.all(`SELECT c.*, p.level AS cur_level, p.revoked_at AS p_revoked, p.name AS p_name FROM commands c
       LEFT JOIN principals p ON p.name = c.agent AND p.type = 'agent'
       WHERE c.status IN ('queued','delivered') AND (c.device_id IS NULL OR c.device_id = ?) AND c.expires_at >= ?
       ORDER BY c.created_at, c.id LIMIT ?`, dev.id, now, PAGE + 1);
    const more = found.length > PAGE;
    const all = found.slice(0, PAGE);
    const rows = [];
    for (const r of all) {
      if (!r.p_name || r.p_revoked) setStatus(db, r.id, 'rejected', 'revoked', now);
      else rows.push({ ...r, level: r.cur_level });
    }
    for (const r of rows) {
      if (r.status === 'queued') {
        db.run("UPDATE commands SET status = 'delivered', device_id = ?, updated_at = ? WHERE id = ?", dev.id, now, r.id);
        events.emit('cmd:' + r.id);
      }
    }
    const commands = rows.map((r) => {
      const c = rowOut(r);
      return { id: c.id, requestId: c.request_id, by: 'agent:' + c.agent, level: c.level, createdAt: c.created_at,
        expiresAt: c.expires_at, change: c.change };
    });
    return { commands, more };
  });
}
/** The command list only (callers that don't need the page flag). */
const deliver = (db, dev, now = Date.now()) => deliverPage(db, dev, now).commands;

/** POST /v1/phone/commands/<id>/ack. Returns {code, body}. */
function ack(db, dev, id, body, now = Date.now()) {
  if (!/^c_[0-9a-f]{16}$/.test(id)) return { code: 404, body: { error: 'unknown-command' } };
  const r = db.get('SELECT * FROM commands WHERE id = ?', id);
  if (!r || (r.device_id && r.device_id !== dev.id)) return { code: 404, body: { error: 'unknown-command' } };
  const b = body || {};
  for (const k of Object.keys(b)) if (!['status', 'reason', 'alarmUuid', 'after'].includes(k)) return { code: 400, body: { error: 'bad:unknown-key' } };
  if (!ACK_STATUS.has(b.status)) return { code: 400, body: { error: 'bad:status' } };
  if (b.reason !== undefined && b.reason !== null && (typeof b.reason !== 'string' || !REASON_RE.test(b.reason))) return { code: 400, body: { error: 'bad:reason' } };
  if (b.alarmUuid !== undefined && b.alarmUuid !== null && (typeof b.alarmUuid !== 'string' || !/^[A-Za-z0-9-]{0,64}$/.test(b.alarmUuid))) return { code: 400, body: { error: 'bad:alarmUuid' } };
  if (b.after !== undefined && b.after !== null && (typeof b.after !== 'object' || Array.isArray(b.after))) return { code: 400, body: { error: 'bad:after' } };
  // v1.3 S7: "after" must be one alarm in the strict v1.3 Link JSON (depth-capped before anything else). A bad one is
  // dropped (stored as null) while the status still counts, so the phone never re-sends the ack forever.
  let after = b.after || null; let note;
  if (after && (tooDeep(after, 3) || validateAlarm(after))) { note = 'after-dropped:' + (validateAlarm(after) || 'bad-mirror:after').slice(11, 80); after = null; }
  let status = b.status; let reason = b.reason || '';
  if (status === 'duplicate') {
    const m = /^dup:(APPLIED|REJECTED|NEEDS_APPROVAL)/i.exec(reason);
    status = m ? m[1].toLowerCase() : 'rejected';
    reason = m ? 'duplicate' : (reason || 'duplicate');
  }
  if (FINAL.has(r.status)) {
    // v1.4 R-S6: the phone is the source of truth. A command the sweep expired, or rejected because Link went off / the
    // device was replaced, takes the phone's late answer (its reason + " late-ack"); every other final row stays.
    if (lateAckable(r) && (status === 'applied' || status === 'needs_approval' || status === 'rejected')) {
      setStatus(db, id, status, (reason ? reason + ' ' : '') + 'late-ack', now, { alarmUuid: b.alarmUuid, after });
      if (!r.device_id) db.run('UPDATE commands SET device_id = ? WHERE id = ?', dev.id, id);
      return { code: 200, body: { ok: true, status, lateAck: true, ...(note ? { note } : {}) } };
    }
    return { code: 200, body: { ok: true, status: r.status, note: r.status === status ? 'already' : 'final-unchanged' } };
  }
  if (r.status === 'needs_approval' && status === 'needs_approval') return { code: 200, body: { ok: true, status, ...(note ? { note } : {}) } };
  setStatus(db, id, status, reason, now, { alarmUuid: b.alarmUuid, after });
  if (!r.device_id) db.run('UPDATE commands SET device_id = ? WHERE id = ?', dev.id, id);
  return { code: 200, body: { ok: true, status, ...(note ? { note } : {}) } };
}

/**
 * v1.4 R-N5 retention (60 s sweep): final commands (applied / rejected / expired) last changed more than 30 days ago,
 * daily write counters older than 7 days, push-log rows older than 1 h (only the hourly re-push cap reads them).
 * Returns counts.
 */
function retention(db, now = Date.now()) {
  const commands = Number(db.run("DELETE FROM commands WHERE status IN ('applied','rejected','expired') AND updated_at < ?",
    now - KEEP_FINAL_MS).changes);
  const day = new Date(now - KEEP_WRITE_DAYS * DAY).toISOString().slice(0, 10);
  const writeCounts = Number(db.run('DELETE FROM write_counts WHERE day < ?', day).changes);
  const pushLog = Number(db.run('DELETE FROM push_log WHERE at < ?', now - H).changes);
  return { commands, writeCounts, pushLog };
}

/** Link switched off: queued/delivered commands → rejected link-off. */
function linkOff(db, devId, now = Date.now()) {
  const rows = db.all(`SELECT id FROM commands WHERE status IN ('queued','delivered') AND (device_id IS NULL OR device_id = ?)`, devId);
  for (const r of rows) setStatus(db, r.id, 'rejected', 'link-off', now);
  return rows.length;
}

/** Resolve when the command leaves queued/delivered (or after ms). Returns the current row. */
function waitFor(db, id, ms) {
  const get = () => rowOut(db.get('SELECT * FROM commands WHERE id = ?', id));
  const settled = (c) => c && !['queued', 'delivered'].includes(c.status);
  const now = get();
  if (settled(now) || ms <= 0) return Promise.resolve(now);
  return new Promise((resolve) => {
    const done = () => { clearTimeout(t); events.off('cmd:' + id, on); resolve(get()); };
    const on = () => { if (settled(get())) done(); };
    const t = setTimeout(done, ms);
    events.on('cmd:' + id, on);
  });
}

/** Resolve on the next state upload (or after ms). */
function waitForState(ms) {
  if (ms <= 0) return Promise.resolve(false);
  return new Promise((resolve) => {
    const on = () => { clearTimeout(t); resolve(true); };
    const t = setTimeout(() => { events.off('state', on); resolve(false); }, ms);
    events.once('state', on);
  });
}

module.exports = { queue, deliver, deliverPage, ack, sweep, retention, linkOff, cancelForAgent, levelChanged, setStatus, waitFor,
  waitForState, findByRequest, rowOut, events, REQ_RE, EXPIRY_MS, APPROVAL_MS, PAGE, KEEP_FINAL_MS, KEEP_WRITE_DAYS };
