// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.lemon.yingshi.tv;

import java.net.URI;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** Public update metadata policy, also tested without Android. */
final class UpdatePolicy {
    static final long MAX_APK = 128L * 1024 * 1024;
    static final String GITHUB_OWNER = "jia070310";
    static final String GITHUB_REPO = "lemonTV-Film";
    static final String GITHUB_RELEASES_API =
            "https://api.github.com/repos/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases?per_page=30";
    static final String GITHUB_PROXY = "https://gh-proxy.org/";
    /** Digest placeholder: GitHub Releases assets have no feed sha256; verify package+signer only. */
    static final String GITHUB_ASSET_SHA =
            "0000000000000000000000000000000000000000000000000000000000000000";

    static final String FEED =
            "https://raw.githubusercontent.com/"
                    + GITHUB_OWNER
                    + "/"
                    + GITHUB_REPO
                    + "/main/updates/";
    static final String MIRROR = GITHUB_PROXY + "https://github.com/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases/download/";

    static String[] feeds(String channel) {
        if (!"stable".equals(channel) && !"preview".equals(channel))
            throw new IllegalArgumentException("channel");
        // LomenTV0-style: GitHub Releases API first, raw JSON feeds as fallback.
        return new String[] {GITHUB_RELEASES_API, FEED + channel + ".json"};
    }

    static String platform(boolean mobile) {
        return mobile ? "android-mobile" : "android-tv";
    }

    static boolean mobileEdition(String edition) {
        if ("mobile".equals(edition)) return true;
        if ("tv".equals(edition)) return false;
        throw new IllegalArgumentException("Unknown application edition");
    }

    static String[] feeds(String channel, boolean mobile) {
        if (!"stable".equals(channel) && !"preview".equals(channel))
            throw new IllegalArgumentException("channel");
        String name = platform(mobile) + ("preview".equals(channel) ? "-preview" : "");
        return new String[] {
            GITHUB_RELEASES_API, FEED + name + ".json", FEED + channel + ".json"
        };
    }

    static boolean isGithubReleasesApi(String url) {
        return url != null && url.startsWith(GITHUB_RELEASES_API.split("\\?")[0]);
    }

    static boolean githubAssetSha(String sha) {
        return GITHUB_ASSET_SHA.equals(sha);
    }

    /** Parse 1.0.16 -> 10016 (same rule as LomenTV0 VersionCheckService). */
    static int versionCodeFromName(String versionName) {
        if (versionName == null || versionName.isEmpty()) return 0;
        try {
            String cleaned = versionName.trim();
            int dash = cleaned.indexOf('-');
            if (dash > 0) cleaned = cleaned.substring(0, dash);
            int code = 0;
            for (String part : cleaned.split("\\.")) {
                code = code * 100 + Integer.parseInt(part);
            }
            return code;
        } catch (Exception e) {
            return 0;
        }
    }

    static String extractVersionName(String tagName) {
        if (tagName == null) return "";
        String tag = tagName.trim();
        if (tag.regionMatches(true, 0, "v", 0, 1)) tag = tag.substring(1);
        String lower = tag.toLowerCase(Locale.ROOT);
        if (lower.startsWith("mobile-v")) return tag.substring("mobile-v".length());
        if (lower.startsWith("mobile")) return tag.substring("mobile".length()).replaceFirst("^[-vV]+", "");
        if (lower.startsWith("tv-v")) return tag.substring("tv-v".length());
        if (lower.startsWith("tv-")) return tag.substring(3);
        return tag;
    }

    static boolean releaseMatchesPlatform(String tagName, boolean mobile) {
        String tag = tagName == null ? "" : tagName.toLowerCase(Locale.ROOT);
        return mobile ? tag.contains("mobile") : !tag.contains("mobile");
    }

