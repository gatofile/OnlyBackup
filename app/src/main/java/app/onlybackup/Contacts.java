package app.onlybackup;

import android.content.*;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.media.RingtoneManager;
import android.net.Uri;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.*;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.Groups;
import android.provider.ContactsContract.RawContacts;
import java.io.*;
import java.util.*;
import org.json.*;

/** Contacts with every field of the standard kinds, and their photos at full size. */
final class Contacts {
    private static final String LIST = "contacts.jsonl";
    /** Other apps keep rows of their own kinds, which only they can make again. */
    private static final Set<String> STANDARD = Set.of(StructuredName.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE,
        Photo.CONTENT_ITEM_TYPE, Organization.CONTENT_ITEM_TYPE, Im.CONTENT_ITEM_TYPE, Nickname.CONTENT_ITEM_TYPE, Note.CONTENT_ITEM_TYPE,
        StructuredPostal.CONTENT_ITEM_TYPE, Website.CONTENT_ITEM_TYPE, Event.CONTENT_ITEM_TYPE, Relation.CONTENT_ITEM_TYPE,
        SipAddress.CONTENT_ITEM_TYPE);
    private static final String[] COLUMNS = {Data.MIMETYPE, "data1", "data2", "data3", "data4", "data5", "data6", "data7",
        "data8", "data9", "data10", "data11", "data12", "data13", "data14", "data15", Data.IS_PRIMARY, Data.IS_SUPER_PRIMARY};

    /** One contact of the phone: its data rows, and what it is recognised by. */
    private record Person(long raw, boolean starred, boolean voicemail, String ringtone, List<String> groups, List<JSONObject> rows) {
        String key() {
            List<String> parts = new ArrayList<>();
            for (JSONObject row : rows) {
                String type = row.optString(Data.MIMETYPE), value = row.optString("data1").trim();
                if (type.equals(Phone.CONTENT_ITEM_TYPE)) value = value.replaceAll("[\\s()\\-.]", "");
                else if (!type.equals(StructuredName.CONTENT_ITEM_TYPE) && !type.equals(Email.CONTENT_ITEM_TYPE)) continue;
                if (!value.isEmpty()) parts.add(value.toLowerCase(Locale.ROOT));
            }
            Collections.sort(parts);
            return String.join("|", new LinkedHashSet<>(parts));
        }
    }

    private static List<Person> read(Context context, Job job) throws IOException, JSONException {
        ContentResolver resolver = context.getContentResolver();
        record Raw(boolean starred, boolean voicemail, String ringtone) {}
        Map<Long, Raw> raws = new LinkedHashMap<>();
        try (Cursor cursor = resolver.query(RawContacts.CONTENT_URI, new String[]{RawContacts._ID, RawContacts.STARRED,
                RawContacts.SEND_TO_VOICEMAIL, RawContacts.CUSTOM_RINGTONE}, RawContacts.DELETED + "=0", null, RawContacts._ID)) {
            if (cursor == null) throw new IOException("Contacts are not available");
            while (cursor.moveToNext())
                raws.put(cursor.getLong(0), new Raw(cursor.getInt(1) != 0, cursor.getInt(2) != 0, cursor.getString(3)));
        }
        Map<Long, String> names = groups(resolver);
        Map<Long, List<String>> member = new HashMap<>();
        Map<Long, List<JSONObject>> rows = new HashMap<>();
        String[] wanted = Arrays.copyOf(COLUMNS, COLUMNS.length + 1);
        wanted[COLUMNS.length] = Data.RAW_CONTACT_ID;
        try (Cursor cursor = resolver.query(Data.CONTENT_URI, wanted, null, null, Data.RAW_CONTACT_ID)) {
            if (cursor == null) throw new IOException("Contacts are not available");
            while (cursor.moveToNext()) {
                job.check();
                JSONObject row = Rows.read(cursor);
                long raw = row.optLong(Data.RAW_CONTACT_ID);
                row.remove(Data.RAW_CONTACT_ID);
                if (Photo.CONTENT_ITEM_TYPE.equals(row.optString(Data.MIMETYPE))) row.remove("data14");
                if (GroupMembership.CONTENT_ITEM_TYPE.equals(row.optString(Data.MIMETYPE))) {
                    String group = names.get(row.optLong("data1"));
                    if (group != null) member.computeIfAbsent(raw, id -> new ArrayList<>()).add(group);
                }
                if (STANDARD.contains(row.optString(Data.MIMETYPE))) rows.computeIfAbsent(raw, id -> new ArrayList<>()).add(row);
            }
        }
        List<Person> people = new ArrayList<>();
        for (Map.Entry<Long, Raw> one : raws.entrySet()) {
            List<JSONObject> own = rows.get(one.getKey());
            Raw raw = one.getValue();
            if (own != null) people.add(new Person(one.getKey(), raw.starred(), raw.voicemail(), raw.ringtone(),
                member.getOrDefault(one.getKey(), List.of()), own));
        }
        return people;
    }

