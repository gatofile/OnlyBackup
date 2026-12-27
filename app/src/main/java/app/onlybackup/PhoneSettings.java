package app.onlybackup;

import android.app.WallpaperManager;
import android.content.*;
import android.database.Cursor;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.Settings;
import java.io.*;
import java.util.*;
import org.json.JSONObject;

/** The wallpapers, the sounds and a few settings that Android lets an app change. */
final class PhoneSettings {
    private static final String LIST = "settings.jsonl";
    private static final String[] SYSTEM = {Settings.System.SCREEN_BRIGHTNESS, Settings.System.SCREEN_BRIGHTNESS_MODE,
        Settings.System.SCREEN_OFF_TIMEOUT, Settings.System.ACCELEROMETER_ROTATION, Settings.System.HAPTIC_FEEDBACK_ENABLED,
        Settings.System.SOUND_EFFECTS_ENABLED, Settings.System.DTMF_TONE_WHEN_DIALING, Settings.System.TEXT_AUTO_REPLACE};
    private static final int[] SOUNDS = {RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_NOTIFICATION, RingtoneManager.TYPE_ALARM};

    static void backup(Context context, Store store, File folder, Job job) throws Exception {
        job.start("Saving phone settings…", 3);
        try (BufferedWriter out = Store.writer(new File(folder, LIST))) {
            WallpaperManager wallpapers = WallpaperManager.getInstance(context);
            for (int which : new int[]{WallpaperManager.FLAG_SYSTEM, WallpaperManager.FLAG_LOCK}) {
                // A live wallpaper has no picture, and a lock screen without its own shows the home one.
                try (ParcelFileDescriptor file = wallpapers.getWallpaperFile(which)) {
                    if (file == null) continue;
                    try (InputStream input = new FileInputStream(file.getFileDescriptor())) {
                        write(out, new JSONObject().put("wallpaper", which).put("h", store.keep(input, job)));
                        job.count(Kind.SETTINGS);
                    }
                } catch (SecurityException error) {
                    job.problem(Kind.SETTINGS, "The wallpaper could not be read", error);
                    break; // The other wallpaper would be refused too.
                }
            }
            job.done++;
            for (int type : SOUNDS) {
                try {
                    Uri sound = RingtoneManager.getActualDefaultRingtoneUri(context, type);
                    String title = sound == null ? null : title(context, sound);
                    if (title != null) {
                        write(out, new JSONObject().put("sound", type).put("title", title));
                        job.count(Kind.SETTINGS);
                    }
                } catch (RuntimeException error) { job.problem(Kind.SETTINGS, "A sound could not be read", error); }
            }
            job.done++;
            for (String name : SYSTEM) {
                String value = Settings.System.getString(context.getContentResolver(), name);
                if (value == null) continue;
                write(out, new JSONObject().put("setting", name).put("value", value));
                job.count(Kind.SETTINGS);
            }
            job.done++;
        }
    }

    private static void write(BufferedWriter out, JSONObject line) throws IOException { out.write(line.toString()); out.newLine(); }

    static String title(Context context, Uri sound) {
        try (Cursor cursor = context.getContentResolver().query(sound, new String[]{"title"}, null, null, null)) {
            return cursor != null && cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    /** The ringtone of that name on this phone; the files restored before this one are found too. */
    static Uri sound(Context context, int type, String title) {
        RingtoneManager manager = new RingtoneManager(context);
        manager.setType(type);
        try (Cursor cursor = manager.getCursor()) {
            while (cursor.moveToNext())
                if (title.equals(cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX))) return manager.getRingtoneUri(cursor.getPosition());
        }
        // Any audio file can be chosen as a sound, also one that Android does not list among sounds of this type.
        Uri audio = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        try (Cursor cursor = context.getContentResolver().query(audio, new String[]{"_id"}, "title=?", new String[]{title}, null)) {
            return cursor != null && cursor.moveToFirst() ? ContentUris.withAppendedId(audio, cursor.getLong(0)) : null;
        }
    }

    static void restore(Context context, Store store, File folder, Job job) throws Exception {
        List<String> lines = Store.lines(new File(folder, LIST));
        job.start("Restoring phone settings…", lines.size());
        boolean may = Settings.System.canWrite(context);
        if (!may) {
            job.problem(Kind.SETTINGS, "Sounds and settings need the permission to change system settings", null);
            job.problem(Kind.SETTINGS, "If Android greys that out, first allow restricted settings in the app settings", null);
        }
        for (String line : lines) {
            job.check(); job.done++;
            try {
                JSONObject entry = new JSONObject(line);
                if (entry.has("wallpaper")) {
                    try (InputStream input = new FileInputStream(store.object(entry.getString("h")))) {
                        WallpaperManager.getInstance(context).setStream(input, null, true, entry.getInt("wallpaper"));
                    }
                } else if (!may) continue;
                else if (entry.has("sound")) {
                    Uri sound = sound(context, entry.getInt("sound"), entry.getString("title"));
                    if (sound == null) {
                        job.problem(Kind.SETTINGS, "A sound is not on this phone; restore Music and audio too", null);
                        continue;
                    }
                    RingtoneManager.setActualDefaultRingtoneUri(context, entry.getInt("sound"), sound);
                } else if (Arrays.asList(SYSTEM).contains(entry.getString("setting"))) {
                    Settings.System.putString(context.getContentResolver(), entry.getString("setting"), entry.getString("value"));
                } else continue;
                job.count(Kind.SETTINGS);
            } catch (Exception error) { job.problem(Kind.SETTINGS, "A setting could not be restored", error); }
        }
    }
}
