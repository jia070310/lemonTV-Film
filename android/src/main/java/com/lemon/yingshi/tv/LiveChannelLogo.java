package com.lemon.yingshi.tv;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Channel logo (台标) resolver aligned with mytv / 柠檬直播:
 * prefer {@code tvg-logo}, otherwise fetch fanmingming live PNGs by channel name
 * with disk + memory cache.
 */
final class LiveChannelLogo {
    private static final String DIR = "channel_logos";
    private static final String GITHUB_PROXY = "https://ghproxy.net/";
    private static final String FANMINGMING_RAW =
            "https://raw.githubusercontent.com/fanmingming/live/main/tv/";
    private static final Pattern SUFFIX =
            Pattern.compile(
                    "(综合|财经|综艺|中文国际|体育赛事|体育|电影|国防军事|电视剧|纪录|戏曲|社会与法|新闻|少儿|音乐|农业农村|欧洲|美洲)$");
    private static final Pattern CCTV =
            Pattern.compile("^(CCTV\\d+\\+?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CGTN =
            Pattern.compile("^(CGTN[^\\s]*)", Pattern.CASE_INSENSITIVE);

    private static final LruCache<String, Bitmap> MEMORY =
            new LruCache<String, Bitmap>(48) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return 1;
                }
            };
    private static final ExecutorService WORKER =
            Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "live-channel-logo");
                t.setDaemon(true);
                return t;
            });

    private LiveChannelLogo() {}

    static void bind(
            final MainActivity a,
            final LiveCatalog.Channel channel,
            final ImageView image,
            final TextView placeholder) {
        if (a == null || channel == null || image == null) return;
        final String direct = channel.logo == null ? "" : channel.logo.trim();
        final String name = channel.name == null ? "" : channel.name.trim();
        final String id = channel.id == null ? "" : channel.id.trim();
        final Object token = System.identityHashCode(image) + ":" + name + ":" + direct;
        image.setTag(token);
        image.setVisibility(View.GONE);
        if (placeholder != null) placeholder.setVisibility(View.VISIBLE);

        WORKER.execute(
                () -> {
                    Bitmap bmp = null;
                    if (!direct.isEmpty() && Cms.isHttp(direct)) {
                        bmp = loadUrl(a, cacheKey("url:" + direct), direct);
                    }
                    if (bmp == null) {
                        for (String candidate : fileNameCandidates(name, id)) {
                            bmp = MEMORY.get(candidate);
                            if (bmp != null) break;
                            bmp = loadDisk(a, candidate);
                            if (bmp != null) {
                                MEMORY.put(candidate, bmp);
                                break;
                            }
                            String url = resolveFanmingmingUrl(candidate);
                            bmp = downloadAndCache(a, candidate, url);
                            if (bmp != null) break;
                        }
                    }
                    final Bitmap ready = bmp;
                    a.ui.post(
                            () -> {
                                if (!token.equals(image.getTag())) return;
                                if (ready != null) {
                                    image.setImageBitmap(ready);
                                    image.setVisibility(View.VISIBLE);
                                    if (placeholder != null) placeholder.setVisibility(View.GONE);
                                } else {
                                    image.setImageDrawable(null);
                                    image.setVisibility(View.GONE);
                                    if (placeholder != null) placeholder.setVisibility(View.VISIBLE);
                                }
                            });
                });
    }

    static List<String> fileNameCandidates(String name, String channelName) {
        Set<String> out = new LinkedHashSet<>();
        addCandidate(out, name);
        addCandidate(out, channelName);
        addCandidate(out, stripSuffix(name));
        addCandidate(out, stripSuffix(channelName));
        Matcher cctv = CCTV.matcher(name == null ? "" : name.trim());
        if (cctv.find()) addCandidate(out, cctv.group(1));
        Matcher cgtn = CGTN.matcher(name == null ? "" : name.trim());
        if (cgtn.find()) addCandidate(out, cgtn.group(1));
        return new ArrayList<>(out);
    }

    private static String stripSuffix(String value) {
        if (value == null) return "";
        return SUFFIX.matcher(value.trim()).replaceFirst("").trim();
    }

    private static void addCandidate(Set<String> out, String value) {
        if (value == null) return;
        String v = value.trim();
        if (!v.isEmpty()) out.add(v);
    }

    private static String resolveFanmingmingUrl(String fileName) {
        String encoded;
        try {
            encoded = URLEncoder.encode(fileName.trim(), "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            encoded = fileName.trim();
        }
        return GITHUB_PROXY + FANMINGMING_RAW + encoded + ".png";
    }

    private static String cacheKey(String raw) {
        return raw.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private static File cacheFile(MainActivity a, String key) {
        File dir = new File(a.getCacheDir(), DIR);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, cacheKey(key) + ".png");
    }

    private static Bitmap loadDisk(MainActivity a, String key) {
        File file = cacheFile(a, key);
        if (!file.exists() || file.length() == 0L) return null;
        try {
            return BitmapFactory.decodeFile(file.getAbsolutePath());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap loadUrl(MainActivity a, String key, String url) {
        Bitmap cached = MEMORY.get(key);
        if (cached != null) return cached;
        cached = loadDisk(a, key);
        if (cached != null) {
            MEMORY.put(key, cached);
            return cached;
        }
        return downloadAndCache(a, key, url);
    }

    private static Bitmap downloadAndCache(MainActivity a, String key, String url) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 10; TV) AppleWebKit/537.36 "
                            + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                conn.disconnect();
                return null;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                int total = 0;
                while ((n = in.read(buf)) >= 0) {
                    bos.write(buf, 0, n);
                    total += n;
                    if (total > 2 * 1024 * 1024) return null;
                }
            } finally {
                conn.disconnect();
            }
            byte[] bytes = bos.toByteArray();
            if (bytes.length == 0) return null;
            File file = cacheFile(a, key);
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(bytes);
            } catch (Throwable ignored) {
            }
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (bmp != null) MEMORY.put(key, bmp);
            return bmp;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
