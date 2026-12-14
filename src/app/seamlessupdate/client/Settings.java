package app.seamlessupdate.client;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.UserManager;
import android.view.MenuItem;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceManager;
import androidx.preference.TwoStatePreference;

import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity;
import com.android.settingslib.preference.PreferenceFragment;

import static java.util.Objects.requireNonNull;

public class Settings extends CollapsingToolbarBaseActivity {
    private static final String KEY_CHANNEL = "channel";
    static final String KEY_USE_SECURITY_PREVIEW_CHANNEL = "use_security_preview_channel";
    private static final String KEY_NETWORK_TYPE = "network_type";
    private static final String KEY_BATTERY_NOT_LOW = "battery_not_low";
    private static final String KEY_REQUIRES_CHARGING = "requires_charging";
    private static final String KEY_IDLE_REBOOT = "idle_reboot";
    private static final String KEY_CHECK_FOR_UPDATES = "check_for_updates";
    private static final String KEY_LOCAL_UPDATE_SETTINGS = "local_update_settings";
    static final String KEY_WAITING_FOR_REBOOT = "waiting_for_reboot";
    static final String KEY_LAST_UPDATE_URL = "last_update_url";
    static final String KEY_AUTO_CHECK_WIFI = "auto_check_on_wifi";
    static final String KEY_LAST_CHECK_TIME = "last_check_time";
    static final String KEY_LAST_UPDATE_TIME = "last_update_time";
    static final String KEY_LAST_SEEN_BUILD = "last_seen_build";
    static final String KEY_SCHEDULED_REBOOT_TIME = "scheduled_reboot_time";
    static final String KEY_PENDING_UPDATE_BUILD = "pending_update_build";
    static final String KEY_PENDING_UPDATE_SIZE = "pending_update_size";
    static final String KEY_PENDING_UPDATE_TIMESTAMP = "pending_update_timestamp";
    static final String KEY_PENDING_UPDATE_WHATS_NEW = "pending_update_whats_new";
    static final String KEY_PENDING_UPDATE_INCREMENTAL = "pending_update_incremental";
    static final String KEY_PENDING_UPDATE_PATCH = "pending_update_patch";
    static final String KEY_PENDING_UPDATE_SOURCE = "pending_update_source";

    static SharedPreferences getPreferences(final Context context) {
        final Context deviceContext = context.createDeviceProtectedStorageContext();
        return PreferenceManager.getDefaultSharedPreferences(deviceContext);
    }

    static String getChannel(final Context context) {
        String base = getPreferences(context).getString(KEY_CHANNEL,
                context.getString(R.string.channel_default));
        if (shouldUseSecurityPreviewChannel(context)) {
            return base + "-security-preview";
        } else {
            return base;
        }
    }

    static boolean shouldUseSecurityPreviewChannel(final Context context) {
        int val = getPreferences(context).getInt(KEY_USE_SECURITY_PREVIEW_CHANNEL, -1);
        switch (val) {
            case 0:
                return false;
            case 1:
                return true;
            default:
                return false;
        }
    }

    static int getNetworkType(final Context context) {
        return getPreferences(context).getInt(KEY_NETWORK_TYPE,
                Integer.parseInt(context.getString(R.string.network_type_default)));
    }

    static boolean getBatteryNotLow(final Context context) {
        return getPreferences(context).getBoolean(KEY_BATTERY_NOT_LOW,
                Boolean.parseBoolean(context.getString(R.string.battery_not_low_default)));
    }

    static boolean getRequiresCharging(final Context context) {
        return getPreferences(context).getBoolean(KEY_REQUIRES_CHARGING,
                Boolean.parseBoolean(context.getString(R.string.requires_charging_default)));
    }

    static boolean getIdleReboot(final Context context) {
        return getPreferences(context).getBoolean(KEY_IDLE_REBOOT,
                Boolean.parseBoolean(context.getString(R.string.idle_reboot_default)));
    }

    static boolean getAutoCheckOnWifi(final Context context) {
        return getPreferences(context).getBoolean(KEY_AUTO_CHECK_WIFI, true);
    }

