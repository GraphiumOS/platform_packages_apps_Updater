package app.seamlessupdate.client;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.SystemProperties;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Read-only provider exposing current GraphiumOS update availability to the Settings app
 * so the Settings homepage can show or hide its top "System update available" entry in real time.
 */
public class UpdateStatusProvider extends ContentProvider {

    public static final String AUTHORITY = "app.seamlessupdate.client.status";
    public static final Uri CONTENT_URI = Uri.parse("content://" + AUTHORITY + "/status");

    public static final int STATE_NONE = 0;
    public static final int STATE_AVAILABLE = 1;
    public static final int STATE_DOWNLOADED = 2;
    public static final int STATE_WAITING_FOR_REBOOT = 3;

    public static final String COL_STATE = "state";
    public static final String COL_BUILD = "build";
    public static final String COL_SIZE = "size";
    public static final String COL_TIMESTAMP = "timestamp";
    public static final String COL_INCREMENTAL = "incremental";
    public static final String COL_SOURCE = "source";
    public static final String COL_WHATS_NEW = "whats_new";

    private static final String[] COLUMNS = {
            COL_STATE,
            COL_BUILD,
            COL_SIZE,
            COL_TIMESTAMP,
            COL_INCREMENTAL,
            COL_SOURCE,
            COL_WHATS_NEW
    };

    static final String KEY_AVAILABLE_BUILD = "available_update_build";
    static final String KEY_AVAILABLE_SIZE = "available_update_size";
    static final String KEY_AVAILABLE_TIMESTAMP = "available_update_timestamp";
    static final String KEY_AVAILABLE_INCREMENTAL = "available_update_incremental";
    static final String KEY_AVAILABLE_SOURCE = "available_update_source";
    static final String KEY_AVAILABLE_WHATS_NEW = "available_update_whats_new";
    static final String KEY_LAST_NOTIFIED_BUILD = "last_notified_available_build";

    static void publishAvailable(Context context, LanUpdate.Offer offer, @Nullable String whatsNew) {
        Settings.getPreferences(context).edit()
                .putString(KEY_AVAILABLE_BUILD, offer.build != null ? offer.build : "")
                .putLong(KEY_AVAILABLE_SIZE, offer.sizeBytes)
                .putLong(KEY_AVAILABLE_TIMESTAMP, offer.timestamp)
                .putBoolean(KEY_AVAILABLE_INCREMENTAL, offer.incremental)
                .putString(KEY_AVAILABLE_SOURCE, offer.sourceLabel != null ? offer.sourceLabel : "")
                .putString(KEY_AVAILABLE_WHATS_NEW, whatsNew != null ? whatsNew : "")
                .apply();
        notifyChanged(context);
    }

    static void publishDownloaded(Context context, LanUpdate.Offer offer,
            @Nullable String whatsNew, long actualSize) {
        Settings.getPreferences(context).edit()
                .putString(Settings.KEY_PENDING_UPDATE_BUILD, offer.build != null ? offer.build : "")
                .putLong(Settings.KEY_PENDING_UPDATE_SIZE, actualSize)
                .putLong(Settings.KEY_PENDING_UPDATE_TIMESTAMP, offer.timestamp)
                .putBoolean(Settings.KEY_PENDING_UPDATE_INCREMENTAL, offer.incremental)
                .putString(Settings.KEY_PENDING_UPDATE_PATCH, offer.securityPatch != null ? offer.securityPatch : "")
                .putString(Settings.KEY_PENDING_UPDATE_SOURCE, offer.sourceLabel != null ? offer.sourceLabel : "")
                .putString(Settings.KEY_PENDING_UPDATE_WHATS_NEW, whatsNew != null ? whatsNew : "")
                .apply();
        notifyChanged(context);
    }

    static void publishWaitingForReboot(Context context) {
        clearAvailableKeys(Settings.getPreferences(context).edit()).apply();
        notifyChanged(context);
    }

    static void clearAvailable(Context context) {
        clearAvailableKeys(Settings.getPreferences(context).edit()).apply();
        notifyChanged(context);
    }

