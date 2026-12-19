package com.lemon.yingshi.tv;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Merges play lines from peer MacCMS sites into one detail so all enabled resources appear as
 * multi playback 线路 (not exclusive single-source).
 */
final class MacCmsLineMerge {
    private static final ExecutorService PEER_EXEC =
            Executors.newCachedThreadPool(
                    r -> {
                        Thread t = new Thread(r, "maccms-line-peer");
                        t.setDaemon(true);
                        return t;
                    });

    private MacCmsLineMerge() {}

    static void tagLines(Cms.Site site, Cms.Video video) {
        if (site == null || video == null || video.lines == null) return;
        String key = site.key == null ? "" : site.key;
        for (Cms.Line line : video.lines) {
            if (line == null) continue;
            if (line.siteKey == null || line.siteKey.isEmpty()) line.siteKey = key;
        }
    }

    /** How many non-primary MacCMS sites are currently eligible for line merge. */
    static int peerCount(MainActivity a, Cms.Site primary) {
        if (a == null || a.config == null || a.config.sites == null || primary == null) return 0;
        int n = 0;
        for (Cms.Site s : a.config.sites) {
            if (s == null || s.key == null || s.key.isEmpty()) continue;
            if (s.key.equals(primary.key)) continue;
            if (!MacCmsBridge.isMacCmsSite(s)) continue;
            if (!SourceController.available(a, s)) continue;
            if (MacCmsHealth.shouldSkipSite(a, s)) continue;
            n++;
        }
        return n;
    }

