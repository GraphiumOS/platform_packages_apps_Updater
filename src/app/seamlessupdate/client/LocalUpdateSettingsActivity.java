package app.seamlessupdate.client;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserManager;
import android.text.InputType;
import android.text.format.Formatter;
import android.util.Log;
import android.view.MenuItem;
import android.widget.EditText;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.Preference;
import androidx.preference.TwoStatePreference;

import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity;
import com.android.settingslib.preference.PreferenceFragment;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Dedicated sub-settings page under System update for Local & LAN updates:
 * automatic Wi-Fi update checks, manual LAN scan, local ZIP installation, URL download,
 * and clearing cached local OTA packages.
 */
public class LocalUpdateSettingsActivity extends CollapsingToolbarBaseActivity {

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final UserManager userManager = getSystemService(UserManager.class);
        if (userManager == null || !userManager.isSystemUser()) {
            throw new SecurityException("system user only");
        }
        setTitle(R.string.local_updates_title);
        if (savedInstanceState == null) {
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(com.android.settingslib.collapsingtoolbar.R.id.content_frame,
                            new LocalUpdateFragment())
                    .commit();
        }
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public static class LocalUpdateFragment extends PreferenceFragment {
        private static final String TAG = "LocalUpdateFragment";
        private static final String KEY_SCAN_NOW = "scan_local_now";
        private static final String KEY_LOCAL_UPDATE = "install_local_update";
        private static final String KEY_URL_UPDATE = "install_update_from_url";
        private static final String KEY_CLEAR_SAVED = "clear_saved_update";

        private final ActivityResultLauncher<String> mLocalUpdatePicker =
                registerForActivityResult(
                        new ActivityResultContracts.GetContent(),
                        uri -> {
                            if (uri != null) {
                                installLocalUpdate(uri);
                            }
                        });

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            getPreferenceManager().setStorageDeviceProtected();
            setPreferencesFromResource(R.xml.local_update_settings, rootKey);

            final TwoStatePreference autoWifi = findPreference(Settings.KEY_AUTO_CHECK_WIFI);
            if (autoWifi != null) {
                autoWifi.setChecked(Settings.getAutoCheckOnWifi(requireContext()));
                autoWifi.setOnPreferenceChangeListener((pref, newValue) -> {
                    final boolean enabled = (Boolean) newValue;
                    final Context ctx = requireContext();
                    Settings.getPreferences(ctx).edit()
                            .putBoolean(Settings.KEY_AUTO_CHECK_WIFI, enabled)
                            .apply();
                    WifiMonitor.syncRegistration(ctx);
                    return true;
                });
            }

            final Preference scanNow = findPreference(KEY_SCAN_NOW);
            if (scanNow != null) {
                scanNow.setOnPreferenceClickListener(pref -> {
                    startActivity(new Intent(requireContext(), UpdateCheckActivity.class));
                    return true;
                });
            }

            final Preference localZip = findPreference(KEY_LOCAL_UPDATE);
            if (localZip != null) {
                localZip.setOnPreferenceClickListener(pref -> {
                    mLocalUpdatePicker.launch("application/zip");
                    return true;
                });
            }

            final Preference urlUpdate = findPreference(KEY_URL_UPDATE);
            if (urlUpdate != null) {
                urlUpdate.setOnPreferenceClickListener(pref -> {
                    promptForUpdateUrl();
                    return true;
                });
            }

            final Preference clearSaved = findPreference(KEY_CLEAR_SAVED);
            if (clearSaved != null) {
                clearSaved.setOnPreferenceClickListener(pref -> {
                    Service.UPDATE_PATH.delete();
                    Settings.clearPendingUpdateMetadata(requireContext());
                    UpdateStatusProvider.notifyChanged(requireContext());
                    updateClearSavedPref();
                    Toast.makeText(requireContext(), R.string.clear_saved_update_done,
                            Toast.LENGTH_SHORT).show();
                    return true;
                });
            }
        }

        @Override
        public void onResume() {
            super.onResume();
            updateClearSavedPref();
        }

