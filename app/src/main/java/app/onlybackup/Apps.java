package app.onlybackup;

import android.app.PendingIntent;
import android.content.*;
import android.content.pm.*;
import android.os.Build;
import java.io.*;
import java.util.*;
import org.json.*;

/** The installed apps as their APK files. What is inside an app is private to it, and Android gives it to no other app. */
final class Apps {
    private static final String LIST = "apps.jsonl";
    static final String RESULT = "app.onlybackup.INSTALLED";

    record Saved(String name, String label, long version, List<String> parts, List<String> hashes) {}

    static void backup(Context context, Store store, File folder, Job job) throws Exception {
        PackageManager manager = context.getPackageManager();
        List<PackageInfo> apps = new ArrayList<>();
        for (PackageInfo app : manager.getInstalledPackages(0)) {
            // Apps that came with the phone are on the next one already, or are its maker's own.
            if (app.applicationInfo == null || (app.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0 ||
                    app.packageName.equals(context.getPackageName())) continue;
            apps.add(app);
        }
        job.start("Saving apps…", apps.size());
        try (BufferedWriter out = Store.writer(new File(folder, LIST))) {
            for (PackageInfo app : apps) {
                job.check(); job.done++;
                try {
                    List<File> files = new ArrayList<>();
                    files.add(new File(app.applicationInfo.sourceDir));
                    if (app.applicationInfo.splitSourceDirs != null)
                        for (String split : app.applicationInfo.splitSourceDirs) files.add(new File(split));
                    JSONArray parts = new JSONArray();
                    for (File file : files) parts.put(new JSONObject().put("name", file.getName()).put("h", store.keep(file, job)));
                    out.write(new JSONObject().put("package", app.packageName)
                        .put("label", String.valueOf(app.applicationInfo.loadLabel(manager)))
                        .put("version", code(app)).put("parts", parts).toString());
                    out.newLine();
                    job.count(Kind.APPS);
                } catch (Store.Cancelled stop) { throw stop; }
                catch (Exception error) { job.problem(Kind.APPS, String.valueOf(app.applicationInfo.loadLabel(manager)), error); }
            }
        }
    }

    @SuppressWarnings("deprecation")
    static long code(PackageInfo app) { return Build.VERSION.SDK_INT >= 28 ? app.getLongVersionCode() : app.versionCode; }

    static List<Saved> saved(File folder) throws IOException, JSONException {
        List<Saved> apps = new ArrayList<>();
        for (String line : Store.lines(new File(folder, LIST))) {
            JSONObject app = new JSONObject(line);
            JSONArray parts = app.getJSONArray("parts");
            List<String> names = new ArrayList<>(), hashes = new ArrayList<>();
            for (int i = 0; i < parts.length(); i++) {
                names.add(parts.getJSONObject(i).getString("name"));
                hashes.add(parts.getJSONObject(i).getString("h"));
            }
            apps.add(new Saved(app.getString("package"), app.getString("label"), app.getLong("version"), names, hashes));
        }
        apps.sort(Comparator.comparing(app -> app.label().toLowerCase(Locale.ROOT)));
        return apps;
    }

    static boolean installed(Context context, Saved app) {
        try { return code(context.getPackageManager().getPackageInfo(app.name(), 0)) >= app.version(); }
        catch (PackageManager.NameNotFoundException absent) { return false; }
    }

    /** Hands an app to Android's installer, which asks the person before it installs. Call away from the main thread. */
    static void install(Context context, Store store, Saved app) throws IOException {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(app.name());
        int id = installer.createSession(params);
        boolean sent = false;
        try (PackageInstaller.Session session = installer.openSession(id)) {
            for (int i = 0; i < app.hashes().size(); i++) {
                File file = store.object(app.hashes().get(i));
                try (InputStream input = new FileInputStream(file); OutputStream output = session.openWrite(i + ".apk", 0, file.length())) {
                    if (!Store.copy(input, output, Store.NEVER).equals(app.hashes().get(i))) throw new IOException("The saved copy is damaged");
                    session.fsync(output);
                }
            }
            Intent result = new Intent(RESULT).setPackage(context.getPackageName());
            session.commit(PendingIntent.getBroadcast(context, id, result,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)).getIntentSender());
            sent = true;
        } finally { if (!sent) installer.abandonSession(id); }
    }
}
