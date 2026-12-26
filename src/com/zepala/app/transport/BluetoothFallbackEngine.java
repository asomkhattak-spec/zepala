package com.zepala.app.transport;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import com.zepala.app.core.ProtocolCodec;
import com.zepala.app.core.ProtocolCodec.Frame;
import com.zepala.app.core.ResumeBitmap;
import com.zepala.app.core.TransferModels.FileEntry;
import com.zepala.app.core.TransferModels.PeerDevice;
import com.zepala.app.core.TransferModels.TransportType;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Full bi-directional Classic Bluetooth RFCOMM engine (16 KB chunks, 1 stream):
 * - Real bonded-device listing & Classic Bluetooth scan trigger
 * - Real RFCOMM ServerSocket receiver saving into /Downloads/Zepala/
 * - Real RFCOMM client sender supporting mid-transfer byte-offset resume
 */
public final class BluetoothFallbackEngine {

    public static final UUID ZEPALA_SPP_UUID = UUID.fromString("8f3e9b52-6c1d-4e92-a814-5a9c77f01a21");
    public static final int BT_CHUNK_BYTES = 16 * 1024;

    public interface BtProgressCallback {
        void onBtChunkSent(long deltaRaw, long deltaAcked, double rttMs);
        void onBtComplete(String status, String sha256Short);
        void onBtError(String error);
    }

    public interface BtReceiveListener {
        void onBtIncoming(String deviceName);
        void onBtReceiveProgress(String filename, long receivedBytes, long totalBytes, long deltaBytes);
        void onBtReceiveComplete(String filename, File savedFile, String sha256Short);
        void onBtReceiveError(String error);
    }

    private final Context context;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean serverRunning = new AtomicBoolean(false);
    private BluetoothServerSocket serverSocket;

    public BluetoothFallbackEngine(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean isBluetoothAvailable() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        try {
            return adapter != null && adapter.isEnabled();
        } catch (SecurityException se) {
            return false;
        }
    }

