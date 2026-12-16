package app.seamlessupdate.client;

import static android.os.Build.DEVICE;
import static android.os.Build.VERSION.INCREMENTAL;

import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.app.job.JobInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemProperties;
import android.os.UserManager;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Modern GraphiumOS System Update Center opened from Settings > System > System update >
 * Check for updates. Shows animated update checking, rich current/next build details,
 * What's New release notes, an animated fluid Wave progress view during download/install,
 * install now/later choices, and immediate or scheduled restart options.
 */
public class UpdateCheckActivity extends CollapsingToolbarBaseActivity
        implements UpdateStateBus.Listener {

    private static final String TAG = "UpdateCheckActivity";
    private static final File LOCAL_WHATS_NEW = new File("/system_ext/etc/graphium/whats_new.txt");
    private static final long MIN_CHECK_ANIM_MS = 1050L;

    private final Handler mUi = new Handler(Looper.getMainLooper());

    private UpdateWaveView mWaveView;
    private TextView mStatusTitle;
    private TextView mStatusSubtitle;

    private View mScheduledBanner;
    private TextView mScheduledText;
    private View mCancelScheduleBtn;

    private Button mPrimaryBtn;
    private View mSecondaryRow;
    private Button mSecondaryBtn;
    private View mSecondarySpacer;
    private Button mTertiaryBtn;

    private View mAvailableCard;
    private TextView mTypeBadge;
    private TextView mNextBuild;
    private TextView mNextSize;
    private View mRowNextDate;
    private TextView mNextDate;
    private View mRowNextPatch;
    private TextView mNextPatch;
    private View mRowNextSource;
    private TextView mNextSource;

    private View mWhatsNewCard;
    private TextView mWhatsNewHeading;
    private TextView mWhatsNewTag;
    private LinearLayout mWhatsNewContainer;

    private TextView mCurrentOs;
    private TextView mCurrentBuild;
    private TextView mCurrentPatch;
    private TextView mLastUpdateTime;
    private TextView mLastChecked;
    private TextView mDeviceChannel;

    private volatile boolean mChecking = false;
    // Download state is static so the download survives the activity being destroyed (back press)
    // and a new instance can re-attach to it.
    private static volatile boolean sDownloading = false;
    private static volatile AtomicBoolean sDownloadCancelled;
    private static volatile LanUpdate.Offer sDownloadOffer;
    private static volatile int sDownloadPct = 0;
    private static volatile String sDownloadSub;
    private static volatile UpdateCheckActivity sActive;
    @Nullable private LanUpdate.Offer mCurrentOffer;
    @Nullable private String mCurrentWhatsNew;

    static boolean isDownloading() {
        return sDownloading;
    }

    static void cancelDownload() {
        final AtomicBoolean cancelled = sDownloadCancelled;
        if (cancelled != null) cancelled.set(true);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final UserManager userManager = getSystemService(UserManager.class);
        if (userManager == null || !userManager.isSystemUser()) {
            throw new SecurityException("system user only");
        }

        setContentView(R.layout.activity_update_check);
        setTitle(R.string.uc_activity_title);

        bindViews();
        populateCurrentSystemInfo();

        mCancelScheduleBtn.setOnClickListener(v -> {
            RebootReceiver.cancelScheduledReboot(this);
            updateScheduledRebootBanner();
            Toast.makeText(this, R.string.uc_scheduled_restart_cancelled, Toast.LENGTH_SHORT).show();
        });

        NotificationHandler.cancelUpdateAvailableNotification(this);
        restoreOrStartCheck();
    }

    private void bindViews() {
        mWaveView = findViewById(R.id.update_wave_view);
        mStatusTitle = findViewById(R.id.update_status_title);
        mStatusSubtitle = findViewById(R.id.update_status_subtitle);

        mScheduledBanner = findViewById(R.id.scheduled_reboot_banner);
        mScheduledText = findViewById(R.id.scheduled_reboot_text);
        mCancelScheduleBtn = findViewById(R.id.btn_cancel_scheduled_reboot);

        mPrimaryBtn = findViewById(R.id.btn_primary_action);
        mSecondaryRow = findViewById(R.id.secondary_actions_row);
        mSecondaryBtn = findViewById(R.id.btn_secondary_action);
        mSecondarySpacer = findViewById(R.id.secondary_actions_spacer);
        mTertiaryBtn = findViewById(R.id.btn_tertiary_action);

        mAvailableCard = findViewById(R.id.card_available_update);
        mTypeBadge = findViewById(R.id.tv_update_type_badge);
        mNextBuild = findViewById(R.id.tv_next_build);
        mNextSize = findViewById(R.id.tv_next_size);
        mRowNextDate = findViewById(R.id.row_next_date);
        mNextDate = findViewById(R.id.tv_next_date);
        mRowNextPatch = findViewById(R.id.row_next_patch);
        mNextPatch = findViewById(R.id.tv_next_patch);
        mRowNextSource = findViewById(R.id.row_next_source);
        mNextSource = findViewById(R.id.tv_next_source);

        mWhatsNewCard = findViewById(R.id.card_whats_new);
        mWhatsNewHeading = findViewById(R.id.tv_whats_new_heading);
        mWhatsNewTag = findViewById(R.id.tv_whats_new_tag);
        mWhatsNewContainer = findViewById(R.id.whats_new_bullets_container);

        mCurrentOs = findViewById(R.id.tv_current_os);
        mCurrentBuild = findViewById(R.id.tv_current_build);
        mCurrentPatch = findViewById(R.id.tv_current_patch);
        mLastUpdateTime = findViewById(R.id.tv_last_update_time);
        mLastChecked = findViewById(R.id.tv_last_checked);
        mDeviceChannel = findViewById(R.id.tv_device_channel);
    }

    @Override
    protected void onStart() {
        super.onStart();
        sActive = this;
        UpdateStateBus.addListener(this);
    }

    @Override
    protected void onStop() {
        UpdateStateBus.removeListener(this);
        if (sActive == this) sActive = null;
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        // Do not cancel an in-flight download here: leaving the page must not stop it.
        if (sActive == this) sActive = null;
        super.onDestroy();
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void populateCurrentSystemInfo() {
        final SharedPreferences prefs = Settings.getPreferences(this);
        mCurrentOs.setText("GraphiumOS · Android " + Build.VERSION.RELEASE);

        final String buildDisplay = !TextUtils.isEmpty(Build.DISPLAY)
                ? Build.DISPLAY
                : Build.VERSION.INCREMENTAL;
        mCurrentBuild.setText(buildDisplay);
        mCurrentPatch.setText(!TextUtils.isEmpty(Build.VERSION.SECURITY_PATCH)
                ? Build.VERSION.SECURITY_PATCH
                : "—");

        long lastUpdateMs = prefs.getLong(Settings.KEY_LAST_UPDATE_TIME, 0L);
        if (lastUpdateMs <= 0L) {
            final long buildDateSec = SystemProperties.getLong("ro.build.date.utc", 0L);
            if (buildDateSec > 0L) {
                lastUpdateMs = buildDateSec * 1000L;
            }
        }
        mLastUpdateTime.setText(lastUpdateMs > 0L ? formatDateTime(lastUpdateMs) : "—");

        final long lastCheckedMs = prefs.getLong(Settings.KEY_LAST_CHECK_TIME, 0L);
        if (lastCheckedMs <= 0L) {
            mLastChecked.setText(R.string.uc_never);
        } else if (System.currentTimeMillis() - lastCheckedMs < DateUtils.MINUTE_IN_MILLIS) {
            mLastChecked.setText(R.string.uc_just_now);
        } else {
            mLastChecked.setText(formatDateTime(lastCheckedMs));
        }

        final String channel = SystemProperties.get("sys.update.channel", Settings.getChannel(this));
        mDeviceChannel.setText(DEVICE + " · " + channel);
    }

    private void restoreOrStartCheck() {
        final SharedPreferences prefs = Settings.getPreferences(this);
        if (prefs.getBoolean(Settings.KEY_WAITING_FOR_REBOOT, false)) {
            showReadyToReboot();
            return;
        }
        if (UpdateStateBus.isActiveInstall()) {
            renderServiceState(UpdateStateBus.getCurrent());
            return;
        }
        if (sDownloading && sDownloadOffer != null) {
            bindOfferCard(sDownloadOffer);
            showDownloadProgress(sDownloadOffer, sDownloadPct, sDownloadSub);
            return;
        }
        // Check if an already-downloaded OTA zip is waiting on disk ("Install later")
        final LanUpdate.Offer downloaded = inspectDownloadedPackage();
        if (downloaded != null) {
            mCurrentOffer = downloaded;
            mCurrentWhatsNew = prefs.getString(Settings.KEY_PENDING_UPDATE_WHATS_NEW, null);
            showDownloaded(downloaded, mCurrentWhatsNew);
            return;
        }
        startCheck();
    }

    @Nullable
    private LanUpdate.Offer inspectDownloadedPackage() {
        final File zip = Service.UPDATE_PATH;
        if (!zip.isFile() || zip.length() < 1024) {
            return null;
        }
        final SharedPreferences prefs = Settings.getPreferences(this);
        try (ZipFile zf = new ZipFile(zip)) {
            final ZipEntry meta = zf.getEntry("META-INF/com/android/metadata");
            if (meta == null) return null;
            long ts = 0;
            String build = null;
            String patch = "";
            String preBuild = null;
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(zf.getInputStream(meta), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    final int eq = line.indexOf('=');
                    if (eq <= 0) continue;
                    final String k = line.substring(0, eq);
                    final String v = line.substring(eq + 1).trim();
                    switch (k) {
                        case "post-timestamp":
                            ts = Long.parseLong(v);
                            break;
                        case "post-build-incremental":
                            build = v;
                            break;
                        case "post-security-patch-level":
                            patch = v;
                            break;
                        case "pre-build-incremental":
                            preBuild = v;
                            break;
                    }
                }
            }
            final long currentBuildTs = SystemProperties.getLong("ro.build.date.utc", 0L);
            if (ts <= currentBuildTs) {
                return null;
            }
            if (TextUtils.isEmpty(build)) {
                build = prefs.getString(Settings.KEY_PENDING_UPDATE_BUILD, "Pending OTA");
            }
            if (TextUtils.isEmpty(patch)) {
                patch = prefs.getString(Settings.KEY_PENDING_UPDATE_PATCH, "");
            }
            final String source = prefs.getString(Settings.KEY_PENDING_UPDATE_SOURCE, "Saved on device");
            return new LanUpdate.Offer(
                    true, "", 0, zip.getName(), ts, build, zip.length(),
                    preBuild != null, patch, "", null, source);
        } catch (Exception e) {
            Log.d(TAG, "Ignoring incomplete/invalid local zip: " + e.getMessage());
            return null;
        }
    }

    private void startCheck() {
        if (mChecking || sDownloading) return;
        mChecking = true;
        mCurrentOffer = null;
        mCurrentWhatsNew = null;

        mWaveView.setMode(UpdateWaveView.Mode.CHECKING);
        mStatusTitle.setText(R.string.uc_checking_title);
        mStatusSubtitle.setText(R.string.uc_checking_subtitle);
        mScheduledBanner.setVisibility(View.GONE);
        mAvailableCard.setVisibility(View.GONE);
        mWhatsNewCard.setVisibility(View.GONE);
        hideAllButtons();

        final Context appCtx = getApplicationContext();
        final long startMs = System.currentTimeMillis();

        new Thread(() -> {
            final ConnectivityManager cm = appCtx.getSystemService(ConnectivityManager.class);
            final Network network = cm != null ? cm.getActiveNetwork() : null;

            LanUpdate.Offer foundOffer = null;
            String fetchedWhatsNew = null;
            String errorMsg = null;

            if (network == null) {
                errorMsg = appCtx.getString(R.string.uc_no_network);
            } else {
                // 1) Try local network (serve-update.sh / ota-server.py) first
                foundOffer = LanUpdate.discoverOffer(appCtx, network);
                if (foundOffer != null) {
                    fetchedWhatsNew = LanUpdate.fetchWhatsNew(network, foundOffer);
                } else {
                    // 2) Fall back to configured HTTPS release channel
                    try {
                        foundOffer = RemoteUpdate.checkOffer(appCtx, network);
                    } catch (Exception e) {
                        Log.d(TAG, "Remote channel check skipped/unreachable: " + e.getMessage());
                        // Don't fail LAN-only devices when official remote server is unreachable
                    }
                }
            }

            if (foundOffer != null) {
                UpdateStatusProvider.publishAvailable(appCtx, foundOffer, fetchedWhatsNew);
            } else if (errorMsg == null) {
                UpdateStatusProvider.clearAvailable(appCtx);
            }

            final long elapsed = System.currentTimeMillis() - startMs;
            if (elapsed < MIN_CHECK_ANIM_MS) {
                try {
                    Thread.sleep(MIN_CHECK_ANIM_MS - elapsed);
                } catch (InterruptedException ignored) {}
            }

            final LanUpdate.Offer finalOffer = foundOffer;
            final String finalWhatsNew = fetchedWhatsNew;
            final String finalError = errorMsg;

            Settings.getPreferences(appCtx).edit()
                    .putLong(Settings.KEY_LAST_CHECK_TIME, System.currentTimeMillis())
                    .apply();

            mUi.post(() -> {
                mChecking = false;
                if (isFinishing() || isDestroyed()) return;
                populateCurrentSystemInfo();
                if (finalError != null) {
                    showError(finalError);
                } else if (finalOffer != null) {
                    mCurrentOffer = finalOffer;
                    mCurrentWhatsNew = finalWhatsNew;
                    showAvailable(finalOffer, finalWhatsNew);
                } else {
                    showUpToDate();
                }
            });
        }, "update-check").start();
    }

    private void showUpToDate() {
        mWaveView.setMode(UpdateWaveView.Mode.UP_TO_DATE);
        mStatusTitle.setText(R.string.uc_up_to_date_title);
        mStatusSubtitle.setText(R.string.uc_up_to_date_subtitle);
        mScheduledBanner.setVisibility(View.GONE);
        mAvailableCard.setVisibility(View.GONE);

        showPrimaryButton(getString(R.string.uc_check_again), v -> startCheck());
        hideSecondaryButtons();

        final String localNotes = readLocalWhatsNew();
        renderWhatsNew(localNotes, getString(R.string.uc_whats_new_current_heading));
    }

    private void showAvailable(LanUpdate.Offer offer, @Nullable String whatsNew) {
        mWaveView.setMode(UpdateWaveView.Mode.AVAILABLE);
        mStatusTitle.setText(R.string.uc_available_title);
        mStatusSubtitle.setText(R.string.uc_available_subtitle);
        mScheduledBanner.setVisibility(View.GONE);

        bindOfferCard(offer);
        renderWhatsNew(whatsNew, getString(R.string.uc_whats_new_heading));

        showPrimaryButton(getString(R.string.uc_download_update), v -> confirmAndStartDownload(offer));
        hideSecondaryButtons();
    }

    private void showDownloaded(LanUpdate.Offer offer, @Nullable String whatsNew) {
        mWaveView.setMode(UpdateWaveView.Mode.DOWNLOADED);
        mStatusTitle.setText(R.string.uc_downloaded_title);
        mStatusSubtitle.setText(R.string.uc_downloaded_subtitle);
        mScheduledBanner.setVisibility(View.GONE);

        bindOfferCard(offer);
        renderWhatsNew(whatsNew, getString(R.string.uc_whats_new_heading));

        showPrimaryButton(getString(R.string.uc_install_now), v -> startInstall());
        showSecondaryButtons(
                getString(R.string.uc_install_later),
                v -> {
                    Toast.makeText(this, R.string.uc_saved_for_later, Toast.LENGTH_LONG).show();
                    finish();
                },
                getString(R.string.uc_discard_update),
                v -> {
                    Service.UPDATE_PATH.delete();
                    clearPendingMetadata();
                    UpdateStatusProvider.clearAvailable(this);
                    startCheck();
                });
    }

    private void showReadyToReboot() {
        mWaveView.setMode(UpdateWaveView.Mode.READY_TO_REBOOT);
        mStatusTitle.setText(R.string.uc_ready_reboot_title);
        mStatusSubtitle.setText(R.string.uc_ready_reboot_subtitle);
        mAvailableCard.setVisibility(View.GONE);

        updateScheduledRebootBanner();

        final String installedNotes = Settings.getPreferences(this)
                .getString(Settings.KEY_PENDING_UPDATE_WHATS_NEW, null);
        renderWhatsNew(installedNotes, getString(R.string.uc_whats_new_heading));

        showPrimaryButton(getString(R.string.uc_restart_now), v -> confirmRestartNow());
        showSecondaryButtons(
                getString(R.string.uc_schedule_restart),
                v -> pickScheduledRestartTime(),
                getString(R.string.uc_later),
                v -> finish());
    }

    private void showError(String message) {
        mWaveView.setMode(UpdateWaveView.Mode.ERROR);
        mStatusTitle.setText(R.string.uc_error_title);
        mStatusSubtitle.setText(!TextUtils.isEmpty(message)
                ? message
                : getString(R.string.uc_download_failed));
        mScheduledBanner.setVisibility(View.GONE);

        showPrimaryButton(getString(R.string.uc_check_again), v -> {
            UpdateStateBus.reset();
            startCheck();
        });
        hideSecondaryButtons();
    }

    private void confirmAndStartDownload(LanUpdate.Offer offer) {
        if (!offer.isLan) {
            final ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            final Network net = cm != null ? cm.getActiveNetwork() : null;
            final NetworkCapabilities caps = (cm != null && net != null) ? cm.getNetworkCapabilities(net) : null;
            final int netType = Settings.getNetworkType(this);
            if (caps != null && netType == JobInfo.NETWORK_TYPE_UNMETERED
                    && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
                showNetworkWarning(R.string.alert_metered_network, () -> startDownload(offer));
                return;
            }
            if (caps != null && netType == JobInfo.NETWORK_TYPE_NOT_ROAMING
                    && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)) {
                showNetworkWarning(R.string.alert_roaming_network, () -> startDownload(offer));
                return;
            }
        }
        startDownload(offer);
    }

    private void showNetworkWarning(int messageResId, Runnable onConfirm) {
        new AlertDialog.Builder(this)
                .setTitle(android.R.string.dialog_alert_title)
                .setMessage(messageResId)
                .setPositiveButton(android.R.string.ok, (d, w) -> onConfirm.run())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showDownloadProgress(LanUpdate.Offer offer, int pct, @Nullable String sub) {
        mWaveView.setMode(UpdateWaveView.Mode.PROGRESS);
        mWaveView.setProgress(pct, getString(R.string.uc_stage_downloading));
        mStatusTitle.setText(R.string.uc_downloading_title);
        mStatusSubtitle.setText(sub != null ? sub : (offer.sizeBytes > 0
                ? "0 MB / " + Formatter.formatShortFileSize(this, offer.sizeBytes)
                : getString(R.string.uc_size_unknown)));
        mScheduledBanner.setVisibility(View.GONE);
        hidePrimaryButton();
        showSecondaryButtons(getString(R.string.uc_cancel_download), v -> cancelDownload(),
                null, null);
    }

    private void startDownload(LanUpdate.Offer offer) {
        if (sDownloading) return;
        sDownloading = true;
        sDownloadOffer = offer;
        sDownloadPct = 0;
        sDownloadSub = null;
        final AtomicBoolean cancelFlag = new AtomicBoolean(false);
        sDownloadCancelled = cancelFlag;

        showDownloadProgress(offer, 0, null);

        final Context appCtx = getApplicationContext();
        // Keeps the download running after this page is left.
        DownloadService.start(appCtx);

        new Thread(() -> {
            final ConnectivityManager cm = appCtx.getSystemService(ConnectivityManager.class);
            final Network network = cm != null ? cm.getActiveNetwork() : null;
            final File dest = Service.UPDATE_PATH;
            boolean ok = false;

            final LanUpdate.DownloadProgressListener listener = (downloaded, total, bps) -> {
                final int pct = total > 0
                        ? (int) Math.min(100L, (downloaded * 100L) / total)
                        : 0;
                final String downloadedStr = Formatter.formatShortFileSize(appCtx, downloaded);
                final String totalStr = total > 0
                        ? Formatter.formatShortFileSize(appCtx, total)
                        : "?";
                final String speedStr = bps > 0
                        ? "  •  " + Formatter.formatShortFileSize(appCtx, bps) + "/s"
                        : "";
                final String sub = downloadedStr + " / " + totalStr + speedStr;
                if (pct != sDownloadPct) DownloadService.update(pct);
                sDownloadPct = pct;
                sDownloadSub = sub;
                final UpdateCheckActivity a = sActive;
                if (a != null) {
                    a.mUi.post(() -> {
                        if (!sDownloading || a.isFinishing() || a.isDestroyed()) return;
                        a.mWaveView.setProgress(pct, a.getString(R.string.uc_stage_downloading));
                        a.mStatusSubtitle.setText(sub);
                    });
                }
            };

            if (network != null) {
                if (offer.isLan) {
                    ok = LanUpdate.downloadOffer(network, offer, dest, cancelFlag, listener);
                } else {
                    ok = RemoteUpdate.downloadOffer(appCtx, network, offer, dest, cancelFlag, listener);
                }
            }

            final boolean success = ok;
            final boolean wasCancelled = cancelFlag.get();

            if (success) {
                final UpdateCheckActivity a = sActive;
                final String whatsNew = a != null ? a.mCurrentWhatsNew
                        : Settings.getPreferences(appCtx)
                                .getString(Settings.KEY_PENDING_UPDATE_WHATS_NEW, null);
                UpdateStatusProvider.publishDownloaded(appCtx, offer, whatsNew, dest.length());
            }

            sDownloading = false;
            sDownloadOffer = null;
            sDownloadSub = null;

            final UpdateCheckActivity a = sActive;
            // Only tell someone who isn't looking at the page, and not after a cancel.
            DownloadService.finished(appCtx, a != null || wasCancelled ? 0
                    : success ? R.string.uc_downloaded_title : R.string.uc_download_failed);
            if (a == null) return; // File stays on disk; page shows "downloaded" when reopened.
            a.mUi.post(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (success) {
                    final LanUpdate.Offer readyOffer = new LanUpdate.Offer(
                            offer.isLan, offer.host, offer.port, offer.file, offer.timestamp,
                            offer.build, dest.length(), offer.incremental, offer.securityPatch,
                            offer.postBuild, offer.whatsNewFile, offer.sourceLabel);
                    a.mCurrentOffer = readyOffer;
                    a.showDownloaded(readyOffer, a.mCurrentWhatsNew);
                } else if (wasCancelled) {
                    Toast.makeText(a, R.string.uc_download_cancelled, Toast.LENGTH_SHORT).show();
                    a.showAvailable(offer, a.mCurrentWhatsNew);
                } else {
                    a.showError(a.getString(R.string.uc_download_failed));
                }
            });
        }, "update-wave-download").start();
    }

    private void startInstall() {
        if (!Service.UPDATE_PATH.isFile()) {
            showError(getString(R.string.uc_download_failed));
            return;
        }
        UpdateStateBus.post(UpdateStateBus.Stage.VERIFYING, 0, null);
        final Intent intent = new Intent(this, Service.class);
        intent.putExtra(Service.EXTRA_LOCAL_UPDATE, true);
        startForegroundService(intent);
    }

    @Override
    public void onStateChanged(UpdateStateBus.Snapshot snapshot) {
        if (isFinishing() || isDestroyed() || sDownloading || mChecking) {
            return;
        }
        if (snapshot.stage == UpdateStateBus.Stage.IDLE) {
            return;
        }
        renderServiceState(snapshot);
    }

    private void renderServiceState(UpdateStateBus.Snapshot snap) {
        switch (snap.stage) {
            case VERIFYING:
                mWaveView.setMode(UpdateWaveView.Mode.PROGRESS);
                mWaveView.setProgress(snap.percent, getString(R.string.uc_stage_verifying));
                mStatusTitle.setText(R.string.uc_verifying_title);
                mStatusSubtitle.setText(R.string.uc_verifying_subtitle);
                hideAllButtons();
                break;
            case INSTALLING:
                mWaveView.setMode(UpdateWaveView.Mode.PROGRESS);
                mWaveView.setProgress(snap.percent, getString(R.string.uc_stage_installing));
                mStatusTitle.setText(R.string.uc_installing_title);
                mStatusSubtitle.setText(R.string.uc_installing_subtitle);
                hideAllButtons();
                break;
            case VALIDATING:
                mWaveView.setMode(UpdateWaveView.Mode.PROGRESS);
                mWaveView.setProgress(snap.percent, getString(R.string.uc_stage_validating));
                mStatusTitle.setText(R.string.uc_validating_title);
                mStatusSubtitle.setText(R.string.uc_validating_subtitle);
                hideAllButtons();
                break;
            case FINALIZING:
                mWaveView.setMode(UpdateWaveView.Mode.PROGRESS);
                mWaveView.setProgress(snap.percent, getString(R.string.uc_stage_finalizing));
                mStatusTitle.setText(R.string.uc_finalizing_title);
                mStatusSubtitle.setText(R.string.uc_finalizing_subtitle);
                hideAllButtons();
                break;
            case READY_TO_REBOOT:
                showReadyToReboot();
                break;
            case ERROR:
                showError(snap.message);
                break;
            default:
                break;
        }
    }

    private void confirmRestartNow() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.uc_restart_confirm_title)
                .setMessage(R.string.uc_restart_confirm_message)
                .setPositiveButton(R.string.uc_restart_now, (d, w) -> RebootReceiver.reboot(this))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void pickScheduledRestartTime() {
        final Calendar cal = Calendar.getInstance();
        cal.add(Calendar.HOUR_OF_DAY, 1);
        final int defaultHour = cal.get(Calendar.HOUR_OF_DAY);
        final int defaultMinute = 0;

        new TimePickerDialog(this, (view, hourOfDay, minute) -> {
            final Calendar target = Calendar.getInstance();
            target.set(Calendar.HOUR_OF_DAY, hourOfDay);
            target.set(Calendar.MINUTE, minute);
            target.set(Calendar.SECOND, 0);
            target.set(Calendar.MILLISECOND, 0);
            if (target.getTimeInMillis() <= System.currentTimeMillis() + 30_000L) {
                target.add(Calendar.DAY_OF_YEAR, 1);
            }
            final long triggerMs = target.getTimeInMillis();
            RebootReceiver.scheduleRebootAt(this, triggerMs);
            updateScheduledRebootBanner();
            final String formattedTime = DateFormat.getTimeFormat(this).format(new Date(triggerMs));
            Toast.makeText(this,
                    getString(R.string.uc_scheduled_restart_toast, formattedTime),
                    Toast.LENGTH_LONG).show();
        }, defaultHour, defaultMinute, DateFormat.is24HourFormat(this)).show();
    }

    private void updateScheduledRebootBanner() {
        final long scheduledMs = Settings.getPreferences(this)
                .getLong(Settings.KEY_SCHEDULED_REBOOT_TIME, 0L);
        if (scheduledMs > System.currentTimeMillis()) {
            final Calendar now = Calendar.getInstance();
            final Calendar target = Calendar.getInstance();
            target.setTimeInMillis(scheduledMs);
            final boolean isToday = now.get(Calendar.YEAR) == target.get(Calendar.YEAR)
                    && now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR);
            final String timeStr = DateFormat.getTimeFormat(this).format(new Date(scheduledMs));
            mScheduledText.setText(getString(
                    isToday ? R.string.uc_scheduled_restart_today : R.string.uc_scheduled_restart_tomorrow,
                    timeStr));
            mScheduledBanner.setVisibility(View.VISIBLE);
        } else {
            mScheduledBanner.setVisibility(View.GONE);
        }
    }

    private void bindOfferCard(LanUpdate.Offer offer) {
        mAvailableCard.setVisibility(View.VISIBLE);
        mTypeBadge.setText(offer.incremental
                ? R.string.uc_badge_incremental
                : R.string.uc_badge_full);
        mNextBuild.setText(!TextUtils.isEmpty(offer.build) ? offer.build : offer.file);
        mNextSize.setText(offer.sizeBytes > 0
                ? Formatter.formatFileSize(this, offer.sizeBytes)
                : getString(R.string.uc_size_unknown));

        if (offer.timestamp > 0) {
            mRowNextDate.setVisibility(View.VISIBLE);
            mNextDate.setText(formatDateTime(offer.timestamp * 1000L));
        } else {
            mRowNextDate.setVisibility(View.GONE);
        }

        if (!TextUtils.isEmpty(offer.securityPatch)) {
            mRowNextPatch.setVisibility(View.VISIBLE);
            mNextPatch.setText(offer.securityPatch);
        } else {
            mRowNextPatch.setVisibility(View.GONE);
        }

        if (!TextUtils.isEmpty(offer.sourceLabel)) {
            mRowNextSource.setVisibility(View.VISIBLE);
            mNextSource.setText(offer.sourceLabel);
        } else {
            mRowNextSource.setVisibility(View.GONE);
        }
    }

    private void renderWhatsNew(@Nullable String rawText, String heading) {
        mWhatsNewContainer.removeAllViews();
        if (TextUtils.isEmpty(rawText)) {
            mWhatsNewCard.setVisibility(View.GONE);
            return;
        }
        String tag = "";
        int bulletCount = 0;
        final float density = getResources().getDisplayMetrics().density;
        final int accentColor = getColor(R.color.update_accent);

        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.textColorPrimary, tv, true);
        final int primaryColor = tv.resourceId != 0 ? getColor(tv.resourceId) : tv.data;

        for (String line : rawText.split("\n")) {
            final String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.startsWith("id:")) {
                tag = trimmed.substring(3).trim();
                continue;
            }
            final String itemText = trimmed.startsWith("- ")
                    ? trimmed.substring(2).trim()
                    : (trimmed.startsWith("• ") ? trimmed.substring(2).trim() : trimmed);
            if (itemText.isEmpty()) continue;

            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.TOP);
            row.setPadding(0, (int) (4 * density), 0, (int) (4 * density));

            final TextView dot = new TextView(this);
            dot.setText("•");
            dot.setTextColor(accentColor);
            dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            dot.setPadding(0, 0, (int) (10 * density), 0);
            row.addView(dot);

            final TextView body = new TextView(this);
            body.setText(itemText);
            body.setTextColor(primaryColor);
            body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            body.setLineSpacing(2 * density, 1f);
            row.addView(body, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            mWhatsNewContainer.addView(row);
            bulletCount++;
        }

        if (bulletCount == 0) {
            mWhatsNewCard.setVisibility(View.GONE);
            return;
        }
        mWhatsNewHeading.setText(heading);
        mWhatsNewTag.setText(tag);
        mWhatsNewTag.setVisibility(TextUtils.isEmpty(tag) ? View.GONE : View.VISIBLE);
        mWhatsNewCard.setVisibility(View.VISIBLE);
    }

    @Nullable
    private String readLocalWhatsNew() {
        if (!LOCAL_WHATS_NEW.isFile()) return null;
        try {
            return Files.readString(LOCAL_WHATS_NEW.toPath(), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return null;
        }
    }

    private void clearPendingMetadata() {
        Settings.clearPendingUpdateMetadata(this);
    }

    private void showPrimaryButton(String text, View.OnClickListener listener) {
        mPrimaryBtn.setText(text);
        mPrimaryBtn.setOnClickListener(listener);
        mPrimaryBtn.setVisibility(View.VISIBLE);
    }

    private void hidePrimaryButton() {
        mPrimaryBtn.setVisibility(View.GONE);
    }

    private void showSecondaryButtons(String firstText, View.OnClickListener firstClick,
            @Nullable String secondText, @Nullable View.OnClickListener secondClick) {
        mSecondaryRow.setVisibility(View.VISIBLE);
        mSecondaryBtn.setText(firstText);
        mSecondaryBtn.setOnClickListener(firstClick);
        mSecondaryBtn.setVisibility(View.VISIBLE);

        if (secondText != null && secondClick != null) {
            mSecondarySpacer.setVisibility(View.VISIBLE);
            mTertiaryBtn.setText(secondText);
            mTertiaryBtn.setOnClickListener(secondClick);
            mTertiaryBtn.setVisibility(View.VISIBLE);
        } else {
            mSecondarySpacer.setVisibility(View.GONE);
            mTertiaryBtn.setVisibility(View.GONE);
        }
    }

    private void hideSecondaryButtons() {
        mSecondaryRow.setVisibility(View.GONE);
    }

    private void hideAllButtons() {
        hidePrimaryButton();
        hideSecondaryButtons();
    }

    private String formatDateTime(long millis) {
        final SimpleDateFormat fmt = new SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault());
        return fmt.format(new Date(millis));
    }
}