    /**
     * Search other MacCMS sites for the same title and append their lines (prefixed with site
     * name). Runs on a worker thread; mutates {@code video.lines} in place. Peers are queried in
     * parallel under a shared deadline; timeouts mark the peer unavailable immediately.
     */
    static void mergePeers(MainActivity a, Cms.Site primary, Cms.Video video) {
        if (a == null
                || primary == null
                || video == null
                || a.config == null
                || a.config.sites == null
                || !MacCmsBridge.isMacCmsSite(primary)) {
            return;
        }
        tagLines(primary, video);
        if (peerCount(a, primary) == 0) return;
        String title = video.title == null ? "" : video.title.trim();
        if (title.isEmpty()) return;
        String norm = normalizeTitle(title);
        if (norm.isEmpty()) return;
        // When multiple sources contribute, label the primary lines too.
        String primaryLabel =
                primary.name != null && !primary.name.trim().isEmpty()
                        ? primary.name.trim()
                        : "当前源";
        for (Cms.Line line : video.lines) {
            if (line == null) continue;
            String ln = line.name == null || line.name.trim().isEmpty() ? "线路" : line.name.trim();
            if (!ln.contains(" · ") && !ln.startsWith(primaryLabel)) {
                line.name = primaryLabel + " · " + ln;
            }
        }

        List<Cms.Site> peers = new ArrayList<>();
        for (Cms.Site peer : a.config.sites) {
            if (peer == null || peer.key == null || peer.key.isEmpty()) continue;
            if (peer.key.equals(primary.key)) continue;
            if (!MacCmsBridge.isMacCmsSite(peer)) continue;
            if (!SourceController.available(a, peer)) continue;
            if (MacCmsHealth.shouldSkipSite(a, peer)) continue;
            peers.add(peer);
        }
        if (peers.isEmpty()) return;

        List<Future<PeerLines>> futures = new ArrayList<>();
        for (Cms.Site peer : peers) {
            final Cms.Site p = peer;
            futures.add(PEER_EXEC.submit(() -> fetchPeerLines(a, p, title, norm)));
        }

        long deadlineAt =
                System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MacCmsHealth.PEER_DEADLINE_MS);
        for (int i = 0; i < futures.size(); i++) {
            Future<PeerLines> f = futures.get(i);
            Cms.Site peer = peers.get(i);
            long remainNs = deadlineAt - System.nanoTime();
            if (remainNs <= 0) {
                f.cancel(true);
                MacCmsHealth.markTimeoutSite(a.prefs, peer);
                continue;
            }
            try {
                PeerLines got = f.get(remainNs, TimeUnit.NANOSECONDS);
                if (got == null) continue;
                if (got.timeout) {
                    MacCmsHealth.markTimeoutSite(a.prefs, peer);
                    continue;
                }
                if (got.lines.isEmpty()) continue;
                video.lines.addAll(got.lines);
                MacCmsHealth.markOkSite(a.prefs, peer);
                AppLog.w(
                        "MacCmsLineMerge",
                        "merged "
                                + got.lines.size()
                                + " line(s) from "
                                + peer.key
                                + " / "
                                + got.label);
            } catch (java.util.concurrent.TimeoutException te) {
                f.cancel(true);
                MacCmsHealth.markTimeoutSite(a.prefs, peer);
            } catch (Throwable t) {
                f.cancel(true);
                if (MacCmsHealth.isTimeoutFailure(t)) {
                    MacCmsHealth.markTimeoutSite(a.prefs, peer);
                }
                AppLog.w("MacCmsLineMerge", "peer merge failed for " + peer.key, t);
            }
        }
        for (int i = 0; i < futures.size(); i++) {
            Future<PeerLines> f = futures.get(i);
            if (f != null && !f.isDone()) {
                f.cancel(true);
                MacCmsHealth.markTimeoutSite(a.prefs, peers.get(i));
            }
        }
    }

    private static PeerLines fetchPeerLines(
            MainActivity a, Cms.Site peer, String title, String norm) {
        PeerLines out = new PeerLines();
        out.label =
                peer.name != null && !peer.name.trim().isEmpty() ? peer.name.trim() : "片源";
        try {
            final PeerLines[] box = {out};
            Cms.withHttpTimeouts(
                    MacCmsHealth.FAST_CONNECT_MS,
                    MacCmsHealth.FAST_READ_MS,
                    () -> {
                        try {
                            box[0] = fetchPeerLinesUnscoped(a, peer, title, norm);
                        } catch (Throwable e) {
                            if (MacCmsHealth.isTimeoutFailure(e)
                                    || Thread.currentThread().isInterrupted()) {
                                box[0].timeout = true;
                            }
                        }
                    });
            out = box[0];
        } catch (Throwable e) {
            if (MacCmsHealth.isTimeoutFailure(e) || Thread.currentThread().isInterrupted()) {
                out.timeout = true;
            }
        }
        return out;
    }

    private static PeerLines fetchPeerLinesUnscoped(
            MainActivity a, Cms.Site peer, String title, String norm) throws Exception {
        PeerLines out = new PeerLines();
        out.label =
                peer.name != null && !peer.name.trim().isEmpty() ? peer.name.trim() : "片源";
        if (Thread.currentThread().isInterrupted()) {
            out.timeout = true;
            return out;
        }
        SourceEngine engine = a.engine(peer);
        Cms.Video match = null;
        for (String query : searchQueries(title)) {
            if (query.isEmpty()) continue;
            if (Thread.currentThread().isInterrupted()) {
                out.timeout = true;
                return out;
            }
            Cms.Listing search = Cms.listing(engine.search(query, 1));
            match = pickBestMatch(search.videos, norm);
            if (match != null) break;
        }
        if (match == null || match.id == null || match.id.trim().isEmpty()) {
            AppLog.w(
                    "MacCmsLineMerge",
                    "no title match on peer " + peer.key + " for «" + title + "»");
            return out;
        }
        Cms.Listing detail = Cms.listing(engine.detail(match.id.trim()));
        if (detail.videos.isEmpty()) return out;
        Cms.Video peerVideo = detail.videos.get(0);
        if (peerVideo.lines == null || peerVideo.lines.isEmpty()) return out;
        for (Cms.Line line : peerVideo.lines) {
            if (line == null || line.episodes == null || line.episodes.isEmpty()) continue;
            Cms.Line copy = copyLine(line);
            copy.siteKey = peer.key;
            String ln =
                    copy.name == null || copy.name.trim().isEmpty() ? "线路" : copy.name.trim();
            if (!ln.startsWith(out.label)) copy.name = out.label + " · " + ln;
            out.lines.add(copy);
        }
        return out;
    }

    private static List<String> searchQueries(String title) {
        List<String> out = new ArrayList<>();
        if (title == null) return out;
        String t = title.trim();
        if (t.isEmpty()) return out;
        out.add(t);
        String noSeason =
                t.replaceAll("第[0-9一二三四五六七八九十百零〇两]+[季部].*$", "")
                        .replaceAll("(?i)\\s*s\\d+\\s*$", "")
                        .trim();
        if (!noSeason.isEmpty() && !noSeason.equals(t)) out.add(noSeason);
        String noYear = t.replaceAll("[\\(（]?\\d{4}[\\)）]?$", "").trim();
        if (!noYear.isEmpty() && !noYear.equals(t) && !out.contains(noYear)) out.add(noYear);
        return out;
    }

    static Cms.Site siteForLine(MainActivity a, Cms.Site fallback, Cms.Line line) {
        if (a == null || a.config == null || line == null) return fallback;
        String key = line.siteKey == null ? "" : line.siteKey.trim();
        if (key.isEmpty()) return fallback;
        for (Cms.Site s : a.config.sites) {
            if (s != null && key.equals(s.key)) return s;
        }
        return fallback;
    }

    private static Cms.Video pickBestMatch(List<Cms.Video> videos, String normTitle) {
        if (videos == null || videos.isEmpty() || normTitle.isEmpty()) return null;
        String coreWant = coreTitle(normTitle);
        Cms.Video exact = null;
        Cms.Video core = null;
        Cms.Video loose = null;
        for (Cms.Video cand : videos) {
            if (cand == null) continue;
            String cn = normalizeTitle(cand.title);
            if (cn.isEmpty()) continue;
            if (normTitle.equals(cn)) {
                exact = cand;
                break;
            }
            String candCore = coreTitle(cn);
            if (core == null
                    && !coreWant.isEmpty()
                    && coreWant.equals(candCore)
                    && coreWant.length() >= 2) {
                core = cand;
            }
            if (loose == null
                    && (cn.contains(normTitle)
                            || normTitle.contains(cn)
                            || (!coreWant.isEmpty()
                                    && (cn.contains(coreWant) || candCore.contains(coreWant))))
                    && Math.min(cn.length(), normTitle.length()) >= 2) {
                loose = cand;
            }
        }
        return exact != null ? exact : (core != null ? core : loose);
    }

    private static String normalizeTitle(String raw) {
        if (raw == null) return "";
        String t =
                raw.trim()
                        .toLowerCase(Locale.ROOT)
                        .replaceAll("[\\s\\u3000]+", "")
                        .replaceAll("[\\(（\\[【].*$", "");
        return t;
    }

    /** Drop season / part suffixes so 「xxx第二季」 can match 「xxx」. */
    private static String coreTitle(String normalized) {
        if (normalized == null || normalized.isEmpty()) return "";
        return normalized
                .replaceAll("第[0-9一二三四五六七八九十百零〇两]+[季部集].*$", "")
                .replaceAll("(?i)s\\d+$", "")
                .trim();
    }

    private static Cms.Line copyLine(Cms.Line src) {
        Cms.Line out = new Cms.Line();
        out.name = src.name;
        out.siteKey = src.siteKey == null ? "" : src.siteKey;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (Cms.Episode ep : src.episodes) {
            if (ep == null) continue;
            String url = ep.url == null ? "" : ep.url;
            if (url.isEmpty() || !seen.add(url)) continue;
            Cms.Episode copy = new Cms.Episode();
            copy.name = ep.name;
            copy.url = ep.url;
            if (ep.headers != null) copy.headers.putAll(ep.headers);
            out.episodes.add(copy);
        }
        return out;
    }

    private static final class PeerLines {
        final List<Cms.Line> lines = new ArrayList<>();
        String label = "";
        boolean timeout;
    }
}
