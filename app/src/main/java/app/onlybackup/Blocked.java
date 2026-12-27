package app.onlybackup;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.BlockedNumberContract.BlockedNumbers;
import android.provider.Telephony;
import java.io.*;
import java.util.*;
import org.json.JSONObject;

/** The blocked phone numbers. Android shows them only to the default SMS app (or phone app). */
final class Blocked {
    private static final String LIST = "blocked.jsonl";
    private static final String[] COLUMNS = {BlockedNumbers.COLUMN_ORIGINAL_NUMBER, BlockedNumbers.COLUMN_E164_NUMBER};

    static boolean allowed(Context context) {
        return context.getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(context));
    }

    static void backup(Context context, Store store, File folder, Job job) throws Exception {
        job.start("Saving blocked numbers…", 0);
        List<String> lines = new ArrayList<>();
        if (allowed(context)) {
            try (Cursor cursor = context.getContentResolver().query(BlockedNumbers.CONTENT_URI, COLUMNS, null, null, null)) {
                if (cursor == null) throw new IOException("Blocked numbers are not available");
                while (cursor.moveToNext()) lines.add(Rows.read(cursor).toString());
            }
        } else {
            // An automatic backup cannot read them, so it keeps the list that was saved last.
            for (String id : store.ids()) {
                File last = new File(store.backup(id), LIST);
                if (last.isFile()) { lines = Store.lines(last); break; }
            }
        }
        try (BufferedWriter out = Store.writer(new File(folder, LIST))) {
            for (String line : lines) {
                out.write(line); out.newLine();
                job.count(Kind.BLOCKED);
            }
        }
    }

    static void restore(Context context, File folder, Job job) throws Exception {
        if (!allowed(context)) throw new IOException("Not the default SMS app");
        ContentResolver resolver = context.getContentResolver();
        List<String> lines = Store.lines(new File(folder, LIST));
        job.start("Restoring blocked numbers…", lines.size());
        Set<String> present = new HashSet<>();
        try (Cursor cursor = resolver.query(BlockedNumbers.CONTENT_URI, COLUMNS, null, null, null)) {
            while (cursor != null && cursor.moveToNext()) present.add(cursor.getString(0));
        }
        for (String line : lines) {
            job.check(); job.done++;
            try {
                JSONObject row = new JSONObject(line);
                if (!present.add(row.getString(BlockedNumbers.COLUMN_ORIGINAL_NUMBER))) { job.skip(Kind.BLOCKED); continue; }
                Uri made = resolver.insert(BlockedNumbers.CONTENT_URI, Rows.values(row, COLUMNS));
                if (made == null) throw new IOException("Refused");
                job.count(Kind.BLOCKED);
            } catch (Exception error) { job.problem(Kind.BLOCKED, "A blocked number could not be restored", error); }
        }
    }
}
