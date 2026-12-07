'use strict';
// PROTOCOL v1.5.2 (lane S7): F9 the FCM "sync" ping is non-collapsible (no collapse_key; FCM's collapsible budget delayed
// Q2b's pushes 27 and 28), N2 request_status finds a request by the id the agent sent AND by the id the write echoed (own
// requests only), N7 changes_recent shows a pause date / skip marker change in before / after, and the request_status
// help text. Every rule has a break-it-on-purpose mutation in test/mutate.py (server.md "S7").
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const H = require('./helpers');
const F = require('../src/format');
const { makeFcm, syncBody, validateBody, FAKE_TOKEN } = require('../src/fcm');

const GYM = '22222222-2222-4222-8222-222222222222';
const USER_ALARM = '11111111-1111-4111-8111-111111111111';
const NY = 'America/New_York';
const idOf = (ph) => ph.device.split('.')[0];
const ANDROID = { priority: 'HIGH', ttl: '43200s' };
const wallNY = (ms) => F.instant(ms, NY).phone.replace(/ \(America\/New_York\)$/, '');
const wallDefault = (ms) => F.wallText(ms, F.DEFAULT_TZ);

// ------------------------------------------------------------------------------------------------------- F9
test('v1.5.2 F9: the "sync" ping has no collapse_key (both bodies), byte-exact', () => {
  assert.equal(syncBody('device-token-1'), '{"message":{"token":"device-token-1","data":{"t":"sync"},"android":{"priority":"HIGH","ttl":"43200s"}}}');
  const s = JSON.parse(syncBody('tok')); const v = JSON.parse(validateBody());
  assert.deepEqual(s, { message: { token: 'tok', data: { t: 'sync' }, android: ANDROID } });
  assert.deepEqual(v, { validate_only: true, message: { token: FAKE_TOKEN, data: { t: 'sync' }, android: ANDROID } });
  for (const b of [syncBody('tok'), validateBody(), validateBody('other-token')]) {
    assert.ok(!b.includes('collapse'), b);
    assert.deepEqual(Object.keys(JSON.parse(b).message.android), ['priority', 'ttl']);
  }
  const src = fs.readFileSync(path.join(__dirname, '..', 'src', 'fcm.js'), 'utf8');
  assert.equal((src.match(/collapse_key/g) || []).length, 0, 'the deployed fcm.js carries no collapse_key at all');
});

test('v1.5.2 F9: through the real sender, every push the server sends is non-collapsible and the gate still allows ≤ 2 per fetch', async (t) => {
  const s = await H.startApp({ waitMs: 20 });
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'fcm152-'));
  t.after(async () => { await s.close(); fs.rmSync(dir, { recursive: true, force: true }); });
  // the real fcm.js sender (OAuth + messages:send) with an in-process fetch: nothing leaves the machine
  const key = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const saPath = path.join(dir, 'sa.json');
  fs.writeFileSync(saPath, JSON.stringify({ type: 'service_account', project_id: 'p', client_email: 'x@p.iam.gserviceaccount.com',
    private_key: key.privateKey.export({ type: 'pkcs8', format: 'pem' }) }), { mode: 0o600 });
  const sends = [];
  const fetchImpl = async (url, opt) => {
    if (String(url).includes('oauth2')) return new Response(JSON.stringify({ access_token: 'test-at', expires_in: 3600 }), { status: 200 });
    sends.push({ url: String(url), body: opt.body });
    return new Response(JSON.stringify({ name: 'projects/p/messages/0:' + sends.length }), { status: 200 });
  };
  const real = makeFcm({ saPath, projectId: 'p', fetchImpl });
  s.fcm.configured = real.configured; s.fcm.sendSync = real.sendSync; // createApp holds this object: push() now uses the real sender
  const ph = await H.linkPhone(s);
  const dev = idOf(ph);
  const back = (ms) => s.db.run('UPDATE devices SET push_attempt_at = push_attempt_at - ? WHERE id = ?', ms, dev);
  const edit = (i) => s.tool('alarm_edit', { uuid: GYM, label: 'N' + i, requestId: 'f9-' + i });
  await t.test('a burst of 12 unfetched writes → 1 send; ≥ 20 s later 1 follow-up; then none', async () => {
    const notes = [];
    for (let i = 0; i < 12; i++) notes.push((await edit(i)).data.push);
    assert.deepEqual(notes, ['sent', ...Array(11).fill('already pushed')]);
    back(21e3);
    assert.equal((await edit(12)).data.push, 'sent');
    back(600e3);
    assert.equal((await edit(13)).data.push, 'already pushed');
    assert.equal(sends.length, 2);
  });
  await t.test('a fetch reopens it: 1 more send', async () => {
    await s.req('GET', '/v1/phone/commands', { as: 'phone', device: ph.device });
    assert.equal((await edit(14)).data.push, 'sent');
    assert.equal((await edit(15)).data.push, 'already pushed');
    assert.equal(sends.length, 3);
  });
  await t.test('every body sent = the exact non-collapsible "sync" message to the phone\'s token', () => {
    const token = s.db.get('SELECT push_token FROM devices WHERE id = ?', dev).push_token;
    for (const x of sends) {
      assert.equal(x.url, 'https://fcm.googleapis.com/v1/projects/p/messages:send');
      assert.equal(x.body, syncBody(token));
      assert.ok(!x.body.includes('collapse'));
      assert.deepEqual(JSON.parse(x.body).message.android, ANDROID);
    }
  });
});

