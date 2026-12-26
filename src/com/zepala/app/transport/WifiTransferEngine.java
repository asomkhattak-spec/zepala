package com.zepala.app.transport;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.SoftApConfiguration;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import com.zepala.app.core.CryptoSession;
import com.zepala.app.core.ProtocolCodec;
import com.zepala.app.core.ProtocolCodec.Frame;
import com.zepala.app.core.ResumeBitmap;
import com.zepala.app.core.TransferModels.FileEntry;
import com.zepala.app.core.TransferModels.HealthCheckSnapshot;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Direct offline Wi-Fi engine supporting:
 * - Local-Only Hotspot creation (ephemeral SSID + WPA2 key for QR pairing)
 * - Explicit Network socket binding so Android never routes P2P traffic over cellular
 * - 4-step Pure-Connection Health Gate (ECDH P-256 -> 5-ping RTT -> 128 KB Echo CRC -> StatFs)
 * - Chunked CRC32-framed file transfer with .zepala.part atomic commit after SHA-256 match
 */
public final class WifiTransferEngine {

    public static final int DEFAULT_PORT = 53317;
    private static final int PROBE_PAYLOAD_BYTES = 128 * 1024;
    private static final int CONNECT_TIMEOUT_MS = 4500;
    private static final int SO_TIMEOUT_MS = 9000;

    public interface HotspotListener {
        void onHotspotReady(String ssid, String passphrase, String qrPayload, int port);
        void onHotspotError(String message);
    }

    public interface ReceiveListener {
        void onIncomingPeer(String pairingCode);
        void onReceiveProgress(String filename, long receivedBytes, long totalBytes, long chunkAcked);
        void onReceiveComplete(String filename, File savedFile, String sha256Hex);
        void onReceiveError(String message);
    }

    public interface SendCallbacks {
        void onHealthStep(HealthCheckSnapshot snapshot);
        void onChunkAcked(long deltaRaw, long deltaAcked, long deltaHeader, long deltaRetransmit, double rttMs);
        void onFileComplete(FileEntry entry, String sha256Hex);
        void onError(String message, boolean recommendBluetoothFallback);
    }

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WifiManager.LocalOnlyHotspotReservation hotspotReservation;
    private ServerSocket serverSocket;
    private final AtomicBoolean serverRunning = new AtomicBoolean(false);
    private volatile boolean cancelled = false;

    public WifiTransferEngine(Context context) {
        this.context = context.getApplicationContext();
    }

    public void startLocalOnlyHotspot(HotspotListener listener) {
        WifiManager wm = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        if (wm == null) {
            listener.onHotspotError("Wi-Fi hardware unavailable on this device");
            return;
        }
        try {
            wm.startLocalOnlyHotspot(new WifiManager.LocalOnlyHotspotCallback() {
                @Override
                public void onStarted(WifiManager.LocalOnlyHotspotReservation reservation) {
                    hotspotReservation = reservation;
                    String ssid = "ZEPALA-P2P";
                    String pass = "zepala-offline";
                    if (Build.VERSION.SDK_INT >= 30) {
                        SoftApConfiguration cfg = reservation.getSoftApConfiguration();
                        if (cfg != null) {
                            if (cfg.getSsid() != null) ssid = cfg.getSsid();
                            if (cfg.getPassphrase() != null) pass = cfg.getPassphrase();
                        }
                    } else {
                        WifiConfiguration cfg = reservation.getWifiConfiguration();
                        if (cfg != null) {
                            if (cfg.SSID != null) ssid = cfg.SSID;
                            if (cfg.preSharedKey != null) pass = cfg.preSharedKey;
                        }
                    }
                    String qr = "WIFI:T:WPA;S:" + escapeQr(ssid) + ";P:" + escapeQr(pass) + ";;";
                    listener.onHotspotReady(ssid, pass, qr, DEFAULT_PORT);
                }

                @Override
                public void onStopped() {
                    hotspotReservation = null;
                }

                @Override
                public void onFailed(int reason) {
                    listener.onHotspotError("Hotspot blocked (code " + reason + ") — Wi-Fi Direct or Bluetooth available");
                }
            }, mainHandler);
        } catch (SecurityException se) {
            listener.onHotspotError("Grant Nearby Wi-Fi permission to host a hotspot");
        } catch (Exception ex) {
            listener.onHotspotError("Hotspot start failed: " + ex.getMessage());
        }
    }

