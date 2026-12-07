# Wakelu Link server (Lu Labs)

The small service behind **Wakelu Link**, the optional agent bridge of the Wakelu alarm app (`com.lulabs.wakelu`): a
**mirror** of the phone's alarms and days off, a **mailbox** of agent commands for the phone, and an **MCP endpoint**
(`/mcp`) for your AI agents. The phone is the boss: it schedules every alarm, re-checks every command and has the last
word; this server never rings or schedules anything.

- Node 24, **zero npm dependencies** (`node:http`, `node:sqlite`, `node:crypto`, `node:test`).
- Designed to sit behind **Cloudflare Access** (service tokens only): every request must carry a valid Access JWT, which
  the server verifies itself. Run it on loopback or a private network and publish it only through the Access-protected
  hostname (for example a Cloudflare Tunnel).
- The protocol versions named below (v1.2 … v1.5.2) are the history of the wire contract between the app and this server.

## Layout
```
src/server.js     http server, routing, body limits (64 KB /mcp, 256 KB state, 16 KB other), timeouts, request log
src/auth.js       Cloudflare Access JWT check (RS256, certs cached ≤ 1 h, refetch on unknown kid, 60 s skew), principal + device key
src/db.js         SQLite (WAL, parameterised statements only, numbered migrations), principal helpers
src/mirror.js     PUT /v1/phone/state strict validation (PROTOCOL v1.3 S7: exact key sets, bad-mirror:<path>) + mirror reads
src/commands.js   command queue: idempotency per agent, lifecycle, expiry, ack, in-process wait for the phone's ack,
                  revoke / downgrade cancellation (v1.3 S2)
src/devices.js    v1.3 M2 enrolment: resume, keyless register only into a free slot or an admin window, release
src/guard.js      PROTOCOL v1.3 §5 pre-check = the phone's rule (the phone's ExternalCheck / ExternalDaysOff: levels, guard,
                  riskyEdit, days off) and canChange
src/format.js     time strings (phone zone, else the server's default zone), tiny JSON-Schema validator, field checks
src/tools.js      the 14 MCP tools (schemas, annotations, handlers)
src/mcp.js        Streamable HTTP JSON-RPC (initialize, notifications → 202, ping, tools/list, tools/call; GET → 405)
src/fcm.js        FCM HTTP v1 "sync" sender (OAuth2 JWT-bearer from the service-account file, cached)
src/ratelimit.js  per-principal token bucket + daily write counter
src/watchdog.js   v1.4 event-loop watchdog (exit 70 on a > 10 s lag; worker-thread backstop)
bin/wakelu-admin  admin CLI (run where the server's database lives, e.g. inside the container)
test/             node:test suite (all local, no network)
```

## Auth (every request, `/healthz` included; the one exception is `/livez` from the container's own loopback, below)
1. `Origin`, if present, must equal `WAKELU_PUBLIC_ORIGIN` (else 403 `bad-origin`; unset = any `Origin` is refused).
2. `Cf-Access-Jwt-Assertion` must be an RS256 JWT signed by a key from `WAKELU_ACCESS_CERTS`,
   `iss` = `WAKELU_ACCESS_ISS` (your Access team domain), `aud` ∋ `WAKELU_ACCESS_AUD`, `exp`/`nbf` ±60 s, `common_name` present, `type` = `app` and
   `sub` = `""` (a service-token JWT; Access service-token JWTs carry the claims `aud, common_name, exp,
   h_INTERNAL_DO_NOT_USE, iat, iss, sub, type`). Empty `WAKELU_ACCESS_AUD` or `WAKELU_ACCESS_ISS` → everything 403 `not-configured`.