// ------------------------------------------------------------------------------------------------------- N2
test('v1.5.2 N2: request_status takes the id the agent sent and the id the write echoed (own requests only)', async (t) => {
  const s = await H.startApp({ waitMs: 1500 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  s.fcm.onPush = () => { H.phoneSync(s, ph).catch(() => {}); };
  const st = async (rid, as = 'aide') => s.tool('request_status', { requestId: rid }, { as });
  // Q2b: qa sent "qa:q2b-6a-off-b", the result echoed "qa:qa:q2b-6a-off-b"
  const pref = await s.tool('alarm_edit', { uuid: GYM, label: 'Pref', requestId: 'aide:q2b-6a' });
  assert.equal(pref.data.status, 'confirmed by phone');
  const plain = await s.tool('alarm_edit', { uuid: GYM, label: 'Plain', requestId: 'plain-1' });
  assert.equal(plain.data.status, 'confirmed by phone');
  await t.test('stored + echoed id = "<agent>:" + the id as sent (unchanged)', () => {
    assert.equal(pref.data.requestId, 'aide:aide:q2b-6a');
    assert.equal(plain.data.requestId, 'aide:plain-1');
    assert.ok(s.db.get('SELECT 1 AS x FROM commands WHERE agent = ? AND request_id = ?', 'aide', 'aide:aide:q2b-6a'));
  });
  await t.test('prefixed id: as sent AND as echoed → the same request', async () => {
    const a = await st('aide:q2b-6a'); const b = await st('aide:aide:q2b-6a');
    assert.equal(a.isError, false, JSON.stringify(a.data)); assert.equal(b.isError, false);
    assert.equal(a.data.commandId, pref.data.commandId); assert.equal(b.data.commandId, pref.data.commandId);
    assert.equal(a.data.status, 'confirmed by phone'); assert.equal(a.data.requestId, 'aide:aide:q2b-6a');
    assert.equal((await st('q2b-6a')).data.reason, 'unknown-request', 'a third spelling (prefix stripped) is not an id that was sent');
  });
  await t.test('plain id: as sent and as echoed (unchanged)', async () => {
    assert.equal((await st('plain-1')).data.commandId, plain.data.commandId);
    assert.equal((await st('aide:plain-1')).data.commandId, plain.data.commandId);
    assert.equal((await st('aide:aide:plain-1')).data.reason, 'unknown-request');
  });
  await t.test('another agent\'s prefix ("aide:x" sent by other) never reads aide\'s request', async () => {
    for (const rid of ['aide:plain-1', 'aide:aide:q2b-6a', 'aide:q2b-6a', 'plain-1']) {
      const r = await st(rid, 'other');
      assert.equal(r.isError, true, rid); assert.equal(r.data.reason, 'unknown-request', rid);
    }
    // other sends "aide:plain-1" itself: that is other's own request "other:aide:plain-1"
    const own = await s.tool('alarm_add', { hour: 4, minute: 4, enabled: false, label: 'Other', requestId: 'aide:plain-1' }, { as: 'other' });
    assert.equal(own.data.status, 'confirmed by phone'); assert.equal(own.data.requestId, 'other:aide:plain-1');
    const r = await st('aide:plain-1', 'other');
    assert.equal(r.data.commandId, own.data.commandId); assert.notEqual(r.data.commandId, plain.data.commandId);
    assert.equal((await st('aide:plain-1')).data.commandId, plain.data.commandId, 'aide still gets its own');
  });
  await t.test('both spellings exist ("a-1" and "aide:a-1"): "aide:a-1" = the echo of "a-1" (as before), "aide:aide:a-1" = the other', async () => {
    const x = await s.tool('alarm_edit', { uuid: GYM, label: 'A1', requestId: 'a-1' });
    const y = await s.tool('alarm_edit', { uuid: GYM, label: 'A2', requestId: 'aide:a-1' });
    assert.notEqual(x.data.commandId, y.data.commandId);
    assert.equal((await st('aide:a-1')).data.commandId, x.data.commandId);
    assert.equal((await st('aide:aide:a-1')).data.commandId, y.data.commandId);
    assert.equal((await st('a-1')).data.commandId, x.data.commandId);
  });
  await t.test('duplicate-write path unchanged: the same id as sent → duplicate, nothing queued again', async () => {
    const n = s.db.get('SELECT COUNT(*) AS n FROM commands').n;
    const d = await s.tool('alarm_edit', { uuid: GYM, label: 'Pref', requestId: 'aide:q2b-6a' });
    assert.equal(d.data.duplicate, true); assert.equal(d.data.commandId, pref.data.commandId);
    assert.equal(d.data.requestId, 'aide:aide:q2b-6a');
    const e = await s.tool('alarm_edit', { uuid: GYM, label: 'Plain', requestId: 'plain-1' });
    assert.equal(e.data.duplicate, true); assert.equal(e.data.commandId, plain.data.commandId);
    assert.equal(s.db.get('SELECT COUNT(*) AS n FROM commands').n, n);
  });
  await t.test('changes_recent + yourRecentRequests show the same stored id (one rule everywhere)', async () => {
    s.fcm.onPush = null;
    const c = (await s.tool('changes_recent', { limit: 50 })).data;
    assert.ok(c.changes.some((x) => x.requestId === 'aide:aide:q2b-6a'));
    assert.ok(c.yourRecentRequests.some((x) => x.requestId === 'aide:aide:q2b-6a'));
  });
  await t.test('help text names both spellings', async () => {
    const tools = (await s.rpc('tools/list', {})).json.result.tools;
    assert.equal(tools.find((x) => x.name === 'request_status').description,
      'Current status of a change you queued earlier (use before retrying an uncertain write). Pass the requestId you sent with the write, or the one its result echoed.');
  });
});

// ------------------------------------------------------------------------------------------------------- N7
test('v1.5.2 N7: changes_recent shows a pause date and a skip marker change in before / after', async (t) => {
  const s = await H.startApp({ waitMs: 1500 });
  t.after(() => s.close());
  const ph = await H.linkPhone(s);
  s.fcm.onPush = () => { H.phoneSync(s, ph).catch(() => {}); };
  const until = F.localDate(Date.now(), NY, 30);
  const tool = async (n, a) => { const r = await s.tool(n, a); assert.equal(r.data.status, 'confirmed by phone', JSON.stringify(r.data)); return r; };
  await tool('alarm_pause_until', { uuid: GYM, until, requestId: 'p-1' });
  await tool('alarm_pause_until', { uuid: GYM, until: null, requestId: 'p-2' });
  await tool('alarm_skip_next', { uuid: GYM, requestId: 'k-1' });
  const skipAt = ph.alarms.find((a) => a.uuid === GYM).skipOccurrence;
  await tool('alarm_skip_next', { uuid: GYM, cancel: true, requestId: 'k-2' });
  await tool('alarm_edit', { uuid: GYM, label: 'Gym 2', requestId: 'e-1' });
  s.fcm.onPush = null;
  const view = async () => (await s.tool('changes_recent', { limit: 50 })).data.changes;
  const by = (c, rid) => { const x = c.find((y) => y.requestId === rid); return [x.action, x.before, x.after]; };
  await t.test('PAUSE / RESUME: "(not paused)" ↔ "(paused until YYYY-MM-DD)"', async () => {
    const c = await view();
    assert.deepEqual(by(c, 'aide:p-1'), ['PAUSE', '5:15 AM "Gym" (not paused)', `5:15 AM "Gym" (paused until ${until})`]);
    assert.deepEqual(by(c, 'aide:p-2'), ['RESUME', `5:15 AM "Gym" (paused until ${until})`, '5:15 AM "Gym" (not paused)']);
  });
  await t.test('SKIP_NEXT / CANCEL_SKIP: "(no skip)" ↔ "(skips <ring, phone wall clock>)"', async () => {
    const c = await view();
    assert.deepEqual(by(c, 'aide:k-1'), ['SKIP_NEXT', '5:15 AM "Gym" (no skip)', `5:15 AM "Gym" (skips ${wallNY(skipAt)})`]);
    assert.deepEqual(by(c, 'aide:k-2'), ['CANCEL_SKIP', `5:15 AM "Gym" (skips ${wallNY(skipAt)})`, '5:15 AM "Gym" (no skip)']);
  });
  await t.test('nothing else changed → no suffix (EDIT label as in v1.5)', async () => {
    assert.deepEqual(by(await view(), 'aide:e-1'), ['EDIT', '5:15 AM "Gym"', '5:15 AM "Gym 2"']);
  });
  await t.test('the phone\'s NEEDS_APPROVAL PAUSE (before + predicted after, Q2b seq 48) and its APPLIED entry', async () => {
    const a = ph.alarms.find((x) => x.uuid === USER_ALARM);
    const at = Date.now();
    const base = { at, by: 'agent:aide', action: 'PAUSE', alarmUuid: USER_ALARM, requestId: 'aide:qa-48', note: 'guard:user-alarm' };
    ph.changes.push({ ...base, seq: ph.changes.length + 1, before: { ...a }, after: { ...a, pausedUntil: '2027-02-01' }, status: 'NEEDS_APPROVAL' });
    ph.changes.push({ ...base, seq: ph.changes.length + 1, before: { ...a }, after: { ...a, pausedUntil: '2027-02-01' }, status: 'APPLIED', note: 'guard:approved' });
    assert.equal((await H.upload(s, ph)).status, 200);
    const c = (await view()).filter((x) => x.requestId === 'aide:qa-48');
    assert.equal(c.length, 2);
    for (const x of c) assert.deepEqual([x.before, x.after], ['6:30 AM "Work" (not paused)', '6:30 AM "Work" (paused until 2027-02-01)']);
  });
  await t.test('skipRingAt (one ring of a series) counts first; stale markers (before the entry) never show', async () => {
    const a = ph.alarms.find((x) => x.uuid === USER_ALARM);
    const at = Date.now(); const ring = at + 5 * 3600e3;
    const e = (rid, before, after) => ({ seq: ph.changes.length + 1, at, by: 'agent:aide', action: 'SKIP_NEXT', alarmUuid: USER_ALARM,
      requestId: rid, note: '', status: 'APPLIED', before: { ...a, ...before }, after: { ...a, ...after } });
    ph.changes.push(e('aide:r-1', { skipRingAt: 0, skipOccurrence: 0 }, { skipRingAt: ring, skipOccurrence: 0 }));
    ph.changes.push(e('aide:r-2', { skipRingAt: at - 7200e3, skipOccurrence: at - 3600e3 }, { skipRingAt: at - 60e3, skipOccurrence: 0 }));
    ph.changes.push(e('aide:r-3', { skipRingAt: ring, skipOccurrence: ring + 3600e3 }, { skipRingAt: ring, skipOccurrence: 0 }));
    assert.equal((await H.upload(s, ph)).status, 200);
    const c = await view();
    assert.deepEqual(by(c, 'aide:r-1').slice(1), ['6:30 AM "Work" (no skip)', `6:30 AM "Work" (skips ${wallNY(ring)})`]);
    assert.deepEqual(by(c, 'aide:r-2').slice(1), ['6:30 AM "Work"', '6:30 AM "Work"'], 'only stale markers: nothing shown');
    assert.deepEqual(by(c, 'aide:r-3').slice(1), ['6:30 AM "Work"', '6:30 AM "Work"'], 'the ring that is skipped did not change');
  });
  await t.test('several changes at once: on/off first (v1.5 F6 text), then pause, then skip', async () => {
    const a = ph.alarms.find((x) => x.uuid === USER_ALARM);
    const at = Date.now(); const ring = at + 3600e3;
    ph.changes.push({ seq: ph.changes.length + 1, at, by: 'user', action: 'EDIT', alarmUuid: USER_ALARM, requestId: 'aide:m-1', note: '', status: 'APPLIED',
      before: { ...a, enabled: true, pausedUntil: '2027-03-01', skipOccurrence: ring }, after: { ...a, enabled: false, pausedUntil: null, skipOccurrence: 0 } });
    assert.equal((await H.upload(s, ph)).status, 200);
    assert.deepEqual(by(await view(), 'aide:m-1').slice(1), [`6:30 AM "Work" (on) (paused until 2027-03-01) (skips ${wallNY(ring)})`,
      '6:30 AM "Work" (off) (not paused) (no skip)']);
  });
  await t.test('the skip time is the phone\'s wall clock: Asia/Taipei; an unknown zone → the server default zone (v1.4 R-N10)', async () => {
    const ring = ph.changes.find((x) => x.requestId === 'aide:r-1').after.skipRingAt;
    const tpe = F.instant(ring, 'Asia/Taipei').phone.replace(/ \(Asia\/Taipei\)$/, '');
    assert.notEqual(tpe, wallNY(ring));
    ph.zone = 'Asia/Taipei'; assert.equal((await H.upload(s, ph)).status, 200);
    assert.equal(by(await view(), 'aide:r-1')[2], `6:30 AM "Work" (skips ${tpe})`);
    ph.zone = 'Mars/Olympus_Mons'; assert.equal((await H.upload(s, ph)).status, 200);
    assert.equal(by(await view(), 'aide:r-1')[2], `6:30 AM "Work" (skips ${wallDefault(ring)})`);
    ph.zone = NY; assert.equal((await H.upload(s, ph)).status, 200);
  });
  await t.test('one side null (ADD / DELETE / not applied): unchanged, no suffix', async () => {
    const a = ph.alarms.find((x) => x.uuid === USER_ALARM);
    ph.changes.push({ seq: ph.changes.length + 1, at: Date.now(), by: 'user', action: 'DELETE', alarmUuid: USER_ALARM, requestId: 'aide:d-1',
      note: '', status: 'APPLIED', before: { ...a, pausedUntil: '2027-03-01', skipOccurrence: Date.now() + 3600e3 }, after: null });
    assert.equal((await H.upload(s, ph)).status, 200);
    assert.deepEqual(by(await view(), 'aide:d-1'), ['DELETE', '6:30 AM "Work"', null]);
  });
});
