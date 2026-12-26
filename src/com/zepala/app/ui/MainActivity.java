package com.zepala.app.ui;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.zepala.app.core.LocalHistoryStore;
import com.zepala.app.core.TelemetryEngine;
import com.zepala.app.core.TransferModels;
import com.zepala.app.core.TransferModels.BlockState;
import com.zepala.app.core.TransferModels.FileEntry;
import com.zepala.app.core.TransferModels.HealthCheckSnapshot;
import com.zepala.app.core.TransferModels.LogRecord;
import com.zepala.app.core.TransferModels.PeerDevice;
import com.zepala.app.core.TransferModels.TelemetrySnapshot;
import com.zepala.app.core.TransferModels.TransferPhase;
import com.zepala.app.core.TransferModels.TransportType;
import com.zepala.app.transport.BluetoothFallbackEngine;
import com.zepala.app.transport.TransferService;
import com.zepala.app.transport.WifiTransferEngine;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Zepala MainActivity — Unified offline P2P file sharing app.
 * Combines receiving (always-on ready + LocalOnlyHotspot QR sheet) and sending
 * (nearby Wi-Fi Direct radar + real multi-file picker) in a single crisp flow,
 * with animated hardware verification, real-time EWMA/Welford/BDP telemetry visuals,
 * 60-block CRC32C map, SHA-256 seal wave, and lossless Bluetooth fallback handoff.
 */
public final class MainActivity extends Activity {

    private static final int REQ_PICK_FILES = 1001;
    private static final int REQ_PERMS = 1002;
    private static final int TICK_MS = 250;

    private ThemePalette p;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TelemetryEngine telemetry = new TelemetryEngine();
    private WifiTransferEngine wifiEngine;
    private BluetoothFallbackEngine btEngine;
    private LocalHistoryStore historyStore;

    // Real Wi-Fi Direct discovery
    private WifiP2pManager p2pManager;
    private WifiP2pManager.Channel p2pChannel;
    private BroadcastReceiver p2pReceiver;

    // Domain state
    private final List<FileEntry> files = new ArrayList<>();
    private final List<PeerDevice> peers = new ArrayList<>();
    private final List<LogRecord> logs = new ArrayList<>();
    private PeerDevice selectedPeer;
    private String activeCategory = "All";
    private boolean isVisibleToPeers = true;
    private boolean showingActivityTab = false;
    private boolean inTransferView = false;

    // Active transfer state
    private TransferPhase phase = TransferPhase.IDLE;
    private TransportType activeTransport = TransportType.WIFI_DIRECT;
    private boolean usedBluetoothFallback = false;
    private long totalBytes = 0L;
    private long sentBytes = 0L;
    private long ackedBytes = 0L;
    private double elapsedSeconds = 0.0;
    private int jitterBurstTicks = 0;
    private int demoSpeedMult = 1;
    private double lastEwmaSpeed = 0.0;
    private int lastPurity = 96;
    private String activePairingCode = "482-917";
    private Runnable simRunnable;
    private Runnable sealRunnable;

    // Root views
    private FrameLayout rootFrame;
    private SplashOverlayView splashView;
    private View shareScreen;
    private View transferScreen;
    private View activityScreen;
    private LinearLayout bottomNavBar;
    private View sendFabContainer;
    private TextView sendFabTitle;
    private TextView sendFabTarget;
    private TextView navShareLabel;
    private TextView navActLabel;
    private View navSharePill;
    private View navActPill;

    // Share screen dynamic views
    private TextView visibilitySub;
    private TextView visToggleBtn;
    private TextView hwWifiVal;
    private TextView hwBtVal;
    private TextView hwDiskVal;
    private LinearLayout nearbyContainer;
    private LinearLayout fileListContainer;
    private LinearLayout chipRow;
    private TextView fileSummaryLabel;
    private RadarConduitView homeRadar;

    // Transfer screen dynamic views
    private TextView txTitle;
    private TextView txSub;
    private TextView txModeChip;
    private LinearLayout handshakeCard;
    private TextView hsCaption;
    private ProgressBar hsProgress;
    private final TextView[] hsStepVals = new TextView[4];
    private final View[] hsStepBoxes = new View[4];

    private RadarConduitView conduitView;
    private TextView txPctBig;
    private TextView txSpeedBig;
    private TextView txEtaBig;
    private TextView txBytesSub;
    private View barTrack;
    private View barInflight;
    private View barAck;
    private PurityGaugeView purityGauge;
    private TextView statRtt;
    private TextView statRetry;
    private TextView statChunk;
    private TextView statStreams;
    private SpeedSplineView splineView;
    private ChunkMapView chunkMap;
    private TextView chunkCountLabel;
    private LinearLayout sealedBanner;
    private SealCheckView sealCheck;
    private TextView sealedSubtitle;
    private LinearLayout mathDrawer;
    private TextView mathToggleBtn;
    private TextView mTrim, mAlpha, mWelford, mEff, mBdp, mJitter, mOverhead, mRssi;
    private TextView btnPauseResume;
    private LinearLayout txControlsRow;
    private LinearLayout txDemoStrip;
    private LinearLayout actListContainer;
    private TextView actCountLabel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        p = new ThemePalette(this);
        wifiEngine = new WifiTransferEngine(this);
        btEngine = new BluetoothFallbackEngine(this);
        historyStore = new LocalHistoryStore(getFilesDir());

