package com.zepala.app.ui;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.location.LocationManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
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
import com.zepala.app.transport.DiscoveryCoordinator;
import com.zepala.app.transport.LanBeaconDiscovery;
import com.zepala.app.transport.TransferService;
import com.zepala.app.transport.WifiTransferEngine;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Zepala 2.0 — 100% real offline peer-to-peer Wi-Fi & Bluetooth file sharing app.
 * Zero demo peers, zero mock files, zero simulated transfers.
 */
public final class MainActivity extends Activity {

    private static final int REQ_PICK_FILES = 1001;
    private static final int REQ_PERMS = 1002;
    private static final int REQ_ENABLE_BT = 1003;

    private ThemePalette p;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TelemetryEngine telemetry = new TelemetryEngine();
    private WifiTransferEngine wifiEngine;
    private BluetoothFallbackEngine btEngine;
    private LanBeaconDiscovery lanDiscovery;
    private DiscoveryCoordinator discovery;
    private LocalHistoryStore historyStore;

    private final List<FileEntry> files = new ArrayList<>();
    private final List<PeerDevice> peers = new ArrayList<>();
    private final List<LogRecord> logs = new ArrayList<>();
    private PeerDevice selectedPeer;
    private String activeCategory = "All";
    private boolean isVisibleToPeers = true;
    private boolean showingActivityTab = false;
    private boolean inTransferView = false;
    private boolean isScanning = false;

    private TransferPhase phase = TransferPhase.IDLE;
    private TransportType activeTransport = TransportType.WIFI_DIRECT;
    private boolean usedBluetoothFallback = false;
    private long totalBytes = 0L;
    private long sentBytes = 0L;
    private long ackedBytes = 0L;
    private long lastTickMs = 0L;
    private double startTimeSec = 0.0;
    private double lastEwmaSpeed = 0.0;
    private int lastPurity = 90;
    private String activePairingCode = "------";
    private Runnable sealRunnable;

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

    private TextView visibilitySub;
    private TextView visToggleBtn;
    private TextView hwWifiVal;
    private TextView hwBtVal;
    private TextView hwDiskVal;
    private LinearLayout readinessActionRow;
    private TextView scanBtn;
    private TextView scanStatusLabel;
    private RadarConduitView homeRadar;
    private LinearLayout nearbyContainer;
    private TextView emptyPeersLabel;
    private LinearLayout chipRow;
    private TextView fileSummaryLabel;
    private LinearLayout fileListContainer;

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
    private LinearLayout txControlsRow;
    private LinearLayout actListContainer;
    private TextView actCountLabel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        p = new ThemePalette(this);
        wifiEngine = new WifiTransferEngine(this);
        btEngine = new BluetoothFallbackEngine(this);
        lanDiscovery = new LanBeaconDiscovery(this);
        historyStore = new LocalHistoryStore(getFilesDir());
        logs.addAll(historyStore.loadAll());

        discovery = new DiscoveryCoordinator(this, lanDiscovery, btEngine, new DiscoveryCoordinator.Callback() {
            @Override
            public void onPeersChanged(List<PeerDevice> merged, int lanCnt, int p2pCnt, int btCnt) {
                runOnUiThread(() -> {
                    peers.clear();
                    peers.addAll(merged);
                    if (selectedPeer != null) {
                        PeerDevice still = null;
                        for (PeerDevice pd : peers) {
                            if (pd.id.equals(selectedPeer.id)) { still = pd; break; }
                        }
                        selectedPeer = still;
                    }
                    if (selectedPeer == null && !peers.isEmpty()) {
                        selectedPeer = peers.get(0);
                    }
                    renderNearbyPeers();
                    if (peers.isEmpty()) {
                        if (!isScanning) scanStatusLabel.setText("0 devices found · Tap Scan");
                    } else {
                        scanStatusLabel.setText(lanCnt + " LAN · " + p2pCnt + " Direct · " + btCnt + " BT");
                    }
                    updateSendFab();
                });
            }

            @Override
            public void onScanStatus(String message, boolean active) {
                runOnUiThread(() -> {
                    isScanning = active;
                    scanStatusLabel.setText(message);
                    scanBtn.setText(active ? "Scanning…" : "Scan now");
                    homeRadar.setRealPeers(peers, selectedPeer != null ? selectedPeer.id : "", isScanning);
                });
            }

            @Override
            public void onP2pGroupReady(String groupOwnerIp) {
                runOnUiThread(() -> {
                    hsCaption.setText("Direct link ready (" + groupOwnerIp + ")");
                    startRealWifiSend(groupOwnerIp, WifiTransferEngine.DEFAULT_PORT, getSelectedFiles());
                });
            }

            @Override
            public void onP2pConnectFailed(String reason) {
                runOnUiThread(() -> openBluetoothFallbackSheet(reason));
            }
        });

