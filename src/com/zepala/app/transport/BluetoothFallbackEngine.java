package com.zepala.app.transport;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.net.Uri;
import com.zepala.app.core.ProtocolCodec;
import com.zepala.app.core.ResumeBitmap;
import com.zepala.app.core.TransferModels.FileEntry;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Classic Bluetooth RFCOMM fallback engine (16 KB chunks, 1 stream) so transfers
 * continue smoothly when Wi-Fi fails, drops, or is blocked by AP isolation.
 */
public final class BluetoothFallbackEngine {

    public static final UUID ZEPALA_SPP_UUID = UUID.fromString("8f3e9b52-6c1d-4e92-a814-5a9c77f01a21");
    public static final int BT_CHUNK_BYTES = 16 * 1024;

    public interface BtProgressCallback {
        void onBtChunkSent(long deltaRaw, long deltaAcked, double rttMs);
        void onBtComplete(String status);
        void onBtError(String error);
    }

    private final Context context;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private BluetoothServerSocket serverSocket;

    public BluetoothFallbackEngine(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean isBluetoothAvailable() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        return adapter != null && adapter.isEnabled();
    }

    public void cancel() {
        cancelled.set(true);
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (Exception ignored) {
        }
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
                cb.onBtError("Turn on Bluetooth to resume this transfer.");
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
                }
                cb.onBtComplete("Bluetooth resume complete");
            } catch (SecurityException se) {
                cb.onBtError("Allow Nearby Bluetooth permission to resume.");
            } catch (Exception ex) {
                cb.onBtError("Bluetooth transfer paused: " + ex.getMessage());
            } finally {
                try {
                    if (socket != null) socket.close();
                } catch (Exception ignored) {
                }
            }
        }, "zepala-bt-tx").start();
    }
}
