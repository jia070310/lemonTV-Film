package com.lemon.yingshi.tv;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONObject;

/**
 * Global sensitive-keyword filter for all MacCMS resources (categories, filter chips, video
 * titles). Hidden-per-site category IDs are no longer used in the UI.
 */
final class PrivacyStore {
    /** Built-in presets for MacCMS adult / soft categories. */
    static final String PRESET_KEYWORDS = "伦理,福利,写真";

    private PrivacyStore() {}

    /** Kept for call-site compatibility; only {@code keywords} is used. */
    static final class Profile {
        String keywords = "";
        String hiddenTypeIds = "";
    }

    static Profile getActiveProfile(MainActivity a) {
        ensureMigratedToGlobal(a);
        ensurePresetSeed(a);
        Profile p = new Profile();
        p.keywords = globalKeywords(a);
        return p;
    }

    /** @deprecated use {@link #getActiveProfile}; base is ignored (global keywords). */
    static Profile getProfile(MainActivity a, String baseOrAny) {
        return getActiveProfile(a);
    }

    static String globalKeywords(MainActivity a) {
        if (a == null || a.prefs == null) return "";
        ensureMigratedToGlobal(a);
        ensurePresetSeed(a);
        String kw = a.prefs.getString(Prefs.PRIVACY_KEYWORDS, "");
        return kw == null ? "" : kw.trim();
    }

    static void saveKeywords(MainActivity a, String keywords) {
        if (a == null || a.prefs == null) return;
        String kw = keywords == null ? "" : keywords.trim();
        a.prefs
                .edit()
                .putString(Prefs.PRIVACY_KEYWORDS, kw)
                .putBoolean(Prefs.PRIVACY_KEYWORDS_PRESET_SEEDED, true)
                .apply();
    }

    /** One-shot: empty keywords get the built-in presets. */
    private static void ensurePresetSeed(MainActivity a) {
        if (a == null || a.prefs == null) return;
        if (a.prefs.getBoolean(Prefs.PRIVACY_KEYWORDS_PRESET_SEEDED, false)) return;
        String kw = a.prefs.getString(Prefs.PRIVACY_KEYWORDS, "");
        if (kw == null || kw.trim().isEmpty()) {
            a.prefs
                    .edit()
                    .putString(Prefs.PRIVACY_KEYWORDS, PRESET_KEYWORDS)
                    .putBoolean(Prefs.PRIVACY_KEYWORDS_PRESET_SEEDED, true)
                    .apply();
        } else {
            a.prefs.edit().putBoolean(Prefs.PRIVACY_KEYWORDS_PRESET_SEEDED, true).apply();
        }
    }

    /** @deprecated base ignored; use {@link #saveKeywords(MainActivity, String)}. */
    static void saveKeywords(MainActivity a, String baseOrAny, String keywords) {
        saveKeywords(a, keywords);
    }

    static void clearKeywords(MainActivity a) {
        if (a == null || a.prefs == null) return;
        a.prefs.edit().remove(Prefs.PRIVACY_KEYWORDS).apply();
    }

    /** @deprecated clears global keywords only. */
    static void clearProfile(MainActivity a, String baseOrAny) {
        clearKeywords(a);
    }

    static String activeBase(MainActivity a) {
        if (a == null || a.prefs == null) return "";
        String base =
                MacCmsBridge.normalizeBaseUrl(a.prefs.getString(MacCmsBridge.PREFS_ACTIVE, ""));
        if (base.isEmpty() && a.configOrigin != null) {
            base = MacCmsBridge.normalizeBaseUrl(a.configOrigin);
        }
        return base;
    }

    static Set<String> hiddenIdSet(Profile p) {
        // Manual hide-by-id removed; keyword filter covers all sites.
        return new LinkedHashSet<>();
    }

    static List<String> keywordList(Profile p) {
        List<String> out = new ArrayList<>();
        if (p == null || p.keywords == null || p.keywords.trim().isEmpty()) return out;
        for (String part : p.keywords.split("[,、|]")) {
            String t = part.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }

    static List<Cms.Category> filterCategories(MainActivity a, List<Cms.Category> all) {
        return filterCategories(all, getActiveProfile(a));
    }

    static List<Cms.Category> filterCategories(List<Cms.Category> all, Profile profile) {
        if (all == null || all.isEmpty()) return new ArrayList<>();
        List<String> keywords = keywordList(profile);
        if (keywords.isEmpty()) return new ArrayList<>(all);

        List<String> lowerKw = new ArrayList<>();
        for (String k : keywords) lowerKw.add(k.toLowerCase(Locale.ROOT));

        Set<String> blocked = new LinkedHashSet<>();
        for (Cms.Category c : all) {
            if (c == null || c.id == null || c.id.isEmpty()) continue;
            if (nameBlocked(c.name, lowerKw)) blocked.add(c.id);
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Cms.Category c : all) {
                if (c == null || c.id == null || c.id.isEmpty()) continue;
                if (blocked.contains(c.id)) continue;
                String pid = Cms.normalizeTypePid(c.parentId);
                if (!pid.isEmpty() && blocked.contains(pid)) {
                    blocked.add(c.id);
                    changed = true;
                }
            }
        }

        List<Cms.Category> out = new ArrayList<>();
        for (Cms.Category c : all) {
            if (c == null || c.id == null || c.id.isEmpty()) continue;
            if (!blocked.contains(c.id)) out.add(c);
        }
        return out;
    }

