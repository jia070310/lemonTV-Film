package com.lemon.yingshi.tv;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * LAN admin portal for phone QR management of MacCMS servers (name / URL / test / save / list).
 * Mirrors Lomen {@code MacCmsAdminServer} APIs against Marco prefs + import path.
 */
final class MacCmsAdminServer implements Closeable {
    private static final int PORT_START = 18765;
    private static final int PORT_END = 18774;

    final MainActivity a;
    final ServerSocket socket;
    volatile boolean closed;
    /** Optional UI hook after phone push-save / select imports a MacCMS site. */
    final Runnable onApplied;
    final ThreadPoolExecutor requests =
            new ThreadPoolExecutor(
                    0,
                    4,
                    10,
                    TimeUnit.SECONDS,
                    new SynchronousQueue<Runnable>(),
                    r -> {
                        Thread t = new Thread(r, "maccms-admin");
                        t.setDaemon(true);
                        return t;
                    });

    MacCmsAdminServer(MainActivity activity) throws IOException {
        this(activity, null);
    }

    MacCmsAdminServer(MainActivity activity, Runnable onApplied) throws IOException {
        a = activity;
        this.onApplied = onApplied;
        IOException last = null;
        ServerSocket bound = null;
        for (int port = PORT_START; port <= PORT_END; port++) {
            try {
                ServerSocket s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress("0.0.0.0", port));
                bound = s;
                break;
            } catch (IOException e) {
                last = e;
            }
        }
        if (bound == null) {
            throw last != null ? last : new IOException("无法启动资源管理服务");
        }
        socket = bound;
        Thread accept =
                new Thread(
                        () -> {
                            while (!closed) {
                                try {
                                    Socket client = socket.accept();
                                    try {
                                        requests.execute(() -> serve(client));
                                    } catch (Exception full) {
                                        try {
                                            client.close();
                                        } catch (Exception ignored) {
                                        }
                                    }
                                } catch (IOException e) {
                                    if (!closed) close();
                                }
                            }
                        },
                        "maccms-admin-accept");
        accept.setDaemon(true);
        accept.start();
    }

    int port() {
        return socket.getLocalPort();
    }

    List<String> listenUrls() {
        List<String> urls = new ArrayList<>();
        for (String ip : PhoneConfigDialog.lanAddresses()) {
            urls.add("http://" + ip + ":" + port() + "/");
        }
        if (urls.isEmpty()) urls.add("http://10.0.2.15:" + port() + "/");
        return urls;
    }

    String primaryUrl() {
        List<String> urls = listenUrls();
        return urls.isEmpty() ? "" : urls.get(0);
    }

    @Override
    public void close() {
        closed = true;
        try {
            socket.close();
        } catch (Exception ignored) {
        }
        requests.shutdownNow();
    }

    private void serve(Socket client) {
        try (Socket s = client) {
            s.setSoTimeout(60000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            InetAddress peer = s.getInetAddress();
            if (!ConfigTransferServer.isAllowedLanPeer(peer)) {
                reply(out, 403, "text/plain; charset=utf-8", "仅允许局域网访问");
                return;
            }
            String requestLine = ConfigTransferServer.line(in, 4096);
            String[] first = requestLine.split(" ");
            if (first.length != 3) return;
            Map<String, String> headers = new HashMap<>();
            int total = 0;
            for (; ; ) {
                String row = ConfigTransferServer.line(in, 4096);
                total += row.length();
                if (total > 16384) throw new IOException("Header limit");
                if (row.isEmpty()) break;
                int colon = row.indexOf(':');
                if (colon > 0) {
                    headers.put(
                            row.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            row.substring(colon + 1).trim());
                }
            }
            String method = first[0];
            String rawTarget = first[1];
            String reqPath = rawTarget;
            int qIdx = rawTarget.indexOf('?');
            if (qIdx >= 0) reqPath = rawTarget.substring(0, qIdx);
            if (reqPath.isEmpty()) reqPath = "/";
            if ("OPTIONS".equals(method)) {
                reply(out, 200, "text/plain; charset=utf-8", "");
                return;
            }
            if ("GET".equals(method) && ("/".equals(reqPath) || "/index.html".equals(reqPath))) {
                reply(out, 200, "text/html; charset=utf-8", loadAdminHtml());
                return;
            }
            if ("GET".equals(method) && "/api/state".equals(reqPath)) {
                reply(out, 200, "application/json; charset=utf-8", stateJson());
                return;
            }
            if (!"POST".equals(method)) {
                reply(out, 405, "text/plain; charset=utf-8", "请求方式不支持");
                return;
            }
            int contentLength = 0;
            try {
                String cl = headers.get("content-length");
                if (cl != null && !cl.isEmpty()) contentLength = Integer.parseInt(cl);
            } catch (Exception ignored) {
            }
            if (contentLength < 0 || contentLength > 256 * 1024) {
                reply(out, 413, "text/plain; charset=utf-8", "请求过大");
                return;
            }
            byte[] bodyBytes = readFully(in, contentLength);
            String bodyText = new String(bodyBytes, StandardCharsets.UTF_8);
            JSONObject body = parseJsonBody(bodyText);
            // Catalog file URL — do not use MacCmsBridge.normalizeBaseUrl (it strips paths).
            String catalogUrl = MacCmsCatalog.normalizeCatalogUrl(body.optString("url", ""));
            try {
                if ("/api/test".equals(reqPath)) {
                    if (catalogUrl.isEmpty()) {
                        replyJson(out, 400, failJson("请先填写资源清单地址"));
                        return;
                    }
                    MacCmsCatalog.Result result = MacCmsCatalog.testCatalog(catalogUrl);
                    JSONObject res =
                            new JSONObject()
                                    .put("success", result.success)
                                    .put("message", result.message)
                                    .put("serverCount", result.serverCount);
                    reply(out, 200, "application/json; charset=utf-8", res.toString());
                    return;
                }
                if ("/api/save".equals(reqPath)) {
                    if (catalogUrl.isEmpty() || !Cms.isHttp(catalogUrl)) {
                        replyJson(out, 400, failJson("请输入有效的清单 http(s) 地址"));
                        return;
                    }
                    MacCmsCatalog.Result result =
                            MacCmsCatalog.subscribeAndApplyBlocking(a, catalogUrl, true);
                    if (onApplied != null) {
                        a.ui.post(
                                () -> {
                                    if (!a.isFinishing()) onApplied.run();
                                });
                    }
                    JSONObject res =
                            new JSONObject()
                                    .put("success", result.success)
                                    .put("message", result.message)
                                    .put("changed", result.changed)
                                    .put("serverCount", result.serverCount);
                    // Merge state so the phone page can refresh list immediately.
                    JSONObject state = new JSONObject(stateJson());
                    res.put("catalogUrl", state.optString("catalogUrl", catalogUrl));
                    res.put("servers", state.optJSONArray("servers"));
                    res.put("catalogStatus", state.optString("catalogStatus", ""));
                    reply(out, 200, "application/json; charset=utf-8", res.toString());
                    return;
                }
                if ("/api/refresh-catalog".equals(reqPath)) {
                    String url = MacCmsCatalog.catalogUrl(a.prefs);
                    if (url.isEmpty()) {
                        replyJson(out, 400, failJson("尚未订阅资源清单"));
                        return;
                    }
                    MacCmsCatalog.Result result =
                            MacCmsCatalog.fetchAndApplySync(a, url, true);
                    if (onApplied != null) {
                        a.ui.post(
                                () -> {
                                    if (!a.isFinishing()) onApplied.run();
                                });
                    }
                    JSONObject res =
                            new JSONObject()
                                    .put("success", result.success)
                                    .put("message", result.message)
                                    .put("changed", result.changed)
                                    .put("serverCount", result.serverCount);
                    JSONObject state = new JSONObject(stateJson());
                    res.put("catalogUrl", state.optString("catalogUrl", url));
                    res.put("servers", state.optJSONArray("servers"));
                    res.put("catalogStatus", state.optString("catalogStatus", ""));
                    reply(out, 200, "application/json; charset=utf-8", res.toString());
                    return;
                }
                reply(out, 404, "text/plain; charset=utf-8", "Not found");
            } catch (Exception e) {
                String msg = e.getMessage();
                if (msg == null || msg.isEmpty()) msg = "请求失败";
                replyJson(out, 500, failJson(msg));
            }
        } catch (Exception ignored) {
        }
    }

    private String stateJson() throws Exception {
        JSONArray servers = new JSONArray();
        for (MacCmsBridge.ServerEntry e : MacCmsBridge.loadServerEntries(a.prefs)) {
            String status =
                    e.isOnline() ? "在线" : (e.isOffline() ? "不可用" : "来自清单");
            servers.put(
                    new JSONObject()
                            .put("url", e.url)
                            .put("name", e.name == null ? "" : e.name)
                            .put("lastStatus", e.lastStatus == null ? "" : e.lastStatus)
                            .put("summary", status)
                            .put("enabled", true));
        }
        String catalogUrl = MacCmsCatalog.catalogUrl(a.prefs);
        String catalogStatus = a.prefs.getString(MacCmsCatalog.PREFS_STATUS, "");
        if (catalogStatus.isEmpty()) catalogStatus = MacCmsCatalog.summary(a);
        return new JSONObject()
                .put("catalogUrl", catalogUrl)
                .put("catalogStatus", catalogStatus)
                .put("servers", servers)
                .toString();
    }

    private String loadAdminHtml() {
        try (InputStream in = a.getAssets().open("maccms_admin.html")) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "<html><body><h1>缺少 maccms_admin.html</h1></body></html>";
        }
    }

    private static JSONObject parseJsonBody(String raw) {
        try {
            if (raw != null && raw.trim().startsWith("{")) return new JSONObject(raw.trim());
        } catch (Exception ignored) {
        }
        return new JSONObject();
    }

    private static String failJson(String message) {
        try {
            return new JSONObject().put("success", false).put("message", message).toString();
        } catch (Exception e) {
            return "{\"success\":false,\"message\":\"error\"}";
        }
    }

    private static void replyJson(OutputStream out, int code, String json) throws IOException {
        reply(out, code, "application/json; charset=utf-8", json);
    }

    private static void reply(OutputStream out, int code, String type, String body)
            throws IOException {
        byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        String reason =
                code == 200
                        ? "OK"
                        : code == 403
                                ? "Forbidden"
                                : code == 404
                                        ? "Not Found"
                                        : code == 405
                                                ? "Method Not Allowed"
                                                : code == 413
                                                        ? "Payload Too Large"
                                                        : "Error";
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ")
                .append(code)
                .append(' ')
                .append(reason)
                .append("\r\n")
                .append("Content-Type: ")
                .append(type)
                .append("\r\n")
                .append("Content-Length: ")
                .append(bytes.length)
                .append("\r\n")
                .append("Access-Control-Allow-Origin: *\r\n")
                .append("Access-Control-Allow-Methods: GET,POST,OPTIONS\r\n")
                .append("Access-Control-Allow-Headers: Content-Type\r\n")
                .append("Connection: close\r\n\r\n");
        out.write(head.toString().getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static byte[] readFully(InputStream in, int length) throws IOException {
        if (length <= 0) return new byte[0];
        byte[] buf = new byte[length];
        int off = 0;
        while (off < length) {
            int n = in.read(buf, off, length - off);
            if (n <= 0) break;
            off += n;
        }
        if (off == length) return buf;
        byte[] slim = new byte[off];
        System.arraycopy(buf, 0, slim, 0, off);
        return slim;
    }
}