    static void clearPendingUpdateMetadata(final Context context) {
        getPreferences(context).edit()
                .remove(KEY_PENDING_UPDATE_BUILD)
                .remove(KEY_PENDING_UPDATE_SIZE)
                .remove(KEY_PENDING_UPDATE_TIMESTAMP)
                .remove(KEY_PENDING_UPDATE_INCREMENTAL)
                .remove(KEY_PENDING_UPDATE_PATCH)
                .remove(KEY_PENDING_UPDATE_SOURCE)
                .remove(KEY_PENDING_UPDATE_WHATS_NEW)
                .apply();
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UserManager userManager = (UserManager) getSystemService(USER_SERVICE);
        if (!userManager.isSystemUser()) {
            throw new SecurityException("system user only");
        }

        setContentView(R.layout.settings_activity);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public static class SettingsFragment extends PreferenceFragment
            implements SharedPreferences.OnSharedPreferenceChangeListener {

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            getPreferenceManager().setStorageDeviceProtected();
            setPreferencesFromResource(R.xml.settings, rootKey);

            requirePreference(KEY_CHECK_FOR_UPDATES).setOnPreferenceClickListener(pref -> {
                startActivity(new Intent(requireContext(), UpdateCheckActivity.class));
                return true;
            });

            requirePreference(KEY_LOCAL_UPDATE_SETTINGS).setOnPreferenceClickListener(pref -> {
                startActivity(new Intent(requireContext(), LocalUpdateSettingsActivity.class));
                return true;
            });

            requirePreference(KEY_NETWORK_TYPE).setOnPreferenceChangeListener((pref, newValue) -> {
                final int value = Integer.parseInt((String) newValue);
                getPreferences(requireContext()).edit().putInt(KEY_NETWORK_TYPE, value).apply();
                if (!getPreferences(requireContext()).getBoolean(KEY_WAITING_FOR_REBOOT, false)) {
                    PeriodicJob.schedule(requireContext());
                }
                return true;
            });

            updateAndReturnSecurityPreviewPreference().setOnPreferenceChangeListener((pref, newValue) -> {
                Context context = requireContext();
                SharedPreferences prefs = getPreferences(context);
                boolean res = prefs.edit()
                        .putInt(KEY_USE_SECURITY_PREVIEW_CHANNEL, ((boolean) newValue) ? 1 : 0)
                        .commit();
                if (res) {
                    if (!prefs.getBoolean(KEY_WAITING_FOR_REBOOT, false)) {
                        PeriodicJob.schedule(requireContext());
                    }
                    NotificationHandler.cancelSetSecurityPreviewNotification(requireContext());
                }
                return res;
            });
        }

        private TwoStatePreference updateAndReturnSecurityPreviewPreference() {
            final TwoStatePreference useSecurityPreviewChannel =
                    requirePreference(KEY_USE_SECURITY_PREVIEW_CHANNEL);
            final boolean newChecked = shouldUseSecurityPreviewChannel(requireContext());
            useSecurityPreviewChannel.setChecked(newChecked);
            return useSecurityPreviewChannel;
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
            switch (key) {
                case KEY_CHANNEL:
                case KEY_BATTERY_NOT_LOW:
                case KEY_REQUIRES_CHARGING:
                    if (!getPreferences(requireContext()).getBoolean(KEY_WAITING_FOR_REBOOT, false)) {
                        PeriodicJob.schedule(requireContext());
                    }
                    break;
                case KEY_IDLE_REBOOT:
                    if (!getIdleReboot(requireContext())) {
                        IdleReboot.cancel(requireContext());
                    }
                    break;
            }
        }

        @Override
        public void onResume() {
            super.onResume();
            getPreferenceManager().getSharedPreferences().registerOnSharedPreferenceChangeListener(this);
            final ListPreference networkType = (ListPreference) findPreference(KEY_NETWORK_TYPE);
            networkType.setValue(Integer.toString(getNetworkType(requireContext())));
            updateAndReturnSecurityPreviewPreference();
            updateCheckPreferenceSummary();
        }

        private void updateCheckPreferenceSummary() {
            final Preference pref = findPreference(KEY_CHECK_FOR_UPDATES);
            if (pref == null) return;
            final Context ctx = requireContext();
            final SharedPreferences prefs = getPreferences(ctx);
            if (prefs.getBoolean(KEY_WAITING_FOR_REBOOT, false)) {
                pref.setSummary(R.string.uc_ready_reboot_title);
            } else if (Service.UPDATE_PATH.isFile() && Service.UPDATE_PATH.length() > 1024) {
                pref.setSummary(R.string.uc_downloaded_title);
            } else {
                pref.setSummary(R.string.check_for_updates_summary);
            }
        }

        @Override
        public void onPause() {
            super.onPause();
            getPreferenceManager().getSharedPreferences().unregisterOnSharedPreferenceChangeListener(this);
        }

        private <T extends Preference> T requirePreference(String key) {
            return requireNonNull(findPreference(key));
        }
    }
}
