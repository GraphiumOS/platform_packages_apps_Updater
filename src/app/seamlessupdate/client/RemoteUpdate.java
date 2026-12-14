package app.seamlessupdate.client;

import static android.os.Build.DEVICE;
import static android.os.Build.VERSION.INCREMENTAL;

import android.content.Context;
import android.net.Network;
import android.os.SystemProperties;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import org.grapheneos.tls.ModernTLSSocketFactory;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.HttpsURLConnection;

/**
 * Shared helper for checking and downloading OTA packages from the configured HTTPS release channel.
 */
final class RemoteUpdate {
    private static final String TAG = "RemoteUpdate";
    private static final ModernTLSSocketFactory TLS_FACTORY = new ModernTLSSocketFactory();

    private RemoteUpdate() {}

    @Nullable
    static LanUpdate.Offer checkOffer(Context context, Network network) throws Exception {
        if (network == null) return null;
        final String channel = SystemProperties.get("sys.update.channel", Settings.getChannel(context));
        final URL metaUrl = new URL(context.getString(R.string.url) + DEVICE + "-" + channel);
        final HttpsURLConnection conn = (HttpsURLConnection) network.openConnection(metaUrl);
        try {
            conn.setSSLSocketFactory(TLS_FACTORY);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }
            final String line;
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                line = r.readLine();
            }
            if (TextUtils.isEmpty(line)) return null;
            final String[] parts = line.trim().split(" ");
            if (parts.length < 4) return null;
            final String targetInc = parts[0];
            final long targetDate = Long.parseLong(parts[1]);
            final String targetDevice = parts[2];
            final String targetChannel = parts[3];
            final long currentDate = SystemProperties.getLong("ro.build.date.utc", 0L);
            if (targetDate <= currentDate || !DEVICE.equals(targetDevice) || !channel.equals(targetChannel)) {
                return null;
            }

            final String incFile = DEVICE + "-incremental-" + INCREMENTAL + "-" + targetInc + ".zip";
            final String fullFile = DEVICE + "-ota_update-" + targetInc + ".zip";
            long size = probeSize(context, network, incFile);
            final boolean isInc = size > 0;
            final String chosenFile = isInc ? incFile : fullFile;
            if (!isInc) {
                size = probeSize(context, network, fullFile);
            }
            return new LanUpdate.Offer(
                    false, "", 0, chosenFile, targetDate, targetInc, size,
                    isInc, "", "", null, "Channel · " + channel);
        } finally {
            conn.disconnect();
        }
    }

    private static long probeSize(Context context, Network network, String file) {
        HttpsURLConnection conn = null;
        try {
            final URL url = new URL(context.getString(R.string.url) + file);
            conn = (HttpsURLConnection) network.openConnection(url);
            conn.setSSLSocketFactory(TLS_FACTORY);
            conn.setRequestMethod("HEAD");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                return conn.getContentLengthLong();
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return -1L;
    }

    static boolean downloadOffer(Context context, Network network, LanUpdate.Offer offer,
            File dest, AtomicBoolean cancelled, LanUpdate.DownloadProgressListener listener) {
        HttpsURLConnection conn = null;
        try {
            final URL url = new URL(context.getString(R.string.url) + offer.file);
            conn = (HttpsURLConnection) network.openConnection(url);
            conn.setSSLSocketFactory(TLS_FACTORY);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return false;
            }
            long total = conn.getContentLengthLong();
            if (total <= 0) total = offer.sizeBytes;
            long downloaded = 0;
            long lastTime = System.nanoTime();
            long lastBytes = 0;
            long smoothedBps = 0;

            if (listener != null) {
                listener.onProgress(0, total, 0);
            }
            try (InputStream in = conn.getInputStream();
                 OutputStream out = new FileOutputStream(dest)) {
                final byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (cancelled != null && cancelled.get()) {
                        dest.delete();
                        return false;
                    }
                    out.write(buf, 0, n);
                    downloaded += n;
                    if (listener != null) {
                        final long now = System.nanoTime();
                        final long dt = now - lastTime;
                        if (dt >= 180_000_000L) {
                            final long inst = ((downloaded - lastBytes) * 1_000_000_000L) / Math.max(1L, dt);
                            smoothedBps = smoothedBps == 0 ? inst : (smoothedBps * 3 + inst) / 4;
                            listener.onProgress(downloaded, total, smoothedBps);
                            lastTime = now;
                            lastBytes = downloaded;
                        }
                    }
                }
            }
            if (cancelled != null && cancelled.get()) {
                dest.delete();
                return false;
            }
            if (listener != null) {
                listener.onProgress(downloaded, total > 0 ? total : downloaded, smoothedBps);
            }
            return true;
        } catch (Exception e) {
            Log.w(TAG, "Remote OTA download failed", e);
            dest.delete();
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
