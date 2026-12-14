package app.seamlessupdate.client;

import static android.os.Build.DEVICE;
import static android.os.Build.VERSION.INCREMENTAL;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemProperties;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Zero-configuration update from a PC on the same Wi-Fi/LAN network. Broadcasts a UDP discovery
 * request; ota-server.py on the PC replies with the best matching OTA zip (incremental if it
 * matches the running build, otherwise full), its size/build metadata, and optional whats_new.txt.
 * The zip is downloaded to /data/ota_package and then goes through the normal local-update path,
 * where update_engine verifies the cryptographic signature.
 */
final class LanUpdate {
    private static final String TAG = "LanUpdate";
    static final int DISCOVERY_PORT = 48500;
    private static final int DISCOVERY_TIMEOUT_MS = 2800;
    private static final int MAX_WHATS_NEW_BYTES = 65536;

    interface DownloadProgressListener {
        void onProgress(long downloadedBytes, long totalBytes, long bytesPerSec);
    }

    static final class Offer {
        final boolean isLan;
        final String host;
        final int port;
        final String file;
        final long timestamp;
        final String build;
        final long sizeBytes;
        final boolean incremental;
        final String securityPatch;
        final String postBuild;
        final String whatsNewFile;
        final String sourceLabel;

        Offer(boolean isLan, String host, int port, String file, long timestamp,
                String build, long sizeBytes, boolean incremental, String securityPatch,
                String postBuild, String whatsNewFile, String sourceLabel) {
            this.isLan = isLan;
            this.host = host;
            this.port = port;
            this.file = file;
            this.timestamp = timestamp;
            this.build = build;
            this.sizeBytes = sizeBytes;
            this.incremental = incremental;
            this.securityPatch = securityPatch;
            this.postBuild = postBuild;
            this.whatsNewFile = whatsNewFile;
            this.sourceLabel = sourceLabel;
        }
    }

    private LanUpdate() {}

