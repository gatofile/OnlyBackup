package app.onlybackup;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Telephony;
import java.io.*;
import java.util.*;
import org.json.*;

/** SMS, and MMS with their parts and addresses. Android lets only the default SMS app write them back. */
final class Messages {
    private static final String SMS = "sms.jsonl", MMS = "mms.jsonl";
    private static final Uri SMS_URI = Uri.parse("content://sms"), MMS_URI = Uri.parse("content://mms");
    private static final String[] SMS_COLUMNS = {"address", "date", "date_sent", "protocol", "read", "status", "type",
        "reply_path_present", "subject", "body", "service_center", "locked", "seen"};
    private static final String[] MMS_COLUMNS = {"date", "date_sent", "msg_box", "read", "m_id", "sub", "sub_cs", "ct_t", "exp",
        "m_cls", "m_type", "v", "m_size", "pri", "rr", "resp_st", "st", "tr_id", "retr_st", "retr_txt", "retr_txt_cs", "ct_l",
        "d_rpt", "locked", "seen"};
    private static final String[] PART_COLUMNS = {"seq", "ct", "name", "chset", "cd", "fn", "cid", "cl", "ctt_s", "ctt_t", "text"};
    private static final String[] ADDRESS_COLUMNS = {"address", "type", "charset"};

