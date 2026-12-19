package com.lemon.yingshi.tv;

import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/**
 * Circuit breaker for MacCMS servers: timeout → pause fetches; background probe every few hours
 * restores healthy links without blocking the UI.
 */
final class MacCmsHealth {
    static final String PREFS_HEALTH = "maccms_health_json";
    static final String PREFS_LAST_SWEEP = "maccms_health_sweep_at";

    /** After a timeout, skip this source until the next successful probe. */
    private static final long PAUSE_AFTER_FAIL_MS = 3L * 60 * 60 * 1000; // 3h hard pause floor

    /** How often to retest paused sources in the background. */
    private static final long PROBE_SWEEP_MS = 3L * 60 * 60 * 1000; // 3h

    /** Fast MacCMS list/detail HTTP budgets — fail over instead of waiting on a dead peer. */
    static final int FAST_CONNECT_MS = 3500;
    static final int FAST_READ_MS = 4500;
    /** Hard wall-clock budget for one peer batch (home/category/line merge). */
    static final long PEER_DEADLINE_MS = 5000L;

    private static final AtomicBoolean probing = new AtomicBoolean(false);

    private MacCmsHealth() {}

    static boolean isTimeoutFailure(Throwable e) {
        if (e == null) return false;
        if (e instanceof SocketTimeoutException) return true;
        String msg = e.getMessage();
        if (msg != null) {
            String m = msg.toLowerCase(Locale.ROOT);
            if (m.contains("timeout")
                    || m.contains("timed out")
                    || m.contains("超时")
                    || m.contains("failed to connect")) {
                return true;
            }
        }
        Throwable cause = e.getCause();
        return cause != null && cause != e && isTimeoutFailure(cause);
    }

    static boolean isPaused(android.content.SharedPreferences prefs, String baseOrSiteApi) {
        Health h = read(prefs, MacCmsBridge.normalizeBaseUrl(baseOrSiteApi));
        if (h == null || !h.paused) return false;
        // Soft allow after pause window so a sweep can reclaim; UI still skips until markOk.
        return true;
    }

    static boolean isPausedSite(android.content.SharedPreferences prefs, Cms.Site site) {
        if (site == null) return false;
        String base = MacCmsBridge.baseFromSite(site, prefs);
        return !base.isEmpty() && isPaused(prefs, base);
    }

    static void markTimeout(android.content.SharedPreferences prefs, String baseOrSiteApi) {
        markTimeout(prefs, baseOrSiteApi, "timeout");
    }

    static void markTimeout(
            android.content.SharedPreferences prefs, String baseOrSiteApi, String reason) {
        if (prefs == null) return;
        String base = MacCmsBridge.normalizeBaseUrl(baseOrSiteApi);
        if (base.isEmpty()) return;
        Health h = read(prefs, base);
        if (h == null) h = new Health(base);
        h.paused = true;
        h.failCount++;
        h.lastFailAt = System.currentTimeMillis();
        h.pausedUntil = h.lastFailAt + PAUSE_AFTER_FAIL_MS;
        h.reason = reason == null ? "timeout" : reason;
        write(prefs, h);
        MacCmsBridge.updateServerMeta(
                prefs, base, null, MacCmsBridge.STATUS_UNAVAILABLE, h.lastFailAt);
        AppLog.w("MacCmsHealth", "paused " + base + " (" + h.reason + ")");
    }

    static void markTimeoutSite(android.content.SharedPreferences prefs, Cms.Site site) {
        if (site == null) return;
        String base = MacCmsBridge.baseFromSite(site, prefs);
        if (!base.isEmpty()) markTimeout(prefs, base);
    }

    static void markOk(android.content.SharedPreferences prefs, String baseOrSiteApi) {
        if (prefs == null) return;
        String base = MacCmsBridge.normalizeBaseUrl(baseOrSiteApi);
        if (base.isEmpty()) return;
        Health h = read(prefs, base);
        if (h == null) h = new Health(base);
        boolean wasPaused = h.paused;
        h.paused = false;
        h.failCount = 0;
        h.pausedUntil = 0L;
        h.reason = "";
        h.lastOkAt = System.currentTimeMillis();
        write(prefs, h);
        if (wasPaused) {
            MacCmsBridge.updateServerMeta(
                    prefs, base, null, MacCmsBridge.STATUS_AVAILABLE, h.lastOkAt);
            AppLog.w("MacCmsHealth", "recovered " + base);
        }
    }

