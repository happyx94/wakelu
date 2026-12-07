#!/usr/bin/env python3
"""Break-it-on-purpose check for the v1.3 fixes (lane S3), the v1.4 reliability fixes (lane S4), the v1.5 Q1 fixes (lane S5),
the v1.5.1 fixes (lane S6: stale-device expiry, revoked note, R2-2/R2-4/R2-6 from reviews/security-v15.md) and the v1.5.2
fixes (lane S7: non-collapsible FCM ping, request_status id spellings, pause / skip in changes_recent).
Not part of `npm test`.

For each mutation: apply one exact text replacement to a src/ file, run the whole suite, record the failing top-level
tests, restore the file byte-for-byte (sha256 checked). A mutation that fails zero tests is a hole in the suite.
Usage: python3 test/mutate.py [--from N] [name ...]   (from server/). Prints one block per mutation.
--from N skips the first N-1 entries (1-based), to resume a run a VM restart cut off.
Crash-safe (lane S6, after a VM restart left a file mutated): the original bytes of the file under mutation are kept in
test/.mutate-inflight(.orig) and restored at the next start if the process died mid-mutation.
"""
import hashlib, pathlib, re, subprocess, sys, time

ROOT = pathlib.Path(__file__).resolve().parent.parent
M = [
    ('S4 own-property validator', 'src/format.js', 'if (!Object.hasOwn(props, k)) {', 'if (!(k in props)) {'),
    # v1.5.1 (S6): the check moved into slotTaken(); the mutation still removes it entirely
    ('M2 register window check', 'src/devices.js', "if (!windowOpen && slotTaken(db, principal)) throw new HttpError(409, 'device-exists');", ''),
    ('S2 deliver revoked filter', 'src/commands.js', "if (!r.p_name || r.p_revoked) setStatus(db, r.id, 'rejected', 'revoked', now);\n      else rows.push",
     'rows.push'),
    ('S2 cancelForAgent no-op', 'src/commands.js', "for (const r of rows) setStatus(db, r.id, 'rejected', reason, now);\n  return rows.length;",
     'return 0;'),
    ('N2 quota off', 'src/tools.js', 'liveOwnAlarms(db, agent, alarms) >= QUOTA', 'liveOwnAlarms(db, agent, alarms) >= Infinity'),
    ('N3 alarm_edit back to WRITE', 'src/tools.js', "{ name: 'alarm_edit', title: 'Edit an alarm', annotations: DESTRUCTIVE,",
     "{ name: 'alarm_edit', title: 'Edit an alarm', annotations: WRITE,"),
    ('N4 touch before the rate check', 'src/server.js', "const wait = limiter.take(p.name, p.rpm, burstFor(p));\n    if (!wait) touch('p', p.name, now);",
     "touch('p', p.name, now);\n    const wait = limiter.take(p.name, p.rpm, burstFor(p));"),
    ('S7 strict alarm key set', 'src/mirror.js', "for (const k of Object.keys(o)) if (!required.includes(k) && !optional.includes(k)) fail(",
     "for (const k of []) if (!required.includes(k) && !optional.includes(k)) fail("),
    ('S3 updatedBy "user" sticky', 'src/guard.js', "const guarded = (agent, a) => !own(agent, a) || updatedByOf(a) === 'user';",
     'const guarded = (agent, a) => !own(agent, a);'),
    ('S3 days_off_add always guarded', 'src/guard.js', "return change.type === 'days_off_add' ? approval('guard:days-off') : ALLOW;", 'return ALLOW;'),
    ('label Kotlin trim', 'src/tools.js', 'a = { ...a, label: F.ktTrim(a.label) };', 'a = { ...a };'),
    ('N4 500 logs the class only', 'src/server.js', "const errClass = (e) => String((e && e.constructor && e.constructor.name) || typeof e).slice(0, 40);",
     "const errClass = (e) => String(e && e.message);"),
    ('N4 phone JSON depth cap', 'src/server.js', "if (tooDeep(v, MAX_DEPTH)) throw new HttpError(400, 'bad:depth');", ''),
    ('S2 downgrade only', 'src/commands.js', "return (RANK[to] ?? 0) < (RANK[from] ?? 0) ? cancelForAgent", 'return true ? cancelForAgent'),
    # ---- v1.4 reliability (lane S4) ----
    ('v14 R-N7 serverNow', 'src/server.js', 'more: pg.more, serverNow: Date.now(), push: pushState(dev.id) }];', 'more: pg.more, push: pushState(dev.id) }];'),
    ('v14 R-N4 more flag', 'src/commands.js', 'const more = found.length > PAGE;', 'const more = false;'),
    ('v14 R-S2 push unregistered', 'src/server.js', "return d && d.push_note === 'unregistered' ? 'unregistered' : 'none';", "return 'none';"),
    ('v14 R-S2 state reply push', 'src/server.js', 'return [200, { ok: true, deviceSeq: s.deviceSeq, push: pushState(dev.id) }];',
     'return [200, { ok: true, deviceSeq: s.deviceSeq }];'),
    ('v14 R-S4 TTL', 'src/fcm.js', "ttl: '43200s'", "ttl: '600s'"),
    ('v14 R-S4 re-push off', 'src/server.js', "try { await push(dev, 'sweep'); return 1; } finally", 'try { return 0; } finally'),
    ('v14 R-S4 per-command cap', 'src/server.js', 'perCommand: 3,', 'perCommand: 4,'),
    ('v14 R-S4 hourly cap', 'src/server.js', 'perDeviceHour: 10 }', 'perDeviceHour: 11 }'),
    ('v14 R-S4 2-min gap', 'src/server.js', 'gapMs: 120e3,', 'gapMs: 60e3,'),
    ('v14 R-S4 queued only', 'src/server.js', "WHERE status = 'queued' AND (device_id IS NULL OR device_id = ?) AND expires_at >= ?",
     "WHERE status IN ('queued','delivered') AND (device_id IS NULL OR device_id = ?) AND expires_at >= ?"),
    ('v14 R-S4 write push not counted', 'src/server.js', "db.run('INSERT INTO push_log(device_id, at) VALUES(?, ?)', dev.id, t0);", ''),
    ('v14 R-S4 token in push log', 'src/server.js', 'dev: String(dev.id).slice(0, 8), why,', 'dev: String(dev.id).slice(0, 8), token, why,'),
    ('v14 R-S7 last_push_at stamp', 'src/server.js', "if (r.sent) db.run('UPDATE devices SET last_push_at = ? WHERE id = ?', t0, dev.id);", ''),
    ('v14 R-S7 last_fetch_at stamp', 'src/commands.js', "db.run('UPDATE devices SET last_fetch_at = ? WHERE id = ?', now, dev.id);", ''),
    ('v14 R-S6 late ack off', 'src/commands.js', 'if (lateAckable(r) && (status', 'if (false && lateAckable(r) && (status'),
    ('v14 R-S6 late ack on any final', 'src/commands.js',
     "const lateAckable = (r) => r.status === 'expired' || (r.status === 'rejected' && LATE_ACK_REASONS.has(r.reason));", 'const lateAckable = (r) => true;'),
    ('v14 R-S6 late-ack reason', 'src/commands.js', "(reason ? reason + ' ' : '') + 'late-ack'", 'reason'),
    ('v14 R-S6 no-ack wording', 'src/tools.js', "const statusText = (c) => (c.status === 'expired' && c.reason === 'no-ack' ? NO_ACK_TEXT : STATUS[c.status] || c.status);",
     'const statusText = (c) => STATUS[c.status] || c.status;'),
    ('v14 R-S7 unanswered push', 'src/tools.js', 'now - d.last_push_at > STALE.pushAnswerMs', 'now - d.last_push_at > Infinity'),
    ('v14 R-S7 7 h threshold', 'src/tools.js', 'pushMin: 7 * 60,', 'pushMin: 15,'),
    ('v14 R-S7 45 min threshold', 'src/tools.js', 'pollMin: 45,', 'pollMin: 15,'),
    ('v14 R-S7 minutesSinceContact', 'src/tools.js', 'r.minutesSinceContact = dv.minutesSinceContact;', ''),
    ('v14 R-S8 watchdog exit code', 'src/watchdog.js', 'const EXIT_CODE = 70;', 'const EXIT_CODE = 1;'),
    ('v14 R-S8 watchdog wired in main', 'src/server.js', "require('./watchdog').start({ lagMs:", "({ start() {} }).start({ lagMs:"),
    ('v14 R-S8 watchdog backstop', 'src/watchdog.js', "process.kill(process.pid, 'SIGKILL');", 'void 0;'),
    ('v14 R-S8 livez loopback only', 'src/server.js', 'LOOPBACK.has(req.socket.remoteAddress)', 'true'),
    ('v14 R-S8 livez DB query', 'src/server.js', """try { ok = !!db.get("SELECT v FROM meta WHERE k = 'schema'"); }""", 'try { ok = true; }'),
    ('v14 R-S8 livez quiet', 'src/server.js', 'ctx.quiet = ok;', 'ctx.quiet = false;'),
    ('v14 R-S8 HEALTHCHECK timeout', 'Dockerfile', '--timeout=3s', '--timeout=5s'),
    ('v14 R-N5 retention commands', 'src/commands.js', 'now - KEEP_FINAL_MS).changes);', 'now - 100 * KEEP_FINAL_MS).changes);'),
    ('v14 R-N5 retention write counts', 'src/commands.js', 'const KEEP_WRITE_DAYS = 7;', 'const KEEP_WRITE_DAYS = 70;'),
    ('v14 R-N5 retention in tick', 'src/server.js', "['retention', () => C.retention(db, now)]", "['retention', () => ({})]"),
    ('v14 R-N10 unknown zone accepted', 'src/mirror.js', 'return F.knownZone(z) || ZONE_SHAPE.test(z);', 'return F.knownZone(z);'),
    ('v14 R-N10 malformed zone refused', 'src/mirror.js', r"const ZONE_SHAPE = /^[A-Za-z][A-Za-z0-9_+-]*(\/[A-Za-z][A-Za-z0-9_+-]*){0,2}$/;",
     'const ZONE_SHAPE = /^.+$/;'),
    ('v14 R-N10 default-zone formatting', 'src/format.js', 'const fmtZone = (z) => (knownZone(z) ? z : DEFAULT_TZ);', 'const fmtZone = (z) => z;'),
    ('v14 R-N10 zone note', 'src/tools.js', "return zone && !F.knownZone(zone) ? `The phone reports", "return false ? `The phone reports"),
    # ---- v1.5 Q1 fixes (lane S5) ----
    # v1.5.1 (S6): retargeted to slotTaken's active count (an offline device of the caller's own principal yields)
    ('v15 F12 offline yields', 'src/devices.js', 'FROM devices d WHERE ${ACTIVE}\n', 'FROM devices d WHERE ${LIVE}\n'),
    ('v15 F3 carry-over on reclaim', 'src/devices.js', 'if (row) {\n      db.run(`INSERT OR REPLACE INTO agent_confirm', 'if (false) {\n      db.run(`INSERT OR REPLACE INTO agent_confirm'),
    ('v15 F3 unconfirmed cap', 'src/agentlevel.js', "if (!rec || !(rec.confirmed_at > 0)) return stricter(serverLevel, 'edit_own');",
     'if (!rec || !(rec.confirmed_at > 0)) return serverLevel;'),
    ('v15 F3 confirmed cap', 'src/agentlevel.js', 'return stricter(serverLevel, rec.level);', 'return serverLevel;'),
    ('v15 F3 removed = null', 'src/agentlevel.js', 'if (rec && rec.revoked) return null;', ''),
    ('v15 F3 table of the offline phone', 'src/agentlevel.js', 'const dev = liveDevice(db);', "const dev = require('./mirror').activeDevice(db);"),
    ('v15 F3 setLevel keeps removal', 'src/agentlevel.js', "kind === 'level' ? { level, revoked: cur ? cur.revoked : 0 }", "kind === 'level' ? { level, revoked: 0 }"),
    ('v15 F3 setup key clears removal', 'src/agentlevel.js', '      : { level, revoked: 0 };', '      : { level, revoked: cur ? cur.revoked : 0 };'),
    ('v15 F3 level event', 'src/server.js', "AL.record(db, dev.id, name, 'level', b.level, now);", ''),
    ('v15 F3 revoke event', 'src/server.js', "AL.record(db, dev.id, name, 'revoke', null, now);", ''),
    ('v15 F3 setup-key event', 'src/server.js', "if (row && row.expires_at > now) AL.record(db, dev.id, name, 'setup-key', a.level, now);", ''),
    ('v15 F3 expired reveal records nothing', 'src/server.js', "if (row && row.expires_at > now) AL.record(", 'if (row) AL.record('),
    ('v15 F3 tools see the effective level', 'src/tools.js', 'ctx.agent = ctx.lv.agent; }', '}'),
    ('v15 F3 mailbox keeps the server level', 'src/tools.js', 'C.queue(db, ctx.principal || agent, change', 'C.queue(db, agent, change'),
    ('v15 F3 forbidden:revoked', 'src/tools.js', "if (lv.capped && lv.state === 'revoked') return fail('forbidden:revoked', AL.levelNote(lv));", ''),
    ('v15 F3 cap refusal note', 'src/tools.js', ": agent.level === 'edit_own' && lv.capped ? AL.capRefusal(lv)", ': false ? AL.capRefusal(lv)'),
    ('v15 F3 levelNote in alarms_list', 'src/tools.js', '...(lv.capped ? { serverLevel: lv.server, levelNote: AL.levelNote(lv) } : {})', '...({})'),
    ('v15 F3 canChange why', 'src/guard.js', "canChangeNote: agent.levelWhy || 'level edit_own: only alarms you made'", "canChangeNote: 'level edit_own: only alarms you made'"),
    ('v15 F8 undone status', 'src/tools.js', "if (undo) { r.status = 'undone on the phone';", "if (false) { r.status = 'undone on the phone';"),
    ('v15 F8 APPLIED undo only', 'src/tools.js', "c.action === 'UNDO' && c.status === 'APPLIED' && ids.has(c.requestId)", "c.action === 'UNDO' && ids.has(c.requestId)"),
    ('v15 F8 undoneAt', 'src/tools.js', 'r.undoneAt = F.instant(undo.at, m.state.zone);', ''),
    ('v15 F9 gate off', 'src/server.js', 'if (!pushAllowed(dev.id, t0)) {', 'if (false) {'),
    ('v15 F9 20 s follow-up (shorter)', 'src/server.js', 'followUpMs: 20e3,', 'followUpMs: 0,'),
    ('v15 F9 20 s follow-up (longer)', 'src/server.js', 'followUpMs: 20e3,', 'followUpMs: 25e3,'),
    ('v15 F9 one follow-up only', 'src/server.js', 'maxSinceFetch: 2 }', 'maxSinceFetch: 3 }'),
    ('v15 F9 fetch resets the gate', 'src/commands.js', "db.run('UPDATE devices SET push_since_fetch = 0 WHERE id = ?', dev.id);", ''),
    ('v15 F9 attempt reserved', 'src/server.js', "db.run('UPDATE devices SET push_since_fetch = push_since_fetch + 1, push_attempt_at = ? WHERE id = ?', t0, dev.id);", ''),
    ('v15 F9 sweep obeys the gate', 'src/server.js', 'if (!pushAllowed(dev.id, Date.now())) return 0;', ''),
    ('v15 F9 real attempts only', 'src/server.js', 'if (attempt) { // v1.5 F9', 'if (true) { // v1.5 F9'),
    ('v15 F9 new token reopens the gate', 'src/server.js', "if (!was || was.t !== t) db.run('UPDATE devices SET push_since_fetch = 0 WHERE id = ?', dev.id);", ''),
    ('v15 F9 same token keeps the gate', 'src/server.js', 'if (!was || was.t !== t) db.run(', 'if (true) db.run('),
    # v1.5.2 (S7): beforeAfter() now builds the suffixes one by one; the mutation still drops the on/off part
    ('v15 F6 on/off shown', 'src/tools.js', '    sb += onOff(c.before); sa += onOff(c.after);\n', ''),
    ('v15 F6 only when it flipped', 'src/tools.js', "&& c.before.enabled !== c.after.enabled) {", ") {"),
    ('v15 wording W', 'src/tools.js', 'The user gets a notification for every change you make, most with Undo.', 'The user gets a notification with Undo for every change you make.'),
    ('v15 wording device note', 'src/tools.js', "Agent access (Wakelu Link).' };", "Agent access.' };"),
    ('v15 wording view refusal', 'src/tools.js', '(Settings → Agent access (Wakelu Link) → Connected agents).', '(Settings → Agent access → Connected agents).'),
    ('v15 wording rules Undo', 'src/guard.js', '(the user gets a notification, most with Undo)', '(the user gets Undo)'),
    # ---- v1.5.1 (lane S6) ----
    ('v151 stale 72 h → 71 h', 'src/devices.js', 'const STALE_DEVICE_MS = 72 * 3600e3;', 'const STALE_DEVICE_MS = 71 * 3600e3;'),
    ('v151 stale 72 h → 73 h', 'src/devices.js', 'const STALE_DEVICE_MS = 72 * 3600e3;', 'const STALE_DEVICE_MS = 73 * 3600e3;'),
    ('v151 stale <= → <', 'src/devices.js', 'AND COALESCE(last_seen_at, created_at) <= ?`;', 'AND COALESCE(last_seen_at, created_at) < ?`;'),
    ('v151 stale created_at fallback', 'src/devices.js', 'AND COALESCE(last_seen_at, created_at) <= ?`;', 'AND last_seen_at <= ?`;'),
    ('v151 stale step in tick', 'src/server.js', ", ['stale', () => expireDevices(now)]]", ']'),
    ('v151 TOCTOU re-check', 'src/devices.js', 'FROM devices WHERE id = ? AND ${STALE}`, d.id, cut);', 'FROM devices WHERE id = ?`, d.id);'),
    ('v151 expiry = linkOff', 'src/devices.js', 'rejected: linkOff(db, d.id, now) });',
     """rejected: (db.run("UPDATE devices SET status = 'offline' WHERE id = ?", d.id), 0) });"""),
    ('v151 linkOff settles commands', 'src/devices.js', '  return C.linkOff(db, devId, now);\n}', '  return 0;\n}'),
    ('v151 linkOff clears the token', 'src/devices.js', """db.run("UPDATE devices SET status = 'offline', push_token = NULL WHERE id = ?", devId);""",
     """db.run("UPDATE devices SET status = 'offline' WHERE id = ?", devId);"""),
    ('v151 linkOff deletes the mirror', 'src/devices.js', "  db.run('DELETE FROM mirror WHERE device_id = ?', devId);", ''),
    ('v151 offline route reuses linkOff', 'src/server.js', 'const n = devices.linkOff(db, dev.id, now);',
     """db.run("UPDATE devices SET status = 'offline' WHERE id = ?", dev.id); db.run('DELETE FROM mirror WHERE device_id = ?', dev.id); const n = C.linkOff(db, dev.id, now);"""),
    ('v151 expiry log line', 'src/server.js', "log({ t: new Date().toISOString(), evt: 'device-expired',", "void ({ t: new Date().toISOString(), evt: 'device-expired',"),
    ('v151 expiry log short id', 'src/server.js', "evt: 'device-expired', dev: String(e.id).slice(0, 8),", "evt: 'device-expired', dev: e.id,"),
    ('v151 revoked note wording', 'src/agentlevel.js',
     '(forbidden:revoked). Getting it back needs a new agent key from whoever runs the Link server, and then the user copying your new setup key on the phone (${WHERE}).',
     '(forbidden:revoked) until he copies a new setup key for you there (${WHERE}).'),
    ('v151 R2-2 header bound to principal', 'src/devices.js', 'const row = valid && valid.principal === principal.name ? valid : null;', 'const row = valid;'),
    ('v151 R2-2 foreign offline blocks', 'src/devices.js', 'return active > 0 || foreign > 0;', 'return active > 0;'),
    ('v151 R2-2 window overrides', 'src/devices.js', 'if (!windowOpen && slotTaken(db, principal))', 'if (slotTaken(db, principal))'),
    ('v151 R2-2(3) stash device match', 'bin/wakelu-admin', "if (d.id !== o.device) throw new Error(", 'if (false) throw new Error('),
    ('v151 R2-2(3) stash --device required', 'bin/wakelu-admin', "|| o.device === undefined) {", ') {'),
    ('v151 R2-2(3) stash prints the full id', 'bin/wakelu-admin', 'const devLine = (d) => `${d.id} (status', 'const devLine = (d) => `${d.id.slice(0, 4)} (status'),
    ('v151 R2-2(3) stash help', 'bin/wakelu-admin', '  stash-setup-key N --device ID\n', '  stash-setup-key N\n'),
    ('v151 R2-2(4) previous field', 'src/devices.js', "const prev = row && row.status === 'replaced' ? { previous: 'replaced' } : {};", 'const prev = {};'),
    ('v151 R2-2(4) previous only over a replaced key', 'src/devices.js', "const prev = row && row.status === 'replaced' ?", 'const prev = true ?'),
    ('v151 R2-4 never-uploaded yields', 'src/devices.js', 'AND NOT (d.principal = ? AND ${NEVER_UPLOADED})', 'AND NOT (d.principal = ? AND 0)'),
    ('v151 R2-4 same principal only', 'src/devices.js', 'AND NOT (d.principal = ? AND ${NEVER_UPLOADED})', 'AND NOT ((d.principal = ? OR 1) AND ${NEVER_UPLOADED})'),
    ('v151 R2-4 upload stamp', 'src/server.js', "db.run('UPDATE devices SET first_upload_at = ? WHERE id = ? AND first_upload_at IS NULL', now, dev.id);", ''),
    ('v151 R2-4 mirror row counts', 'src/devices.js', "'d.first_upload_at IS NULL AND NOT EXISTS (SELECT 1 FROM mirror m WHERE m.device_id = d.id)'", "'d.first_upload_at IS NULL'"),
    ('v151 R2-4 migration backfill', 'src/db.js', 'UPDATE devices SET first_upload_at = COALESCE((SELECT received_at FROM mirror WHERE mirror.device_id = devices.id), created_at);', 'SELECT 1;'),
    ('v151 R2-6 release on failure', 'src/server.js', 'if (attempt && !r.sent && !r.unregistered) releasePush(dev.id);', ''),
    ('v151 R2-6 keep on UNREGISTERED', 'src/server.js', 'if (attempt && !r.sent && !r.unregistered) releasePush', 'if (attempt && !r.sent) releasePush'),
    ('v151 R2-6 keep on sent', 'src/server.js', 'if (attempt && !r.sent && !r.unregistered) releasePush', 'if (attempt && !r.unregistered) releasePush'),
    ('v151 R2-6 never below 0', 'src/server.js', 'SET push_since_fetch = MAX(push_since_fetch - 1, 0) WHERE id = ?', 'SET push_since_fetch = push_since_fetch - 1 WHERE id = ?'),
    ('v151 R2-6 release on throw', 'src/server.js', 'catch (e) { if (attempt) releasePush(dev.id); throw e; }', 'catch (e) { throw e; }'),
    ('v151 constant-time key match for the copy', 'src/devices.js', 'const valid = deviceIfValid(db, header);',
     "const valid = db.get('SELECT * FROM devices WHERE id = ?', String(header || '').split('.')[0]) || null;"),
    # ---- v1.5.2 (lane S7) ----
    ('v152 F9 collapse_key back', 'src/fcm.js', "const ANDROID = { priority: 'HIGH', ttl: '43200s' };",
     "const ANDROID = { priority: 'HIGH', ttl: '43200s', collapse_key: 'sync' };"),
    ('v152 N2 as-sent spelling', 'src/tools.js', 'const c = echoed || C.findByRequest(ctx.db, name, rid);', 'const c = echoed;'),
    ('v152 N2 echoed spelling', 'src/tools.js', 'const c = echoed || C.findByRequest(ctx.db, name, rid);',
     'const c = C.findByRequest(ctx.db, name, rid);'),
    ('v152 N2 echoed first', 'src/tools.js', 'const c = echoed || C.findByRequest(ctx.db, name, rid);',
     'const c = C.findByRequest(ctx.db, name, rid) || echoed;'),
    # two independent defences (the prefix check and agent = ?) each keep another agent's request out; removing one alone is
    # an equivalent mutant (stored ids always start with "<owner>:"), so this removes both
    ('v152 N2 own requests only', 'src/tools.js',
     "const echoed = rid.startsWith(name + ':') ? C.rowOut(ctx.db.get('SELECT * FROM commands WHERE agent = ? AND request_id = ?', name, rid)) : null;",
     "const echoed = C.rowOut(ctx.db.get('SELECT * FROM commands WHERE request_id = ?', rid));"),
    ('v152 N2 help text', 'src/tools.js', " Pass the requestId you sent with the write, or the one its result echoed.',", "',"),
    ('v152 N7 pause shown', 'src/tools.js', 'if (pausedOf(c.before) !== pausedOf(c.after)) { sb += pauseText(c.before); sa += pauseText(c.after); }', ''),
    ('v152 N7 pause date text', 'src/tools.js', '` (paused until ${pausedOf(a)})`', "' (paused)'"),
    ('v152 N7 skip shown', 'src/tools.js',
     'if (skipOf(c.before, c.at) !== skipOf(c.after, c.at)) { sb += skipText(c.before, c.at, zone); sa += skipText(c.after, c.at, zone); }', ''),
    ('v152 N7 stale skip ignored', 'src/tools.js', 't > (Number(at) || 0)', 't > 0'),
    ('v152 N7 skipRingAt first', 'src/tools.js', '[a.skipRingAt, a.skipOccurrence].map(Number)', '[a.skipOccurrence].map(Number)'),
    ('v152 N7 phone zone', 'src/tools.js', 'const [before, after] = beforeAfter(c, zone);', 'const [before, after] = beforeAfter(c);'),
]

