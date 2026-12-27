# OnlyBackup

A backup of your Android phone that stays on your phone, and puts things back when you need it. No root, no account,
nothing uploaded.

[Releases](https://github.com/gatofile/OnlyBackup/releases) · Android 8.0+

## What it saves

- Photos, videos, music, documents and all other files in the phone's storage, also WhatsApp's media and its own local backups
- Contacts with their photos, groups, own ringtones and "send to voicemail"
- Blocked numbers, in the version with messages, if you choose them (OnlyBackup is the default SMS app for a moment)
- The files of an SD card, with the photos, music and documents
- Call history
- SMS and MMS, in the version with messages
- Calendar events and reminders
- The installed apps (their APK files)
- Wallpapers, ringtone and notification sounds, brightness and screen timeout

## Backing up and restoring

A backup is made when you tap **Back up now**: there is no automatic one, as Android may need you for its questions.
**Backup reminder** can send a notification every day or every week when one is due.

After a restore, OnlyBackup lists what it did not restore and why. What you deleted may still be in the recycle bin of
the app that showed it; restore it from there.

## What Android does not allow

Without root no app can read what is inside other apps (logins, game progress, chats kept inside the app), Wi-Fi
passwords, or the phone's alarms. Restoring messages needs OnlyBackup to be the default SMS app for a moment.
Android asks before it installs each restored app. When OnlyBackup was the default SMS app for a backup or a restore,
a pop-up gives your messaging app back afterwards. For a downloaded app, Android 15 and newer may not let you allow
"change system settings", which sounds and brightness need, until you allow restricted settings in the app settings.

## Two versions

The download on the release page asks for nothing about messages. The other version also backs up text messages and
blocked numbers. Switch **More settings → Message backups** on or off and the app downloads the other one and Android
installs it over the first; backups and settings stay. Google Play Protect may refuse to install a downloaded app that
can read text messages, as the message version can.

## Where the backups are

In the `OnlyBackup` folder of the phone's storage. Files that did not change are kept only once. The folder survives
uninstalling the app, but **not a factory reset or a lost phone**: copy it to a computer or memory card for that,
and put it back in the storage to restore. It is not encrypted, so apps with access to all files can read it.

## Settings and updates

Black theme, accent colors, 32 languages, a reminder to back up, how many backups to keep, and updates
from GitHub releases with optional beta versions.

## Build

JDK 17 or newer, Android SDK Platform 37.2 and Build Tools 36.0.0: `./gradlew :app:assembleDebug`.
See [Publishing releases](RELEASING.md).

## License

[GNU GPL v3](LICENSE), based on [OnlyLive](https://github.com/gatofile/OnlyLive). See [third-party notices](THIRD_PARTY_NOTICES.txt).