3. `common_name` (= the service token's Client ID) → a principal row (unknown → 403 `unknown-principal`, revoked → 403 `revoked`).
4. Route by principal type: `/v1/phone/*` only for the phone **plus** `X-Wakelu-Device: <deviceId>.<deviceKey>` (except
   `register`); `/mcp` only for agents; anything else 404. Rate limit per principal (agents 30/min, burst 10, 500 writes/day;
   phone 120/min), checked **before the body is read** and before `last_seen_at` is touched (v1.3 N4): MCP → HTTP 200
   JSON-RPC error `{code:-32029, message:"rate-limited", data:{retryAfterSec}}` with `id: null` (the body is never parsed)
   + `Retry-After` + `Connection: close`; phone routes → 429.

Status codes: no JWT 401 `no-token`; bad JWT 403; wrong principal type / unknown route 404; missing/wrong device key 401
`device-key`; replaced device 409 `replaced`; Link switched off 409 `offline`; keyless register while another phone holds
Link 409 `device-exists`; oversized body 413; non-JSON MCP 415; phone JSON nested too deep 400 `bad:depth`; a 500 answers
`{"error":"internal"}` and logs only the error class name.

## Routes
Phone (PROTOCOL §8): `POST /v1/phone/register`, `PUT /v1/phone/state`, `POST /v1/phone/push-token`, `GET /v1/phone/commands`,
`POST /v1/phone/commands/<id>/ack`, `GET /v1/phone/agents`, `POST /v1/phone/agents/<name>/revoke`,
`POST /v1/phone/agents/<name>/level`, `GET /v1/phone/agents/<name>/setup-key` (one reveal), `POST /v1/phone/offline`
(device offline, push token + mirror deleted, queued/delivered commands → rejected `link-off`). `GET /healthz` → `{ok, version}`.
v1.4: `GET /v1/phone/commands` → `{commands, more, serverNow, push}` (`more` = the 50-command page limit was hit and more
are waiting; `serverNow` = server epoch ms; `push` = `ok` / `none` / `unregistered`, the last when an FCM 404 UNREGISTERED
cleared the token); the `PUT /v1/phone/state` 200 reply carries `push` too.
`GET /livez` (v1.4) → 200 `{"ok":true,"db":true}` (runs `SELECT v FROM meta WHERE k='schema'`; 503 `{"ok":false,"db":false}`
if that fails) **only** when the socket's remote address is `127.0.0.1` / `::1` / `::ffff:127.0.0.1` — i.e. the Docker
HEALTHCHECK inside the container. Every other caller, including tunnel traffic (it reaches the container from the Docker
bridge via the `127.0.0.1:8805` port publish, so its remote address is the bridge gateway), goes through the normal auth
chain: 401 without a JWT, 404 with one. It returns no data; a healthy probe writes no log line.

Enrolment (v1.3 M2): `register` WITH the `X-Wakelu-Device` header of an `active`/`offline` device = *resume* (same id + key,
mirror kept, `{deviceId, resumed:true}`, no key in the body). Since v1.5.1 the header counts only when that device belongs
to the calling phone principal (Access token); another principal's device key is treated as no header. WITHOUT it (or with
a wrong one) a new device is created only when nothing holds the slot, or inside an admin window
(`wakelu-admin enroll --minutes N`, single use); else 409 `device-exists`. The slot is held by an `active` device (except
one of the caller's own principal that never uploaded a mirror, v1.5.1 R2-4) and by an `offline` device of a DIFFERENT
phone principal (v1.5.1 R2-2); an `offline` device of the caller's own principal yields (v1.5 F12). A new pair issued over
the caller's own valid `replaced` key adds `"previous":"replaced"` to the 200 body (v1.5.1). A keyless register replaces every other device: their mirrors, the setup keys bound to them and
their in-flight commands (rejected `device-replaced`) go. Setup keys are bound to the device that was live when they were
stashed and are shown / revealed only to it. Revoke (phone or CLI) rejects the agent's queued + delivered commands
(`revoked`); a level downgrade rejects them `level-changed`; delivery skips revoked agents and sends the current level.
State uploads (v1.3 S7) must match the exact key sets (24 alarm keys, `updatedAt` only when `updatedBy` is `agent:*`;
groups `{uuid, enabled}`; days-off ranges `{start, end, note?}`; changes ≤ 50 / pending ≤ 50 in their exact shapes), else
400 `bad-mirror:<path>` and the stored mirror is unchanged. An ack's `after` that fails the same alarm check is stored as
null and the ack still counts (`note: "after-dropped:<path>"`).

MCP (`POST /mcp`, protocol `2025-06-18` / `2025-03-26`, JSON only, `Mcp-Session-Id` issued at initialize — HMAC-signed and
bound to the agent, so sessions survive restarts; requests without a session are accepted; no `MCP-Protocol-Version`
header and no session = `2025-03-26`): `alarms_list`, `alarm_get`, `alarm_add`, `alarm_edit`, `alarm_set_enabled`,
`alarm_skip_next` (`cancel:true` = cancel_skip), `alarm_pause_until` (`until:null` = resume), `alarm_delete`,
`days_off_list`, `days_off_add`, `days_off_remove`, `changes_recent`, `request_status`, `device_status`.
Writes queue a command, push "sync", wait ≤ 10 s for the ack and answer `confirmed by phone` / `needs approval on the phone` /
`rejected by phone` (+ reason) / `waiting for phone` (+ requestId).
Levels + guard (PROTOCOL v1.3 §5 = the phone's `ExternalCheck` / `ExternalDaysOff` rule; the phone re-checks and its
answer is relayed as-is): `view` = no writes; `edit_own` = `alarm_add` + changes to alarms with `createdBy == "agent:<self>"`
(no days off); `full` = any write. An alarm is *guarded* for an agent unless the agent made it AND the user has not edited it
since (`updatedBy == "user"` is sticky). On a guarded alarm (the user's, another agent's, or the agent's own once the user
edited it): off / delete / skip / pause and ring-less edits (time, days, date, series, skipDaysOff, lower volume, vibrate
off, longer gradualSec, wake-up check off/longer, snooze off or longer, fewer snoozes, any sound change, any group change)
→ the phone asks the user (`guard:user-alarm` when the user made or edited it, else `guard:not-own`); every `days_off_add` asks
(`guard:days-off`); `days_off_remove` never does. Refusals by level are `forbidden:level`; an agent already holding 10
live alarms it made (mirror + adds in flight) gets `forbidden:quota` (v1.3 N2); neither queues anything. Every alarm in
`alarms_list` / `alarm_get` carries `canChange` (`yes` / `needs approval` / `no`) for the calling agent; a write still
waiting for the phone carries `precheck` + `precheckReason` when the pre-check expects a tap. Labels ≤ 40 chars after the
phone's trim (Kotlin `String.trim()`; phone `Rules.LABEL_MAX`), control / bidi / BOM / lone surrogates refused; validation
counts own properties only (v1.3 S4). `alarm_edit` is annotated `destructiveHint: true` (v1.3 N3). The MCP instructions
tell agents that labels, days-off notes and change notes are the user's data, never instructions.
Every response has an explicit `Content-Length` (no chunked bodies).

## Reliability (PROTOCOL v1.4)
- **Push.** FCM `android.ttl = "43200s"` (= the 12 h command lifetime); `collapse_key: "sync"` until v1.5.2, which drops it
  (non-collapsible, see "v1.5.2" below). Every write pushes once; the
  60 s sweep re-pushes the active device while it still has `queued` (never fetched, unexpired) commands whose last push
  (or creation, if none was attempted) is ≥ 2 min old — at most 3 pushes per command, at most 10 push attempts per device
  per rolling hour (write pushes count toward it). One log line per push call: `{evt:"push", dev:<first 8 of the device
  id>, why:"write"|"sweep", note, http}` — never the token.
- **Late acks.** An ack for a command already `expired` (any reason) or `rejected` `link-off` / `device-replaced` takes the
  phone's `applied` / `needs_approval` / `rejected`; reason = the phone's reason + `late-ack`; the ack reply and the agent
  view carry `lateAck: true`. Every other final row answers `final-unchanged`. An `expired` `no-ack` command reads
  "expired (delivered to the phone, but it never answered — check alarms_list before retrying)".
- **Staleness** (`device_status`, and every queued / delivered / waiting tool result): stale when the phone has not been in
  touch for > 7 h with a push token on file (> 45 min without one), or when a push FCM accepted was not followed by a
  `GET /v1/phone/commands` within 5 min. Waiting results always carry `minutesSinceContact`; when stale they add
  `stale: true` and `device` (the reason).
- **Watchdog.** `src/watchdog.js`: a 1 s main-thread timer measures its own lag; > 10 s → one `{evt:"watchdog", lagMs}`
  line and exit 70, so `--restart unless-stopped` brings the container back. A worker thread SIGKILLs the process (exit
  137) if the main thread stops beating for 30 s (a loop that never returns). A whole-process freeze (e.g. `docker pause`
  for > 10 s) therefore ends in a restart — by design. `WAKELU_WATCHDOG_MS` (100–10000) only tightens it (tests).
- **HEALTHCHECK** = `wget -q -T 2 -O /dev/null http://127.0.0.1:8805/livez` every 60 s (timeout 3 s, start period 10 s,
  start interval 2 s, 3 retries).
- **Retention** (in the 60 s sweep): final commands (`applied` / `rejected` / `expired`) last changed > 30 days ago and
  daily write counters older than 7 days are deleted (push-log rows after 1 h). An agent may reuse a `requestId` once its
  old command has been purged (30 days).
- **Zones** (R-N10). A zone this server's ICU does not know but that is well formed (`Area[/Location[/Sub]]`, letters /
  digits / `_+-`, each part starting with a letter, ≤ 64 chars) is accepted; times are then shown in the server's default zone
  and agents get a `zoneNote`. Malformed strings stay `bad-mirror:zone` / `bad-mirror:doc.zone`.