    private static int count(Context context, Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri, new String[]{"_id"}, null, null, null)) {
            return cursor == null ? 0 : cursor.getCount();
        }
    }

    static void backup(Context context, Store store, File folder, Job job) throws Exception {
        ContentResolver resolver = context.getContentResolver();
        job.start("Saving text messages…", count(context, SMS_URI) + count(context, MMS_URI));
        try (BufferedWriter out = Store.writer(new File(folder, SMS));
             Cursor cursor = resolver.query(SMS_URI, SMS_COLUMNS, null, null, "date")) {
            if (cursor == null) throw new IOException("Text messages are not available");
            while (cursor.moveToNext()) {
                job.check(); job.done++;
                out.write(Rows.read(cursor).toString()); out.newLine();
                job.count(Kind.MESSAGES);
            }
        }
        try (BufferedWriter out = Store.writer(new File(folder, MMS));
             Cursor cursor = resolver.query(MMS_URI, null, null, null, "date")) {
            if (cursor == null) return;
            while (cursor.moveToNext()) {
                job.check(); job.done++;
                try {
                    JSONObject message = Rows.read(cursor);
                    long id = message.getLong("_id");
                    JSONArray parts = new JSONArray(), addresses = new JSONArray();
                    try (Cursor part = resolver.query(Uri.parse("content://mms/part"), null, "mid=?", new String[]{String.valueOf(id)}, "seq")) {
                        while (part != null && part.moveToNext()) {
                            JSONObject row = Rows.read(part);
                            String type = row.optString("ct");
                            if (!type.equals("text/plain") && !type.equals("application/smil")) {
                                try (InputStream input = resolver.openInputStream(Uri.parse("content://mms/part/" + row.getLong("_id")))) {
                                    if (input != null) row.put("file", store.keep(input, job));
                                }
                            }
                            parts.put(row);
                        }
                    }
                    try (Cursor address = resolver.query(Uri.parse("content://mms/" + id + "/addr"), null, null, null, null)) {
                        while (address != null && address.moveToNext()) addresses.put(Rows.read(address));
                    }
                    out.write(message.put("parts", parts).put("addresses", addresses).toString()); out.newLine();
                    job.count(Kind.MESSAGES);
                } catch (Store.Cancelled stop) { throw stop; }
                catch (Exception error) { job.problem(Kind.MESSAGES, "A message could not be saved", error); }
            }
        }
    }

    private static String column(Cursor cursor, String name) {
        int at = cursor.getColumnIndex(name);
        return at < 0 ? null : cursor.getString(at);
    }

    private static long number(Cursor cursor, String column) {
        int at = cursor.getColumnIndex(column);
        return at < 0 ? 0 : cursor.getLong(at);
    }

    /** Some phones keep deleted messages, marked so, for their recycle bin. Those are not on the phone to a person. */
    private static boolean deleted(Cursor cursor) { return number(cursor, "deleted") != 0; }

    static void restore(Context context, Store store, File folder, Job job) throws Exception {
        if (!context.getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(context)))
            throw new IOException("Not the default SMS app");
        ContentResolver resolver = context.getContentResolver();
        List<String> sms = Store.lines(new File(folder, SMS)), mms = Store.lines(new File(folder, MMS));
        job.start("Restoring text messages…", sms.size() + mms.size());

        Set<String> present = new HashSet<>();
        try (Cursor cursor = resolver.query(SMS_URI, null, null, null, null)) {
            if (cursor != null) {
                // Names of columns only: they tell how a phone's maker marks what is in its recycle bin.
                EventLog.add("Messages", "columns " + String.join(",", cursor.getColumnNames()));
                while (cursor.moveToNext()) if (!deleted(cursor))
                    present.add(column(cursor, "address") + "|" + number(cursor, "date") + "|" + number(cursor, "type") + "|" + column(cursor, "body"));
            }
        }
        for (String line : sms) {
            job.check(); job.done++;
            try {
                JSONObject row = new JSONObject(line);
                String address = row.has("address") ? row.getString("address") : null;
                String body = row.has("body") ? row.getString("body") : null;
                if (!present.add(address + "|" + row.optLong("date") + "|" + row.optInt("type") + "|" + body)) { job.skip(Kind.MESSAGES); continue; }
                if (resolver.insert(SMS_URI, Rows.values(row, SMS_COLUMNS)) == null) throw new IOException("Refused");
                job.count(Kind.MESSAGES);
            } catch (Exception error) { job.problem(Kind.MESSAGES, "A message could not be restored", error); }
        }

        Set<String> pictures = new HashSet<>();
        try (Cursor cursor = resolver.query(MMS_URI, null, null, null, null)) {
            while (cursor != null && cursor.moveToNext()) if (!deleted(cursor))
                pictures.add(number(cursor, "date") + "|" + number(cursor, "msg_box") + "|" + column(cursor, "m_id") + "|" + column(cursor, "tr_id"));
        }
        for (String line : mms) {
            job.check(); job.done++;
            try {
                JSONObject message = new JSONObject(line);
                String key = message.optLong("date") + "|" + message.optInt("msg_box") + "|" +
                    (message.has("m_id") ? message.getString("m_id") : null) + "|" + (message.has("tr_id") ? message.getString("tr_id") : null);
                if (!pictures.add(key)) { job.skip(Kind.MESSAGES); continue; }
                JSONArray addresses = message.getJSONArray("addresses"), parts = message.getJSONArray("parts");
                Set<String> people = new HashSet<>();
                for (int i = 0; i < addresses.length(); i++) {
                    String address = addresses.getJSONObject(i).optString("address");
                    if (!address.isEmpty() && !address.equals("insert-address-token")) people.add(address);
                }
                ContentValues values = Rows.values(message, MMS_COLUMNS);
                if (!people.isEmpty()) values.put("thread_id", Telephony.Threads.getOrCreateThreadId(context, people));
                Uri made = resolver.insert(MMS_URI, values);
                if (made == null) throw new IOException("Refused");
                long id = ContentUris.parseId(made);
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject part = parts.getJSONObject(i);
                    Uri added = resolver.insert(Uri.parse("content://mms/" + id + "/part"), Rows.values(part, PART_COLUMNS));
                    if (added != null && part.has("file")) {
                        try (InputStream input = new FileInputStream(store.object(part.getString("file")));
                             OutputStream output = resolver.openOutputStream(added)) {
                            if (output != null) Store.copy(input, output, job);
                        }
                    }
                }
                for (int i = 0; i < addresses.length(); i++)
                    resolver.insert(Uri.parse("content://mms/" + id + "/addr"), Rows.values(addresses.getJSONObject(i), ADDRESS_COLUMNS));
                job.count(Kind.MESSAGES);
            } catch (Store.Cancelled stop) { throw stop; }
            catch (Exception error) { job.problem(Kind.MESSAGES, "A message could not be restored", error); }
        }
    }
}
