# Wakelu

A calm, dependable alarm clock for Android, by Lu Labs.

Wakelu by Lu Labs, maintained by [@happyx94](https://github.com/happyx94).

**Why Wakelu**

- **Built to never miss a ring.** Exact alarms, a full-screen ring with a fallback if the player can't start, a missed
  alarm notice, and an Alarm check that finds the phone settings that could silence it.
- **Let AI agents help, without letting them switch you off.** With the optional **Wakelu Link**, AI agents (anything
  that speaks MCP) can set and manage alarms for you, but they can never turn off, skip or delete an alarm you made
  without your tap on the phone. Agent changes show a notification, and most can be undone.
- **Private by default.** The default download is the **offline** build: no network permission, no Google services,
  no Link. No ads, no analytics, no accounts.
- **Small and dependency-free.** Just the Android SDK and the Kotlin standard library, with 30 plain-JVM test
  suites behind the alarm engine and Link, plus 734 server tests.

| Alarms | Edit | Ringing | Agent access | Settings |
|---|---|---|---|---|
| <img src="docs/screenshots/01-alarms.png" width="160" alt="Alarm list"> | <img src="docs/screenshots/02-edit.png" width="160" alt="Editing an alarm"> | <img src="docs/screenshots/03-ringing.png" width="160" alt="Ringing screen"> | <img src="docs/screenshots/04-link.png" width="160" alt="Agent access (Wakelu Link)"> | <img src="docs/screenshots/05-settings.png" width="160" alt="Settings"> |

Wakelu is a full clock app (alarms, timer, stopwatch, world clock and bedtime). Out of the box it never touches the
network.

## Install

Download from [Releases](../../releases). Each release has two APKs:

| APK | For |
|---|---|
| `wakelu-<version>-offline.apk` | **Recommended.** No `INTERNET` permission, no Google services, no Link code. |
| `wakelu-<version>-standard.apk` | The same app with Wakelu Link compiled in. Link stays "Not available" unless you build the app yourself with credentials for your own Link server (below); without them it opens no network connection. |

Check the download before installing:

```
sha256sum -c SHA256SUMS --ignore-missing
apksigner verify --print-certs wakelu-<version>-offline.apk
```

The signer certificate SHA-256 must be exactly
`5f598c4bfb2699ceba26b061062fa7ee38488760cd737a5358090a7206bea3b4` (CN=Lu Labs, O=Lu Labs). Android refuses to
update an installed Wakelu with an APK signed by a different key.

## Features

- **Alarms**: one-off, weekly and repeating series; groups you can switch on and off together; days off and holidays
  that skip alarms; skip next / pause until a date; snooze limits; gradual volume; vibration patterns.
- **Never silent**: exact alarms, a full-screen ring with a fallback notification if the player can't start, a missed
  alarm notice, and an Alarm check screen that finds settings (battery optimisation, notifications, exact alarms) that
  could stop a ring.
- **Wake-up check and Sunrise**: an optional "are you up?" prompt after dismiss, and a screen that brightens slowly
  before the alarm without making a sound.
- **Timer, stopwatch, world clock and bedtime reminders.**
- **Widgets**: Next alarm, Next alarm (compact), Alarms list, Clock, Timer, Stopwatch and World clock.
- **Backup and restore** to a file you keep, and a log of recent changes.
- **Languages**: English and Traditional Chinese (zh-TW).
- Three original alarm tones, synthesised from code in `art/tools/` (no samples).

Requires Android 12 (API 31) or newer.

## Build from source

You need JDK 17 and the Android SDK (platform 36, build-tools 36.1.0). Gradle comes from the wrapper.

```
./gradlew assembleStandardDebug          # app/build/outputs/apk/standard/debug/
./gradlew assembleStandardRelease        # unsigned unless the signing variables below are set
```

Release signing reads `WAKELU_KEYSTORE`, `WAKELU_KEYSTORE_PASSWORD`, `WAKELU_KEY_ALIAS` and `WAKELU_KEY_PASSWORD`
from the environment (or the matching `-Pwakelu.*` properties). Nothing secret lives in the repository.

Flavors:

| Flavor | What it is |
|---|---|
| `standard` | The full app. Wakelu Link is compiled in but shows "Not available" unless you supply Link credentials at build time (below). Without them the app opens no network connection. |
| `offline` | Wakelu Link's network layer removed entirely: no `INTERNET` permission, no push code. Build it from a staged tree: `python3 tools/play_flavor.py stage . /tmp/wakelu-offline/wakelu && cd /tmp/wakelu-offline/wakelu && ./gradlew assembleOfflineRelease`. `python3 tools/play_flavor.py gates <apk> <aapt2> <dexdump>` checks the result. |

## Tests

The tests are plain JVM programs (no device, no emulator). Point `tools/env.sh` at your JDK 17, Android SDK and a
standalone kotlinc (tested with 1.9.22) (`JAVA_HOME`, `ANDROID_HOME`, `KOTLINC`; see the file), then:

```
bash tools/run_all_tests.sh                  # every suite; logs in build-jvm/all/
SUITES=engine,link bash tools/run_all_tests.sh
cd server && npm test                         # the Link server (Node 24)
```

CI (`.github/workflows/ci.yml`) runs all of these on every push and pull request, plus both flavor builds and the
offline-flavor gates. Tagged releases (`v*`) are built and signed by `.github/workflows/release.yml`.

## Wakelu Link (optional)

Link connects the phone to a small self-hosted server (`server/`) that exposes your alarms to AI agents over MCP. You
run the server; there is no Lu Labs service.

What the code guarantees:

- **The phone is the source of truth.** The server keeps a mirror of what the phone uploads and a mailbox of agent
  requests. It never schedules or rings anything. Every request is re-checked on the phone against its own alarm list
  and access levels (`link/AgentPolicy.kt`, `backup/External*.kt`), and the phone's answer is what the agent gets.
- **A notification with Undo for agent changes.** Every change an agent makes posts a silent "Agent changes"
  notification with an Undo button (Undo needs an unlocked phone). Exceptions: cancelling a skip has no Undo, and when
  many changes arrive at once the oldest notification makes room for a summary. Notifications expire after 24 hours;
  Undo stays available under Agent access (`link/LinkNotifs.kt`).
- **Agents can't silence alarms you made without your tap.** Turning off, deleting, skipping or pausing an alarm the
  agent didn't create, or one you have edited since, and any edit that could make it ring less (time, days, volume,
  snooze, sound and so on), waits for Allow / Deny on the phone. So does every day off an agent adds. Agents can't
  approve on your behalf (`backup/ExternalCheck.kt`, `backup/ExternalRun.kt`).
