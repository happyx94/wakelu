'use strict';
// PROTOCOL v1.3 S3 §5: (a) levels + (b) the phone's guard rail, row by row against the CURRENT code
// (ExternalCheck.kt 37e81468 (final 0.2; was 6153c115): guarded / riskyEdit / fewerSnoozes; ExternalRun.kt fffb4aa4: guardReason, setEnabled,
// skipNext, pause, delete; ExternalDaysOff.kt 4080fe1b: every outside add guarded), plus the level matrix and canChange.
const test = require('node:test');
const assert = require('node:assert/strict');
const { precheck, canChange, riskyEdit, fewerSnoozes, RULES_TEXT } = require('../src/guard');

const G_ON = 'aaaaaaaa-0000-4000-8000-000000000001';
const G_OFF = 'aaaaaaaa-0000-4000-8000-000000000002';
// A full mirror alarm (v1.3 Link JSON), 6:30 weekdays, in the enabled group.
const base = { hour: 6, minute: 30, days: 31, date: null, enabled: true, label: 'Work', groupUuid: G_ON, series: null,
  skipDaysOff: true, skipOccurrence: 0, skipRingAt: 0, pausedUntil: null, sound: 'builtin:chime', volume: 80, vibrate: true,
  vibrationPattern: 0, snoozeMin: 10, snoozeMax: 3, gradualSec: 30, wakeCheckMin: 5, sunriseMin: 0 };
const userAlarm = { ...base, uuid: 'L', createdBy: 'user', updatedBy: 'user' };
const theirs = { ...base, uuid: 'T', createdBy: 'agent:claude-code', updatedBy: 'agent:claude-code', updatedAt: 1 };
const mine = { ...base, uuid: 'M', createdBy: 'agent:aide', updatedBy: 'agent:aide', updatedAt: 1 };
const mineUserEdited = { ...base, uuid: 'ML', createdBy: 'agent:aide', updatedBy: 'user' };
const full = { name: 'aide', level: 'full' };
const own = { name: 'aide', level: 'edit_own' };
const view = { name: 'aide', level: 'view' };
const A = 'allow', N = 'needs_approval', X = 'forbidden';
const edit = (patch) => ({ type: 'edit', uuid: 'x', patch });

// §5 (b): [label, change, expected on a guarded alarm]. Run on the user's alarm (guard:user-alarm), another agent's alarm
// (guard:not-own) and the caller's own alarm that the user edited (guard:user-alarm); the agent's own unedited alarm allows.
const GUARD_ROWS = [
  ['delete', { type: 'delete' }, N],
  ['set_enabled false (on)', { type: 'set_enabled', enabled: false }, N],
  ['skip_next', { type: 'skip_next' }, N],
  ['pause_until <date>', { type: 'pause_until', until: '2026-11-20' }, N],
  ['edit hour changed', edit({ hour: 7 }), N],
  ['edit hour same value', edit({ hour: 6 }), A],
  ['edit minute changed', edit({ minute: 15 }), N],
  ['edit days changed', edit({ days: ['mon', 'tue'] }), N],
  ['edit days same set (names vs bitmask)', edit({ days: ['fri', 'mon', 'tue', 'wed', 'thu'] }), A],
  ['edit days → one-off', edit({ days: [] }), N],
  ['edit date set', edit({ date: '2026-12-01', days: [] }), N],
  ['edit series added', edit({ series: { style: 'repeat', intervalMin: 5, count: 3 } }), N],
  ['edit series null (unchanged)', edit({ series: null }), A],
  ['edit skipDaysOff changed', edit({ skipDaysOff: false }), N],
  ['edit skipDaysOff same', edit({ skipDaysOff: true }), A],
  ['edit volume lowered', edit({ volume: 50 }), N],
  ['edit volume raised', edit({ volume: 90 }), A],
  ['edit volume same', edit({ volume: 80 }), A],
  ['edit vibration off', edit({ vibrate: false }), N],
  ['edit vibration on (already on)', edit({ vibrate: true }), A],
  ['edit gradualSec raised', edit({ gradualSec: 60 }), N],
  ['edit gradualSec lowered', edit({ gradualSec: 0 }), A],
  ['edit wake-up check off', edit({ wakeCheckMin: 0 }), N],
  ['edit wake-up check lengthened', edit({ wakeCheckMin: 10 }), N],
  ['edit wake-up check shortened', edit({ wakeCheckMin: 3 }), A],
  ['edit snooze off (10 → 0)', edit({ snoozeMin: 0 }), N],
  ['edit snooze longer (10 → 15)', edit({ snoozeMin: 15 }), N],
  ['edit snooze shorter (10 → 5)', edit({ snoozeMin: 5 }), A],
  ['edit snooze same', edit({ snoozeMin: 10 }), A],
  ['edit fewer snoozes (3 → 1)', edit({ snoozeMax: 1 }), N],
  ['edit more snoozes (3 → 5)', edit({ snoozeMax: 5 }), A],
  ['edit unlimited snoozes (3 → -1)', edit({ snoozeMax: -1 }), A],
  ['edit sound changed (builtin → builtin)', edit({ sound: 'builtin:bells' }), N],
  ['edit sound → default tone', edit({ sound: '' }), N],
  ['edit sound same', edit({ sound: 'builtin:chime' }), A],
  ['edit move into another (enabled) group', edit({ groupUuid: 'bbbbbbbb-0000-4000-8000-000000000003' }), N],
  ['edit move into a switched-off group', edit({ groupUuid: G_OFF }), N],
  ['edit move out of its group', edit({ groupUuid: '' }), N],
  ['edit same group, other case', edit({ groupUuid: G_ON.toUpperCase() }), A],
  ['edit label', edit({ label: 'Office' }), A],
  ['edit sunrise', edit({ sunriseMin: 15 }), A],
  ['edit label + hour (one risky key is enough)', edit({ label: 'x', hour: 9 }), N],
  ['edit label + sound (sound is risky now)', edit({ label: 'x', sound: 'builtin:bells' }), N],
  ['set_enabled true', { type: 'set_enabled', enabled: true }, A],
  ['cancel_skip', { type: 'cancel_skip' }, A],
  ['pause_until null (resume)', { type: 'pause_until', until: null }, A],
];

