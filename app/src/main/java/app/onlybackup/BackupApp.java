package app.onlybackup;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;

public final class BackupApp extends Application {
    static final String CHANNEL = "backup";
    /** The one that runs, or the last one until its result is closed. Used from the main thread. */
    static volatile Job job;

    @Override public void onCreate() {
        super.onCreate();
        EventLog.start(this);
        Theme.load(this);
        Texts.load(this);
        NotificationChannel channel = new NotificationChannel(CHANNEL, Texts.t("Backups"), NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        AutoBackup.schedule(this);
        if (job == null) job = LastRestore.load(this);
    }

    static boolean busy() { Job now = job; return now != null && !now.finished; }

    /** Claims the one place for a job; false when another one runs. */
    static synchronized boolean begin(Job next) {
        if (busy()) return false;
        job = next;
        return true;
    }

    boolean animations() { return Choices.saved(this).getBoolean("animations", true); }
    void saveAnimations(boolean on) { Choices.saved(this).edit().putBoolean("animations", on).apply(); }
}
