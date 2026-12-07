'use strict';
// PROTOCOL v1.3 (S3) §5 pre-check, computed against the mirror. The PHONE's rule is the rule and its answer always wins;
// this only gives agents a fast, accurate answer. Synced against the FINAL 0.2 app/ backup/ (sha256 prefixes, re-checked
// Nov 10 2026 by security review R-SEC4, S3 table: same answer for every agent action/field; Rules diff comment-only):
// ExternalCheck.kt 37e81468, ExternalRun.kt fffb4aa4, ExternalDaysOff.kt 4080fe1b, External.kt 978d753c, Rules.kt 58b1f12d.
//   (a) levels       — the Link layer (AgentPolicy): view = no writes; edit_own = add + changes to alarms it created
//                      (createdBy == "agent:<self>"), no days off; full = any write (still subject to (b)).
//   (b) guard rail   — the 0.2 data layer: ExternalCheck.guarded(a, by) = by != "user" && (a.createdBy != by ||
//                      a.updatedBy == "user"); ExternalRun guardReason / setEnabled / skipNext / pause / delete;
//                      ExternalCheck.riskyEdit; ExternalDaysOff.add (EVERY add from a non-user source is guarded).

const WRITE_TYPES = new Set(['add', 'edit', 'set_enabled', 'skip_next', 'cancel_skip', 'pause_until', 'delete',
  'days_off_add', 'days_off_remove']);
const DAY_NAMES = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'];

const ALLOW = Object.freeze({ decision: 'allow', reason: '' });
const forbid = (reason) => ({ decision: 'forbidden', reason });
const approval = (reason) => ({ decision: 'needs_approval', reason });

const hasOwn = (o, k) => o !== null && typeof o === 'object' && Object.hasOwn(o, k);
const createdByOf = (a) => String((hasOwn(a, 'createdBy') && a.createdBy) || 'user');
const updatedByOf = (a) => String((hasOwn(a, 'updatedBy') && a.updatedBy) || '');
/** The alarm was created by this agent (createdBy == "agent:<self>") — the level layer's "own". */
const own = (agent, a) => createdByOf(a) === 'agent:' + agent.name;
/** ExternalCheck.guarded for an agent source: not created by it, or the user edited it last (sticky ownership mark). */
const guarded = (agent, a) => !own(agent, a) || updatedByOf(a) === 'user';
/** "The user-made" = createdBy does not start with "agent:" ("user", "app:…", "deeplink", "restore"). Display only. */
const userMade = (a) => !createdByOf(a).startsWith('agent:');
/** ExternalRun.guardReason: createdBy or updatedBy "user" → guard:user-alarm; otherwise guard:not-own. */
const guardReason = (a) => (createdByOf(a) === 'user' || updatedByOf(a) === 'user' ? 'guard:user-alarm' : 'guard:not-own');

// ---- normalisers (mirror alarms: days = MON=1…SUN=64 bitmask; patches: day names)
function dayBits(d) {
  if (Array.isArray(d)) {
    return d.reduce((m, n) => { const i = DAY_NAMES.indexOf(String(n).toLowerCase().slice(0, 3)); return i < 0 ? m : m | (1 << i); }, 0);
  }
  return Number(d) || 0;
}
const dateOf = (v) => (typeof v === 'string' && v ? v : null);
const seriesKey = (s) => (s && typeof s === 'object'
  ? `${s.style === 'hourly' ? 'hourly' : 'repeat'}:${Number(s.intervalMin)}:${Number(s.count)}` : null);
const groupOf = (v) => (typeof v === 'string' ? v.toLowerCase() : '');
/** Patch carries key k (own property, not undefined). */
const has = (p, k) => hasOwn(p, k) && p[k] !== undefined;
/** The mirror's "before" lacks k (absent / undefined / null): the server can't tell, so it counts as risky. */
const unknown = (b, k) => !hasOwn(b, k) || b[k] === undefined || b[k] === null;

/** ExternalCheck.timingChanged(before, merged): hour / minute / days / date / series changed. */
function timingChanged(b, p) {
  return (has(p, 'hour') && p.hour !== b.hour) || (has(p, 'minute') && p.minute !== b.minute)
    || (has(p, 'days') && dayBits(p.days) !== dayBits(b.days))
    || (has(p, 'date') && dateOf(p.date) !== dateOf(b.date))
    || (has(p, 'series') && seriesKey(p.series) !== seriesKey(b.series));
}

/** ExternalCheck.fewerSnoozes(before, after); -1 = unlimited. */
function fewerSnoozes(before, after) {
  if (before === after) return false;
  if (after === -1) return false;
  if (before === -1) return true;
  return after < before;
}

/**
 * ExternalCheck.riskyEdit(b, merged): timing changed, skipDaysOff changed, volume lowered, vibration turned off, a longer
 * gradual ramp, the wake-up check turned off or lengthened (b.wake > 0 && (a.wake == 0 || a.wake > b.wake)), snooze
 * changed to off or longer (a.snooze != b.snooze && (a.snooze == 0 || a.snooze > b.snooze)), fewer snoozes, ANY sound
 * change, ANY group change (into, out of or between groups). Not risky: label, sunrise, shorter snooze, more snoozes,
 * louder, vibration on, shorter wake-up check. A before value the mirror lacks counts as risky when the patch sets it.
 */
