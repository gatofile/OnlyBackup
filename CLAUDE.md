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
- There is no automatic backup, as a backup needs the person. A notification can remind them instead.
- The first opening shows a calm welcome screen. It has only "Set up", as the owner wants no way
  around it, and Android's permission questions come only after that tap, never by themselves. What was refused is off in the backup, and switching it on asks.
- There are two versions of the same app: `…b` without anything about messages, and `…Mb` with text messages and blocked
  numbers (Play Protect may block installing that one). The switch "Message backups" in the settings changes between them.
  Both have the same version code, so that each installs over the other. Updates keep to the version that is installed.
  The release page offers only the version without messages; the other one is on the `message-version` branch and is
  meant to be got through the app's switch.
- After a backup or restore that made OnlyBackup the default SMS app, a pop-up offers to switch back.
- The signing key lives in GitHub's Actions secrets, so that GitHub can sign every update.

## Where things are

- `app/src/main/java/app/onlybackup/`: `MainActivity` (screen and settings), `Backups` (makes and restores), `Store` (the folder on the phone),
  one class for each kind of data (`Contacts`, `Calls`, `Blocked`, `Messages`, `Calendars`, `Apps`, `PhoneSettings`), `Update*` (updates from GitHub releases).
- `app/src/messages/`: the manifest and the classes that only the message version has. `BuildConfig.MESSAGES` and
  `Kind.offered()` say which one runs.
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
