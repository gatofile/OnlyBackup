# Publishing OnlyBackup updates

1. Increase `versionCode` and update both `versionName`s in `app/build.gradle`: the one with text messages has an `M` after
   the number (`1.0.20261227.005b` and `1.0.20261227.005Mb`). Both are one release, tagged without the `M`. The one with
   messages is not on the release page: the workflow puts it on the `message-version` branch, where the app gets it. Keep the
   app ID `app.onlybackup`.
  
2. Write `release-notes/<version>.txt` (1 to 1500 characters) and run
   `python3 scripts/update-history.py --stable <version>`. It saves the notes in the app for What's new.
   Leave out `--stable` for a beta, whose version ends in `b`.
3. Rename the latest `.github/workflows/build-release-*.yml` and change the versions in it. Pushed to a `claude/` branch it
   builds, signs and tests the app, and so does every later change to the app, its scripts or its tests. Pushed to `main`
   it also publishes the release: the APK the branch tested when the code is exactly the same, so merge without further
   changes. Otherwise it builds and tests again first. A version that is out already is left alone.
   A version that ends in `b` becomes a pre-release. Any other becomes the latest stable release, which the app finds at
   `/releases/latest/download/update.json`.

**Sign OnlyBackup release** signs a draft by hand instead: attach the unsigned APKs as `OnlyBackup-unsigned.apk` and
`OnlyBackup-messages-unsigned.apk` to a draft release with the matching tag, run it on `main`, and publish the draft as the latest stable release after it passes.

## Signing key

GitHub signs the app itself. The key is in the repository's Actions secrets `ONLYBACKUP_RELEASE_KEYSTORE_B64` and
`ONLYBACKUP_RELEASE_KEYSTORE_PASSWORD` (Settings, Secrets and variables, Actions), and the workflow checks the certificate.
Secrets cannot be read back, so keep a copy of the key somewhere safe: without it no update installs over the app.
It must never be a file in this repository.