function riskyEdit(b, p = {}) {
  const k = (key) => has(p, key);
  if (['hour', 'minute', 'days'].some((x) => k(x) && unknown(b, x))) return true;
  if (timingChanged(b, p)) return true;
  if (k('skipDaysOff') && (unknown(b, 'skipDaysOff') || !!p.skipDaysOff !== !!b.skipDaysOff)) return true;
  if (k('volume') && (unknown(b, 'volume') || p.volume < b.volume)) return true;
  if (k('vibrate') && p.vibrate === false && (unknown(b, 'vibrate') || b.vibrate === true)) return true;
  if (k('gradualSec') && (unknown(b, 'gradualSec') || p.gradualSec > b.gradualSec)) return true;
  if (k('wakeCheckMin')) {
    if (unknown(b, 'wakeCheckMin')) return true;
    const w = b.wakeCheckMin; const n = p.wakeCheckMin;
    if (w > 0 && (n === 0 || n > w)) return true;
  }
  if (k('snoozeMin')) {
    if (unknown(b, 'snoozeMin')) return true;
    if (p.snoozeMin !== b.snoozeMin && (p.snoozeMin === 0 || p.snoozeMin > b.snoozeMin)) return true;
  }
  if (k('snoozeMax') && (unknown(b, 'snoozeMax') || fewerSnoozes(b.snoozeMax, p.snoozeMax))) return true;
  if (k('sound') && (unknown(b, 'sound') || String(p.sound) !== String(b.sound))) return true;
  if (k('groupUuid') && (!hasOwn(b, 'groupUuid') || groupOf(p.groupUuid) !== groupOf(b.groupUuid))) return true;
  return false;
}

/** On a guarded alarm, does this change need the user's tap? (ExternalRun.run) */
function guardedChange(change, b) {
  switch (change.type) {
    case 'delete': case 'skip_next': return true;
    case 'set_enabled': return change.enabled === false && b.enabled !== false; // turning off an alarm that is on
    case 'pause_until': return change.until !== null && change.until !== undefined; // null = resume
    case 'cancel_skip': return false;
    case 'edit': return riskyEdit(b, change.patch || {});
    default: return false;
  }
}

/**
 * agent: {name, level}; change: {type, ...}; alarm: the mirror's alarm for change.uuid (or null). The 4th/5th params
 * (alarms, groups) are unused since v1.3 (days-off adds are always guarded; any group change is risky) and kept only for
 * the call shape. Returns {decision: 'allow'|'needs_approval'|'forbidden', reason}.
 */
function precheck(agent, change, alarm) {
  if (!WRITE_TYPES.has(change.type)) return forbid('bad:type');
  const lvl = agent.level;
  // (a) levels
  if (lvl !== 'edit_own' && lvl !== 'full') return forbid('forbidden:level');
  if (change.type === 'add') return ALLOW;
  if (change.type === 'days_off_add' || change.type === 'days_off_remove') {
    if (lvl !== 'full') return forbid('forbidden:level');
    // (b) ExternalDaysOff.add: every add from a non-user source needs the user's tap; remove only makes alarms ring more.
    return change.type === 'days_off_add' ? approval('guard:days-off') : ALLOW;
  }
  if (!alarm || alarm.isTest) return forbid('unknown-alarm');
  if (!own(agent, alarm) && lvl !== 'full') return forbid('forbidden:level');
  // (b) guarded = not created by this agent, or the user edited it last
  if (!guarded(agent, alarm)) return ALLOW;
  return guardedChange(change, alarm) ? approval(guardReason(alarm)) : ALLOW;
}

const RISKY_TEXT = 'time, days, date, series, skipDaysOff, any sound change, any group change, lower volume, vibration off, '
  + 'longer gradualSec, wake-up check off or longer, snooze off or longer, fewer snoozes';
const RULES_TEXT = 'On an alarm you did not make (the user\'s or another agent\'s), and on your own alarm once the user has edited it: '
  + 'label, sunrise, shorter snooze, more snoozes, louder, vibration on, shorter wake-up check, turning it on, cancelling a skip '
  + 'and resuming apply directly (the user gets a notification, most with Undo); turning it off, skipping, pausing, deleting, and edits that could make it '
  + `ring less (${RISKY_TEXT}) need the user's tap on the phone. Adding days off always needs the user's tap; removing them never does. `
  + 'Level edit_own: only alarms you made, no days off. The phone re-checks every change and its answer always wins.';

/** canChange for one alarm and the calling agent: 'yes' | 'needs approval' | 'no', plus a short note. */
function canChange(agent, alarm) {
  // v1.5 F3: agent.level is the level the phone applies; levelWhy (set only when the phone caps the agent) says why.
  if (agent.level === 'view') return { canChange: 'no', canChangeNote: agent.levelWhy || 'your level is view (read only)' };
  const mine = own(agent, alarm);
  if (!mine && agent.level !== 'full') return { canChange: 'no', canChangeNote: agent.levelWhy || 'level edit_own: only alarms you made' };
  if (!guarded(agent, alarm)) return { canChange: 'yes', canChangeNote: 'you made this alarm' };
  const by = createdByOf(alarm);
  const who = mine ? 'You made this alarm but the user edited it since'
    : by.startsWith('agent:') ? `Another agent (${by.slice(6)}) made this alarm` : 'The user made this alarm';
  return { canChange: 'needs approval',
    canChangeNote: `${who}: label, sunrise, louder, shorter snooze or wake-up check, more snoozes, turning on, cancel skip and resume apply directly; off, skip, pause, delete and ring-less edits (incl. any sound or group change) need the user's tap` };
}

module.exports = { precheck, canChange, riskyEdit, timingChanged, guardedChange, guardReason, guarded, own, userMade, dayBits,
  fewerSnoozes, RULES_TEXT, RISKY_TEXT, WRITE_TYPES };
