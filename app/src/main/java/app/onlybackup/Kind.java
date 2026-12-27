package app.onlybackup;

import android.Manifest;
import android.os.Build;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** What can go into a backup. */
enum Kind {
    PHOTOS("Photos and videos", "Camera, screenshots, downloads and chat pictures", R.drawable.ic_kind_photos),
    MUSIC("Music and audio", "Songs, recordings, ringtones and voice messages", R.drawable.ic_kind_music),
    FILES("Documents and other files", "Everything else in the phone's storage", R.drawable.ic_kind_files),
    CONTACTS("Contacts", "Names, numbers, e-mails and contact photos", R.drawable.ic_kind_contacts, Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS),
    CALLS("Call history", "Who called, when and for how long", R.drawable.ic_kind_calls, Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG),
    BLOCKED("Blocked numbers", "Needs OnlyBackup as the default SMS app for a moment", R.drawable.ic_kind_calls),
    MESSAGES("Text messages", "SMS and MMS, with their pictures", R.drawable.ic_kind_messages, Manifest.permission.READ_SMS, Manifest.permission.READ_SMS),
    CALENDAR("Calendar", "Events and reminders", R.drawable.ic_kind_calendar, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
    APPS("Apps", "The installed apps, not what is inside them", R.drawable.ic_kind_apps),
    SETTINGS("Phone settings", "Wallpapers, sounds, brightness and screen timeout", R.drawable.ic_kind_settings);

    final String title, summary;
    final int icon;
    private final String read, write;

    Kind(String title, String summary, int icon) { this(title, summary, icon, null, null); }
    Kind(String title, String summary, int icon, String read, String write) {
        this.title = title; this.summary = summary; this.icon = icon; this.read = read; this.write = write;
    }

    /** What this version of OnlyBackup can do: messages and blocked numbers need the message version. */
    static List<Kind> offered() {
        List<Kind> kinds = new ArrayList<>(Arrays.asList(values()));
        if (!BuildConfig.MESSAGES) { kinds.remove(BLOCKED); kinds.remove(MESSAGES); }
        return kinds;
    }

    boolean isFiles() { return ordinal() <= FILES.ordinal(); }

    /** The permissions Android has to be asked for. All-files access is asked separately. */
    String[] permissions(boolean restoring) {
        if (read == null) return new String[0];
        return restoring && !write.equals(read) ? new String[]{read, write} : new String[]{read};
    }

    boolean needsStorage() { return isFiles() || this == SETTINGS && Build.VERSION.SDK_INT >= 30; }
}