        private void updateClearSavedPref() {
            final Preference clearSaved = findPreference(KEY_CLEAR_SAVED);
            if (clearSaved == null) return;
            final File f = Service.UPDATE_PATH;
            if (f.isFile() && f.length() > 0) {
                clearSaved.setVisible(true);
                clearSaved.setSummary(getString(R.string.clear_saved_update_summary,
                        Formatter.formatFileSize(requireContext(), f.length())));
            } else {
                clearSaved.setVisible(false);
            }
        }

        private void installLocalUpdate(Uri uri) {
            final Context ctx = requireContext().getApplicationContext();
            final Handler ui = new Handler(Looper.getMainLooper());
            ui.post(() -> Toast.makeText(ctx, R.string.local_copying_update, Toast.LENGTH_SHORT).show());
            new Thread(() -> {
                final File otaFile = Service.UPDATE_PATH;
                try (InputStream in = ctx.getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(otaFile)) {
                    if (in == null) throw new java.io.IOException("Cannot read selected file");
                    final byte[] buffer = new byte[65536];
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        out.write(buffer, 0, n);
                    }
                    UpdateStateBus.post(UpdateStateBus.Stage.VERIFYING, 0, null);
                    final Intent svc = new Intent(ctx, Service.class);
                    svc.putExtra(Service.EXTRA_LOCAL_UPDATE, true);
                    ctx.startForegroundService(svc);
                    ui.post(() -> {
                        if (isAdded()) {
                            startActivity(new Intent(requireContext(), UpdateCheckActivity.class));
                        }
                    });
                } catch (Exception e) {
                    Log.e(TAG, "Local update failed", e);
                    otaFile.delete();
                    ui.post(() -> Toast.makeText(ctx,
                            "Local update failed: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }, "local-zip-copy").start();
        }

        private void promptForUpdateUrl() {
            final Context context = requireContext();
            final EditText input = new EditText(context);
            input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
            input.setHint("http://192.168.1.10:8000/update.zip");
            input.setText(Settings.getPreferences(context)
                    .getString(Settings.KEY_LAST_UPDATE_URL, ""));
            new AlertDialog.Builder(context)
                    .setTitle(R.string.install_url_update_title)
                    .setView(input)
                    .setPositiveButton(R.string.uc_download_update, (d, w) -> {
                        final String url = input.getText().toString().trim();
                        if (url.isEmpty()) return;
                        Settings.getPreferences(context).edit()
                                .putString(Settings.KEY_LAST_UPDATE_URL, url)
                                .apply();
                        downloadAndInstall(url);
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        }

        private void downloadAndInstall(final String urlString) {
            final Context context = requireContext().getApplicationContext();
            final Handler ui = new Handler(Looper.getMainLooper());
            ui.post(() -> Toast.makeText(context, R.string.uc_downloading_title,
                    Toast.LENGTH_SHORT).show());
            new Thread(() -> {
                final File otaFile = Service.UPDATE_PATH;
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(urlString).openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                        throw new java.io.IOException("HTTP " + conn.getResponseCode());
                    }
                    try (InputStream in = conn.getInputStream();
                         OutputStream out = new FileOutputStream(otaFile)) {
                        final byte[] buffer = new byte[65536];
                        int n;
                        while ((n = in.read(buffer)) > 0) {
                            out.write(buffer, 0, n);
                        }
                    }
                    UpdateStateBus.post(UpdateStateBus.Stage.VERIFYING, 0, null);
                    final Intent intent = new Intent(context, Service.class);
                    intent.putExtra(Service.EXTRA_LOCAL_UPDATE, true);
                    context.startForegroundService(intent);
                    ui.post(() -> {
                        if (isAdded()) {
                            startActivity(new Intent(requireContext(), UpdateCheckActivity.class));
                        }
                    });
                } catch (Exception e) {
                    Log.e(TAG, "Download update failed", e);
                    otaFile.delete();
                    ui.post(() -> Toast.makeText(context,
                            "Download failed: " + e.getMessage(), Toast.LENGTH_LONG).show());
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }, "update-url-download").start();
        }
    }
}