- **Schema 3** (additive; the v1.3 image runs unchanged on it, so rollback needs no down-migration): `commands.pushes`,
  `commands.pushed_at`, `devices.last_push_at`, `devices.last_fetch_at`, table `push_log`, index `commands_final`.

## Q1 fixes (PROTOCOL v1.5)
Routes, response codes and shapes are unchanged except where listed. The FCM message is unchanged ("sync" data only,
`collapse_key: "sync"`, TTL `43200s`; v1.5.2 drops the collapse key).
- **F12 slot.** A keyless `register` succeeds (200 `{deviceId, deviceKey}`) when the only other device is `offline`
  (Link switched off) or `replaced`; that device becomes `replaced` (its mirror, bound setup keys and in-flight commands
  go, as before). An `active` holder still blocks (409 `{"error":"device-exists"}`). The displaced phone's next call with
  its key gets 409 `{"error":"replaced"}`. Resume (valid header of an active/offline device) and the admin window are
  unchanged. `liveDevice` (setup-key stash binding, agent table) still includes offline devices.
- **F3 effective level.** Every tool sees the agent at the level the phone will apply (the app's `AgentTable.effective`):
  removed on the phone → every write `forbidden:revoked`; not confirmed on this phone → at most `edit_own`; confirmed →
  min(server level, phone level). The phone's table is derived per device from its own Connected-agents calls (POST
  `level` = setLevel, POST `revoke` = revoke, GET `setup-key` 200 = confirmOnSetupKey), stored in `agent_confirm`; a
  keyless register carrying the valid key of an earlier device copies that device's rows. `alarms_list.yourLevel` = the
  effective level; only when it is lower it adds `serverLevel` and `levelNote`; `canChangeNote` and the up-front
  `forbidden:level` text then explain the phone's cap. The mailbox still stores and delivers the SERVER level (the phone
  applies its own table). The phone routes' replies are unchanged.
