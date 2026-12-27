package app.onlybackup;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

/**
 * Android 10 and newer let no app choose another default SMS app. But one that stops being able to receive
 * messages loses that place, and Android gives it back to the phone's messaging app. So to hand it back,
 * OnlyBackup switches its own receiver off, and on again before it asks for the place the next time.
 */
final class SmsDefault {
    /**
     * Asked for together, though Android shows one question. What a person allowed stays when the default SMS app
     * changes; what only that place gave is taken back, and Android closes the app to do so.
     */
    static final String[] PERMISSIONS = {Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS,
        Manifest.permission.RECEIVE_SMS, Manifest.permission.RECEIVE_MMS, Manifest.permission.RECEIVE_WAP_PUSH, "android.permission.READ_CELL_BROADCASTS"};

    static void canTake(Context context, boolean on) {
        // By name: only the message version has this class.
        context.getPackageManager().setComponentEnabledSetting(new ComponentName(context, "app.onlybackup.SmsReceiver"),
            on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP);
    }

    /** The name a messaging app is known by. */
    static String name(Context context, String app) {
        PackageManager packages = context.getPackageManager();
        try { return packages.getApplicationLabel(packages.getApplicationInfo(app, 0)).toString(); }
        catch (PackageManager.NameNotFoundException gone) { return app; }
    }

    private SmsDefault() {}
}