for (const [who, alarm, reason] of [['The user\'s alarm', userAlarm, 'guard:user-alarm'], ['another agent\'s alarm', theirs, 'guard:not-own'],
  ['own alarm the user edited (updatedBy user)', mineUserEdited, 'guard:user-alarm']]) {
  test(`§5 (b) guard rail — ${who} (${reason}), level full`, async (t) => {
    for (const [label, change, want] of GUARD_ROWS) {
      await t.test(label, () => {
        const r = precheck(full, change, alarm);
        assert.equal(r.decision, want);
        if (want === N) assert.equal(r.reason, reason);
      });
    }
  });
}

test('§5 (b) own unedited alarm: never guarded (full and edit_own)', async (t) => {
  for (const [label, change] of GUARD_ROWS) {
    await t.test(label, () => {
      assert.equal(precheck(full, change, mine).decision, A);
      assert.equal(precheck(own, change, mine).decision, A);
    });
  }
});

test('§5 (b) edit_own on its own alarm the user edited: level passes, guard asks', () => {
  assert.equal(precheck(own, { type: 'delete' }, mineUserEdited).decision, N);
  assert.equal(precheck(own, edit({ label: 'x' }), mineUserEdited).decision, A);
  assert.equal(precheck(own, edit({ volume: 10 }), mineUserEdited).reason, 'guard:user-alarm');
});

