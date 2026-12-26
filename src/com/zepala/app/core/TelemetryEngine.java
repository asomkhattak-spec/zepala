package com.zepala.app.core;

import com.zepala.app.core.TransferModels.TelemetrySnapshot;
import com.zepala.app.core.TransferModels.TransportType;
import java.util.Arrays;

/**
 * Math-driven real-time transfer telemetry engine.
 *
 * Implements:
 * 1. Raw socket throughput vs. ACK-verified disk goodput
 * 2. Spike rejection via 20% trimmed rolling mean (N = 10 window)
 * 3. Adaptive EWMA smoothing (alpha = 0.35 on >30% step shift, 0.15 steady)
 * 4. Welford's online mean/variance algorithm (O(1) memory, numerically stable)
 * 5. Adaptive ETA with +/- 1 sigma confidence band when CV >= 0.15
 * 6. Composite Link Purity Score Q in [0, 100]
 * 7. Bandwidth-Delay Product (BDP) power-of-two chunk auto-tuning
 */
public final class TelemetryEngine {

    private static final int WINDOW_CAPACITY = 10;
    private static final double MIN_GOODPUT_FLOOR = 16.0 * 1024.0;

    private final double[] sampleRing = new double[WINDOW_CAPACITY];
    private int ringIndex = 0;
    private int ringCount = 0;

    private double ewmaSpeed = 0.0;
    private double lastAlpha = 0.35;

    private long welfordN = 0L;
    private double welfordMean = 0.0;
    private double welfordM2 = 0.0;

    private double smoothRttMs = 4.5;
    private double jitterMs = 0.8;
    private double smoothRetryRatio = 0.0;
    private double smoothOverheadRatio = 0.016;
    private boolean rttInitialized = false;

    public synchronized void reset(TransportType transport) {
        Arrays.fill(sampleRing, 0.0);
        ringIndex = 0;
        ringCount = 0;
        ewmaSpeed = 0.0;
        lastAlpha = 0.35;
        welfordN = 0L;
        welfordMean = 0.0;
        welfordM2 = 0.0;
        smoothRetryRatio = 0.0;
        boolean isBt = transport == TransportType.BLUETOOTH_RFCOMM;
        smoothRttMs = isBt ? 38.0 : 4.5;
        jitterMs = isBt ? 5.0 : 0.8;
        smoothOverheadRatio = isBt ? 0.055 : 0.016;
        rttInitialized = false;
    }