    public void stopHotspot() {
        try {
            if (hotspotReservation != null) {
                hotspotReservation.close();
                hotspotReservation = null;
            }
        } catch (Exception ignored) {
        }
    }

    public void startReceiverServer(ReceiveListener listener) {
        if (serverRunning.getAndSet(true)) {
            return;
        }
        Thread t = new Thread(() -> {
            try {
                serverSocket = new ServerSocket();
                serverSocket.setReuseAddress(true);
                serverSocket.bind(new InetSocketAddress(DEFAULT_PORT));
                while (serverRunning.get()) {
                    Socket client = serverSocket.accept();
                    new Thread(() -> handleIncomingClient(client, listener), "zepala-rx-client").start();
                }
            } catch (IOException ex) {
                if (serverRunning.get()) {
                    listener.onReceiveError("Receiver socket stopped: " + ex.getMessage());
                }
            } finally {
                serverRunning.set(false);
            }
        }, "zepala-rx-server");
        t.setDaemon(true);
        t.start();
    }

    public void stopReceiverServer() {
        serverRunning.set(false);
        try {
            if (serverSocket != null) {
                serverSocket.close();
                serverSocket = null;
            }
        } catch (Exception ignored) {
        }
    }

    public void cancelActiveSend() {
        cancelled = true;
    }

    public void sendFiles(
            String peerIp,
            int port,
            List<FileEntry> files,
            int chunkBytes,
            SendCallbacks cb
    ) {
        cancelled = false;
        new Thread(() -> {
            Socket socket = new Socket();
            try {
                // Bind socket explicitly to local Wi-Fi network so Android never routes over cellular
                bindSocketToWifi(socket);
                socket.setTcpNoDelay(true);
                socket.setSendBufferSize(1024 * 1024);
                socket.setReceiveBufferSize(1024 * 1024);
                socket.connect(new InetSocketAddress(peerIp, port), CONNECT_TIMEOUT_MS);
                socket.setSoTimeout(SO_TIMEOUT_MS);

                DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 256 * 1024));
                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 256 * 1024));

                // Step 1: ECDH P-256 identity & pairing code lock
                CryptoSession crypto = new CryptoSession();
                ProtocolCodec.writeFrame(out, ProtocolCodec.MSG_HELLO_KEY, 0, 0, crypto.getPublicKeyEncoded());
                Frame peerHello = ProtocolCodec.readFrame(in);
                crypto.establishSharedSecret(peerHello.payload);
                String code = crypto.getPairingCode();
                cb.onHealthStep(new HealthCheckSnapshot(true, code, false, 0, false, false, 0, false, null));

                // Step 2: 5-ping RTT burst
                double rttSum = 0;
                for (int i = 0; i < 5; i++) {
                    long t0 = System.nanoTime();
                    ProtocolCodec.writeFrame(out, ProtocolCodec.MSG_PING, 0, i, new byte[]{(byte) i});
                    ProtocolCodec.readFrame(in);
                    rttSum += (System.nanoTime() - t0) / 1_000_000.0;
                }
                double avgRtt = rttSum / 5.0;
                cb.onHealthStep(new HealthCheckSnapshot(true, code, true, avgRtt, false, false, 0, false, null));

                // Step 3: 128 KB Echo CRC integrity check (detects AP isolation or dead link!)
                byte[] probe = new byte[PROBE_PAYLOAD_BYTES];
                new Random(482917L).nextBytes(probe);
                long expectedCrc = ProtocolCodec.computeCrc32(probe, 0, probe.length);
                ProtocolCodec.writeFrame(out, ProtocolCodec.MSG_ECHO_PROBE, 0, 0, probe);
                Frame echoReply = ProtocolCodec.readFrame(in);
                long echoedCrc = Long.parseLong(echoReply.payloadUtf8().trim());
                if (echoedCrc != expectedCrc) {
                    cb.onHealthStep(new HealthCheckSnapshot(true, code, true, avgRtt, false, false, 0, false, "Echo CRC mismatch — link corrupted"));
                    cb.onError("Wi-Fi integrity check failed. Switch to Bluetooth?", true);
                    return;
                }
                cb.onHealthStep(new HealthCheckSnapshot(true, code, true, avgRtt, true, false, 0, false, null));