- **Network only while Link is on.** All networking goes through one gate (`link/LinkGate.kt`, `LinkNet.allowed`).
  With Link off it allows nothing, except two one-shot calls when you switch Link off: telling the server the phone
  went offline (so it deletes its copy) and deleting the push token.
- **What leaves the phone**: your alarms and their settings (time, days, date, label, sound name, volume, snooze and
  similar), alarm groups, days off and holidays, the next ring times, recent change entries, pending approval requests,
  the phone's time zone, the app version and, if push is set up, the push token. No contacts, location, accounts or
  device identifiers. The upload format is validated on both sides (`link/LinkMirror.kt`, `server/src/mirror.js`).

Access levels per agent: `view` (read only), `edit_own` (add alarms and change only the ones it made) and `full`. Each
agent may hold at most 10 alarms it created. You can remove an agent or change its level on the phone at any time.

### Setting it up

1. Deploy the server behind Cloudflare Access: see [server/README.md](server/README.md) and `server/.env.example`.
2. Create an Access service token for the phone and one per agent, and register them with `wakelu-admin`.
3. Build the app with Link credentials. Put the phone token in a private directory as `phone_client_id` and
   `phone_client_secret` (mode 600), then:
   ```
   LINK_CREDS_DIR=/path/to/private LINK_HOST=wakelu-link.example.com \
     python3 tools/gen_link_creds.py build-link-assets
   WAKELU_LINK_ASSETS=build-link-assets ./gradlew assembleStandardRelease
   python3 tools/gen_link_creds.py --check-apk app/build/outputs/apk/standard/release/app-standard-release-unsigned.apk
   ```
   Optional push: set `LINK_FIREBASE_JSON` to your own `google-services.json`. Without it the phone syncs every 30
   minutes instead.
4. The credentials asset is obfuscated, not encrypted: anyone holding that APK can recover the phone token. Keep such an
   APK private, and rotate the token if it leaves your hands. `build-link-assets/` and `google-services.json` are
   git-ignored.

## Project layout

```
app/              the Android app (app/src/main), Play/offline string overlay (app/src/play)
server/           the Wakelu Link server and MCP endpoint (Node 24, no npm dependencies)
test/, linkjvm/   JVM test suites for the app and for Link
tools/            test runners, the plain kotlinc compile check, Link asset generator, offline-flavor staging
art/              source SVGs for the icons and the scripts that synthesise the alarm tones
```

## Security

Please report vulnerabilities privately through GitHub's "Report a vulnerability" (Security tab), not in a public
issue. See [SECURITY.md](SECURITY.md) and, for the Link server's threat model, [server/SECURITY.md](server/SECURITY.md).

## License

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
