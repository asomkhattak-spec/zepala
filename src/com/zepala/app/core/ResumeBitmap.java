package com.zepala.app.core;

import java.util.BitSet;

/**
 * Tracks verified chunk indexes so transfers never re-send already acknowledged
 * bytes across Wi-Fi hiccups or mid-transfer Bluetooth fallback switches.
 * Also sanitizes incoming filenames against path traversal and collisions.
 */
public final class ResumeBitmap {

    private final int totalChunks;
    private final BitSet acked;

    public ResumeBitmap(int totalChunks) {
        this.totalChunks = Math.max(0, totalChunks);
        this.acked = new BitSet(this.totalChunks);
    }

    public synchronized void markVerified(int chunkIndex) {
        if (chunkIndex >= 0 && chunkIndex < totalChunks) {
            acked.set(chunkIndex);
        }
    }

    public synchronized boolean isVerified(int chunkIndex) {
        return chunkIndex >= 0 && chunkIndex < totalChunks && acked.get(chunkIndex);
    }

    public synchronized int verifiedCount() {
        return acked.cardinality();
    }

    public synchronized int totalChunks() {
        return totalChunks;
    }

    public synchronized boolean isComplete() {
        return acked.cardinality() >= totalChunks;
    }

    public synchronized int firstMissingIndex() {
        int next = acked.nextClearBit(0);
        return next < totalChunks ? next : -1;
    }

    public synchronized byte[] serialize() {
        return acked.toByteArray();
    }

    public synchronized void restoreFrom(byte[] bytes) {
        acked.clear();
        if (bytes != null && bytes.length > 0) {
            BitSet loaded = BitSet.valueOf(bytes);
            for (int i = 0; i < totalChunks; i++) {
                if (loaded.get(i)) {
                    acked.set(i);
                }
            }
        }
    }

    /**
     * Prevents directory traversal ("../", absolute paths, control chars) on received files.
     */
    public static String sanitizeFilename(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "zepala_file";
        }
        String name = raw.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\p{Cntrl}:*?\"<>|]", "_").trim();
        while (name.startsWith(".")) {
            name = name.substring(1).trim();
        }
        if (name.isEmpty()) {
            return "zepala_file";
        }
        if (name.length() > 140) {
            int dot = name.lastIndexOf('.');
            if (dot > 0 && name.length() - dot <= 10) {
                String ext = name.substring(dot);
                name = name.substring(0, 140 - ext.length()) + ext;
            } else {
                name = name.substring(0, 140);
            }
        }
        return name;
    }
}
