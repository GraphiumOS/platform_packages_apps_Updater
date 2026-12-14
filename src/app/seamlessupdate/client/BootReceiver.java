package app.seamlessupdate.client;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.UserManager;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(final Context context, final Intent intent) {
        if (context.getSystemService(UserManager.class).isSystemUser()) {
            final SharedPreferences preferences = Settings.getPreferences(context);
            final SharedPreferences.Editor editor = preferences.edit()
                    .putBoolean(Settings.KEY_WAITING_FOR_REBOOT, false)
                    .remove(Settings.KEY_SCHEDULED_REBOOT_TIME);
            final String prevBuild = preferences.getString(Settings.KEY_LAST_SEEN_BUILD, null);
            if (!Build.VERSION.INCREMENTAL.equals(prevBuild)) {
                editor.putString(Settings.KEY_LAST_SEEN_BUILD, Build.VERSION.INCREMENTAL);
                if (prevBuild != null) {
                    editor.putLong(Settings.KEY_LAST_UPDATE_TIME, System.currentTimeMillis());
                }
            }
            editor.apply();
            UpdateStatusProvider.clearAvailable(context);
            PeriodicJob.schedule(context);
            WifiMonitor.syncRegistration(context);

            if (!preferences.contains(Settings.KEY_USE_SECURITY_PREVIEW_CHANNEL)) {
                NotificationHandler.showSetSecurityPreviewNotification(context);
            }
        } else {
            context.getPackageManager().setApplicationEnabledSetting(context.getPackageName(),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED, 0);
        }
    }
}
