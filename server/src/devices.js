'use strict';
// v1.3 M2 device enrolment: resume with the device header, keyless register only when no device holds Link (or inside a
// single-use admin window), retire replaced devices (mirror + bound setup keys + in-flight commands), admin release.
// v1.5 F12: only an ACTIVE device holds the slot against a keyless register; an offline one (Link switched off) yields.
// v1.5.1 (lane S6): the device header counts only for the caller's own phone principal (R2-2(2)); an offline device of
// ANOTHER phone principal blocks too; an active device of the same principal that never uploaded a mirror (a lost
// first-register reply) yields (R2-4); a new pair issued over the caller's replaced key says previous:"replaced" (R2-2(4));
// an active device the phone has not contacted for 72 h goes offline in the sweep exactly like POST /offline (expireStale).
const { deviceIfValid, newDeviceCredentials, HttpError } = require('./auth');
const C = require('./commands');

const ENROLL_KEY = 'enroll_until';
// Not replaced = the linked phone, Link on (active) or off (offline). Used by liveDevice (setup-key binding, the agent table).
const LIVE = "status IN ('active','offline')";
// v1.5 F12: what blocks a keyless register. Link off = offline no longer blocks (reinstall / clear data / new phone after
// Link off could never link again).
const ACTIVE = "status = 'active'";
// v1.5.1 R2-4: an active device that never stored a mirror (first_upload_at is stamped by the first accepted PUT /state;
// migration 5 marks every device that existed before as uploaded). The mirror check also covers a device a v1.5 image
// created during a rollback (no stamp, but its mirror row exists once it uploaded).
const NEVER_UPLOADED = 'd.first_upload_at IS NULL AND NOT EXISTS (SELECT 1 FROM mirror m WHERE m.device_id = d.id)';
// v1.5.1 fix 1: no phone contact (devices.last_seen_at) for this long → the device goes offline (Link off) in the sweep.
const STALE_DEVICE_MS = 72 * 3600e3;

/** wakelu-admin enroll --minutes N (1–30): opens a single-use window for one keyless register. Returns its end (ms). */
function openEnroll(db, minutes, now = Date.now()) {
  const n = Number(minutes);
  if (!Number.isInteger(n) || n < 1 || n > 30 || String(minutes) !== String(n)) throw new Error('--minutes must be a whole number 1–30');
  const until = now + n * 60e3;
  db.run('INSERT INTO meta(k, v) VALUES(?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v', ENROLL_KEY, String(until));
  return until;
}
function enrollUntil(db) {
  const r = db.get('SELECT v FROM meta WHERE k = ?', ENROLL_KEY);
  return r ? Number(r.v) || 0 : 0;
}

/**
 * Every device other than keepId that is not already replaced → replaced (push token dropped); mirrors of replaced devices,
 * setup keys bound to them and their in-flight commands (queued / delivered / waiting for approval, plus queued commands
 * not yet bound to any device) go too. Call inside a transaction. Returns counts only.
 */
function retireDevices(db, keepId, now = Date.now()) {
  const ids = db.all("SELECT id FROM devices WHERE status != 'replaced' AND id != ?", keepId || '').map((r) => r.id);
  for (const id of ids) db.run("UPDATE devices SET status = 'replaced', push_token = NULL WHERE id = ?", id);
  const gone = "(SELECT id FROM devices WHERE status = 'replaced')";
  const mirrors = Number(db.run(`DELETE FROM mirror WHERE device_id IN ${gone}`).changes);
  const setupKeys = Number(db.run(`DELETE FROM setup_keys WHERE device_id IS NULL OR device_id IN ${gone}`).changes);
  const cmds = db.all(`SELECT id FROM commands WHERE (status IN ('queued','delivered','needs_approval') AND device_id IN ${gone})
     OR (status IN ('queued','delivered') AND device_id IS NULL)`);
  for (const c of cmds) C.setStatus(db, c.id, 'rejected', 'device-replaced', now);
  return { devices: ids.length, mirrors, setupKeys, commands: cmds.length };
}

/** wakelu-admin device release: every device replaced (+ mirrors, bound setup keys, in-flight commands). */
function release(db, now = Date.now()) {
  return db.tx(() => retireDevices(db, null, now));
}

/**
 * What blocks a keyless register outside the admin window (v1.5 F12, v1.5.1 R2-2(2) + R2-4): an `active` device — except
 * one of the caller's own phone principal that never uploaded a mirror (its register reply was lost) — or an `offline`
 * device of a DIFFERENT phone principal. Offline devices of the caller's principal and replaced devices never block.
 */
function slotTaken(db, principal) {
  const active = db.get(`SELECT COUNT(*) AS n FROM devices d WHERE ${ACTIVE}
     AND NOT (d.principal = ? AND ${NEVER_UPLOADED})`, principal.name).n;
  const foreign = db.get("SELECT COUNT(*) AS n FROM devices WHERE status = 'offline' AND principal != ?", principal.name).n;
  return active > 0 || foreign > 0;
}