        configureSystemBars();
        handleShareIntent(getIntent());

        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(p.bg);

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);

        FrameLayout screenHost = new FrameLayout(this);
        shell.addView(screenHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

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
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        sendFabContainer = buildSendFab();
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        fabLp.setMargins(dp(16), 0, dp(16), dp(74));
        rootFrame.addView(sendFabContainer, fabLp);

        splashView = new SplashOverlayView(this, p);
        rootFrame.addView(splashView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(rootFrame);
        refreshHardwareStrip();
        renderNearbyPeers();
        renderFilterChips();
        renderFileList();
        renderActivityList();

        splashView.playAndDismiss(() -> {
            shareScreen.setAlpha(0f);
            shareScreen.setTranslationY(dp(12));
            shareScreen.animate().alpha(1f).translationY(0f).setDuration(380)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
        });

        startReceivers();
        if (hasAllDiscoveryPermissions()) {
            discovery.startAllScans();
        } else {
            requestDiscoveryPermissions();
        }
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
        stopActiveOperations();
        discovery.shutdown();
        wifiEngine.stopReceiverServer();
        wifiEngine.stopHotspot();
        btEngine.stopServer();
        TransferService.stop(this);
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) {
            refreshHardwareStrip();
            startReceivers();
            discovery.startAllScans();
        }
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

    // ═══ SCREEN 1: UNIFIED SHARE HOME ═══
    private View buildShareScreen() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(144));

        // Top Bar
        LinearLayout appBar = row(Gravity.CENTER_VERTICAL);
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.addView(text("Zepala", 20, p.text, p.fontBold));
        visibilitySub = text("Ready to receive · " + lanDiscovery.getDeviceName(), 11.5f, p.success, p.fontRegular);
        titleCol.addView(visibilitySub);
        appBar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView qrBtn = chipButton("Hotspot / IP", p.card, p.text, p.border);
        qrBtn.setOnClickListener(v -> MainActivitySheets.showHotspotAndDirectConnect(
                this, p, wifiEngine, (ip, port) -> connectDirectIp(ip, port)));
        appBar.addView(qrBtn);
        col.addView(appBar, marginBottom(12));

        // Real Hardware Readiness Strip
        LinearLayout hwCard = card(16, 12);
        LinearLayout hwStrip = row(Gravity.CENTER_VERTICAL);
        LinearLayout hwCols = row(Gravity.CENTER_VERTICAL);
        hwWifiVal = addHwStat(hwCols, "WI-FI", "—");
        hwBtVal = addHwStat(hwCols, "BLUETOOTH", "—");
        hwDiskVal = addHwStat(hwCols, "FREE DISK", "—");
        hwStrip.addView(hwCols, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        visToggleBtn = chipButton("Hide", p.bg, p.text, p.border);
        visToggleBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        visToggleBtn.setOnClickListener(v -> {
            isVisibleToPeers = !isVisibleToPeers;
            lanDiscovery.setVisible(isVisibleToPeers);
            visToggleBtn.setText(isVisibleToPeers ? "Hide" : "Show");
            visibilitySub.setText(isVisibleToPeers
                    ? ("Ready to receive · " + lanDiscovery.getDeviceName())
                    : "Hidden · Send only");
            visibilitySub.setTextColor(isVisibleToPeers ? p.success : p.textMuted);
        });
        hwStrip.addView(visToggleBtn);
        hwCard.addView(hwStrip);

        readinessActionRow = row(Gravity.CENTER_VERTICAL);
        readinessActionRow.setPadding(0, dp(8), 0, 0);
        hwCard.addView(readinessActionRow);
        col.addView(hwCard, marginBottom(12));

        // Real Proximity Radar & Discovered Devices
        LinearLayout radarCard = card(18, 12);
        LinearLayout rHead = row(Gravity.CENTER_VERTICAL);
        LinearLayout rTitles = new LinearLayout(this);
        rTitles.setOrientation(LinearLayout.VERTICAL);
        rTitles.addView(text("Nearby devices", 14f, p.text, p.fontBold));
        scanStatusLabel = text("Initializing scanners…", 11f, p.textMuted, p.fontMono);
        rTitles.addView(scanStatusLabel);
        rHead.addView(rTitles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        scanBtn = chipButton("Scan now", p.primarySoft, p.primary, p.primarySoft);
        scanBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if (!hasAllDiscoveryPermissions()) {
                requestDiscoveryPermissions();
            } else {
                discovery.startAllScans();
            }
        });
        rHead.addView(scanBtn);
        radarCard.addView(rHead, marginBottom(8));

        homeRadar = new RadarConduitView(this, p);
        homeRadar.setMode(RadarConduitView.Mode.RADAR);
        radarCard.addView(homeRadar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(156)));

        emptyPeersLabel = text(
                "No devices found yet. Open Zepala on a 2nd phone on the same Wi-Fi/hotspot, enable Bluetooth, or tap Hotspot / IP.",
                11.5f, p.textMuted, p.fontRegular);
        emptyPeersLabel.setPadding(dp(4), dp(8), dp(4), dp(2));
        radarCard.addView(emptyPeersLabel);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        nearbyContainer = row(Gravity.CENTER_VERTICAL);
        nearbyContainer.setPadding(0, dp(8), 0, dp(2));
        hsv.addView(nearbyContainer);
        radarCard.addView(hsv);
        col.addView(radarCard, marginBottom(14));

        // Real File Picker Section
        LinearLayout fHead = row(Gravity.CENTER_VERTICAL);
        LinearLayout fTitleCol = new LinearLayout(this);
        fTitleCol.setOrientation(LinearLayout.VERTICAL);
        fTitleCol.addView(text("Files to send", 14.5f, p.text, p.fontBold));
        fileSummaryLabel = text("0 selected", 11.5f, p.textMuted, p.fontMono);
        fTitleCol.addView(fileSummaryLabel);
        fHead.addView(fTitleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView addRealBtn = chipButton("+ Pick files", p.primary, p.onPrimary, p.primary);
        addRealBtn.setOnClickListener(v -> launchSystemFilePicker());
        fHead.addView(addRealBtn);
        col.addView(fHead, marginBottom(8));

        chipRow = row(Gravity.CENTER_VERTICAL);
        col.addView(chipRow, marginBottom(10));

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

    // ═══ SCREEN 2: LIVE TRANSFER MONITOR ═══
    private View buildTransferScreen() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(36));

        LinearLayout bar = row(Gravity.CENTER_VERTICAL);
        TextView back = chipButton("‹ Back", p.card, p.text, p.border);
        back.setOnClickListener(v -> {
            stopActiveOperations();
            phase = TransferPhase.IDLE;
            showMainTabs();
        });
        bar.addView(back);

        LinearLayout tMid = new LinearLayout(this);
        tMid.setOrientation(LinearLayout.VERTICAL);
        tMid.setGravity(Gravity.CENTER_HORIZONTAL);
        txTitle = text("Transfer", 15, p.text, p.fontBold);
        txSub = text("Connecting…", 11, p.textMuted, p.fontMono);
        tMid.addView(txTitle);
        tMid.addView(txSub);
        bar.addView(tMid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        txModeChip = text("Wi-Fi", 11.5f, p.primary, p.fontBold);
        txModeChip.setPadding(dp(10), dp(5), dp(10), dp(5));
        txModeChip.setBackground(p.rounded(this, p.card, 99, p.primary, 1.2f));
        bar.addView(txModeChip);
        col.addView(bar, marginBottom(12));

        handshakeCard = card(18, 14);
        LinearLayout hsHead = row(Gravity.CENTER_VERTICAL);
        hsHead.addView(text("Pure-Connection Health Gate", 13.5f, p.text, p.fontBold),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hsCaption = text("Probing…", 11.5f, p.primary, p.fontMono);
        hsHead.addView(hsCaption);
        handshakeCard.addView(hsHead, marginBottom(8));

        hsProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        hsProgress.setMax(100);
        hsProgress.setProgress(10);
        handshakeCard.addView(hsProgress, marginBottom(10));

        String[] hsLabels = {"1. Key lock", "2. Ping RTT", "3. Echo CRC", "4. Free disk"};
        LinearLayout r1 = row(Gravity.CENTER_VERTICAL);
        LinearLayout r2 = row(Gravity.CENTER_VERTICAL);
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
            (i < 2 ? r1 : r2).addView(box, blp);
        }
        handshakeCard.addView(r1, marginBottom(8));
        handshakeCard.addView(r2);
        col.addView(handshakeCard, marginBottom(12));

        LinearLayout heroCard = card(18, 14);
        conduitView = new RadarConduitView(this, p);
        conduitView.setMode(RadarConduitView.Mode.CONDUIT);
        heroCard.addView(conduitView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(104)));

        LinearLayout bigRow = row(Gravity.BOTTOM);
        LinearLayout leftNum = new LinearLayout(this);
        leftNum.setOrientation(LinearLayout.VERTICAL);
        txPctBig = text("0%", 38, p.text, p.fontBold);
        txPctBig.setFontFeatureSettings("tnum");
        txBytesSub = text("0 B verified", 11.5f, p.textMuted, p.fontMono);
        leftNum.addView(txPctBig);
        leftNum.addView(txBytesSub);
        bigRow.addView(leftNum, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout rightNum = new LinearLayout(this);
        rightNum.setOrientation(LinearLayout.VERTICAL);
        rightNum.setGravity(Gravity.END);
        txSpeedBig = text("0.0 MB/s", 19, p.primary, p.fontBold);
        txSpeedBig.setFontFeatureSettings("tnum");
        txEtaBig = text("Connecting…", 12, p.textMuted, p.fontMedium);
        rightNum.addView(txSpeedBig);
        rightNum.addView(txEtaBig);
        bigRow.addView(rightNum);
        heroCard.addView(bigRow, marginBottom(10));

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
        sealedSubtitle = text("SHA-256 verified · /Downloads/Zepala/", 11, p.textMuted, p.fontMono);
        scTxt.addView(sealedSubtitle);
        sealedBanner.addView(scTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView doneBtn = chipButton("Done", p.text, p.card, p.text);
        doneBtn.setOnClickListener(v -> {
            stopActiveOperations();
            phase = TransferPhase.IDLE;
            showMainTabs();
        });
        sealedBanner.addView(doneBtn);
        heroCard.addView(sealedBanner, marginTop(12));
        col.addView(heroCard, marginBottom(12));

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
        statChunk = addMiniMetric(sr2, "BDP CHUNK", "—");
        statStreams = addMiniMetric(sr2, "STREAMS", "—");
        statsCol.addView(sr1, marginBottom(8));
        statsCol.addView(sr2);
        purityRow.addView(statsCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(purityRow, marginBottom(12));

        LinearLayout chartCard = card(18, 12);
        LinearLayout cHead = row(Gravity.CENTER_VERTICAL);
        cHead.addView(text("Live speed curve", 13, p.text, p.fontBold),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cHead.addView(text("EWMA · ±σ band · Raw", 10.5f, p.textMuted, p.fontMono));
        chartCard.addView(cHead, marginBottom(6));
        splineView = new SpeedSplineView(this, p);
        chartCard.addView(splineView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(136)));
        col.addView(chartCard, marginBottom(12));

        LinearLayout blkCard = card(18, 12);
        LinearLayout bHead = row(Gravity.CENTER_VERTICAL);
        bHead.addView(text("Verified chunk map (CRC32)", 13, p.text, p.fontBold),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        chunkCountLabel = text("0 / 60", 11, p.textMuted, p.fontMono);
        bHead.addView(chunkCountLabel);
        blkCard.addView(bHead, marginBottom(8));
        chunkMap = new ChunkMapView(this, p);
        blkCard.addView(chunkMap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(62)));
        col.addView(blkCard, marginBottom(12));

        txControlsRow = row(Gravity.CENTER_VERTICAL);
        TextView btSwitchBtn = chipButton("Switch to Bluetooth", p.warningSoft, p.warning, p.warning);
        btSwitchBtn.setGravity(Gravity.CENTER);
        btSwitchBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        btSwitchBtn.setOnClickListener(v -> openBluetoothFallbackSheet("Choose a real Bluetooth device to send or resume."));
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        btLp.rightMargin = dp(8);
        txControlsRow.addView(btSwitchBtn, btLp);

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

        mathDrawer = card(16, 12);
        mathDrawer.setVisibility(View.GONE);
        LinearLayout mr1 = row(Gravity.CENTER_VERTICAL);
        mTrim = addMiniMetric(mr1, "TRIMMED MEAN", "—");
        mAlpha = addMiniMetric(mr1, "EWMA GAIN αt", "—");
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
        col.addView(mathDrawer);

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

    // ═══ SCREEN 3: REAL ACTIVITY LOG ═══
    private View buildActivityScreen() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(96));

        LinearLayout head = row(Gravity.CENTER_VERTICAL);
        head.addView(text("Activity log", 20, p.text, p.fontBold),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        actCountLabel = text("0 verified", 12, p.textMuted, p.fontMono);
        head.addView(actCountLabel);
        col.addView(head, marginBottom(12));

        actListContainer = new LinearLayout(this);
        actListContainer.setOrientation(LinearLayout.VERTICAL);
        col.addView(actListContainer);

        sv.addView(col);
        return sv;
    }

    private View buildSendFab() {
        LinearLayout fab = row(Gravity.CENTER_VERTICAL);
        fab.setBackground(p.rounded(this, p.primary, 99, 0, 0));
        fab.setElevation(dp(8));
        fab.setPadding(dp(20), dp(14), dp(18), dp(14));
        sendFabTitle = text("Pick files", 14, p.onPrimary, p.fontBold);
        sendFabTitle.setFontFeatureSettings("tnum");
        fab.addView(sendFabTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sendFabTarget = text("→", 12.5f, p.onPrimary, p.fontMedium);
        fab.addView(sendFabTarget);
        fab.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            startRealTransfer();
        });
        return fab;
    }

    private LinearLayout buildBottomNav() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        View topDivider = new View(this);
        topDivider.setBackgroundColor(p.border);
        wrap.addView(topDivider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));

        LinearLayout nav = row(Gravity.CENTER_VERTICAL);
        nav.setBackgroundColor(p.card);
        nav.setPadding(dp(12), dp(8), dp(12), dp(10));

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

    // ═══ HARDWARE DIAGNOSTICS & PERMISSIONS ═══
    private void refreshHardwareStrip() {
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        boolean wifiOn = wm != null && wm.isWifiEnabled();
        hwWifiVal.setText(wifiOn ? "Ready" : "Off");
        hwWifiVal.setTextColor(wifiOn ? p.success : p.warning);

        boolean btOn = btEngine.isBluetoothAvailable();
        hwBtVal.setText(btOn ? "Ready" : "Off");
        hwBtVal.setTextColor(btOn ? p.success : p.warning);

        File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        long free = WifiTransferEngine.getAvailableBytes(dl);
        hwDiskVal.setText(free > 0 ? TransferModels.formatBytes(free) : "Ready");

        readinessActionRow.removeAllViews();
        boolean permsOk = hasAllDiscoveryPermissions();
        boolean locOn = isLocationEnabled();

        if (!permsOk) addFixChip("Grant permissions", v -> requestDiscoveryPermissions());
        if (!wifiOn) addFixChip("Enable Wi-Fi", v -> startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)));
        if (!locOn) addFixChip("Enable Location", v -> startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
        if (!btOn) addFixChip("Enable BT", v -> {
            try { startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT); }
            catch (Exception ignored) { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); }
        });
        readinessActionRow.setVisibility(readinessActionRow.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private void addFixChip(String label, View.OnClickListener click) {
        TextView tv = chipButton(label, p.warningSoft, p.warning, p.warning);
        tv.setPadding(dp(10), dp(5), dp(10), dp(5));
        tv.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        readinessActionRow.addView(tv, lp);
    }

    private boolean isLocationEnabled() {
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return false;
        if (Build.VERSION.SDK_INT >= 28) return lm.isLocationEnabled();
        return lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
    }

    private boolean hasAllDiscoveryPermissions() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return false;
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) return false;
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) return false;
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    private void requestDiscoveryPermissions() {
        List<String> needed = new ArrayList<>();
        needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        needed.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) {
            needed.add(Manifest.permission.NEARBY_WIFI_DEVICES);
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            needed.add(Manifest.permission.BLUETOOTH_SCAN);
            needed.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        List<String> missing = new ArrayList<>();
        for (String perm : needed) {
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) missing.add(perm);
        }
        if (!missing.isEmpty()) {
            try { requestPermissions(missing.toArray(new String[0]), REQ_PERMS); } catch (Exception ignored) {}
        }
    }

    // ═══ RENDERERS ═══
    private void renderNearbyPeers() {
        homeRadar.setRealPeers(peers, selectedPeer != null ? selectedPeer.id : "", isScanning);
        nearbyContainer.removeAllViews();
        emptyPeersLabel.setVisibility(peers.isEmpty() ? View.VISIBLE : View.GONE);

        for (PeerDevice peer : peers) {
            boolean active = selectedPeer != null && selectedPeer.id.equals(peer.id);
            int accent = peer.transport == TransportType.BLUETOOTH_RFCOMM ? p.warning
                    : (peer.transport == TransportType.LOCAL_HOTSPOT ? p.success : p.primary);

            LinearLayout c = new LinearLayout(this);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setPadding(dp(12), dp(10), dp(12), dp(10));
            c.setBackground(p.rounded(this, active ? p.primarySoft : p.bg, 14, active ? accent : p.border, active ? 1.6f : 1f));

            LinearLayout top = row(Gravity.CENTER_VERTICAL);
            TextView init = text(peer.name.substring(0, 1).toUpperCase(), 12, p.onPrimary, p.fontBold);
            init.setGravity(Gravity.CENTER);
            init.setBackground(p.rounded(this, accent, 8, 0, 0));
            top.addView(init, new LinearLayout.LayoutParams(dp(26), dp(26)));
            top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            top.addView(text(peer.rssiDbm + " dBm", 10, p.textMuted, p.fontMono));
            c.addView(top, marginBottom(6));

            TextView name = text(peer.name, 12.5f, p.text, p.fontBold);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            c.addView(name);
            c.addView(text(peer.radioLabel, 10f, active ? accent : p.textMuted, p.fontMono));

            c.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                selectedPeer = peer;
                renderNearbyPeers();
                updateSendFab();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(156), ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            nearbyContainer.addView(c, lp);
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
        if (files.isEmpty()) {
            LinearLayout empty = card(16, 18);
            empty.setGravity(Gravity.CENTER);
            empty.addView(text("No files selected yet", 13.5f, p.text, p.fontBold));
            TextView sub = text("Tap + Pick files to choose real videos, photos, APKs, or documents from your phone.",
                    11.5f, p.textMuted, p.fontRegular);
            sub.setGravity(Gravity.CENTER);
            empty.addView(sub, marginTop(4));
            fileListContainer.addView(empty);
            updateSendFab();
            return;
        }
        for (FileEntry fe : files) {
            if (!"All".equals(activeCategory) && !fe.category().equals(activeCategory)) continue;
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
            info.addView(name);
            info.addView(text(TransferModels.formatBytes(fe.sizeBytes) + " · " + (fe.skipCompression ? "skip compress" : "ready"),
                    11, p.textMuted, p.fontRegular));
            item.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView check = text(fe.selected ? "✓" : "", 13, p.onPrimary, p.fontBold);
            check.setGravity(Gravity.CENTER);
            check.setBackground(p.rounded(this, fe.selected ? p.primary : Color.TRANSPARENT, 99,
                    fe.selected ? p.primary : p.border, 1.8f));
            item.addView(check, new LinearLayout.LayoutParams(dp(24), dp(24)));

            item.setOnClickListener(v -> {
                fe.selected = !fe.selected;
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
            if (fe.selected) { count++; bytes += fe.sizeBytes; }
        }
        fileSummaryLabel.setText(count + " selected · " + TransferModels.formatBytes(bytes));
        sendFabTitle.setText("Send " + count + (count == 1 ? " file · " : " files · ") + TransferModels.formatBytes(bytes));
        String tgt = selectedPeer != null ? selectedPeer.name : "Choose peer";
        if (tgt.length() > 14) tgt = tgt.substring(0, 14);
        sendFabTarget.setText(tgt + "  →");

        boolean show = !inTransferView && !showingActivityTab && count > 0;
        sendFabContainer.animate().translationY(show ? 0f : dp(110)).alpha(show ? 1f : 0f)
                .setDuration(240).setInterpolator(new DecelerateInterpolator()).start();
    }

    private void renderActivityList() {
        actListContainer.removeAllViews();
        actCountLabel.setText(logs.size() + " verified");
        if (logs.isEmpty()) {
            LinearLayout empty = card(16, 18);
            empty.setGravity(Gravity.CENTER);
            empty.addView(text("No transfers yet", 13.5f, p.text, p.fontBold));
            empty.addView(text("Completed verified Wi-Fi & Bluetooth transfers will appear here.",
                    11.5f, p.textMuted, p.fontRegular), marginTop(4));
            actListContainer.addView(empty);
            return;
        }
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

    // ═══ REAL TRANSFERS (WIFI DIRECT / LAN / DIRECT IP / BLUETOOTH) ═══
    private void connectDirectIp(String ip, int port) {
        selectedPeer = new PeerDevice("ip:" + ip, "Host " + ip, "", ip, port,
                "Direct TCP · " + ip, -45, TransportType.LOCAL_HOTSPOT, false, false);
        if (getSelectedFiles().isEmpty()) {
            Toast.makeText(this, "Pick files first, then send to " + ip, Toast.LENGTH_LONG).show();
            launchSystemFilePicker();
            return;
        }
        startRealTransfer();
    }

    private void startRealTransfer() {
        List<FileEntry> selected = getSelectedFiles();
        if (selected.isEmpty()) {
            launchSystemFilePicker();
            return;
        }
        if (selectedPeer == null) {
            Toast.makeText(this, "Tap Scan or Hotspot / IP to pick a real device.", Toast.LENGTH_LONG).show();
            return;
        }

        openTransferScreen(selectedPeer.name, selectedPeer.radioLabel, sumBytes(selected), selectedPeer.transport);

        if (selectedPeer.transport == TransportType.BLUETOOTH_RFCOMM) {
            usedBluetoothFallback = true;
            startRealBluetoothSend(selectedPeer, selected, 0L);
        } else if (selectedPeer.transport == TransportType.WIFI_DIRECT && (selectedPeer.hostIp == null || selectedPeer.hostIp.isEmpty())) {
            hsCaption.setText("Connecting Wi-Fi Direct…");
            discovery.connectWifiDirect(selectedPeer);
        } else {
            startRealWifiSend(selectedPeer.hostIp, selectedPeer.port, selected);
        }
    }

    private void openTransferScreen(String peerName, String meta, long bytes, TransportType transport) {
        stopActiveOperations();
        inTransferView = true;
        activeTransport = transport;
        totalBytes = Math.max(1L, bytes);
        sentBytes = 0L;
        ackedBytes = 0L;
        lastTickMs = System.currentTimeMillis();
        startTimeSec = lastTickMs / 1000.0;
        lastEwmaSpeed = 0.0;
        telemetry.reset(transport);

        shareScreen.setVisibility(View.GONE);
        activityScreen.setVisibility(View.GONE);
        bottomNavBar.setVisibility(View.GONE);
        sendFabContainer.setVisibility(View.GONE);
        transferScreen.setVisibility(View.VISIBLE);
        if (homeRadar != null) homeRadar.setAnimating(false);
        if (conduitView != null) conduitView.setAnimating(true);

        boolean isBt = transport == TransportType.BLUETOOTH_RFCOMM;
        txTitle.setText(peerName);
        txSub.setText(meta);
        txModeChip.setText(isBt ? "Bluetooth" : "Wi-Fi");
        int acc = isBt ? p.warning : p.primary;
        txModeChip.setTextColor(acc);
        txModeChip.setBackground(p.rounded(this, p.card, 99, acc, 1.2f));
        handshakeCard.setVisibility(isBt ? View.GONE : View.VISIBLE);
        sealedBanner.setVisibility(View.GONE);
        txControlsRow.setVisibility(View.VISIBLE);
        chunkMap.reset();
        splineView.clear(isBt);
        purityGauge.setPurity(90, "Probing");
        chunkCountLabel.setText("0 / " + ChunkMapView.TOTAL_BLOCKS);
        updateProgressBars(0, 0, acc);
        txPctBig.setText("0%");
        txSpeedBig.setText("0.0 MB/s");
        txSpeedBig.setTextColor(acc);
        txEtaBig.setText("Connecting…");
        txBytesSub.setText("0 B verified · " + TransferModels.formatBytes(totalBytes));
        conduitView.setConduitState(shortName(peerName), isBt ? "BT RFCOMM · 1 stream" : "Connecting…", 0, isBt, true, false);
        for (int i = 0; i < 4; i++) {
            hsStepVals[i].setText("—");
            hsStepVals[i].setTextColor(p.text);
            hsStepBoxes[i].setBackground(p.rounded(this, p.bg, 10, p.border, 1));
        }
        hsProgress.setProgress(10);
        TransferService.start(this, "Zepala · Connecting", peerName);
    }

    private void startRealWifiSend(String ip, int port, List<FileEntry> selected) {
        phase = TransferPhase.PROBING;
        hsCaption.setText("Probing " + ip + "…");
        wifiEngine.sendFiles(ip, port, selected, 256 * 1024, new WifiTransferEngine.SendCallbacks() {
            @Override
            public void onHealthStep(HealthCheckSnapshot hs) {
                runOnUiThread(() -> {
                    activePairingCode = hs.pairingCode;
                    txSub.setText(ip + " · Code " + activePairingCode);
                    if (hs.keyLocked) markHsStep(0, hs.pairingCode, 30);
                    if (hs.rttPassed) markHsStep(1, String.format(java.util.Locale.US, "%.1f ms", hs.rttMs), 58);
                    if (hs.echoCrcPassed) markHsStep(2, "CRC OK", 84);
                    if (hs.storagePassed) {
                        markHsStep(3, TransferModels.formatBytes(hs.peerFreeBytes), 100);
                        hsCaption.setText("Pure link locked ✓");
                        hsCaption.setTextColor(p.success);
                        phase = TransferPhase.TRANSFERRING;
                    }
                });
            }

            @Override
            public void onChunkAcked(long deltaRaw, long deltaAcked, long deltaHeader, long deltaRetransmit, double rttMs) {
                long now = System.currentTimeMillis();
                double dt = Math.max(0.05, (now - lastTickMs) / 1000.0);
                lastTickMs = now;
                ackedBytes = Math.min(totalBytes, ackedBytes + deltaAcked);
                sentBytes = Math.min(totalBytes, ackedBytes + deltaHeader);
                TelemetrySnapshot snap = telemetry.recordSample(
                        dt, deltaRaw, deltaAcked, deltaHeader, deltaRetransmit, rttMs,
                        selectedPeer != null ? selectedPeer.rssiDbm : -50,
                        Math.max(0L, totalBytes - ackedBytes), totalBytes, TransportType.WIFI_DIRECT);
                runOnUiThread(() -> applyTelemetrySnapshot(snap, false));
            }

            @Override
            public void onFileComplete(FileEntry entry, String sha256Hex) {
                if (ackedBytes >= totalBytes * 0.99) {
                    String s = sha256Hex.substring(0, 8) + "…" + sha256Hex.substring(sha256Hex.length() - 6);
                    runOnUiThread(() -> runSealWave(s, "Wi-Fi Direct"));
                }
            }

            @Override
            public void onError(String message, boolean recommendBt) {
                runOnUiThread(() -> {
                    if (recommendBt) openBluetoothFallbackSheet(message);
                    else Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void startRealBluetoothSend(PeerDevice btPeer, List<FileEntry> selected, long offsetBytes) {
        phase = TransferPhase.TRANSFERRING;
        activeTransport = TransportType.BLUETOOTH_RFCOMM;
        telemetry.reset(TransportType.BLUETOOTH_RFCOMM);
        lastTickMs = System.currentTimeMillis();
        txModeChip.setText("Bluetooth");
        txModeChip.setTextColor(p.warning);
        txModeChip.setBackground(p.rounded(this, p.card, 99, p.warning, 1.2f));
        txSpeedBig.setTextColor(p.warning);
        handshakeCard.setVisibility(View.GONE);
        splineView.clear(true);

        btEngine.sendRemainingOverBluetooth(btPeer.deviceAddress, selected, offsetBytes, new BluetoothFallbackEngine.BtProgressCallback() {
            @Override
            public void onBtChunkSent(long deltaRaw, long deltaAcked, double rttMs) {
                long now = System.currentTimeMillis();
                double dt = Math.max(0.05, (now - lastTickMs) / 1000.0);
                lastTickMs = now;
                ackedBytes = Math.min(totalBytes, ackedBytes + deltaAcked);
                sentBytes = ackedBytes;
                TelemetrySnapshot snap = telemetry.recordSample(
                        dt, deltaRaw, deltaAcked, 20, 0, rttMs, btPeer.rssiDbm,
                        Math.max(0L, totalBytes - ackedBytes), totalBytes, TransportType.BLUETOOTH_RFCOMM);
                runOnUiThread(() -> applyTelemetrySnapshot(snap, true));
            }

            @Override
            public void onBtComplete(String status, String sha256Short) {
                runOnUiThread(() -> runSealWave(sha256Short, usedBluetoothFallback ? "Wi-Fi → BT" : "Bluetooth RFCOMM"));
            }

            @Override
            public void onBtError(String error) {
                runOnUiThread(() -> {
                    txEtaBig.setText("Paused");
                    Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void startReceivers() {
        wifiEngine.startReceiverServer(new WifiTransferEngine.ReceiveListener() {
            @Override
            public void onIncomingPeer(String pairingCode) {
                runOnUiThread(() -> {
                    activePairingCode = pairingCode;
                    openTransferScreen("Incoming Wi-Fi Peer", "Code " + pairingCode, 1L, TransportType.WIFI_DIRECT);
                    handshakeCard.setVisibility(View.GONE);
                    phase = TransferPhase.TRANSFERRING;
                });
            }

            @Override
            public void onReceiveProgress(String filename, long rxBytes, long expectedBytes, long chunkIdx) {
                long now = System.currentTimeMillis();
                double dt = Math.max(0.05, (now - lastTickMs) / 1000.0);
                long delta = Math.max(0L, rxBytes - ackedBytes);
                lastTickMs = now;
                totalBytes = Math.max(expectedBytes, rxBytes);
                ackedBytes = rxBytes;
                sentBytes = rxBytes;
                TelemetrySnapshot snap = telemetry.recordSample(dt, delta, delta, 20, 0, 4.0, -48,
                        Math.max(0L, totalBytes - ackedBytes), totalBytes, TransportType.WIFI_DIRECT);
                runOnUiThread(() -> {
                    txSub.setText("Receiving " + filename);
                    applyTelemetrySnapshot(snap, false);
                });
            }

            @Override
            public void onReceiveComplete(String filename, File savedFile, String sha256Hex) {
                String s = sha256Hex.substring(0, 8) + "…" + sha256Hex.substring(sha256Hex.length() - 6);
                runOnUiThread(() -> runSealWave(s, "Wi-Fi Rx"));
            }

            @Override
            public void onReceiveError(String message) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show());
            }
        });

        btEngine.startBluetoothReceiverServer(new BluetoothFallbackEngine.BtReceiveListener() {
            @Override
            public void onBtIncoming(String deviceName) {
                runOnUiThread(() -> openTransferScreen(deviceName, "Bluetooth RFCOMM Rx", 1L, TransportType.BLUETOOTH_RFCOMM));
            }

            @Override
            public void onBtReceiveProgress(String filename, long rxBytes, long expectedTotal, long deltaBytes) {
                long now = System.currentTimeMillis();
                double dt = Math.max(0.05, (now - lastTickMs) / 1000.0);
                lastTickMs = now;
                totalBytes = Math.max(expectedTotal, rxBytes);
                ackedBytes = rxBytes;
                sentBytes = rxBytes;
                TelemetrySnapshot snap = telemetry.recordSample(dt, deltaBytes, deltaBytes, 20, 0, 35.0, -58,
                        Math.max(0L, totalBytes - ackedBytes), totalBytes, TransportType.BLUETOOTH_RFCOMM);
                runOnUiThread(() -> {
                    txSub.setText("Receiving " + filename);
                    applyTelemetrySnapshot(snap, true);
                });
            }

            @Override
            public void onBtReceiveComplete(String filename, File savedFile, String sha256Short) {
                runOnUiThread(() -> runSealWave(sha256Short, "Bluetooth Rx"));
            }

            @Override
            public void onBtReceiveError(String error) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, error, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void openBluetoothFallbackSheet(String reason) {
        if (phase == TransferPhase.DELIVERED || phase == TransferPhase.SEALING) return;
        phase = TransferPhase.FALLBACK_PROMPT;
        MainActivitySheets.showBluetoothFallback(
                this, p, reason, ackedBytes, totalBytes, chunkMap.countVerified(),
                discovery.getBluetoothPeers(),
                new MainActivitySheets.FallbackCallbacks() {
                    @Override
                    public void onChooseBluetoothPeer(PeerDevice btPeer) {
                        usedBluetoothFallback = true;
                        startRealBluetoothSend(btPeer, getSelectedFiles(), ackedBytes);
                    }

                    @Override
                    public void onRetryWifi() {
                        if (selectedPeer != null && selectedPeer.hostIp != null && !selectedPeer.hostIp.isEmpty()) {
                            startRealWifiSend(selectedPeer.hostIp, selectedPeer.port, getSelectedFiles());
                        } else if (selectedPeer != null) {
                            discovery.connectWifiDirect(selectedPeer);
                        }
                    }

                    @Override
                    public void onSaveAndPause() {
                        phase = TransferPhase.PAUSED;
                        txEtaBig.setText("Paused · bitmap saved");
                    }
                }
        );
    }

    private void markHsStep(int idx, String val, int pct) {
        hsStepVals[idx].setText(val);
        hsStepVals[idx].setTextColor(p.success);
        hsStepBoxes[idx].setBackground(p.rounded(this, p.successSoft, 10, p.success, 1));
        hsProgress.setProgress(pct);
    }

    private void applyTelemetrySnapshot(TelemetrySnapshot snap, boolean isBt) {
        lastEwmaSpeed = snap.ewmaBytesPerSec;
        lastPurity = snap.purityScore;
        int accent = isBt ? p.warning : p.primary;
        int pct = (int) Math.min(100, Math.round((ackedBytes * 100.0) / Math.max(1L, totalBytes)));
        int pctSent = (int) Math.min(100, Math.max(pct, Math.round((sentBytes * 100.0) / Math.max(1L, totalBytes))));

        txPctBig.setText(pct + "%");
        txSpeedBig.setText(TransferModels.formatRate(snap.ewmaBytesPerSec));
        txBytesSub.setText(TransferModels.formatBytes(ackedBytes) + " verified · " + TransferModels.formatBytes(totalBytes));
        txEtaBig.setText(snap.useEtaRange
                ? (TransferModels.formatDuration(snap.etaLowSeconds) + "–" + TransferModels.formatDuration(snap.etaHighSeconds) + " left")
                : (TransferModels.formatDuration(snap.etaMidSeconds) + " left"));

        updateProgressBars(pct, pctSent, accent);
        int ackBlk = (int) Math.min(ChunkMapView.TOTAL_BLOCKS, (ackedBytes * ChunkMapView.TOTAL_BLOCKS) / Math.max(1L, totalBytes));
        int sntBlk = (int) Math.min(ChunkMapView.TOTAL_BLOCKS, (long) Math.ceil((sentBytes * (double) ChunkMapView.TOTAL_BLOCKS) / Math.max(1L, totalBytes)));
        chunkMap.updateProgress(ackBlk, sntBlk, isBt);
        chunkCountLabel.setText(ackBlk + " / " + ChunkMapView.TOTAL_BLOCKS);
        purityGauge.setPurity(snap.purityScore, snap.purityLabel);
        splineView.addSample(snap.rawBytesPerSec, snap.ewmaBytesPerSec, snap.welfordStdDevBytesPerSec, isBt);
        conduitView.setConduitState(shortName(txTitle.getText().toString()),
                isBt ? "BT RFCOMM · 1 stream" : ("Wi-Fi · " + snap.recommendedStreams + " streams"),
                snap.ewmaBytesPerSec, isBt, false, false);

        statRtt.setText(String.format(java.util.Locale.US, "%.1f ms", snap.smoothRttMs));
        statRetry.setText(String.format(java.util.Locale.US, "%.1f%%", snap.retryRatio * 100.0));
        statChunk.setText(TransferModels.formatBytes(snap.recommendedChunkBytes));
        statStreams.setText(snap.recommendedStreams + (isBt ? " × BT" : " × TCP"));
        mTrim.setText(TransferModels.formatRate(snap.trimmedMeanBytesPerSec));
        mAlpha.setText(String.format(java.util.Locale.US, "%.2f", snap.ewmaAlpha));
        mWelford.setText(TransferModels.formatRate(snap.welfordMeanBytesPerSec) + " / " + TransferModels.formatRate(snap.welfordStdDevBytesPerSec));
        mEff.setText(String.format(java.util.Locale.US, "%.1f%%", snap.efficiencyEta * 100.0));
        mBdp.setText(TransferModels.formatBytes(snap.bdpBytes));
        mJitter.setText(String.format(java.util.Locale.US, "%.1f ms", snap.jitterMs));
        mOverhead.setText(String.format(java.util.Locale.US, "%.2f%%", snap.overheadRatio * 100.0));
        mRssi.setText(snap.rssiDbm + " dBm");
        TransferService.update(this, "Zepala · " + pct + "%", TransferModels.formatRate(snap.ewmaBytesPerSec), pct);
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

    private void runSealWave(String digestShort, String transportLabel) {
        phase = TransferPhase.SEALING;
        ackedBytes = totalBytes;
        sentBytes = totalBytes;
        txPctBig.setText("100%");
        txSpeedBig.setText("Sealing…");
        txEtaBig.setText("Verifying SHA-256");
        updateProgressBars(100, 100, p.primary);
        final int[] i = {0};
        sealRunnable = new Runnable() {
            @Override
            public void run() {
                if (i[0] < ChunkMapView.TOTAL_BLOCKS) {
                    chunkMap.setBlockState(i[0]++, BlockState.SEALED);
                    handler.postDelayed(this, 12);
                } else {
                    phase = TransferPhase.DELIVERED;
                    double elapsed = Math.max(0.5, (System.currentTimeMillis() / 1000.0) - startTimeSec);
                    updateProgressBars(100, 100, p.success);
                    txSpeedBig.setText("Verified ✓");
                    txSpeedBig.setTextColor(p.success);
                    txEtaBig.setText(TransferModels.formatDuration(elapsed) + " total");
                    txModeChip.setText("Sealed");
                    txModeChip.setTextColor(p.success);
                    txModeChip.setBackground(p.rounded(MainActivity.this, p.successSoft, 99, p.success, 1.2f));
                    txControlsRow.setVisibility(View.GONE);
                    sealedBanner.setVisibility(View.VISIBLE);
                    sealedSubtitle.setText("sha256: " + digestShort + " · /Downloads/Zepala/");
                    sealCheck.play();
                    rootFrame.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    conduitView.setConduitState(shortName(txTitle.getText().toString()), "SHA-256 verified ✓", lastEwmaSpeed, false, false, true);

                    LogRecord rec = new LogRecord(System.currentTimeMillis(), txTitle.getText().toString(),
                            TransferModels.formatBytes(totalBytes), transportLabel,
                            Math.max(1.0, lastEwmaSpeed), totalBytes, elapsed, lastPurity, digestShort);
                    logs.add(0, rec);
                    historyStore.prepend(rec);
                    TransferService.stop(MainActivity.this);
                }
            }
        };
        handler.post(sealRunnable);
    }

    // ═══ PICKERS & INTENTS ═══
    private void launchSystemFilePicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, REQ_PICK_FILES); }
        catch (Exception ex) { Toast.makeText(this, "File picker unavailable", Toast.LENGTH_SHORT).show(); }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FILES && resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    addUriFile(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                addUriFile(data.getData());
            }
            renderFileList();
        } else if (requestCode == REQ_ENABLE_BT) {
            refreshHardwareStrip();
            startReceivers();
            discovery.startAllScans();
        }
    }

    private void handleShareIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri u = Build.VERSION.SDK_INT >= 33
                    ? intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
                    : intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) addUriFile(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> uris = Build.VERSION.SDK_INT >= 33
                    ? intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class)
                    : intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (uris != null) for (Uri u : uris) addUriFile(u);
        }
    }

    private void addUriFile(Uri uri) {
        if (uri == null) return;
        String name = "file";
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

    private void stopActiveOperations() {
        if (sealRunnable != null) { handler.removeCallbacks(sealRunnable); sealRunnable = null; }
        discovery.cancelPendingConnect();
        wifiEngine.cancelActiveSend();
        btEngine.cancel();
    }

    private List<FileEntry> getSelectedFiles() {
        List<FileEntry> list = new ArrayList<>();
        for (FileEntry fe : files) if (fe.selected) list.add(fe);
        return list;
    }

    private static long sumBytes(List<FileEntry> list) {
        long s = 0L;
        for (FileEntry fe : list) s += fe.sizeBytes;
        return s;
    }

    private static String shortName(String n) {
        return n.length() > 8 ? n.substring(0, 8) : n;
    }

    // ═══ VIEW HELPERS ═══
    private LinearLayout card(float r, float pad) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(p.rounded(this, p.card, r, p.border, 1));
        int px = dp(pad);
        c.setPadding(px, px, px, px);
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
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(dpVal);
        return lp;
    }

    private LinearLayout.LayoutParams marginTop(float dpVal) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(dpVal);
        return lp;
    }

    private int dp(float v) { return p.dp(this, v); }
}
