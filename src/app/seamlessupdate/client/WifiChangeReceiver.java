package app.seamlessupdate.client;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.PowerManager;
import android.os.UserManager;
import android.text.TextUtils;
import android.util.Log;

/**
 * Triggered automatically by {@link WifiMonitor} whenever Wi-Fi connects or changes network.
 * Silently scans the local network (serve-update.sh / ota-server.py) and release channel;
 * if an update is found, publishes it to {@link UpdateStatusProvider} (which shows the top
 * "System update available" entry in Settings) and posts an update-available notification.
 */
public class WifiChangeReceiver extends BroadcastReceiver {
    private static final String TAG = "WifiChangeReceiver";
    private static final long DEBOUNCE_SAME_NET_MS = 20_000L;

    private static volatile long sLastNetHandle = -1L;
    private static volatile long sLastCheckElapsedMs = 0L;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !WifiMonitor.ACTION_WIFI_CONNECTED.equals(intent.getAction())) {
            return;
        }
        final UserManager um = context.getSystemService(UserManager.class);
        if (um == null || !um.isSystemUser()) {
            return;
        }
        if (!Settings.getAutoCheckOnWifi(context)) {
            return;
        }
        final SharedPreferences prefs = Settings.getPreferences(context);
        if (prefs.getBoolean(Settings.KEY_WAITING_FOR_REBOOT, false)) {
            UpdateStatusProvider.publishWaitingForReboot(context);
            return;
        }
        if (UpdateStateBus.isActiveInstall()) {
            return;
        }

        final ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        Network net = intent.getParcelableExtra(ConnectivityManager.EXTRA_NETWORK, Network.class);
        if (net == null && cm != null) {
            net = cm.getActiveNetwork();
        }
        if (net == null) {
            return;
        }

        final long handle = net.getNetworkHandle();
        final long now = android.os.SystemClock.elapsedRealtime();
        if (handle == sLastNetHandle && (now - sLastCheckElapsedMs) < DEBOUNCE_SAME_NET_MS) {
            Log.d(TAG, "Skipping debounced Wi-Fi check for network " + handle);
            return;
        }
        sLastNetHandle = handle;
        sLastCheckElapsedMs = now;

        final Network targetNetwork = net;
        final Context appCtx = context.getApplicationContext();
        final PendingResult pendingResult = goAsync();

        new Thread(() -> {
            final PowerManager pm = appCtx.getSystemService(PowerManager.class);
            final PowerManager.WakeLock wl = pm != null
                    ? pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Updater:WifiCheck")
                    : null;
            if (wl != null) wl.acquire(15_000L);
            try {
                // Brief settle delay after Wi-Fi link comes up so DHCP/routing is ready
                Thread.sleep(1500L);
                Log.d(TAG, "Running automatic Wi-Fi update check on network " + handle);

                LanUpdate.Offer offer = LanUpdate.discoverOffer(appCtx, targetNetwork);
                String whatsNew = null;
                if (offer != null) {
                    whatsNew = LanUpdate.fetchWhatsNew(targetNetwork, offer);
                } else {
                    try {
                        offer = RemoteUpdate.checkOffer(appCtx, targetNetwork);
                    } catch (Exception e) {
                        Log.d(TAG, "Remote check unreachable on Wi-Fi: " + e.getMessage());
                    }
                }

                Settings.getPreferences(appCtx).edit()
                        .putLong(Settings.KEY_LAST_CHECK_TIME, System.currentTimeMillis())
                        .apply();

                if (offer != null) {
                    Log.i(TAG, "Auto Wi-Fi check found update: " + offer.build + " (" + offer.sourceLabel + ")");
                    UpdateStatusProvider.publishAvailable(appCtx, offer, whatsNew);

                    final String lastNotified = Settings.getPreferences(appCtx)
                            .getString(UpdateStatusProvider.KEY_LAST_NOTIFIED_BUILD, null);
                    if (!TextUtils.isEmpty(offer.build) && !offer.build.equals(lastNotified)) {
                        Settings.getPreferences(appCtx).edit()
                                .putString(UpdateStatusProvider.KEY_LAST_NOTIFIED_BUILD, offer.build)
                                .apply();
                        NotificationHandler.showUpdateAvailableNotification(appCtx, offer);
                    }
                } else {
                    UpdateStatusProvider.clearAvailable(appCtx);
                }
            } catch (Exception e) {
                Log.w(TAG, "Auto Wi-Fi check failed", e);
            } finally {
                if (wl != null && wl.isHeld()) wl.release();
                pendingResult.finish();
            }
        }, "wifi-auto-check").start();
    }
}
