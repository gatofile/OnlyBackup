package app.onlybackup;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Android wants one; writing a message opens OnlyBackup, where the usual messaging app can be chosen again. */
public final class ComposeActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }
}