    static void notifyChanged(Context context) {
        try {
            context.getContentResolver().notifyChange(CONTENT_URI, null);
        } catch (Exception ignored) {}
    }

    private static SharedPreferences.Editor clearAvailableKeys(SharedPreferences.Editor ed) {
        return ed.remove(KEY_AVAILABLE_BUILD)
                .remove(KEY_AVAILABLE_SIZE)
                .remove(KEY_AVAILABLE_TIMESTAMP)
                .remove(KEY_AVAILABLE_INCREMENTAL)
                .remove(KEY_AVAILABLE_SOURCE)
                .remove(KEY_AVAILABLE_WHATS_NEW);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection,
            @Nullable String selection, @Nullable String[] selectionArgs,
            @Nullable String sortOrder) {
        final Context ctx = getContext();
        final MatrixCursor cursor = new MatrixCursor(COLUMNS, 1);
        if (ctx == null) {
            return cursor;
        }
        final SharedPreferences prefs = Settings.getPreferences(ctx);
        final long currentBuildTs = SystemProperties.getLong("ro.build.date.utc", 0L);

        int state = STATE_NONE;
        String build = "";
        long size = 0L;
        long timestamp = 0L;
        int incremental = 0;
        String source = "";
        String whatsNew = "";

        if (prefs.getBoolean(Settings.KEY_WAITING_FOR_REBOOT, false)) {
            state = STATE_WAITING_FOR_REBOOT;
            build = prefs.getString(Settings.KEY_PENDING_UPDATE_BUILD, "");
            size = prefs.getLong(Settings.KEY_PENDING_UPDATE_SIZE, 0L);
            timestamp = prefs.getLong(Settings.KEY_PENDING_UPDATE_TIMESTAMP, 0L);
            incremental = prefs.getBoolean(Settings.KEY_PENDING_UPDATE_INCREMENTAL, false) ? 1 : 0;
            source = prefs.getString(Settings.KEY_PENDING_UPDATE_SOURCE, "");
            whatsNew = prefs.getString(Settings.KEY_PENDING_UPDATE_WHATS_NEW, "");
        } else if (Service.UPDATE_PATH.isFile() && Service.UPDATE_PATH.length() > 1024) {
            final long pendingTs = prefs.getLong(Settings.KEY_PENDING_UPDATE_TIMESTAMP, 0L);
            if (pendingTs == 0L || pendingTs > currentBuildTs) {
                state = STATE_DOWNLOADED;
                build = prefs.getString(Settings.KEY_PENDING_UPDATE_BUILD, "");
                size = Service.UPDATE_PATH.length();
                timestamp = pendingTs;
                incremental = prefs.getBoolean(Settings.KEY_PENDING_UPDATE_INCREMENTAL, false) ? 1 : 0;
                source = prefs.getString(Settings.KEY_PENDING_UPDATE_SOURCE, "");
                whatsNew = prefs.getString(Settings.KEY_PENDING_UPDATE_WHATS_NEW, "");
            }
        } else {
            final long availTs = prefs.getLong(KEY_AVAILABLE_TIMESTAMP, 0L);
            if (availTs > currentBuildTs) {
                state = STATE_AVAILABLE;
                build = prefs.getString(KEY_AVAILABLE_BUILD, "");
                size = prefs.getLong(KEY_AVAILABLE_SIZE, -1L);
                timestamp = availTs;
                incremental = prefs.getBoolean(KEY_AVAILABLE_INCREMENTAL, false) ? 1 : 0;
                source = prefs.getString(KEY_AVAILABLE_SOURCE, "");
                whatsNew = prefs.getString(KEY_AVAILABLE_WHATS_NEW, "");
            }
        }

        cursor.addRow(new Object[]{state, build, size, timestamp, incremental, source, whatsNew});
        return cursor;
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return "vnd.android.cursor.item/vnd." + AUTHORITY + ".status";
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        return null;
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection,
            @Nullable String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values,
            @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }
}
