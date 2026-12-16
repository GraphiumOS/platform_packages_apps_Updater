package app.seamlessupdate.client;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.annotation.Nullable;

/**
 * Keeps the process in the foreground while {@link UpdateCheckActivity} downloads an update, so
 * leaving the page doesn't freeze or kill the download.
 */
public class DownloadService extends android.app.Service {
    private static final String ACTION_CANCEL = "app.seamlessupdate.client.CANCEL_DOWNLOAD";
    private static final String CHANNEL_PROGRESS = "progress";
    private static final String CHANNEL_RESULT = "update_available";
    private static final int ID_PROGRESS = 6;
    private static final int ID_RESULT = 7;
    private static final long MAX_WAKE_MS = 6L * 60 * 60 * 1000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static DownloadService sInstance;

    private PowerManager.WakeLock mWakeLock;

    static void start(Context context) {
        context.getSystemService(NotificationManager.class).cancel(ID_RESULT);
        context.startForegroundService(new Intent(context, DownloadService.class));
    }

    static void update(int percent) {
        MAIN.post(() -> {
            if (sInstance != null && UpdateCheckActivity.isDownloading()) {
                sInstance.getSystemService(NotificationManager.class)
                        .notify(ID_PROGRESS, sInstance.buildProgress(percent));
            }
        });
    }

    /** The download ended. With [titleResId], says how, for someone who has left the page. */
    static void finished(Context context, int titleResId) {
        MAIN.post(() -> {
            if (sInstance != null) sInstance.stop();
            if (titleResId == 0) return;
            context.getSystemService(NotificationManager.class).notify(ID_RESULT,
                    new Notification.Builder(context, CHANNEL_RESULT)
                            .setContentIntent(openPage(context))
                            .setContentTitle(context.getString(titleResId))
                            .setAutoCancel(true)
                            .setSmallIcon(
                                    R.drawable.system_update_fill0_wght400_grad0_opsz48)
                            .build());
        });
    }

    private static PendingIntent openPage(Context context) {
        return PendingIntent.getActivity(context, 0,
                new Intent(context, UpdateCheckActivity.class), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildProgress(int percent) {
        final PendingIntent cancel = PendingIntent.getService(this, 0,
                new Intent(this, DownloadService.class).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_PROGRESS)
                .setContentIntent(openPage(this))
                .setContentTitle(getString(R.string.notification_download_title))
                .setProgress(100, percent, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .setSmallIcon(R.drawable.system_update_fill0_wght400_grad0_opsz48)
                .addAction(new Notification.Action.Builder(null,
                        getString(R.string.uc_cancel_download), cancel).build())
                .build();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        mWakeLock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Updater:DownloadService");
        mWakeLock.acquire(MAX_WAKE_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            UpdateCheckActivity.cancelDownload();
        } else {
            // Must happen even if the download has already ended.
            startForeground(ID_PROGRESS, buildProgress(0));
        }
        if (!UpdateCheckActivity.isDownloading()) stop();
        return START_NOT_STICKY;
    }

    private void stop() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (mWakeLock.isHeld()) mWakeLock.release();
        if (sInstance == this) sInstance = null;
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
