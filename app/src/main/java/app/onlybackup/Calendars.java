package app.onlybackup;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Calendars.*;
import java.io.*;
import java.util.*;
import org.json.*;

/** Events and their reminders. What is restored goes into calendars that stay on the phone. */
final class Calendars {
    private static final String LIST = "calendar.jsonl";
    private static final String[] EVENT = {"title", "description", "eventLocation", "dtstart", "dtend", "duration", "allDay",
        "eventTimezone", "eventEndTimezone", "rrule", "rdate", "exrule", "exdate", "availability", "accessLevel", "eventStatus",
        "hasAlarm", "organizer"};

    private static Map<Long, String[]> calendars(Context context) throws IOException {
        Map<Long, String[]> found = new HashMap<>();
        try (Cursor cursor = context.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI,
                new String[]{"_id", "calendar_displayName", "calendar_color", "account_type"}, null, null, null)) {
            if (cursor == null) throw new IOException("The calendar is not available");
            while (cursor.moveToNext()) found.put(cursor.getLong(0), new String[]{
                String.valueOf(cursor.getString(1)), String.valueOf(cursor.getInt(2)), String.valueOf(cursor.getString(3))});
        }
        return found;
    }

    private static List<JSONObject> events(Context context) throws Exception {
        String[] columns = Arrays.copyOf(EVENT, EVENT.length + 2);
        columns[EVENT.length] = "_id";
        columns[EVENT.length + 1] = "calendar_id";
        List<JSONObject> events = new ArrayList<>();
        // Changed single occurrences of a repeating event belong to their event and are left out.
        try (Cursor cursor = context.getContentResolver().query(CalendarContract.Events.CONTENT_URI, columns,
                "deleted=0 AND original_id IS NULL", null, "dtstart")) {
            if (cursor == null) throw new IOException("The calendar is not available");
            while (cursor.moveToNext()) events.add(Rows.read(cursor));
        }
        return events;
    }

    private static String key(JSONObject event) {
        return event.optString("title") + "|" + event.optLong("dtstart") + "|" + event.optString("rrule");
    }

    static void backup(Context context, File folder, Job job) throws Exception {
        Map<Long, String[]> calendars = calendars(context);
        List<JSONObject> events = events(context);
        job.start("Saving the calendar…", events.size());
        try (BufferedWriter out = Store.writer(new File(folder, LIST))) {
            for (JSONObject event : events) {
                job.check(); job.done++;
                String[] calendar = calendars.get(event.optLong("calendar_id"));
                if (calendar == null) continue;
                JSONArray reminders = new JSONArray();
                try (Cursor cursor = context.getContentResolver().query(CalendarContract.Reminders.CONTENT_URI,
                        new String[]{"minutes", "method"}, "event_id=?", new String[]{event.optString("_id")}, null)) {
                    while (cursor != null && cursor.moveToNext()) reminders.put(Rows.read(cursor));
                }
                event.put("calendar", calendar[0]).put("color", Integer.parseInt(calendar[1])).put("reminders", reminders);
                out.write(event.toString()); out.newLine();
                job.count(Kind.CALENDAR);
            }
        }
    }

    private static Uri own(Context context) {
        return CalendarContract.Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter("account_name", "OnlyBackup")
            .appendQueryParameter("account_type", CalendarContract.ACCOUNT_TYPE_LOCAL).build();
    }

    /** The local calendar of that name that OnlyBackup made, or a new one. */
    private static long calendar(Context context, String name, int color) throws IOException {
        try (Cursor cursor = context.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI, new String[]{"_id"},
                "account_name=? AND account_type=? AND calendar_displayName=?",
                new String[]{"OnlyBackup", CalendarContract.ACCOUNT_TYPE_LOCAL, name}, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getLong(0);
        }
        ContentValues values = new ContentValues();
        values.put("account_name", "OnlyBackup");
        values.put("account_type", CalendarContract.ACCOUNT_TYPE_LOCAL);
        values.put("name", name);
        values.put("calendar_displayName", name);
        values.put("calendar_color", color);
        values.put("calendar_access_level", 700);
        values.put("ownerAccount", "OnlyBackup");
        values.put("visible", 1);
        values.put("sync_events", 1);
        Uri made = context.getContentResolver().insert(own(context), values);
        if (made == null) throw new IOException("Cannot make a calendar");
        return ContentUris.parseId(made);
    }

    static void restore(Context context, File folder, Job job) throws Exception {
        Set<String> present = new HashSet<>();
        for (JSONObject event : events(context)) present.add(key(event));
        List<String> lines = Store.lines(new File(folder, LIST));
        job.start("Restoring the calendar…", lines.size());
        Map<String, Long> made = new HashMap<>();
        ContentResolver resolver = context.getContentResolver();
        for (String line : lines) {
            job.check(); job.done++;
            try {
                JSONObject event = new JSONObject(line);
                if (!present.add(key(event))) { job.skip(Kind.CALENDAR); continue; }
                String name = event.getString("calendar");
                Long calendar = made.get(name);
                if (calendar == null) made.put(name, calendar = calendar(context, name, event.optInt("color")));
                ContentValues values = Rows.values(event, EVENT);
                values.put("calendar_id", calendar);
                if (!values.containsKey("eventTimezone")) values.put("eventTimezone", TimeZone.getDefault().getID());
                Uri added = resolver.insert(CalendarContract.Events.CONTENT_URI, values);
                if (added == null) throw new IOException("Refused");
                JSONArray reminders = event.getJSONArray("reminders");
                for (int i = 0; i < reminders.length(); i++) {
                    ContentValues reminder = Rows.values(reminders.getJSONObject(i), "minutes", "method");
                    reminder.put("event_id", ContentUris.parseId(added));
                    if (resolver.insert(CalendarContract.Reminders.CONTENT_URI, reminder) == null)
                        job.problem(Kind.CALENDAR, "A reminder could not be restored", null);
                }
                job.count(Kind.CALENDAR);
            } catch (Exception error) { job.problem(Kind.CALENDAR, "An event could not be restored", error); }
        }
    }
}
