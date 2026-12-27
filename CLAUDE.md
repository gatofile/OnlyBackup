# OnlyBackup: rules and things to know

OnlyBackup is an Android app (Java) that backs up a phone without root and restores it. The repository is **public**.

## How to work

- All work goes into `main`, without pull requests, as in the other Only apps. A `claude/` branch may be used to run the tests first.
- Read the request, do it completely, and look for the real cause of a fault instead of hiding it. Say plainly what could not be checked.
- Texts for the owner are short and in plain words. When a version is published, give the link and a list of what to test.
- Add a test for every fault that is fixed, where that is possible.
- Never commit a signing key, password, email address or other private detail.

## Wishes of the owner that must stay true

- The look and settings are those of the other Only apps: black theme, accent colors, 32 languages, updates from GitHub. 14 dp for buttons, 24 dp for dialogs.
- Beta updates are off by default.
- Backups stay on the phone. Nothing is uploaded.
- Android's permission questions come at the first opening. What was refused is off in the backup, and switching it on asks.
- Text message backup is in, as the owner asked, although Play Protect may block installing an app that can read messages.
- The signing key lives in GitHub's Actions secrets, so that GitHub can sign every update.

## Where things are

- `app/src/main/java/app/onlybackup/`: `MainActivity` (screen and settings), `Backups` (makes and restores), `Store` (the folder on the phone),
  one class for each kind of data (`Contacts`, `Calls`, `Blocked`, `Messages`, `Calendars`, `Apps`, `PhoneSettings`), `Update*` (updates from GitHub releases).
- `app/src/main/assets/languages/`: every text of the app needs a translation in all of them. `tests/languages.cjs` checks it.

## The backup format

A backup made by an older version must stay restorable. Every file is kept once, named after its SHA-256; a backup without `done.txt` does not count.

## Tests

- `node tests/languages.cjs`
- `node tests/manifest.cjs`
- `tests/*Test.java`: compile with `javac` together with `UpdateInfo`, `UpdateDownload`, `Store` and `SharedFiles`, then run each class.
- `scripts/device-test.sh`: a real backup and restore on an emulator. GitHub runs it on Android 11 and 15.

## Publishing

See `RELEASING.md`. Versions are `1.0.YYYYMMDD.NNN`, with a `b` at the end for a beta (a pre-release). Always raise `versionCode`.