test('§5 (b) edge rows', async (t) => {
  const OTHER_ROWS = [
    ['off when already off → allow (noop on the phone)', { type: 'set_enabled', enabled: false }, { ...userAlarm, enabled: false }, A],
    ['series interval changed', edit({ series: { style: 'repeat', intervalMin: 10, count: 3 } }), { ...userAlarm, series: { style: 'repeat', intervalMin: 5, count: 3 } }, N],
    ['series style changed', edit({ series: { style: 'hourly', intervalMin: 60, count: 3 } }), { ...userAlarm, series: { style: 'repeat', intervalMin: 60, count: 3 } }, N],
    ['series same', edit({ series: { style: 'repeat', intervalMin: 5, count: 3 } }), { ...userAlarm, series: { style: 'repeat', intervalMin: 5, count: 3 } }, A],
    ['series cleared', edit({ series: null }), { ...userAlarm, series: { style: 'repeat', intervalMin: 5, count: 3 } }, N],
    ['date cleared', edit({ date: null }), { ...userAlarm, days: 0, date: '2026-12-01' }, N],
    ['date same', edit({ date: '2026-12-01' }), { ...userAlarm, days: 0, date: '2026-12-01' }, A],
    ['wake-up check turned on (0 → 5)', edit({ wakeCheckMin: 5 }), { ...userAlarm, wakeCheckMin: 0 }, A],
    ['snooze turned on (0 → 5) counts as longer (phone: a.snooze > b.snooze)', edit({ snoozeMin: 5 }), { ...userAlarm, snoozeMin: 0 }, N],
    ['unlimited → 10 snoozes = fewer', edit({ snoozeMax: 10 }), { ...userAlarm, snoozeMax: -1 }, N],
    ['vibration off when already off', edit({ vibrate: false }), { ...userAlarm, vibrate: false }, A],
    ['custom sound → custom (same)', edit({ sound: 'custom' }), { ...userAlarm, sound: 'custom' }, A],
    ['into a group from none', edit({ groupUuid: G_ON }), { ...userAlarm, groupUuid: '' }, N],
    ['unknown before volume → risky', edit({ volume: 100 }), { uuid: 'L', createdBy: 'user' }, N],
    ['unknown before sound → risky', edit({ sound: '' }), { uuid: 'L', createdBy: 'user' }, N],
    ['unknown before hour → risky', edit({ hour: 6 }), { uuid: 'L', createdBy: 'user' }, N],
    ['unknown before label → still not risky', edit({ label: 'x' }), { uuid: 'L', createdBy: 'user' }, A],
  ];
  for (const [label, change, alarm, want] of OTHER_ROWS) {
    await t.test(label, () => assert.equal(precheck(full, change, alarm).decision, want));
  }
  await t.test('guard reason (ExternalRun.guardReason: createdBy OR updatedBy "user")', () => {
    assert.equal(precheck(full, { type: 'delete' }, { ...base, createdBy: 'user' }).reason, 'guard:user-alarm');
    assert.equal(precheck(full, { type: 'delete' }, { ...base }).reason, 'guard:user-alarm', 'missing createdBy = user');
    assert.equal(precheck(full, { type: 'delete' }, { ...base, createdBy: 'agent:opencode', updatedBy: 'user' }).reason, 'guard:user-alarm');
    for (const by of ['restore', 'deeplink', 'app', 'other', 'agent:opencode', 'agent:aide2']) {
      assert.equal(precheck(full, { type: 'delete' }, { ...base, createdBy: by, updatedBy: by }).reason, 'guard:not-own', by);
    }
  });
  await t.test('another agent edited my alarm last: still mine (only "user" is sticky)', () => {
    assert.equal(precheck(full, { type: 'delete' }, { ...mine, updatedBy: 'agent:claude-code' }).decision, A);
  });
  await t.test('riskyEdit with an empty patch is false', () => assert.equal(riskyEdit(userAlarm, {}), false));
  await t.test('inherited patch keys are ignored (own properties only)', () => {
    const p = Object.create({ hour: 9, sound: 'builtin:x' });
    assert.equal(riskyEdit(userAlarm, p), false);
  });
  await t.test('fewerSnoozes = ExternalCheck.fewerSnoozes', () => {
    assert.deepEqual([[3, 3], [3, -1], [-1, 3], [3, 1], [1, 3], [-1, -1]].map(([b, a]) => fewerSnoozes(b, a)),
      [false, false, true, true, false, false]);
  });
});

test('§5 (b) days off: every add from an agent needs the user\'s tap; remove never', async (t) => {
  for (const [label, alarms] of [['no alarms', []], ['only own alarms', [mine]], ['alarms without skipDaysOff', [{ ...userAlarm, skipDaysOff: false }]],
    ['The user alarm skipping days off', [userAlarm]]]) {
    await t.test(`add (${label}) → approval guard:days-off`, () => {
      const r = precheck(full, { type: 'days_off_add', from: '2026-11-26', to: '2026-11-27' }, null, alarms);
      assert.equal(r.decision, N); assert.equal(r.reason, 'guard:days-off');
    });
  }
  await t.test('remove: never guarded', () => {
    assert.equal(precheck(full, { type: 'days_off_remove', from: '2026-11-26', to: '2026-11-27' }, null, [userAlarm, theirs]).decision, A);
  });
});

