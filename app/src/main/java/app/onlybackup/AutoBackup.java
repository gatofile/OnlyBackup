package app.onlybackup;

import android.app.job.*;
import android.content.ComponentName;
import android.content.Context;
import java.util.List;

/**
 * The automatic backup, while the phone charges. Android gives such a job a few minutes, which is enough
 * to add what changed since the last backup; so it waits until there is one.
 */
public final class AutoBackup extends JobService {
    private static final int ID = 1;
    private Job job;

    static void schedule(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        int choice = Choices.schedule(context);
        if (choice == 0) { scheduler.cancel(ID); return; }
        long every = (choice == 1 ? 1 : 7) * 24 * 60 * 60 * 1000L;
        JobInfo planned = scheduler.getPendingJob(ID);
        // Planning it again would start the wait anew.
        if (planned != null && planned.getIntervalMillis() == every) return;
        scheduler.schedule(new JobInfo.Builder(ID, new ComponentName(context, AutoBackup.class))
            .setPeriodic(every).setRequiresCharging(true).setPersisted(true).build());
    }

    @Override public boolean onStartJob(JobParameters parameters) {
        if (!MainActivity.hasStorage(this) || Backups.store().ids().isEmpty()) return false;
        List<Kind> kinds = Choices.kinds(this);
        kinds.removeIf(kind -> !MainActivity.granted(this, kind.permissions(false)));
        Job next = new Job(false, kinds, null);
        if (kinds.isEmpty() || !BackupApp.begin(next)) return false;
        job = next;
        new Thread(() -> {
            try { Backups.run(this, next); }
            finally { next.finished = true; jobFinished(parameters, false); }
        }, "onlybackup-auto").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters parameters) {
        if (job != null) job.cancel = true;
        return true;
    }
}