    static void markOkSite(android.content.SharedPreferences prefs, Cms.Site site) {
        if (site == null) return;
        String base = MacCmsBridge.baseFromSite(site, prefs);
        if (!base.isEmpty()) markOk(prefs, base);
    }

    /**
     * True when this MacCMS site was marked unavailable (timeout / probe fail) and should be
     * skipped without another connectivity attempt.
     */
    static boolean shouldSkipSite(MainActivity a, Cms.Site site) {
        if (site == null || a == null || a.prefs == null) return false;
        if (isPausedSite(a.prefs, site)) return true;
        String base = MacCmsBridge.baseFromSite(site, a.prefs);
        if (base.isEmpty()) return false;
        MacCmsBridge.ServerEntry e = MacCmsBridge.findServer(a.prefs, base);
        return e != null && e.isOffline();
    }

    /** Healthy MacCMS sites from config (not paused / not offline). */
    static List<Cms.Site> healthyMacSites(MainActivity a, Cms.Site primary) {
        List<Cms.Site> out = new ArrayList<>();
        if (a == null || a.config == null || a.config.sites == null) return out;
        for (Cms.Site s : a.config.sites) {
            if (s == null || !MacCmsBridge.isMacCmsSite(s)) continue;
            if (!SourceController.available(a, s)) continue;
            if (shouldSkipSite(a, s)) continue;
            out.add(s);
        }
        return out;
    }

    /** Peer MacCMS sites only (excludes primary, skips paused). */
    static List<Cms.Site> healthyPeers(MainActivity a, Cms.Site primary) {
        List<Cms.Site> out = new ArrayList<>();
        if (primary == null) return healthyMacSites(a, null);
        for (Cms.Site s : healthyMacSites(a, primary)) {
            if (s != null && s.key != null && !s.key.equals(primary.key)) out.add(s);
        }
        return out;
    }

    /**
     * Prefer {@code preferred} when healthy; otherwise first non-paused MacCMS site (excluding
     * {@code preferred} if it just failed).
     */
    static Cms.Site resolveBrowseSite(MainActivity a, Cms.Site preferred) {
        if (preferred != null
                && MacCmsBridge.isMacCmsSite(preferred)
                && SourceController.available(a, preferred)
                && !shouldSkipSite(a, preferred)) {
            return preferred;
        }
        return pickFailoverSite(a, preferred);
    }

    /** Next healthy MacCMS site after {@code failed} (or any healthy if failed is null). */
    static Cms.Site pickFailoverSite(MainActivity a, Cms.Site failed) {
        if (a == null || a.config == null || a.config.sites == null) return null;
        String failedKey = failed != null ? failed.key : null;
        for (Cms.Site s : a.config.sites) {
            if (s == null || !MacCmsBridge.isMacCmsSite(s)) continue;
            if (failedKey != null && failedKey.equals(s.key)) continue;
            if (!SourceController.available(a, s)) continue;
            if (shouldSkipSite(a, s)) continue;
            return s;
        }
        return null;
    }

    /** Persist browse selection to {@code next} and return a short user-facing reason. */
    static String switchBrowseSite(MainActivity a, Cms.Site from, Cms.Site next) {
        if (a == null || a.prefs == null || next == null || next.key == null) return "";
        a.prefs.edit().putString(Prefs.SELECTED_SITE, next.key).apply();
        String fromName =
                from != null && from.name != null && !from.name.trim().isEmpty()
                        ? from.name.trim()
                        : "当前源";
        String toName =
                next.name != null && !next.name.trim().isEmpty() ? next.name.trim() : "备用源";
        return "「" + fromName + "」超时不可用，已切换到「" + toName + "」";
    }

