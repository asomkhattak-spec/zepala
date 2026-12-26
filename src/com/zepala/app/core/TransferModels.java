package com.zepala.app.core;

/**
 * Pure domain models shared across core, Wi-Fi/Bluetooth transports, and UI.
 * Zero Android dependencies so all business logic is unit-testable on the JVM.
 */
public final class TransferModels {

    private TransferModels() {}

    public enum TransportType {
        WIFI_DIRECT,
        LOCAL_HOTSPOT,
        BLUETOOTH_RFCOMM
    }

    public enum TransferPhase {
        IDLE,
        HANDSHAKING,
        PROBING,
        TRANSFERRING,
        PAUSED,
        FALLBACK_PROMPT,
        SEALING,
        DELIVERED,
        FAILED
    }

    public enum BlockState {
        QUEUED,
        IN_FLIGHT,
        VERIFIED_WIFI,
        VERIFIED_BT,
        SEALED
    }

    public static final class FileEntry {
        public final String id;
        public final String displayName;
        public final String uriString;
        public final String mimeType;
        public final long sizeBytes;
        public final boolean skipCompression;
        public boolean selected;
        public long verifiedBytes;

        public FileEntry(
                String id,
                String displayName,
                String uriString,
                String mimeType,
                long sizeBytes,
                boolean selected
        ) {
            this.id = id;
            this.displayName = displayName;
            this.uriString = uriString;
            this.mimeType = mimeType == null ? "application/octet-stream" : mimeType;
            this.sizeBytes = Math.max(0L, sizeBytes);
            this.skipCompression = shouldBypassCompression(displayName, this.mimeType);
            this.selected = selected;
            this.verifiedBytes = 0L;
        }

        public String extensionLabel() {
            int dot = displayName.lastIndexOf('.');
            if (dot >= 0 && dot < displayName.length() - 1) {
                String ext = displayName.substring(dot + 1).toUpperCase();
                return ext.length() > 4 ? ext.substring(0, 4) : ext;
            }
            return "FILE";
        }

        public String category() {
            String m = mimeType.toLowerCase();
            String n = displayName.toLowerCase();
            if (m.startsWith("video/") || n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".mov")) {
                return "Video";
            }
            if (m.startsWith("image/") || n.endsWith(".jpg") || n.endsWith(".jpeg")
                    || n.endsWith(".png") || n.endsWith(".heic") || n.endsWith(".webp")) {
                return "Photo";
            }
            return "File";
        }