def sha(p): return hashlib.sha256(p.read_bytes()).hexdigest()

def run():
    t = time.time()
    r = subprocess.run(['node', '--test', *sorted(str(p) for p in (ROOT / 'test').glob('*.test.js'))], cwd=ROOT,
                       capture_output=True, text=True, timeout=900)
    out = r.stdout + r.stderr
    tot = re.search(r'ℹ tests (\d+)', out); fail = re.search(r'ℹ fail (\d+)', out)
    tops = [ln[2:].rsplit(' (', 1)[0] for ln in out.splitlines() if ln.startswith('✖ ') and not ln.startswith('✖ failing tests')]
    return int(tot.group(1)) if tot else -1, int(fail.group(1)) if fail else -1, sorted(set(tops)), time.time() - t

INFLIGHT = ROOT / 'test' / '.mutate-inflight'; INFLIGHT_ORIG = ROOT / 'test' / '.mutate-inflight.orig'
if INFLIGHT.exists():  # a previous run died mid-mutation: put the original back first
    rel0 = INFLIGHT.read_text().strip(); (ROOT / rel0).write_bytes(INFLIGHT_ORIG.read_bytes())
    INFLIGHT.unlink(); INFLIGHT_ORIG.unlink()
    print(f'(restored {rel0} left mutated by an interrupted run, sha256 {sha(ROOT / rel0)[:12]})\n', flush=True)
args = sys.argv[1:]; start = 1
if args[:1] == ['--from']: start = int(args[1]); args = args[2:]
want = set(args)
for idx, (name, rel, old, new) in enumerate(M, 1):
    if idx < start: continue
    if want and name not in want: continue
    f = ROOT / rel; orig = f.read_bytes(); h0 = sha(f); s = orig.decode()
    n = s.count(old)
    if n != 1:
        print(f'## {name}\n  SKIPPED: pattern found {n}x in {rel}\n'); continue
    INFLIGHT_ORIG.write_bytes(orig); INFLIGHT.write_text(rel)
    f.write_text(s.replace(old, new))
    try:
        tot, fl, tops, dt = run()
    finally:
        f.write_bytes(orig)
        INFLIGHT.unlink(); INFLIGHT_ORIG.unlink()
    assert sha(f) == h0, f'restore failed for {rel}'
    print(f'## {name}  ({rel})\n  tests {tot}, failing {fl}, {dt:.1f}s; restored sha256 {h0[:12]}')
    for t in tops: print('  ✖ ' + t)
    print(flush=True)