    /**
     * If enough time has passed, probe paused servers in the background. Safe to call from UI
     * thread; work runs on {@code a.worker}.
     */
    static void maybeSweepPaused(MainActivity a) {
        if (a == null || a.prefs == null) return;
        long now = System.currentTimeMillis();
        long last = a.prefs.getLong(PREFS_LAST_SWEEP, 0L);
        if (now - last < PROBE_SWEEP_MS) return;
        if (!probing.compareAndSet(false, true)) return;
        a.prefs.edit().putLong(PREFS_LAST_SWEEP, now).apply();
        a.worker.execute(
                () -> {
                    try {
                        List<MacCmsBridge.ServerEntry> servers =
                                MacCmsBridge.loadServerEntries(a.prefs);
                        for (MacCmsBridge.ServerEntry e : servers) {
                            if (e == null || e.url == null || e.url.isEmpty()) continue;
                            if (!isPaused(a.prefs, e.url)) continue;
                            try {
                                MacCmsBridge.TestResult r = MacCmsBridge.testConnection(e.url);
                                if (r != null && r.success) {
                                    markOk(a.prefs, e.url);
                                } else {
                                    // Stay paused; bump fail clock so UI keeps skipping.
                                    markTimeout(
                                            a.prefs,
                                            e.url,
                                            r != null && r.message != null && !r.message.isEmpty()
                                                    ? r.message
                                                    : "probe-fail");
                                }
                            } catch (Throwable t) {
                                markTimeout(a.prefs, e.url, "probe-error");
                            }
                        }
                    } finally {
                        probing.set(false);
                    }
                });
    }

    private static final class Health {
        final String base;
        boolean paused;
        int failCount;
        long lastFailAt;
        long lastOkAt;
        long pausedUntil;
        String reason = "";

        Health(String base) {
            this.base = base;
        }
    }

    private static Health read(android.content.SharedPreferences prefs, String base) {
        if (prefs == null || base == null || base.isEmpty()) return null;
        try {
            String raw = prefs.getString(PREFS_HEALTH, "{}");
            JSONObject root = new JSONObject(raw == null || raw.isEmpty() ? "{}" : raw);
            JSONObject o = root.optJSONObject(base);
            if (o == null) return null;
            Health h = new Health(base);
            h.paused = o.optBoolean("paused", false);
            h.failCount = o.optInt("failCount", 0);
            h.lastFailAt = o.optLong("lastFailAt", 0L);
            h.lastOkAt = o.optLong("lastOkAt", 0L);
            h.pausedUntil = o.optLong("pausedUntil", 0L);
            h.reason = o.optString("reason", "");
            return h;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void write(android.content.SharedPreferences prefs, Health h) {
        if (prefs == null || h == null || h.base == null || h.base.isEmpty()) return;
        try {
            String raw = prefs.getString(PREFS_HEALTH, "{}");
            JSONObject root = new JSONObject(raw == null || raw.isEmpty() ? "{}" : raw);
            // Drop stale keys not in server list (keep map small).
            List<MacCmsBridge.ServerEntry> servers = MacCmsBridge.loadServerEntries(prefs);
            java.util.HashSet<String> keep = new java.util.HashSet<>();
            for (MacCmsBridge.ServerEntry e : servers) {
                if (e != null && e.url != null) keep.add(e.url);
            }
            keep.add(h.base);
            Iterator<String> keys = root.keys();
            List<String> drop = new ArrayList<>();
            while (keys.hasNext()) {
                String k = keys.next();
                if (!keep.contains(k)) drop.add(k);
            }
            for (String k : drop) root.remove(k);
            JSONObject o = new JSONObject();
            o.put("paused", h.paused);
            o.put("failCount", h.failCount);
            o.put("lastFailAt", h.lastFailAt);
            o.put("lastOkAt", h.lastOkAt);
            o.put("pausedUntil", h.pausedUntil);
            o.put("reason", h.reason == null ? "" : h.reason);
            root.put(h.base, o);
            prefs.edit().putString(PREFS_HEALTH, root.toString()).apply();
        } catch (Throwable ignored) {
        }
    }
}
