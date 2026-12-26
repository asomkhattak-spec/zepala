package com.zepala.app.transport;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import com.zepala.app.core.TransferModels.PeerDevice;
import com.zepala.app.core.TransferModels.TransportType;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Real offline UDP broadcast beacon discovery on port 53318.
 * Works immediately when two phones share a Local-Only Hotspot, mobile hotspot,
 * Wi-Fi Direct group, or home/office Wi-Fi router — zero internet needed.
 */
public final class LanBeaconDiscovery {

    public static final int BEACON_PORT = 53318;
    private static final String BEACON_PREFIX = "ZEPALA_V2|";
    private static final long PEER_TTL_MS = 12_000L;
    private static final long BROADCAST_INTERVAL_MS = 2_000L;

    public interface Listener {
        void onLanPeersUpdated(List<PeerDevice> peers);
    }

    private final Context context;
    private final String instanceId = UUID.randomUUID().toString().substring(0, 8);
    private final String deviceName;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Map<String, PeerEntry> discovered = new ConcurrentHashMap<>();

    private DatagramSocket rxSocket;
    private WifiManager.MulticastLock multicastLock;
    private Thread rxThread;
    private Thread txThread;
    private Listener listener;
    private volatile boolean visible = true;

    private static final class PeerEntry {
        final PeerDevice device;
        final long lastSeenMs;

        PeerEntry(PeerDevice device, long lastSeenMs) {
            this.device = device;
            this.lastSeenMs = lastSeenMs;
        }
    }

    public LanBeaconDiscovery(Context context) {
        this.context = context.getApplicationContext();
        String model = Build.MODEL == null ? "Android" : Build.MODEL.trim().replace("|", " ");
        String mfg = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim().replace("|", " ");
        this.deviceName = (!mfg.isEmpty() && !model.toLowerCase().startsWith(mfg.toLowerCase()))
                ? (capitalize(mfg) + " " + model) : model;
    }

    public String getDeviceName() {
        return deviceName;
    }

    public void setVisible(boolean visible) {
        this.visible = visible;
    }

    public void start(Listener listener) {
        this.listener = listener;
        if (running.getAndSet(true)) {
            triggerBurstNow();
            return;
        }
        acquireMulticastLock();

        rxThread = new Thread(this::listenLoop, "zepala-udp-rx");
        rxThread.setDaemon(true);
        rxThread.start();

        txThread = new Thread(this::broadcastLoop, "zepala-udp-tx");
        txThread.setDaemon(true);
        txThread.start();
    }

    public void triggerBurstNow() {
        if (!running.get()) return;
        new Thread(this::sendBeaconOnce, "zepala-udp-burst").start();
    }

    public void stop() {
        running.set(false);
        try {
            if (rxSocket != null) {
                rxSocket.close();
                rxSocket = null;
            }
        } catch (Exception ignored) {
        }
        releaseMulticastLock();
    }

    public List<PeerDevice> getCurrentPeers() {
        long now = System.currentTimeMillis();
        List<PeerDevice> out = new ArrayList<>();
        for (Map.Entry<String, PeerEntry> e : discovered.entrySet()) {
            if (now - e.getValue().lastSeenMs <= PEER_TTL_MS) {
                out.add(e.getValue().device);
            } else {
                discovered.remove(e.getKey());
            }
        }
        return out;
    }

    private void listenLoop() {
        try {
            rxSocket = new DatagramSocket(null);
            rxSocket.setReuseAddress(true);
            rxSocket.setBroadcast(true);
            rxSocket.bind(new InetSocketAddress(BEACON_PORT));
            byte[] buf = new byte[512];
            while (running.get()) {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                rxSocket.receive(pkt);
                String msg = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), StandardCharsets.UTF_8).trim();
                if (!msg.startsWith(BEACON_PREFIX)) {
                    continue;
                }
                String[] parts = msg.split("\\|");
                if (parts.length < 4) {
                    continue;
                }
                String peerId = parts[1];
                if (instanceId.equals(peerId)) {
                    continue; // ignore own echo
                }
                String name = parts[2].trim();
                int port = WifiTransferEngine.DEFAULT_PORT;
                try {
                    port = Integer.parseInt(parts[3].trim());
                } catch (Exception ignored) {
                }
                String ip = pkt.getAddress().getHostAddress();
                if (ip == null || ip.startsWith("127.")) {
                    continue;
                }
                String btAddr = parts.length >= 5 ? parts[4].trim() : "";
                int rssi = estimateLocalRssi();
                PeerDevice dev = new PeerDevice(
                        "lan:" + peerId,
                        name.isEmpty() ? ("Zepala " + ip) : name,
                        btAddr,
                        ip,
                        port,
                        "Wi-Fi LAN · " + ip,
                        rssi,
                        TransportType.LOCAL_HOTSPOT,
                        !btAddr.isEmpty(),
                        false
                );
                discovered.put(peerId, new PeerEntry(dev, System.currentTimeMillis()));
                notifyListener();
            }
        } catch (Exception ignored) {
        }
    }

    private void broadcastLoop() {
        while (running.get()) {
            if (visible) {
                sendBeaconOnce();
            }
            // Prune expired peers periodically
            notifyListener();
            try {
                Thread.sleep(BROADCAST_INTERVAL_MS);
            } catch (InterruptedException ie) {
                break;
            }
        }
    }

    private void sendBeaconOnce() {
        String payload = BEACON_PREFIX + instanceId + "|" + deviceName + "|" + WifiTransferEngine.DEFAULT_PORT + "|";
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        try (DatagramSocket s = new DatagramSocket()) {
            s.setBroadcast(true);
            // Send to global broadcast 255.255.255.255
            try {
                s.send(new DatagramPacket(bytes, bytes.length, InetAddress.getByName("255.255.255.255"), BEACON_PORT));
            } catch (Exception ignored) {
            }
            // Send to every interface-directed broadcast address (vital for Android hotspots & Wi-Fi Direct!)
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                    InetAddress bc = ia.getBroadcast();
                    if (bc instanceof Inet4Address) {
                        try {
                            s.send(new DatagramPacket(bytes, bytes.length, bc, BEACON_PORT));
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void notifyListener() {
        Listener l = this.listener;
        if (l == null) return;
        List<PeerDevice> snapshot = getCurrentPeers();
        mainHandler.post(() -> l.onLanPeersUpdated(snapshot));
    }

    private int estimateLocalRssi() {
        try {
            WifiManager wm = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wm.getConnectionInfo() != null) {
                int r = wm.getConnectionInfo().getRssi();
                if (r < -10 && r > -120) return r;
            }
        } catch (Exception ignored) {
        }
        return -52;
    }

    public static String getLocalIpv4Address() {
        try {
            String fallback = null;
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                String name = nif.getName().toLowerCase();
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String ip = a.getHostAddress();
                        if (ip == null) continue;
                        if (name.contains("ap") || name.contains("p2p") || name.contains("swlan") || name.contains("wlan")) {
                            return ip;
                        }
                        if (a.isSiteLocalAddress() && fallback == null) {
                            fallback = ip;
                        }
                    }
                }
            }
            return fallback;
        } catch (Exception ex) {
            return null;
        }
    }

    private void acquireMulticastLock() {
        try {
            WifiManager wm = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
            if (wm != null && multicastLock == null) {
                multicastLock = wm.createMulticastLock("zepala:udp");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Exception ignored) {
        }
    }

    private void releaseMulticastLock() {
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
            multicastLock = null;
        } catch (Exception ignored) {
        }
    }

    private static String capitalize(String s) {
        if (s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