    /** The groups a person made, by their number. Android's own ones, as "My contacts", are made by the phone. */
    private static Map<Long, String> groups(ContentResolver resolver) {
        Map<Long, String> names = new HashMap<>();
        try (Cursor cursor = resolver.query(Groups.CONTENT_URI, new String[]{Groups._ID, Groups.TITLE},
                Groups.DELETED + "=0 AND " + Groups.SYSTEM_ID + " IS NULL AND " + Groups.AUTO_ADD + "=0 AND " + Groups.FAVORITES + "=0",
                null, null)) {
            while (cursor != null && cursor.moveToNext()) if (cursor.getString(1) != null) names.put(cursor.getLong(0), cursor.getString(1));
        }
        return names;
    }

    /** The phone's own group of that name, made when there is none. */
    private static long group(ContentResolver resolver, String title) throws IOException {
        try (Cursor cursor = resolver.query(Groups.CONTENT_URI, new String[]{Groups._ID},
                Groups.TITLE + "=? AND " + Groups.ACCOUNT_TYPE + " IS NULL AND " + Groups.DELETED + "=0", new String[]{title}, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getLong(0);
        }
        ContentValues values = new ContentValues();
        values.put(Groups.TITLE, title);
        values.put(Groups.GROUP_VISIBLE, 1);
        Uri made = resolver.insert(Groups.CONTENT_URI, values);
        if (made == null) throw new IOException("Refused");
        return ContentUris.parseId(made);
    }

    private static Uri photo(long raw) {
        return Uri.withAppendedPath(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw), RawContacts.DisplayPhoto.CONTENT_DIRECTORY);
    }

    static void backup(Context context, Store store, File folder, Job job) throws Exception {
        List<Person> people = read(context, job);
        job.start("Saving contacts…", people.size());
        // The same person from two accounts is one entry, unless they differ; their groups and such are put together.
        Map<String, JSONObject> entries = new LinkedHashMap<>();
        for (Person person : people) {
            job.check();
            job.done++;
            JSONObject entry = new JSONObject().put("rows", new JSONArray(person.rows()));
            try (AssetFileDescriptor file = context.getContentResolver().openAssetFileDescriptor(photo(person.raw()), "r")) {
                if (file != null) try (InputStream input = file.createInputStream()) { entry.put("photo", store.keep(input, job)); }
            } catch (FileNotFoundException | IllegalArgumentException none) { /* No large photo. */ }
            String same = entry.toString();
            JSONObject saved = entries.putIfAbsent(same, entry);
            if (saved == null) saved = entry;
            saved.put("starred", saved.optBoolean("starred") || person.starred());
            if (person.voicemail()) saved.put("voicemail", true);
            if (!saved.has("ringtone") && person.ringtone() != null && !person.ringtone().isEmpty()) {
                // A sound has another address on another phone, so its name is kept.
                try {
                    String title = PhoneSettings.title(context, Uri.parse(person.ringtone()));
                    if (title != null) saved.put("ringtone", title);
                } catch (RuntimeException gone) { EventLog.w("OnlyBackup", "A ringtone could not be read", gone); }
            }
            Set<String> groups = new TreeSet<>(person.groups());
            JSONArray before = saved.optJSONArray("groups");
            if (before != null) for (int i = 0; i < before.length(); i++) groups.add(before.getString(i));
            if (!groups.isEmpty()) saved.put("groups", new JSONArray(groups));
        }
        try (BufferedWriter out = Store.writer(new File(folder, LIST))) {
            for (JSONObject entry : entries.values()) {
                out.write(entry.toString()); out.newLine();
                job.count(Kind.CONTACTS);
            }
        }
    }