    /**
     * Ingests a single telemetry sampling interval (nominally dt = 0.25s).
     */
    public synchronized TelemetrySnapshot recordSample(
            double dtSeconds,
            long deltaRawBytes,
            long deltaAckedBytes,
            long deltaHeaderBytes,
            long deltaRetransmitBytes,
            double rttMsSample,
            int rssiDbm,
            long remainingBytes,
            long totalTransferBytes,
            TransportType transport
    ) {
        double dt = Math.max(0.05, dtSeconds);
        double rawRate = Math.max(0.0, deltaRawBytes / dt);
        double goodputInst = Math.max(0.0, deltaAckedBytes / dt);

        // 1. Trimmed Rolling Mean (drop lowest and highest 20% to suppress buffer flushes)
        sampleRing[ringIndex] = goodputInst;
        ringIndex = (ringIndex + 1) % WINDOW_CAPACITY;
        if (ringCount < WINDOW_CAPACITY) {
            ringCount++;
        }
        double trimmedMean = computeTrimmedMean();

        // 2. Adaptive EWMA Smoothing
        if (ewmaSpeed <= 0.0) {
            lastAlpha = 0.35;
            ewmaSpeed = trimmedMean;
        } else {
            double relDelta = Math.abs(trimmedMean - ewmaSpeed) / Math.max(ewmaSpeed, 1.0);
            lastAlpha = relDelta > 0.30 ? 0.35 : 0.15;
            ewmaSpeed = lastAlpha * trimmedMean + (1.0 - lastAlpha) * ewmaSpeed;
        }

        // 3. Welford's online algorithm for mean, variance, and coefficient of variation
        welfordN++;
        double delta = goodputInst - welfordMean;
        welfordMean += delta / welfordN;
        double delta2 = goodputInst - welfordMean;
        welfordM2 += delta * delta2;
        double stdDev = welfordN > 1 ? Math.sqrt(Math.max(0.0, welfordM2 / (welfordN - 1L))) : 0.0;
        double cv = welfordMean > 1.0 ? stdDev / welfordMean : 0.0;

        // 4. RTT, RFC-style jitter smoothing, retry ratio & protocol overhead
        double safeRtt = Math.max(0.5, rttMsSample);
        if (!rttInitialized) {
            smoothRttMs = safeRtt;
            jitterMs = 0.5;
            rttInitialized = true;
        } else {
            jitterMs = 0.75 * jitterMs + 0.25 * Math.abs(safeRtt - smoothRttMs);
            smoothRttMs = 0.80 * smoothRttMs + 0.20 * safeRtt;
        }

        double denomPayload = Math.max(1.0, deltaAckedBytes + deltaRetransmitBytes);
        double retryInst = clamp(deltaRetransmitBytes / denomPayload, 0.0, 1.0);
        smoothRetryRatio = 0.70 * smoothRetryRatio + 0.30 * retryInst;

        double overheadInst = clamp((deltaHeaderBytes + deltaRetransmitBytes) / Math.max(1.0, deltaAckedBytes), 0.0, 1.0);
        smoothOverheadRatio = 0.75 * smoothOverheadRatio + 0.25 * overheadInst;

        double efficiencyEta = rawRate > 1.0 ? clamp(goodputInst / rawRate, 0.0, 1.0) : 1.0;

        // 5. Link Purity Score Q in [0, 100]
        boolean isBt = transport == TransportType.BLUETOOTH_RFCOMM;
        double qJitter = clamp(1.0 - (jitterMs / (isBt ? 80.0 : 25.0)), 0.0, 1.0);
        double qRetry = clamp(1.0 - (smoothRetryRatio * 2.5), 0.0, 1.0);
        double qRssi = clamp((rssiDbm + 95.0) / 60.0, 0.0, 1.0);
        double qEff = clamp(efficiencyEta, 0.0, 1.0);
        int purityScore = (int) Math.round(
                100.0 * clamp(0.25 * qJitter + 0.35 * qRetry + 0.20 * qRssi + 0.20 * qEff, 0.0, 1.0)
        );
        String purityLabel = classifyPurity(purityScore);

        // 6. Adaptive ETA +/- 1 sigma band
        double rem = Math.max(0.0, remainingBytes);
        double safeSpeed = Math.max(ewmaSpeed, MIN_GOODPUT_FLOOR);
        double etaMid = rem / safeSpeed;
        double etaLow = rem / Math.max(safeSpeed + stdDev, MIN_GOODPUT_FLOOR);
        double etaHigh = rem / Math.max(safeSpeed - stdDev, MIN_GOODPUT_FLOOR);
        boolean useRange = cv >= 0.15 && etaMid > 2.0;

        // 7. Dynamic BDP Chunk Size (rounded to nearest power of two) & Parallel Streams
        long bdpBytes = Math.round(safeSpeed * (smoothRttMs / 1000.0));
        int rawChunk = nextPowerOfTwo((long) Math.max(1024L, 4L * bdpBytes));
        int recommendedChunk;
        int recommendedStreams;
        if (isBt) {
            recommendedChunk = (int) clamp(rawChunk, 8 * 1024, 32 * 1024);
            recommendedStreams = 1;
        } else {
            recommendedChunk = (int) clamp(rawChunk, 64 * 1024, 1024 * 1024);
            recommendedStreams = (purityScore >= 75 && totalTransferBytes > 50L * 1024L * 1024L) ? 4 : 2;
        }

        return new TelemetrySnapshot(
                rawRate,
                goodputInst,
                trimmedMean,
                ewmaSpeed,
                lastAlpha,
                welfordMean,
                stdDev,
                cv,
                etaMid,
                etaLow,
                etaHigh,
                useRange,
                smoothRttMs,
                jitterMs,
                smoothRetryRatio,
                efficiencyEta,
                smoothOverheadRatio,
                purityScore,
                purityLabel,
                recommendedChunk,
                recommendedStreams,
                bdpBytes,
                rssiDbm
        );
    }

    private double computeTrimmedMean() {
        if (ringCount == 0) {
            return 0.0;
        }
        double[] copy = Arrays.copyOf(sampleRing, ringCount);
        Arrays.sort(copy);
        if (ringCount < 5) {
            double sum = 0.0;
            for (double v : copy) {
                sum += v;
            }
            return sum / ringCount;
        }
        int trim = (int) Math.floor(ringCount * 0.20);
        int end = ringCount - trim;
        double sum = 0.0;
        int count = 0;
        for (int i = trim; i < end; i++) {
            sum += copy[i];
            count++;
        }
        return count > 0 ? sum / count : copy[ringCount / 2];
    }

    public static String classifyPurity(int q) {
        if (q >= 85) {
            return "Pure Link";
        }
        if (q >= 60) {
            return "Good Link";
        }
        if (q >= 35) {
            return "Stabilizing";
        }
        return "Weak Link";
    }

    static int nextPowerOfTwo(long n) {
        if (n <= 1024L) {
            return 1024;
        }
        long p = 1L;
        while (p < n && p < (1L << 24)) {
            p <<= 1;
        }
        return (int) p;
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