    /** Discovers a newer OTA offer on the local Wi-Fi/LAN network, or returns {@code null}. */
    static Offer discoverOffer(final Context context, final Network network) {
        if (network == null) {
            return null;
        }
        try {
            final ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
            final NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            if (caps == null || (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
                return null;
            }
            final Map<String, String> m = discover(cm.getLinkProperties(network), network);
            if (m == null) {
                return null;
            }
            final long ts = Long.parseLong(m.get("timestamp"));
            final long current = SystemProperties.getLong("ro.build.date.utc", 0);
            if (ts <= current) {
                Log.d(TAG, "LAN offer " + ts + " not newer than " + current);
                return null;
            }
            final String file = m.get("file");
            if (file == null || file.contains("/") || file.contains("..")) {
                return null;
            }
            final String host = m.get("host");
            final int port = Integer.parseInt(m.get("port"));
            long size = -1L;
            if (m.containsKey("size")) {
                try {
                    size = Long.parseLong(m.get("size"));
                } catch (NumberFormatException ignored) {}
            }
            final boolean incremental = "1".equals(m.get("incremental"))
                    || file.contains("-incremental-");
            String build = m.get("build");
            if (build == null || build.isEmpty()) {
                build = inferBuildFromFilename(file);
            }
            final String securityPatch = m.getOrDefault("security_patch", "");
            final String postBuild = m.getOrDefault("post_build", "");
            String whatsNewFile = m.get("whats_new");
            if (whatsNewFile != null && (whatsNewFile.contains("/") || whatsNewFile.contains(".."))) {
                whatsNewFile = null;
            }
            return new Offer(
                    true,
                    host,
                    port,
                    file,
                    ts,
                    build,
                    size,
                    incremental,
                    securityPatch,
                    postBuild,
                    whatsNewFile,
                    "Local network (" + host + ")");
        } catch (Exception e) {
            Log.w(TAG, "LAN discovery failed", e);
            return null;
        }
    }

    /** Fetches whats_new.txt from the LAN server if advertised, or returns {@code null}. */
    static String fetchWhatsNew(final Network network, final Offer offer) {
        if (network == null || offer == null || !offer.isLan) {
            return null;
        }
        final String file = (offer.whatsNewFile != null && !offer.whatsNewFile.isEmpty())
                ? offer.whatsNewFile
                : "whats_new.txt";
        if (file.contains("/") || file.contains("..")) {
            return null;
        }
        HttpURLConnection conn = null;
        try {
            final URL url = new URL("http://" + offer.host + ":" + offer.port + "/" + file);
            conn = (HttpURLConnection) network.openConnection(url);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(8000);
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                final byte[] buf = new byte[4096];
                int n;
                int total = 0;
                while ((n = in.read(buf)) != -1 && total < MAX_WHATS_NEW_BYTES) {
                    out.write(buf, 0, n);
                    total += n;
                }
                return out.toString(StandardCharsets.UTF_8.name()).trim();
            }
        } catch (Exception e) {
            Log.d(TAG, "whats_new.txt not fetched: " + e.getMessage());
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Downloads a discovered LAN {@link Offer} to {@code dest} with live progress & cancel support.
     */
    static boolean downloadOffer(final Network network, final Offer offer, final File dest,
            final AtomicBoolean cancelled, final DownloadProgressListener listener) {
        if (network == null || offer == null || !offer.isLan) {
            return false;
        }
        HttpURLConnection conn = null;
        try {
            final URL url = new URL("http://" + offer.host + ":" + offer.port + "/" + offer.file);
            Log.d(TAG, "downloading " + url);
            conn = (HttpURLConnection) network.openConnection(url);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(30000);
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return false;
            }
            long total = conn.getContentLengthLong();
            if (total <= 0) {
                total = offer.sizeBytes;
            }
            long downloaded = 0;
            long lastReportTime = System.nanoTime();
            long lastReportBytes = 0;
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
                        final long dtNs = now - lastReportTime;
                        if (dtNs >= 180_000_000L) {
                            final long deltaBytes = downloaded - lastReportBytes;
                            final long instBps = (deltaBytes * 1_000_000_000L) / Math.max(1L, dtNs);
                            smoothedBps = smoothedBps == 0
                                    ? instBps
                                    : (smoothedBps * 3 + instBps) / 4;
                            listener.onProgress(downloaded, total, smoothedBps);
                            lastReportTime = now;
                            lastReportBytes = downloaded;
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
            Log.w(TAG, "LAN download failed", e);
            dest.delete();
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Returns true if a newer package was downloaded to {@code dest}. */
    static boolean tryDownload(final Context context, final Network network, final File dest) {
        final Offer offer = discoverOffer(context, network);
        if (offer == null) {
            return false;
        }
        return downloadOffer(network, offer, dest, null, null);
    }

    private static String inferBuildFromFilename(final String file) {
        String name = file;
        if (name.endsWith(".zip")) {
            name = name.substring(0, name.length() - 4);
        }
        final int dash = name.lastIndexOf('-');
        return (dash >= 0 && dash + 1 < name.length()) ? name.substring(dash + 1) : name;
    }

    private static Map<String, String> discover(final LinkProperties lp, final Network network)
            throws Exception {
        final List<InetAddress> targets = new ArrayList<>();
        targets.add(InetAddress.getByName("255.255.255.255"));
        if (lp != null) {
            for (final LinkAddress la : lp.getLinkAddresses()) {
                if (la.getAddress() instanceof Inet4Address) {
                    final byte[] a = la.getAddress().getAddress();
                    final int prefix = la.getPrefixLength();
                    for (int i = 0; i < 4; i++) {
                        final int bits = Math.max(0, Math.min(8, prefix - i * 8));
                        a[i] |= (byte) (0xFF >> bits);
                    }
                    targets.add(InetAddress.getByAddress(a));
                }
            }
        }
        final byte[] req = ("GOS_OTA_DISCOVER\n" + DEVICE + "\n" + INCREMENTAL + "\n")
                .getBytes(StandardCharsets.UTF_8);
        try (DatagramSocket socket = new DatagramSocket()) {
            network.bindSocket(socket);
            socket.setBroadcast(true);
            socket.setSoTimeout(DISCOVERY_TIMEOUT_MS);
            for (final InetAddress t : targets) {
                socket.send(new DatagramPacket(req, req.length, t, DISCOVERY_PORT));
            }
            final byte[] buf = new byte[4096];
            final DatagramPacket reply = new DatagramPacket(buf, buf.length);
            try {
                socket.receive(reply);
            } catch (SocketTimeoutException e) {
                return null;
            }
            final Map<String, String> m = new HashMap<>();
            for (final String line : new String(buf, 0, reply.getLength(), StandardCharsets.UTF_8).split("\n")) {
                final int i = line.indexOf('=');
                if (i > 0) m.put(line.substring(0, i), line.substring(i + 1).trim());
            }
            if (!m.containsKey("file") || !m.containsKey("port") || !m.containsKey("timestamp")) {
                return null;
            }
            m.put("host", reply.getAddress().getHostAddress());
            return m;
        }
    }
}
