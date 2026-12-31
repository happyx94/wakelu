# Contributing

Thanks for helping. Issues and pull requests are welcome.

- Open an issue first for anything larger than a small fix, so we can agree on the approach.
- Keep the app dependency-free: Android SDK and the Kotlin standard library only. The app must keep working with no
  network and no Link credentials.
- Changes that touch alarms, Wakelu Link or anything an agent can trigger must keep the rules in README
  "Wakelu Link" true, and come with tests.
- Run `bash tools/run_all_tests.sh` and, for server changes, `cd server && npm test` before opening a pull request.
  `./gradlew assembleStandardDebug` must build.
- User-facing strings go in `app/src/main/res/values/` with a zh-TW translation in `values-zh-rTW/` when you can.
- Never commit credentials: keystores, `google-services.json`, service-account files, `.env` files or a built Link
  credentials asset (`dbl/c.bin`).
- Security issues: please use GitHub's private "Report a vulnerability" instead of a public issue. See [SECURITY.md](SECURITY.md).

By contributing you agree that your contribution is licensed under the Apache License 2.0.
