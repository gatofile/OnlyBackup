package app.onlybackup;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** Android wants one; OnlyBackup sends no messages. */
public final class ReplyService extends Service {
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) { stopSelf(); return START_NOT_STICKY; }
}
