# Changelog

Notable changes to Wakelu. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/). Signed APKs and checksums are on the
[releases page](https://github.com/happyx94/wakelu/releases).

## [Unreleased]

### Fixed

- Link server: the event-loop watchdog now starts once the server is listening. A slow start (database
  open, schema setup) was counted as lag and could make the server exit right after it began listening.

## [1.0.1] - 2026-12-09

### Changed

- The APK no longer carries the dependency-info signing block.
- Added Fastlane metadata (descriptions, icon, screenshots) for app store listings.

## [1.0.0] - 2026-12-07

First release, in two builds: an offline APK with no network permission (recommended), and a
standard APK that adds the optional Wakelu Link agent bridge.

[Unreleased]: https://github.com/happyx94/wakelu/compare/v1.0.1...HEAD
[1.0.1]: https://github.com/happyx94/wakelu/compare/v1.0.0...v1.0.1
[1.0.0]: https://github.com/happyx94/wakelu/releases/tag/v1.0.0
