#!/usr/bin/env python3
"""Does what a person does, by tapping the screen: sets up, backs up, loses the messages, restores, switches back.

ui-test.py MESSAGES-APP.apk [restricted]
With "restricted", Android refuses the default SMS app as it may for a downloaded app, and the app has to say so.
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as XML

APP = "app.onlybackup"
apk = sys.argv[1]
restricted = sys.argv[2:] == ["restricted"]
step = 0


def adb(*words, check=True):
    done = subprocess.run(["adb", *words], capture_output=True, text=True, errors="replace")
    if check and done.returncode:
        raise RuntimeError(f"adb {' '.join(words)}: {done.stdout}{done.stderr}")
    return done.stdout.strip()


# Android 11 lets only root into the call history; as root it would refuse the messages, so only for that.
ROOT = ""


def shell(command, check=True):
    if "content://call_log" in command or "blockednumber" in command:
        command = ROOT + command
    return adb("shell", command, check=check)


def screen():
    shell("uiautomator dump /sdcard/ui.xml", check=False)
    try:
        root = XML.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml"))
    except XML.ParseError:
        return []
    found = []
    for node in root.iter("node"):
        a, b, c, d = map(int, re.findall(r"\d+", node.get("bounds", "[0,0][0,0]")))
        found.append((node.get("text") or node.get("content-desc") or "", (a + c) // 2, (b + d) // 2, node))
    return found


def picture(name):
    global step
    step += 1
    prefix = "restricted" if restricted else "ui"
    with open(f"device-results/{prefix}-{step:02}-{name}.png", "wb") as out:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=out)


def words():
    return [text for text, *_ in screen() if text]


def find(pattern, wait=20, last=False):
    end = time.time() + wait
    while True:
        hits = [node for node in screen() if re.fullmatch(pattern, node[0], re.I | re.S)]
        if hits:
            return hits[-1 if last else 0]
        if time.time() > end:
            return None
        time.sleep(1)


def tap(pattern, wait=20, optional=False, last=False):
    hit = find(pattern, wait, last)
    if not hit:
        if optional:
            return False
        picture("stuck")
        raise AssertionError(f"Nothing to tap for /{pattern}/. On screen: {words()}")
    print(f"tap: {hit[0][:70]!r}", flush=True)
    shell(f"input tap {hit[1]} {hit[2]}")
    time.sleep(1.5)
    return True


def messages():
    return sorted(re.findall(r"body=(smoke [^,\n]*)", shell("content query --uri content://sms --projection body")))


def rows(uri, where=""):
    found = shell(f"content query --uri '{uri}' --projection _id" + (f' --where "{where}"' if where else "") + " 2>&1")
    if "Row:" not in found and "No result found" not in found:
        print("query:", uri, found[:600], flush=True)
    return len(re.findall(r"^Row:", found, re.M))


CONTACTS = "content://com.android.contacts/raw_contacts?caller_is_syncadapter=true"
CALENDARS = "content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=uitest&account_type=LOCAL"
# What is looked for, and how to delete it all as its owner could.
OTHERS = {
    "contacts": ("content://com.android.contacts/data", "data1='Uitest Person'", CONTACTS),
    "calls": ("content://call_log/calls", "duration=77", "content://call_log/calls"),
    "blocked": ("content://com.android.blockednumber/blocked", "", ""),
    "calendar": ("content://com.android.calendar/events", "title='Uitest party' AND deleted=0",
                 "content://com.android.calendar/events"),
}


def insert(uri, *values):
    said = shell(f"content insert --uri '{uri}' " + " ".join(f"--bind '{value}'" for value in values) + " 2>&1")
    if said:
        print("insert:", uri, said[:600], flush=True)


def last_id(uri):
    return max(map(int, re.findall(r"_id=(\d+)", shell(f"content query --uri '{uri}' --projection _id"))))


BLOCKED = "content://com.android.blockednumber/blocked"


def delete_others():
    for number in re.findall(r"_id=(\d+)", shell(f"content query --uri {BLOCKED} --projection _id")):
        shell(f"content delete --uri {BLOCKED}/{number}")
    shell(f"content delete --uri '{CONTACTS}'")
    shell("content delete --uri content://call_log/calls")
    # Events are only really deleted one by one, as the calendar's own owner.
    events = shell("content query --uri content://com.android.calendar/events --projection _id")
    for event in re.findall(r"_id=(\d+)", events):
        said = shell(f"content delete --uri 'content://com.android.calendar/events/{event}?caller_is_syncadapter=true"
                     "&account_name=uitest&account_type=LOCAL' 2>&1")
        if said:
            print("delete:", said[:600], flush=True)


def add_others():
    delete_others()
    insert("content://com.android.contacts/raw_contacts", "account_name:n:", "account_type:n:")
    raw = last_id("content://com.android.contacts/raw_contacts")
    insert("content://com.android.contacts/data", f"raw_contact_id:i:{raw}",
           "mimetype:s:vnd.android.cursor.item/name", "data1:s:Uitest Person")
    insert(BLOCKED, "original_number:s:+351910000009")
    insert("content://call_log/calls", "number:s:+351910000001", "type:i:1", "date:l:1700000000000", "duration:i:77")
    insert(CALENDARS, "account_name:s:uitest", "account_type:s:LOCAL", "name:s:Uitest", "calendar_displayName:s:Uitest",
           "calendar_access_level:i:700", "ownerAccount:s:uitest")
    insert("content://com.android.calendar/events", f"calendar_id:i:{last_id('content://com.android.calendar/calendars')}",
           "title:s:Uitest party", "dtstart:l:1800000000000", "dtend:l:1800000360000", "eventTimezone:s:UTC")


def others():
    return {name: rows(uri, where) for name, (uri, where, _) in OTHERS.items()}


def see(pattern, wait=20):
    """Scrolls the screen until it shows this."""
    end = time.time() + wait
    while True:
        for _ in range(5):
            if find(pattern, 1):
                return True
            shell("input swipe 500 1700 500 800 300")
            time.sleep(1)
        for _ in range(6):
            shell("input swipe 500 800 500 1900 200")
        if time.time() > end:
            return False


def take_the_messages():
    """Android's own question, then the pop-up's way back."""
    tap("Continue", 10)
    tap("OnlyBackup", 15, last=True)
    tap("Set as default|Set default|Yes", 10, optional=True)


def give_back():
    tap("Switch back( to .*)?", last=True)
    end = time.time() + 40
    while holder() != usual and time.time() < end:
        time.sleep(1)
    assert holder() == usual, f"the messaging app is {holder()!r}, not {usual!r}"
    if not shell(f"pidof {APP}", check=False):
        # Everything is done by now, so this is told and does not fail the test.
        print("note: Android closed OnlyBackup while it gave the messages back", flush=True)
        shell(f"am start -W -n {APP}/.MainActivity")


def holder():
    text = shell("dumpsys role")
    part = text.split("name=android.app.role.SMS\n", 1)[-1].split("name=", 1)[0]
    found = re.search(r"holders=(\S+)", part)
    return found.group(1) if found else ""


def answer_android(until, wait=60):
    """Says yes to Android's permission questions until the app shows what is waited for."""
    end = time.time() + wait
    while time.time() < end:
        if find(until, 2):
            return
        tap("Allow|While using the app|Allow all the time|Allow all", 2, optional=True)
    picture("stuck")
    raise AssertionError(f"Waiting for /{until}/. On screen: {words()}")


