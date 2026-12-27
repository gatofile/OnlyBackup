#!/usr/bin/env bash
# Backs up and restores on a running emulator. scripts/device-test.sh APP.apk MESSAGES-APP.apk TEST.apk
# It starts with the version without messages and changes to the one with them, as the switch in the settings does.
set -euo pipefail
mkdir -p device-results
instrument() { adb shell am instrument -w -r "$@" app.onlybackup.test/app.onlybackup.SmokeInstrumentation; }
pictures() {
    for name in "$@"; do
        adb pull "/sdcard/Android/data/app.onlybackup/files/$name.png" device-results/ || true
    done
}

# The emulator's own launcher sometimes hangs, and its "isn't responding" box would cover what is looked at.
adb shell settings put global hide_error_dialogs 1
adb install -g "$1"
adb install -g "$3"
adb shell appops set --uid app.onlybackup MANAGE_EXTERNAL_STORAGE allow
instrument -e screens true | tee device-results/first.txt
pictures welcome plain-home plain-more
grep -q '^PASS' device-results/first.txt

# The same version code, so Android installs one version over the other.
adb install -r -g "$2"
adb shell appops set --uid app.onlybackup MANAGE_EXTERNAL_STORAGE allow
adb shell appops set app.onlybackup WRITE_SETTINGS allow
for permission in READ_CONTACTS WRITE_CONTACTS READ_CALL_LOG WRITE_CALL_LOG READ_SMS READ_CALENDAR WRITE_CALENDAR; do
    adb shell pm grant app.onlybackup "android.permission.$permission"
done
# Android 13 added these.
for permission in POST_NOTIFICATIONS READ_MEDIA_IMAGES; do
    adb shell pm grant app.onlybackup "android.permission.$permission" 2>/dev/null || true
done
# Who has the messages. Android 11 has no "get-role-holders".
holder() {
    adb shell dumpsys role | tr -d '\r' |
        awk '/name=android.app.role.SMS$/ { found = 1; next } /name=/ { found = 0 } found && /holders=/ { sub(/.*holders=/, ""); print; found = 0 }'
}
usual=$(holder)
adb shell cmd role add-role-holder android.app.role.SMS app.onlybackup
# For the log when messages cannot be restored.
adb shell cmd role get-role-holders android.app.role.SMS || true
adb shell appops get app.onlybackup | grep -i -E 'sms|cell|wap|mms' || true
instrument | tee device-results/test.txt
adb logcat -d -v time AndroidRuntime:E OnlyBackup:V SmsApplication:V '*:S' > device-results/log.txt || true
pictures home settings more folder
grep -q '^PASS' device-results/test.txt || { cat device-results/log.txt; exit 1; }

# Hand the messages back with the button. The app stays open, having asked for all the SMS permissions itself.
echo "messaging app before: $usual"
test -n "$usual"
test "$(holder)" = app.onlybackup
adb shell am start -W -n app.onlybackup/.MainActivity
sleep 5
adb shell uiautomator dump /sdcard/screen.xml
adb exec-out cat /sdcard/screen.xml > device-results/screen.xml
read -r x y < <(python3 -c '
import re, sys
found = re.search(r"text=\"Switch back[^\"]*\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", open("device-results/screen.xml").read())
a, b, c, d = map(int, found.groups())
print((a + c) // 2, (b + d) // 2)')
adb exec-out screencap -p > device-results/switch-back.png
adb shell input tap "$x" "$y"
for _ in $(seq 40); do [ "$(holder)" = "$usual" ] && break; sleep 1; done
sleep 3
adb exec-out screencap -p > device-results/switched.png
echo "messaging app now: $(holder), before: $usual, OnlyBackup still running: $(adb shell pidof app.onlybackup || echo no)"
test "$(holder)" = "$usual"
adb shell pidof app.onlybackup
# And back to the version without messages.
adb install -r "$1"
adb shell dumpsys package app.onlybackup > device-results/package.txt
if grep -q 'android.permission.READ_SMS' device-results/package.txt; then echo "Messages stayed allowed"; exit 1; fi

# The same as a person does it, on the screen. Android 13 and newer may also refuse a downloaded app the SMS role.
python3 scripts/ui-test.py "$2" 2>&1 | tee device-results/ui.txt
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -ge 33 ]; then
    python3 scripts/ui-test.py "$2" restricted 2>&1 | tee device-results/restricted.txt
fi
