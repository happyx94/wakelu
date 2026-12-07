# Security policy

## Reporting a vulnerability

Please report security issues privately with GitHub's **Report a vulnerability** button on the repository's Security
tab. Don't open a public issue for them. Include what you found, how to reproduce it and the Wakelu version
(app version or server version).

We will acknowledge the report, keep you updated while we work on a fix, and credit you in the release notes if you
want.

## Scope

- The Android app (`app/`): alarm scheduling and ringing, backups, widgets, and the Wakelu Link client
  (agent rules, approvals, the network gate).
- The Wakelu Link server (`server/`): its threat model and controls are in [server/SECURITY.md](server/SECURITY.md).
- The release pipeline (`.github/workflows/`), including APK signing.

Official APKs are only the ones attached to this repository's GitHub Releases, signed by the certificate whose
SHA-256 is `5f598c4bfb2699ceba26b061062fa7ee38488760cd737a5358090a7206bea3b4`.