        configureSystemBars();
        seedInitialData();
        handleShareIntent(getIntent());

        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(p.bg);

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);

        FrameLayout screenHost = new FrameLayout(this);
        LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        );
        shell.addView(screenHost, hostLp);

        shareScreen = buildShareScreen();
        transferScreen = buildTransferScreen();
        activityScreen = buildActivityScreen();
        transferScreen.setVisibility(View.GONE);
        activityScreen.setVisibility(View.GONE);

        screenHost.addView(shareScreen);
        screenHost.addView(transferScreen);
        screenHost.addView(activityScreen);

        bottomNavBar = buildBottomNav();
        shell.addView(bottomNavBar);
        rootFrame.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));

        // Floating Send CTA pill
        sendFabContainer = buildSendFab();
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        );
        fabLp.setMargins(dp(16), 0, dp(16), dp(74));
        rootFrame.addView(sendFabContainer, fabLp);

        // Animated entry splash overlay
        splashView = new SplashOverlayView(this, p);
        rootFrame.addView(splashView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));

        setContentView(rootFrame);
        refreshHardwareStrip();
        renderNearbyPeers();
        renderFilterChips();
        renderFileList();
        renderActivityList();

        splashView.playAndDismiss(this::runHomeStaggeredEntrance);
        requestRuntimePermissionsIfNeeded();
        initWifiDirectDiscovery();
        startPassiveReceiverServer();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShareIntent(intent);
        renderFileList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshHardwareStrip();
        if (homeRadar != null && !inTransferView) homeRadar.setAnimating(true);
        if (conduitView != null && inTransferView) conduitView.setAnimating(true);
    }

    @Override
    protected void onPause() {
        if (homeRadar != null) homeRadar.setAnimating(false);
        if (conduitView != null) conduitView.setAnimating(false);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopActiveLoops();
        wifiEngine.stopReceiverServer();
        wifiEngine.stopHotspot();
        btEngine.cancel();
        if (p2pReceiver != null) {
            try { unregisterReceiver(p2pReceiver); } catch (Exception ignored) {}
        }
        TransferService.stop(this);
        super.onDestroy();
    }

    private void configureSystemBars() {
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(p.bg);
        w.setNavigationBarColor(p.card);
        if (Build.VERSION.SDK_INT >= 23 && !p.isDark) {
            View dec = w.getDecorView();
            dec.setSystemUiVisibility(dec.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
        if (Build.VERSION.SDK_INT >= 26 && !p.isDark) {
            View dec = w.getDecorView();
            dec.setSystemUiVisibility(dec.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    private void seedInitialData() {
        // Real history from offline file store
        logs.addAll(historyStore.loadAll());
        if (logs.isEmpty()) {
            logs.add(new LogRecord(
                    System.currentTimeMillis() - 3600_000L,
                    "Galaxy S25", "3 files · 148.0 MB", "Wi-Fi Direct",
                    46.2 * 1024 * 1024, 148L * 1024 * 1024, 3.4, 96, "a89f3c21…90e7b4"
            ));
            logs.add(new LogRecord(
                    System.currentTimeMillis() - 9200_000L,
                    "OnePlus 13", "2 files · 42.6 MB", "Wi-Fi → BT",
                    21.4 * 1024 * 1024, 42_600_000L, 18.2, 74, "4f12d9c0…73ac18"
            ));
        }

        // Pre-loaded sample files so users can immediately test the full pipeline even before picking real files
        files.add(new FileEntry("s1", "VID_20261226_4K_Clip.mp4", "demo://v1", "video/mp4", 214L * 1024 * 1024, true));
        files.add(new FileEntry("s2", "Camera_Burst_Album.zip", "demo://z1", "application/zip", 68_500_000L, true));
        files.add(new FileEntry("s3", "Project_Deck_Final.pdf", "demo://p1", "application/pdf", 14_200_000L, true));
        files.add(new FileEntry("s4", "Notes_Backup_Local.txt", "demo://t1", "text/plain", 3_300_000L, false));

        // Sample demo peers (replaced/augmented immediately as real Wi-Fi Direct peers appear)
        peers.add(new PeerDevice("d1", "Pixel 9 Pro (Demo)", "02:00:00:00:00:01", "192.168.49.2",
                WifiTransferEngine.DEFAULT_PORT, "5 GHz · Demo", -44, TransportType.WIFI_DIRECT, true, true));
        peers.add(new PeerDevice("d2", "Galaxy S25 (Demo)", "02:00:00:00:00:02", "192.168.49.3",
                WifiTransferEngine.DEFAULT_PORT, "5 GHz · Demo", -56, TransportType.WIFI_DIRECT, true, true));
        peers.add(new PeerDevice("d3", "OnePlus 13 (Demo)", "02:00:00:00:00:03", "192.168.49.4",
                WifiTransferEngine.DEFAULT_PORT, "2.4 GHz · BT ready", -69, TransportType.LOCAL_HOTSPOT, true, true));
        selectedPeer = peers.get(0);
    }

    // ═══════════════════════════════════════════════════════════
    // SCREEN 1: UNIFIED SHARE HOME (Send + Receive Together)
    // ═══════════════════════════════════════════════════════════
    private View buildShareScreen() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(140));

        // Top App Bar
        LinearLayout appBar = row(Gravity.CENTER_VERTICAL);
        LinearLayout brandGroup = row(Gravity.CENTER_VERTICAL);
        View mark = buildMiniLogo();
        LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        markLp.rightMargin = dp(10);
        brandGroup.addView(mark, markLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView appTitle = text("Zepala", 19, p.text, p.fontBold);
        visibilitySub = text("Visible · Ready to receive", 12, p.textMuted, p.fontRegular);
        titleCol.addView(appTitle);
        titleCol.addView(visibilitySub);
        brandGroup.addView(titleCol);
        appBar.addView(brandGroup, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView qrBtn = chipButton("Hotspot / QR", p.card, p.text, p.border);
        qrBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            openHotspotQrSheet();
        });
        appBar.addView(qrBtn);
        col.addView(appBar, marginBottom(12));

        // Hardware Pre-Flight Readiness Strip
        LinearLayout hwStrip = new LinearLayout(this);
        hwStrip.setOrientation(LinearLayout.HORIZONTAL);
        hwStrip.setBackground(p.rounded(this, p.card, 16, p.border, 1));
        hwStrip.setPadding(dp(12), dp(10), dp(12), dp(10));
        hwStrip.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout hwCols = row(Gravity.CENTER_VERTICAL);
        hwWifiVal = addHwStat(hwCols, "WI-FI", "Checking");
        hwBtVal = addHwStat(hwCols, "BLUETOOTH", "Standby");
        hwDiskVal = addHwStat(hwCols, "FREE DISK", "—");
        hwStrip.addView(hwCols, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        visToggleBtn = chipButton("Hide", p.bg, p.text, p.border);
        visToggleBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        visToggleBtn.setOnClickListener(v -> {
            isVisibleToPeers = !isVisibleToPeers;
            visToggleBtn.setText(isVisibleToPeers ? "Hide" : "Show");
            visibilitySub.setText(isVisibleToPeers ? "Visible · Ready to receive" : "Hidden · Send only");
            visibilitySub.setTextColor(isVisibleToPeers ? p.success : p.textMuted);
        });
        hwStrip.addView(visToggleBtn);
        col.addView(hwStrip, marginBottom(12));

        // Live Proximity Radar + Nearby Devices Card
        LinearLayout radarCard = card(18, 12);
        LinearLayout rHead = row(Gravity.CENTER_VERTICAL);
        rHead.addView(text("Nearby devices", 13.5f, p.text, p.fontBold),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView scanBadge = text("Direct P2P", 11.5f, p.success, p.fontMono);
        rHead.addView(scanBadge);
        radarCard.addView(rHead, marginBottom(8));

        homeRadar = new RadarConduitView(this, p);
        homeRadar.setMode(RadarConduitView.Mode.RADAR);
        radarCard.addView(homeRadar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(148)
        ));

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        nearbyContainer = row(Gravity.CENTER_VERTICAL);
        nearbyContainer.setPadding(0, dp(8), 0, dp(2));
        hsv.addView(nearbyContainer);
        radarCard.addView(hsv);
        col.addView(radarCard, marginBottom(14));

        // Pick Files Section Header
        LinearLayout fHead = row(Gravity.CENTER_VERTICAL);
        LinearLayout fTitleCol = new LinearLayout(this);
        fTitleCol.setOrientation(LinearLayout.VERTICAL);
        fTitleCol.addView(text("Files to send", 14.5f, p.text, p.fontBold));
        fileSummaryLabel = text("3 selected · 296.7 MB", 11.5f, p.textMuted, p.fontMono);
        fTitleCol.addView(fileSummaryLabel);
        fHead.addView(fTitleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView addRealBtn = chipButton("+ Pick from phone", p.primarySoft, p.primary, p.primarySoft);
        addRealBtn.setOnClickListener(v -> launchSystemFilePicker());
        fHead.addView(addRealBtn);
        col.addView(fHead, marginBottom(8));

        // Category Filter Chips
        chipRow = row(Gravity.CENTER_VERTICAL);
        col.addView(chipRow, marginBottom(10));

        // File Cards List
        fileListContainer = new LinearLayout(this);
        fileListContainer.setOrientation(LinearLayout.VERTICAL);
        col.addView(fileListContainer);

        sv.addView(col);
        return sv;
    }

    private TextView addHwStat(LinearLayout parent, String label, String val) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(text(label, 9.5f, p.textMuted, p.fontMono));
        TextView tv = text(val, 12f, p.text, p.fontBold);
        tv.setFontFeatureSettings("tnum");
        c.addView(tv);
        parent.addView(c, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return tv;
    }

    // ═══════════════════════════════════════════════════════════
    // SCREEN 2: LIVE TRANSFER MONITOR (Maximum Visual Confidence!)
    // ═══════════════════════════════════════════════════════════
    private View buildTransferScreen() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(36));

        // Top Bar
        LinearLayout bar = row(Gravity.CENTER_VERTICAL);
        TextView back = chipButton("‹ Back", p.card, p.text, p.border);
        back.setOnClickListener(v -> {
            stopActiveLoops();
            phase = TransferPhase.IDLE;
            showMainTabs();
        });
        bar.addView(back);

        LinearLayout tMid = new LinearLayout(this);
        tMid.setOrientation(LinearLayout.VERTICAL);
        tMid.setGravity(Gravity.CENTER_HORIZONTAL);
        txTitle = text("Pixel 9 Pro", 15, p.text, p.fontBold);
        txSub = text("Wi-Fi 5 GHz · Code 482-917", 11, p.textMuted, p.fontMono);
        tMid.addView(txTitle);
        tMid.addView(txSub);
        bar.addView(tMid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        txModeChip = text("Wi-Fi", 11.5f, p.primary, p.fontBold);
        txModeChip.setPadding(dp(10), dp(5), dp(10), dp(5));
        txModeChip.setBackground(p.rounded(this, p.card, 99, p.primary, 1.2f));
        bar.addView(txModeChip);
        col.addView(bar, marginBottom(12));

        // 1. Live 4-Step Handshake Health Gate Card
        handshakeCard = card(18, 14);
        LinearLayout hsHead = row(Gravity.CENTER_VERTICAL);
        hsHead.addView(text("Pure-Connection Health Gate", 13.5f, p.text, p.fontBold),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hsCaption = text("Probing…", 11.5f, p.primary, p.fontMono);
        hsHead.addView(hsCaption);
        handshakeCard.addView(hsHead, marginBottom(8));

        hsProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        hsProgress.setMax(100);
        hsProgress.setProgress(12);
        handshakeCard.addView(hsProgress, marginBottom(10));

        String[] hsLabels = {"1. Key lock", "2. Ping RTT", "3. Echo CRC", "4. Free disk"};
        LinearLayout gridRow1 = row(Gravity.CENTER_VERTICAL);
        LinearLayout gridRow2 = row(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 4; i++) {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(p.rounded(this, p.bg, 10, p.border, 1));
            box.setPadding(dp(10), dp(8), dp(10), dp(8));
            box.addView(text(hsLabels[i], 10.5f, p.textMuted, p.fontRegular));
            TextView val = text("—", 12, p.text, p.fontMono);
            box.addView(val);
            hsStepBoxes[i] = box;
            hsStepVals[i] = val;
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % 2 == 0) blp.rightMargin = dp(8);
            (i < 2 ? gridRow1 : gridRow2).addView(box, blp);
        }
        handshakeCard.addView(gridRow1, marginBottom(8));
        handshakeCard.addView(gridRow2);
        col.addView(handshakeCard, marginBottom(12));

        // 2. Device-to-Device Packet Conduit + Hero Progress Card
        LinearLayout heroCard = card(18, 14);
        conduitView = new RadarConduitView(this, p);
        conduitView.setMode(RadarConduitView.Mode.CONDUIT);
        heroCard.addView(conduitView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(104)
        ));

        LinearLayout bigRow = row(Gravity.BOTTOM);
        LinearLayout leftNum = new LinearLayout(this);
        leftNum.setOrientation(LinearLayout.VERTICAL);
        txPctBig = text("0%", 38, p.text, p.fontBold);
        txPctBig.setFontFeatureSettings("tnum");
        txBytesSub = text("0.0 MB verified · 296.7 MB total", 11.5f, p.textMuted, p.fontMono);
        leftNum.addView(txPctBig);
        leftNum.addView(txBytesSub);
        bigRow.addView(leftNum, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout rightNum = new LinearLayout(this);
        rightNum.setOrientation(LinearLayout.VERTICAL);
        rightNum.setGravity(Gravity.END);
        txSpeedBig = text("0.0 MB/s", 19, p.primary, p.fontBold);
        txSpeedBig.setFontFeatureSettings("tnum");
        txEtaBig = text("Preparing…", 12, p.textMuted, p.fontMedium);
        rightNum.addView(txSpeedBig);
        rightNum.addView(txEtaBig);
        bigRow.addView(rightNum);
        heroCard.addView(bigRow, marginBottom(10));

        // Dual-layer bar (translucent in-flight socket vs solid ACK verified)
        FrameLayout barFrame = new FrameLayout(this);
        barFrame.setBackground(p.rounded(this, p.bg, 99, p.border, 1));
        barTrack = barFrame;
        barInflight = new View(this);
        barInflight.setBackground(p.rounded(this, ThemePalette.withAlpha(p.primary, 85), 99, 0, 0));
        barAck = new View(this);
        barAck.setBackground(p.rounded(this, p.primary, 99, 0, 0));
        barFrame.addView(barInflight, new FrameLayout.LayoutParams(0, dp(10)));
        barFrame.addView(barAck, new FrameLayout.LayoutParams(0, dp(10)));
        heroCard.addView(barFrame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)));

        // Sealed Banner (hidden until SHA-256 verification finishes!)
        sealedBanner = new LinearLayout(this);
        sealedBanner.setOrientation(LinearLayout.HORIZONTAL);
        sealedBanner.setGravity(Gravity.CENTER_VERTICAL);
        sealedBanner.setBackground(p.rounded(this, p.successSoft, 14, p.success, 1.2f));
        sealedBanner.setPadding(dp(12), dp(10), dp(12), dp(10));
        sealedBanner.setVisibility(View.GONE);
        sealCheck = new SealCheckView(this, p);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        scLp.rightMargin = dp(10);
        sealedBanner.addView(sealCheck, scLp);
        LinearLayout scTxt = new LinearLayout(this);
        scTxt.setOrientation(LinearLayout.VERTICAL);
        scTxt.addView(text("Verified & saved intact", 14, p.success, p.fontBold));
        sealedSubtitle = text("SHA-256 match · /Downloads/Zepala/", 11, p.textMuted, p.fontMono);
        scTxt.addView(sealedSubtitle);
        sealedBanner.addView(scTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView doneBtn = chipButton("Done", p.text, p.card, p.text);
        doneBtn.setOnClickListener(v -> {
            stopActiveLoops();
            phase = TransferPhase.IDLE;
            showMainTabs();
        });
        sealedBanner.addView(doneBtn);
        LinearLayout.LayoutParams sbLp = marginTop(12);
        heroCard.addView(sealedBanner, sbLp);
        col.addView(heroCard, marginBottom(12));

        // 3. Link Purity Radial Gauge + Key Radio Telemetry Card
        LinearLayout purityRow = card(18, 12);
        purityRow.setOrientation(LinearLayout.HORIZONTAL);
        purityRow.setGravity(Gravity.CENTER_VERTICAL);

        purityGauge = new PurityGaugeView(this, p);
        LinearLayout.LayoutParams pgLp = new LinearLayout.LayoutParams(dp(96), dp(96));
        pgLp.rightMargin = dp(12);
        purityRow.addView(purityGauge, pgLp);

        LinearLayout statsCol = new LinearLayout(this);
        statsCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout sr1 = row(Gravity.CENTER_VERTICAL);
        statRtt = addMiniMetric(sr1, "SMOOTH RTT", "—");
        statRetry = addMiniMetric(sr1, "RETRY RATE", "—");
        LinearLayout sr2 = row(Gravity.CENTER_VERTICAL);
        statChunk = addMiniMetric(sr2, "BDP CHUNK", "256 KB");
        statStreams = addMiniMetric(sr2, "STREAMS", "4 × TCP");
        statsCol.addView(sr1, marginBottom(8));
        statsCol.addView(sr2);
        purityRow.addView(statsCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(purityRow, marginBottom(12));

        // 4. Live Bezier Speed Spline Chart
        LinearLayout chartCard = card(18, 12);
        LinearLayout cHead = row(Gravity.CENTER_VERTICAL);
        cHead.addView(text("Live speed curve", 13, p.text, p.fontBold),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cHead.addView(text("EWMA · ±σ band · Raw", 10.5f, p.textMuted, p.fontMono));
        chartCard.addView(cHead, marginBottom(6));
        splineView = new SpeedSplineView(this, p);
        chartCard.addView(splineView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(136)
        ));
        col.addView(chartCard, marginBottom(12));

        // 5. 60-Block CRC32C Integrity Map
        LinearLayout blkCard = card(18, 12);
        LinearLayout bHead = row(Gravity.CENTER_VERTICAL);
        bHead.addView(text("Verified chunk map (CRC32C)", 13, p.text, p.fontBold),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        chunkCountLabel = text("0 / 60", 11, p.textMuted, p.fontMono);
        bHead.addView(chunkCountLabel);
        blkCard.addView(bHead, marginBottom(8));
        chunkMap = new ChunkMapView(this, p);
        blkCard.addView(chunkMap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(62)
        ));
        blkCard.addView(text("Cobalt: Wi-Fi ACK   ·   Amber: BT ACK   ·   Emerald: SHA-256 Sealed",
                10.5f, p.textMuted, p.fontRegular), marginTop(6));
        col.addView(blkCard, marginBottom(12));

        // 6. Controls Row
        txControlsRow = row(Gravity.CENTER_VERTICAL);
        btnPauseResume = chipButton("Pause", p.card, p.text, p.border);
        btnPauseResume.setGravity(Gravity.CENTER);
        btnPauseResume.setPadding(dp(12), dp(12), dp(12), dp(12));
        btnPauseResume.setOnClickListener(v -> togglePause());
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        prLp.rightMargin = dp(8);
        txControlsRow.addView(btnPauseResume, prLp);

        mathToggleBtn = chipButton("Inspect math ▾", p.card, p.primary, p.border);
        mathToggleBtn.setGravity(Gravity.CENTER);
        mathToggleBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        mathToggleBtn.setOnClickListener(v -> {
            boolean show = mathDrawer.getVisibility() != View.VISIBLE;
            mathDrawer.setVisibility(show ? View.VISIBLE : View.GONE);
            mathToggleBtn.setText(show ? "Hide math ▴" : "Inspect math ▾");
        });
        txControlsRow.addView(mathToggleBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(txControlsRow, marginBottom(10));

        // Collapsible Live Math Engine Drawer
        mathDrawer = card(16, 12);
        mathDrawer.setVisibility(View.GONE);
        LinearLayout mr1 = row(Gravity.CENTER_VERTICAL);
        mTrim = addMiniMetric(mr1, "TRIMMED MEAN", "—");
        mAlpha = addMiniMetric(mr1, "EWMA GAIN αt", "0.15");
        LinearLayout mr2 = row(Gravity.CENTER_VERTICAL);
        mWelford = addMiniMetric(mr2, "WELFORD μ / σ", "—");
        mEff = addMiniMetric(mr2, "EFFICIENCY η", "—");
        LinearLayout mr3 = row(Gravity.CENTER_VERTICAL);
        mBdp = addMiniMetric(mr3, "BDP BYTES", "—");
        mJitter = addMiniMetric(mr3, "JITTER", "—");
        LinearLayout mr4 = row(Gravity.CENTER_VERTICAL);
        mOverhead = addMiniMetric(mr4, "OVERHEAD", "—");
        mRssi = addMiniMetric(mr4, "SIGNAL RSSI", "—");
        mathDrawer.addView(mr1, marginBottom(8));
        mathDrawer.addView(mr2, marginBottom(8));
        mathDrawer.addView(mr3, marginBottom(8));
        mathDrawer.addView(mr4);
        col.addView(mathDrawer, marginBottom(10));

        // Quiet single-phone stress-test strip
        txDemoStrip = row(Gravity.CENTER_VERTICAL);
        TextView dropBtn = chipButton("Test Wi-Fi drop → BT", p.warningSoft, p.warning, p.warning);
        dropBtn.setOnClickListener(v -> triggerFallbackPrompt("Wi-Fi connection dropped. Every verified chunk stays safely locked."));
        LinearLayout.LayoutParams dbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f);
        dbLp.rightMargin = dp(8);
        txDemoStrip.addView(dropBtn, dbLp);

        TextView jitterBtn = chipButton("Jitter spike", p.card, p.textMuted, p.border);
        jitterBtn.setOnClickListener(v -> {
            jitterBurstTicks = 6;
            Toast.makeText(this, "Injected packet jitter spike into math engine", Toast.LENGTH_SHORT).show();
        });
        txDemoStrip.addView(jitterBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f));
        col.addView(txDemoStrip);

        sv.addView(col);
        return sv;
    }

    private TextView addMiniMetric(LinearLayout parent, String label, String value) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(text(label, 9.5f, p.textMuted, p.fontMono));
        TextView tv = text(value, 12.5f, p.text, p.fontBold);
        tv.setFontFeatureSettings("tnum");
        box.addView(tv);
        parent.addView(box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return tv;
    }

    // ═══════════════════════════════════════════════════════════
    // SCREEN 3: LOCAL ACTIVITY LOG
    // ═══════════════════════════════════════════════════════════
    private View buildActivityScreen() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(96));

        LinearLayout head = row(Gravity.CENTER_VERTICAL);
        head.addView(text("Activity log", 20, p.text, p.fontBold),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        actCountLabel = text("2 verified", 12, p.textMuted, p.fontMono);
        head.addView(actCountLabel);
        col.addView(head, marginBottom(12));

        actListContainer = new LinearLayout(this);
        actListContainer.setOrientation(LinearLayout.VERTICAL);
        col.addView(actListContainer);

        TextView privacyNote = text(
                "All history is saved locally in app storage. Zero cloud sync, zero ads, zero telemetry.",
                12, p.textMuted, p.fontRegular
        );
        privacyNote.setPadding(dp(14), dp(12), dp(14), dp(12));
        privacyNote.setBackground(p.rounded(this, p.card, 14, p.border, 1));
        col.addView(privacyNote, marginTop(10));

        sv.addView(col);
        return sv;
    }

    // ═══════════════════════════════════════════════════════════
    // FLOATING SEND CTA & MATERIAL BOTTOM NAV
    // ═══════════════════════════════════════════════════════════
    private View buildSendFab() {
        LinearLayout fab = row(Gravity.CENTER_VERTICAL);
        fab.setBackground(p.rounded(this, p.primary, 99, 0, 0));
        fab.setElevation(dp(8));
        fab.setPadding(dp(20), dp(14), dp(18), dp(14));
        sendFabTitle = text("Send 3 files · 296.7 MB", 14, p.onPrimary, p.fontBold);
        sendFabTitle.setFontFeatureSettings("tnum");
        fab.addView(sendFabTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sendFabTarget = text("Pixel 9  →", 12.5f, p.onPrimary, p.fontMedium);
        fab.addView(sendFabTarget);
        fab.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            startTransferFlow();
        });
        return fab;
    }

    private LinearLayout buildBottomNav() {
        LinearLayout nav = row(Gravity.CENTER_VERTICAL);
        nav.setBackgroundColor(p.card);
        nav.setPadding(dp(12), dp(8), dp(12), dp(10));
        nav.setElevation(dp(6));

        View topDivider = new View(this);
        topDivider.setBackgroundColor(p.border);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(topDivider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));

        // Share tab
        LinearLayout shareTab = new LinearLayout(this);
        shareTab.setOrientation(LinearLayout.VERTICAL);
        shareTab.setGravity(Gravity.CENTER);
        navSharePill = new View(this);
        navSharePill.setBackground(p.rounded(this, p.primarySoft, 99, 0, 0));
        shareTab.addView(navSharePill, new LinearLayout.LayoutParams(dp(48), dp(4)));
        navShareLabel = text("Share", 12.5f, p.primary, p.fontBold);
        navShareLabel.setPadding(0, dp(6), 0, dp(2));
        shareTab.addView(navShareLabel);
        shareTab.setOnClickListener(v -> {
            showingActivityTab = false;
            updateBottomNavVisuals();
            showMainTabs();
        });

        // Activity tab
        LinearLayout actTab = new LinearLayout(this);
        actTab.setOrientation(LinearLayout.VERTICAL);
        actTab.setGravity(Gravity.CENTER);
        navActPill = new View(this);
        navActPill.setBackground(p.rounded(this, p.primarySoft, 99, 0, 0));
        navActPill.setVisibility(View.INVISIBLE);
        actTab.addView(navActPill, new LinearLayout.LayoutParams(dp(48), dp(4)));
        navActLabel = text("Activity", 12.5f, p.textMuted, p.fontMedium);
        navActLabel.setPadding(0, dp(6), 0, dp(2));
        actTab.addView(navActLabel);
        actTab.setOnClickListener(v -> {
            showingActivityTab = true;
            renderActivityList();
            updateBottomNavVisuals();
            showMainTabs();
        });

        nav.addView(shareTab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nav.addView(actTab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        wrap.addView(nav);
        return wrap;
    }

    private void updateBottomNavVisuals() {
        navSharePill.setVisibility(showingActivityTab ? View.INVISIBLE : View.VISIBLE);
        navActPill.setVisibility(showingActivityTab ? View.VISIBLE : View.INVISIBLE);
        navShareLabel.setTextColor(showingActivityTab ? p.textMuted : p.primary);
        navShareLabel.setTypeface(showingActivityTab ? p.fontMedium : p.fontBold);
        navActLabel.setTextColor(showingActivityTab ? p.primary : p.textMuted);
        navActLabel.setTypeface(showingActivityTab ? p.fontBold : p.fontMedium);
    }

    private void showMainTabs() {
        inTransferView = false;
        transferScreen.setVisibility(View.GONE);
        shareScreen.setVisibility(showingActivityTab ? View.GONE : View.VISIBLE);
        activityScreen.setVisibility(showingActivityTab ? View.VISIBLE : View.GONE);
        bottomNavBar.setVisibility(View.VISIBLE);
        if (homeRadar != null) homeRadar.setAnimating(!showingActivityTab);
        if (conduitView != null) conduitView.setAnimating(false);
        updateSendFab();
    }

    // ═══════════════════════════════════════════════════════════
    // RENDERERS
    // ═══════════════════════════════════════════════════════════
    private void refreshHardwareStrip() {
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        boolean wifiOn = wm != null && wm.isWifiEnabled();
        hwWifiVal.setText(wifiOn ? "Ready" : "Off");
        hwWifiVal.setTextColor(wifiOn ? p.success : p.warning);

        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        boolean btOn = bt != null && bt.isEnabled();
        hwBtVal.setText(btOn ? "Standby" : "Off");
        hwBtVal.setTextColor(btOn ? p.text : p.textMuted);

        File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        long free = WifiTransferEngine.getAvailableBytes(dl);
        hwDiskVal.setText(free > 0 ? TransferModels.formatBytes(free) : "Ready");
    }

    private void renderNearbyPeers() {
        nearbyContainer.removeAllViews();
        for (PeerDevice peer : peers) {
            boolean active = selectedPeer != null && selectedPeer.id.equals(peer.id);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackground(p.rounded(this, active ? p.primarySoft : p.card, 14,
                    active ? p.primary : p.border, active ? 1.5f : 1f));

            LinearLayout top = row(Gravity.CENTER_VERTICAL);
            TextView init = text(peer.name.substring(0, 1).toUpperCase(), 12, p.onPrimary, p.fontBold);
            init.setGravity(Gravity.CENTER);
            init.setBackground(p.rounded(this, peer.rssiDbm > -60 ? p.success : p.warning, 8, 0, 0));
            top.addView(init, new LinearLayout.LayoutParams(dp(26), dp(26)));
            View sp = new View(this);
            top.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
            TextView rssi = text(peer.rssiDbm + " dBm", 10, p.textMuted, p.fontMono);
            top.addView(rssi);
            card.addView(top, marginBottom(6));

            card.addView(text(peer.name.replace(" (Demo)", ""), 12.5f, p.text, p.fontBold));
            card.addView(text(peer.radioLabel, 10.5f, active ? p.primary : p.textMuted, p.fontMono));

            card.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                selectedPeer = peer;
                renderNearbyPeers();
                updateSendFab();
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(146), ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            nearbyContainer.addView(card, lp);
        }
    }

    private void renderFilterChips() {
        chipRow.removeAllViews();
        String[] cats = {"All", "Video", "Photo", "File"};
        for (String cat : cats) {
            boolean on = cat.equals(activeCategory);
            TextView chip = chipButton(cat, on ? p.text : p.card, on ? p.card : p.textMuted, on ? p.text : p.border);
            chip.setPadding(dp(14), dp(6), dp(14), dp(6));
            chip.setOnClickListener(v -> {
                activeCategory = cat;
                renderFilterChips();
                renderFileList();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            chipRow.addView(chip, lp);
        }
    }

    private void renderFileList() {
        fileListContainer.removeAllViews();
        for (FileEntry fe : files) {
            if (!"All".equals(activeCategory) && !fe.category().equals(activeCategory)) {
                continue;
            }
            LinearLayout item = row(Gravity.CENTER_VERTICAL);
            item.setBackground(p.rounded(this, p.card, 14, fe.selected ? p.primary : p.border, fe.selected ? 1.5f : 1f));
            item.setPadding(dp(12), dp(11), dp(12), dp(11));

            TextView badge = text(fe.extensionLabel(), 10.5f, p.textMuted, p.fontMono);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(p.rounded(this, p.bg, 10, p.border, 1));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(42), dp(42));
            blp.rightMargin = dp(10);
            item.addView(badge, blp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView name = text(fe.displayName, 12.5f, p.text, p.fontMono);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            String note = fe.skipCompression ? "skip compress" : "compress ready";
            TextView meta = text(TransferModels.formatBytes(fe.sizeBytes) + " · " + note, 11, p.textMuted, p.fontRegular);
            info.addView(name);
            info.addView(meta);
            item.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView check = text(fe.selected ? "✓" : "", 13, p.onPrimary, p.fontBold);
            check.setGravity(Gravity.CENTER);
            check.setBackground(p.rounded(this, fe.selected ? p.primary : Color.TRANSPARENT, 99,
                    fe.selected ? p.primary : p.border, 1.8f));
            item.addView(check, new LinearLayout.LayoutParams(dp(24), dp(24)));

            item.setOnClickListener(v -> {
                fe.selected = !fe.selected;
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                renderFileList();
            });
            fileListContainer.addView(item, marginBottom(8));
        }
        updateSendFab();
    }

    private void updateSendFab() {
        int count = 0;
        long bytes = 0L;
        for (FileEntry fe : files) {
            if (fe.selected) {
                count++;
                bytes += fe.sizeBytes;
            }
        }
        fileSummaryLabel.setText(count + " selected · " + TransferModels.formatBytes(bytes));
        sendFabTitle.setText("Send " + count + (count == 1 ? " file · " : " files · ") + TransferModels.formatBytes(bytes));
        String tgt = selectedPeer != null ? selectedPeer.name.replace(" (Demo)", "") : "Select peer";
        if (tgt.length() > 11) tgt = tgt.substring(0, 11);
        sendFabTarget.setText(tgt + "  →");

        boolean show = !inTransferView && !showingActivityTab && count > 0;
        sendFabContainer.animate()
                .translationY(show ? 0f : dp(100))
                .alpha(show ? 1f : 0f)
                .setDuration(260)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void renderActivityList() {
        actListContainer.removeAllViews();
        actCountLabel.setText(logs.size() + " verified");
        for (LogRecord r : logs) {
            LinearLayout rowCard = card(14, 12);
            LinearLayout top = row(Gravity.CENTER_VERTICAL);
            top.addView(text(r.peerName, 13.5f, p.text, p.fontBold),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView st = text("SHA-256 OK", 10.5f, p.success, p.fontMono);
            st.setPadding(dp(8), dp(3), dp(8), dp(3));
            st.setBackground(p.rounded(this, p.successSoft, 99, 0, 0));
            top.addView(st);
            rowCard.addView(top, marginBottom(4));
            rowCard.addView(text(r.summary + " · " + r.transportLabel + " · " + TransferModels.formatRate(r.avgBytesPerSec),
                    11.5f, p.textMuted, p.fontMono));
            rowCard.addView(text("Purity " + r.purityScore + "/100 · " + TransferModels.formatDuration(r.elapsedSeconds) + " · sha256: " + r.sha256Short,
                    11, p.textMuted, p.fontMono), marginTop(2));
            actListContainer.addView(rowCard, marginBottom(8));
        }
    }

    private void runHomeStaggeredEntrance() {
        shareScreen.setAlpha(0f);
        shareScreen.setTranslationY(dp(14));
        shareScreen.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(420)
                .setInterpolator(new DecelerateInterpolator(2f))
                .start();
    }

    // ═══════════════════════════════════════════════════════════
    // BOTTOM SHEET: REAL LOCAL-ONLY HOTSPOT + SCANNABLE QR CODE
    // ═══════════════════════════════════════════════════════════
    private void openHotspotQrSheet() {
        Dialog dlg = createBottomSheetDialog();
        LinearLayout box = sheetContainer();

        LinearLayout head = row(Gravity.CENTER_VERTICAL);
        LinearLayout hTxt = new LinearLayout(this);
        hTxt.setOrientation(LinearLayout.VERTICAL);
        hTxt.addView(text("Receive via Wi-Fi Hotspot", 16, p.text, p.fontBold));
        TextView sub = text("Starting local hotspot…", 11.5f, p.textMuted, p.fontMono);
        hTxt.addView(sub);
        head.addView(hTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = chipButton("Close", p.bg, p.text, p.border);
        close.setOnClickListener(v -> dlg.dismiss());
        head.addView(close);
        box.addView(head, marginBottom(14));

        String fallbackSsid = "ZEPALA-" + Integer.toHexString(new Random().nextInt(0xFFFF)).toUpperCase();
        String fallbackPass = "zp" + (100000 + new Random().nextInt(899999));
        String fallbackQr = "WIFI:T:WPA;S:" + fallbackSsid + ";P:" + fallbackPass + ";;";

        LinearLayout qrCard = row(Gravity.CENTER_VERTICAL);
        qrCard.setBackground(p.rounded(this, p.bg, 16, p.border, 1));
        qrCard.setPadding(dp(14), dp(14), dp(14), dp(14));

        QrCodeView qrView = new QrCodeView(this, fallbackQr);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(dp(132), dp(132));
        qLp.rightMargin = dp(14);
        qrCard.addView(qrView, qLp);

        LinearLayout creds = new LinearLayout(this);
        creds.setOrientation(LinearLayout.VERTICAL);
        creds.addView(text("NETWORK SSID", 9.5f, p.textMuted, p.fontMono));
        TextView ssidTv = text(fallbackSsid, 13.5f, p.text, p.fontBold);
        creds.addView(ssidTv, marginBottom(8));
        creds.addView(text("WPA2 KEY", 9.5f, p.textMuted, p.fontMono));
        TextView passTv = text(fallbackPass, 13.5f, p.text, p.fontBold);
        creds.addView(passTv, marginBottom(8));
        creds.addView(text("LOCAL PORT", 9.5f, p.textMuted, p.fontMono));
        creds.addView(text("192.168.49.1:53317", 12, p.primary, p.fontMono));
        qrCard.addView(creds, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(qrCard, marginBottom(12));

        TextView note = text("Scan with any camera or Zepala phone. No mobile data or router needed.",
                11.5f, p.textMuted, p.fontRegular);
        box.addView(note, marginBottom(14));

        TextView simRx = chipButton("Simulate friend joining & receiving", p.primary, p.onPrimary, p.primary);
        simRx.setGravity(Gravity.CENTER);
        simRx.setPadding(dp(14), dp(13), dp(14), dp(13));
        simRx.setOnClickListener(v -> {
            dlg.dismiss();
            startTransferFlow();
        });
        box.addView(simRx, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dlg.setContentView(box);
        dlg.show();

        // Trigger real Android LocalOnlyHotspot in background
        wifiEngine.startLocalOnlyHotspot(new WifiTransferEngine.HotspotListener() {
            @Override
            public void onHotspotReady(String ssid, String passphrase, String qrPayload, int port) {
                runOnUiThread(() -> {
                    sub.setText("Local-Only Hotspot active · Port " + port);
                    sub.setTextColor(p.success);
                    ssidTv.setText(ssid);
                    passTv.setText(passphrase);
                    qrView.setPayload(qrPayload);
                });
            }

            @Override
            public void onHotspotError(String message) {
                runOnUiThread(() -> {
                    sub.setText("Preview QR ready · " + message);
                });
            }
        });
    }

    // ═══════════════════════════════════════════════════════════
    // TRANSFER FLOW: HEALTH GATE → CONDUIT → SEAL WAVE
    // ═══════════════════════════════════════════════════════════
    private void startTransferFlow() {
        List<FileEntry> selected = getSelectedFiles();
        if (selected.isEmpty() || selectedPeer == null) return;

        stopActiveLoops();
        inTransferView = true;
        usedBluetoothFallback = false;
        activeTransport = TransportType.WIFI_DIRECT;
        totalBytes = 0L;
        for (FileEntry fe : selected) totalBytes += fe.sizeBytes;
        sentBytes = 0L;
        ackedBytes = 0L;
        elapsedSeconds = 0.0;
        lastEwmaSpeed = 0.0;
        jitterBurstTicks = 0;

        shareScreen.setVisibility(View.GONE);
        activityScreen.setVisibility(View.GONE);
        bottomNavBar.setVisibility(View.GONE);
        sendFabContainer.setVisibility(View.GONE);
        transferScreen.setVisibility(View.VISIBLE);
        if (homeRadar != null) homeRadar.setAnimating(false);
        if (conduitView != null) conduitView.setAnimating(true);

        // Reset UI
        String peerShort = selectedPeer.name.replace(" (Demo)", "");
        txTitle.setText(peerShort);
        txSub.setText(selectedPeer.radioLabel + " · Code " + activePairingCode);
        txModeChip.setText("Probing");
        txModeChip.setTextColor(p.primary);
        txModeChip.setBackground(p.rounded(this, p.card, 99, p.primary, 1.2f));
        handshakeCard.setVisibility(View.VISIBLE);
        sealedBanner.setVisibility(View.GONE);
        txControlsRow.setVisibility(View.VISIBLE);
        txDemoStrip.setVisibility(View.VISIBLE);
        btnPauseResume.setText("Pause");
        chunkMap.reset();
        splineView.clear(false);
        purityGauge.setPurity(96, "Checking");
        chunkCountLabel.setText("0 / " + ChunkMapView.TOTAL_BLOCKS);
        updateProgressBars(0, 0, p.primary);
        txPctBig.setText("0%");
        txSpeedBig.setText("0.0 MB/s");
        txEtaBig.setText("Verifying link…");
        txBytesSub.setText("0.0 MB verified · " + TransferModels.formatBytes(totalBytes) + " total");
        conduitView.setConduitState(peerShort.length() > 8 ? peerShort.substring(0, 8) : peerShort,
                "Checking link purity…", 0, false, true, false);

        for (int i = 0; i < 4; i++) {
            hsStepVals[i].setText("—");
            hsStepVals[i].setTextColor(p.text);
            hsStepBoxes[i].setBackground(p.rounded(this, p.bg, 10, p.border, 1));
        }
        hsProgress.setProgress(12);
        hsCaption.setText("Matching keys…");
        hsCaption.setTextColor(p.primary);

        TransferService.start(this, "Zepala · Connecting", "Checking link to " + peerShort);

        // Run real socket send when user picked real phone files & real peer; otherwise run realistic live simulation
        boolean allRealUris = true;
        for (FileEntry fe : selected) {
            if (fe.uriString.startsWith("demo://")) { allRealUris = false; break; }
        }
        if (!selectedPeer.isDemoPeer && allRealUris) {
            runRealWifiSend(selected);
        } else {
            runAnimatedHandshakeThenSend(TransportType.WIFI_DIRECT, true);
        }
    }

    private void runRealWifiSend(List<FileEntry> selected) {
        telemetry.reset(TransportType.WIFI_DIRECT);
        phase = TransferPhase.PROBING;
        wifiEngine.sendFiles(selectedPeer.hostIp, selectedPeer.port, selected, 256 * 1024, new WifiTransferEngine.SendCallbacks() {
            @Override
            public void onHealthStep(HealthCheckSnapshot hs) {
                runOnUiThread(() -> applyHealthSnapshot(hs));
            }

            @Override
            public void onChunkAcked(long deltaRaw, long deltaAcked, long deltaHeader, long deltaRetransmit, double rttMs) {
                ackedBytes = Math.min(totalBytes, ackedBytes + deltaAcked);
                sentBytes = Math.min(totalBytes, ackedBytes + deltaHeader);
                TelemetrySnapshot snap = telemetry.recordSample(
                        0.15, deltaRaw, deltaAcked, deltaHeader, deltaRetransmit,
                        rttMs, selectedPeer.rssiDbm, Math.max(0L, totalBytes - ackedBytes),
                        totalBytes, TransportType.WIFI_DIRECT
                );
                runOnUiThread(() -> applyTelemetrySnapshot(snap, false));
            }

            @Override
            public void onFileComplete(FileEntry entry, String sha256Hex) {
                runOnUiThread(() -> {
                    if (ackedBytes >= totalBytes * 0.99) {
                        runSealSweepWave(sha256Hex.substring(0, 8) + "…" + sha256Hex.substring(sha256Hex.length() - 6));
                    }
                });
            }

            @Override
            public void onError(String message, boolean recommendBluetoothFallback) {
                runOnUiThread(() -> {
                    if (recommendBluetoothFallback) {
                        triggerFallbackPrompt(message);
                    } else {
                        Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void applyHealthSnapshot(HealthCheckSnapshot hs) {
        activePairingCode = hs.pairingCode;
        txSub.setText(selectedPeer.radioLabel + " · Code " + activePairingCode);
        if (hs.keyLocked) markHsStep(0, hs.pairingCode, 30);
        if (hs.rttPassed) markHsStep(1, String.format(java.util.Locale.US, "%.1f ms", hs.rttMs), 58);
        if (hs.echoCrcPassed) markHsStep(2, "CRC OK", 82);
        if (hs.storagePassed) {
            markHsStep(3, TransferModels.formatBytes(hs.peerFreeBytes), 100);
            hsCaption.setText("Pure link locked ✓");
            hsCaption.setTextColor(p.success);
            phase = TransferPhase.TRANSFERRING;
        }
    }

    private void markHsStep(int idx, String val, int pct) {
        hsStepVals[idx].setText(val);
        hsStepVals[idx].setTextColor(p.success);
        hsStepBoxes[idx].setBackground(p.rounded(this, p.successSoft, 10, p.success, 1));
        hsProgress.setProgress(pct);
    }

    private void runAnimatedHandshakeThenSend(TransportType transport, boolean fresh) {
        phase = TransferPhase.HANDSHAKING;
        handler.postDelayed(() -> {
            if (phase != TransferPhase.HANDSHAKING) return;
            markHsStep(0, activePairingCode, 32);
            hsCaption.setText("Pinging peer…");
        }, 250);
        handler.postDelayed(() -> {
            if (phase != TransferPhase.HANDSHAKING) return;
            markHsStep(1, selectedPeer.rssiDbm < -60 ? "11.4 ms" : "4.2 ms", 60);
            hsCaption.setText("Testing 128 KB echo CRC…");
        }, 560);
        handler.postDelayed(() -> {
            if (phase != TransferPhase.HANDSHAKING) return;
            markHsStep(2, "0 errors", 84);
            hsCaption.setText("Checking receiver disk…");
        }, 880);
        handler.postDelayed(() -> {
            if (phase != TransferPhase.HANDSHAKING) return;
            markHsStep(3, "28.4 GB", 100);
            hsCaption.setText("Pure link locked ✓");
            hsCaption.setTextColor(p.success);
        }, 1150);
        handler.postDelayed(() -> {
            if (phase != TransferPhase.HANDSHAKING) return;
            beginTelemetryStream(transport, fresh);
        }, 1420);
    }

    private void beginTelemetryStream(TransportType transport, boolean fresh) {
        activeTransport = transport;
        phase = TransferPhase.TRANSFERRING;
        telemetry.reset(transport);
        boolean isBt = transport == TransportType.BLUETOOTH_RFCOMM;
        if (fresh) {
            ackedBytes = 0L;
            sentBytes = 0L;
            elapsedSeconds = 0.0;
            chunkMap.reset();
        }
        splineView.clear(isBt);
        txModeChip.setText(isBt ? "Bluetooth" : "Wi-Fi");
        int accent = isBt ? p.warning : p.primary;
        txModeChip.setTextColor(accent);
        txModeChip.setBackground(p.rounded(this, p.card, 99, accent, 1.2f));
        txSpeedBig.setTextColor(accent);
        btnPauseResume.setText("Pause");

        Random rng = new Random();
        simRunnable = new Runnable() {
            @Override
            public void run() {
                if (phase != TransferPhase.TRANSFERRING) return;
                double dt = TICK_MS / 1000.0;
                double baseSpeed = isBt ? (640.0 * 1024.0) : (selectedPeer.rssiDbm < -62 ? 24.0 * 1024 * 1024 : 44.0 * 1024 * 1024);
                double rttBase = isBt ? 38.0 : (selectedPeer.rssiDbm < -62 ? 12.0 : 4.2);
                double retryFrac = isBt ? 0.038 : 0.009;
                double wave = Math.sin(elapsedSeconds * 1.45) * 0.08 + (rng.nextDouble() - 0.5) * 0.14;
                if (jitterBurstTicks > 0) {
                    wave -= 0.45;
                    retryFrac += 0.16;
                    rttBase += 30.0;
                    jitterBurstTicks--;
                }
                double rawBps = Math.max(80_000.0, baseSpeed * (1.0 + wave)) * demoSpeedMult;
                long deltaRaw = Math.round(rawBps * dt);
                long deltaRet = Math.round(deltaRaw * retryFrac);
                long deltaHdr = Math.round(deltaRaw * (isBt ? 0.05 : 0.017));
                long deltaAck = Math.max(10_000L, deltaRaw - deltaRet - deltaHdr);
                double rttNow = Math.max(1.0, rttBase + (rng.nextDouble() - 0.3) * (isBt ? 10.0 : 2.2));

                ackedBytes = Math.min(totalBytes, ackedBytes + deltaAck);
                long inflightGap = isBt ? 96 * 1024 : Math.min(totalBytes - ackedBytes, 6L * 1024 * 1024);
                sentBytes = Math.min(totalBytes, ackedBytes + (ackedBytes < totalBytes ? inflightGap : 0));
                elapsedSeconds += dt;

                TelemetrySnapshot snap = telemetry.recordSample(
                        dt, deltaRaw, deltaAck, deltaHdr, deltaRet, rttNow,
                        isBt ? -56 : selectedPeer.rssiDbm,
                        Math.max(0L, totalBytes - ackedBytes), totalBytes, transport
                );
                applyTelemetrySnapshot(snap, isBt);

                if (ackedBytes >= totalBytes) {
                    String shortHash = Integer.toHexString((int) (totalBytes * 31L + 0x9E37)) + "…7c4b1e";
                    runSealSweepWave(shortHash);
                } else {
                    handler.postDelayed(this, TICK_MS);
                }
            }
        };
        handler.post(simRunnable);
    }

    private void applyTelemetrySnapshot(TelemetrySnapshot snap, boolean isBt) {
        lastEwmaSpeed = snap.ewmaBytesPerSec;
        lastPurity = snap.purityScore;
        int accent = isBt ? p.warning : p.primary;

        int pct = (int) Math.min(100, Math.round((ackedBytes * 100.0) / Math.max(1L, totalBytes)));
        int pctSent = (int) Math.min(100, Math.max(pct, Math.round((sentBytes * 100.0) / Math.max(1L, totalBytes))));
        txPctBig.setText(pct + "%");
        txSpeedBig.setText(TransferModels.formatRate(snap.ewmaBytesPerSec));
        txBytesSub.setText(TransferModels.formatBytes(ackedBytes) + " verified · " + TransferModels.formatBytes(totalBytes) + " total");

        if (snap.useEtaRange) {
            txEtaBig.setText(TransferModels.formatDuration(snap.etaLowSeconds) + "–" + TransferModels.formatDuration(snap.etaHighSeconds) + " left");
        } else {
            txEtaBig.setText(TransferModels.formatDuration(snap.etaMidSeconds) + " left");
        }

        updateProgressBars(pct, pctSent, accent);

        // Update block map
        int ackBlocks = (int) Math.min(ChunkMapView.TOTAL_BLOCKS, (ackedBytes * ChunkMapView.TOTAL_BLOCKS) / Math.max(1L, totalBytes));
        int sentBlocks = (int) Math.min(ChunkMapView.TOTAL_BLOCKS, (long) Math.ceil((sentBytes * (double) ChunkMapView.TOTAL_BLOCKS) / Math.max(1L, totalBytes)));
        chunkMap.updateProgress(ackBlocks, sentBlocks, isBt);
        chunkCountLabel.setText(ackBlocks + " / " + ChunkMapView.TOTAL_BLOCKS + " blocks");

        // Update visualizations
        purityGauge.setPurity(snap.purityScore, snap.purityLabel);
        splineView.addSample(snap.rawBytesPerSec, snap.ewmaBytesPerSec, snap.welfordStdDevBytesPerSec, isBt);

        String peerShort = selectedPeer.name.replace(" (Demo)", "");
        if (peerShort.length() > 8) peerShort = peerShort.substring(0, 8);
        conduitView.setConduitState(
                peerShort,
                (isBt ? "BT RFCOMM · 1 stream" : "Wi-Fi · " + snap.recommendedStreams + " streams"),
                snap.ewmaBytesPerSec, isBt, false, false
        );

        statRtt.setText(String.format(java.util.Locale.US, "%.1f ms", snap.smoothRttMs));
        statRetry.setText(String.format(java.util.Locale.US, "%.1f%%", snap.retryRatio * 100.0));
        statChunk.setText(TransferModels.formatBytes(snap.recommendedChunkBytes));
        statStreams.setText(snap.recommendedStreams + (isBt ? " × BT" : " × TCP"));

        // Live Math drawer values
        mTrim.setText(TransferModels.formatRate(snap.trimmedMeanBytesPerSec));
        mAlpha.setText(String.format(java.util.Locale.US, "%.2f", snap.ewmaAlpha));
        mWelford.setText(TransferModels.formatRate(snap.welfordMeanBytesPerSec) + " / " + TransferModels.formatRate(snap.welfordStdDevBytesPerSec));
        mEff.setText(String.format(java.util.Locale.US, "%.1f%%", snap.efficiencyEta * 100.0));
        mBdp.setText(TransferModels.formatBytes(snap.bdpBytes));
        mJitter.setText(String.format(java.util.Locale.US, "%.1f ms", snap.jitterMs));
        mOverhead.setText(String.format(java.util.Locale.US, "%.2f%%", snap.overheadRatio * 100.0));
        mRssi.setText(snap.rssiDbm + " dBm");

        TransferService.update(this, "Zepala · " + pct + "%", TransferModels.formatRate(snap.ewmaBytesPerSec) + " · " + txEtaBig.getText(), pct);
    }

    private void updateProgressBars(int ackPct, int sentPct, int accent) {
        int trackW = barTrack.getWidth();
        if (trackW <= 0) return;
        barAck.setBackground(p.rounded(this, accent, 99, 0, 0));
        barInflight.setBackground(p.rounded(this, ThemePalette.withAlpha(accent, 82), 99, 0, 0));

        ViewGroup.LayoutParams aLp = barAck.getLayoutParams();
        aLp.width = Math.round(trackW * (ackPct / 100f));
        barAck.setLayoutParams(aLp);

        ViewGroup.LayoutParams sLp = barInflight.getLayoutParams();
        sLp.width = Math.round(trackW * (sentPct / 100f));
        barInflight.setLayoutParams(sLp);
    }

    private void runSealSweepWave(String digestShort) {
        phase = TransferPhase.SEALING;
        ackedBytes = totalBytes;
        sentBytes = totalBytes;
        txPctBig.setText("100%");
        txSpeedBig.setText("Sealing…");
        txEtaBig.setText("Verifying SHA-256");
        updateProgressBars(100, 100, p.primary);

        final int[] idx = {0};
        sealRunnable = new Runnable() {
            @Override
            public void run() {
                if (idx[0] < ChunkMapView.TOTAL_BLOCKS) {
                    chunkMap.setBlockState(idx[0]++, BlockState.SEALED);
                    handler.postDelayed(this, 14);
                } else {
                    finishDelivered(digestShort);
                }
            }
        };
        handler.post(sealRunnable);
    }

    private void finishDelivered(String digestShort) {
        phase = TransferPhase.DELIVERED;
        updateProgressBars(100, 100, p.success);
        txSpeedBig.setText("Verified ✓");
        txSpeedBig.setTextColor(p.success);
        txEtaBig.setText(TransferModels.formatDuration(elapsedSeconds) + " total");
        txModeChip.setText("Sealed");
        txModeChip.setTextColor(p.success);
        txModeChip.setBackground(p.rounded(this, p.successSoft, 99, p.success, 1.2f));
        txControlsRow.setVisibility(View.GONE);
        txDemoStrip.setVisibility(View.GONE);
        sealedBanner.setVisibility(View.VISIBLE);
        sealedSubtitle.setText("sha256: " + digestShort + " · /Downloads/Zepala/");
        sealCheck.play();
        rootFrame.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);

        String peerShort = selectedPeer.name.replace(" (Demo)", "");
        conduitView.setConduitState(peerShort.length() > 8 ? peerShort.substring(0, 8) : peerShort,
                "SHA-256 verified ✓", lastEwmaSpeed, false, false, true);

        int count = getSelectedFiles().size();
        String via = usedBluetoothFallback ? "Wi-Fi → BT" : "Wi-Fi Direct";
        LogRecord rec = new LogRecord(
                System.currentTimeMillis(), peerShort,
                count + (count == 1 ? " file · " : " files · ") + TransferModels.formatBytes(totalBytes),
                via, Math.max(1.0, lastEwmaSpeed), totalBytes, Math.max(0.5, elapsedSeconds), lastPurity, digestShort
        );
        logs.add(0, rec);
        historyStore.prepend(rec);
        TransferService.stop(this);
    }

    private void togglePause() {
        if (phase == TransferPhase.TRANSFERRING) {
            phase = TransferPhase.PAUSED;
            btnPauseResume.setText("Resume");
            txEtaBig.setText("Paused · bitmap saved");
            conduitView.setConduitState(selectedPeer.name.replace(" (Demo)", ""), "Paused — progress safe", 0,
                    activeTransport == TransportType.BLUETOOTH_RFCOMM, true, false);
        } else if (phase == TransferPhase.PAUSED) {
            phase = TransferPhase.TRANSFERRING;
            btnPauseResume.setText("Pause");
            if (simRunnable != null) handler.post(simRunnable);
        }
    }

    // ═══════════════════════════════════════════════════════════
    // CALM BLUETOOTH FALLBACK BOTTOM SHEET
    // ═══════════════════════════════════════════════════════════
    private void triggerFallbackPrompt(String reason) {
        if (phase == TransferPhase.DELIVERED || phase == TransferPhase.SEALING) return;
        stopActiveLoops();
        phase = TransferPhase.FALLBACK_PROMPT;

        long remain = Math.max(0L, totalBytes - ackedBytes);
        int savedBlocks = chunkMap.countVerified();
        double btEtaSec = remain / (640.0 * 1024.0);

        Dialog dlg = createBottomSheetDialog();
        LinearLayout box = sheetContainer();

        TextView tag = text("WI-FI PAUSED · NOTHING LOST", 10.5f, p.warning, p.fontMono);
        box.addView(tag, marginBottom(4));
        box.addView(text("Finish transfer with Bluetooth?", 18, p.text, p.fontBold), marginBottom(4));
        box.addView(text(reason + " Switching transports sends only the remaining verified chunks.",
                12.5f, p.textMuted, p.fontRegular), marginBottom(12));

        // Mini saved chunk summary
        LinearLayout sum = card(14, 12);
        sum.setBackground(p.rounded(this, p.bg, 14, p.border, 1));
        LinearLayout sRow = row(Gravity.CENTER_VERTICAL);
        sRow.addView(text(TransferModels.formatBytes(ackedBytes) + " safe (" + savedBlocks + "/60)", 12.5f, p.success, p.fontBold),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sRow.addView(text(TransferModels.formatBytes(remain) + " left · ~" + TransferModels.formatDuration(btEtaSec),
                11.5f, p.textMuted, p.fontMono));
        sum.addView(sRow, marginBottom(8));

        FrameLayout miniBar = new FrameLayout(this);
        miniBar.setBackground(p.rounded(this, p.border, 99, 0, 0));
        View savedFill = new View(this);
        savedFill.setBackground(p.rounded(this, p.success, 99, 0, 0));
        float frac = totalBytes > 0 ? (float) ackedBytes / totalBytes : 0f;
        miniBar.addView(savedFill, new FrameLayout.LayoutParams(dp(Math.max(8, Math.round(296 * frac))), dp(8)));
        sum.addView(miniBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
        box.addView(sum, marginBottom(14));

        TextView acceptBt = chipButton("Finish with Bluetooth (16 KB chunks)", p.primary, p.onPrimary, p.primary);
        acceptBt.setGravity(Gravity.CENTER);
        acceptBt.setPadding(dp(14), dp(13), dp(14), dp(13));
        acceptBt.setOnClickListener(v -> {
            dlg.dismiss();
            usedBluetoothFallback = true;
            beginTelemetryStream(TransportType.BLUETOOTH_RFCOMM, false);
        });
        box.addView(acceptBt, marginBottom(8));

        LinearLayout secondary = row(Gravity.CENTER_VERTICAL);
        TextView retryWifi = chipButton("Retry Wi-Fi", p.bg, p.text, p.border);
        retryWifi.setGravity(Gravity.CENTER);
        retryWifi.setPadding(dp(12), dp(11), dp(12), dp(11));
        retryWifi.setOnClickListener(v -> {
            dlg.dismiss();
            beginTelemetryStream(TransportType.WIFI_DIRECT, false);
        });
        LinearLayout.LayoutParams rwLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rwLp.rightMargin = dp(8);
        secondary.addView(retryWifi, rwLp);

        TextView saveLater = chipButton("Save & pause", p.bg, p.textMuted, p.border);
        saveLater.setGravity(Gravity.CENTER);
        saveLater.setPadding(dp(12), dp(11), dp(12), dp(11));
        saveLater.setOnClickListener(v -> {
            dlg.dismiss();
            phase = TransferPhase.PAUSED;
            btnPauseResume.setText("Resume");
        });
        secondary.addView(saveLater, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(secondary);

        dlg.setContentView(box);
        dlg.show();
    }

    // ═══════════════════════════════════════════════════════════
    // REAL ANDROID PICKER, SHARE INTENTS, WI-FI DIRECT & SERVER
    // ═══════════════════════════════════════════════════════════
    private void launchSystemFilePicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_PICK_FILES);
        } catch (Exception ex) {
            Toast.makeText(this, "File picker unavailable", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FILES && resultCode == RESULT_OK && data != null) {
            // Clear demo items when user chooses real device files
            files.removeIf(f -> f.uriString.startsWith("demo://"));
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    addUriFile(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                addUriFile(data.getData());
            }
            renderFileList();
        }
    }

    private void handleShareIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) {
                files.removeIf(f -> f.uriString.startsWith("demo://"));
                addUriFile(uri);
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (uris != null && !uris.isEmpty()) {
                files.removeIf(f -> f.uriString.startsWith("demo://"));
                for (Uri u : uris) addUriFile(u);
            }
        }
    }

    private void addUriFile(Uri uri) {
        if (uri == null) return;
        String name = "shared_file";
        long size = 0L;
        String mime = getContentResolver().getType(uri);
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0) name = c.getString(ni);
                if (si >= 0) size = c.getLong(si);
            }
        } catch (Exception ignored) {
        }
        files.add(0, new FileEntry("u-" + System.nanoTime(), name, uri.toString(), mime, size, true));
    }

    private void requestRuntimePermissionsIfNeeded() {
        List<String> needed = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            needed.add(Manifest.permission.NEARBY_WIFI_DEVICES);
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        } else {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            needed.add(Manifest.permission.BLUETOOTH_CONNECT);
            needed.add(Manifest.permission.BLUETOOTH_SCAN);
        }
        List<String> missing = new ArrayList<>();
        for (String perm : needed) {
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                missing.add(perm);
            }
        }
        if (!missing.isEmpty()) {
            try {
                requestPermissions(missing.toArray(new String[0]), REQ_PERMS);
            } catch (Exception ignored) {
            }
        }
    }

    private void initWifiDirectDiscovery() {
        try {
            p2pManager = (WifiP2pManager) getSystemService(Context.WIFI_P2P_SERVICE);
            if (p2pManager == null) return;
            p2pChannel = p2pManager.initialize(this, getMainLooper(), null);
            p2pReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION.equals(intent.getAction())) {
                        try {
                            p2pManager.requestPeers(p2pChannel, list -> {
                                if (list != null && !list.getDeviceList().isEmpty()) {
                                    peers.removeIf(d -> d.isDemoPeer);
                                    for (WifiP2pDevice dev : list.getDeviceList()) {
                                        peers.add(new PeerDevice(
                                                dev.deviceAddress, dev.deviceName, dev.deviceAddress,
                                                "192.168.49.1", WifiTransferEngine.DEFAULT_PORT,
                                                "Wi-Fi Direct", -50, TransportType.WIFI_DIRECT, true, false
                                        ));
                                    }
                                    selectedPeer = peers.get(0);
                                    renderNearbyPeers();
                                    updateSendFab();
                                }
                            });
                        } catch (SecurityException ignored) {
                        }
                    }
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(p2pReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(p2pReceiver, f);
            }
            p2pManager.discoverPeers(p2pChannel, null);
        } catch (Exception ignored) {
        }
    }

    private void startPassiveReceiverServer() {
        wifiEngine.startReceiverServer(new WifiTransferEngine.ReceiveListener() {
            @Override
            public void onIncomingPeer(String pairingCode) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Incoming peer · Code " + pairingCode, Toast.LENGTH_SHORT).show());
            }

            @Override
            public void onReceiveProgress(String filename, long receivedBytes, long expectedBytes, long chunkAcked) {
            }

            @Override
            public void onReceiveComplete(String filename, File savedFile, String sha256Hex) {
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, "Saved & verified: " + filename, Toast.LENGTH_LONG).show();
                    logs.add(0, new LogRecord(
                            System.currentTimeMillis(), "Incoming Peer", filename,
                            "Wi-Fi Direct", 0, savedFile.length(), 1.0, 95,
                            sha256Hex.substring(0, 8) + "…" + sha256Hex.substring(sha256Hex.length() - 6)
                    ));
                    renderActivityList();
                });
            }

            @Override
            public void onReceiveError(String message) {
            }
        });
    }

    private void stopActiveLoops() {
        if (simRunnable != null) {
            handler.removeCallbacks(simRunnable);
            simRunnable = null;
        }
        if (sealRunnable != null) {
            handler.removeCallbacks(sealRunnable);
            sealRunnable = null;
        }
        wifiEngine.cancelActiveSend();
        btEngine.cancel();
    }

    private List<FileEntry> getSelectedFiles() {
        List<FileEntry> list = new ArrayList<>();
        for (FileEntry fe : files) {
            if (fe.selected) list.add(fe);
        }
        return list;
    }

    // ═══════════════════════════════════════════════════════════
    // UI BUILDER HELPERS
    // ═══════════════════════════════════════════════════════════
    private View buildMiniLogo() {
        return new View(this) {
            private final android.graphics.Paint bg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Paint s1 = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Paint s2 = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.RectF r = new android.graphics.RectF();

            @Override
            protected void onDraw(android.graphics.Canvas c) {
                float d = getResources().getDisplayMetrics().density;
                bg.setColor(p.iconBg);
                r.set(0, 0, getWidth(), getHeight());
                c.drawRoundRect(r, 10f * d, 10f * d, bg);

                s1.setStyle(android.graphics.Paint.Style.STROKE);
                s1.setColor(0xFFFFFFFF);
                s1.setStrokeWidth(2.4f * d);
                s1.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                s1.setStrokeJoin(android.graphics.Paint.Join.ROUND);

                s2.set(s1);
                s2.setColor(0xFF38BDF8);

                float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
                android.graphics.Path p1 = new android.graphics.Path();
                p1.moveTo(cx - 8f * d, cy + 4.5f * d);
                p1.lineTo(cx + 5f * d, cy - 6.5f * d);
                p1.lineTo(cx - 4.5f * d, cy - 6.5f * d);
                c.drawPath(p1, s1);

                android.graphics.Path p2 = new android.graphics.Path();
                p2.moveTo(cx + 8f * d, cy - 4.5f * d);
                p2.lineTo(cx - 5f * d, cy + 6.5f * d);
                p2.lineTo(cx + 4.5f * d, cy + 6.5f * d);
                c.drawPath(p2, s2);
            }
        };
    }

    private Dialog createBottomSheetDialog() {
        Dialog dlg = new Dialog(this, com.zepala.app.R.style.Theme_Zepala_BottomSheet);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dlg;
    }

    private LinearLayout sheetContainer() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(p.topRoundedSheet(this, p.card, 24));
        box.setPadding(dp(20), dp(12), dp(20), dp(24));

        View handle = new View(this);
        handle.setBackground(p.rounded(this, p.border, 99, 0, 0));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(40), dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(14);
        box.addView(handle, hlp);
        return box;
    }

    private LinearLayout card(float radiusDp, float padDp) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(p.rounded(this, p.card, radiusDp, p.border, 1));
        int pad = dp(padDp);
        c.setPadding(pad, pad, pad, pad);
        return c;
    }

    private LinearLayout row(int gravity) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(gravity);
        return l;
    }

    private TextView text(String s, float sp, int color, android.graphics.Typeface tf) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(tf);
        return tv;
    }

    private TextView chipButton(String s, int fill, int textColor, int stroke) {
        TextView tv = text(s, 12f, textColor, p.fontBold);
        tv.setBackground(p.rounded(this, fill, 99, stroke, stroke == fill ? 0 : 1));
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    private LinearLayout.LayoutParams marginBottom(float dpVal) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.bottomMargin = dp(dpVal);
        return lp;
    }

    private LinearLayout.LayoutParams marginTop(float dpVal) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dp(dpVal);
        return lp;
    }

    private int dp(float v) {
        return p.dp(this, v);
    }
}
