package app.onlybackup;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;

/** The text of a problem report. The user sees all of it before it goes anywhere. */
final class ProblemReport {
    private static final int MAX_ERRORS = 25, MAX_LOG = 200, MAX_URL = 7000;
    private static final String LOG = "\n\nLog, newest last:\n";

    static String details(Context context, String version, boolean betas, String errors) {
        StringBuilder granted = new StringBuilder();
        for (Kind kind : Kind.offered()) for (String permission : kind.permissions(false))
            granted.append(' ').append(kind.name()).append('=').append(context.checkSelfPermission(permission) == 0 ? "yes" : "no");
        return "OnlyBackup " + version +
            "\nPhone: " + Build.MANUFACTURER + " " + Build.MODEL +
            "\nAndroid " + Build.VERSION.RELEASE +
            "\nFree space: " + (Backups.free() >> 20) + " MB" +
            "\nAll files access: " + (MainActivity.hasStorage(context) ? "yes" : "no") + ", permissions:" + granted +
            "\nLanguage: " + Texts.code() + ", phone: " + java.util.Locale.getDefault().toLanguageTag() +
            "\nBlack theme: " + (Theme.black() ? "on" : "off") + ", accent: " + Theme.NAMES[Theme.choice()] +
            "\nBeta updates: " + (betas ? "on" : "off") +
            (errors.isEmpty() ? "" : "\n\nCrashes Android still remembers, also old ones:\n" + errors) +
            LOG + EventLog.recent(MAX_LOG);
    }

    /** Crashes from before the log could save them. Android only lets an app read its own. Call away from the main thread. */
    static String recentErrors() {
        ArrayDeque<String> lines = new ArrayDeque<>();
        Process process = null;
        try {
            process = new ProcessBuilder("logcat", "-d", "-v", "time", "-b", "main,crash", "-t", "2000",
                "AndroidRuntime:E", "libc:F", "DEBUG:F", "*:S").redirectErrorStream(true).start();
            Process running = process;
            Thread guard = new Thread(() -> {
                try { if (!running.waitFor(3, TimeUnit.SECONDS)) running.destroy(); }
                catch (InterruptedException ignored) {}
            });
            guard.start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                for (String line; (line = reader.readLine()) != null;) {
                    if (line.startsWith("---------") || line.isBlank()) continue;
                    lines.add(clean(line));
                    if (lines.size() > MAX_ERRORS) lines.remove();
                }
            }
        } catch (java.io.IOException | RuntimeException unavailable) {
            // The rest of the report is still useful.
        } finally { if (process != null) process.destroy(); }
        return String.join("\n", lines);
    }

    /** No addresses of files or pages and no e-mail addresses, and no endless lines. */
    static String clean(String line) {
        String text = line.replaceAll("(?i)\\b[a-z][a-z0-9+.-]*://\\S+", "[link]")
            .replaceAll("/(?:storage|sdcard)/\\S[^:]*", "[file]")
            .replaceAll("[\\w.+-]+@[\\w-]+\\.[\\w.-]+", "[e-mail]")
            .replaceAll("\\+?\\d[\\d ()-]{6,}\\d", "[number]");
        return text.length() > 220 ? text.substring(0, 220) + "…" : text;
    }

    static String text(String description, String details) {
        String problem = description.trim();
        return (problem.isEmpty() ? "" : problem + "\n\n") + details;
    }

    /** A new issue, already filled in. GitHub refuses very long addresses, so the oldest part of the log goes first. */
    static String issueUrl(String description, String version, String details) {
        String problem = description.trim();
        if (problem.length() > 1500) problem = problem.substring(0, 1500) + "…";
        String first = problem.split("\n", 2)[0];
        String title = first.isEmpty() ? "Problem in OnlyBackup " + version : first.length() > 80 ? first.substring(0, 80) + "…" : first;
        int log = details.indexOf(LOG);
        String head = log < 0 ? details : details.substring(0, log), tail = log < 0 ? "" : details.substring(log + LOG.length());
        if (tail.length() > MAX_URL) tail = tail.substring(tail.length() - MAX_URL);
        while (true) {
            String url = "https://github.com/gatofile/OnlyBackup/issues/new?title=" + Uri.encode(title) +
                "&body=" + Uri.encode(problem + "\n\n```\n" + head + (tail.isEmpty() ? "" : LOG + tail) + "\n```");
            if (url.length() <= MAX_URL || tail.isEmpty()) return url;
            int next = tail.indexOf('\n');
            tail = next < 0 ? "" : tail.substring(next + 1);
        }
    }

    private ProblemReport() {}
}
