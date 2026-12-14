package app.seamlessupdate.client;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.UserManager;
import android.util.Log;

/**
 * Registers a persistent PendingIntent-backed Wi-Fi network callback with
 * {@link ConnectivityManager} so the Updater automatically checks for LAN and remote updates
 * whenever Wi-Fi connects or switches networks, even after process death or reboot.
 */
final class WifiMonitor {
    private static final String TAG = "WifiMonitor";
    static final String ACTION_WIFI_CONNECTED = "app.seamlessupdate.client.ACTION_WIFI_CONNECTED";
    private static final int REQUEST_CODE = 4301;

    private WifiMonitor() {}

    static void syncRegistration(Context context) {
        final UserManager um = context.getSystemService(UserManager.class);
        if (um == null || !um.isSystemUser()) {
            return;
        }
        if (Settings.getAutoCheckOnWifi(context)) {
            register(context);
        } else {
            unregister(context);
        }
    }

    static void register(Context context) {
        final ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm == null) return;
        try {
            final NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build();
            cm.registerNetworkCallback(req, buildPendingIntent(context));
            Log.d(TAG, "Registered Wi-Fi auto-check callback");
        } catch (Exception e) {
            Log.w(TAG, "Failed to register Wi-Fi callback", e);
        }
    }

    static void unregister(Context context) {
        final ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm == null) return;
        try {
            cm.unregisterNetworkCallback(buildPendingIntent(context));
            Log.d(TAG, "Unregistered Wi-Fi auto-check callback");
        } catch (Exception ignored) {}
    }

    private static PendingIntent buildPendingIntent(Context context) {
        final Intent intent = new Intent(context, WifiChangeReceiver.class);
        intent.setAction(ACTION_WIFI_CONNECTED);
        return PendingIntent.getBroadcast(
                context,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
    }
}
