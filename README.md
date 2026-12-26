# Zepala — Offline Wi-Fi & Bluetooth File Sharing (Android)

**Zepala** is a pure, zero-dependency, 100% offline Android APK built for ultra-fast peer-to-peer file sharing over **Wi-Fi Direct / Local-Only Hotspot**, with a math-driven real-time telemetry engine, **60-block CRC32C verification map**, **ECDH P-256 + AES-256-GCM encryption**, and lossless **Classic Bluetooth RFCOMM fallback**.

## Download & Install
Download **[Zepala-2.0.0.apk](https://github.com/asomkhattak-spec/zepala/raw/main/releases/Zepala-2.0.0.apk)** (Android 8.0+) directly on your phone and tap to install (or via ADB: `adb install -r Zepala-2.0.0.apk`).

You can also browse the file at [`releases/Zepala-2.0.0.apk`](https://github.com/asomkhattak-spec/zepala/blob/main/releases/Zepala-2.0.0.apk) or view the **[v2.0.0 release](https://github.com/asomkhattak-spec/zepala/releases/tag/v2.0.0)**.

## Highlights (v2.0.0 — 100% Real Radios, Zero Fake Data)
- **3 Real Simultaneous Discovery Engines:**
  1. **Wi-Fi Direct (`WifiP2pManager`):** Real peer discovery, real `connect()` group negotiation, and `groupOwnerAddress` socket binding.
  2. **Local Wi-Fi / Hotspot UDP Beacons (Port `53318`):** Instant automatic peer discovery across any shared router, hotspot, or Local-Only Hotspot with real IP addresses.
  3. **Classic Bluetooth (`ACTION_FOUND` + Bonded Devices):** Real nearby Bluetooth discovery with live `RSSI dBm` and bi-directional **RFCOMM ServerSocket** receive support.
- **Direct IP & Local-Only Hotspot QR:** Tap **Hotspot / IP** to spin up a real hotspot with a pure-Java scannable QR code (`WIFI:T:WPA;...`) and your phone's real local IPv4 address — or type a friend's IP to connect directly over TCP port `53317`.
- **1-Tap Hardware Readiness Fixes:** Detects missing runtime permissions, Wi-Fi off, Location off, or Bluetooth off and gives 1-tap buttons to fix each.
- **Unified Share Screen:** Simultaneously visible to receive and ready to send with the real system multi-file picker (`ACTION_OPEN_DOCUMENT`) + Share-Sheet (`ACTION_SEND` / `SEND_MULTIPLE`).
- **4-Step Pure-Connection Health Gate:**
  1. Ephemeral **ECDH P-256** key exchange + **6-digit visual pairing code**
  2. **5-ping RTT & jitter burst**
  3. **128 KB Echo CRC32 probe** (detects AP isolation or silent corruption immediately)
  4. Receiver **`StatFs` free-disk check** before sending large videos
- **Real-Time Telemetry Math Engine (`TelemetryEngine.java`):**
  - Separates raw socket throughput vs. ACK-verified disk goodput
  - **20% Trimmed Rolling Mean** (`N = 10` window) for burst/flush spike rejection
  - **Adaptive EWMA smoothing** (`α = 0.35` on >30% step shifts, `α = 0.15` steady)
  - **Welford's online variance** (`μ`, `σ`, `CV`) driving honest adaptive `ETA ±σ` bands
  - **Link Purity Score** (`0–100` radial gauge combining jitter, retry ratio, RSSI, and efficiency `η`)
  - **BDP Dynamic Chunk Auto-Tuner** (`64 KB–1 MB` on Wi-Fi, `8 KB–32 KB` on Bluetooth)
- **Confidence-First Native Animations:** Vector launch splash, proximity radar sweep, speed-scaled packet conduit, dual-layer progress bar, live Bezier speed spline + `±σ` confidence ribbon, left-to-right emerald **SHA-256 seal wave**, and self-drawing verified checkmark.
- **Lossless Bluetooth Fallback:** When Wi-Fi drops or fails the health gate, verified blocks stay locked on disk and a calm bottom sheet offers **Finish with Bluetooth (16 KB chunks)**, **Retry Wi-Fi**, or **Save & pause**.

## Build & Verify
```bash
./build.sh
```
Runs all **23 JVM core unit tests**, compiles resources with `aapt2`, compiles Java against `android-35`, dexes with `d8`, zip-aligns, signs with `apksigner`, and outputs:

`build/Zepala-1.0.0.apk`

## Install on Android (8.0+)
```bash
adb install -r build/Zepala-1.0.0.apk
```
*(Or copy `Zepala-1.0.0.apk` onto your phone and tap to install.)*

## Why Zero External Libraries?
Zepala uses pure Android SDK APIs directly (`WifiManager.LocalOnlyHotspot`, `WifiP2pManager`, `Network.bindSocket()`, `BluetoothAdapter` RFCOMM, `ForegroundService`, hardware-accelerated `Canvas` views, `javax.crypto` ECDH/AES-GCM, and a built-in pure-Java QR encoder) — resulting in a tiny, fast-launching, completely offline, zero-tracker APK.
