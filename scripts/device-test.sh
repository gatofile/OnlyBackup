#!/usr/bin/env bash
# Backs up and restores on a running emulator. scripts/device-test.sh APP.apk TEST.apk
set -euo pipefail
mkdir -p device-results
adb install -g "$1"
adb install -g "$2"
adb shell appops set --uid app.onlybackup MANAGE_EXTERNAL_STORAGE allow
adb shell appops set app.onlybackup WRITE_SETTINGS allow
for permission in READ_CONTACTS WRITE_CONTACTS READ_CALL_LOG WRITE_CALL_LOG READ_SMS READ_CALENDAR WRITE_CALENDAR; do
    adb shell pm grant app.onlybackup "android.permission.$permission"
done
# Android 13 added these.
for permission in POST_NOTIFICATIONS READ_MEDIA_IMAGES; do
    adb shell pm grant app.onlybackup "android.permission.$permission" 2>/dev/null || true
done
adb shell cmd role add-role-holder android.app.role.SMS app.onlybackup
# For the log when messages cannot be restored.
adb shell cmd role get-role-holders android.app.role.SMS || true
adb shell appops get app.onlybackup | grep -i -E 'sms|cell|wap|mms' || true
adb shell am instrument -w -r app.onlybackup.test/app.onlybackup.SmokeInstrumentation | tee device-results/test.txt
adb logcat -d -v time AndroidRuntime:E OnlyBackup:V SmsApplication:V '*:S' > device-results/log.txt || true
for name in home settings more folder; do
    adb pull "/sdcard/Android/data/app.onlybackup/files/$name.png" device-results/ || true
done
grep -q '^PASS' device-results/test.txt || { cat device-results/log.txt; exit 1; }
