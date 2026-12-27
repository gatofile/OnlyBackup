package app.onlybackup;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.provider.Telephony;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.*;
import java.text.DateFormat;
import java.util.*;

/** The one screen: making and restoring backups, and the settings. */
public final class MainActivity extends Activity {
    static final String KOFI = "https://ko-fi.com/gatofile";
    static final String GITHUB = "https://github.com/gatofile/OnlyBackup", PROJECTS = "https://github.com/gatofile";
    private static final int ASK_PERMISSIONS = 1, ASK_SMS_ROLE = 2;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private BackupApp app;
    private UpdateChecker updates;
    private LinearLayout page;
    private ScrollView scroll;
    private AlertDialog settingsDialog, moreDialog;
    /** What goes on once Android has answered. */
    private Runnable afterPermissions, afterRole;
    private String[] asked;
    private boolean backupWaitsForStorage;
    /** What goes on when the screen is back from Android's settings. */
    private Runnable afterReturn;
    private boolean seen;
    private List<Backups.Info> backups = List.of();
    private ProgressBar progress;
    private TextView progressStep, progressCount;
    private Job shown;

    private AlertDialog appsDialog;
    private final Map<String, Button> appButtons = new HashMap<>();
    private final ArrayDeque<Apps.Saved> installing = new ArrayDeque<>();
    private boolean installerBusy;
    /** The backup whose apps are listed. */
    private String appsOf;

    private final Runnable watch = new Runnable() {
        @Override public void run() {
            Job job = BackupApp.job;
            if (job == null || !seen) return;
            if (job != shown) { showHome(); return; }
            if (job.finished) {
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                loadBackups();
                showHome();
                return;
            }
            showProgress(job);
            ui.postDelayed(this, 400);
        }
    };

