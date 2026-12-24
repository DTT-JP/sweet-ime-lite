package io.github.sweetime;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Skips the version named by the update notification's Skip action. */
public final class UpdateSkipReceiver extends BroadcastReceiver {
    static final String EXTRA_VERSION = "version";

    @Override
    public void onReceive(Context context, Intent intent) {
        String version = intent.getStringExtra(EXTRA_VERSION);
        if (version != null && !version.isEmpty()) Updater.skip(context, version);
    }
}