/**
 * POST /v1/phone/register. header = X-Wakelu-Device (may be absent). Returns [status, body].
 *  - v1.5.1 R2-2(2): the header counts only when its key matches (constant time, auth.deviceIfValid) a device of the
 *    CALLER's phone principal; another principal's device key is ignored (no resume, no confirmation copy, no previous).
 *  - valid header of an active/offline device → resume (same id + key, mirror kept): {deviceId, resumed: true}
 *  - otherwise keyless: only when slotTaken is false, or inside the admin window (closed by this use); else 409
 *    device-exists. A keyless register that carried the valid key of an earlier (replaced) device copies that device's
 *    agent confirmations (v1.5 F3: the same phone install keeps its table) and its reply adds previous:"replaced" (R2-2(4)).
 */
function register(db, principal, header, linkVersion, now = Date.now()) {
  return db.tx(() => {
    const valid = deviceIfValid(db, header);
    const row = valid && valid.principal === principal.name ? valid : null;
    if (row && (row.status === 'active' || row.status === 'offline')) {
      db.run("UPDATE devices SET status = 'active', link_version = ?, last_seen_at = ? WHERE id = ?", linkVersion, now, row.id);
      return [200, { deviceId: row.id, resumed: true }];
    }
    const windowOpen = enrollUntil(db) > now;
    if (!windowOpen && slotTaken(db, principal)) throw new HttpError(409, 'device-exists');
    db.run('DELETE FROM meta WHERE k = ?', ENROLL_KEY); // single use (and tidy an expired one)
    const cr = newDeviceCredentials();
    db.run(`INSERT INTO devices(id, principal, key_hash, status, link_version, created_at, last_seen_at) VALUES(?,?,?,'active',?,?,?)`,
      cr.deviceId, principal.name, cr.keyHash, linkVersion, now, now);
    // v1.5.1: row came from auth.deviceIfValid only — the key hash compared with crypto.timingSafeEqual, as every other
    // device check — and only for the caller's own principal; nothing here compares a key again.
    if (row) {
      db.run(`INSERT OR REPLACE INTO agent_confirm(device_id, agent, level, revoked, confirmed_at)
              SELECT ?, agent, level, revoked, confirmed_at FROM agent_confirm WHERE device_id = ?`, cr.deviceId, row.id);
    }
    retireDevices(db, cr.deviceId, now);
    const prev = row && row.status === 'replaced' ? { previous: 'replaced' } : {}; // v1.5.1 R2-2(4), additive
    return [200, { deviceId: cr.deviceId, deviceKey: cr.deviceKey, ...prev }];
  });
}

/**
 * Link off for one device: POST /v1/phone/offline, and (v1.5.1) the 72 h stale-device expiry — the same code path. Status
 * offline, push token cleared, mirror deleted, its queued / delivered commands rejected `link-off` (C.linkOff; a late ack
 * still lands, v1.4 R-S6). Its agent_confirm rows and bound setup keys stay (an offline device resumes with them).
 * Returns how many commands were rejected.
 */
function linkOff(db, devId, now = Date.now()) {
  db.run("UPDATE devices SET status = 'offline', push_token = NULL WHERE id = ?", devId);
  db.run('DELETE FROM mirror WHERE device_id = ?', devId); // Link off: the server keeps no copy of the user's alarms
  return C.linkOff(db, devId, now);
}

/**
 * v1.5.1 (lane S6) fix 1, run by the 60 s sweep: every `active` device whose last phone contact is ≥ 72 h ago gets linkOff
 * (one transaction each). Phone contact = devices.last_seen_at, the field device_status reports as lastContact /
 * minutesSinceContact: written by every keyed phone request that passes the device check (server.js touch, at most every
 * 30 s per device) and by every register; created_at if it were ever empty. Returns [{id, idleMs, rejected}].
 */
function expireStale(db, now = Date.now()) {
  const cut = now - STALE_DEVICE_MS;
  const STALE = `${ACTIVE} AND COALESCE(last_seen_at, created_at) <= ?`;
  const out = [];
  for (const d of db.all(`SELECT id FROM devices WHERE ${STALE}`, cut)) {
    // re-checked inside the write transaction: wakelu-admin (another process on the same file) may have released or
    // a register resumed this device since the read; a replaced device must never come back as offline
    db.tx(() => {
      const cur = db.get(`SELECT COALESCE(last_seen_at, created_at) AS seen FROM devices WHERE id = ? AND ${STALE}`, d.id, cut);
      if (cur) out.push({ id: d.id, idleMs: now - cur.seen, rejected: linkOff(db, d.id, now) });
    });
  }
  return out;
}

/** The device a setup key may be bound to / revealed to, and whose agent table applies (v1.5 F3): the current active or
 *  offline one (v1.5 F12 keeps offline here on purpose: a Link-off phone resumes with the same id, key and table). */
const liveDevice = (db) => db.get(`SELECT id FROM devices WHERE ${LIVE} ORDER BY created_at DESC LIMIT 1`) || null;

module.exports = { openEnroll, enrollUntil, retireDevices, release, register, liveDevice, linkOff, expireStale, slotTaken,
  ENROLL_KEY, STALE_DEVICE_MS };