# Android 11 lets the shell into the call history only as root.
if int(shell("getprop ro.build.version.sdk")) <= 30:
    ROOT = "su 0 "
usual = holder()
print("messaging app:", usual, flush=True)
assert usual and usual != APP, "no usual messaging app"

# The test package is the installed app that goes into the backup.
if "package:app.onlybackup.test" not in shell("pm list packages app.onlybackup.test"):
    adb("install", sys.argv[1].replace("apk/messages/debug/app-messages-debug.apk",
                                       "apk/androidTest/messages/debug/app-messages-debug-androidTest.apk"))
# A fresh install with nothing allowed, as on a phone.
adb("uninstall", APP, check=False)
shell("rm -rf /sdcard/OnlyBackup")
adb("install", apk)

# Messages that were received and sent, as the phone's messaging app keeps them.
shell("appops set --uid com.android.shell WRITE_SMS allow")
shell("content delete --uri content://sms")
# Picture messages of the tests before this one.
shell("content delete --uri content://mms")
for address, body, kind in (("+351910000001", "smoke received", 1), ("+351910000001", "smoke sent", 2), ("+351910000003", "smoke other", 1)):
    shell(f"content insert --uri content://sms --bind address:s:{address} --bind 'body:s:{body}' --bind type:i:{kind} --bind read:i:1 --bind date:l:1700000100000")
seeded = messages()
assert len(seeded) == 3, f"could not add messages: {seeded}"
shell("mkdir -p /sdcard/DCIM/Camera && echo picture > /sdcard/DCIM/Camera/ui-smoke.jpg")

add_others()
before = others()
print("on the phone:", before, flush=True)
assert all(before.values()), f"nothing to lose and get back: {before}"