    private final BroadcastReceiver installed = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            int status = intent.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -1);
            if (status == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
                @SuppressWarnings("deprecation") Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) startActivity(confirm);
                return;
            }
            installerBusy = false;
            if (status != android.content.pm.PackageInstaller.STATUS_SUCCESS) {
                if (status == android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED) installing.clear();
                else notInstalled(status);
                EventLog.add("Apps", "install ended with status " + status);
            }
            refreshAppButtons();
            installNext();
        }
    };

    private void notInstalled(int status) {
        String why = switch (status) {
            case android.content.pm.PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "It does not work on this kind of phone.";
            case android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT -> "Another version of it, signed differently, is installed.";
            case android.content.pm.PackageInstaller.STATUS_FAILURE_STORAGE -> "There is not enough space.";
            case android.content.pm.PackageInstaller.STATUS_FAILURE_BLOCKED -> "The phone or Play Protect blocked it.";
            case android.content.pm.PackageInstaller.STATUS_FAILURE_INVALID -> "The saved copy is damaged or incomplete.";
            default -> "Android did not say why.";
        };
        new AppDialog.Builder(this).setTitle("Android could not install this app").setMessage(why)
            .setPositiveButton("Close", null).show();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = (BackupApp)getApplication();
        updates = new UpdateChecker(this);
        useThemeInWindow();
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(12), dp(16), dp(24));
        scroll.addView(page);
        // Below the status bar and above the navigation bar.
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(scroll);
        IntentFilter results = new IntentFilter(Apps.RESULT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installed, results, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(installed, results);
        updates.prepare();
        showHome();
        if (state == null && !welcoming()) {
            shortcut(getIntent());
            askForMessages();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!welcoming()) shortcut(intent);
    }

    /** Until "Set up" is tapped at the first opening; there is no way around it. */
    private boolean welcoming() { return !Choices.saved(this).getBoolean("setup", false); }

    /** Asks for everything at once, so that no backup has to stop for it. */
    private void setUp() {
        Choices.saved(this).edit().putBoolean("setup", true).apply();
        showHome();
        LinkedHashSet<String> needed = new LinkedHashSet<>();
        for (Kind kind : Kind.offered()) Collections.addAll(needed, kind.permissions(true));
        if (Build.VERSION.SDK_INT >= 33) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
            needed.add(Manifest.permission.READ_MEDIA_IMAGES);
        }
        if (Build.VERSION.SDK_INT < 30) {
            needed.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        needed.removeIf(permission -> granted(this, new String[]{permission}));
        Runnable files = () -> {
            loadBackups();
            showHome();
            if (Build.VERSION.SDK_INT >= 30 && !hasStorage(this)) new AppDialog.Builder(this).setTitle("Access to your files")
                .setMessage("The backup is a folder in the phone's storage. Allow access to files so OnlyBackup can write it and find your backups.")
                .setPositiveButton("Allow access", (d, w) -> askStorage())
                .setNegativeButton("Cancel", null).show();
        };
        if (needed.isEmpty()) files.run();
        else ask(needed.toArray(new String[0]), files);
    }

    /** Right after the change to the message version: that was asked for, so Android may ask now. */
    private void askForMessages() {
        if (!BuildConfig.MESSAGES || !Choices.saved(this).getBoolean("askMessages", false)) return;
        Choices.saved(this).edit().remove("askMessages").apply();
        String[] needed = Kind.MESSAGES.permissions(false);
        if (!granted(this, needed)) ask(needed, () -> {
            if (!granted(this, needed)) notAllowed(List.of(Kind.MESSAGES));
        });
    }

    private void welcome() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        content.setPadding(dp(8), dp(24), dp(8), dp(8));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.loading_logo);
        content.addView(logo, new LinearLayout.LayoutParams(dp(96), dp(96)));
        TextView name = title("OnlyBackup");
        name.setText("OnlyBackup");
        name.setTextSize(30);
        name.setGravity(Gravity.CENTER);
        content.addView(name, wide(20));
        TextView what = text("A backup of your phone that stays on your phone.");
        what.setTextSize(17);
        what.setGravity(Gravity.CENTER);
        content.addView(what, wide(8));
        page.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView note = text("Setting up takes a moment: Android asks what OnlyBackup may save. You can say no to any of it.");
        note.setTextColor(0xffaeb9c4);
        note.setTextSize(14);
        note.setGravity(Gravity.CENTER);
        page.addView(note, wide(16));
        Button start = button("Set up", true, this::setUp);
        start.setTag("onlybackup-setup");
        page.addView(start, wide(16));
        if (app.animations()) {
            content.setAlpha(0);
            content.setTranslationY(dp(24));
            content.animate().alpha(1).translationY(0).setDuration(500)
                .setInterpolator(android.view.animation.AnimationUtils.loadInterpolator(this, R.anim.arrive));
        }
    }

    /** Whether Android allows what backing up this kind needs. */
    private boolean available(Kind kind) {
        return granted(this, kind.permissions(false)) && (!kind.needsStorage() || hasStorage(this));
    }

    /** A kind that was switched on without being allowed: asks, and switches it on when Android says yes. */
    private void allow(Kind kind, Switch toggle) {
        Runnable then = () -> {
            if (available(kind)) toggle.setChecked(true);
            else if (!granted(this, kind.permissions(false))) notAllowed(List.of(kind));
        };
        List<String> needed = new ArrayList<>(Arrays.asList(kind.permissions(true)));
        // Only the wallpaper needs this one, so saying no does not leave out the other phone settings.
        if (kind == Kind.SETTINGS && Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.READ_MEDIA_IMAGES);
        needed.removeIf(permission -> granted(this, new String[]{permission}));
        if (!granted(this, kind.permissions(false))) ask(needed.toArray(new String[0]), then);
        else if (kind.needsStorage() && !hasStorage(this)) {
            if (Build.VERSION.SDK_INT >= 30) afterReturn = then;
            askStorage(then);
        }
    }

    private void notAllowed(List<Kind> refused) {
        new AppDialog.Builder(this).setTitle("Not allowed").setMessage(refusal(refused))
            .setNeutralButton("App settings", (d, w) -> appSettings())
            .setNegativeButton("Close", null).show();
    }

    private String refusal(List<Kind> refused) {
        StringBuilder names = new StringBuilder();
        for (Kind kind : refused) names.append("\n• ").append(Texts.t(kind.title));
        return Texts.t("Android did not allow these:") + names + "\n\n" +
            Texts.t("If Android does not ask any more, open the app settings. For messages and calls you may first have to tap the three dots there and allow restricted settings.");
    }

    private void appSettings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
    }

    /** Opened from a shortcut on the app's icon. */
    private void shortcut(Intent intent) {
        String action = intent.getAction();
        if ("app.onlybackup.BACKUP".equals(action)) ui.post(this::chooseBackup);
        else if ("app.onlybackup.SETTINGS".equals(action)) ui.post(this::showSettings);
    }

    @Override protected void onResume() {
        super.onResume();
        seen = true;
        updates.resume();
        // Nothing pops up over the welcome screen.
        ui.post(() -> updates.finishStartup(!welcoming()));
        loadBackups();
        showHome();
        if (backupWaitsForStorage && hasStorage(this)) { backupWaitsForStorage = false; chooseBackup(); }
        if (afterReturn != null) { Runnable then = afterReturn; afterReturn = null; then.run(); }
        else resumeInstalling();
    }

    /** Goes on with installing when Android closed OnlyBackup while it was being allowed. */
    private void resumeInstalling() {
        String id = Choices.saved(this).getString("installFrom", null);
        if (id == null) return;
        Set<String> names = Choices.saved(this).getStringSet("installNames", Set.of());
        Choices.saved(this).edit().remove("installFrom").remove("installNames").apply();
        if (!hasStorage(this) || !getPackageManager().canRequestPackageInstalls()) return;
        showApps(id);
        try {
            for (Apps.Saved one : Apps.saved(Backups.store().backup(id))) if (names.contains(one.name())) installing.add(one);
        } catch (java.io.IOException | org.json.JSONException error) { return; }
        installNext();
    }

    @Override protected void onPause() {
        seen = false;
        ui.removeCallbacks(watch);
        updates.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        unregisterReceiver(installed);
        updates.close();
        super.onDestroy();
    }

    void updateWaiting() {
        if (seen && (settingsDialog == null || !settingsDialog.isShowing())) showHome();
    }

    private int dp(int value) { return AppDialog.dp(this, value); }
    private void toast(String text) { Toast.makeText(this, Texts.t(text), Toast.LENGTH_LONG).show(); }

    private void useThemeInWindow() {
        getWindow().setBackgroundDrawable(new ColorDrawable(Theme.page));
        getWindow().setStatusBarColor(Theme.page);
        getWindow().setNavigationBarColor(Theme.page);
    }

    // Permissions.

    static boolean hasStorage(Context context) {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean granted(Context context, String[] permissions) {
        for (String permission : permissions)
            if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    private void askStorage() { askStorage(() -> {}); }

    /** Before Android 11 the answer comes here; newer ones show their settings, and onResume goes on. */
    private void askStorage(Runnable then) {
        if (Build.VERSION.SDK_INT < 30) {
            ask(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, () -> {
                loadBackups(); showHome();
                if (hasStorage(this) && backupWaitsForStorage) { backupWaitsForStorage = false; chooseBackup(); }
                then.run();
            });
            return;
        }
        try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); }
        catch (ActivityNotFoundException missing) { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
    }

    private void ask(String[] wanted, Runnable then) {
        LinkedHashSet<String> all = new LinkedHashSet<>(Arrays.asList(wanted));
        if (all.contains(Manifest.permission.READ_SMS)) Collections.addAll(all, SmsDefault.PERMISSIONS);
        String[] permissions = all.toArray(new String[0]);
        asked = permissions;
        afterPermissions = then;
        requestPermissions(permissions, ASK_PERMISSIONS);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request != ASK_PERMISSIONS || afterPermissions == null) return;
        Runnable then = afterPermissions;
        afterPermissions = null;
        then.run();
    }

    /** Asks for what the chosen kinds need, then goes on with those that are allowed. */
    private void withPermissions(List<Kind> kinds, boolean restoring, java.util.function.Consumer<List<Kind>> then) {
        LinkedHashSet<String> needed = new LinkedHashSet<>();
        for (Kind kind : kinds) for (String permission : kind.permissions(restoring))
            if (!granted(this, new String[]{permission})) needed.add(permission);
        Runnable go = () -> {
            List<Kind> allowed = new ArrayList<>(), refused = new ArrayList<>();
            for (Kind kind : kinds) (granted(this, kind.permissions(restoring)) ? allowed : refused).add(kind);
            if (refused.isEmpty()) { then.accept(allowed); return; }
            new AppDialog.Builder(this).setTitle("Not allowed").setMessage(refusal(refused))
                .setPositiveButton("Continue without", (d, w) -> then.accept(allowed))
                .setNeutralButton("App settings", (d, w) -> appSettings())
                .setNegativeButton("Cancel", null).show();
        };
        if (needed.isEmpty()) go.run();
        else ask(needed.toArray(new String[0]), go);
    }

    // The screen.

    private void loadBackups() { backups = hasStorage(this) ? Backups.list() : List.of(); }

    private void showHome() {
        ui.removeCallbacks(watch);
        int place = scroll.getScrollY();
        page.removeAllViews();
        scroll.setBackgroundColor(Theme.page);
        if (welcoming()) { welcome(); return; }
        header();
        Job job = BackupApp.job;
        shown = job;
        boolean busy = BackupApp.busy();

        if (Blocked.allowed(this) && !busy) {
            LinearLayout card = card();
            card.addView(title("Switch your messaging app back"));
            card.addView(text("OnlyBackup is still the default SMS app. New picture messages are lost until you switch back."));
            Button back = button("Switch back", true, this::switchBack);
            back.setText(switchBackWords());
            card.addView(back, wide(12));
        }
        if (job != null) {
            if (job.finished) result(job);
            else running(job);
        }
        if (!hasStorage(this)) {
            LinearLayout card = card();
            card.addView(title("Access to your files"));
            card.addView(text("The backup is a folder in the phone's storage. Allow access to files so OnlyBackup can write it and find your backups."));
            card.addView(button("Allow access", true, this::askStorage), wide(12));
        }

        LinearLayout card = card();
        card.addView(title("Back up this phone"));
        card.addView(text(backups.isEmpty() ? Texts.t("No backup yet") : Texts.t("Last backup: %s", date(backups.get(0).time()))));
        Button start = button("Back up now", true, this::chooseBackup);
        start.setTag("onlybackup-start");
        start.setEnabled(!busy);
        start.setAlpha(busy ? .4f : 1);
        card.addView(start, wide(14));

        if (!backups.isEmpty()) {
            SettingsList list = new SettingsList(this);
            list.group("Your backups");
            for (Backups.Info info : backups) list.entry(R.drawable.ic_settings_restore, date(info.time()),
                info.device() + " · " + Formatter.formatShortFileSize(this, info.bytes()), "onlybackup-backup", () -> open(info));
            page.addView(list.cards(), new LinearLayout.LayoutParams(-1, -2));
        }
        TextView note = text("Backups stay on this phone, in the OnlyBackup folder. A factory reset erases them: copy that folder to a computer or memory card first, and put it back to restore.");
        note.setTextSize(13);
        note.setTextColor(0xffaeb9c4);
        page.addView(note, wide(4));
        Button folder = button("Open backup folder", false, this::openFolder);
        folder.setTag("onlybackup-folder");
        page.addView(folder, wide(12));
        scroll.post(() -> scroll.scrollTo(0, place));
        if (busy && seen) ui.post(watch);
        offerSwitchBack();
    }

    /** Once after the work that needed it: a pop-up to give the messages back. */
    private void offerSwitchBack() {
        if (!seen || BackupApp.busy() || !Choices.saved(this).getBoolean("giveBack", false) || !Blocked.allowed(this)) return;
        Choices.saved(this).edit().remove("giveBack").apply();
        AlertDialog dialog = new AppDialog.Builder(this).setTitle("Switch your messaging app back")
            .setMessage("OnlyBackup is still the default SMS app. New picture messages are lost until you switch back.")
            .setPositiveButton("Switch back", (d, w) -> switchBack())
            .setNegativeButton("Later", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(switchBackWords());
    }

    private String switchBackWords() {
        String before = Choices.saved(this).getString("smsBefore", null);
        return before == null ? Texts.t("Switch back") : Texts.t("Switch back to %s", SmsDefault.name(this, before));
    }

    private void switchBack() {
        String before = Choices.saved(this).getString("smsBefore", null);
        if (Build.VERSION.SDK_INT >= 29) {
            SmsDefault.canTake(this, false);
            switchedBack(before, 60);
        } else if (before != null) {
            // Older Android asks "change to this app?" itself.
            startActivity(new Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, before));
        } else chooseMessagingApp();
    }

    /** Android takes a moment. If it gives the messages to nobody or to another app, its settings open. */
    private void switchedBack(String before, int tries) {
        if (isDestroyed()) return;
        String now = Telephony.Sms.getDefaultSmsPackage(this);
        if (!getPackageName().equals(now) && now != null) {
            Toast.makeText(this, Texts.t("%s is your messaging app again", SmsDefault.name(this, now)), Toast.LENGTH_LONG).show();
            showHome();
            if (before != null && !before.equals(now)) chooseMessagingApp();
        } else if (tries > 0) ui.postDelayed(() -> switchedBack(before, tries - 1), 500);
        else {
            SmsDefault.canTake(this, true);
            chooseMessagingApp();
        }
    }

    private void chooseMessagingApp() {
        try { startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)); }
        catch (ActivityNotFoundException missing) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }

    /** Android's own file manager, at the folder of the backups. */
    static Intent folderIntent() {
        Uri folder = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + Backups.FOLDER);
        return new Intent(Intent.ACTION_VIEW).setDataAndType(folder, DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private void openFolder() {
        if (!hasStorage(this)) { askStorage(); return; }
        try {
            // Before the first backup there is no folder yet.
            Backups.store().prepare();
            startActivity(folderIntent());
        } catch (java.io.IOException | ActivityNotFoundException | SecurityException error) {
            EventLog.w("OnlyBackup", "Cannot open the folder", error);
            toast("No app could open the folder. Look for OnlyBackup in your files app.");
        }
    }

    private void header() {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), dp(4), 0, dp(16));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.loading_logo);
        header.addView(logo, new LinearLayout.LayoutParams(dp(42), dp(42)));
        TextView name = new TextView(this);
        name.setText("OnlyBackup");
        name.setTextColor(Color.WHITE);
        name.setTextSize(24);
        name.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(0, -2, 1);
        middle.setMarginStart(dp(12));
        header.addView(name, middle);
        ImageButton gear = new ImageButton(this);
        gear.setImageResource(R.drawable.ic_gear);
        gear.setImageTintList(ColorStateList.valueOf(updates.waiting() != null ? Theme.accent : Color.WHITE));
        gear.setBackground(AppDialog.action(this, false));
        gear.setContentDescription(Texts.t("OnlyBackup settings"));
        gear.setTag("onlybackup-settings");
        gear.setOnClickListener(v -> showSettings());
        header.addView(gear, new LinearLayout.LayoutParams(dp(48), dp(48)));
        page.addView(header, new LinearLayout.LayoutParams(-1, -2));
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(AppDialog.shape(this, Theme.card, Theme.border, 24));
        page.addView(card, wide(0));
        ((LinearLayout.LayoutParams)card.getLayoutParams()).bottomMargin = dp(14);
        return card;
    }

    private LinearLayout.LayoutParams wide(int top) {
        LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(-1, -2);
        place.topMargin = dp(top);
        return place;
    }

    private TextView title(String words) {
        TextView view = text(words);
        view.setTextColor(Color.WHITE);
        view.setTextSize(18);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private TextView text(String words) {
        TextView view = new TextView(this);
        view.setText(Texts.t(words));
        view.setTextColor(Theme.BODY);
        view.setTextSize(15);
        view.setLineSpacing(dp(3), 1f);
        view.setPadding(dp(4), dp(2), dp(4), dp(2));
        return view;
    }

    private Button button(String words, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setText(Texts.t(words));
        button.setStateListAnimator(null);
        button.setMinHeight(dp(48));
        AppDialog.button(button, primary);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private String date(long time) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Texts.locale()).format(new Date(time));
    }

    private void running(Job job) {
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout card = card();
        card.addView(title(job.restoring ? "Restoring" : "Backing up"));
        progressStep = text(job.step);
        card.addView(progressStep);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(ColorStateList.valueOf(Theme.accent));
        progress.setIndeterminateTintList(ColorStateList.valueOf(Theme.accent));
        card.addView(progress, wide(10));
        progressCount = text("");
        card.addView(progressCount);
        card.addView(button("Cancel", false, () -> job.cancel = true), wide(10));
        showProgress(job);
    }

    private void showProgress(Job job) {
        progressStep.setText(Texts.t(job.step));
        int total = job.total, done = job.done;
        progress.setIndeterminate(total == 0);
        progress.setMax(Math.max(1, total));
        progress.setProgress(done);
        progressCount.setText(total == 0 ? "" : done + " / " + total);
    }

    private void result(Job job) {
        LinearLayout card = card();
        card.addView(title(job.failure == null ? job.restoring ? "Restore finished" : "Backup finished"
            : job.restoring ? "Restore stopped" : "Backup stopped"));
        if (job.failure != null) card.addView(text(job.failure));
        String found = lines(job.counts);
        if (job.failure == null && (!found.isEmpty() || job.already.isEmpty())) card.addView(text(!found.isEmpty() ? found
            : job.restoring ? job.problems.isEmpty() && !job.kinds.equals(List.of(Kind.APPS))
                ? "Everything in the backup is on this phone already." : "Nothing was restored."
            : "There was nothing to save."));
        if (!job.already.isEmpty()) {
            card.addView(text(Texts.t("Already on this phone, so not restored:") + "\n" + lines(job.already)));
            card.addView(text("If you deleted some of these, they are probably still in the recycle bin of the app that shows them. Restore them from there."));
        }
        int missing = job.restoring && job.kinds.contains(Kind.APPS) ? missingApps(job.id) : 0;
        if (missing > 0) card.addView(text(Texts.t("Apps not installed yet: %s. Tap Install apps; Android asks about each one.", missing)));
        synchronized (job.problems) {
            if (!job.problems.isEmpty()) {
                // The same trouble many times is said once, with how often.
                Map<String, Integer> times = new LinkedHashMap<>();
                for (String problem : job.problems) times.merge(problem, 1, Integer::sum);
                StringBuilder all = new StringBuilder(Texts.t("%s things did not work:", job.problems.size()));
                int shown = 0;
                for (Map.Entry<String, Integer> one : times.entrySet()) {
                    if (shown++ == 12) { all.append("\n…"); break; }
                    all.append('\n').append(one.getKey()).append(one.getValue() > 1 ? " (×" + one.getValue() + ")" : "");
                }
                TextView problems = text("");
                problems.setText(all);
                problems.setTextColor(0xffffb86b);
                card.addView(problems);
            }
        }
        if (job.restoring && job.kinds.contains(Kind.APPS)) card.addView(button("Install apps", true, () -> showApps(job.id)), wide(12));
        card.addView(button("OK", false, () -> { BackupApp.job = null; LastRestore.forget(this); showHome(); }), wide(8));
    }

    private String lines(Map<Kind, Integer> counts) {
        StringBuilder lines = new StringBuilder();
        synchronized (counts) {
            for (Map.Entry<Kind, Integer> one : counts.entrySet())
                lines.append(Texts.t(one.getKey().title)).append(": ").append(one.getValue()).append('\n');
        }
        return lines.toString().trim();
    }

    private int missingApps(String id) {
        if (!hasStorage(this)) return 0;
        try {
            int missing = 0;
            for (Apps.Saved one : Apps.saved(Backups.store().backup(id))) if (!Apps.installed(this, one)) missing++;
            return missing;
        } catch (java.io.IOException | org.json.JSONException error) { return 0; }
    }

    // Backing up.

    private void chooseBackup() {
        if (BackupApp.busy()) return;
        if (!hasStorage(this)) { backupWaitsForStorage = true; askStorage(); return; }
        chooseKinds("Back up now", Kind.offered(), null, "Start", kinds -> {
            // What is not allowed shows as off, and keeps what was chosen for when it is.
            for (Kind kind : Kind.offered()) if (available(kind)) Choices.include(this, kind, kinds.contains(kind));
            withPermissions(kinds, false, allowed -> withSmsRole(allowed, false, ready -> start(new Job(false, ready, null))));
        });
    }

    /** A switch for each kind; counts is null for a new backup. */
    private void chooseKinds(String heading, List<Kind> offered, Map<Kind, Integer> counts, String action,
            java.util.function.Consumer<List<Kind>> then) {
        SettingsList list = new SettingsList(this);
        list.group(null);
        Map<Kind, Switch> switches = new EnumMap<>(Kind.class);
        for (Kind kind : offered) {
            Switch toggle = list.toggle(kind.icon, kind.title,
                counts == null ? kind.summary : Texts.t("%s saved", counts.get(kind)), "onlybackup-kind-" + kind.name(),
                counts != null || Choices.included(this, kind) && available(kind));
            if (counts == null) toggle.setOnCheckedChangeListener((view, on) -> {
                if (!on || available(kind)) return;
                toggle.setChecked(false);
                allow(kind, toggle);
            });
            switches.put(kind, toggle);
        }
        new AppDialog.Builder(this).setTitle(heading).setView(list.view())
            .setPositiveButton(action, (d, w) -> {
                List<Kind> kinds = new ArrayList<>();
                for (Map.Entry<Kind, Switch> one : switches.entrySet()) if (one.getValue().isChecked()) kinds.add(one.getKey());
                if (!kinds.isEmpty()) then.accept(kinds);
            })
            .setNegativeButton("Cancel", null).show();
    }

    private void start(Job job) {
        if (job.kinds.isEmpty() || !BackupApp.begin(job)) return;
        LastRestore.forget(this);
        if (Blocked.allowed(this)) Choices.saved(this).edit().putBoolean("giveBack", true).apply();
        try { startForegroundService(new Intent(this, BackupService.class)); }
        catch (RuntimeException refused) {
            EventLog.w("OnlyBackup", "Cannot start", refused);
            job.finished = true;
            job.failure = "Something went wrong. Report a problem in the settings.";
        }
        scroll.scrollTo(0, 0);
        showHome();
    }

    // Restoring.

    private void open(Backups.Info info) {
        StringBuilder holds = new StringBuilder(info.device()).append(" · ").append(Formatter.formatShortFileSize(this, info.bytes())).append('\n');
        for (Map.Entry<Kind, Integer> one : info.counts().entrySet())
            holds.append('\n').append(Texts.t(one.getKey().title)).append(": ").append(one.getValue());
        if (!Kind.offered().containsAll(info.counts().keySet()))
            holds.append("\n\n").append(Texts.t("This backup has messages. To restore them, switch on Message backups in More settings."));
        new AppDialog.Builder(this).setTitle(date(info.time())).setMessage(holds)
            .setPositiveButton("Restore", (d, w) -> chooseRestore(info))
            .setNeutralButton("Delete", (d, w) -> confirmDelete(info))
            .setNegativeButton("Close", null).show();
    }

    private void confirmDelete(Backups.Info info) {
        if (BackupApp.busy()) { toast("Wait until the backup is finished"); return; }
        new AppDialog.Builder(this).setTitle("Delete this backup?").setMessage("This cannot be undone.")
            .setPositiveButton("Delete", (d, w) -> new Thread(() -> {
                try { Backups.store().deleteBackup(info.id()); }
                catch (java.io.IOException error) { EventLog.w("OnlyBackup", "Cannot delete", error); }
                ui.post(() -> { loadBackups(); if (seen) showHome(); });
            }).start())
            .setNegativeButton("Cancel", null).show();
    }

    private void chooseRestore(Backups.Info info) {
        if (BackupApp.busy()) { toast("Wait until the backup is finished"); return; }
        List<Kind> held = new ArrayList<>(info.counts().keySet());
        held.retainAll(Kind.offered());
        chooseKinds("Restore", held, info.counts(), "Restore", kinds ->
            withPermissions(kinds, true, allowed -> withSmsRole(allowed, true, ready -> withSettingsAccess(ready, last -> {
                if (last.equals(List.of(Kind.APPS))) { showApps(info.id()); return; }
                Job job = new Job(true, last, info.id());
                for (Kind kind : kinds) if (!last.contains(kind)) job.problem(kind, "Not restored, as Android did not allow it", null);
                start(job);
            }))));
    }

    /** Some things Android gives only to the default SMS app, so OnlyBackup is that for a moment. */
    private void withSmsRole(List<Kind> kinds, boolean restoring, java.util.function.Consumer<List<Kind>> then) {
        List<Kind> without = new ArrayList<>(kinds);
        without.remove(Kind.BLOCKED);
        // Saving messages needs no more than their permission.
        if (restoring) without.remove(Kind.MESSAGES);
        if (without.size() == kinds.size() || Blocked.allowed(this)) { then.accept(kinds); return; }
        new AppDialog.Builder(this).setTitle("Default SMS app")
            .setMessage("Android only lets the default SMS app restore messages, and read or restore blocked numbers. Make OnlyBackup the default, and choose your usual app again as soon as it is done. Picture messages that arrive in between are lost.")
            .setPositiveButton("Continue", (d, w) -> {
                Runnable take = () -> {
                    afterRole = () -> {
                        if (Blocked.allowed(this)) then.accept(kinds);
                        else notSmsApp(without, then);
                    };
                    Choices.saved(this).edit().putString("smsBefore", Telephony.Sms.getDefaultSmsPackage(this)).apply();
                    SmsDefault.canTake(this, true);
                    Intent request = null;
                    if (Build.VERSION.SDK_INT >= 29) {
                        RoleManager roles = getSystemService(RoleManager.class);
                        if (roles.isRoleAvailable(RoleManager.ROLE_SMS)) request = roles.createRequestRoleIntent(RoleManager.ROLE_SMS);
                    }
                    if (request == null) request = new Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                        .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, getPackageName());
                    try { startActivityForResult(request, ASK_SMS_ROLE); }
                    catch (ActivityNotFoundException missing) { afterRole = null; notSmsApp(without, then); }
                };
                // Allowed by the person first, so that switching back does not close OnlyBackup.
                if (granted(this, SmsDefault.PERMISSIONS)) take.run();
                else ask(SmsDefault.PERMISSIONS, take);
            })
            .setNeutralButton("Skip these", (d, w) -> then.accept(without))
            .setNegativeButton("Cancel", null).show();
    }

    /** Android refused, as it may for a downloaded app. Says so, instead of leaving the messages out unseen. */
    private void notSmsApp(List<Kind> without, java.util.function.Consumer<List<Kind>> then) {
        AlertDialog.Builder dialog = new AppDialog.Builder(this).setTitle("Not the default SMS app")
            .setMessage("Without that, text messages cannot be restored, and blocked numbers cannot be read or restored.\n\nFor a downloaded app Android may first want this: open the app settings, tap the three dots, allow restricted settings, and try again.")
            .setNeutralButton("App settings", (d, w) -> appSettings())
            .setNegativeButton("Cancel", null);
        if (!without.isEmpty()) dialog.setPositiveButton("Continue without", (d, w) -> then.accept(without));
        dialog.show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != ASK_SMS_ROLE || afterRole == null) return;
        Runnable then = afterRole;
        afterRole = null;
        ui.post(then);
    }

    private void withSettingsAccess(List<Kind> kinds, java.util.function.Consumer<List<Kind>> then) {
        if (!kinds.contains(Kind.SETTINGS) || Settings.System.canWrite(this)) { then.accept(kinds); return; }
        new AppDialog.Builder(this).setTitle("Phone settings")
            .setMessage("To put back sounds, brightness and screen timeout, allow OnlyBackup to change system settings. The restore goes on when you come back.")
            .setPositiveButton("Allow", (d, w) -> {
                // Allowed there or not, the rest is restored; what still needs it is listed afterwards.
                afterReturn = () -> then.accept(kinds);
                startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName())));
            })
            .setNeutralButton("Wallpaper only", (d, w) -> then.accept(kinds))
            .setNegativeButton("Cancel", null).show();
    }

    // Installing apps.

    private void showApps(String id) {
        appsOf = id;
        List<Apps.Saved> apps;
        try { apps = Apps.saved(Backups.store().backup(id)); }
        catch (Exception error) { EventLog.w("OnlyBackup", "Cannot read the apps", error); toast("Could not be restored"); return; }
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), dp(8));
        content.addView(text("Android asks about each app. An app from a different kind of phone may not install; get it from its store then."));
        appButtons.clear();
        installing.clear();
        content.addView(button("Install all missing", true, () -> {
            installing.clear();
            for (Apps.Saved one : apps) if (!Apps.installed(this, one)) installing.add(one);
            installNext();
        }), wide(10));
        for (Apps.Saved one : apps) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(one.label());
            name.setText(one.label());
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            Button install = button("Install", false, () -> { installing.add(one); installNext(); });
            appButtons.put(one.name(), install);
            row.addView(install, new LinearLayout.LayoutParams(-2, -2));
            row.setTag(one);
            content.addView(row, wide(8));
        }
        ScrollView list = new ScrollView(this);
        list.addView(content);
        appsDialog = new AppDialog.Builder(this).setTitle("Apps").setView(list).setPositiveButton("Close", null).create();
        appsDialog.setOnDismissListener(d -> installing.clear());
        appsDialog.show();
        refreshAppButtons();
    }

    private void refreshAppButtons() {
        if (appsDialog == null || !appsDialog.isShowing()) return;
        for (Button button : appButtons.values()) {
            View row = (View)button.getParent();
            boolean there = Apps.installed(this, (Apps.Saved)row.getTag());
            button.setText(Texts.t(there ? "Installed" : "Install"));
            button.setEnabled(!there);
            button.setAlpha(there ? .4f : 1);
        }
    }

    private void installNext() {
        if (installerBusy) return;
        Apps.Saved next = installing.poll();
        if (next == null) return;
        if (!getPackageManager().canRequestPackageInstalls()) {
            installing.addFirst(next);
            // Android may close OnlyBackup when this is allowed, so what was to be installed is written down.
            Set<String> names = new HashSet<>();
            for (Apps.Saved one : installing) names.add(one.name());
            Choices.saved(this).edit().putString("installFrom", appsOf).putStringSet("installNames", names).apply();
            afterReturn = () -> {
                Choices.saved(this).edit().remove("installFrom").remove("installNames").apply();
                if (getPackageManager().canRequestPackageInstalls()) installNext();
                else {
                    installing.clear();
                    toast("Not installed: allow OnlyBackup to install apps first");
                }
            };
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        installerBusy = true;
        new Thread(() -> {
            try { Apps.install(this, Backups.store(), next); }
            catch (Exception error) {
                EventLog.w("OnlyBackup", "Cannot install", error);
                ui.post(() -> { installerBusy = false; toast("Android could not install this app"); installNext(); });
            }
        }).start();
    }

    // Settings.

    private void openExternal(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)); }
        catch (ActivityNotFoundException missing) { toast("No browser available for this link"); }
    }

    private String installedVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException impossible) { return ""; }
    }

    private void showSettings() {
        if (isFinishing() || settingsDialog != null && settingsDialog.isShowing()) return;
        AlertDialog[] menu = new AlertDialog[1];
        java.util.function.Function<Runnable, Runnable> leave = action -> () -> { menu[0].dismiss(); ui.post(action); };
        SettingsList list = new SettingsList(this);
        UpdateInfo update = updates.waiting();
        if (update != null) {
            list.group(null);
            list.entry(R.drawable.ic_settings_download, "Update available", Texts.t("Version %s", update.versionName),
                "onlybackup-update", leave.apply(() -> updates.offer(update, true)));
        }
        list.group(null);
        list.entry(R.drawable.ic_settings_news, "What's new", "What every version added", "onlybackup-whats-new",
            leave.apply(() -> goesBack(whatsNew(), this::showSettings)));
        list.entry(R.drawable.ic_settings_more, "More settings", "Updates, backups, look and tools", "onlybackup-more",
            leave.apply(() -> moreSettings(this::showSettings, 0)));
        list.entry(R.drawable.ic_settings_report, "Report a problem", "Tell us what went wrong", "onlybackup-report",
            leave.apply(() -> new Thread(() -> {
                String errors = ProblemReport.recentErrors();
                ui.post(() -> { if (!isFinishing() && !isDestroyed()) goesBack(reportProblem(errors), this::showSettings); });
            }).start()));
        Button support = button("Support OnlyBackup on Ko-fi", true, () -> { menu[0].dismiss(); openExternal(KOFI); });
        support.setText("♥  " + support.getText());
        list.add(support);
        LinearLayout pair = new LinearLayout(this);
        pair.addView(button("OnlyBackup GitHub", false, () -> { menu[0].dismiss(); openExternal(GITHUB); }),
            new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0, -2, 1);
        second.setMarginStart(dp(8));
        pair.addView(button("Other projects", false, () -> { menu[0].dismiss(); openExternal(PROJECTS); }), second);
        list.add(pair);
        settingsDialog = menu[0] = new AppDialog.Builder(this).setTitle("OnlyBackup settings")
            .setSubtitle(Texts.t("Version %s", installedVersion())).setView(list.view()).setPositiveButton("Done", null).create();
        settingsDialog.show();
    }

    /** Leaving this menu goes back to the one it was opened from. */
    private void goesBack(AlertDialog menu, Runnable back) {
        for (int which : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE}) {
            Button button = menu.getButton(which);
            String text = button == null ? "" : button.getText().toString();
            if (text.equals(Texts.t("Close")) || text.equals(Texts.t("Done"))) button.setText(Texts.t("Back"));
        }
        menu.setOnDismissListener(closed -> { if (!isFinishing() && !isDestroyed()) back.run(); });
    }

    /** More settings: where leaving it goes back to, and how far down its list to start. */
    private void moreSettings(Runnable back, int scrolled) {
        ScrollView[] rows = new ScrollView[1];
        java.util.function.Function<Runnable, Runnable> leave = action -> () -> {
            moreDialog.setOnDismissListener(null);
            moreDialog.dismiss();
            action.run();
        };
        java.util.function.Function<java.util.function.Supplier<AlertDialog>, Runnable> open = next -> leave.apply(() -> {
            int place = rows[0].getScrollY();
            goesBack(next.get(), () -> moreSettings(back, place));
        });
        // These menus have the colors too, so they open again with the new ones.
        java.util.function.Consumer<Runnable> recolor = change -> leave.apply(() -> {
            int place = rows[0].getScrollY();
            change.run();
            useThemeInWindow();
            showHome();
            moreSettings(back, place);
        }).run();
        SettingsList list = new SettingsList(this);
        list.group("Updates");
        list.entry(R.drawable.ic_settings_download, "Check for updates", "Look for a new version now", "onlybackup-check",
            leave.apply(() -> ui.post(() -> updates.check(true))));
        Switch automatic = list.toggle(R.drawable.ic_settings_refresh, "Automatic check", "Look for updates when OnlyBackup opens",
            "onlybackup-automatic", updates.automaticUpdatesEnabled());
        automatic.setOnCheckedChangeListener((b, on) -> updates.setAutomaticUpdates(on));
        Switch betas = list.toggle(R.drawable.ic_settings_beta, "Beta updates", "Get new things early, with more bugs",
            "onlybackup-beta-updates", updates.betaUpdatesEnabled());
        betas.setOnCheckedChangeListener((b, on) -> updates.setBetaUpdates(on));

        list.group("Backups");
        Switch messages = list.toggle(R.drawable.ic_kind_messages, "Message backups", "SMS, MMS and blocked numbers",
            "onlybackup-messages", BuildConfig.MESSAGES);
        messages.setOnCheckedChangeListener((b, on) -> {
            if (on == BuildConfig.MESSAGES) return;
            // It shows what is installed, so it stays as it is until the other version is.
            messages.setChecked(BuildConfig.MESSAGES);
            leave.apply(() -> goesBack(changeEdition(), () -> moreSettings(back, 0))).run();
        });
        list.entry(R.drawable.ic_settings_refresh, "Backup reminder", Choices.SCHEDULES[Choices.schedule(this)], "onlybackup-schedule",
            open.apply(this::scheduleSettings));
        int keep = Choices.keep(this);
        list.entry(R.drawable.ic_settings_storage, "Backups to keep", keep == 0 ? "All" : String.valueOf(keep), "onlybackup-keep",
            open.apply(this::keepSettings));

        list.group("Look");
        int language = Texts.CODES.indexOf(Texts.chosen(this));
        list.entry(R.drawable.ic_settings_language, "Language", language < 0 ? "Same as phone" : Texts.NAMES.get(language),
            "onlybackup-language", open.apply(this::languageSettings));
        Switch black = list.toggle(R.drawable.ic_settings_black, "Black theme", "Full black, for OLED screens", "onlybackup-black", Theme.black());
        black.setOnCheckedChangeListener((b, on) -> recolor.accept(() -> Theme.saveBlack(this, on)));
        list.entry(R.drawable.ic_settings_color, "Accent color", Theme.NAMES[Theme.choice()], "onlybackup-accent",
            open.apply(() -> colorSettings()));
        Switch animation = list.toggle(R.drawable.ic_settings_animation, "Animations", "Movement in menus", "onlybackup-animations", app.animations());
        animation.setOnCheckedChangeListener((b, on) -> {
            app.saveAnimations(on);
            AppDialog.animate(moreDialog.getWindow());
        });

        list.group("Tools");
        list.entry(R.drawable.ic_settings_storage, "Free up space", "Delete what no backup uses", "onlybackup-storage",
            leave.apply(this::freeSpace));
        list.entry(R.drawable.ic_settings_restore, "Restore defaults", "Put every setting back", "onlybackup-restore",
            open.apply(this::confirmDefaults));
        list.entry(R.drawable.ic_settings_info, "About OnlyBackup", "Version and licenses", "onlybackup-about",
            open.apply(() -> new AppDialog.Builder(this).setTitle("OnlyBackup " + installedVersion())
                .setMessage(Texts.t("A backup of your phone that stays on your phone. Nothing is uploaded; the internet is used only to look for updates.") +
                    "\n\nGPLv3")
                .setPositiveButton("Close", null).show()));
        moreDialog = new AppDialog.Builder(this).setTitle("More settings").setSubtitle("OnlyBackup " + installedVersion())
            .setView(rows[0] = list.view()).setPositiveButton("Done", null).create();
        moreDialog.show();
        goesBack(moreDialog, back);
        // Back in the list where it was left, before it is first drawn.
        if (scrolled > 0) rows[0].getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                rows[0].getViewTreeObserver().removeOnPreDrawListener(this);
                rows[0].scrollTo(0, scrolled);
                return true;
            }
        });
    }

    private AlertDialog choose(String heading, String[] names, int chosen, java.util.function.IntConsumer then) {
        return new AppDialog.Builder(this).setTitle(heading)
            .setSingleChoiceItems(names, chosen, (dialog, which) -> { then.accept(which); dialog.dismiss(); })
            .setNegativeButton("Cancel", null).show();
    }

    private AlertDialog scheduleSettings() {
        String[] names = new String[Choices.SCHEDULES.length];
        for (int i = 0; i < names.length; i++) names[i] = Texts.t(Choices.SCHEDULES[i]);
        return choose("Backup reminder", names, Choices.schedule(this), which -> {
            Choices.saved(this).edit().putInt("schedule", which).remove("remindSince").remove("reminded").apply();
            Reminder.schedule(this);
            if (which > 0) allowNotifications();
        });
    }

    /** A reminder that cannot be shown is no use, so Android is asked here. */
    private void allowNotifications() {
        Runnable then = () -> {
            if (getSystemService(android.app.NotificationManager.class).areNotificationsEnabled())
                toast("A notification reminds you when a backup is due");
            else new AppDialog.Builder(this).setTitle("Not allowed")
                .setMessage("Without notifications OnlyBackup cannot remind you. Allow them in the app settings.")
                .setPositiveButton("App settings", (d, w) -> appSettings())
                .setNegativeButton("Close", null).show();
        };
        if (Build.VERSION.SDK_INT >= 33 && !granted(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}))
            ask(new String[]{Manifest.permission.POST_NOTIFICATIONS}, then);
        else then.run();
    }

    private AlertDialog keepSettings() {
        int[] numbers = {1, 3, 5, 10, 0};
        int chosen = 1;
        String[] names = new String[numbers.length];
        for (int i = 0; i < numbers.length; i++) {
            names[i] = numbers[i] == 0 ? Texts.t("All") : String.valueOf(numbers[i]);
            if (numbers[i] == Choices.keep(this)) chosen = i;
        }
        // Older ones are removed after the next backup, not now.
        return choose("Backups to keep", names, chosen, which -> Choices.saved(this).edit().putInt("keep", numbers[which]).apply());
    }

    private AlertDialog languageSettings() {
        List<String> names = new ArrayList<>(Texts.NAMES);
        names.add(0, Texts.t("Same as phone"));
        return choose("Language", names.toArray(new String[0]), Texts.CODES.indexOf(Texts.chosen(this)) + 1, which -> {
            if (Texts.choose(this, which == 0 ? Texts.SAME_AS_PHONE : Texts.CODES.get(which - 1))) showHome();
        });
    }

    /** Each color beside its name. */
    private AlertDialog colorSettings() {
        String[] names = new String[Theme.NAMES.length];
        for (int i = 0; i < names.length; i++) names[i] = Texts.t(Theme.NAMES[i]);
        ArrayAdapter<String> colors = new ArrayAdapter<>(this, android.R.layout.simple_list_item_single_choice, names) {
            @Override public View getView(int position, View old, android.view.ViewGroup parent) {
                TextView row = (TextView)super.getView(position, old, parent);
                row.setTextColor(Color.WHITE);
                GradientDrawable dot = AppDialog.shape(MainActivity.this, Theme.swatch(position), 0x40ffffff, 14);
                dot.setSize(dp(28), dp(28));
                row.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, row.getCompoundDrawablesRelative()[2], null);
                row.setCompoundDrawablePadding(dp(16));
                return row;
            }
        };
        return new AppDialog.Builder(this).setTitle("Accent color")
            .setSingleChoiceItems(colors, Theme.choice(), (dialog, which) -> {
                Theme.saveChoice(this, which);
                showHome();
                dialog.dismiss();
            }).setNegativeButton("Cancel", null).show();
    }

    private void freeSpace() {
        if (BackupApp.busy() || !hasStorage(this)) { toast("Wait until the backup is finished"); return; }
        new Thread(() -> {
            long freed;
            try { freed = Backups.store().clean(); }
            catch (java.io.IOException error) { EventLog.w("OnlyBackup", "Cannot clean", error); freed = 0; }
            long size = freed;
            ui.post(() -> Toast.makeText(this, Texts.t("%s freed", Formatter.formatShortFileSize(this, size)), Toast.LENGTH_LONG).show());
        }).start();
    }

    private AlertDialog changeEdition() {
        boolean add = !BuildConfig.MESSAGES;
        return new AppDialog.Builder(this).setTitle(add ? "Add message backups?" : "Remove message backups?")
            .setMessage(add ? "OnlyBackup downloads its message version and Android installs it over this one. Your backups and settings stay.\n\nGoogle Play Protect may block it, because it can read messages."
                : "OnlyBackup downloads its version without messages and Android installs it over this one.\n\nMessages are no longer backed up. Backups with messages are deleted as newer backups replace them.")
            .setPositiveButton("Continue", (d, w) -> {
                Choices.saved(this).edit().putBoolean("askMessages", add).apply();
                updates.changeEdition();
            })
            .setNegativeButton("Cancel", null).show();
    }

    private AlertDialog confirmDefaults() {
        return new AppDialog.Builder(this).setTitle("Restore all defaults?")
            .setMessage("All settings of OnlyBackup go back to how they were when it was installed. Your backups stay.")
            .setPositiveButton("Restore", (d, w) -> {
                ((AlertDialog)d).setOnDismissListener(null);
                SharedPreferences.Editor edit = Choices.saved(this).edit();
                for (String name : Choices.saved(this).getAll().keySet())
                    if (!name.equals("setup") && !name.startsWith("betaUpdates") && !name.startsWith("updateOffer")) edit.remove(name);
                edit.apply();
                Theme.load(this);
                Texts.load(this);
                Reminder.schedule(this);
                useThemeInWindow();
                showHome();
                toast("All settings are back to their defaults");
            })
            .setNegativeButton("Cancel", null).show();
    }

    private AlertDialog reportProblem(String errors) {
        String version = installedVersion();
        String details = ProblemReport.details(this, version, updates.betaUpdatesEnabled(), errors);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(4), dp(20), dp(8));
        EditText description = new EditText(this);
        description.setHint(Texts.t("What went wrong, and what were you doing?"));
        description.setHintTextColor(0xffaeb9c4);
        description.setTextColor(Color.WHITE);
        description.setTextSize(16);
        description.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE |
            android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        description.setGravity(Gravity.TOP | Gravity.START);
        description.setMinLines(3);
        description.setMaxLines(6);
        description.setPadding(dp(12), dp(10), dp(12), dp(10));
        description.setBackground(AppDialog.shape(this, Theme.secondary, Theme.secondaryBorder, 14));
        content.addView(description, wide(0));
        content.addView(text("Nothing is sent until you choose where. GitHub opens in your browser with this filled in; reports there are public and need a free GitHub account. This is added to your text:"), wide(10));
        TextView added = text(details);
        added.setText(details);
        added.setTextSize(13);
        added.setTextIsSelectable(true);
        content.addView(added, wide(10));
        ScrollView list = new ScrollView(this);
        list.addView(content);
        return new AppDialog.Builder(this).setTitle("Report a problem").setView(list)
            .setPositiveButton("Open GitHub", (d, w) -> {
                ((AlertDialog)d).setOnDismissListener(null);
                openExternal(ProblemReport.issueUrl(description.getText().toString(), version, details));
            })
            .setNeutralButton("Share", (d, w) -> {
                ((AlertDialog)d).setOnDismissListener(null);
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Problem in OnlyBackup " + version)
                    .putExtra(Intent.EXTRA_TEXT, ProblemReport.text(description.getText().toString(), details)), Texts.t("Share report")));
            })
            .setNegativeButton("Cancel", null).show();
    }

    private AlertDialog whatsNew() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(4), dp(20), dp(8));
        ScrollView list = new ScrollView(this);
        list.addView(content);
        // One height from the start, so that the pop-up stays still when the list arrives.
        LinearLayout frame = new LinearLayout(this);
        frame.setOrientation(LinearLayout.VERTICAL);
        List<ReleaseNotes> saved = savedNotes();
        java.util.concurrent.atomic.AtomicReference<List<ReleaseNotes>> releases = new java.util.concurrent.atomic.AtomicReference<>(saved);
        boolean betas = updates.betaUpdatesEnabled();
        String installed = installedVersion();
        boolean[] beta = {saved.stream().anyMatch(release -> release.beta() && release.version().equals(UpdateInfo.tagName(installed)))};
        if (betas || beta[0]) {
            LinearLayout tabs = new LinearLayout(this);
            tabs.setPadding(dp(20), dp(4), dp(20), dp(8));
            Button[] tab = new Button[2];
            java.util.function.Consumer<Boolean> select = chosen -> {
                beta[0] = chosen;
                for (int i = 0; i < 2; i++) {
                    AppDialog.button(tab[i], (i == 1) == chosen);
                    tab[i].setSelected((i == 1) == chosen);
                }
                showNotes(content, releases.get(), chosen);
                list.scrollTo(0, 0);
            };
            tab[0] = button("Stable", !beta[0], () -> select.accept(false));
            tab[1] = button("Betas", beta[0], () -> select.accept(true));
            tabs.addView(tab[0], new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0, -2, 1);
            second.setMarginStart(dp(8));
            tabs.addView(tab[1], second);
            frame.addView(tabs, new LinearLayout.LayoutParams(-1, -2));
        }
        frame.addView(list, new LinearLayout.LayoutParams(-1, Math.round(getResources().getDisplayMetrics().heightPixels * .5f)));
        AlertDialog dialog = new AppDialog.Builder(this).setTitle("What's new").setView(frame).setPositiveButton("Close", null).show();
        // The versions saved in the app show at once; GitHub only adds newer ones.
        showNotes(content, saved, beta[0]);
        updates.releaseNotes(published -> {
            releases.set(ReleaseNotes.merged(saved, published));
            if (dialog.isShowing() && !releases.get().equals(saved)) showNotes(content, releases.get(), beta[0]);
        });
        return dialog;
    }

    /** One tab: the stable versions, or the betas. */
    private void showNotes(LinearLayout content, List<ReleaseNotes> releases, boolean betas) {
        content.removeAllViews();
        String installed = installedVersion();
        for (ReleaseNotes release : ReleaseNotes.only(releases, betas)) {
            TextView name = title(release.version());
            name.setText(release.version() + (release.version().equals(UpdateInfo.tagName(installed)) ? " · " + Texts.t("Installed") : ""));
            content.addView(name, wide(0));
            if (!release.date().isEmpty()) {
                TextView date = text("");
                date.setText(java.time.LocalDate.parse(release.date()).format(
                    java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(Texts.locale())));
                date.setTextColor(0xffaeb9c4);
                date.setTextSize(13);
                content.addView(date, wide(0));
            }
            TextView notes = text("");
            notes.setText(release.text());
            notes.setPadding(dp(4), dp(2), dp(4), dp(14));
            content.addView(notes, wide(0));
        }
        if (!updates.betaUpdatesEnabled()) content.addView(text("Betas get their own tab here when Beta updates is on."), wide(0));
    }

    private List<ReleaseNotes> savedNotes() {
        try (java.io.InputStream input = getAssets().open("whats-new.json");
             java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1;) bytes.write(buffer, 0, count);
            return ReleaseNotes.parse(bytes.toString("UTF-8"));
        } catch (java.io.IOException | org.json.JSONException error) {
            EventLog.w("OnlyBackup", "Cannot read the saved release notes", error);
            return List.of();
        }
    }
}
