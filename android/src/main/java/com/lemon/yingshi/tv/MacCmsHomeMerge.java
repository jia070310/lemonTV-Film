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
 * Merges home / category listings across healthy MacCMS peers. Timed-out peers are paused via
 * {@link MacCmsHealth} and skipped until a background probe recovers them.
 */
final class MacCmsHomeMerge {
    /** Own pool — never nest onto MainActivity.worker while holding a worker thread. */
    private static final ExecutorService PEER_EXEC =
            Executors.newCachedThreadPool(
                    r -> {
                        Thread t = new Thread(r, "maccms-home-peer");
                        t.setDaemon(true);
                        return t;
                    });

    private MacCmsHomeMerge() {}

    static String normalizeTitle(String raw) {
        if (raw == null) return "";
        return raw.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\u3000]+", "")
                .replaceAll("[\\(（\\[【].*$", "");
    }

    static void tagVideos(Cms.Site site, List<Cms.Video> videos) {
        if (site == null || videos == null) return;
        String key = site.key == null ? "" : site.key;
        for (Cms.Video v : videos) {
            if (v == null) continue;
            if (v.siteKey == null || v.siteKey.isEmpty()) v.siteKey = key;
        }
    }

    /**
     * Append peer home/category videos into {@code into}, deduped by normalized title. Runs peer
     * fetches in parallel under a shared deadline; slow peers are cancelled and marked unavailable
     * immediately so they are not waited on again.
     */
    static void mergePeerVideos(
            MainActivity a,
            Cms.Site primary,
            List<Cms.Category> primaryCats,
            String categoryId,
            List<Cms.Video> into) {
        if (a == null || primary == null || into == null) return;
        List<Cms.Site> peers = MacCmsHealth.healthyPeers(a, primary);
        if (peers.isEmpty()) return;

        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (Cms.Video v : into) {
            if (v == null) continue;
            String n = normalizeTitle(v.title);
            if (!n.isEmpty()) seen.add(n);
            if (v.id != null && !v.id.isEmpty()) seen.add("id:" + primary.key + ":" + v.id);
        }

        String primaryName = categoryDisplayName(primaryCats, categoryId);
        List<Future<PeerBatch>> futures = new ArrayList<>();
        for (Cms.Site peer : peers) {
            final Cms.Site p = peer;
            futures.add(
                    PEER_EXEC.submit(
                            () -> fetchPeerBatch(a, p, primaryCats, categoryId, primaryName)));
        }

        long deadlineAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MacCmsHealth.PEER_DEADLINE_MS);
        for (int i = 0; i < futures.size(); i++) {
            Future<PeerBatch> f = futures.get(i);
            Cms.Site peer = peers.get(i);
            long remainNs = deadlineAt - System.nanoTime();
            if (remainNs <= 0) {
                f.cancel(true);
                MacCmsHealth.markTimeoutSite(a.prefs, peer);
                continue;
            }
            try {
                PeerBatch batch = f.get(remainNs, TimeUnit.NANOSECONDS);
                if (batch == null) continue;
                if (batch.timeout) {
                    MacCmsHealth.markTimeoutSite(a.prefs, peer);
                    continue;
                }
                if (batch.ok) MacCmsHealth.markOkSite(a.prefs, peer);
                for (Cms.Video v : batch.videos) {
                    if (v == null) continue;
                    String n = normalizeTitle(v.title);
                    String idKey =
                            v.id == null || v.id.isEmpty()
                                    ? ""
                                    : ("id:" + peer.key + ":" + v.id);
                    boolean dup =
                            (!n.isEmpty() && !seen.add(n))
                                    || (!idKey.isEmpty() && !seen.add(idKey));
                    if (dup) continue;
                    if (v.siteKey == null || v.siteKey.isEmpty()) v.siteKey = peer.key;
                    into.add(v);
                }
            } catch (java.util.concurrent.TimeoutException te) {
                f.cancel(true);
                MacCmsHealth.markTimeoutSite(a.prefs, peer);
            } catch (Throwable t) {
                f.cancel(true);
                if (MacCmsHealth.isTimeoutFailure(t)) {
                    MacCmsHealth.markTimeoutSite(a.prefs, peer);
                }
            }
        }
        // Cancel any still-running peers past the shared deadline.
        for (int i = 0; i < futures.size(); i++) {
            Future<PeerBatch> f = futures.get(i);
            if (f != null && !f.isDone()) {
                f.cancel(true);
                MacCmsHealth.markTimeoutSite(a.prefs, peers.get(i));
            }
        }
    }

    private static PeerBatch fetchPeerBatch(
            MainActivity a,
            Cms.Site peer,
            List<Cms.Category> primaryCats,
            String categoryId,
            String primaryName) {
        PeerBatch batch = new PeerBatch();
        try {
            final PeerBatch[] box = {batch};
            Cms.withHttpTimeouts(
                    MacCmsHealth.FAST_CONNECT_MS,
                    MacCmsHealth.FAST_READ_MS,
                    () -> {
                        try {
                            box[0] =
                                    fetchPeerBatchUnscoped(
                                            a, peer, primaryCats, categoryId, primaryName);
                        } catch (Throwable e) {
                            if (MacCmsHealth.isTimeoutFailure(e)
                                    || Thread.currentThread().isInterrupted()) {
                                box[0].timeout = true;
                            }
                        }
                    });
            batch = box[0];
        } catch (Throwable e) {
            if (MacCmsHealth.isTimeoutFailure(e) || Thread.currentThread().isInterrupted()) {
                batch.timeout = true;
            }
        }
        return batch;
    }

    private static PeerBatch fetchPeerBatchUnscoped(
            MainActivity a,
            Cms.Site peer,
            List<Cms.Category> primaryCats,
            String categoryId,
            String primaryName)
            throws Exception {
        PeerBatch batch = new PeerBatch();
        if (Thread.currentThread().isInterrupted()) {
            batch.timeout = true;
            return batch;
        }
        SourceEngine engine = a.engine(peer);
        String rawHome = engine.home();
        List<Cms.Category> peerCats = Cms.categories(rawHome);
        Cms.Listing list;
        if (categoryId == null || categoryId.isEmpty()) {
            list = HomeScreen.parseHomeListing(rawHome);
            if (list.videos.isEmpty()) {
                try {
                    list = Cms.listing(engine.homeVideos());
                } catch (Throwable ignored) {
                }
            }
            if (list.videos.isEmpty() && !peerCats.isEmpty()) {
                List<Cms.Category> roots = Cms.topLevelCategories(peerCats);
                String skip = !roots.isEmpty() ? roots.get(0).id : peerCats.get(0).id;
                list = Cms.listing(engine.category(skip, 1));
            }
        } else {
            String peerCatId = matchCategoryId(peerCats, categoryId, primaryName);
            if (peerCatId == null || peerCatId.isEmpty()) {
                batch.ok = true;
                return batch;
            }
            List<String> queryIds = Cms.expandCategoryQueryIds(peerCats, peerCatId);
            if (queryIds.size() <= 1) {
                list = Cms.listing(engine.category(peerCatId, 1));
            } else {
                list =
                        Cms.mergeCategoryPages(
                                engine, queryIds, 1, java.util.Collections.emptyMap());
            }
        }
        if (list != null && list.videos != null) {
            HomeScreen.clean(list.videos);
            tagVideos(peer, list.videos);
            batch.videos.addAll(list.videos);
        }
        batch.ok = true;
        return batch;
    }

    private static String categoryDisplayName(List<Cms.Category> cats, String id) {
        if (cats == null || id == null || id.isEmpty()) return "";
        Cms.Category c = Cms.findCategory(cats, id);
        return c == null || c.name == null ? "" : c.name.trim();
    }

    /** Map browse-site category id → peer category id by id or display name. */
    private static String matchCategoryId(
            List<Cms.Category> peerCats, String primaryId, String primaryName) {
        if (peerCats == null || peerCats.isEmpty()) return "";
        if (primaryId != null && !primaryId.isEmpty()) {
            Cms.Category byId = Cms.findCategory(peerCats, primaryId);
            if (byId != null) return byId.id;
        }
        String want = primaryName == null ? "" : primaryName.trim();
        if (want.isEmpty()) return "";
        for (Cms.Category c : peerCats) {
            if (c == null || c.name == null) continue;
            if (want.equals(c.name.trim())) return c.id;
        }
        // Soft: 电影 / 电影片
        String soft = want.replace("片", "");
        for (Cms.Category c : peerCats) {
            if (c == null || c.name == null) continue;
            String n = c.name.trim().replace("片", "");
            if (!soft.isEmpty() && soft.equals(n)) return c.id;
        }
        return "";
    }

    private static final class PeerBatch {
        final List<Cms.Video> videos = new ArrayList<>();
        boolean ok;
        boolean timeout;
    }
}