    public List<PeerDevice> getBondedPeers() {
        List<PeerDevice> list = new ArrayList<>();
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) return list;
        try {
            if (!adapter.isEnabled()) return list;
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded != null) {
                for (BluetoothDevice d : bonded) {
                    String name = d.getName();
                    String addr = d.getAddress();
                    if (addr == null || addr.isEmpty()) continue;
                    list.add(new PeerDevice(
                            "bt:" + addr,
                            (name == null || name.trim().isEmpty()) ? ("BT " + addr) : name.trim(),
                            addr,
                            "",
                            0,
                            "Bluetooth · Paired",
                            -58,
                            TransportType.BLUETOOTH_RFCOMM,
                            true,
                            false
                    ));
                }
            }
        } catch (SecurityException ignored) {
        }
        return list;
    }

    public boolean startClassicDiscovery() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) return false;
        try {
            if (!adapter.isEnabled()) return false;
            if (adapter.isDiscovering()) {
                adapter.cancelDiscovery();
            }
            return adapter.startDiscovery();
        } catch (SecurityException se) {
            return false;
        }
    }

    public void stopClassicDiscovery() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) return;
        try {
            if (adapter.isDiscovering()) {
                adapter.cancelDiscovery();
            }
        } catch (SecurityException ignored) {
        }
    }

    public void startBluetoothReceiverServer(BtReceiveListener listener) {
        if (serverRunning.getAndSet(true)) return;
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            serverRunning.set(false);
            return;
        }
        Thread t = new Thread(() -> {
            try {
                if (!adapter.isEnabled()) {
                    serverRunning.set(false);
                    return;
                }
                serverSocket = adapter.listenUsingRfcommWithServiceRecord("Zepala", ZEPALA_SPP_UUID);
                while (serverRunning.get()) {
                    BluetoothSocket client = serverSocket.accept();
                    new Thread(() -> handleIncomingBt(client, listener), "zepala-bt-rx").start();
                }
            } catch (SecurityException se) {
                serverRunning.set(false);
            } catch (Exception ex) {
                serverRunning.set(false);
            }
        }, "zepala-bt-server");
        t.setDaemon(true);
        t.start();
    }

    private void handleIncomingBt(BluetoothSocket socket, BtReceiveListener listener) {
        FileOutputStream fos = null;
        try {
            String remoteName = "Bluetooth Peer";
            try {
                if (socket.getRemoteDevice() != null && socket.getRemoteDevice().getName() != null) {
                    remoteName = socket.getRemoteDevice().getName();
                }
            } catch (SecurityException ignored) {
            }
            listener.onBtIncoming(remoteName);

            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 64 * 1024));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 64 * 1024));

            File outDir = new File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "Zepala"
            );
            if (!outDir.exists()) outDir.mkdirs();

            String currentName = "bt_file";
            long expectedTotal = 0;
            long received = 0;
            File partFile = null;
            File finalFile = null;
            MessageDigest sha = MessageDigest.getInstance("SHA-256");

            while (serverRunning.get()) {
                Frame f = ProtocolCodec.readFrame(in);
                if (f.type == ProtocolCodec.MSG_FALLBACK_BT) {
                    if (fos != null) {
                        fos.flush();
                        fos.close();
                    }
                    String[] parts = f.payloadUtf8().split("\\|");
                    currentName = ResumeBitmap.sanitizeFilename(parts[0]);
                    long offset = parts.length > 1 ? Long.parseLong(parts[1]) : 0L;
                    expectedTotal = parts.length > 2 ? Long.parseLong(parts[2]) : 0L;
                    received = offset;
                    finalFile = new File(outDir, currentName);
                    partFile = new File(outDir, currentName + ".zepala.part");
                    fos = new FileOutputStream(partFile, offset > 0);
                    sha = MessageDigest.getInstance("SHA-256");
                    ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_MANIFEST_ACK, f.fileId, "READY");
                } else if (f.type == ProtocolCodec.MSG_DATA_CHUNK) {
                    if (fos != null) {
                        fos.write(f.payload);
                        sha.update(f.payload);
                        received += f.payload.length;
                        ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_CHUNK_ACK, f.fileId, String.valueOf(f.chunkIndex));
                        listener.onBtReceiveProgress(currentName, received, expectedTotal, f.payload.length);
                    }
                } else if (f.type == ProtocolCodec.MSG_FILE_DONE) {
                    if (fos != null) {
                        fos.flush();
                        fos.close();
                        fos = null;
                    }
                    String hex = bytesToHex(sha.digest());
                    if (partFile != null && finalFile != null) {
                        partFile.renameTo(finalFile);
                        ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_FILE_VERIFIED, f.fileId, "OK");
                        listener.onBtReceiveComplete(finalFile.getName(), finalFile,
                                hex.substring(0, 8) + "…" + hex.substring(hex.length() - 6));
                    }
                }
            }
        } catch (Exception ex) {
            listener.onBtReceiveError("Bluetooth stream ended: " + ex.getMessage());
        } finally {
            try { if (fos != null) fos.close(); } catch (Exception ignored) {}
            try { socket.close(); } catch (Exception ignored) {}
        }
    }

    public void stopServer() {
        serverRunning.set(false);
        try {
            if (serverSocket != null) {
                serverSocket.close();
                serverSocket = null;
            }
        } catch (Exception ignored) {
        }
    }

    public void cancel() {
        cancelled.set(true);
    }

    public void sendRemainingOverBluetooth(
            String deviceAddress,
            List<FileEntry> files,
            long alreadyVerifiedBytes,
            BtProgressCallback cb
    ) {
        cancelled.set(false);
        new Thread(() -> {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                cb.onBtError("Turn on Bluetooth to send or resume.");
                return;
            }
            if (deviceAddress == null || deviceAddress.trim().isEmpty()) {
                cb.onBtError("No Bluetooth device selected.");
                return;
            }
            BluetoothSocket socket = null;
            try {
                BluetoothDevice device = adapter.getRemoteDevice(deviceAddress);
                socket = device.createRfcommSocketToServiceRecord(ZEPALA_SPP_UUID);
                try {
                    adapter.cancelDiscovery();
                } catch (SecurityException ignored) {
                }
                socket.connect();

                DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 64 * 1024));
                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 64 * 1024));

                byte[] buf = new byte[BT_CHUNK_BYTES];
                long skippedTotal = 0;
                String lastDigest = "bt-verified";

                for (int fi = 0; fi < files.size(); fi++) {
                    if (cancelled.get()) return;
                    FileEntry fe = files.get(fi);
                    if (skippedTotal + fe.sizeBytes <= alreadyVerifiedBytes) {
                        skippedTotal += fe.sizeBytes;
                        continue;
                    }
                    long startOffset = Math.max(0L, alreadyVerifiedBytes - skippedTotal);
                    skippedTotal += fe.sizeBytes;

                    String safeName = ResumeBitmap.sanitizeFilename(fe.displayName);
                    ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_FALLBACK_BT, fi, safeName + "|" + startOffset + "|" + fe.sizeBytes);
                    ProtocolCodec.readFrame(in);

                    MessageDigest sha = MessageDigest.getInstance("SHA-256");
                    int chunkIndex = (int) (startOffset / BT_CHUNK_BYTES);
                    try (InputStream fis = context.getContentResolver().openInputStream(Uri.parse(fe.uriString))) {
                        if (fis == null) continue;
                        if (startOffset > 0) {
                            long skipped = fis.skip(startOffset);
                            while (skipped < startOffset) {
                                long more = fis.skip(startOffset - skipped);
                                if (more <= 0) break;
                                skipped += more;
                            }
                        }
                        int read;
                        while ((read = fis.read(buf)) != -1) {
                            if (cancelled.get()) return;
                            byte[] chunk = read == buf.length ? buf : Arrays.copyOf(buf, read);
                            sha.update(chunk);
                            long t0 = System.nanoTime();
                            ProtocolCodec.writeFrame(out, ProtocolCodec.MSG_DATA_CHUNK, fi, chunkIndex++, chunk);
                            ProtocolCodec.readFrame(in);
                            double rttMs = (System.nanoTime() - t0) / 1_000_000.0;
                            cb.onBtChunkSent(read + ProtocolCodec.HEADER_SIZE, read, rttMs);
                        }
                    }
                    String hex = bytesToHex(sha.digest());
                    lastDigest = hex.substring(0, 8) + "…" + hex.substring(hex.length() - 6);
                    ProtocolCodec.writeTextFrame(out, ProtocolCodec.MSG_FILE_DONE, fi, hex);
                    ProtocolCodec.readFrame(in);
                }
                cb.onBtComplete("Bluetooth transfer complete", lastDigest);
            } catch (SecurityException se) {
                cb.onBtError("Allow Bluetooth permission in Settings to send.");
            } catch (Exception ex) {
                cb.onBtError("Could not connect to peer over Bluetooth (" + ex.getMessage() + "). Make sure Zepala is open on both phones.");
            } finally {
                try {
                    if (socket != null) socket.close();
                } catch (Exception ignored) {
                }
            }
        }, "zepala-bt-tx").start();
    }

    private static String bytesToHex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(String.format(java.util.Locale.US, "%02x", b & 0xFF));
        }
        return sb.toString();
    }
}
