package app.onlybackup;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.*;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/**
 * A real backup and restore on a real Android: puts things on the phone, saves them, removes them, puts them
 * back and looks. scripts/device-test.sh gives the permissions first and makes the app the default SMS app.
 * With "-e screens true" it only looks at the first opening, as on the version without messages.
 */
public final class SmokeInstrumentation extends Instrumentation {
    private Context app;
    private ContentResolver resolver;
    private boolean screensOnly;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); screensOnly = "true".equals(arguments.getString("screens")); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            app = getTargetContext();
            resolver = app.getContentResolver();
            if (screensOnly) firstOpening();
            else {
                backupAndRestore();
                screens();
                // Last, as it removes the backups.
                reminder();
            }
            result.putString("stream", "\nmemory card: " + (Backups.card(app) != null) + "\nPASS\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failed) {
            StringWriter trace = new StringWriter();
            failed.printStackTrace(new PrintWriter(trace));
            result.putString("stream", "\nFAIL " + trace + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private int count(Uri uri, String where) {
        try (Cursor cursor = resolver.query(uri, null, where, null, null)) { return cursor.getCount(); }
    }

    private File file(String path) { return new File(Backups.phone(), path); }

    private void write(String path, String text) throws IOException {
        file(path).getParentFile().mkdirs();
        Files.write(file(path).toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private Job run(boolean restoring, String id) {
        Job job = new Job(restoring, new ArrayList<>(Arrays.asList(Kind.values())), id);
        Backups.run(app, job);
        check(job.failure == null, "job failed: " + job.failure);
        check(job.problems.isEmpty(), "problems: " + job.problems);
        return job;
    }

    private static int of(Job job, Kind kind) { return job.counts.getOrDefault(kind, 0); }

    private void backupAndRestore() throws Exception {
        check(MainActivity.hasStorage(app), "no access to files");
        Store.delete(Backups.store().root);

        write("DCIM/Camera/smoke.jpg", "a picture");
        write("Music/smoke.mp3", "a song");
        write("Documents/smoke notes.txt", "notes");

        ArrayList<ContentProviderOperation> contact = new ArrayList<>();
        contact.add(ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
            .withValue("account_type", null).withValue("account_name", null).build());
        contact.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).withValueBackReference("raw_contact_id", 0)
            .withValue("mimetype", StructuredName.CONTENT_ITEM_TYPE).withValue("data1", "Ada Smoke").build());
        contact.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).withValueBackReference("raw_contact_id", 0)
            .withValue("mimetype", Phone.CONTENT_ITEM_TYPE).withValue("data1", "+351 910 000 001").withValue("data2", 2).build());
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        Bitmap picture = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888);
        picture.eraseColor(0xff00aff0);
        picture.compress(Bitmap.CompressFormat.PNG, 100, png);
        contact.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).withValueBackReference("raw_contact_id", 0)
            .withValue("mimetype", Photo.CONTENT_ITEM_TYPE).withValue("data15", png.toByteArray()).build());
        ContentValues family = new ContentValues();
        family.put("title", "Smoke family");
        long group = ContentUris.parseId(resolver.insert(ContactsContract.Groups.CONTENT_URI, family));
        contact.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).withValueBackReference("raw_contact_id", 0)
            .withValue("mimetype", "vnd.android.cursor.item/group_membership").withValue("data1", group).build());
        resolver.applyBatch(ContactsContract.AUTHORITY, contact);
        ContentValues voicemail = new ContentValues();
        voicemail.put("send_to_voicemail", 1);
        resolver.update(ContactsContract.RawContacts.CONTENT_URI, voicemail, null, null);

        ContentValues blocked = new ContentValues();
        blocked.put("original_number", "+351910000002");
        resolver.insert(android.provider.BlockedNumberContract.BlockedNumbers.CONTENT_URI, blocked);

        File card = Backups.card(app);
        if (card != null) {
            new File(card, "Smoke").mkdirs();
            Files.write(new File(card, "Smoke/card.txt").toPath(), "on the card".getBytes(StandardCharsets.UTF_8));
        }

        ContentValues call = new ContentValues();
        call.put("number", "+351910000001"); call.put("type", 1); call.put("date", 1_700_000_000_000L); call.put("duration", 42);
        resolver.insert(CallLog.Calls.CONTENT_URI, call);

        Uri calendars = CalendarContract.Calendars.CONTENT_URI.buildUpon().appendQueryParameter("caller_is_syncadapter", "true")
            .appendQueryParameter("account_name", "smoke").appendQueryParameter("account_type", "LOCAL").build();
        ContentValues calendar = new ContentValues();
        calendar.put("account_name", "smoke"); calendar.put("account_type", "LOCAL"); calendar.put("name", "Smoke");
        calendar.put("calendar_displayName", "Smoke"); calendar.put("calendar_access_level", 700); calendar.put("ownerAccount", "smoke");
        long calendarId = ContentUris.parseId(resolver.insert(calendars, calendar));
        ContentValues event = new ContentValues();
        event.put("calendar_id", calendarId); event.put("title", "Smoke party"); event.put("dtstart", 1_800_000_000_000L);
        event.put("dtend", 1_800_000_360_000L); event.put("eventTimezone", "UTC");
        long eventId = ContentUris.parseId(resolver.insert(CalendarContract.Events.CONTENT_URI, event));
        ContentValues reminder = new ContentValues();
        reminder.put("event_id", eventId); reminder.put("minutes", 15); reminder.put("method", 1);
        resolver.insert(CalendarContract.Reminders.CONTENT_URI, reminder);

        ContentValues sms = new ContentValues();
        sms.put("address", "+351910000001"); sms.put("body", "hello from smoke"); sms.put("date", 1_700_000_100_000L);
        sms.put("type", 1); sms.put("read", 1);
        check(resolver.insert(Uri.parse("content://sms"), sms) != null, "the test could not add an SMS");

        ContentValues mms = new ContentValues();
        mms.put("date", 1_700_000_200L); mms.put("msg_box", 1); mms.put("m_type", 132); mms.put("read", 1);
        mms.put("ct_t", "application/vnd.wap.multipart.related");
        long mmsId = ContentUris.parseId(resolver.insert(Uri.parse("content://mms"), mms));
        ContentValues part = new ContentValues();
        part.put("ct", "image/png"); part.put("cl", "smoke.png");
        Uri added = resolver.insert(Uri.parse("content://mms/" + mmsId + "/part"), part);
        try (OutputStream out = resolver.openOutputStream(added)) { out.write(png.toByteArray()); }
        ContentValues from = new ContentValues();
        from.put("address", "+351910000001"); from.put("type", 137); from.put("charset", 106);
        resolver.insert(Uri.parse("content://mms/" + mmsId + "/addr"), from);

        // Phone settings: a sound of its own, two settings and a wallpaper.
        Files.createDirectories(file("Ringtones").toPath());
        Files.write(file("Ringtones/smoketone.wav").toPath(), tone());
        final Uri[] tone = {null};
        java.util.concurrent.CountDownLatch scanned = new java.util.concurrent.CountDownLatch(1);
        android.media.MediaScannerConnection.scanFile(app, new String[]{file("Ringtones/smoketone.wav").getPath()}, null,
            (path, uri) -> { tone[0] = uri; scanned.countDown(); });
        check(scanned.await(30, java.util.concurrent.TimeUnit.SECONDS) && tone[0] != null, "the tone was not scanned");
        android.media.RingtoneManager.setActualDefaultRingtoneUri(app, android.media.RingtoneManager.TYPE_NOTIFICATION, tone[0]);
        setting("screen_brightness", "77");
        setting("screen_off_timeout", "120000");
        wallpaper(0xffff0000);

        Job backup = run(false, null);
        for (Kind kind : new Kind[]{Kind.PHOTOS, Kind.MUSIC, Kind.FILES, Kind.CONTACTS, Kind.CALLS, Kind.BLOCKED, Kind.MESSAGES, Kind.CALENDAR, Kind.SETTINGS})
            check(of(backup, kind) > 0, "nothing saved for " + kind);
        check(Backups.list().size() == 1, "one backup listed");

        // A second one copies nothing again.
        long before = size(new File(Backups.store().root, "files"));
        Thread.sleep(1100);
        run(false, null);
        check(size(new File(Backups.store().root, "files")) == before, "unchanged contents were copied again");

        file("DCIM/Camera/smoke.jpg").delete();
        file("Music/smoke.mp3").delete();
        write("Documents/smoke notes.txt", "changed since");
        resolver.delete(ContactsContract.RawContacts.CONTENT_URI.buildUpon().appendQueryParameter("caller_is_syncadapter", "true").build(), null, null);
        resolver.delete(CallLog.Calls.CONTENT_URI, null, null);
        resolver.delete(ContactsContract.Groups.CONTENT_URI.buildUpon().appendQueryParameter("caller_is_syncadapter", "true").build(), "title=?", new String[]{"Smoke family"});
        android.provider.BlockedNumberContract.unblock(app, "+351910000002");
        if (card != null) new File(card, "Smoke/card.txt").delete();
        resolver.delete(calendars, "account_name=?", new String[]{"smoke"});
        resolver.delete(Uri.parse("content://sms"), null, null);
        resolver.delete(Uri.parse("content://mms"), null, null);

        setting("screen_brightness", "200");
        setting("screen_off_timeout", "30000");
        android.media.RingtoneManager.setActualDefaultRingtoneUri(app, android.media.RingtoneManager.TYPE_NOTIFICATION, null);
        file("Ringtones/smoketone.wav").delete();
        wallpaper(0xff0000ff);

        Job restore = run(true, backup.id);
        check("77".equals(android.provider.Settings.System.getString(resolver, "screen_brightness")), "brightness");
        check("120000".equals(android.provider.Settings.System.getString(resolver, "screen_off_timeout")), "screen timeout");
        Uri sound = android.media.RingtoneManager.getActualDefaultRingtoneUri(app, android.media.RingtoneManager.TYPE_NOTIFICATION);
        check(sound != null && "smoketone".equals(PhoneSettings.title(app, sound)), "notification sound: " + sound);
        try (android.os.ParcelFileDescriptor paper = android.app.WallpaperManager.getInstance(app)
                .getWallpaperFile(android.app.WallpaperManager.FLAG_SYSTEM)) {
            int colour = android.graphics.BitmapFactory.decodeFileDescriptor(paper.getFileDescriptor()).getPixel(5, 5);
            check(android.graphics.Color.red(colour) > 200 && android.graphics.Color.blue(colour) < 60, "wallpaper: " + Integer.toHexString(colour));
        }
        check(count(CalendarContract.Reminders.CONTENT_URI, "minutes=15") >= 1, "reminder");
        check(new String(Files.readAllBytes(file("DCIM/Camera/smoke.jpg").toPath()), StandardCharsets.UTF_8).equals("a picture"), "photo");
        check(file("Music/smoke.mp3").isFile(), "music");
        check(file("Documents/smoke notes (restored).txt").isFile(), "a changed file must be kept, and the old one put beside it");
        check(of(restore, Kind.CONTACTS) == 1, "contacts restored: " + of(restore, Kind.CONTACTS));
        check(count(ContactsContract.Data.CONTENT_URI, "data1='Ada Smoke'") == 1, "contact name");
        check(count(ContactsContract.Data.CONTENT_URI, "mimetype='" + Photo.CONTENT_ITEM_TYPE + "' AND data15 IS NOT NULL") == 1, "contact photo");
        check(count(CallLog.Calls.CONTENT_URI, "duration=42") == 1, "call");
        check(count(ContactsContract.Groups.CONTENT_URI, "title='Smoke family' AND deleted=0") == 1, "group");
        try (Cursor cursor = resolver.query(ContactsContract.Groups.CONTENT_URI, new String[]{"_id"}, "title='Smoke family' AND deleted=0", null, null)) {
            check(cursor.moveToFirst() && count(ContactsContract.Data.CONTENT_URI,
                "mimetype='vnd.android.cursor.item/group_membership' AND data1=" + cursor.getLong(0)) == 1, "group membership");
        }
        check(count(ContactsContract.RawContacts.CONTENT_URI, "send_to_voicemail=1 AND deleted=0") == 1, "send to voicemail");
        check(android.provider.BlockedNumberContract.isBlocked(app, "+351910000002"), "blocked number");
        if (card != null) check(new File(card, "Smoke/card.txt").isFile(), "the card's file");
        check(count(CalendarContract.Events.CONTENT_URI, "title='Smoke party' AND deleted=0") == 1, "event");
        check(count(Uri.parse("content://sms"), "body='hello from smoke'") == 1, "sms");
        check(count(Uri.parse("content://mms"), null) == 1, "mms");
        try (Cursor cursor = resolver.query(Uri.parse("content://mms/part"), new String[]{"_id"}, "ct='image/png'", null, null)) {
            check(cursor.moveToFirst(), "mms picture");
            try (InputStream in = resolver.openInputStream(Uri.parse("content://mms/part/" + cursor.getLong(0)))) {
                check(Store.copy(in, null, Store.NEVER).equals(Store.copy(new ByteArrayInputStream(png.toByteArray()), null, Store.NEVER)), "mms picture contents");
            }
        }

        // Restoring again must not double anything.
        Job again = run(true, backup.id);
        for (Kind kind : new Kind[]{Kind.PHOTOS, Kind.MUSIC, Kind.FILES, Kind.CONTACTS, Kind.CALLS, Kind.BLOCKED, Kind.MESSAGES, Kind.CALENDAR})
            check(of(again, kind) == 0, "restored twice: " + kind + " " + of(again, kind));
        // And it says what it left alone.
        for (Kind kind : new Kind[]{Kind.PHOTOS, Kind.MUSIC, Kind.FILES, Kind.CONTACTS, Kind.CALLS, Kind.BLOCKED, Kind.MESSAGES, Kind.CALENDAR})
            check(again.already.getOrDefault(kind, 0) > 0, "nothing said to be there already for " + kind);
        Job kept = LastRestore.load(app);
        check(kept != null && kept.already.equals(again.already), "the result is not kept");
        LastRestore.forget(app);
    }

    private void setting(String name, String value) throws Exception {
        android.provider.Settings.System.putString(resolver, name, value);
    }

    private void wallpaper(int colour) throws Exception {
        Bitmap picture = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888);
        picture.eraseColor(colour);
        android.app.WallpaperManager.getInstance(app).setBitmap(picture, null, true, android.app.WallpaperManager.FLAG_SYSTEM);
        Thread.sleep(3000);
    }

    /** A second of silence as a WAV file. */
    private static byte[] tone() {
        java.nio.ByteBuffer wav = java.nio.ByteBuffer.allocate(44 + 16000).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + 16000).put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII))
            .putInt(16).putShort((short)1).putShort((short)1).putInt(8000).putInt(16000).putShort((short)2).putShort((short)16)
            .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(16000);
        return wav.array();
    }

    /** The reminder shows when a backup is due, and only then. */
    private void reminder() throws Exception {
        android.app.NotificationManager manager = app.getSystemService(android.app.NotificationManager.class);
        long day = 24 * 60 * 60 * 1000L, now = System.currentTimeMillis();
        Choices.saved(app).edit().putInt("schedule", 2).putLong("remindSince", now - 30 * day).remove("reminded").commit();
        Reminder.schedule(app);
        check(app.getSystemService(android.app.job.JobScheduler.class).getPendingJob(2) != null, "no reminder planned");
        // The backups of this test were just made.
        Reminder.check(app);
        Thread.sleep(1000);
        check(!reminded(manager), "reminded right after a backup");
        Store.delete(Backups.store().root);
        Reminder.check(app);
        Thread.sleep(1000);
        check(reminded(manager), "no reminder although one is due");
        Reminder.done(app);
        Choices.saved(app).edit().putInt("schedule", 0).commit();
        Reminder.schedule(app);
        check(app.getSystemService(android.app.job.JobScheduler.class).getPendingJob(2) == null, "reminder still planned");
    }

    private static boolean reminded(android.app.NotificationManager manager) {
        for (android.service.notification.StatusBarNotification one : manager.getActiveNotifications())
            if (one.getId() == 2) return true;
        return false;
    }

    private static long size(File file) {
        File[] inside = file.listFiles();
        if (inside == null) return file.length();
        long total = 0;
        for (File one : inside) total += size(one);
        return total;
    }

    /** The version without messages, opened for the first time: the welcome screen, and nothing asked before a tap. */
    private void firstOpening() throws Exception {
        check(!Kind.offered().contains(Kind.MESSAGES) && !Kind.offered().contains(Kind.BLOCKED), "messages offered");
        String[] requested = app.getPackageManager().getPackageInfo(app.getPackageName(),
            android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions;
        for (String permission : requested) check(!permission.contains("SMS"), "asks for " + permission);
        Activity activity = startActivitySync(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        picture("welcome");
        tap(activity, "onlybackup-setup");
        picture("plain-home");
        tap(activity, "onlybackup-settings");
        tap(activity, "onlybackup-more");
        picture("plain-more");
    }

    /** Pictures of the app, for a person to look at. */
    private void screens() throws Exception {
        Activity activity = startActivitySync(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        // Unless it was set up before the change to this version.
        if (!Choices.saved(app).getBoolean("setup", false)) tap(activity, "onlybackup-setup");
        picture("home");
        for (String[] step : new String[][]{{"onlybackup-settings", "settings"}, {"onlybackup-more", "more"}}) {
            tap(activity, step[0]);
            picture(step[1]);
        }
        check(app.getPackageManager().resolveActivity(MainActivity.folderIntent(), 0) != null, "nothing opens the backup folder");
        app.startActivity(MainActivity.folderIntent());
        // Another app draws this one, so wait until the folder's own contents are there.
        boolean shown = false;
        CharSequence front = null;
        for (int tries = 0; tries < 60 && !shown; tries++, Thread.sleep(500)) {
            android.view.accessibility.AccessibilityNodeInfo window = getUiAutomation().getRootInActiveWindow();
            if (window == null) continue;
            front = window.getPackageName();
            shown = !app.getPackageName().contentEquals(front) && !window.findAccessibilityNodeInfosByText("backups").isEmpty();
        }
        picture("folder");
        check(shown, "the backup folder did not open, in front: " + front);
    }

    private void tap(Activity activity, String tag) throws Exception {
        for (int tries = 0; tries < 50; tries++, Thread.sleep(100)) {
            boolean[] done = {false};
            runOnMainSync(() -> {
                for (android.view.View root : roots()) {
                    android.view.View found = root.findViewWithTag(tag);
                    if (found != null && !done[0]) done[0] = found.performClick();
                }
            });
            if (done[0]) return;
        }
        throw new AssertionError("not on screen: " + tag);
    }

    /** The windows of the app, dialogs too. */
    @SuppressWarnings("unchecked")
    private static List<android.view.View> roots() {
        try {
            Class<?> global = Class.forName("android.view.WindowManagerGlobal");
            Object instance = global.getMethod("getInstance").invoke(null);
            java.lang.reflect.Field views = global.getDeclaredField("mViews");
            views.setAccessible(true);
            return new ArrayList<>((List<android.view.View>)views.get(instance));
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private void picture(String name) throws Exception {
        waitForIdleSync();
        Thread.sleep(1500);
        Bitmap screen = getUiAutomation().takeScreenshot();
        try (OutputStream out = new FileOutputStream(new File(app.getExternalFilesDir(null), name + ".png"))) {
            screen.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }
}
