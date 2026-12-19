package com.lemon.yingshi.tv;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Maps Lomen-style MacCMS site roots onto Marco's type-1 JSON CMS sites so the existing home /
 * catalog / detail / play UI can consume {@code api.php/provide/vod} without a UI rewrite.
 *
 * <p>TV boxes often fail system DNS for overseas TLDs (e.g. {@code .my}). At import time we resolve
 * via DoH + system DNS and pin an IPv4 into {@code api}, keeping the original host in the {@code
 * Host} header so the CMS virtual host still matches.
 */
final class MacCmsBridge {
    static final String PREFS_SERVERS = "maccms_servers_json";
    static final String PREFS_ACTIVE = "maccms_active_base";
    private static final String PROVIDE_SUFFIX = "/api.php/provide/vod/";

    static final String STATUS_AVAILABLE = "可用";
    static final String STATUS_UNAVAILABLE = "不可用";
    static final String STATUS_UNKNOWN = "";

    private MacCmsBridge() {}

    /** One saved MacCMS server (Lomen-compatible fields). */
    static final class ServerEntry {
        String url = "";
        String name = "";
        String lastStatus = "";
        long lastCheckedAt;

        String displayName() {
            if (name != null && !name.trim().isEmpty()) return name.trim();
            try {
                String host = new URL(url).getHost();
                return host == null || host.isEmpty() ? url : host;
            } catch (Exception e) {
                return url;
            }
        }

        boolean isOnline() {
            return STATUS_AVAILABLE.equals(lastStatus) || "已连接".equals(lastStatus);
        }

        boolean isOffline() {
            return STATUS_UNAVAILABLE.equals(lastStatus)
                    || "断开".equals(lastStatus)
                    || "不可用".equals(lastStatus);
        }
    }