    static void stripKeywordChoices(
            List<VideoFilters.Definition> definitions, Profile profile) {
        if (definitions == null || definitions.isEmpty()) return;
        List<String> keywords = keywordList(profile);
        if (keywords.isEmpty()) return;
        List<String> lowerKw = new ArrayList<>();
        for (String k : keywords) lowerKw.add(k.toLowerCase(Locale.ROOT));
        for (VideoFilters.Definition def : definitions) {
            if (def == null || def.choices == null || def.choices.size() <= 1) continue;
            List<VideoFilters.Choice> kept = new ArrayList<>();
            for (VideoFilters.Choice c : def.choices) {
                if (c == null) continue;
                if (c.value == null || c.value.isEmpty()) {
                    kept.add(c);
                    continue;
                }
                if (!nameBlocked(c.label, lowerKw)) kept.add(c);
            }
            if (kept.size() != def.choices.size()) {
                def.choices.clear();
                def.choices.addAll(kept);
            }
        }
    }

    static List<Cms.Video> filterVideos(MainActivity a, List<Cms.Video> videos) {
        if (videos == null || videos.isEmpty()) return videos == null ? new ArrayList<>() : videos;
        List<String> keywords = keywordList(getActiveProfile(a));
        if (keywords.isEmpty()) return videos;
        List<String> lowerKw = new ArrayList<>();
        for (String k : keywords) lowerKw.add(k.toLowerCase(Locale.ROOT));
        List<Cms.Video> out = new ArrayList<>();
        for (Cms.Video v : videos) {
            if (v == null) continue;
            String blob =
                    ((v.title == null ? "" : v.title)
                                    + " "
                                    + (v.remarks == null ? "" : v.remarks)
                                    + " "
                                    + (v.genre == null ? "" : v.genre))
                            .toLowerCase(Locale.ROOT);
            boolean hit = false;
            for (String k : lowerKw) {
                if (blob.contains(k)) {
                    hit = true;
                    break;
                }
            }
            if (!hit) out.add(v);
        }
        return out;
    }

    private static boolean nameBlocked(String name, List<String> lowerKw) {
        if (name == null || lowerKw.isEmpty()) return false;
        String n = name.toLowerCase(Locale.ROOT);
        for (String k : lowerKw) {
            if (n.contains(k)) return true;
        }
        return false;
    }

    /** Merge per-site profile keywords into one global list once. */
    private static void ensureMigratedToGlobal(MainActivity a) {
        if (a == null || a.prefs == null) return;
        if (a.prefs.getBoolean(Prefs.PRIVACY_KEYWORDS_GLOBAL_MIGRATED, false)) return;
        LinkedHashSet<String> merged = new LinkedHashSet<>();
        String legacy = a.prefs.getString(Prefs.PRIVACY_KEYWORDS, "");
        addKeywords(merged, legacy);
        String raw = a.prefs.getString(Prefs.PRIVACY_PROFILES_JSON, "");
        if (raw != null && !raw.trim().isEmpty()) {
            try {
                JSONObject root = new JSONObject(raw);
                Iterator<String> keys = root.keys();
                while (keys.hasNext()) {
                    JSONObject o = root.optJSONObject(keys.next());
                    if (o != null) addKeywords(merged, o.optString("keywords", ""));
                }
            } catch (Exception ignored) {
            }
        }
        if (merged.isEmpty()) addKeywords(merged, PRESET_KEYWORDS);
        StringBuilder sb = new StringBuilder();
        for (String k : merged) {
            if (sb.length() > 0) sb.append(',');
            sb.append(k);
        }
        a.prefs
                .edit()
                .putString(Prefs.PRIVACY_KEYWORDS, sb.toString())
                .putBoolean(Prefs.PRIVACY_KEYWORDS_GLOBAL_MIGRATED, true)
                .putBoolean(Prefs.PRIVACY_KEYWORDS_PRESET_SEEDED, true)
                .apply();
    }

    private static void addKeywords(Set<String> into, String raw) {
        if (raw == null || raw.trim().isEmpty()) return;
        for (String part : raw.split("[,、|]")) {
            String t = part.trim();
            if (!t.isEmpty()) into.add(t);
        }
    }
}
