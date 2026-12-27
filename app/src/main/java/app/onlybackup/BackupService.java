package app.onlybackup;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.*;

/** Keeps a backup or a restore running while the app is not seen. */
public final class BackupService extends Service {
    private static final int ID = 1;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock awake;
    private Job running;

    private final Runnable show = new Runnable() {
        @Override public void run() {
            getSystemService(NotificationManager.class).notify(ID, notification(running));
            ui.postDelayed(this, 1000);
        }
    };

    private Notification notification(Job job) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, BackupApp.CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(Texts.t(job.step)).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(job.total, job.done, job.total == 0).build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Job job = BackupApp.job;
        if (job == null || job.finished) { stopSelf(); return START_NOT_STICKY; }
        if (running == job) return START_NOT_STICKY;
        running = job;
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notification(job), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(ID, notification(job));
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "onlybackup:job");
        awake.acquire(6 * 60 * 60 * 1000L);
        ui.post(show);
        new Thread(() -> {
            try { Backups.run(this, job); }
            finally {
                job.finished = true;
                ui.post(this::stopSelf);
            }
        }, "onlybackup-job").start();
        return START_NOT_STICKY;
    }

    /** Android 15 ends this kind of service after six hours. */
    @Override public void onTimeout(int startId, int type) {
        if (running != null) running.cancel = true;
        stopSelf();
    }

    @Override public void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (awake != null && awake.isHeld()) awake.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
