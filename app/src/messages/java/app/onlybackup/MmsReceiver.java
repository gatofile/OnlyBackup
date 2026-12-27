package app.onlybackup;

import android.content.*;

/** Android wants one. OnlyBackup cannot download picture messages, and says so before it takes the role. */
public final class MmsReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        EventLog.add("Messages", "a picture message arrived during a restore");
    }
}
