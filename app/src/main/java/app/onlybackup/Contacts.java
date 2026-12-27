package app.onlybackup;

import android.content.*;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.*;
import android.provider.ContactsContract.Data;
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
    private record Person(long raw, boolean starred, List<JSONObject> rows) {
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
        Map<Long, Boolean> raws = new LinkedHashMap<>();
        try (Cursor cursor = resolver.query(RawContacts.CONTENT_URI, new String[]{RawContacts._ID, RawContacts.STARRED},
                RawContacts.DELETED + "=0", null, RawContacts._ID)) {
            if (cursor == null) throw new IOException("Contacts are not available");
            while (cursor.moveToNext()) raws.put(cursor.getLong(0), cursor.getInt(1) != 0);
        }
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
                if (STANDARD.contains(row.optString(Data.MIMETYPE))) rows.computeIfAbsent(raw, id -> new ArrayList<>()).add(row);
            }
        }
        List<Person> people = new ArrayList<>();
        for (Map.Entry<Long, Boolean> raw : raws.entrySet()) {
            List<JSONObject> own = rows.get(raw.getKey());
            if (own != null) people.add(new Person(raw.getKey(), raw.getValue(), own));
        }
        return people;
    }

    private static Uri photo(long raw) {
        return Uri.withAppendedPath(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw), RawContacts.DisplayPhoto.CONTENT_DIRECTORY);
    }

    static void backup(Context context, Store store, File folder, Job job) throws Exception {
        List<Person> people = read(context, job);
        job.start("Saving contacts…", people.size());
        Set<String> seen = new HashSet<>();
        try (BufferedWriter out = Store.writer(new File(folder, LIST))) {
            for (Person person : people) {
                job.check();
                job.done++;
                JSONObject entry = new JSONObject().put("starred", person.starred()).put("rows", new JSONArray(person.rows()));
                try (AssetFileDescriptor file = context.getContentResolver().openAssetFileDescriptor(photo(person.raw()), "r")) {
                    if (file != null) try (InputStream input = file.createInputStream()) { entry.put("photo", store.keep(input, job)); }
                } catch (FileNotFoundException | IllegalArgumentException none) { /* No large photo. */ }
                // The same person from two accounts is one entry, unless they differ.
                if (!seen.add(entry.toString())) continue;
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
                String key = new Person(0, false, rows).key();
                if (!key.isEmpty() && !present.add(key)) continue;
                ArrayList<ContentProviderOperation> operations = new ArrayList<>();
                operations.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                    .withValue(RawContacts.ACCOUNT_TYPE, null).withValue(RawContacts.ACCOUNT_NAME, null)
                    .withValue(RawContacts.STARRED, entry.optBoolean("starred") ? 1 : 0).build());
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