    static void restore(Context context, Store store, File folder, Job job) throws Exception {
        Set<String> present = new HashSet<>();
        for (Person person : read(context, job)) present.add(person.key());
        List<String> lines = Store.lines(new File(folder, LIST));
        job.start("Restoring contacts…", lines.size());
        ContentResolver resolver = context.getContentResolver();
        for (String line : lines) {
            job.check();
            job.done++;
            try {
                JSONObject entry = new JSONObject(line);
                JSONArray saved = entry.getJSONArray("rows");
                List<JSONObject> rows = new ArrayList<>();
                for (int i = 0; i < saved.length(); i++) rows.add(saved.getJSONObject(i));
                String key = new Person(0, false, false, null, List.of(), rows).key();
                if (!key.isEmpty() && !present.add(key)) { job.skip(Kind.CONTACTS); continue; }
                ArrayList<ContentProviderOperation> operations = new ArrayList<>();
                ContentValues own = new ContentValues();
                own.putNull(RawContacts.ACCOUNT_TYPE);
                own.putNull(RawContacts.ACCOUNT_NAME);
                own.put(RawContacts.STARRED, entry.optBoolean("starred") ? 1 : 0);
                own.put(RawContacts.SEND_TO_VOICEMAIL, entry.optBoolean("voicemail") ? 1 : 0);
                if (entry.has("ringtone")) {
                    Uri sound = PhoneSettings.sound(context, RingtoneManager.TYPE_RINGTONE, entry.getString("ringtone"));
                    if (sound != null) own.put(RawContacts.CUSTOM_RINGTONE, sound.toString());
                }
                operations.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI).withValues(own).build());
                JSONArray groups = entry.optJSONArray("groups");
                if (groups != null) for (int i = 0; i < groups.length(); i++)
                    operations.add(ContentProviderOperation.newInsert(Data.CONTENT_URI)
                        .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                        .withValue(Data.MIMETYPE, GroupMembership.CONTENT_ITEM_TYPE)
                        .withValue(GroupMembership.GROUP_ROW_ID, group(resolver, groups.getString(i))).build());
                for (JSONObject row : rows) {
                    ContentValues values = Rows.values(row, COLUMNS);
                    // Android derives the other parts of a name from the display name and its parts.
                    operations.add(ContentProviderOperation.newInsert(Data.CONTENT_URI)
                        .withValueBackReference(Data.RAW_CONTACT_ID, 0).withValues(values).build());
                }
                ContentProviderResult[] made = resolver.applyBatch(ContactsContract.AUTHORITY, operations);
                job.count(Kind.CONTACTS);
                if (entry.has("photo") && made[0].uri != null) {
                    File image = store.object(entry.getString("photo"));
                    try (AssetFileDescriptor file = resolver.openAssetFileDescriptor(photo(ContentUris.parseId(made[0].uri)), "rw");
                         OutputStream output = file.createOutputStream(); InputStream input = new FileInputStream(image)) {
                        Store.copy(input, output, job);
                    }
                }
            } catch (Store.Cancelled stop) { throw stop; }
            catch (Exception error) { job.problem(Kind.CONTACTS, "A contact could not be restored", error); }
        }
    }
}
