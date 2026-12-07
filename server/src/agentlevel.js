'use strict';
// v1.5 (lane S5) F3: an agent's EFFECTIVE level, computed exactly as the phone computes it, so the server never promises
// what the phone will refuse. The phone's rule (read-only here):
//   AgentTable.effective — AgentTable.kt:28-33
//     locally removed (revoked)       -> null: every write refused "forbidden:revoked" (SyncPlan.kt:179)
//     not confirmed on this phone     -> min(server level, edit_own)
//     confirmed                       -> min(server level, phone level)            (view < edit_own < full)
//   applied to every command in SyncPlan.gate (SyncPlan.kt:178-181) before AgentPolicy.decide (AgentPolicy.kt:46-60).
// The phone does NOT upload its agent table (no wire field carries it). The server derives it, per device, from the
// phone's own Connected-agents calls — the only events that change that table (LinkSettingsActivity.kt:268-312,
// AgentTable.kt:38-49):
//   POST /v1/phone/agents/<n>/level 200     -> AgentTable.setLevel         confirmed at that level; a removal stays
//   POST /v1/phone/agents/<n>/revoke 200    -> AgentTable.revoke           removed; level kept (none yet: view)
//   GET  /v1/phone/agents/<n>/setup-key 200 -> AgentTable.confirmOnSetupKey confirmed at the server's level; removal cleared
// A keyless register that carried the valid key of an earlier device (the same phone install, which keeps its table)
// copies that device's rows (devices.register). Known divergences are listed in server.md (S5).
const { liveDevice } = require('./devices');

const RANK = { view: 0, edit_own: 1, full: 2 };
/** AgentTable.stricter: the lower of two levels. */
const stricter = (a, b) => ((RANK[a] ?? 0) <= (RANK[b] ?? 0) ? a : b);
const WHERE = 'Wakelu → Settings → Agent access (Wakelu Link) → Connected agents';

/** AgentTable.effective(rec, server): null = removed on the phone. rec = this device's agent_confirm row (or null). */
function effective(serverLevel, rec) {
  if (rec && rec.revoked) return null;
  if (!rec || !(rec.confirmed_at > 0)) return stricter(serverLevel, 'edit_own');
  return stricter(serverLevel, rec.level);
}

/** Record one confirmation event for (device, agent). kind: 'level' | 'revoke' | 'setup-key'. Call inside the route's tx. */
function record(db, deviceId, agent, kind, level, now = Date.now()) {
  const cur = db.get('SELECT level, revoked FROM agent_confirm WHERE device_id = ? AND agent = ?', deviceId, agent);
  const row = kind === 'level' ? { level, revoked: cur ? cur.revoked : 0 }
    : kind === 'revoke' ? { level: cur ? cur.level : 'view', revoked: 1 }
      : { level, revoked: 0 };
  db.run(`INSERT INTO agent_confirm(device_id, agent, level, revoked, confirmed_at) VALUES(?,?,?,?,?)
          ON CONFLICT(device_id, agent) DO UPDATE SET level = excluded.level, revoked = excluded.revoked,
          confirmed_at = excluded.confirmed_at`, deviceId, agent, row.level, row.revoked, now);
}

/**
 * The calling agent as the phone will treat it. The table that applies is the linked phone's (active, or Link-off =
 * offline: it resumes with the same table); with no such device a new phone starts unconfirmed.
 * Returns {server, effective (null = removed), state: 'confirmed'|'unconfirmed'|'revoked', capped, agent}, where agent =
 * the principal with level = the effective level (view when removed) and, only when capped, levelWhy (canChange's note).
 */
function levelInfo(db, p) {
  const dev = liveDevice(db);
  const rec = dev ? db.get('SELECT level, revoked, confirmed_at FROM agent_confirm WHERE device_id = ? AND agent = ?', dev.id, p.name) : null;
  const eff = effective(p.level, rec);
  const state = rec && rec.revoked ? 'revoked' : rec && rec.confirmed_at > 0 ? 'confirmed' : 'unconfirmed';
  const capped = eff !== p.level;
  const agent = { ...p, level: eff || 'view' };
  if (capped) {
    agent.levelWhy = state === 'revoked' ? 'The user removed your access on the phone'
      : state === 'unconfirmed' ? 'level edit_own until the user confirms your level on the phone: only alarms you made'
        : eff === 'view' ? 'The user set view (read only) for you on the phone' : 'The user set edit_own for you on the phone: only alarms you made';
  }
  return { server: p.level, effective: eff, state, capped, agent };
}

/** The longer explanation for alarms_list (levelNote) and for refusals; undefined when the phone does not cap the agent. */
function levelNote(lv) {
  if (!lv.capped) return undefined;
  if (lv.state === 'revoked') {
    // v1.5.1 (lane S6): a phone "Remove" also revokes the principal (server.js revoke route → auth 403 revoked), so a key
    // copy alone can't restore it: the server admin issues a new agent key first.
    return `The user removed your access on the phone: it refuses every change from you (forbidden:revoked). Getting it back needs a new agent key from whoever runs the Link server, and then the user copying your new setup key on the phone (${WHERE}).`;
  }
  if (lv.state === 'unconfirmed') {
    return `Your server level is ${lv.server}, but the user has not confirmed it on the phone yet, so the phone holds you to edit_own: you can add alarms and change only the ones you made (no days off). The user has to confirm your level on the phone: ${WHERE}.`;
  }
  return `Your server level is ${lv.server}, but the user set ${lv.effective} for you on the phone, and the phone's setting wins. Only the user can raise it there: ${WHERE}.`;
}

/** The submit refusal text for forbidden:level when the phone's cap (not the server level) is what refuses. */
function capRefusal(lv) {
  if (lv.state === 'unconfirmed') {
    return `The user has not confirmed your level on the phone yet, so the phone holds you to edit_own: you can add alarms and change only the ones you made (no days off). The user has to confirm your level on the phone: ${WHERE}.`;
  }
  return `The user set your level to ${lv.effective} on the phone: you can add alarms and change only the ones you made (no days off). Only the user can raise it there: ${WHERE}.`;
}

module.exports = { effective, record, levelInfo, levelNote, capRefusal, stricter, WHERE };