    /** Normalize a user-entered MacCMS root or provide URL to a trailing-slash-free base. */
    static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String url = raw.trim();
        if (url.isEmpty()) return "";
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://" + url;
        }
        url = url.replace('\\', '/');
        int hash = url.indexOf('#');
        if (hash >= 0) url = url.substring(0, hash);
        String lower = url.toLowerCase(Locale.ROOT);
        int provideIdx = lower.indexOf("/api.php/provide/vod");
        if (provideIdx >= 0) {
            url = url.substring(0, provideIdx);
        } else {
            int apiIdx = lower.indexOf("/api.php");
            if (apiIdx >= 0) url = url.substring(0, apiIdx);
            int adminIdx = lower.indexOf("/admin.php");
            if (adminIdx >= 0) url = url.substring(0, adminIdx);
        }
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        return url;
    }

    static String provideApi(String baseOrAny) {
        String base = normalizeBaseUrl(baseOrAny);
        if (base.isEmpty()) return "";
        return base + PROVIDE_SUFFIX;
    }

    /** True when the address is a site root / MacCMS base rather than a TVBox config JSON URL. */
    static boolean looksLikeMacCmsRoot(String address) {
        if (address == null || address.trim().isEmpty()) return false;
        String trimmed = address.trim();
        if (!Cms.isHttp(trimmed)) return false;
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("config.json")
                || lower.contains(".json?")
                || lower.endsWith(".json")
                || lower.contains("tvbox")
                || lower.contains("box.json")) {
            return false;
        }
        if (lower.contains("/api.php/provide/vod")) return true;
        try {
            URI uri = new URI(trimmed.contains("://") ? trimmed : ("http://" + trimmed));
            String path = uri.getPath();
            if (path == null || path.isEmpty() || "/".equals(path)) return true;
            String p = path.toLowerCase(Locale.ROOT);
            return p.equals("/admin.php")
                    || p.startsWith("/admin.php/")
                    || p.equals("/index.php")
                    || p.equals("/api.php")
                    || p.startsWith("/api.php/");
        } catch (Exception e) {
            return false;
        }
    }

    /** Resolve host for TV-box friendliness: DoH first, then system DNS; prefer IPv4. */
    static InetAddress resolvePreferred(String hostname) {
        if (hostname == null || hostname.trim().isEmpty()) return null;
        String host = hostname.trim();
        if (host.matches("\\d{1,3}(?:\\.\\d{1,3}){3}") || host.contains(":")) {
            try {
                return InetAddress.getByName(host);
            } catch (Exception e) {
                return null;
            }
        }
        List<InetAddress> found = new ArrayList<InetAddress>();
        try {
            List<InetAddress> doh = Cms.resolveViaDoh(host);
            if (doh != null) found.addAll(doh);
        } catch (Exception ignored) {
        }
        try {
            InetAddress[] sys = InetAddress.getAllByName(host);
            if (sys != null) {
                for (InetAddress a : sys) {
                    if (a != null) found.add(a);
                }
            }
        } catch (UnknownHostException ignored) {
        }
        InetAddress v4 = null;
        InetAddress any = null;
        for (InetAddress a : found) {
            if (a == null || a.isAnyLocalAddress() || a.isLoopbackAddress()) continue;
            if (any == null) any = a;
            if (a instanceof Inet4Address) {
                v4 = a;
                break;
            }
        }
        return v4 != null ? v4 : any;
    }

    static String buildConfigJson(String baseOrAny) throws Exception {
        return buildConfigJson(baseOrAny, null);
    }

    /**
     * @param preferredName user-set display name; when empty, site name falls back to host only
     *     (no {@code MacCMS ·} prefix)
     */
    static String buildConfigJson(String baseOrAny, String preferredName) throws Exception {
        String base = normalizeBaseUrl(baseOrAny);
        if (base.isEmpty()) throw new IllegalArgumentException("MacCMS 地址为空");
        SiteBuild built = buildSiteObject(base, preferredName);
        return new JSONObject()
                .put("sites", new JSONArray().put(built.site))
                .put("lemon_maccms_base", base)
                .put("lemon_maccms_host", built.host)
                .put("lemon_maccms_pinned", built.pinned)
                .toString();
    }

    /**
     * Build one config that enables <b>all</b> saved MacCMS servers as sites (multi playback
     * sources). {@code preferredBase} is the browsing / selected site and {@code lemon_maccms_base}.
     */
    static String buildAllServersConfigJson(
            android.content.SharedPreferences prefs, String preferredBase, String preferredName)
            throws Exception {
        String preferred = normalizeBaseUrl(preferredBase);
        List<ServerEntry> servers =
                prefs != null ? loadServerEntries(prefs) : new ArrayList<ServerEntry>();
        if (servers.isEmpty()) {
            if (preferred.isEmpty()) throw new IllegalArgumentException("MacCMS 地址为空");
            return buildConfigJson(preferred, preferredName);
        }
        List<ServerEntry> ordered = new ArrayList<>();
        ServerEntry preferredEntry = null;
        for (ServerEntry e : servers) {
            if (e == null || e.url == null || e.url.isEmpty()) continue;
            if (preferred.equals(e.url)) preferredEntry = e;
            else ordered.add(e);
        }
        if (preferredEntry != null) {
            ordered.add(0, preferredEntry);
        } else if (!preferred.isEmpty()) {
            ServerEntry extra = new ServerEntry();
            extra.url = preferred;
            extra.name = preferredName == null ? "" : preferredName;
            ordered.add(0, extra);
        }
        if (ordered.isEmpty()) throw new IllegalArgumentException("MacCMS 地址为空");

        JSONArray sites = new JSONArray();
        String activeBase = ordered.get(0).url;
        String activeHost = "";
        boolean anyPinned = false;
        java.util.LinkedHashSet<String> seenKeys = new java.util.LinkedHashSet<>();
        for (int i = 0; i < ordered.size(); i++) {
            ServerEntry e = ordered.get(i);
            String nameOverride =
                    (i == 0
                                    && preferredName != null
                                    && !preferredName.trim().isEmpty()
                                    && preferred.equals(e.url))
                            ? preferredName.trim()
                            : e.name;
            SiteBuild built = buildSiteObject(e.url, nameOverride);
            String key = built.site.optString("key", "");
            if (key.isEmpty() || !seenKeys.add(key)) continue;
            sites.put(built.site);
            if (i == 0) {
                activeBase = e.url;
                activeHost = built.host;
                anyPinned = built.pinned;
            }
        }
        if (sites.length() == 0) throw new IllegalArgumentException("MacCMS 地址为空");
        return new JSONObject()
                .put("sites", sites)
                .put("lemon_maccms_base", activeBase)
                .put("lemon_maccms_host", activeHost)
                .put("lemon_maccms_pinned", anyPinned)
                .toString();
    }

    /** Site key for a MacCMS base (stable across rebuilds). */
    static String siteKeyForBase(String baseOrAny) {
        try {
            return buildSiteObject(normalizeBaseUrl(baseOrAny), null).site.optString("key", "");
        } catch (Exception e) {
            return "";
        }
    }

    private static final class SiteBuild {
        final JSONObject site;
        final String host;
        final boolean pinned;

        SiteBuild(JSONObject site, String host, boolean pinned) {
            this.site = site;
            this.host = host;
            this.pinned = pinned;
        }
    }

    private static SiteBuild buildSiteObject(String baseOrAny, String preferredName)
            throws Exception {
        String base = normalizeBaseUrl(baseOrAny);
        if (base.isEmpty()) throw new IllegalArgumentException("MacCMS 地址为空");
        URL baseUrl = new URL(base.contains("://") ? base : ("http://" + base));
        String host = baseUrl.getHost();
        if (host == null || host.isEmpty()) throw new IllegalArgumentException("MacCMS 主机名为空");

        // Keep the user scheme (https://sdzyapi.com must stay HTTPS). Only pin IPv4 into the
        // URL for plain HTTP — HTTPS pinning-by-IP breaks Cloudflare/SNI; Cms.fetch already
        // falls back via DoH + SNI when system DNS fails.
        String scheme = baseUrl.getProtocol();
        if (scheme == null || scheme.isEmpty()) scheme = "http";
        scheme = scheme.toLowerCase(Locale.ROOT);
        int port = baseUrl.getPort();
        String endpointHost = host;
        boolean pinned = false;
        if ("http".equals(scheme)) {
            InetAddress resolved = resolvePreferred(host);
            if (resolved != null
                    && resolved instanceof Inet4Address
                    && !resolved.getHostAddress().equalsIgnoreCase(host)) {
                endpointHost = resolved.getHostAddress();
                pinned = true;
            }
        }
        StringBuilder endpoint = new StringBuilder();
        endpoint.append(scheme).append("://").append(endpointHost);
        if (port > 0 && port != 80 && port != 443) endpoint.append(':').append(port);
        endpoint.append(PROVIDE_SUFFIX);

        // Key from stable base URL (not pinned IP) so multi-source siteKey stays consistent.
        String key = "maccms_" + UUID.nameUUIDFromBytes(base.getBytes("UTF-8"));
        JSONObject headers = new JSONObject();
        if (pinned) headers.put("Host", host);
        headers.put(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36");
        headers.put("Referer", base + "/");
        headers.put("Accept", "application/json, text/plain, */*");

        String siteName =
                preferredName != null && !preferredName.trim().isEmpty()
                        ? preferredName.trim()
                        : host;
        JSONObject site =
                new JSONObject()
                        .put("key", key)
                        .put("name", siteName)
                        .put("type", 1)
                        .put("api", endpoint.toString())
                        .put("searchable", 1)
                        .put("quickSearch", 1)
                        .put("filterable", 1)
                        .put("headers", headers);
        return new SiteBuild(site, host, pinned);
    }

    /**
     * UI label for the current MacCMS / site pill: custom name if set, otherwise host/URL — never
     * the old {@code MacCMS · host} prefix.
     */
    static String sourceLabel(
            android.content.SharedPreferences prefs, Cms.Site site, String configOrigin) {
        String base = "";
        if (prefs != null) {
            base = normalizeBaseUrl(prefs.getString(PREFS_ACTIVE, ""));
        }
        if (base.isEmpty() && configOrigin != null) base = normalizeBaseUrl(configOrigin);
        if (base.isEmpty() && site != null) base = normalizeBaseUrl(site.api);
        ServerEntry e = prefs != null ? findServer(prefs, base) : null;
        if (e != null) {
            if (e.name != null && !e.name.trim().isEmpty()) return e.name.trim();
            return e.displayName();
        }
        if (site != null && site.name != null && !site.name.trim().isEmpty()) {
            String n = site.name.trim();
            if (n.regionMatches(true, 0, "MacCMS · ", 0, 9)) {
                String rest = n.substring(9).trim();
                return rest.isEmpty() ? n : rest;
            }
            return n;
        }
        if (!base.isEmpty()) {
            try {
                String host = new URL(base).getHost();
                if (host != null && !host.isEmpty()) return host;
            } catch (Exception ignored) {
            }
            return base;
        }
        return "片源";
    }

    /**
     * If {@code raw} is HTML / not a config, but {@code origin} looks like a MacCMS root, return a
     * synthetic type-1 config; otherwise return null.
     */
    static String tryBootstrapFromHtmlOrFailure(String raw, String origin) {
        if (origin == null || !looksLikeMacCmsRoot(origin)) return null;
        boolean html = Cms.isHtml(raw);
        boolean empty = raw == null || raw.trim().isEmpty();
        if (!html && !empty) {
            if (raw.trim().startsWith("{") || raw.trim().startsWith("[")) return null;
        }
        if (html || empty || looksLikeMacCmsRoot(origin)) {
            try {
                return buildConfigJson(origin);
            } catch (Exception ignored) {
                return null;
            }
        }
        return null;
    }

    static List<ServerEntry> loadServerEntries(android.content.SharedPreferences prefs) {
        List<ServerEntry> out = new ArrayList<>();
        if (prefs == null) return out;
        String json = prefs.getString(PREFS_SERVERS, "[]");
        try {
            JSONArray arr = new JSONArray(json == null ? "[]" : json);
            for (int i = 0; i < arr.length(); i++) {
                ServerEntry e = parseEntry(arr.opt(i));
                if (e == null || e.url.isEmpty()) continue;
                if (indexOfUrl(out, e.url) >= 0) continue;
                out.add(e);
            }
        } catch (Exception ignored) {
        }
        String active = normalizeBaseUrl(prefs.getString(PREFS_ACTIVE, ""));
        if (!active.isEmpty() && indexOfUrl(out, active) < 0) {
            ServerEntry e = new ServerEntry();
            e.url = active;
            out.add(0, e);
        }
        return out;
    }

    /** Legacy helper used by older call sites — URLs only. */
    static List<String> loadServers(android.content.SharedPreferences prefs) {
        List<String> out = new ArrayList<>();
        for (ServerEntry e : loadServerEntries(prefs)) out.add(e.url);
        return out;
    }

    static ServerEntry findServer(android.content.SharedPreferences prefs, String baseOrAny) {
        String base = normalizeBaseUrl(baseOrAny);
        if (base.isEmpty()) return null;
        for (ServerEntry e : loadServerEntries(prefs)) {
            if (base.equals(e.url)) return e;
        }
        return null;
    }

    static void rememberServer(android.content.SharedPreferences prefs, String baseOrAny) {
        rememberServer(prefs, baseOrAny, null, null, 0L);
    }

    static void rememberServer(
            android.content.SharedPreferences prefs,
            String baseOrAny,
            String name,
            String lastStatus,
            long lastCheckedAt) {
        if (prefs == null) return;
        String base = normalizeBaseUrl(baseOrAny);
        if (base.isEmpty()) return;
        List<ServerEntry> servers = loadServerEntries(prefs);
        ServerEntry existing = null;
        int idx = indexOfUrl(servers, base);
        if (idx >= 0) {
            existing = servers.remove(idx);
        }
        ServerEntry e = existing != null ? existing : new ServerEntry();
        e.url = base;
        if (name != null) e.name = name.trim();
        if (lastStatus != null) e.lastStatus = lastStatus;
        if (lastCheckedAt > 0L) e.lastCheckedAt = lastCheckedAt;
        servers.add(0, e);
        while (servers.size() > 12) servers.remove(servers.size() - 1);
        saveServerEntries(prefs, servers, base);
    }

    static void updateServerMeta(
            android.content.SharedPreferences prefs,
            String baseOrAny,
            String name,
            String lastStatus,
            long lastCheckedAt) {
        if (prefs == null) return;
        String base = normalizeBaseUrl(baseOrAny);
        if (base.isEmpty()) return;
        List<ServerEntry> servers = loadServerEntries(prefs);
        int idx = indexOfUrl(servers, base);
        ServerEntry e;
        if (idx >= 0) {
            e = servers.get(idx);
        } else {
            e = new ServerEntry();
            e.url = base;
            servers.add(e);
        }
        if (name != null) e.name = name.trim();
        if (lastStatus != null) e.lastStatus = lastStatus;
        if (lastCheckedAt > 0L) e.lastCheckedAt = lastCheckedAt;
        String active = normalizeBaseUrl(prefs.getString(PREFS_ACTIVE, ""));
        saveServerEntries(prefs, servers, active.isEmpty() ? base : active);
    }

    static void removeServer(android.content.SharedPreferences prefs, String baseOrAny) {
        if (prefs == null) return;
        String base = normalizeBaseUrl(baseOrAny);
        List<ServerEntry> servers = loadServerEntries(prefs);
        int idx = indexOfUrl(servers, base);
        if (idx >= 0) servers.remove(idx);
        String active = normalizeBaseUrl(prefs.getString(PREFS_ACTIVE, ""));
        if (active.equals(base)) {
            active = servers.isEmpty() ? "" : servers.get(0).url;
        }
        saveServerEntries(prefs, servers, active);
    }

    /** Replace the entire MacCMS server list (used by remote catalog sync). */
    static void replaceServers(
            android.content.SharedPreferences prefs, List<ServerEntry> servers) {
        if (prefs == null) return;
        List<ServerEntry> cleaned = new ArrayList<>();
        if (servers != null) {
            for (ServerEntry e : servers) {
                if (e == null || e.url == null || e.url.isEmpty()) continue;
                ServerEntry copy = new ServerEntry();
                copy.url = normalizeBaseUrl(e.url);
                if (copy.url.isEmpty()) continue;
                copy.name = e.name == null ? "" : e.name.trim();
                copy.lastStatus = e.lastStatus == null ? "" : e.lastStatus;
                copy.lastCheckedAt = e.lastCheckedAt;
                if (indexOfUrl(cleaned, copy.url) < 0) cleaned.add(copy);
            }
        }
        String active = cleaned.isEmpty() ? "" : cleaned.get(0).url;
        String prev = normalizeBaseUrl(prefs.getString(PREFS_ACTIVE, ""));
        if (!prev.isEmpty() && indexOfUrl(cleaned, prev) >= 0) active = prev;
        saveServerEntries(prefs, cleaned, active);
    }

    /**
     * Probe {@code api.php/provide/vod/?ac=list} — same as Lomen: hit the original base URL (keep
     * https). Success when JSON {@code code==1} or XML class list is present.
     */
    static TestResult testConnection(String baseOrAny) {
        String base = normalizeBaseUrl(baseOrAny);
        if (base.isEmpty() || !Cms.isHttp(base)) {
            return new TestResult(false, "请先填写有效的服务器地址");
        }
        try {
            java.util.Map<String, String> headers = defaultProbeHeaders(base);
            // 1) Direct probe on original scheme/host (matches Lomen OkHttp path).
            TestResult direct = probeProvideList(provideApi(base), headers);
            if (direct.success) return direct;

            // 2) Fallback: synthetic site config (HTTP IPv4 pin only when base is http).
            String configJson = buildConfigJson(base);
            JSONObject cfg = new JSONObject(configJson);
            JSONArray sites = cfg.optJSONArray("sites");
            if (sites != null && sites.length() > 0) {
                JSONObject site = sites.optJSONObject(0);
                if (site != null) {
                    String api = site.optString("api", "");
                    java.util.Map<String, String> pinnedHeaders =
                            new java.util.LinkedHashMap<>(headers);
                    JSONObject hdr = site.optJSONObject("headers");
                    if (hdr != null) {
                        java.util.Iterator<String> keys = hdr.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            pinnedHeaders.put(k, hdr.optString(k, ""));
                        }
                    }
                    if (!api.isEmpty() && !api.equals(provideApi(base))) {
                        TestResult pinned = probeProvideList(api, pinnedHeaders);
                        if (pinned.success) return pinned;
                        return pinned;
                    }
                }
            }
            return direct;
        } catch (Exception e) {
            String msg = e.getMessage();
            if (msg == null || msg.isEmpty()) msg = e.getClass().getSimpleName();
            return new TestResult(false, "网络异常：" + msg);
        }
    }

    private static java.util.Map<String, String> defaultProbeHeaders(String base) {
        java.util.Map<String, String> headers = new java.util.LinkedHashMap<>();
        headers.put(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36");
        headers.put("Referer", base + "/");
        headers.put("Accept", "application/json, text/plain, */*");
        return headers;
    }

    private static TestResult probeProvideList(String endpoint, java.util.Map<String, String> headers) {
        try {
            String url = Cms.query(endpoint, "ac", "list", "pg", "1");
            String raw = Cms.fetch(url, headers);
            if (raw == null || raw.trim().isEmpty()) {
                return new TestResult(false, "服务器无响应");
            }
            // Some MacCMS CDNs label JSON as text/html; only reject real HTML documents.
            if (Cms.isHtml(raw)) {
                return new TestResult(false, "地址不是 MacCMS API（返回了网页）");
            }
            String trim = raw.trim();
            if (trim.startsWith("{")) {
                JSONObject o = new JSONObject(trim);
                int code = o.optInt("code", -1);
                if (code == 1) {
                    int total = o.optInt("total", 0);
                    JSONArray classes = o.optJSONArray("class");
                    int cats = classes == null ? 0 : classes.length();
                    String msg =
                            cats > 0
                                    ? ("连接成功 · " + cats + " 个分类")
                                    : (total > 0 ? ("连接成功 · " + total + " 条") : "连接成功");
                    return new TestResult(true, msg);
                }
                String m = o.optString("msg", "");
                return new TestResult(false, m.isEmpty() ? "服务器返回异常" : m);
            }
            if (trim.startsWith("<") && trim.toLowerCase(Locale.ROOT).contains("<ty")) {
                return new TestResult(true, "连接成功（XML）");
            }
            return new TestResult(false, "无法识别的服务器响应");
        } catch (Exception e) {
            String msg = e.getMessage();
            if (msg == null || msg.isEmpty()) msg = e.getClass().getSimpleName();
            return new TestResult(false, "网络异常：" + msg);
        }
    }

    static final class TestResult {
        final boolean success;
        final String message;

        TestResult(boolean success, String message) {
            this.success = success;
            this.message = message == null ? "" : message;
        }
    }

    private static void saveServerEntries(
            android.content.SharedPreferences prefs, List<ServerEntry> servers, String active) {
        JSONArray arr = new JSONArray();
        for (ServerEntry e : servers) {
            if (e == null || e.url.isEmpty()) continue;
            try {
                arr.put(
                        new JSONObject()
                                .put("url", e.url)
                                .put("name", e.name == null ? "" : e.name)
                                .put("lastStatus", e.lastStatus == null ? "" : e.lastStatus)
                                .put("lastCheckedAt", e.lastCheckedAt));
            } catch (Exception ignored) {
            }
        }
        prefs.edit()
                .putString(PREFS_SERVERS, arr.toString())
                .putString(PREFS_ACTIVE, active == null ? "" : active)
                .apply();
    }

    private static ServerEntry parseEntry(Object raw) {
        if (raw == null) return null;
        ServerEntry e = new ServerEntry();
        if (raw instanceof String) {
            e.url = normalizeBaseUrl((String) raw);
            return e.url.isEmpty() ? null : e;
        }
        if (raw instanceof JSONObject) {
            JSONObject o = (JSONObject) raw;
            e.url = normalizeBaseUrl(o.optString("url", o.optString("base", "")));
            e.name = o.optString("name", "");
            e.lastStatus = o.optString("lastStatus", "");
            e.lastCheckedAt = o.optLong("lastCheckedAt", 0L);
            return e.url.isEmpty() ? null : e;
        }
        return null;
    }

    private static int indexOfUrl(List<ServerEntry> list, String url) {
        String base = normalizeBaseUrl(url);
        for (int i = 0; i < list.size(); i++) {
            if (base.equals(list.get(i).url)) return i;
        }
        return -1;
    }

    /** True when the site was bootstrapped from a MacCMS root ({@code api.php/provide/vod}). */
    static boolean isMacCmsSite(Cms.Site site) {
        if (site == null) return false;
        if (site.key != null && site.key.startsWith("maccms_")) return true;
        String api = site.api == null ? "" : site.api.toLowerCase(Locale.ROOT);
        return api.contains("/api.php/provide/vod");
    }

    /** Infer MacCMS site root from a provide/vod api URL or saved active server. */
    static String baseFromSite(Cms.Site site, android.content.SharedPreferences prefs) {
        if (site != null && site.api != null && !site.api.isEmpty()) {
            String fromApi = normalizeBaseUrl(site.api);
            if (!fromApi.isEmpty()) return fromApi;
        }
        if (prefs != null) {
            return normalizeBaseUrl(prefs.getString(PREFS_ACTIVE, ""));
        }
        return "";
    }

    /**
     * Load MacCMS {@code playerconfig.js} parse endpoints where {@code ps=1} (same as LomenTV0).
     * Used to resolve share/page URLs into direct m3u8/mp4 streams.
     */
    static List<String> loadPlayerParseEndpoints(String baseOrAny) {
        String base = normalizeBaseUrl(baseOrAny);
        List<String> out = new ArrayList<>();
        if (base.isEmpty()) return out;
        String[] candidates =
                new String[] {
                    base + "/static/js/playerconfig.js",
                    base + "/static_new/js/playerconfig.js"
                };
        java.util.Map<String, String> headers = defaultProbeHeaders(base);
        for (String url : candidates) {
            try {
                String js = Cms.fetch(url, headers);
                List<String> parsed = parsePlayerParseEndpoints(js);
                if (!parsed.isEmpty()) return parsed;
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /** Extract {@code parse} URLs from MacPlayerConfig.player_list where {@code ps} is enabled. */
    static List<String> parsePlayerParseEndpoints(String jsContent) {
        List<String> out = new ArrayList<>();
        if (jsContent == null || jsContent.isEmpty()) return out;
        String json = extractPlayerListJson(jsContent);
        if (json == null || json.isEmpty()) return out;
        try {
            JSONObject root = new JSONObject(json);
            java.util.Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String code = keys.next();
                JSONObject info = root.optJSONObject(code);
                if (info == null) continue;
                String ps = info.optString("ps", "0").trim();
                String parse = info.optString("parse", "").trim();
                if (("1".equals(ps) || "true".equalsIgnoreCase(ps))
                        && !parse.isEmpty()
                        && Cms.isHttp(parse)
                        && !out.contains(parse)) {
                    out.add(parse);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static String extractPlayerListJson(String jsContent) {
        String marker = "MacPlayerConfig.player_list";
        int markerIndex = jsContent.indexOf(marker);
        if (markerIndex < 0) return null;
        int eqIndex = jsContent.indexOf('=', markerIndex + marker.length());
        if (eqIndex < 0) return null;
        int index = eqIndex + 1;
        while (index < jsContent.length()
                && Character.isWhitespace(jsContent.charAt(index))) {
            index++;
        }
        if (index >= jsContent.length() || jsContent.charAt(index) != '{') return null;
        int depth = 0;
        int start = index;
        while (index < jsContent.length()) {
            char c = jsContent.charAt(index);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return jsContent.substring(start, index + 1);
            }
            index++;
        }
        return null;
    }

    /** Build parse request URL the same way LomenTV0 {@code ThirdPartyPlayUrlResolver} does. */
    static String buildParseRequestUrl(String parseEndpoint, String pageUrl) {
        if (parseEndpoint == null || parseEndpoint.trim().isEmpty()) return "";
        if (pageUrl == null || pageUrl.trim().isEmpty()) return parseEndpoint.trim();
        String endpoint = parseEndpoint.trim();
        String encoded;
        try {
            encoded = java.net.URLEncoder.encode(pageUrl.trim(), "UTF-8");
        } catch (Exception e) {
            encoded = pageUrl.trim();
        }
        if (endpoint.contains("{url}")) return endpoint.replace("{url}", encoded);
        if (endpoint.endsWith("=") || endpoint.endsWith("?")) return endpoint + encoded;
        if (endpoint.contains("?")) return endpoint + "&url=" + encoded;
        return endpoint + "?url=" + encoded;
    }
}
