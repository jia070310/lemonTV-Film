package com.lemon.yingshi.tv;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Only shipped engine. An unsupported SourceEngine is never selected silently.
 *
 * <p>MacCMS JSON ({@code type=1}): {@code ac=list} returns categories but often omits {@code
 * vod_pic}/{@code vod_play_url}; {@code ac=videolist} returns covers/play URLs but may omit {@code
 * class}. Home merges both. Category/search prefer videolist with detail/list fallback.
 */
public final class JsonCmsEngine implements SourceEngine {
    private final Cms.Site site;

    public JsonCmsEngine(Cms.Site site) {
        if (!site.supported()) throw new IllegalArgumentException("Unsupported source type");
        this.site = site;
    }

    private static String listAction() {
        return "videolist";
    }

    private String detailAction() {
        return site.type == 0 ? "videolist" : "detail";
    }

    public String home() throws Exception {
        Exception last = null;
        String listRaw = null;
        String videoRaw = null;
        try {
            videoRaw = Cms.fetch(Cms.query(site.api, "ac", listAction()), site.headers);
        } catch (Exception e) {
            last = e;
        }
        try {
            listRaw = Cms.fetch(Cms.query(site.api, "ac", "list"), site.headers);
        } catch (Exception e) {
            if (last == null) last = e;
        }
        if (hasVideos(videoRaw) && hasCategories(listRaw)) {
            return mergeClassInto(videoRaw, listRaw);
        }
        if (hasVideos(videoRaw)) {
            if (listRaw != null && hasCategories(listRaw)) return mergeClassInto(videoRaw, listRaw);
            return videoRaw;
        }
        if (listRaw != null && !listRaw.trim().isEmpty() && !Cms.isHtml(listRaw)) return listRaw;
        if (videoRaw != null && !videoRaw.trim().isEmpty() && !Cms.isHtml(videoRaw)) return videoRaw;
        if (last != null) throw last;
        throw new java.io.IOException("来源没有返回首页数据");
    }

    public String category(String id, int page) throws Exception {
        return category(id, page, java.util.Collections.emptyMap());
    }

    public String category(String id, int page, java.util.Map<String, String> filters)
            throws Exception {
        String primary = Cms.query(site.api, "ac", listAction(), "t", id, "pg", "" + page);
        String fallback =
                Cms.query(site.api, "ac", detailAction(), "t", id, "pg", "" + page);
        for (java.util.Map.Entry<String, String> entry : filters.entrySet()) {
            if (VideoFilters.allowedKey(entry.getKey())) {
                primary = Cms.query(primary, entry.getKey(), entry.getValue());
                fallback = Cms.query(fallback, entry.getKey(), entry.getValue());
            }
        }
        return fetchPrefer(primary, fallback);
    }

    public String detail(String id) throws Exception {
        return Cms.fetch(Cms.query(site.api, "ac", detailAction(), "ids", id), site.headers);
    }

    public String search(String keyword, int page) throws Exception {
        return fetchPrefer(
                Cms.query(site.api, "ac", listAction(), "wd", keyword, "pg", "" + page),
                Cms.query(site.api, "ac", detailAction(), "wd", keyword, "pg", "" + page));
    }

    public boolean requiresExternalRuntime() {
        return false;
    }

    private String fetchPrefer(String primary, String fallback) throws Exception {
        Exception primaryError = null;
        try {
            String raw = Cms.fetch(primary, site.headers);
            if (hasVideos(raw)) return raw;
        } catch (Exception e) {
            primaryError = e;
        }
        try {
            return Cms.fetch(fallback, site.headers);
        } catch (Exception fallbackError) {
            if (primaryError != null) throw primaryError;
            throw fallbackError;
        }
    }

    private static boolean hasVideos(String raw) {
        if (raw == null || raw.trim().isEmpty() || Cms.isHtml(raw)) return false;
        try {
            return !Cms.listing(raw).videos.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean hasCategories(String raw) {
        if (raw == null || raw.trim().isEmpty() || Cms.isHtml(raw)) return false;
        try {
            return !Cms.categories(raw).isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    /** Copy {@code class} from list response into videolist JSON so home keeps categories + covers. */
    private static String mergeClassInto(String videoRaw, String listRaw) throws Exception {
        JSONObject video = new JSONObject(videoRaw);
        JSONObject list = new JSONObject(listRaw);
        JSONArray cls = list.optJSONArray("class");
        if (cls != null && cls.length() > 0) {
            video.put("class", cls);
        }
        return video.toString();
    }
}