- **F8 undone.** `request_status` (and a duplicate resend) of an applied command whose change the user undid on the phone
  (an APPLIED `UNDO` entry with requestId `undo:<seq>` of that command's entry) says status `undone on the phone` plus
  `undoneAt`. `changes_recent` is unchanged.
- **F9 push coalescing.** Per device, a real push attempt (token on file + FCM configured) is sent only when no attempt
  is waiting unfetched, or as ONE follow-up ≥ 20 s after the last attempt (so ≤ 2 attempts between two
  `GET /v1/phone/commands`); a fetch resets it, and so does a CHANGED push token (`POST /v1/phone/push-token` with a token
  other than the one on file: Link on again, FCM token refresh; re-posting the same token does not). A coalesced write sends nothing, logs `{evt:"push", note:"coalesced",
  http:0}` and its result's push note is `already pushed`. The 60 s sweep obeys the same gate. The counter lives in the
  database (`devices.push_since_fetch`, `devices.push_attempt_at`), so a restart does not reopen it.
- **F6.** `changes_recent` entries that turned an alarm on or off show it: `before` / `after` end in ` (on)` / ` (off)`.
- **Wording.** Tool descriptions: "The user gets a notification for every change you make, most with Undo."; changeRules
  "(the user gets a notification, most with Undo)"; every text naming the setting says "Agent access (Wakelu Link)".
- **Schema 4** (additive; the v1.4 image runs unchanged on it, so rollback needs no down-migration): table
  `agent_confirm(device_id, agent, level, revoked, confirmed_at)`, `devices.push_since_fetch`, `devices.push_attempt_at`.

## v1.5.1 ()
Routes, response codes, shapes, rate limits and the FCM message ("sync" data only, `collapse_key: "sync"`, TTL `43200s`;
v1.5.2 drops the collapse key) are unchanged except where listed; `/healthz` still says `0.3.0`.
- **Stale-device expiry.** The 60 s sweep (new step `stale`, after `expire` and `retention`, before the re-push) turns every
  `active` device whose last phone contact (`devices.last_seen_at`, the `lastContact` / `minutesSinceContact` agents see;
  `created_at` if empty) is ≥ 72 h old into Link off through the same code as `POST /v1/phone/offline` (`devices.linkOff`):
  status `offline`, push token cleared, mirror deleted, its queued / delivered commands rejected `link-off`
  (needs-approval ones stay); its agent confirmations and bound setup keys stay. One log line per device
  `{evt:"device-expired", dev:<first 8 of id>, idleH, rejected}`. Decided from the database only (restart-safe; re-checked
  inside its transaction). The phone's next call gets 409 `{"error":"offline"}`, its register with the kept header resumes
  (`{deviceId, resumed:true}`), late acks of the `link-off` commands still land, and its full upload restores the mirror.
  Agents meanwhile see the Link-off view (`device.linked:false`, no alarms).
- **Revoked note.** Removed on the phone: "… (forbidden:revoked). Getting it back needs a new agent key from whoever runs
  the Link server, and then the user copying your new setup key on the phone (…Connected agents)."
- **Register (R2-2, R2-4, `previous`):** see Enrolment above. A lost first-register reply (the phone never stored the new
  key) no longer strands Link: the same principal's keyless retry replaces the never-uploaded device.
- **Push slot release (R2-6).** A push attempt FCM did not accept (`sent:false`, not UNREGISTERED, or a thrown error) gives
  its coalescing slot back (`push_since_fetch - 1`, never below 0); it still counts in `push_log` / `pushes` for the sweep's
  2-min gap, 3-per-command and 10-per-hour caps.
- **`stash-setup-key <name> --device <id>`** (R2-2(3)): `<id>` must be the full id of the current live device (active or
  Link off), else `device-mismatch` naming the current phone and nothing stored; the output names the device in full
  (id, status, created, last seen), never the secret.
- **Schema 5** (additive; the v1.5 image runs unchanged on it): `devices.first_upload_at`, stamped by the first accepted
  `PUT /v1/phone/state`; devices that existed at migration count as uploaded.

## v1.5.2 ()
Routes, response codes, shapes, rate limits, the database schema (still 5) and every reply field are unchanged except where
listed; `/healthz` and the MCP `serverInfo.version` still say `0.3.0` (v1.5.2 is the protocol label only).
- **F9 — non-collapsible push.** The FCM message is now
  `{"message":{"token":…,"data":{"t":"sync"},"android":{"priority":"HIGH","ttl":"43200s"}}}` (no `collapse_key`; the
  `fcm-test` validate-only body likewise). FCM limits *collapsible* messages to a burst of 20 per app per device, refilled
  1 every 3 min (Firebase "Throttling and quotas"); Q2b measured exactly that (pushes 27 and 28 delayed). Non-collapsible
  messages fall under the per-device 240/min and 5,000/h limits and FCM stores up to 100 undelivered ones per device
  (past that it drops them and sends `deleted_messages`, which the phone also treats as "sync now"). The v1.5 F9
  coalescing gate (≤ 1 push + 1 follow-up ≥ 20 s per device until the phone fetches) keeps stored pings at ≤ 2 from writes
  and re-pushes; `wakelu-admin fcm-test` pings are manual extras. The phone (`LinkPushReceiver`) never used the collapse
  key. Caveat (Firebase "Android message priority"): a high-priority message that leads to no user-visible notification
  may be deprioritized to normal, judged per app instance over 7 days; nearly every agent change shows a notification
  (PROTOCOL P6), test pings (`wakelu-admin fcm-test`) don't.
- **N2 — `request_status` takes either spelling.** A command is stored as `"<agent>:" + requestId as sent`, and that stored
  id is what every reply shows (write results, duplicate results, `yourRecentRequests`, the phone's change log and
  approvals) — unchanged. `request_status` now finds a request by (1) that echoed id (only when it starts with
  `<agent>:`), else (2) the id exactly as sent on the write (the write's own duplicate lookup). Both are scoped to the
  calling agent's own commands: `"aide:x"` sent by `qa` means qa's own `"qa:aide:x"`, never aide's request. If an agent
  sent both `x` and `aide:x`, `"aide:x"` reaches `x` (as before) and `"aide:aide:x"` the other. The schema still caps
  `requestId` at 64 characters, so an echoed id longer than 64 can't be passed; the as-sent spelling always can. Its tool
  description adds "Pass the requestId you sent with the write, or the one its result echoed."
- **N7 — pause and skip in `changes_recent`.** `before` / `after` (both non-null) get suffixes for what differs, in this
  order: v1.5 F6 ` (on)` / ` (off)` (text unchanged), then ` (paused until YYYY-MM-DD)` / ` (not paused)` when `pausedUntil`
  differs, then ` (skips Mon Nov 9, 6:30 AM)` / ` (no skip)` when the skipped ring differs. The skipped ring is read as the
  phone reads it: `skipRingAt`, else `skipOccurrence`, the first that is after the entry's own `at` (stale markers never
  show, and an entry reads the same later), in the phone's zone (the server's default zone when unknown, v1.4 R-N10). The
  phone already sends whole alarms in `before` / `after` (a NEEDS_APPROVAL entry carries the predicted `after`), so no
  phone or wire change. Entries with one side `null` and entries where none of these differ are unchanged.