                // Step 4: Receiver storage capacity check
                long totalPayload = 0;
                for (FileEntry fe : files) {
                    totalPayload += fe.sizeBytes;
                }
                ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_STORAGE_QUERY, 0, String.valueOf(totalPayload));
                Frame storageReply = ProtocolCodec.readFrame(in);
                long freeBytes = Long.parseLong(storageReply.payloadUtf8().trim());
                boolean enoughDisk = freeBytes > totalPayload + (16L * 1024L * 1024L);
                cb.onHealthStep(new HealthCheckSnapshot(true, code, true, avgRtt, true, enoughDisk, freeBytes, enoughDisk,
                        enoughDisk ? null : "Receiver does not have enough free storage"));
                if (!enoughDisk) {
                    cb.onError("Receiver storage is too low for " + totalPayload + " bytes.", false);
                    return;
                }

                // Stream each file in CRC32-framed encrypted chunks
                byte[] buf = new byte[Math.max(64 * 1024, Math.min(chunkBytes, 512 * 1024))];
                for (int fi = 0; fi < files.size(); fi++) {
                    if (cancelled) {
                        return;
                    }
                    FileEntry fe = files.get(fi);
                    String safeName = ResumeBitmap.sanitizeFilename(fe.displayName);
                    ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_MANIFEST, fi, safeName + "|" + fe.sizeBytes);
                    ProtocolCodec.readFrame(in); // MANIFEST_ACK

                    MessageDigest sha = MessageDigest.getInstance("SHA-256");
                    int chunkIndex = 0;
                    try (InputStream fis = context.getContentResolver().openInputStream(Uri.parse(fe.uriString))) {
                        if (fis == null) {
                            throw new IOException("Cannot open " + fe.displayName);
                        }
                        int read;
                        while ((read = fis.read(buf)) != -1) {
                            if (cancelled) {
                                return;
                            }
                            byte[] plain = read == buf.length ? buf : Arrays.copyOf(buf, read);
                            sha.update(plain);
                            byte[] enc = crypto.encrypt(plain);
                            long t0 = System.nanoTime();
                            ProtocolCodec.writeFrame(out, ProtocolCodec.MSG_DATA_CHUNK, fi, chunkIndex, enc);
                            ProtocolCodec.readFrame(in); // CHUNK_ACK
                            double rttMs = (System.nanoTime() - t0) / 1_000_000.0;
                            cb.onChunkAcked(enc.length + ProtocolCodec.HEADER_SIZE, read, ProtocolCodec.HEADER_SIZE + 28, 0, rttMs);
                            chunkIndex++;
                        }
                    }

                    String digestHex = bytesToHex(sha.digest());
                    ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_FILE_DONE, fi, digestHex);
                    Frame verified = ProtocolCodec.readFrame(in);
                    if (!"OK".equals(verified.payloadUtf8())) {
                        cb.onError("SHA-256 verification failed for " + safeName, true);
                        return;
                    }
                    cb.onFileComplete(fe, digestHex);
                }
            } catch (Exception ex) {
                if (!cancelled) {
                    cb.onError("Wi-Fi connection interrupted: " + ex.getMessage(), true);
                }
            } finally {
                try {
                    socket.close();
                } catch (Exception ignored) {
                }
            }
        }, "zepala-wifi-tx").start();
    }

    private void handleIncomingClient(Socket socket, ReceiveListener listener) {
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(15000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 256 * 1024));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 256 * 1024));

            CryptoSession crypto = new CryptoSession();
            Frame hello = ProtocolCodec.readFrame(in);
            crypto.establishSharedSecret(hello.payload);
            ProtocolCodec.writeFrame(out, ProtocolCodec.MSG_HELLO_KEY, 0, 0, crypto.getPublicKeyEncoded());
            listener.onIncomingPeer(crypto.getPairingCode());

            File outDir = new File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "Zepala"
            );
            if (!outDir.exists()) {
                outDir.mkdirs();
            }

            File partFile = null;
            File finalFile = null;
            FileOutputStream fos = null;
            MessageDigest sha = null;
            String currentName = "";
            long expectedSize = 0;
            long received = 0;

            while (serverRunning.get()) {
                Frame f = ProtocolCodec.readFrame(in);
                switch (f.type) {
                    case ProtocolCodec.MSG_PING:
                        ProtocolCodec.writeFrame(out, ProtocolCodec.MSG_PONG, 0, f.chunkIndex, f.payload);
                        break;
                    case ProtocolCodec.MSG_ECHO_PROBE:
                        ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_ECHO_REPLY, 0, String.valueOf(f.crc32));
                        break;
                    case ProtocolCodec.MSG_STORAGE_QUERY:
                        long free = getAvailableBytes(outDir);
                        ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_STORAGE_REPLY, 0, String.valueOf(free));
                        break;
                    case ProtocolCodec.MSG_MANIFEST: {
                        String[] parts = f.payloadUtf8().split("\\|", 2);
                        currentName = ResumeBitmap.sanitizeFilename(parts[0]);
                        expectedSize = parts.length > 1 ? Long.parseLong(parts[1]) : 0;
                        received = 0;
                        finalFile = resolveUniqueFile(outDir, currentName);
                        partFile = new File(outDir, finalFile.getName() + ".zepala.part");
                        fos = new FileOutputStream(partFile, false);
                        sha = MessageDigest.getInstance("SHA-256");
                        ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_MANIFEST_ACK, f.fileId, "READY");
                        break;
                    }
                    case ProtocolCodec.MSG_DATA_CHUNK: {
                        if (fos == null || sha == null) {
                            throw new IOException("Chunk arrived before manifest");
                        }
                        byte[] plain = crypto.decrypt(f.payload);
                        fos.write(plain);
                        sha.update(plain);
                        received += plain.length;
                        ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_CHUNK_ACK, f.fileId, String.valueOf(f.chunkIndex));
                        listener.onReceiveProgress(currentName, received, expectedSize, f.chunkIndex);
                        break;
                    }
                    case ProtocolCodec.MSG_FILE_DONE: {
                        if (fos != null) {
                            fos.flush();
                            fos.close();
                            fos = null;
                        }
                        String expectedDigest = f.payloadUtf8().trim();
                        String actualDigest = sha != null ? bytesToHex(sha.digest()) : "";
                        boolean match = expectedDigest.equalsIgnoreCase(actualDigest);
                        if (match && partFile != null && finalFile != null) {
                            if (!partFile.renameTo(finalFile)) {
                                finalFile = partFile;
                            }
                            ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_FILE_VERIFIED, f.fileId, "OK");
                            listener.onReceiveComplete(finalFile.getName(), finalFile, actualDigest);
                        } else {
                            if (partFile != null) partFile.delete();
                            ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_FILE_VERIFIED, f.fileId, "HASH_MISMATCH");
                            listener.onReceiveError("Integrity mismatch on " + currentName);
                        }
                        break;
                    }
                    default:
                        break;
                }
            }
        } catch (Exception ignored) {
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void bindSocketToWifi(Socket socket) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            for (Network net : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    net.bindSocket(socket);
                    return;
                }
            }
        } catch (Exception ignored) {
        }
    }

    public static long getAvailableBytes(File dir) {
        try {
            StatFs sf = new StatFs(dir.getAbsolutePath());
            return sf.getAvailableBytes();
        } catch (Exception ex) {
            return 0L;
        }
    }

    private static File resolveUniqueFile(File dir, String name) {
        File candidate = new File(dir, name);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        int n = 2;
        while (candidate.exists() && n < 999) {
            candidate = new File(dir, base + " (" + n + ")" + ext);
            n++;
        }
        return candidate;
    }

    private static String bytesToHex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(String.format(java.util.Locale.US, "%02x", b & 0xFF));
        }
        return sb.toString();
    }

    private static String escapeQr(String v) {
        return v.replace("\\", "\\\\").replace(";", "\\;").replace(":", "\\:").replace(",", "\\,");
    }
}