    static JSONObject findPlatformApk(JSONArray assets, boolean mobile) throws Exception {
        if (assets == null) return null;
        JSONObject tvFallback = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            String name = asset.optString("name", "").toLowerCase(Locale.ROOT);
            if (!name.endsWith(".apk")) continue;
            if (mobile) {
                if (name.contains("mobile")) return asset;
            } else {
                if (name.contains("mobile")) continue;
                if (name.contains("tv") || name.equals("app-release.apk") || name.contains("lomentv"))
                    return asset;
                if (tvFallback == null) tvFallback = asset;
            }
        }
        return mobile ? null : tvFallback;
    }

    /** Build schema-1 update metadata from a GitHub Releases API payload (array or single). */
    static JSONObject releaseFromGithubApi(String rawJson, String channel, boolean mobile)
            throws Exception {
        JSONArray releases;
        String trimmed = rawJson == null ? "" : rawJson.trim();
        if (trimmed.startsWith("[")) {
            releases = new JSONArray(trimmed);
        } else if (trimmed.startsWith("{")) {
            releases = new JSONArray().put(new JSONObject(trimmed));
        } else {
            throw new IllegalArgumentException("Invalid GitHub releases payload");
        }
        boolean wantPreview = "preview".equals(channel);
        for (int i = 0; i < releases.length(); i++) {
            JSONObject release = releases.getJSONObject(i);
            if (release.optBoolean("draft", false)) continue;
            boolean prerelease = release.optBoolean("prerelease", false);
            if (wantPreview != prerelease && !wantPreview && prerelease) continue;
            if (wantPreview && !prerelease) {
                // Prefer prerelease tags for preview channel, but allow stable if none later.
            }
            String tagName = release.optString("tag_name", "");
            if (!releaseMatchesPlatform(tagName, mobile)) continue;
            JSONObject asset = findPlatformApk(release.optJSONArray("assets"), mobile);
            if (asset == null) continue;
            String version = extractVersionName(tagName);
            int code = versionCodeFromName(version);
            if (code <= 0) continue;
            if ("stable".equals(channel) && prerelease) continue;
            String githubUrl = asset.getString("browser_download_url");
            if (!apkUrl(githubUrl) && !apkUrl(proxyDownloadUrl(githubUrl)))
                throw new IllegalArgumentException("APK edition");
            long size = asset.getLong("size");
            JSONObject data = new JSONObject();
            data.put("schema", 1);
            data.put("platform", platform(mobile));
            data.put("versionCode", code);
            data.put("versionName", version);
            data.put("minSdk", 23);
            data.put("size", size);
            data.put("sha256", GITHUB_ASSET_SHA);
            data.put("url", proxyDownloadUrl(githubUrl));
            data.put("githubUrl", githubUrl);
            data.put("prerelease", prerelease);
            data.put("notes", release.optString("body", ""));
            validate(code, version, 23, size, GITHUB_ASSET_SHA, data.getString("url"), prerelease, channel, mobile);
            return data;
        }
        // Preview fallback: accept newest matching non-draft if no prerelease matched.
        if (wantPreview) {
            for (int i = 0; i < releases.length(); i++) {
                JSONObject release = releases.getJSONObject(i);
                if (release.optBoolean("draft", false)) continue;
                String tagName = release.optString("tag_name", "");
                if (!releaseMatchesPlatform(tagName, mobile)) continue;
                JSONObject asset = findPlatformApk(release.optJSONArray("assets"), mobile);
                if (asset == null) continue;
                String version = extractVersionName(tagName);
                int code = versionCodeFromName(version);
                if (code <= 0) continue;
                String githubUrl = asset.getString("browser_download_url");
                long size = asset.getLong("size");
                boolean prerelease = release.optBoolean("prerelease", false);
                JSONObject data = new JSONObject();
                data.put("schema", 1);
                data.put("platform", platform(mobile));
                data.put("versionCode", code);
                data.put("versionName", version);
                data.put("minSdk", 23);
                data.put("size", size);
                data.put("sha256", GITHUB_ASSET_SHA);
                data.put("url", proxyDownloadUrl(githubUrl));
                data.put("githubUrl", githubUrl);
                data.put("prerelease", prerelease);
                data.put("notes", release.optString("body", ""));
                validate(
                        code,
                        version,
                        23,
                        size,
                        GITHUB_ASSET_SHA,
                        data.getString("url"),
                        true,
                        "preview",
                        mobile);
                return data;
            }
        }
        throw new IllegalArgumentException("No matching GitHub release");
    }

    static String proxyDownloadUrl(String githubUrl) {
        if (githubUrl == null) return "";
        if (githubUrl.startsWith(GITHUB_PROXY)) return githubUrl;
        return GITHUB_PROXY + githubUrl;
    }

    static boolean editionUrl(String url, String version, boolean mobile) {
        if (!apkUrl(url)) return false;
        String file = url.substring(url.lastIndexOf('/') + 1);
        String lower = file.toLowerCase(Locale.ROOT);
        String named = "LomenTV-" + version + "-" + platform(mobile) + ".apk";
        String legacyMarco = "MarcoMovie-" + version + "-" + platform(mobile) + ".apk";
        if (file.equals(named) || file.equals(legacyMarco)) return true;
        if (!(isLemonGithubApk(url) || isLemonProxyApk(url))) return false;
        // LomenTV0 release asset names: LomenTV-release-vX.Y.Z.apk / LomenMobile-release-vX.Y.Z.apk
        if (lower.startsWith("lomentv-release-") || lower.startsWith("lomenmobile-release-")) {
            if (lower.contains("mobile")) return mobile;
            return !mobile;
        }
        // Versioned LomenTV/MarcoMovie platform names must match exactly.
        if (lower.startsWith("lomentv-") || lower.startsWith("marcomovie-")) return false;
        // Other GitHub API assets: never cross phone/TV packages.
        if (lower.contains("mobile")) return mobile;
        return !mobile;
    }

    /** Tag segment from /releases/download/{tag}/{file.apk}. */
    static String releaseTagFromApkUrl(String url) {
        try {
            String value = url;
            if (value != null && value.startsWith(GITHUB_PROXY))
                value = value.substring(GITHUB_PROXY.length());
            URI u = new URI(value);
            String prefix =
                    "/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases/download/";
            String path = u.getPath();
            if (path == null || !path.startsWith(prefix)) return null;
            String rest = path.substring(prefix.length());
            int slash = rest.indexOf('/');
            if (slash <= 0) return null;
            return rest.substring(0, slash);
        } catch (Exception e) {
            return null;
        }
    }

    /** Keep the release's actual tag; never switch editions when retrying a download. */
    static String[] downloads(String version, boolean mobile, String primary, String github) {
        if (!editionUrl(primary, version, mobile))
            throw new IllegalArgumentException("APK edition");
        String file = primary.substring(primary.lastIndexOf('/') + 1);
        if (github == null || github.isEmpty()) {
            if (primary.startsWith("https://github.com/")) github = primary;
            else if (primary.startsWith(GITHUB_PROXY)) {
                github = primary.substring(GITHUB_PROXY.length());
            } else {
                github = downloads(version, mobile)[1];
            }
        }
        String tag = releaseTagFromApkUrl(github);
        if (!github.startsWith("https://github.com/")
                || !editionUrl(github, version, mobile)
                || !github.endsWith("/" + file)
                || tag == null
                || !releaseMatchesPlatform(tag, mobile))
            throw new IllegalArgumentException("Invalid release download URL");
        String proxied = proxyDownloadUrl(github);
        return new String[] {proxied, github};
    }

    static String[] downloads(String version) {
        return downloads(version, false);
    }

    static String[] downloads(String version, boolean mobile) {
        if (version == null
                || !version.matches("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[a-zA-Z0-9.]+)?")
                || version.length() > 48) throw new IllegalArgumentException("version");
        String file =
                "LomenTV-"
                        + version
                        + "-"
                        + platform(mobile)
                        + ".apk";
        String tag = (mobile ? "mobile-v" : "v") + version;
        String github =
                "https://github.com/"
                        + GITHUB_OWNER
                        + "/"
                        + GITHUB_REPO
                        + "/releases/download/"
                        + tag
                        + "/"
                        + file;
        return new String[] {proxyDownloadUrl(github), github};
    }

    static boolean isLemonGithubApk(String value) {
        try {
            URI u = new URI(value);
            if (!"https".equals(u.getScheme())
                    || !"github.com".equals(u.getHost())
                    || u.getUserInfo() != null
                    || u.getPort() != -1
                    || u.getQuery() != null
                    || u.getFragment() != null
                    || !u.getPath().endsWith(".apk")
                    || !u.getRawPath().equals(u.getPath())
                    || u.getPath().contains("..")) return false;
            // Expect /owner/repo/releases/download/{tag}/{file.apk}
            String prefix =
                    "/"
                            + GITHUB_OWNER
                            + "/"
                            + GITHUB_REPO
                            + "/releases/download/";
            String path = u.getPath();
            if (!path.startsWith(prefix)) return false;
            String rest = path.substring(prefix.length());
            int slash = rest.indexOf('/');
            return slash > 0 && slash < rest.length() - 1 && rest.indexOf('/', slash + 1) < 0;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean isLemonProxyApk(String value) {
        if (value == null || !value.startsWith(GITHUB_PROXY)) return false;
        return isLemonGithubApk(value.substring(GITHUB_PROXY.length()));
    }

    static boolean apkUrl(String value) {
        try {
            if (isLemonProxyApk(value)) return true;
            URI u = new URI(value);
            return "https".equals(u.getScheme())
                    && u.getUserInfo() == null
                    && u.getPort() == -1
                    && u.getQuery() == null
                    && u.getFragment() == null
                    && (("github.com".equals(u.getHost())
                                    && u.getPath()
                                            .startsWith(
                                                    "/"
                                                            + GITHUB_OWNER
                                                            + "/"
                                                            + GITHUB_REPO
                                                            + "/releases/download/")
                                    && u.getPath().endsWith(".apk"))
                            || ("raw.githubusercontent.com".equals(u.getHost())
                                    && u.getPath().endsWith(".apk")))
                    && !u.getPath().contains("..")
                    && u.getRawPath().equals(u.getPath());
        } catch (Exception e) {
            return false;
        }
    }

    static boolean transferUrl(String value) {
        try {
            if (value != null && value.startsWith(GITHUB_PROXY)) {
                return transferUrl(value.substring(GITHUB_PROXY.length()));
            }
            URI u = new URI(value);
            String h = u.getHost();
            return "https".equals(u.getScheme())
                    && u.getUserInfo() == null
                    && u.getPort() == -1
                    && ("raw.githubusercontent.com".equals(h)
                            || "github.com".equals(h)
                            || "api.github.com".equals(h)
                            || "gh-proxy.org".equals(h)
                            || "release-assets.githubusercontent.com".equals(h)
                            || "objects.githubusercontent.com".equals(h));
        } catch (Exception e) {
            return false;
        }
    }

    static void validate(
            int code,
            String version,
            int minSdk,
            long size,
            String sha,
            String url,
            boolean preview,
            String channel) {
        validate(code, version, minSdk, size, sha, url, preview, channel, false);
    }

    static void validate(
            int code,
            String version,
            int minSdk,
            long size,
            String sha,
            String url,
            boolean preview,
            String channel,
            boolean mobile) {
        if (code <= 0
                || version == null
                || !version.matches("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[a-zA-Z0-9.]+)?")
                || version.length() > 48
                || minSdk < 23
                || minSdk > 100
                || size < 1
                || size > MAX_APK
                || sha == null
                || !sha.matches("[a-f0-9]{64}")
                || !apkUrl(url)
                || !editionUrl(url, version, mobile)
                || (!"stable".equals(channel) && !"preview".equals(channel))
                || ("stable".equals(channel) && preview))
            throw new IllegalArgumentException("Invalid update metadata");
    }

    static boolean newer(int offered, int installed) {
        return offered > installed;
    }

    static long resumeOffset(long requested, int status, String range, long size)
            throws java.io.IOException {
        if (requested < 0 || requested >= size) throw new java.io.IOException("invalid offset");
        if (status == 200) return 0;
        if (status == 404) throw new java.io.IOException("http 404");
        if (status != 206 || requested == 0 || range == null)
            throw new java.io.IOException("invalid range response");
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matcher(range);
        try {
            if (!m.matches()
                    || Long.parseLong(m.group(1)) != requested
                    || Long.parseLong(m.group(2)) != size - 1
                    || Long.parseLong(m.group(3)) != size)
                throw new java.io.IOException("range mismatch");
        } catch (NumberFormatException e) {
            throw new java.io.IOException("range number", e);
        }
        return requested;
    }
}
