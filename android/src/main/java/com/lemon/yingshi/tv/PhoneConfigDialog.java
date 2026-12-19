package com.lemon.yingshi.tv;

import android.graphics.*;
import android.widget.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import com.google.zxing.*;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

/** App-owned QR pairing panel; no external QR service or persistent LAN listener. */
final class PhoneConfigDialog {
    final MainActivity a;
    ConfigTransferServer server;
    MacCmsAdminServer adminServer;
    AppDialog dialog;
    final Runnable expiry = this::expire;

    void expire() {
        if (dialog != null && dialog.isShowing()) {
            dialog.dismiss();
            a.toast("二维码已过期，请重新打开手机配置");
        }
    }

    PhoneConfigDialog(MainActivity host) {
        a = host;
    }

    /**
     * Same rules as Lomen {@code LanAddresses.ipv4()}: any up non-loopback IPv4 that is not
     * link-local, ranked {@code 192.168.* > 10.* > 172.* > other}. Used for QR pairing URL host.
     */
    static List<String> lanAddresses() {
        LinkedHashSet<String> found = new LinkedHashSet<>();
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            if (en != null) {
                for (NetworkInterface nic : Collections.list(en)) {
                    boolean usable;
                    try {
                        usable = nic.isUp() && !nic.isLoopback();
                    } catch (Exception e) {
                        usable = false;
                    }
                    if (!usable) continue;
                    for (InetAddress address : Collections.list(nic.getInetAddresses())) {
                        if (!(address instanceof Inet4Address)) continue;
                        if (address.isLoopbackAddress() || address.isLinkLocalAddress()) continue;
                        String host = address.getHostAddress();
                        if (host != null && !host.isEmpty()) found.add(host);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        String wifi = wifiIpv4OrNull();
        if (wifi != null) found.add(wifi);
        collectConnectivityIps(found);
        if (found.isEmpty() && likelyEmulator()) found.add("10.0.2.15");
        ArrayList<String> list = new ArrayList<>(found);
        Collections.sort(
                list,
                (a, b) -> {
                    int ra = lanIpRank(a), rb = lanIpRank(b);
                    if (ra != rb) return Integer.compare(ra, rb);
                    return a.compareTo(b);
                });
        return list;
    }

    static String lanAddress() throws Exception {
        List<String> ips = lanAddresses();
        if (!ips.isEmpty()) return ips.get(0);
        throw new java.io.IOException("No LAN address");
    }

    /** Prefer home LAN, then 10.x (incl. emulator 10.0.2.15), then 172.x. */
    private static int lanIpRank(String ip) {
        if (ip == null) return 9;
        if (ip.startsWith("192.168.")) return 0;
        if (ip.startsWith("10.")) return 1;
        if (ip.startsWith("172.")) return 2;
        return 3;
    }

    private static void collectConnectivityIps(Set<String> into) {
        try {
            android.content.Context app =
                    MainActivity.activeActivity != null
                            ? MainActivity.activeActivity.getApplicationContext()
                            : null;
            if (app == null || android.os.Build.VERSION.SDK_INT < 21) return;
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager)
                            app.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            android.net.Network[] networks = cm.getAllNetworks();
            if (networks == null) return;
            for (android.net.Network network : networks) {
                android.net.LinkProperties props = cm.getLinkProperties(network);
                if (props == null) continue;
                for (android.net.LinkAddress la : props.getLinkAddresses()) {
                    InetAddress address = la.getAddress();
                    if (!(address instanceof Inet4Address)) continue;
                    if (address.isLoopbackAddress() || address.isLinkLocalAddress()) continue;
                    String host = address.getHostAddress();
                    if (host != null && !host.isEmpty()) into.add(host);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static String wifiIpv4OrNull() {
        try {
            android.content.Context app =
                    MainActivity.activeActivity != null
                            ? MainActivity.activeActivity.getApplicationContext()
                            : null;
            if (app == null) return null;
            android.net.wifi.WifiManager wm =
                    (android.net.wifi.WifiManager)
                            app.getSystemService(android.content.Context.WIFI_SERVICE);
            if (wm == null) return null;
            android.net.wifi.WifiInfo info = wm.getConnectionInfo();
            if (info == null) return null;
            int ipInt = info.getIpAddress();
            if (ipInt == 0) return null;
            return String.format(
                    java.util.Locale.US,
                    "%d.%d.%d.%d",
                    (ipInt & 0xff),
                    (ipInt >> 8) & 0xff,
                    (ipInt >> 16) & 0xff,
                    (ipInt >> 24) & 0xff);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean likelyEmulator() {
        String fp = android.os.Build.FINGERPRINT;
        String model = android.os.Build.MODEL;
        String product = android.os.Build.PRODUCT;
        String brand = android.os.Build.BRAND;
        String device = android.os.Build.DEVICE;
        String hardware = android.os.Build.HARDWARE;
        return (fp != null
                        && (fp.startsWith("generic")
                                || fp.startsWith("unknown")
                                || fp.contains("emulator")
                                || fp.contains("sdk_gphone")))
                || (model != null
                        && (model.contains("Emulator")
                                || model.contains("Android SDK")
                                || model.contains("sdk_gphone")))
                || (product != null
                        && (product.contains("sdk")
                                || product.contains("emulator")
                                || product.contains("google_sdk")))
                || (brand != null
                        && brand.startsWith("generic")
                        && device != null
                        && device.startsWith("generic"))
                || "goldfish".equals(hardware)
                || "ranchu".equals(hardware);
    }

    void show() {
        if (!a.isTvDevice()) {
            MobileShell.showMobileImportDialog(a);
            return;
        }
        try {
            // Same MacCMS admin portal as settings 「MacCMS 站点」QR button.
            adminServer =
                    new MacCmsAdminServer(
                            a,
                            () -> {
                                // Keep QR open after catalog push/refresh.
                                if (!a.isFinishing()) {
                                    a.toast("清单已同步，可继续修改或刷新");
                                    a.ui.removeCallbacks(expiry);
                                    a.ui.postDelayed(expiry, TimeUnit.MINUTES.toMillis(5));
                                }
                            });
            String address = adminServer.primaryUrl();
            LinearLayout panel = a.vertical();
            panel.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            TextView note =
                    a.text(
                            "手机与电视连接同一 Wi-Fi，扫码后填写远程资源清单地址并推送。同步后本页不关闭，可再次刷新清单。",
                            15,
                            MainActivity.MUTED);
            note.setLineSpacing(a.dp(3), 1f);
            panel.addView(note);
            a.gap(panel, 12);
            int qrSize =
                    Math.min(a.dp(172), Math.max(a.dp(132), Math.round(a.windowHeight() * 0.29f)));
            BitMatrix matrix =
                    new QRCodeWriter().encode(address, BarcodeFormat.QR_CODE, qrSize, qrSize);
            int[] pixels = new int[qrSize * qrSize];
            for (int y = 0; y < qrSize; y++)
                for (int x = 0; x < qrSize; x++)
                    pixels[y * qrSize + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
            ImageView qr = new ImageView(a);
            qr.setTag("config-qr");
            qr.setContentDescription("MacCMS 扫码管理二维码");
            qr.setImageBitmap(Bitmap.createBitmap(pixels, qrSize, qrSize, Bitmap.Config.ARGB_8888));
            panel.addView(qr, new LinearLayout.LayoutParams(qrSize, qrSize));
            TextView url = a.text(address, 12, MainActivity.WHITE);
            url.setTag("config-phone-address");
            url.setGravity(android.view.Gravity.CENTER);
            url.setPadding(0, a.dp(10), 0, 0);
            panel.addView(url);
            a.gap(panel, 10);
            panel.addView(
                    a.text("订阅资源清单 · 二维码有效 5 分钟 · 点「完成」后停止接收", 12, MainActivity.MUTED));
            dialog =
                    new AppDialog.Builder(a)
                            .setTitle("扫码订阅资源清单")
                            .setView(panel)
                            .setNeutralButton(
                                    "遥控输入", (d, n) -> MacCmsSettings.showCatalogDialog(a))
                            .setPositiveButton("刷新二维码", (d, n) -> a.importDialog())
                            .setNegativeButton("完成", null)
                            .create();
            dialog.setOnDismissListener(
                    d -> {
                        a.ui.removeCallbacks(expiry);
                        close();
                    });
            dialog.show();
            dialog.getButton(-2).requestFocus();
            a.ui.postDelayed(expiry, TimeUnit.MINUTES.toMillis(5));
        } catch (Exception error) {
            close();
            a.toast("未能打开扫码管理，可先使用遥控输入填写 MacCMS 地址");
            MacCmsSettings.showEditorDialog(a, null);
        }
    }

    void showLanSyncReceiver(final Runnable onUpdated) {
        if (!CloudSyncDialog.ENABLED) {
            a.toast("多端同步已停用");
            return;
        }
        if (a.privateMode) {
            a.toast("隐私空间内容严格本机隔离，不参与网络同步");
            return;
        }
        try {
            String ip = lanAddress();
            server =
                    new ConfigTransferServer(
                            null,
                            remoteJson -> {
                                String merged = CloudSyncDialog.lanSyncHandler(a).sync(remoteJson);
                                if (remoteJson != null && onUpdated != null) {
                                    a.ui.post(
                                            () -> {
                                                if (!a.isFinishing()) onUpdated.run();
                                            });
                                }
                                return merged;
                            });
            final String address = server.address(ip);
            LinearLayout panel = a.vertical();
            panel.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            TextView note =
                    a.text(
                            "保持此窗口打开（5 分钟内有效）。在同局域网的另一台设备打开「多端网络同步 → 连接局域网其他设备」，输入下方地址或扫码获取地址即可双向合并：",
                            13.5f,
                            MainActivity.MUTED);
            note.setLineSpacing(a.dp(3), 1f);
            panel.addView(note);
            a.gap(panel, 12);
            int qrSize =
                    Math.min(a.dp(172), Math.max(a.dp(132), Math.round(a.windowHeight() * 0.29f)));
            BitMatrix matrix =
                    new QRCodeWriter().encode(address, BarcodeFormat.QR_CODE, qrSize, qrSize);
            int[] pixels = new int[qrSize * qrSize];
            for (int y = 0; y < qrSize; y++)
                for (int x = 0; x < qrSize; x++)
                    pixels[y * qrSize + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
            ImageView qr = new ImageView(a);
            qr.setTag("lan-sync-qr");
            qr.setContentDescription("本机局域网同步接收二维码");
            qr.setImageBitmap(Bitmap.createBitmap(pixels, qrSize, qrSize, Bitmap.Config.ARGB_8888));
            panel.addView(qr, new LinearLayout.LayoutParams(qrSize, qrSize));
            TextView url = a.text(address, 12.5f, 0xff5ac8fa);
            url.setTag("lan-sync-address");
            url.setGravity(android.view.Gravity.CENTER);
            url.setPadding(0, a.dp(10), 0, a.dp(4));
            panel.addView(url);
            if (!a.isTvDevice()) {
                android.widget.Button copyBtn =
                        a.navButton(
                                "复制同步地址",
                                "lan-sync-copy",
                                () -> {
                                    android.content.ClipboardManager cm =
                                            (android.content.ClipboardManager)
                                                    a.getSystemService(
                                                            android.content.Context
                                                                    .CLIPBOARD_SERVICE);
                                    if (cm != null) {
                                        cm.setPrimaryClip(
                                                android.content.ClipData.newPlainText(
                                                        "Marco Movie 局域网同步", address));
                                        a.toast("已复制局域网同步地址");
                                    }
                                });
                LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(-2, a.dp(36));
                cpLp.topMargin = a.dp(6);
                panel.addView(copyBtn, cpLp);
            }
            a.gap(panel, 6);
            panel.addView(a.text("接收码有效 5 分钟 · 关闭窗口即停止监听", 12, MainActivity.MUTED));
            dialog =
                    new AppDialog.Builder(a)
                            .setTitle("本机局域网接收码")
                            .setView(panel)
                            .setPositiveButton(
                                    "刷新接收码",
                                    (d, n) -> {
                                        if (a.phoneConfig != null) a.phoneConfig.close();
                                        a.phoneConfig = new PhoneConfigDialog(a);
                                        a.phoneConfig.showLanSyncReceiver(onUpdated);
                                    })
                            .setNegativeButton("完成并关闭", null)
                            .create();
            dialog.setOnDismissListener(
                    d -> {
                        a.ui.removeCallbacks(expiry);
                        close();
                    });
            dialog.show();
            if (a.isTvDevice() && dialog.getButton(-2) != null) {
                dialog.getButton(-2).requestFocus();
            }
            a.ui.postDelayed(expiry, TimeUnit.MINUTES.toMillis(5));
        } catch (Exception error) {
            close();
            a.toast("无法获取本机局域网地址，请确认已连接 Wi-Fi 或有线局域网");
        }
    }

    void close() {
        a.ui.removeCallbacks(expiry);
        if (server != null) server.close();
        if (adminServer != null) {
            adminServer.close();
            adminServer = null;
        }
        if (a.phoneConfig == this) a.phoneConfig = null;
    }
}
