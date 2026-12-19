package com.lemon.yingshi.tv;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 分类列表（电影/电视剧等一级）磁盘+内存缓存：点击先秒显，后台刷新后再覆盖。
 * 对齐 Lomen {@code HomeFeedDiskCache} 的 stale-while-revalidate 体验。
 */
final class CategoryListCache {
    static final String DIR = "cat_list_v1";
    private static final long HARD_EXPIRE_MS = 7L * 24 * 3600 * 1000;
    private static final long STALE_MS_TV = 30L * 60 * 1000;
    private static final long STALE_MS_PHONE = 5L * 60 * 1000;
    private static final int MAX_VIDEOS = 60;
    private static final int MAX_FILE_BYTES = 768 * 1024;

    private static final ConcurrentHashMap<String, Entry> MEMORY = new ConcurrentHashMap<>();

    static final class Entry {
        final long savedAt;
        final Cms.Listing listing;

        Entry(long savedAt, Cms.Listing listing) {
            this.savedAt = savedAt;
            this.listing = listing;
        }
    }

    private CategoryListCache() {}

    static boolean isStale(long savedAt, boolean tv) {
        long age = System.currentTimeMillis() - savedAt;
        return age >= (tv ? STALE_MS_TV : STALE_MS_PHONE);
    }

    static Cms.Listing read(MainActivity a, String siteKey, String categoryId) {
        Entry entry = readEntry(a, siteKey, categoryId);
        return entry == null ? null : copyListing(entry.listing);
    }

