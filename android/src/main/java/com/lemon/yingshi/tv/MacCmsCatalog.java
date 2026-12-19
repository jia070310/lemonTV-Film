package com.lemon.yingshi.tv;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Remote MacCMS resource catalog: subscribe to one HTTP(S) list file, auto/manual refresh, then
 * replace the local MacCMS server table and enable multi-line playback.
 */
final class MacCmsCatalog {
    static final String PREFS_URL = "maccms_catalog_url";
    static final String PREFS_HASH = "maccms_catalog_hash";
    static final String PREFS_LAST_OK = "maccms_catalog_last_ok";
    static final String PREFS_NAME = "maccms_catalog_name";
    static final String PREFS_STATUS = "maccms_catalog_status";

    private static final long AUTO_INTERVAL_MS = 3L * 60L * 60L * 1000L;
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private MacCmsCatalog() {}

    static final class Parsed {
        String name = "";
        final List<MacCmsBridge.ServerEntry> servers = new ArrayList<>();
        String contentHash = "";
    }

    static final class Result {
        final boolean success;
        final boolean changed;
        final String message;
        final int serverCount;

        Result(boolean success, boolean changed, String message, int serverCount) {
            this.success = success;
            this.changed = changed;
            this.message = message == null ? "" : message;
            this.serverCount = serverCount;
        }
    }

    static String catalogUrl(android.content.SharedPreferences prefs) {
        if (prefs == null) return "";
        return normalizeCatalogUrl(prefs.getString(PREFS_URL, ""));
    }

