package app.onlybackup;

import android.content.*;
import android.database.Cursor;
import android.provider.CallLog;
import java.io.*;
import java.util.*;
import org.json.JSONObject;

final class Calls {
    private static final String LIST = "calls.jsonl";
    private static final String[] COLUMNS = {CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION,
        CallLog.Calls.NEW, CallLog.Calls.NUMBER_PRESENTATION};

    private static List<JSONObject> read(Context context) throws Exception {
        List<JSONObject> rows = new ArrayList<>();
        try (Cursor cursor = context.getContentResolver().query(CallLog.Calls.CONTENT_URI, COLUMNS, null, null, CallLog.Calls.DATE)) {
            if (cursor == null) throw new IOException("The call history is not available");
            while (cursor.moveToNext()) rows.add(Rows.read(cursor));
        }
        return rows;
    }

    private static String key(JSONObject call) {
        return call.optString(CallLog.Calls.NUMBER) + "|" + call.optLong(CallLog.Calls.DATE) + "|" + call.optInt(CallLog.Calls.TYPE);
    }

    static void backup(Context context, File folder, Job job) throws Exception {
        List<JSONObject> calls = read(context);
        job.start("Saving the call history…", calls.size());
        try (BufferedWriter out = Store.writer(new File(folder, LIST))) {
            for (JSONObject call : calls) {
                job.check(); job.done++;
                out.write(call.toString()); out.newLine();
                job.count(Kind.CALLS);
            }
        }
    }

    static void restore(Context context, File folder, Job job) throws Exception {
        Set<String> present = new HashSet<>();
        for (JSONObject call : read(context)) present.add(key(call));
        List<String> lines = Store.lines(new File(folder, LIST));
        job.start("Restoring the call history…", lines.size());
        for (String line : lines) {
            job.check(); job.done++;
            try {
                JSONObject call = new JSONObject(line);
                if (!present.add(key(call))) { job.skip(Kind.CALLS); continue; }
                ContentValues values = Rows.values(call, COLUMNS);
                // Old calls must not show up as missed again.
                values.put(CallLog.Calls.NEW, 0);
                if (context.getContentResolver().insert(CallLog.Calls.CONTENT_URI, values) == null) throw new IOException("Refused");
                job.count(Kind.CALLS);
            } catch (Exception error) { job.problem(Kind.CALLS, "A call could not be restored", error); }
        }
    }
}
