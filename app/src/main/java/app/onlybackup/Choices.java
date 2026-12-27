package app.onlybackup;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;

/** What the person chose about backups. */
final class Choices {
    static final String[] SCHEDULES = {"Off", "Every day", "Every week"};

    static SharedPreferences saved(Context context) { return context.getSharedPreferences("onlybackup", Context.MODE_PRIVATE); }

    static boolean included(Context context, Kind kind) { return saved(context).getBoolean("include_" + kind.name(), kind != Kind.BLOCKED); }
    static void include(Context context, Kind kind, boolean on) { saved(context).edit().putBoolean("include_" + kind.name(), on).apply(); }

    static List<Kind> kinds(Context context) {
        List<Kind> kinds = new ArrayList<>();
        for (Kind kind : Kind.offered()) if (included(context, kind)) kinds.add(kind);
        return kinds;
    }

    /** How many backups stay; 0 keeps all. */
    static int keep(Context context) { return saved(context).getInt("keep", 3); }
    static int schedule(Context context) { return saved(context).getInt("schedule", 0); }
}