    static String normalizeCatalogUrl(String raw) {
        if (raw == null) return "";
        String url = raw.trim();
        if (url.isEmpty()) return "";
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://" + url;
        }
        return url;
    }

    static void setCatalogUrl(android.content.SharedPreferences prefs, String url) {
        if (prefs == null) return;
        prefs.edit().putString(PREFS_URL, normalizeCatalogUrl(url)).apply();
    }

    static String summary(MainActivity a) {
        if (a == null || a.prefs == null) return "尚未订阅资源清单";
        String url = catalogUrl(a.prefs);
        if (url.isEmpty()) return "填写远程清单地址后即可自动同步站点";
        String status = a.prefs.getString(PREFS_STATUS, "");
        if (!status.isEmpty()) return status;
        String name = a.prefs.getString(PREFS_NAME, "");
        int n = MacCmsBridge.loadServerEntries(a.prefs).size();
        long last = a.prefs.getLong(PREFS_LAST_OK, 0L);
        String when =
                last > 0L
                        ? SourceController.formatShortTimestamp(last)
                        : "未同步";
        if (!name.isEmpty()) {
            return name + " · " + n + " 站 · " + when;
        }
        return n + " 站已启用 · " + when;
    }

    static void maybeAutoRefresh(MainActivity a) {
        if (a == null || a.isFinishing() || a.privateMode || a.prefs == null) return;
        String url = catalogUrl(a.prefs);
        if (url.isEmpty()) return;
        long last = a.prefs.getLong(PREFS_LAST_OK, 0L);
        long now = System.currentTimeMillis();
        if (last > 0L && now - last < AUTO_INTERVAL_MS) return;
        fetchAndApplyAsync(a, false, false, (Done) null);
    }

    interface Done {
        void accept(Result result);
    }

    /** step is 0-based progress within {@code total} steps; label is user-facing. */
    interface Progress {
        void onStep(int step, int total, String label);
    }

    /** Manual or forced refresh. Does not navigate away — callers refresh UI in place. */
    static void fetchAndApplyAsync(
            MainActivity a, boolean force, boolean toast, Runnable onDone) {
        fetchAndApplyAsync(
                a,
                force,
                toast,
                null,
                onDone == null ? null : (Result ignored) -> onDone.run());
    }

    static void fetchAndApplyAsync(
            MainActivity a, boolean force, boolean toast, Done onDone) {
        fetchAndApplyAsync(a, force, toast, null, onDone);
    }

    static void fetchAndApplyAsync(
            MainActivity a, boolean force, boolean toast, Progress progress, Done onDone) {
        if (a == null || a.prefs == null) {
            if (onDone != null) onDone.accept(new Result(false, false, "未就绪", 0));
            return;
        }
        final String url = catalogUrl(a.prefs);
        if (url.isEmpty() || !Cms.isHttp(url)) {
            Result bad = new Result(false, false, "请先填写资源清单地址", 0);
            if (toast) a.toast(bad.message);
            if (onDone != null) onDone.accept(bad);
            return;
        }
        if (!RUNNING.compareAndSet(false, true)) {
            a.toast("正在同步资源清单…");
            return;
        }
        if (toast) a.toast("正在同步资源清单…");
        a.worker.execute(
                () -> {
                    notifyProgress(a, progress, 0, 1, "正在下载并同步清单…");
                    Result result;
                    try {
                        result = fetchAndApplySync(a, url, force);
                    } catch (Throwable t) {
                        String msg = t.getMessage();
                        if (msg == null || msg.isEmpty()) msg = "同步失败";
                        result = new Result(false, false, msg, 0);
                    }
                    String probeReport = "";
                    if (result.success) {
                        try {
                            probeReport = probeAllServers(a, progress);
                        } catch (Throwable ignored) {
                        }
                    }
                    final Result r = result;
                    final String report = probeReport;
                    a.ui.post(
                            () -> {
                                RUNNING.set(false);
                                if (!a.isFinishing()) {
                                    String statusLine =
                                            report.isEmpty()
                                                    ? formatStatus(r)
                                                    : (formatStatus(r)
                                                            + " · "
                                                            + shortProbeSummary(report));
                                    a.prefs.edit().putString(PREFS_STATUS, statusLine).apply();
                                    if (toast && report.isEmpty()) a.toast(r.message);
                                }
                                if (onDone != null) {
                                    onDone.accept(
                                            report.isEmpty()
                                                    ? r
                                                    : new Result(
                                                            r.success,
                                                            r.changed,
                                                            r.message + "\n\n" + report,
                                                            r.serverCount));
                                }
                            });
                });
    }

    private static void notifyProgress(
            MainActivity a, Progress progress, int step, int total, String label) {
        if (progress == null || a == null) return;
        final int s = step;
        final int t = Math.max(1, total);
        final String l = label == null ? "" : label;
        a.ui.post(() -> progress.onStep(s, t, l));
    }

    /** Probe every saved MacCMS server; updates online/offline meta. Returns multi-line report. */
    static String probeAllServers(MainActivity a) {
        return probeAllServers(a, null);
    }

    static String probeAllServers(MainActivity a, Progress progress) {
        if (a == null || a.prefs == null) return "";
        List<MacCmsBridge.ServerEntry> servers = MacCmsBridge.loadServerEntries(a.prefs);
        if (servers.isEmpty()) return "清单内无站点";
        int total = servers.size();
        int online = 0;
        int offline = 0;
        StringBuilder lines = new StringBuilder();
        int index = 0;
        for (MacCmsBridge.ServerEntry e : servers) {
            if (e == null || e.url == null || e.url.isEmpty()) continue;
            index++;
            String name =
                    e.name != null && !e.name.trim().isEmpty() ? e.name.trim() : e.url;
            notifyProgress(
                    a,
                    progress,
                    index,
                    total,
                    "探测 " + index + "/" + total + " · " + name);
            final MacCmsBridge.TestResult[] box = new MacCmsBridge.TestResult[1];
            try {
                Cms.withHttpTimeouts(
                        MacCmsHealth.FAST_CONNECT_MS,
                        MacCmsHealth.FAST_READ_MS,
                        () -> box[0] = MacCmsBridge.testConnection(e.url));
            } catch (Throwable t) {
                box[0] = new MacCmsBridge.TestResult(false, "探测异常");
            }
            MacCmsBridge.TestResult tr = box[0];
            boolean ok = tr != null && tr.success;
            String status =
                    ok ? MacCmsBridge.STATUS_AVAILABLE : MacCmsBridge.STATUS_UNAVAILABLE;
            long now = System.currentTimeMillis();
            MacCmsBridge.updateServerMeta(a.prefs, e.url, e.name, status, now);
            if (ok) {
                online++;
                MacCmsHealth.markOk(a.prefs, e.url);
            } else {
                offline++;
                MacCmsHealth.markTimeout(
                        a.prefs,
                        e.url,
                        tr != null && tr.message != null && !tr.message.isEmpty()
                                ? tr.message
                                : "probe-fail");
            }
            lines.append(ok ? "● " : "○ ")
                    .append(name)
                    .append(ok ? " · 在线" : " · 不可用");
            if (!ok && tr != null && tr.message != null && !tr.message.isEmpty()) {
                lines.append("（").append(tr.message).append("）");
            }
            lines.append('\n');
        }
        StringBuilder head = new StringBuilder();
        head.append("探测完成：在线 ")
                .append(online)
                .append(" · 不可用 ")
                .append(offline)
                .append('\n');
        return head.append(lines).toString().trim();
    }

    private static String shortProbeSummary(String report) {
        if (report == null || report.isEmpty()) return "";
        int nl = report.indexOf('\n');
        return nl > 0 ? report.substring(0, nl) : report;
    }

    /**
     * Subscribe / replace catalog URL, then sync immediately. Used by phone admin push-save.
     * Blocks until apply finishes (or fails). Must not be called on the UI thread.
     */
    static Result subscribeAndApplyBlocking(MainActivity a, String catalogUrlRaw, boolean force)
            throws Exception {
        if (a == null || a.prefs == null) throw new IllegalArgumentException("应用未就绪");
        String url = normalizeCatalogUrl(catalogUrlRaw);
        if (url.isEmpty() || !Cms.isHttp(url)) {
            throw new IllegalArgumentException("请输入有效的清单 http(s) 地址");
        }
        setCatalogUrl(a.prefs, url);
        return fetchAndApplySync(a, url, force);
    }

    static Result fetchAndApplySync(MainActivity a, String url, boolean force) throws Exception {
        String body = Cms.fetchImport(url);
        if (body == null) body = "";
        body = body.trim();
        if (body.isEmpty()) {
            throw new IllegalArgumentException("清单文件为空");
        }
        Parsed parsed = parse(body);
        if (parsed.servers.isEmpty()) {
            throw new IllegalArgumentException("清单中没有有效站点");
        }
        String prevHash = a.prefs.getString(PREFS_HASH, "");
        boolean changed = force || !parsed.contentHash.equals(prevHash);
        if (!changed) {
            long now = System.currentTimeMillis();
            a.prefs
                    .edit()
                    .putLong(PREFS_LAST_OK, now)
                    .putString(
                            PREFS_STATUS,
                            formatStatus(
                                    new Result(
                                            true,
                                            false,
                                            "清单无变化 · " + parsed.servers.size() + " 站",
                                            parsed.servers.size())))
                    .apply();
            return new Result(
                    true, false, "清单无变化 · " + parsed.servers.size() + " 站", parsed.servers.size());
        }

        MacCmsBridge.replaceServers(a.prefs, parsed.servers);
        if (parsed.name != null && !parsed.name.isEmpty()) {
            a.prefs.edit().putString(PREFS_NAME, parsed.name).apply();
        }
        a.prefs.edit().putString(PREFS_HASH, parsed.contentHash).apply();

        MacCmsBridge.ServerEntry first = parsed.servers.get(0);
        final java.util.concurrent.CountDownLatch done =
                new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicReference<Exception> failure =
                new java.util.concurrent.atomic.AtomicReference<>();
        a.ui.post(
                () -> {
                    if (a.isFinishing()) {
                        failure.set(new java.io.IOException("应用已退出"));
                        done.countDown();
                        return;
                    }
                    MacCmsSettings.applyServerQuiet(
                            a,
                            first.url,
                            first.name,
                            null,
                            0L,
                            () -> {
                                long now = System.currentTimeMillis();
                                a.prefs
                                        .edit()
                                        .putLong(PREFS_LAST_OK, now)
                                        .putString(
                                                PREFS_STATUS,
                                                formatStatus(
                                                        new Result(
                                                                true,
                                                                true,
                                                                "已同步 "
                                                                        + parsed.servers.size()
                                                                        + " 站",
                                                                parsed.servers.size())))
                                        .apply();
                                done.countDown();
                            },
                            error -> {
                                failure.set(
                                        error instanceof Exception
                                                ? (Exception) error
                                                : new java.io.IOException(
                                                        error == null
                                                                ? "启用失败"
                                                                : String.valueOf(
                                                                        error.getMessage()),
                                                        error));
                                done.countDown();
                            });
                });
        if (!done.await(45, java.util.concurrent.TimeUnit.SECONDS)) {
            throw new java.io.IOException("同步超时");
        }
        if (failure.get() != null) throw failure.get();
        return new Result(
                true, true, "已同步 " + parsed.servers.size() + " 站", parsed.servers.size());
    }

    /** Probe that the catalog URL returns a parseable non-empty list (does not persist). */
    static Result testCatalog(String catalogUrlRaw) {
        try {
            String url = normalizeCatalogUrl(catalogUrlRaw);
            if (url.isEmpty() || !Cms.isHttp(url)) {
                return new Result(false, false, "请输入有效的清单 http(s) 地址", 0);
            }
            String body = Cms.fetchImport(url);
            if (body == null || body.trim().isEmpty()) {
                return new Result(false, false, "清单文件为空", 0);
            }
            Parsed parsed = parse(body.trim());
            if (parsed.servers.isEmpty()) {
                return new Result(false, false, "清单中没有有效站点", 0);
            }
            String label =
                    parsed.name.isEmpty()
                            ? (parsed.servers.size() + " 个站点")
                            : (parsed.name + " · " + parsed.servers.size() + " 站");
            return new Result(true, false, "清单可读 · " + label, parsed.servers.size());
        } catch (Throwable t) {
            String msg = t.getMessage();
            if (msg == null || msg.isEmpty()) msg = "测试失败";
            return new Result(false, false, msg, 0);
        }
    }

    static Parsed parse(String raw) throws Exception {
        Parsed out = new Parsed();
        String trim = raw == null ? "" : raw.trim();
        if (trim.isEmpty()) throw new IllegalArgumentException("清单为空");
        out.contentHash = sha256Hex(trim);
        if (trim.startsWith("{") || trim.startsWith("[")) {
            parseJson(trim, out);
        } else {
            parseText(trim, out);
        }
        // De-dupe by URL while preserving order.
        LinkedHashMap<String, MacCmsBridge.ServerEntry> map = new LinkedHashMap<>();
        for (MacCmsBridge.ServerEntry e : out.servers) {
            if (e == null || e.url == null || e.url.isEmpty()) continue;
            if (!map.containsKey(e.url)) map.put(e.url, e);
        }
        out.servers.clear();
        out.servers.addAll(map.values());
        return out;
    }

    private static void parseJson(String raw, Parsed out) throws Exception {
        if (raw.startsWith("[")) {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                MacCmsBridge.ServerEntry e = entryFromJson(arr.opt(i));
                if (e != null) out.servers.add(e);
            }
            return;
        }
        JSONObject o = new JSONObject(raw);
        out.name = o.optString("name", o.optString("title", "")).trim();
        JSONArray servers = o.optJSONArray("servers");
        if (servers == null) servers = o.optJSONArray("sites");
        if (servers == null) servers = o.optJSONArray("list");
        if (servers == null) {
            throw new IllegalArgumentException("JSON 缺少 servers 数组");
        }
        for (int i = 0; i < servers.length(); i++) {
            MacCmsBridge.ServerEntry e = entryFromJson(servers.opt(i));
            if (e != null) out.servers.add(e);
        }
    }

    private static MacCmsBridge.ServerEntry entryFromJson(Object raw) {
        if (raw == null) return null;
        MacCmsBridge.ServerEntry e = new MacCmsBridge.ServerEntry();
        if (raw instanceof String) {
            e.url = MacCmsBridge.normalizeBaseUrl((String) raw);
            return e.url.isEmpty() ? null : e;
        }
        if (raw instanceof JSONObject) {
            JSONObject o = (JSONObject) raw;
            e.url =
                    MacCmsBridge.normalizeBaseUrl(
                            o.optString("url", o.optString("base", o.optString("api", ""))));
            e.name = o.optString("name", o.optString("title", "")).trim();
            return e.url.isEmpty() ? null : e;
        }
        return null;
    }

    private static void parseText(String raw, Parsed out) {
        String[] lines = raw.split("\\r?\\n");
        for (String line : lines) {
            if (line == null) continue;
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("//")) continue;
            String name = "";
            String url = t;
            int comma = t.indexOf(',');
            int bar = t.indexOf('|');
            int sep = -1;
            if (comma > 0) sep = comma;
            if (bar > 0 && (sep < 0 || bar < sep)) sep = bar;
            if (sep > 0) {
                String left = t.substring(0, sep).trim();
                String right = t.substring(sep + 1).trim();
                if (Cms.isHttp(right) || looksLikeHost(right)) {
                    name = left;
                    url = right;
                } else if (Cms.isHttp(left) || looksLikeHost(left)) {
                    url = left;
                    name = right;
                }
            }
            MacCmsBridge.ServerEntry e = new MacCmsBridge.ServerEntry();
            e.url = MacCmsBridge.normalizeBaseUrl(url);
            e.name = name;
            if (!e.url.isEmpty()) out.servers.add(e);
        }
    }

    private static boolean looksLikeHost(String s) {
        if (s == null || s.isEmpty()) return false;
        String lower = s.toLowerCase(Locale.ROOT);
        return lower.contains(".") && !lower.contains(" ");
    }

    private static String formatStatus(Result r) {
        String stamp = SourceController.formatShortTimestamp(System.currentTimeMillis());
        if (!r.success) return stamp + " · " + r.message;
        return stamp + " · " + r.message;
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(text.hashCode());
        }
    }
}