    static Entry readEntry(MainActivity a, String siteKey, String categoryId) {
        if (a == null || siteKey == null || siteKey.isEmpty() || categoryId == null || categoryId.isEmpty()) {
            return null;
        }
        String key = memKey(siteKey, categoryId);
        Entry mem = MEMORY.get(key);
        if (mem != null && mem.listing != null && !mem.listing.videos.isEmpty()) {
            return mem;
        }
        File file = cacheFile(a, siteKey, categoryId);
        if (file == null || !file.exists() || file.length() <= 0 || file.length() > MAX_FILE_BYTES) {
            return null;
        }
        if (System.currentTimeMillis() - file.lastModified() > HARD_EXPIRE_MS) {
            try {
                file.delete();
            } catch (Throwable ignored) {
            }
            return null;
        }
        try (FileInputStream in = new FileInputStream(file)) {
            JSONObject root = new JSONObject(Cms.read(in, MAX_FILE_BYTES));
            int pageCount = Math.max(1, root.optInt("pageCount", 1));
            long savedAt = root.optLong("savedAt", file.lastModified());
            List<Cms.Video> videos = new ArrayList<>();
            JSONArray vids = root.optJSONArray("videos");
            if (vids != null) {
                for (int i = 0; i < vids.length(); i++) {
                    JSONObject vj = vids.optJSONObject(i);
                    if (vj == null) continue;
                    Cms.Video v = new Cms.Video();
                    v.id = vj.optString("id", "");
                    v.title = vj.optString("title", "");
                    v.poster = vj.optString("poster", "");
                    v.remarks = vj.optString("remarks", "");
                    v.year = vj.optString("year", "");
                    v.area = vj.optString("area", "");
                    v.genre = vj.optString("genre", vj.optString("tag", ""));
                    v.actor = vj.optString("actor", "");
                    v.director = vj.optString("director", "");
                    v.description = vj.optString("description", "");
                    v.tag = vj.optString("tag", "");
                    v.action = vj.optString("action", "");
                    v.doubanScore = vj.optString("doubanScore", "");
                    if (!v.id.isEmpty() && !v.title.isEmpty()) videos.add(v);
                }
            }
            if (videos.isEmpty()) return null;
            Cms.Listing listing = new Cms.Listing();
            listing.page = 1;
            listing.pageCount = pageCount;
            listing.videos.addAll(videos);
            Entry entry = new Entry(savedAt, listing);
            MEMORY.put(key, entry);
            return entry;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void putMemory(String siteKey, String categoryId, Cms.Listing listing) {
        if (siteKey == null
                || siteKey.isEmpty()
                || categoryId == null
                || categoryId.isEmpty()
                || listing == null
                || listing.videos.isEmpty()) {
            return;
        }
        MEMORY.put(memKey(siteKey, categoryId), new Entry(System.currentTimeMillis(), copyListing(listing)));
    }

    static void writeAsync(MainActivity a, String siteKey, String categoryId, Cms.Listing listing) {
        if (a == null || listing == null || listing.videos.isEmpty()) return;
        putMemory(siteKey, categoryId, listing);
        final Cms.Listing snap = copyListing(listing);
        a.worker.execute(() -> write(a, siteKey, categoryId, snap));
    }

    static void write(MainActivity a, String siteKey, String categoryId, Cms.Listing listing) {
        if (a == null
                || siteKey == null
                || siteKey.isEmpty()
                || categoryId == null
                || categoryId.isEmpty()
                || listing == null
                || listing.videos.isEmpty()) {
            return;
        }
        File file = cacheFile(a, siteKey, categoryId);
        if (file == null) return;
        try {
            JSONObject root = new JSONObject();
            root.put("siteKey", siteKey);
            root.put("categoryId", categoryId);
            root.put("savedAt", System.currentTimeMillis());
            root.put("pageCount", Math.max(1, listing.pageCount));
            JSONArray vids = new JSONArray();
            int limit = Math.min(MAX_VIDEOS, listing.videos.size());
            for (int i = 0; i < limit; i++) {
                Cms.Video v = listing.videos.get(i);
                if (v == null) continue;
                JSONObject vj = new JSONObject();
                vj.put("id", v.id == null ? "" : v.id);
                vj.put("title", v.title == null ? "" : v.title);
                vj.put("poster", v.poster == null ? "" : v.poster);
                vj.put("remarks", v.remarks == null ? "" : v.remarks);
                vj.put("year", v.year == null ? "" : v.year);
                vj.put("area", v.area == null ? "" : v.area);
                vj.put("genre", v.genre == null ? "" : v.genre);
                vj.put("actor", v.actor == null ? "" : v.actor);
                vj.put("director", v.director == null ? "" : v.director);
                vj.put("description", v.description == null ? "" : v.description);
                vj.put("tag", v.tag == null ? "" : v.tag);
                vj.put("action", v.action == null ? "" : v.action);
                vj.put("doubanScore", v.doubanScore == null ? "" : v.doubanScore);
                vids.put(vj);
            }
            root.put("videos", vids);
            byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_FILE_BYTES) return;
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            File tmp = new File(file.getAbsolutePath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
            }
            if (!tmp.renameTo(file)) {
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(bytes);
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            putMemory(siteKey, categoryId, listing);
            trimDir(a);
        } catch (Throwable ignored) {
        }
    }

    static void clearAll(File cacheDir) {
        MEMORY.clear();
        if (cacheDir == null) return;
        deleteDirContents(new File(cacheDir, DIR));
    }

    static boolean sameListingVideos(List<Cms.Video> left, List<Cms.Video> right) {
        if (left == right) return true;
        if (left == null || right == null || left.size() != right.size()) return false;
        for (int i = 0; i < left.size(); i++) {
            Cms.Video a = left.get(i);
            Cms.Video b = right.get(i);
            if (a == null || b == null) return false;
            if (!Objects.equals(a.id, b.id)
                    || !Objects.equals(a.title, b.title)
                    || !Objects.equals(a.poster, b.poster)
                    || !Objects.equals(a.remarks, b.remarks)
                    || !Objects.equals(a.year, b.year)
                    || !Objects.equals(a.area, b.area)
                    || !Objects.equals(a.genre, b.genre)
                    || !Objects.equals(a.doubanScore, b.doubanScore)) {
                return false;
            }
        }
        return true;
    }

    private static void trimDir(MainActivity a) {
        try {
            File dir = new File(a.getCacheDir(), DIR);
            File[] files = dir.listFiles();
            if (files == null || files.length <= 48) return;
            java.util.Arrays.sort(files, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));
            int remove = files.length - 40;
            for (int i = 0; i < remove; i++) {
                //noinspection ResultOfMethodCallIgnored
                files[i].delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void deleteDirContents(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            try {
                if (f.isDirectory()) deleteDirContents(f);
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            } catch (Throwable ignored) {
            }
        }
    }

    private static File cacheFile(MainActivity a, String siteKey, String categoryId) {
        try {
            File dir = new File(a.getCacheDir(), DIR);
            if (!dir.exists()) dir.mkdirs();
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest =
                    md.digest(
                            (siteKey + "\n" + categoryId).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(32);
            for (int i = 0; i < 16 && i < digest.length; i++) {
                hex.append(String.format(Locale.US, "%02x", digest[i] & 0xff));
            }
            return new File(dir, hex + ".json");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String memKey(String siteKey, String categoryId) {
        return siteKey + '\0' + categoryId;
    }

    private static Cms.Listing copyListing(Cms.Listing src) {
        Cms.Listing out = new Cms.Listing();
        if (src == null) return out;
        out.page = src.page;
        out.pageCount = Math.max(1, src.pageCount);
        for (Cms.Video v : src.videos) {
            if (v == null) continue;
            Cms.Video c = new Cms.Video();
            c.id = v.id;
            c.title = v.title;
            c.poster = v.poster;
            c.remarks = v.remarks;
            c.year = v.year;
            c.area = v.area;
            c.genre = v.genre;
            c.actor = v.actor;
            c.director = v.director;
            c.description = v.description;
            c.tag = v.tag;
            c.action = v.action;
            c.doubanScore = v.doubanScore;
            out.videos.add(c);
        }
        return out;
    }

    /** 下拉刷新等：保留列表内容但标记过期，下次仍秒显并强制后台更新。 */
    static void markStale(String siteKey, String categoryId) {
        if (siteKey == null || siteKey.isEmpty() || categoryId == null || categoryId.isEmpty()) {
            return;
        }
        String key = memKey(siteKey, categoryId);
        Entry existing = MEMORY.get(key);
        if (existing != null && existing.listing != null && !existing.listing.videos.isEmpty()) {
            MEMORY.put(key, new Entry(0L, existing.listing));
        }
    }

    /** Evict memory entries for a site (source switch). */
    static void clearSite(String siteKey) {
        if (siteKey == null || siteKey.isEmpty()) {
            MEMORY.clear();
            return;
        }
        String prefix = siteKey + '\0';
        Iterator<String> it = MEMORY.keySet().iterator();
        while (it.hasNext()) {
            String k = it.next();
            if (k != null && k.startsWith(prefix)) it.remove();
        }
    }
}
