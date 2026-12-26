package com.zepala.app.transport;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import com.zepala.app.core.TransferModels.PeerDevice;
import com.zepala.app.core.TransferModels.TransportType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Coordinates real hardware peer discovery across Wi-Fi Direct, local UDP LAN beacons,
 * and Classic Bluetooth without any placeholder or demo entries.
 */
public final class DiscoveryCoordinator {

    public interface Callback {
        void onPeersChanged(List<PeerDevice> mergedPeers, int lanCount, int p2pCount, int btCount);
        void onScanStatus(String message, boolean active);
        void onP2pGroupReady(String groupOwnerIp);
        void onP2pConnectFailed(String reason);
    }

    private final Context ctx;
    private final LanBeaconDiscovery lan;
    private final BluetoothFallbackEngine bt;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Callback cb;

    private final Map<String, PeerDevice> lanPeers = new LinkedHashMap<>();
    private final Map<String, PeerDevice> p2pPeers = new LinkedHashMap<>();
    private final Map<String, PeerDevice> btPeers = new LinkedHashMap<>();

    private WifiP2pManager p2pMgr;
    private WifiP2pManager.Channel p2pChannel;
    private BroadcastReceiver p2pRx;
    private BroadcastReceiver btRx;
    private boolean receiversRegistered = false;
    private boolean waitingForP2pGroup = false;
    private boolean scanning = false;

    public DiscoveryCoordinator(Context context, LanBeaconDiscovery lan, BluetoothFallbackEngine bt, Callback cb) {
        this.ctx = context.getApplicationContext();
        this.lan = lan;
        this.bt = bt;
        this.cb = cb;
    }

