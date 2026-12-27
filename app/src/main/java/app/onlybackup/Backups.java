package app.onlybackup;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.*;

/** Makes, lists and restores backups. */
final class Backups {
    static final String FOLDER = "OnlyBackup";
    private static final String FILES = "files.jsonl", INFO = "info.json";
    private static final Set<String> SKIP = Set.of(FOLDER, "Android/data", "Android/obb");

    /** A complete backup as the list shows it. */
    record Info(String id, long time, String device, long bytes, Map<Kind, Integer> counts) {}

    static File phone() { return Environment.getExternalStorageDirectory(); }
    static Store store() { return new Store(new File(phone(), FOLDER)); }

    /** The memory card, or null when the phone has none in it. */
    static File card(Context context) {
        File[] own = context.getExternalFilesDirs(null);
        // The first one is the phone's own storage.
        for (int i = 1; i < own.length; i++)
            if (own[i] != null && Environment.isExternalStorageRemovable(own[i])) return SharedFiles.volume(own[i]);
        return null;
    }

    static List<Info> list() {
        List<Info> found = new ArrayList<>();
        Store store = store();
        for (String id : store.ids()) {
            try {
                JSONObject info = new JSONObject(String.join("", Store.lines(new File(store.backup(id), INFO))));
                Map<Kind, Integer> counts = new EnumMap<>(Kind.class);
                JSONObject saved = info.getJSONObject("counts");
                for (Kind kind : Kind.values()) if (saved.has(kind.name())) counts.put(kind, saved.getInt(kind.name()));
                found.add(new Info(id, info.getLong("time"), info.optString("device"), info.optLong("bytes"), counts));
            } catch (IOException | JSONException damaged) { EventLog.w("OnlyBackup", "Cannot read a backup", damaged); }
        }
        return found;
    }

    static void run(Context context, Job job) {
        try {
            if (job.restoring) restore(context, job);
            else create(context, job);
        } catch (Store.Cancelled stopped) {
            job.failure = "Cancelled";
        } catch (Exception | OutOfMemoryError error) {
            EventLog.w("OnlyBackup", job.restoring ? "Restore failed" : "Backup failed", error);
            job.failure = free() < 100L << 20 ? "The phone is out of space" : "Something went wrong. Report a problem in the settings.";
        }
        EventLog.add("Job", (job.restoring ? "restore " : "backup ") + (job.failure == null ? "done " : "stopped: " + job.failure + " ") + job.counts +
            (job.restoring ? " already there " + job.already + ", problems " + job.problems.size() : ""));
        if (job.restoring) LastRestore.save(context, job);
    }

    static long free() {
        try { return new StatFs(phone().getPath()).getAvailableBytes(); }
        catch (IllegalArgumentException unavailable) { return Long.MAX_VALUE; }
    }

