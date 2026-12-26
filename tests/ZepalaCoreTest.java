import com.zepala.app.core.CryptoSession;
import com.zepala.app.core.ProtocolCodec;
import com.zepala.app.core.QrEncoder;
import com.zepala.app.core.ResumeBitmap;
import com.zepala.app.core.TelemetryEngine;
import com.zepala.app.core.TransferModels.FileEntry;
import com.zepala.app.core.TransferModels.TelemetrySnapshot;
import com.zepala.app.core.TransferModels.TransportType;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * JVM unit tests verifying every mathematical, cryptographic, framing,
 * resume, and QR encoding invariant before packaging the Android APK.
 */
public final class ZepalaCoreTest {

    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        testTelemetrySpikeRejectionAndEwma();
        testTelemetryBtClamp();
        testTelemetryWeakLinkTriggersLowPurity();
        testProtocolRoundTripAndCrcRejection();
        testCryptoSessionEcdhAndAesGcm();
        testResumeBitmapAndFilenameSanitization();
        testCompressionBypassPolicy();
        testQrEncoderMatrices();
        System.out.println("ALL " + passed + " ZEPALA CORE TESTS PASSED.");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAILED: " + msg);
        }
        passed++;
        System.out.println("  [PASS] " + msg);
    }

    private static void testTelemetrySpikeRejectionAndEwma() {
        TelemetryEngine eng = new TelemetryEngine();
        eng.reset(TransportType.WIFI_DIRECT);
        long mb = 1024L * 1024L;
        TelemetrySnapshot snap = null;
        for (int i = 0; i < 8; i++) {
            snap = eng.recordSample(0.25, 11 * mb, 10 * mb, 160 * 1024, 0, 4.2, -45, 200 * mb, 300 * mb, TransportType.WIFI_DIRECT);
        }
        double steadySpeed = snap.ewmaBytesPerSec;
        check(steadySpeed > 35 * mb && steadySpeed < 45 * mb, "EWMA converges around 40 MB/s steady goodput");
        check(snap.purityScore >= 85 && "Pure Link".equals(snap.purityLabel), "High-signal low-retry Wi-Fi scores Pure Link (>=85), got " + snap.purityScore);
        check(snap.coefficientOfVariation < 0.15 && !snap.useEtaRange, "Steady stream shows single ETA (CV < 0.15)");
        check(snap.recommendedChunkBytes >= 64 * 1024 && snap.recommendedChunkBytes <= 1024 * 1024, "Wi-Fi BDP chunk within [64KB, 1MB]");

        // Inject one huge buffer-flush spike (400 MB/s) — trimmed mean must reject it!
        TelemetrySnapshot spike = eng.recordSample(0.25, 105 * mb, 100 * mb, 160 * 1024, 0, 4.0, -45, 180 * mb, 300 * mb, TransportType.WIFI_DIRECT);
        check(spike.trimmedMeanBytesPerSec < 50 * mb, "Trimmed rolling mean rejects extreme single-tick flush spike");
        check(spike.ewmaBytesPerSec < 50 * mb, "EWMA resists wild speed spikes");
    }

    private static void testTelemetryBtClamp() {
        TelemetryEngine eng = new TelemetryEngine();
        eng.reset(TransportType.BLUETOOTH_RFCOMM);
        TelemetrySnapshot snap = eng.recordSample(0.25, 180 * 1024, 160 * 1024, 4096, 2048, 38.0, -58, 50L * 1024L * 1024L, 100L * 1024L * 1024L, TransportType.BLUETOOTH_RFCOMM);
        check(snap.recommendedStreams == 1, "Bluetooth uses strictly 1 stream");
        check(snap.recommendedChunkBytes >= 8 * 1024 && snap.recommendedChunkBytes <= 32 * 1024, "Bluetooth chunk clamped to [8KB, 32KB], got " + snap.recommendedChunkBytes);
    }

    private static void testTelemetryWeakLinkTriggersLowPurity() {
        TelemetryEngine eng = new TelemetryEngine();
        eng.reset(TransportType.WIFI_DIRECT);
        TelemetrySnapshot snap = null;
        for (int i = 0; i < 6; i++) {
            double rtt = (i % 2 == 0) ? 5.0 : 95.0;
            snap = eng.recordSample(0.25, 2_000_000, 600_000, 50_000, 500_000, rtt, -90, 100_000_000, 200_000_000, TransportType.WIFI_DIRECT);
        }
        check(snap.purityScore < 35, "Heavy jitter + loss + weak RSSI scores <35 Weak Link, got " + snap.purityScore);
    }

    private static void testProtocolRoundTripAndCrcRejection() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        byte[] payload = "zepala-fast-offline-chunk-123".getBytes(StandardCharsets.UTF_8);
        ProtocolCodec.writeFrame(dos, ProtocolCodec.MSG_DATA_CHUNK, 7, 42, payload);

        byte[] raw = baos.toByteArray();
        ProtocolCodec.Frame decoded = ProtocolCodec.readFrame(new DataInputStream(new ByteArrayInputStream(raw)));
        check(decoded.type == ProtocolCodec.MSG_DATA_CHUNK && decoded.fileId == 7 && decoded.chunkIndex == 42, "Binary frame header round-trips cleanly");
        check(Arrays.equals(decoded.payload, payload), "Binary frame payload round-trips cleanly");

        // Flip 1 bit in payload — CRC32 must catch corruption!
        raw[raw.length - 1] ^= 0x01;
        boolean threw = false;
        try {
            ProtocolCodec.readFrame(new DataInputStream(new ByteArrayInputStream(raw)));
        } catch (Exception ex) {
            threw = ex.getMessage().contains("CRC32");
        }
        check(threw, "Corrupted chunk bit triggers CRC32 rejection");
    }

    private static void testCryptoSessionEcdhAndAesGcm() throws Exception {
        CryptoSession alice = new CryptoSession();
        CryptoSession bob = new CryptoSession();
        alice.establishSharedSecret(bob.getPublicKeyEncoded());
        bob.establishSharedSecret(alice.getPublicKeyEncoded());

        check(alice.getPairingCode().equals(bob.getPairingCode()), "ECDH pairing codes match identically on both phones: " + alice.getPairingCode());
        byte[] secret = "4K wedding video metadata header".getBytes(StandardCharsets.UTF_8);
        byte[] enc = alice.encrypt(secret);
        check(!Arrays.equals(secret, enc), "AES-256-GCM ciphertext differs from plaintext");
        byte[] dec = bob.decrypt(enc);
        check(Arrays.equals(secret, dec), "AES-256-GCM decrypt recovers exact plaintext");
    }

    private static void testResumeBitmapAndFilenameSanitization() {
        ResumeBitmap bm = new ResumeBitmap(10);
        bm.markVerified(0);
        bm.markVerified(1);
        bm.markVerified(2);
        bm.markVerified(5);
        byte[] saved = bm.serialize();

        ResumeBitmap restored = new ResumeBitmap(10);
        restored.restoreFrom(saved);
        check(restored.verifiedCount() == 4 && restored.firstMissingIndex() == 3, "ResumeBitmap persists and finds exact next missing chunk");
        check("evil.mp4".equals(ResumeBitmap.sanitizeFilename("../../etc/evil.mp4")), "Filename sanitizer strips path traversal");
        check("photo_1.jpg".equals(ResumeBitmap.sanitizeFilename("photo:1.jpg")), "Filename sanitizer cleans invalid filesystem chars");
    }

    private static void testCompressionBypassPolicy() {
        check(FileEntry.shouldBypassCompression("movie.mp4", "video/mp4"), "MP4 bypasses compression");
        check(FileEntry.shouldBypassCompression("backup.zip", "application/zip"), "ZIP bypasses compression");
        check(!FileEntry.shouldBypassCompression("notes.txt", "text/plain"), "Plain text eligible for compression");
    }

    private static void testQrEncoderMatrices() {
        boolean[][] m1 = QrEncoder.encode("WIFI:T:WPA;S:ZEPALA-7F4A;P:k9m4x2v8p1;;");
        check(m1.length >= 25 && m1.length == m1[0].length, "QR encoder produces square matrix for Wi-Fi WPA payload (" + m1.length + "x" + m1.length + ")");
        // Verify top-left finder pattern corner modules are dark
        check(m1[0][0] && m1[0][6] && m1[6][0] && m1[3][3] && !m1[1][1], "QR finder pattern geometry valid");
    }
}