        public static boolean shouldBypassCompression(String name, String mime) {
            String n = name == null ? "" : name.toLowerCase();
            String m = mime == null ? "" : mime.toLowerCase();
            if (m.startsWith("video/") || m.startsWith("image/") || m.startsWith("audio/")) {
                return !m.contains("bmp") && !m.contains("wav");
            }
            return n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".mov")
                    || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".heic")
                    || n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".zip")
                    || n.endsWith(".apk") || n.endsWith(".pdf") || n.endsWith(".mp3")
                    || n.endsWith(".aac") || n.endsWith(".rar") || n.endsWith(".7z");
        }
    }

    public static final class PeerDevice {
        public final String id;
        public final String name;
        public final String deviceAddress;
        public final String hostIp;
        public final int port;
        public final String radioLabel;
        public final int rssiDbm;
        public final TransportType transport;
        public final boolean bluetoothReady;
        public final boolean isDemoPeer;

        public PeerDevice(
                String id,
                String name,
                String deviceAddress,
                String hostIp,
                int port,
                String radioLabel,
                int rssiDbm,
                TransportType transport,
                boolean bluetoothReady,
                boolean isDemoPeer
        ) {
            this.id = id;
            this.name = name;
            this.deviceAddress = deviceAddress;
            this.hostIp = hostIp;
            this.port = port;
            this.radioLabel = radioLabel;
            this.rssiDbm = rssiDbm;
            this.transport = transport;
            this.bluetoothReady = bluetoothReady;
            this.isDemoPeer = isDemoPeer;
        }
    }

    public static final class HealthCheckSnapshot {
        public final boolean keyLocked;
        public final String pairingCode;
        public final boolean rttPassed;
        public final double rttMs;
        public final boolean echoCrcPassed;
        public final boolean storagePassed;
        public final long peerFreeBytes;
        public final boolean allPassed;
        public final String failureReason;

        public HealthCheckSnapshot(
                boolean keyLocked,
                String pairingCode,
                boolean rttPassed,
                double rttMs,
                boolean echoCrcPassed,
                boolean storagePassed,
                long peerFreeBytes,
                boolean allPassed,
                String failureReason
        ) {
            this.keyLocked = keyLocked;
            this.pairingCode = pairingCode;
            this.rttPassed = rttPassed;
            this.rttMs = rttMs;
            this.echoCrcPassed = echoCrcPassed;
            this.storagePassed = storagePassed;
            this.peerFreeBytes = peerFreeBytes;
            this.allPassed = allPassed;
            this.failureReason = failureReason;
        }
    }

    public static final class TelemetrySnapshot {
        public final double rawBytesPerSec;
        public final double instantGoodputBytesPerSec;
        public final double trimmedMeanBytesPerSec;
        public final double ewmaBytesPerSec;
        public final double ewmaAlpha;
        public final double welfordMeanBytesPerSec;
        public final double welfordStdDevBytesPerSec;
        public final double coefficientOfVariation;
        public final double etaMidSeconds;
        public final double etaLowSeconds;
        public final double etaHighSeconds;
        public final boolean useEtaRange;
        public final double smoothRttMs;
        public final double jitterMs;
        public final double retryRatio;
        public final double efficiencyEta;
        public final double overheadRatio;
        public final int purityScore;
        public final String purityLabel;
        public final int recommendedChunkBytes;
        public final int recommendedStreams;
        public final long bdpBytes;
        public final int rssiDbm;

        public TelemetrySnapshot(
                double rawBytesPerSec,
                double instantGoodputBytesPerSec,
                double trimmedMeanBytesPerSec,
                double ewmaBytesPerSec,
                double ewmaAlpha,
                double welfordMeanBytesPerSec,
                double welfordStdDevBytesPerSec,
                double coefficientOfVariation,
                double etaMidSeconds,
                double etaLowSeconds,
                double etaHighSeconds,
                boolean useEtaRange,
                double smoothRttMs,
                double jitterMs,
                double retryRatio,
                double efficiencyEta,
                double overheadRatio,
                int purityScore,
                String purityLabel,
                int recommendedChunkBytes,
                int recommendedStreams,
                long bdpBytes,
                int rssiDbm
        ) {
            this.rawBytesPerSec = rawBytesPerSec;
            this.instantGoodputBytesPerSec = instantGoodputBytesPerSec;
            this.trimmedMeanBytesPerSec = trimmedMeanBytesPerSec;
            this.ewmaBytesPerSec = ewmaBytesPerSec;
            this.ewmaAlpha = ewmaAlpha;
            this.welfordMeanBytesPerSec = welfordMeanBytesPerSec;
            this.welfordStdDevBytesPerSec = welfordStdDevBytesPerSec;
            this.coefficientOfVariation = coefficientOfVariation;
            this.etaMidSeconds = etaMidSeconds;
            this.etaLowSeconds = etaLowSeconds;
            this.etaHighSeconds = etaHighSeconds;
            this.useEtaRange = useEtaRange;
            this.smoothRttMs = smoothRttMs;
            this.jitterMs = jitterMs;
            this.retryRatio = retryRatio;
            this.efficiencyEta = efficiencyEta;
            this.overheadRatio = overheadRatio;
            this.purityScore = purityScore;
            this.purityLabel = purityLabel;
            this.recommendedChunkBytes = recommendedChunkBytes;
            this.recommendedStreams = recommendedStreams;
            this.bdpBytes = bdpBytes;
            this.rssiDbm = rssiDbm;
        }
    }

    public static final class LogRecord {
        public final long timestampMs;
        public final String peerName;
        public final String summary;
        public final String transportLabel;
        public final double avgBytesPerSec;
        public final long totalBytes;
        public final double elapsedSeconds;
        public final int purityScore;
        public final String sha256Short;

        public LogRecord(
                long timestampMs,
                String peerName,
                String summary,
                String transportLabel,
                double avgBytesPerSec,
                long totalBytes,
                double elapsedSeconds,
                int purityScore,
                String sha256Short
        ) {
            this.timestampMs = timestampMs;
            this.peerName = peerName;
            this.summary = summary;
            this.transportLabel = transportLabel;
            this.avgBytesPerSec = avgBytesPerSec;
            this.totalBytes = totalBytes;
            this.elapsedSeconds = elapsedSeconds;
            this.purityScore = purityScore;
            this.sha256Short = sha256Short;
        }
    }

    public static String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L) {
            return String.format(java.util.Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
        }
        if (bytes >= 1024L * 1024L) {
            return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        if (bytes >= 1024L) {
            return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
        }
        return bytes + " B";
    }

    public static String formatRate(double bytesPerSec) {
        if (bytesPerSec >= 1024.0 * 1024.0) {
            return String.format(java.util.Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0));
        }
        if (bytesPerSec >= 1024.0) {
            return String.format(java.util.Locale.US, "%.0f KB/s", bytesPerSec / 1024.0);
        }
        return "0.0 MB/s";
    }

    public static String formatDuration(double seconds) {
        if (!Double.isFinite(seconds) || seconds <= 0) {
            return "0s";
        }
        long s = Math.max(1L, Math.round(seconds));
        if (s < 60L) {
            return s + "s";
        }
        long m = s / 60L;
        long r = s % 60L;
        return String.format(java.util.Locale.US, "%dm %02ds", m, r);
    }
}