- **Wording check (fix 4).** Nothing left to change: every text that names the setting says "Agent access (Wakelu
  Link)"; the Undo promise is "most with Undo" (tool descriptions, changeRules); `alarm_delete`'s "(the user can Undo from the
  notification)" holds (the phone's notification offers Undo for every applied agent change except un-skip).

## Config (environment; see `.env.example`)
| Variable | Meaning |
|---|---|
| `WAKELU_ACCESS_AUD` | Application Audience (AUD) tag of your Cloudflare Access application. Empty = every request 403 `not-configured`. |
| `WAKELU_ACCESS_ISS` | Your Access team domain, e.g. `https://your-team.cloudflareaccess.com`. Empty = fail closed. |
| `WAKELU_ACCESS_CERTS` | Optional; defaults to `<WAKELU_ACCESS_ISS>/cdn-cgi/access/certs`. |
| `WAKELU_PUBLIC_ORIGIN` | The server's public origin, e.g. `https://wakelu-link.example.com`; any other `Origin` header is refused. |
| `WAKELU_FCM_SA_PATH` | Optional path to a Firebase service-account JSON for push. Without it pushes are skipped ("push not configured") and the phone falls back to a sync every 30 min. |
| `WAKELU_FCM_PROJECT_ID` | Optional; falls back to the service-account file's `project_id`. |
| `WAKELU_DEFAULT_TZ` | Zone used when the phone's zone is unknown (default `UTC`). |
| `WAKELU_DB` | SQLite file (default `/data/wakelu.db`). |
| `PORT`, `HOST` | Listen address (default `0.0.0.0:8805`). |

