package app.seamlessupdate.client;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

public class RebootReceiver extends BroadcastReceiver {
    private static final int SCHEDULED_REBOOT_REQUEST_CODE = 4201;

    static void reboot(final Context context) {
        Settings.getPreferences(context).edit()
                .remove(Settings.KEY_SCHEDULED_REBOOT_TIME)
                .apply();
        context.getSystemService(PowerManager.class).reboot(null);
    }

    static PendingIntent scheduledRebootIntent(final Context context) {
        final Intent intent = new Intent(context, RebootReceiver.class);
        return PendingIntent.getBroadcast(
                context,
                SCHEDULED_REBOOT_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void scheduleRebootAt(final Context context, final long triggerAtMillis) {
        final AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am != null) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis,
                    scheduledRebootIntent(context));
        }
        Settings.getPreferences(context).edit()
                .putLong(Settings.KEY_SCHEDULED_REBOOT_TIME, triggerAtMillis)
                .apply();
    }

    static void cancelScheduledReboot(final Context context) {
        final AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am != null) {
            am.cancel(scheduledRebootIntent(context));
        }
        Settings.getPreferences(context).edit()
                .remove(Settings.KEY_SCHEDULED_REBOOT_TIME)
                .apply();
    }

    @Override
    public void onReceive(final Context context, final Intent intent) {
        if (Settings.getPreferences(context).getBoolean(Settings.KEY_WAITING_FOR_REBOOT, false)) {
            reboot(context);
        } else {
            cancelScheduledReboot(context);
        }
    }
}