// §5 (a) level matrix: [change label, change, target alarm] × view / edit_own / full.
test('§5 (a) level matrix', async (t) => {
  const M = [
    ['add', { type: 'add' }, null, X, A, A],
    ['label edit own', edit({ label: 'x' }), mine, X, A, A],
    ['hour edit own', edit({ hour: 9 }), mine, X, A, A],
    ['delete own', { type: 'delete' }, mine, X, A, A],
    ['off own', { type: 'set_enabled', enabled: false }, mine, X, A, A],
    ['skip own', { type: 'skip_next' }, mine, X, A, A],
    ['pause own', { type: 'pause_until', until: '2026-12-01' }, mine, X, A, A],
    ['delete own (the user edited it)', { type: 'delete' }, mineUserEdited, X, N, N],
    ['label edit own (the user edited it)', edit({ label: 'x' }), mineUserEdited, X, A, A],
    ['label edit the user\'s', edit({ label: 'x' }), userAlarm, X, X, A],
    ['on the user\'s', { type: 'set_enabled', enabled: true }, userAlarm, X, X, A],
    ['delete the user\'s', { type: 'delete' }, userAlarm, X, X, N],
    ['sound edit the user\'s', edit({ sound: '' }), userAlarm, X, X, N],
    ['label edit another agent\'s', edit({ label: 'x' }), theirs, X, X, A],
    ['delete another agent\'s', { type: 'delete' }, theirs, X, X, N],
    ['days_off_add', { type: 'days_off_add' }, null, X, X, N],
    ['days_off_remove', { type: 'days_off_remove' }, null, X, X, A],
  ];
  for (const [label, change, alarm, wv, wo, wf] of M) {
    await t.test(label, () => {
      const rv = precheck(view, change, alarm); const ro = precheck(own, change, alarm); const rf = precheck(full, change, alarm);
      assert.deepEqual([rv.decision, ro.decision, rf.decision], [wv, wo, wf]);
      if (wv === X) assert.equal(rv.reason, 'forbidden:level');
      if (wo === X) assert.equal(ro.reason, 'forbidden:level');
    });
  }
  await t.test('unknown alarm → forbidden unknown-alarm (edit_own + full); view → forbidden:level', () => {
    assert.equal(precheck(full, { type: 'delete' }, null).reason, 'unknown-alarm');
    assert.equal(precheck(own, { type: 'delete' }, null).reason, 'unknown-alarm');
    assert.equal(precheck(view, { type: 'delete' }, null).reason, 'forbidden:level');
    assert.equal(precheck(full, { type: 'delete' }, { ...userAlarm, isTest: true }).reason, 'unknown-alarm');
  });
  await t.test('unknown change type → bad:type', () => assert.equal(precheck(full, { type: 'format_disk' }, userAlarm).reason, 'bad:type'));
});

test('canChange per alarm (calling agent)', () => {
  assert.equal(canChange(full, userAlarm).canChange, 'needs approval');
  assert.match(canChange(full, userAlarm).canChangeNote, /^The user made this alarm/);
  assert.match(canChange(full, userAlarm).canChangeNote, /any sound or group change/);
  assert.equal(canChange(full, theirs).canChange, 'needs approval');
  assert.match(canChange(full, theirs).canChangeNote, /another agent \(claude-code\)/i);
  assert.equal(canChange(full, mine).canChange, 'yes');
  assert.equal(canChange(own, mine).canChange, 'yes');
  assert.equal(canChange(full, mineUserEdited).canChange, 'needs approval');
  assert.match(canChange(full, mineUserEdited).canChangeNote, /the user edited it/);
  assert.equal(canChange(own, mineUserEdited).canChange, 'needs approval');
  assert.equal(canChange(own, userAlarm).canChange, 'no');
  assert.equal(canChange(own, theirs).canChange, 'no');
  assert.equal(canChange(view, mine).canChange, 'no');
  assert.equal(canChange(view, userAlarm).canChange, 'no');
  assert.equal(canChange({ name: 'claude-code', level: 'edit_own' }, theirs).canChange, 'yes');
});

test('RULES_TEXT names the v1.3 rules', () => {
  for (const re of [/any sound change/, /any group change/, /snooze off or longer/, /fewer snoozes/, /once the user has edited it/,
    /Adding days off always needs the user's tap/]) assert.match(RULES_TEXT, re);
});