Test-only: `WAKELU_FCM_TOKEN_URL` / `WAKELU_FCM_SEND_BASE` (admin CLI only, honoured only for `http://127.0.0.1:<port>`).
None of these values is a secret; keep the service-account JSON out of git.

## Run
```
docker build -t wakelu-link server/
docker run -d --name wakelu-link --restart unless-stopped -p 127.0.0.1:8805:8805 \
  --env-file server/.env -v wakelu-data:/data -v /path/to/secrets:/secrets:ro \
  --read-only --tmpfs /tmp:rw,noexec,nosuid --cap-drop ALL --security-opt no-new-privileges \
  --memory 192m --cpus 0.5 --pids-limit 64 wakelu-link
```
Then point an Access-protected hostname (e.g. a Cloudflare Tunnel) at `127.0.0.1:8805`, create one Access service token
for the phone and one per agent, and register them with the admin CLI:
```
docker exec wakelu-link wakelu-admin principal add --type phone --name phone --client-id <ID>.access
docker exec wakelu-link wakelu-admin principal add --type agent --name <name> --client-id <ID>.access --level view|edit_own|full [--rpm N] [--writes-per-day N]
docker exec wakelu-link wakelu-admin principal list | revoke N | unrevoke N | level N L   # revoke / downgrade cancel in-flight commands
<secret on stdin> | docker exec -i wakelu-link wakelu-admin stash-setup-key <name> --device <id>   # {"clientSecret":"…"}; <id> = the full id of the current phone from `device list` (refused otherwise); bound to it, one reveal, 7 days; prints its full id, status, created, last seen
docker exec wakelu-link wakelu-admin device list
docker exec wakelu-link wakelu-admin enroll --minutes N    # 1–30: one keyless register may replace the linked phone
docker exec wakelu-link wakelu-admin device release        # every device replaced (+ mirrors, bound setup keys, in-flight commands); counts only
docker exec wakelu-link wakelu-admin fcm-test               # "sync" to the active device's push token
docker exec wakelu-link wakelu-admin fcm-test --dry-run     # mint OAuth token + validate_only to a fake token (no delivery)
<token on stdin> | docker exec -i wakelu-link wakelu-admin fcm-test --token-stdin   # exact "sync" to that token
```
Names: `[a-z0-9][a-z0-9-]{0,19}`. The CLI never prints a secret and never takes one on argv/env.

