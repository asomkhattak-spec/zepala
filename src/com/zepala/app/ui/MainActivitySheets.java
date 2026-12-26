package com.zepala.app.ui;

import android.app.Activity;
import android.app.Dialog;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.zepala.app.R;
import com.zepala.app.core.TransferModels;
import com.zepala.app.core.TransferModels.PeerDevice;
import com.zepala.app.transport.LanBeaconDiscovery;
import com.zepala.app.transport.WifiTransferEngine;
import java.util.List;

/**
 * Clean native bottom sheets for real Hotspot/QR pairing + Direct IP connect,
 * and lossless Bluetooth fallback / real Bluetooth peer picking.
 */
public final class MainActivitySheets {

    public interface HotspotCallbacks {
        void onConnectDirectIp(String ip, int port);
    }

    public interface FallbackCallbacks {
        void onChooseBluetoothPeer(PeerDevice btPeer);
        void onRetryWifi();
        void onSaveAndPause();
    }

    private MainActivitySheets() {}

    public static Dialog showHotspotAndDirectConnect(
            Activity act,
            ThemePalette p,
            WifiTransferEngine wifiEngine,
            HotspotCallbacks cb
    ) {
        Dialog dlg = createSheet(act);
        LinearLayout box = container(act, p);

        LinearLayout head = row(act, Gravity.CENTER_VERTICAL);
        LinearLayout hTxt = new LinearLayout(act);
        hTxt.setOrientation(LinearLayout.VERTICAL);
        hTxt.addView(txt(act, "Hotspot QR & Direct IP", 16, p.text, p.fontBold));
        String currentIp = LanBeaconDiscovery.getLocalIpv4Address();
        TextView sub = txt(act,
                currentIp != null ? ("Listening on " + currentIp + ":" + WifiTransferEngine.DEFAULT_PORT)
                        : "Starting Local-Only Hotspot…",
                11.5f, currentIp != null ? p.success : p.textMuted, p.fontMono);
        hTxt.addView(sub);
        head.addView(hTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = chip(act, p, "Close", p.bg, p.text, p.border);
        close.setOnClickListener(v -> dlg.dismiss());
        head.addView(close);
        box.addView(head, mb(act, p, 12));

        // Real QR card
        LinearLayout qrCard = row(act, Gravity.CENTER_VERTICAL);
        qrCard.setBackground(p.rounded(act, p.bg, 14, p.border, 1));
        qrCard.setPadding(p.dp(act, 12), p.dp(act, 12), p.dp(act, 12), p.dp(act, 12));

        String initialPayload = currentIp != null
                ? ("http://" + currentIp + ":" + WifiTransferEngine.DEFAULT_PORT)
                : "zepala:local";
        QrCodeView qrView = new QrCodeView(act, initialPayload);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(p.dp(act, 124), p.dp(act, 124));
        qLp.rightMargin = p.dp(act, 12);
        qrCard.addView(qrView, qLp);

        LinearLayout creds = new LinearLayout(act);
        creds.setOrientation(LinearLayout.VERTICAL);
        creds.addView(txt(act, "SSID", 9.5f, p.textMuted, p.fontMono));
        TextView ssidTv = txt(act, "Tap Start Hotspot", 12.5f, p.text, p.fontBold);
        creds.addView(ssidTv, mb(act, p, 6));
        creds.addView(txt(act, "WPA2 PASSWORD", 9.5f, p.textMuted, p.fontMono));
        TextView passTv = txt(act, "—", 12.5f, p.text, p.fontBold);
        creds.addView(passTv, mb(act, p, 6));
        creds.addView(txt(act, "YOUR IP", 9.5f, p.textMuted, p.fontMono));
        TextView ipTv = txt(act, currentIp != null ? currentIp : "Not on Wi-Fi", 12f, p.primary, p.fontMono);
        creds.addView(ipTv);
        qrCard.addView(creds, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(qrCard, mb(act, p, 10));

        TextView startApBtn = chip(act, p, "Start Local-Only Hotspot", p.primary, p.onPrimary, p.primary);
        startApBtn.setGravity(Gravity.CENTER);
        startApBtn.setPadding(p.dp(act, 12), p.dp(act, 11), p.dp(act, 12), p.dp(act, 11));
        startApBtn.setOnClickListener(v -> {
            sub.setText("Starting Local-Only Hotspot…");
            sub.setTextColor(p.textMuted);
            wifiEngine.startLocalOnlyHotspot(new WifiTransferEngine.HotspotListener() {
                @Override
                public void onHotspotReady(String ssid, String passphrase, String qrPayload, int port) {
                    act.runOnUiThread(() -> {
                        sub.setText("Hotspot active · Port " + port);
                        sub.setTextColor(p.success);
                        ssidTv.setText(ssid);
                        passTv.setText(passphrase);
                        String apIp = LanBeaconDiscovery.getLocalIpv4Address();
                        if (apIp != null) ipTv.setText(apIp);
                        qrView.setPayload(qrPayload);
                    });
                }

                @Override
                public void onHotspotError(String message) {
                    act.runOnUiThread(() -> {
                        sub.setText(message);
                        sub.setTextColor(p.warning);
                    });
                }
            });
        });
        box.addView(startApBtn, mb(act, p, 12));

        // Direct IP connect (when router blocks UDP broadcasts)
        box.addView(txt(act, "CONNECT BY FRIEND'S IP", 10f, p.textMuted, p.fontMono), mb(act, p, 6));
        LinearLayout ipRow = row(act, Gravity.CENTER_VERTICAL);
        EditText ipInput = new EditText(act);
        ipInput.setHint("192.168.43.1");
        ipInput.setTextColor(p.text);
        ipInput.setHintTextColor(p.textMuted);
        ipInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        ipInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        ipInput.setSingleLine(true);
        ipInput.setPadding(p.dp(act, 12), p.dp(act, 10), p.dp(act, 12), p.dp(act, 10));
        ipInput.setBackground(p.rounded(act, p.bg, 10, p.border, 1));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        iLp.rightMargin = p.dp(act, 8);
        ipRow.addView(ipInput, iLp);

        TextView goBtn = chip(act, p, "Connect", p.text, p.card, p.text);
        goBtn.setPadding(p.dp(act, 14), p.dp(act, 11), p.dp(act, 14), p.dp(act, 11));
        goBtn.setOnClickListener(v -> {
            String raw = ipInput.getText().toString().trim();
            if (raw.isEmpty()) {
                ipInput.setError("Enter peer IP");
                return;
            }
            dlg.dismiss();
            cb.onConnectDirectIp(raw, WifiTransferEngine.DEFAULT_PORT);
        });
        ipRow.addView(goBtn);
        box.addView(ipRow);

        dlg.setContentView(box);
        dlg.show();
        return dlg;
    }

    public static Dialog showBluetoothFallback(
            Activity act,
            ThemePalette p,
            String reason,
            long savedBytes,
            long totalBytes,
            int savedBlocks,
            List<PeerDevice> realBtPeers,
            FallbackCallbacks cb
    ) {
        Dialog dlg = createSheet(act);
        LinearLayout box = container(act, p);

        box.addView(txt(act, "WI-FI INTERRUPTED · PROGRESS SAFE", 10.5f, p.warning, p.fontMono), mb(act, p, 4));
        box.addView(txt(act, "Finish transfer with Bluetooth?", 17, p.text, p.fontBold), mb(act, p, 4));
        box.addView(txt(act, reason, 12f, p.textMuted, p.fontRegular), mb(act, p, 12));

        long remain = Math.max(0L, totalBytes - savedBytes);
        LinearLayout sum = new LinearLayout(act);
        sum.setOrientation(LinearLayout.VERTICAL);
        sum.setBackground(p.rounded(act, p.bg, 12, p.border, 1));
        sum.setPadding(p.dp(act, 12), p.dp(act, 10), p.dp(act, 12), p.dp(act, 10));
        LinearLayout sRow = row(act, Gravity.CENTER_VERTICAL);
        sRow.addView(txt(act, TransferModels.formatBytes(savedBytes) + " saved (" + savedBlocks + "/60)", 12f, p.success, p.fontBold),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sRow.addView(txt(act, TransferModels.formatBytes(remain) + " left", 11.5f, p.textMuted, p.fontMono));
        sum.addView(sRow, mb(act, p, 6));

        FrameLayout bar = new FrameLayout(act);
        bar.setBackground(p.rounded(act, p.border, 99, 0, 0));
        View fill = new View(act);
        fill.setBackground(p.rounded(act, p.success, 99, 0, 0));
        float frac = totalBytes > 0 ? Math.min(1f, (float) savedBytes / totalBytes) : 0f;
        bar.addView(fill, new FrameLayout.LayoutParams(p.dp(act, Math.max(6f, 290f * frac)), p.dp(act, 7)));
        sum.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, p.dp(act, 7)));
        box.addView(sum, mb(act, p, 12));

        if (realBtPeers.isEmpty()) {
            box.addView(txt(act, "No paired/nearby Bluetooth devices found yet. Enable Bluetooth and run Scan first.",
                    11.5f, p.textMuted, p.fontRegular), mb(act, p, 10));
        } else {
            box.addView(txt(act, "SELECT BLUETOOTH DEVICE", 10f, p.textMuted, p.fontMono), mb(act, p, 6));
            int limit = Math.min(realBtPeers.size(), 4);
            for (int i = 0; i < limit; i++) {
                PeerDevice btPeer = realBtPeers.get(i);
                TextView btn = chip(act, p, "Send via BT → " + btPeer.name, p.primary, p.onPrimary, p.primary);
                btn.setGravity(Gravity.CENTER);
                btn.setPadding(p.dp(act, 12), p.dp(act, 11), p.dp(act, 12), p.dp(act, 11));
                btn.setOnClickListener(v -> {
                    dlg.dismiss();
                    cb.onChooseBluetoothPeer(btPeer);
                });
                box.addView(btn, mb(act, p, 8));
            }
        }

        LinearLayout sec = row(act, Gravity.CENTER_VERTICAL);
        TextView retry = chip(act, p, "Retry Wi-Fi", p.bg, p.text, p.border);
        retry.setGravity(Gravity.CENTER);
        retry.setPadding(p.dp(act, 12), p.dp(act, 11), p.dp(act, 12), p.dp(act, 11));
        retry.setOnClickListener(v -> {
            dlg.dismiss();
            cb.onRetryWifi();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rlp.rightMargin = p.dp(act, 8);
        sec.addView(retry, rlp);

        TextView pause = chip(act, p, "Save & pause", p.bg, p.textMuted, p.border);
        pause.setGravity(Gravity.CENTER);
        pause.setPadding(p.dp(act, 12), p.dp(act, 11), p.dp(act, 12), p.dp(act, 11));
        pause.setOnClickListener(v -> {
            dlg.dismiss();
            cb.onSaveAndPause();
        });
        sec.addView(pause, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(sec);

        dlg.setContentView(box);
        dlg.show();
        return dlg;
    }

    private static Dialog createSheet(Activity act) {
        Dialog dlg = new Dialog(act, R.style.Theme_Zepala_BottomSheet);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dlg;
    }

    private static LinearLayout container(Activity act, ThemePalette p) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(p.topRoundedSheet(act, p.card, 24));
        box.setPadding(p.dp(act, 18), p.dp(act, 12), p.dp(act, 18), p.dp(act, 22));
        View handle = new View(act);
        handle.setBackground(p.rounded(act, p.border, 99, 0, 0));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(p.dp(act, 40), p.dp(act, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = p.dp(act, 12);
        box.addView(handle, hlp);
        return box;
    }

    private static LinearLayout row(Activity act, int gravity) {
        LinearLayout l = new LinearLayout(act);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(gravity);
        return l;
    }

    private static TextView txt(Activity act, String s, float sp, int color, android.graphics.Typeface tf) {
        TextView tv = new TextView(act);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(tf);
        return tv;
    }

    private static TextView chip(Activity act, ThemePalette p, String s, int fill, int textColor, int stroke) {
        TextView tv = txt(act, s, 12f, textColor, p.fontBold);
        tv.setBackground(p.rounded(act, fill, 99, stroke, stroke == fill ? 0 : 1));
        tv.setPadding(p.dp(act, 12), p.dp(act, 8), p.dp(act, 12), p.dp(act, 8));
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    private static LinearLayout.LayoutParams mb(Activity act, ThemePalette p, float dp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = p.dp(act, dp);
        return lp;
    }
}