shell(f"am start -W -n {APP}/.MainActivity")
picture("welcome")
tap("Set up")
answer_android("Access to your files|Back up now")
tap("Allow access", 10, optional=True)
if not find("Back up now", 3):
    tap("Allow access to manage all files|Allow management of all files", 15)
    shell("input keyevent BACK")
picture("home")

tap("Back up now")
picture("choose")
# Blocked numbers are off until chosen, and need OnlyBackup to be the SMS app for a moment.
tap("Blocked numbers")
tap("Start")
answer_android("Default SMS app", 60)
take_the_messages()
assert find("Switch your messaging app back", 120), f"no backup: {words()}"
picture("backed-up")
report = "\n".join(words())
give_back()
if see("Backup finished", 5):
    report = "\n".join(words())
    assert "Text messages: 3" in report and "Blocked numbers: 1" in report, f"the backup is missing something: {report}"
    tap("OK")
# An installed app that will have to come back.
assert "package:app.onlybackup.test" in shell("pm list packages app.onlybackup.test")
adb("uninstall", "app.onlybackup.test")

# The person deletes every message.
shell("content delete --uri content://sms")
assert messages() == [], "messages were not deleted"
delete_others()
assert not any(others().values()), f"not deleted: {others()}"
shell("rm /sdcard/DCIM/Camera/ui-smoke.jpg")

if restricted:
    shell(f"appops set {APP} ACCESS_RESTRICTED_SETTINGS deny")


def restore():
    tap(r".* · [\d.,]+ ?[kMG]?B")
    tap("Restore", last=True)
    picture("restore-choose")
    tap("Restore", last=True)
    answer_android("Default SMS app|Restoring|Restore finished|Phone settings|Not allowed")
    tap("Continue", 5, optional=True)


restore()
# Android's own question: which app is to have the messages.
chosen = tap("OnlyBackup", 15, optional=True, last=True)
picture("android-asks")
if chosen:
    tap("Set as default|Set default|Yes", 10, optional=True)

if restricted:
    tap("OK|Got it|Close", 5, optional=True)
    picture("refused")
    assert holder() != APP, "Android did not refuse, so this shows nothing"
    assert find("Not the default SMS app", 20), f"nothing says why the messages were left out: {words()}"
    print("PASS restricted: the app says that Android refused", flush=True)
    sys.exit()

# Sounds and brightness need one more yes in Android's settings; the restore goes on by itself afterwards.
if tap("Allow", 8, optional=True):
    picture("system-settings")
    tap("Allow modifying system settings|Allow changing system settings", 10, optional=True)
    shell("input keyevent BACK")

# The pop-up that gives the messages back comes over the result.
assert find("Switch your messaging app back", 180), f"the restore did not finish: {words()}"
picture("pop-up")
assert messages() == seeded, f"messages after the restore: {messages()}"
give_back()

assert see("Restore finished"), f"no result: {words()}"
picture("restored")
assert shell("ls /sdcard/DCIM/Camera/ui-smoke.jpg", check=False).endswith("ui-smoke.jpg"), "the photo did not come back"
after = others()
assert all(after.values()), f"not restored: {after}"
# What was left alone is said, and the result is still there when the app was closed.
assert see("Already on this phone, so not restored:.*"), f"nothing says what was left alone: {words()}"
shell(f"am force-stop {APP}")
shell(f"am start -W -n {APP}/.MainActivity")
assert see("Restore finished"), f"the result was lost: {words()}"

# The app that was uninstalled: it is said to be missing, and installs.
assert see("Apps not installed yet: .*"), f"nothing says an app is missing: {words()}"
assert see("Install apps")
tap("Install apps")
tap("Install all missing")
if tap("Allow from this source", 10, optional=True):
    shell("input keyevent BACK")
tap("Install|Install anyway", 30, last=True)
end = time.time() + 60
while "package:app.onlybackup.test" not in shell("pm list packages app.onlybackup.test") and time.time() < end:
    tap("Install anyway|OK", 2, optional=True)
picture("app-installed")
assert "package:app.onlybackup.test" in shell("pm list packages app.onlybackup.test"), f"the app was not installed: {words()}"
tap("Done", 3, optional=True)

# And the messaging app shows them.
shell(f"monkey -p {usual} -c android.intent.category.LAUNCHER 1")
for _ in range(4):
    tap("Use Messages without an account|Use without an account|Use without account|Got it|Not now|Skip|No thanks|Done|OK", 4, optional=True)
shown = find(".*smoke (received|sent|other).*", 30)
picture("messaging-app")
assert shown, f"the messaging app does not show the restored messages: {words()}"
assert messages() == seeded, "messages were lost after switching back"
print("PASS: backed up, deleted, restored and shown in the messaging app", flush=True)