    public void initReceivers() {
        if (receiversRegistered) return;
        receiversRegistered = true;

        try {
            p2pMgr = (WifiP2pManager) ctx.getSystemService(Context.WIFI_P2P_SERVICE);
            if (p2pMgr != null) {
                p2pChannel = p2pMgr.initialize(ctx, Looper.getMainLooper(), null);
            }
        } catch (Exception ignored) {
        }

        p2pRx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                String action = intent.getAction();
                if (WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION.equals(action)) {
                    fetchWifiDirectPeers();
                } else if (WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION.equals(action)) {
                    handleP2pConnectionChanged();
                }
            }
        };
        IntentFilter pf = new IntentFilter();
        pf.addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION);
        pf.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
        pf.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
        registerCompat(p2pRx, pf);

        btRx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                String action = intent.getAction();
                if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                    handleBtFound(intent);
                } else if (android.bluetooth.BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                    scanning = false;
                    emitPeers();
                    cb.onScanStatus(buildSummaryStatus(), false);
                }
            }
        };
        IntentFilter bf = new IntentFilter();
        bf.addAction(BluetoothDevice.ACTION_FOUND);
        bf.addAction(android.bluetooth.BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        registerCompat(btRx, bf);
    }

    public void startAllScans() {
        initReceivers();
        scanning = true;
        cb.onScanStatus("Scanning Wi-Fi Direct, LAN & Bluetooth…", true);

        // 1. Start/pulse LAN UDP beacon listener
        lan.start(list -> {
            lanPeers.clear();
            for (PeerDevice d : list) {
                lanPeers.put(d.id, d);
            }
            emitPeers();
        });
        lan.triggerBurstNow();

        // 2. Refresh paired Bluetooth devices & run active classic scan
        btPeers.clear();
        for (PeerDevice paired : bt.getBondedPeers()) {
            btPeers.put(paired.id, paired);
        }
        emitPeers();
        bt.startClassicDiscovery();

        // 3. Start Wi-Fi Direct discovery
        if (p2pMgr != null && p2pChannel != null) {
            try {
                p2pMgr.discoverPeers(p2pChannel, new WifiP2pManager.ActionListener() {
                    @Override
                    public void onSuccess() {
                        fetchWifiDirectPeers();
                    }

                    @Override
                    public void onFailure(int reason) {
                        String msg = reason == WifiP2pManager.P2P_UNSUPPORTED ? "Wi-Fi Direct unsupported"
                                : (reason == WifiP2pManager.BUSY ? "Wi-Fi Direct busy" : "Enable Wi-Fi & Location for Direct scan");
                        cb.onScanStatus(msg, scanning);
                    }
                });
            } catch (SecurityException se) {
                cb.onScanStatus("Grant Nearby & Location access to scan Wi-Fi Direct", false);
            }
        }

        main.postDelayed(() -> {
            if (scanning) {
                scanning = false;
                cb.onScanStatus(buildSummaryStatus(), false);
                emitPeers();
            }
        }, 12_000L);
    }

    public void connectWifiDirect(PeerDevice peer) {
        if (p2pMgr == null || p2pChannel == null) {
            cb.onP2pConnectFailed("Wi-Fi Direct unavailable on this device");
            return;
        }
        waitingForP2pGroup = true;
        WifiP2pConfig cfg = new WifiP2pConfig();
        cfg.deviceAddress = peer.deviceAddress;
        try {
            p2pMgr.connect(p2pChannel, cfg, new WifiP2pManager.ActionListener() {
                @Override
                public void onSuccess() {
                    cb.onScanStatus("Forming Wi-Fi Direct group…", true);
                    main.postDelayed(() -> {
                        if (waitingForP2pGroup) {
                            handleP2pConnectionChanged();
                        }
                    }, 3000L);
                }

                @Override
                public void onFailure(int reason) {
                    waitingForP2pGroup = false;
                    cb.onP2pConnectFailed("Wi-Fi Direct link failed (code " + reason + ")");
                }
            });
        } catch (SecurityException se) {
            waitingForP2pGroup = false;
            cb.onP2pConnectFailed("Missing Wi-Fi Direct permission");
        }
    }

    public void cancelPendingConnect() {
        waitingForP2pGroup = false;
    }

    public void shutdown() {
        lan.stop();
        bt.stopClassicDiscovery();
        if (receiversRegistered) {
            try { ctx.unregisterReceiver(p2pRx); } catch (Exception ignored) {}
            try { ctx.unregisterReceiver(btRx); } catch (Exception ignored) {}
            receiversRegistered = false;
        }
    }

    public List<PeerDevice> getBluetoothPeers() {
        return new ArrayList<>(btPeers.values());
    }

    private void fetchWifiDirectPeers() {
        if (p2pMgr == null || p2pChannel == null) return;
        try {
            p2pMgr.requestPeers(p2pChannel, list -> {
                p2pPeers.clear();
                if (list != null) {
                    for (WifiP2pDevice dev : list.getDeviceList()) {
                        String id = "p2p:" + dev.deviceAddress;
                        String label = (dev.deviceName == null || dev.deviceName.trim().isEmpty())
                                ? dev.deviceAddress : dev.deviceName.trim();
                        p2pPeers.put(id, new PeerDevice(
                                id, label, dev.deviceAddress, "",
                                WifiTransferEngine.DEFAULT_PORT,
                                "Wi-Fi Direct · " + p2pStatusWord(dev.status),
                                -50, TransportType.WIFI_DIRECT, false, false
                        ));
                    }
                }
                emitPeers();
            });
        } catch (SecurityException ignored) {
        }
    }

    private void handleP2pConnectionChanged() {
        if (!waitingForP2pGroup || p2pMgr == null || p2pChannel == null) return;
        try {
            p2pMgr.requestConnectionInfo(p2pChannel, (WifiP2pInfo info) -> {
                if (info != null && info.groupFormed && info.groupOwnerAddress != null) {
                    waitingForP2pGroup = false;
                    cb.onP2pGroupReady(info.groupOwnerAddress.getHostAddress());
                }
            });
        } catch (SecurityException ignored) {
        }
    }

    private void handleBtFound(Intent intent) {
        BluetoothDevice dev = Build.VERSION.SDK_INT >= 33
                ? intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class)
                : intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        if (dev == null) return;
        String addr = dev.getAddress();
        if (addr == null || addr.isEmpty()) return;
        short rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, (short) -68);
        String name = null;
        try {
            name = dev.getName();
        } catch (SecurityException ignored) {
        }
        String label = (name == null || name.trim().isEmpty()) ? ("BT " + addr) : name.trim();
        String id = "bt:" + addr;
        btPeers.put(id, new PeerDevice(
                id, label, addr, "", 0,
                "Bluetooth · " + rssi + " dBm",
                rssi, TransportType.BLUETOOTH_RFCOMM, true, false
        ));
        emitPeers();
    }

    private void emitPeers() {
        List<PeerDevice> merged = new ArrayList<>();
        merged.addAll(lanPeers.values());
        merged.addAll(p2pPeers.values());
        merged.addAll(btPeers.values());
        cb.onPeersChanged(merged, lanPeers.size(), p2pPeers.size(), btPeers.size());
    }

    private String buildSummaryStatus() {
        int total = lanPeers.size() + p2pPeers.size() + btPeers.size();
        if (total == 0) {
            return "No nearby devices found · Tap Scan";
        }
        return lanPeers.size() + " LAN · " + p2pPeers.size() + " Direct · " + btPeers.size() + " BT";
    }

    private void registerCompat(BroadcastReceiver rx, IntentFilter f) {
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(rx, f, Context.RECEIVER_EXPORTED);
        } else {
            ctx.registerReceiver(rx, f);
        }
    }

    private static String p2pStatusWord(int status) {
        switch (status) {
            case WifiP2pDevice.CONNECTED: return "Connected";
            case WifiP2pDevice.INVITED: return "Invited";
            case WifiP2pDevice.AVAILABLE: return "Ready";
            default: return "Nearby";
        }
    }
}