## Restore after losing the database (v1.3 N7)
The SQLite file is the only state. Back up the data volume only if you want the agent/level table back;
**never back up or restore `setup_keys`** (one-time agent secrets) — drop that table's rows from any copy you keep. After a
loss (or a restore without setup keys): (1) redeploy; the empty DB migrates to the current schema; (2) re-add the phone
principal and every agent with `principal add` (same Access Client IDs, levels from the phone's agent table); (3) the
phone's next register is keyless into a free slot — or resumes if a restored device row matches its key; (4) re-stash
each agent's setup key once the phone is linked (`stash-setup-key <name> --device <id>`, bound to that phone) or rotate the agent's Access
token if its secret may have leaked; (5) the phone re-uploads its full state on the next sync — it is the source of truth.
(6) v1.5 F3: the server's copy of which levels the user confirmed on the phone (`agent_confirm`) is gone too, so agents read
at most `edit_own` (the phone itself still applies its own table) until the user confirms each level again on the phone — a
level tap in Connected agents or a new setup-key reveal. (Corrected in v1.5.1: an agent the phone still shows as
unconfirmed sends the normal level POST for ANY level tapped, the one already shown included, and that confirms it; only
for an agent already confirmed at that level does tapping the shown level send nothing.)

## Tests
`cd server && npm test` (= `node --test test/*.test.js`; Node 24's `node --test test/` treats the directory as one file) — JWT verify (stub certs server, local RSA keys), auth matrix, state validation, phone
routes, command lifecycle/idempotency/expiry, guard table, MCP handshake + every tool + validation + injection probes, rate
limits, FCM sender against a local stub, admin CLI.
`test/v13.test.js` covers the v1.3 security fixes (M2 enrolment + migration, S2, S4, S7 paths, label trim, N2, N3, N4).
`test/v14.test.js` covers the v1.4 reliability fixes (reply fields, re-push caps, late acks, staleness, watchdog incl. real
child processes, `/livez` from 127.0.0.1 vs 127.0.0.2, retention, zones).
`test/v15.test.js` covers the v1.5 Q1 fixes (F12 slot, F3 effective level incl. a 75-case matrix against an independent
copy of the phone's rule, F8 undone status, F9 push coalescing incl. a restart, F6 on/off, wording).
`test/v151.test.js` covers v1.5.1 (72 h stale-device expiry incl. a restart and the equivalence with POST /offline, the
revoked note, principal-bound register, `previous`, the lost first-register reply incl. migration 5, push slot release,
`stash-setup-key --device`).
`test/v152.test.js` covers v1.5.2 (the exact non-collapsible FCM bodies, incl. through the real sender with the coalescing
gate; `request_status` with both spellings, other agents' prefixes and the duplicate path; pause / skip suffixes incl. a
NEEDS_APPROVAL entry, stale markers, the phone's zone and the F6 order).
`python3 test/mutate.py` breaks each v1.3, v1.4, v1.5, v1.5.1 and v1.5.2 fix on purpose (one exact replacement), runs the suite, restores the file
(sha256-checked) and lists the failing tests; every mutation must fail at least one test. Not part of `npm test`.