    private static void create(Context context, Job job) throws Exception {
        Store store = store();
        store.prepare();
        store.clean();
        long time = System.currentTimeMillis();
        String id = store.create(new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date(time)));
        File folder = store.backup(id);
        long[] bytes = {0};
        boolean finished = false;
        try {
            for (Kind kind : job.kinds) {
                job.check();
                if (kind.isFiles()) continue;
                // One kind that fails must not lose the others.
                try {
                    switch (kind) {
                        case CONTACTS -> Contacts.backup(context, store, folder, job);
                        case CALLS -> Calls.backup(context, folder, job);
                        case BLOCKED -> Blocked.backup(context, store, folder, job);
                        case MESSAGES -> Messages.backup(context, store, folder, job);
                        case CALENDAR -> Calendars.backup(context, folder, job);
                        case APPS -> Apps.backup(context, store, folder, job);
                        case SETTINGS -> PhoneSettings.backup(context, store, folder, job);
                        default -> {}
                    }
                } catch (Store.Cancelled stop) { throw stop; }
                catch (Exception error) {
                    if (free() < 50L << 20) throw error;
                    job.problem(kind, "Could not be saved", error);
                }
            }
            files(context, store, folder, job);
            job.check();
            JSONObject counts = new JSONObject();
            for (Map.Entry<Kind, Integer> one : job.counts.entrySet()) counts.put(one.getKey().name(), one.getValue());
            for (File list : Objects.requireNonNull(folder.listFiles()))
                for (String line : Store.lines(list)) bytes[0] += size(store, line);
            try (Writer out = Store.writer(new File(folder, INFO))) {
                out.write(new JSONObject().put("format", 1).put("time", time).put("bytes", bytes[0])
                    .put("device", Build.MANUFACTURER + " " + Build.MODEL).put("android", Build.VERSION.RELEASE)
                    .put("counts", counts).toString());
            }
            try (Writer out = Store.writer(new File(folder, Store.DONE))) { out.write("1"); }
            finished = true;
            job.id = id;
            Reminder.done(context);
            store.prune(Choices.keep(context));
        } finally {
            if (!finished) { Store.delete(folder); store.clean(); }
        }
    }

    /** What the contents named in one line of a list take up. */
    private static long size(Store store, String line) {
        long total = 0;
        java.util.regex.Matcher hash = java.util.regex.Pattern.compile("\"([a-f0-9]{64})\"").matcher(line);
        while (hash.find()) total += store.object(hash.group(1)).length();
        return total;
    }

    private static void files(Context context, Store store, File folder, Job job) throws Exception {
        boolean[] wanted = {job.kinds.contains(Kind.PHOTOS), job.kinds.contains(Kind.MUSIC), job.kinds.contains(Kind.FILES)};
        if (!wanted[0] && !wanted[1] && !wanted[2]) return;
        job.start("Looking for files…", 0);
        // What an earlier backup read already is not read again, unless it changed since.
        Map<String, String> known = new HashMap<>();
        List<String> ids = store.ids();
        if (!ids.isEmpty()) for (String line : Store.lines(new File(store.backup(ids.get(0)), FILES))) {
            JSONObject file = new JSONObject(line);
            known.put(file.optString("v") + "|" + file.getString("p") + "|" + file.getLong("s") + "|" + file.getLong("t"), file.getString("h"));
        }
        List<SharedFiles.Found> files = new ArrayList<>(SharedFiles.find(phone(), wanted, SKIP, job));
        // The memory card's files come after the phone's own, and are marked as its own.
        int onPhone = files.size();
        File card = card(context);
        if (card != null) files.addAll(SharedFiles.find(card, wanted, SKIP, job));
        long needed = 0;
        for (int i = 0; i < files.size(); i++) {
            SharedFiles.Found file = files.get(i);
            String hash = known.get((i < onPhone ? "" : SharedFiles.CARD) + "|" + file.path() + "|" + file.size() + "|" + file.time());
            if (hash == null || store.object(hash).length() != file.size()) needed += file.size();
        }
        if (needed > free() - (100L << 20)) throw new IOException("Not enough space for the files");
        job.start("Copying files…", files.size());
        try (BufferedWriter out = Store.writer(new File(folder, FILES))) {
            for (int i = 0; i < files.size(); i++) {
                SharedFiles.Found file = files.get(i);
                String volume = i < onPhone ? "" : SharedFiles.CARD;
                job.check(); job.done++;
                Kind kind = Kind.values()[SharedFiles.kind(file.file().getName())];
                try {
                    String hash = known.get(volume + "|" + file.path() + "|" + file.size() + "|" + file.time());
                    if (hash == null || store.object(hash).length() != file.size()) hash = store.keep(file.file(), job);
                    JSONObject line = new JSONObject().put("p", file.path()).put("s", file.size()).put("t", file.time()).put("h", hash);
                    if (!volume.isEmpty()) line.put("v", volume);
                    out.write(line.toString());
                    out.newLine();
                    job.count(kind);
                } catch (Store.Cancelled stop) { throw stop; }
                catch (IOException error) {
                    if (free() < 50L << 20) throw error;
                    job.problem(kind, file.path(), error);
                }
            }
        }
    }

    private static void restore(Context context, Job job) throws Exception {
        Store store = store();
        File folder = store.backup(job.id);
        // Files first: a restored sound has to be there before it can become the ringtone.
        try { restoreFiles(context, store, folder, job); }
        catch (Store.Cancelled stop) { throw stop; }
        // What is wrong with the files must not keep the messages and the rest from coming back.
        catch (Exception error) {
            for (Kind kind : job.kinds) if (kind.isFiles()) { job.problem(kind, "Could not be restored", error); break; }
        }
        for (Kind kind : job.kinds) {
            job.check();
            try {
                switch (kind) {
                    case CONTACTS -> Contacts.restore(context, store, folder, job);
                    case CALLS -> Calls.restore(context, folder, job);
                    case BLOCKED -> Blocked.restore(context, folder, job);
                    case MESSAGES -> Messages.restore(context, store, folder, job);
                    case CALENDAR -> Calendars.restore(context, folder, job);
                    case SETTINGS -> PhoneSettings.restore(context, store, folder, job);
                    // Apps are installed one by one from their own list, as Android asks about each.
                    default -> {}
                }
            } catch (Store.Cancelled stop) { throw stop; }
            catch (Exception error) { job.problem(kind, "Could not be restored", error); }
        }
    }

    private static void restoreFiles(Context context, Store store, File folder, Job job) throws Exception {
        boolean[] wanted = {job.kinds.contains(Kind.PHOTOS), job.kinds.contains(Kind.MUSIC), job.kinds.contains(Kind.FILES)};
        if (!wanted[0] && !wanted[1] && !wanted[2]) return;
        List<String> lines = Store.lines(new File(folder, FILES));
        job.start("Restoring files…", lines.size());
        List<String> added = new ArrayList<>();
        File card = card(context);
        try {
            for (String line : lines) {
                job.check(); job.done++;
                JSONObject file = new JSONObject(line);
                String path = file.getString("p");
                int type = SharedFiles.kind(path.substring(path.lastIndexOf('/') + 1));
                if (!wanted[type]) continue;
                try {
                    String hash = file.getString("h");
                    File target = SharedFiles.place(store, SharedFiles.target(SharedFiles.base(phone(), card, file.optString("v")), path), file.getLong("s"), hash, job);
                    if (target == null) { job.skip(Kind.values()[type]); continue; }
                    store.restore(hash, target, job);
                    target.setLastModified(file.getLong("t"));
                    added.add(target.getPath());
                    job.count(Kind.values()[type]);
                } catch (Store.Cancelled stop) { throw stop; }
                catch (IOException error) {
                    if (free() < 50L << 20) throw error;
                    job.problem(Kind.values()[type], path, error);
                }
            }
        } finally {
            scan(context, added);
        }
    }

    /**
     * So that the gallery and the music apps see them. Waits a while, as a restored sound has to be known
     * before it can become a ringtone again.
     */
    private static void scan(Context context, List<String> added) {
        CountDownLatch left = new CountDownLatch(added.size());
        for (int i = 0; i < added.size(); i += 500)
            MediaScannerConnection.scanFile(context, added.subList(i, Math.min(i + 500, added.size())).toArray(new String[0]), null,
                (path, uri) -> left.countDown());
        try { left.await(60, TimeUnit.SECONDS); }
        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
    }
}
