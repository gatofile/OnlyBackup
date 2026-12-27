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


def shell(command, check=True):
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


usual = holder()
print("messaging app:", usual, flush=True)
assert usual and usual != APP, "no usual messaging app"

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
tap("Start")
answer_android("Backup finished|Default SMS app", 120)
tap("Skip these", 3, optional=True)
assert find("Backup finished", 120), f"no backup: {words()}"
picture("backed-up")
report = "\n".join(words())
assert "Text messages: 3" in report, f"the messages are not in the backup: {report}"
tap("OK")

# The person deletes every message.
shell("content delete --uri content://sms")
assert messages() == [], "messages were not deleted"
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

assert find("Restore finished", 180), f"the restore did not finish: {words()}"
picture("restored")
print("result:", [text for text in words() if text][:30], flush=True)
assert messages() == seeded, f"messages after the restore: {messages()}"
assert shell("ls /sdcard/DCIM/Camera/ui-smoke.jpg", check=False).endswith("ui-smoke.jpg"), "the photo did not come back"

# The pop-up that gives the messages back.
assert find("Switch your messaging app back", 15), f"no pop-up: {words()}"
picture("pop-up")
tap("Switch back( to .*)?", last=True)
time.sleep(10)
assert holder() == usual, f"the messaging app is {holder()!r}, not {usual!r}"
assert shell(f"pidof {APP}", check=False), "OnlyBackup closed"

# And the messaging app shows them.
shell(f"monkey -p {usual} -c android.intent.category.LAUNCHER 1")
for _ in range(4):
    tap("Use without an account|Use without account|Got it|Not now|Skip|No thanks|Done|OK", 4, optional=True)
shown = find(".*smoke (received|sent|other).*", 30)
picture("messaging-app")
assert shown, f"the messaging app does not show the restored messages: {words()}"
assert messages() == seeded, "messages were lost after switching back"
print("PASS: backed up, deleted, restored and shown in the messaging app", flush=True)
