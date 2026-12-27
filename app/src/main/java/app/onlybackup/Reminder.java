package app.onlybackup;

import android.Manifest;
import android.app.*;
import android.app.job.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.List;

/**
 * Says when a backup is due. A backup needs the person, for Android's questions and the messaging app,
 * so OnlyBackup only reminds, with a notification.
 */
public final class Reminder extends JobService {
    private static final String CHANNEL = "reminder";
    /** 1 was the automatic backup of older versions. */
    private static final int JOB = 2, OLD_JOB = 1, NOTIFICATION = 2;
    private static final long DAY = 24 * 60 * 60 * 1000L;

    /** Looks once a day while reminders are on. */
    static void schedule(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        scheduler.cancel(OLD_JOB);
        if (Choices.schedule(context) == 0) { scheduler.cancel(JOB); return; }
        // Counted from when it was switched on, so that it does not remind at once.
        if (!Choices.saved(context).contains("remindSince"))
            Choices.saved(context).edit().putLong("remindSince", System.currentTimeMillis()).apply();
        // Planning it again would start the wait anew.
        if (scheduler.getPendingJob(JOB) != null) return;
        scheduler.schedule(new JobInfo.Builder(JOB, new ComponentName(context, Reminder.class))
            .setPeriodic(DAY).setPersisted(true).build());
    }

    /** Shows the reminder when the last backup, and the last reminder, are long enough ago. */
    static void check(Context context) {
        int choice = Choices.schedule(context);
        if (choice == 0) return;
        SharedPreferences saved = Choices.saved(context);
        List<Backups.Info> backups = MainActivity.hasStorage(context) ? Backups.list() : List.of();
        long last = Math.max(backups.isEmpty() ? 0 : backups.get(0).time(),
            Math.max(saved.getLong("remindSince", 0), saved.getLong("reminded", 0)));
        long now = System.currentTimeMillis();
        // Android does not run it to the minute, so a few hours early counts.
        if (now - last < (choice == 1 ? 1 : 7) * DAY - DAY / 4) return;
        if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, Texts.t("Backup reminder"), NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(context, 1,
            new Intent(context, MainActivity.class).setAction("app.onlybackup.BACKUP"), PendingIntent.FLAG_IMMUTABLE);
        manager.notify(NOTIFICATION, new Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(Texts.t("Time to back up your phone")).setContentText(Texts.t("Tap to make a backup"))
            .setContentIntent(open).setAutoCancel(true).build());
        saved.edit().putLong("reminded", now).apply();
    }

    /** A backup was just made. */
    static void done(Context context) { context.getSystemService(NotificationManager.class).cancel(NOTIFICATION); }

    @Override public boolean onStartJob(JobParameters parameters) {
        new Thread(() -> {
            try { check(this); }
            finally { jobFinished(parameters, false); }
        }, "onlybackup-reminder").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters parameters) { return false; }
}
