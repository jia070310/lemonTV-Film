package com.lemon.yingshi.tv;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.lemon.yingshi.tv.hud.PlayerHudPrefs;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Future;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Dedicated Android Phone & Tablet application shell styled 1:1 after the iPhone Portrait Liquid
 * Glass UI (`AdaptiveShell` + `AppleLiquidGlassDock`):
 *
 * <ul>
 *   <li>Edge-to-edge transparent status bar over an emerald-obsidian ambient canvas
 *   <li>Floating iOS 27 Liquid Glass 4-Tab Pill Dock (`主页` · `直播` · `片库` · `设置`) with a translucent
 *       selection lens
 *   <li>Scrollable Home header with brand logo, source capsule, netdisk capsule, and search button
 *   <li>3-column `2:3` portrait poster grid with bottom gradient `remarks` overlay and two-line
 *       `title` + `year · area` metadata below
 * </ul>
 */
final class MobileShell {
    static int activeTab = 0;
    static String pendingSearchKeyword = "";

    /** Persistent search session state so returning from Detail keeps search results resident. */
    static final class CachedSearchHit {
        final Cms.Site site;
        final Cms.Video video;

        CachedSearchHit(Cms.Site site, Cms.Video video) {
            this.site = site;
            this.video = video;
        }
    }

    static String cachedSearchKeyword = "";
    static String cachedSearchStatus = "";
    static String cachedSearchSiteFilter = "";
    static final List<CachedSearchHit> cachedSearchHits = new ArrayList<>();
    static int cachedSearchScrollY = 0;
    static int cachedSiteFilterScrollX = 0;
    static SearchCoordinator activeSearchCoordinator;
    static boolean cachedSearchPrivate;

    static void clearSearchSession() {
        if (activeSearchCoordinator != null) activeSearchCoordinator.close();
        activeSearchCoordinator = null;
        cachedSearchKeyword =
                pendingSearchKeyword = cachedSearchStatus = cachedSearchSiteFilter = "";
        cachedSearchHits.clear();
        cachedSearchScrollY = cachedSiteFilterScrollX = 0;
    }

    /** Sub-page of the 片库 tab: 0 history, 1 favorites, 2 downloads. */
    static int mySubTab = 0;

    /**
     * Sub-page of the 设置 tab:
     * 0 = Main 5-card index, 1 = 片源与直播配置, 2 = 播放、解码与字幕, 3 = 界面外观与偏好, 4 = 备份、更新与诊断.
     */
    static int settingsSubPage = 0;

    private final MainActivity a;
    private FrameLayout contentContainer;
    private AmbientCanvasView ambientCanvas;
    private LinearLayout floatingDock;
    private final View[] navTabs = new View[5];
    private final TextView[] navLabels = new TextView[5];
    private final NavGlyph[] navIcons = new NavGlyph[5];
    private static final String[] TAB_NAMES = {"主页", "搜索", "直播", "片库", "设置"};
    private static final int[] DOCK_TAB_INDICES = {0, 2, 3, 4};

    void applyAppearancePreferences() {
        if (ambientCanvas != null) {
            ambientCanvas.reloadWallpaper();
            ambientCanvas.invalidate();
        }
        if (floatingDock != null) {
            int intensity =
                    a.prefs.getInt(
                            Prefs.MOBILE_GLASS_INTENSITY,
                            a.prefs.getBoolean(Prefs.REDUCED_TRANSPARENCY, false) ? 100 : 65);
            int topAlpha = Math.round(0x88 + (intensity / 100f) * 0x6c);
            int botAlpha = Math.round(0x7c + (intensity / 100f) * 0x74);
            floatingDock.setBackground(
                    glassBg(
                            (topAlpha << 24) | 0x001b2421,
                            (botAlpha << 24) | 0x00111715,
                            a.dp(999),
                            a.dp(0.9f),
                            0x36ffffff));
            floatingDock.invalidate();
        }
    }

    // Home tab state (persisted across MobileShell re-renders for the same active site)
    private Cms.Site currentSite;
    static String cachedCategorySiteKey = "";
    static String selectedCategoryId = "";
    private int currentPage = 1;
    private int totalPages = 1;
    private final List<Cms.Video> currentVideos = new ArrayList<>();
    static List<Cms.Category> currentCategories = new ArrayList<>();
    static String filterSchema = "{}";
    static final java.util.Map<String, String> selectedFilters = new java.util.LinkedHashMap<>();
    static int cachedCatScrollX = 0;
    private int homeRequest;
    private boolean homeReady;
    /** 下拉/手动刷新时跳过「新鲜缓存直接返回」，强制走网络。 */
    private boolean forceCategoryNetwork;
    private Runnable resumeHome;
    Runnable reloadCategory;
    private FrameLayout retainedRoot;
    private int retainedWidth, retainedHeight, retainedEpoch;
    private boolean renderedPortrait = true;

    boolean resume() {
        if (!homeReady
                || activeTab != 0
                || retainedRoot == null
                || retainedEpoch != a.engineEpoch
                || retainedWidth != a.windowWidth()
                || retainedHeight != a.windowHeight()
                || renderedPortrait != a.isPortrait()) return false;
        a.cancelPageRequests();
        a.releasePlayer();
        a.generation++;
        ++homeRequest;
        if (resumeHome != null) resumeHome.run();
        resumeMissingPosters(retainedRoot);
        refreshHeaderNetdiskCapsule();
        a.root = retainedRoot;
        a.setContentView(retainedRoot);
        a.watchRootLayout(retainedRoot);
        a.applyMobileSystemBars(false);
        a.scroll = homeScroll;
        a.body = homeBody;
        if (a.current != null) a.current.home = true;
        return true;
    }

    /** Netdisk header capsule removed for lemon MacCMS-only mobile. */
    private void refreshHeaderNetdiskCapsule() {}

    private void resumeMissingPosters(View view) {
        if (view instanceof ImageView
                && ((ImageView) view).getDrawable() == null
                && view.getTag() instanceof String) {
            a.poster((String) view.getTag(), (ImageView) view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                resumeMissingPosters(group.getChildAt(i));
            }
        }
    }

    MobileShell(MainActivity activity) {
        this.a = activity;
    }

    static void show(MainActivity a) {
        new MobileShell(a).render();
    }

    static void openSearchTab(MainActivity a, String initialKeyword) {
        activeTab = 1;
        String kw = initialKeyword == null ? "" : initialKeyword.trim();
        if (!kw.isEmpty()) {
            pendingSearchKeyword = kw;
        }
        if (a.current == null || !a.current.home) {
            boolean pushBack = a.current != null && !a.current.redirect;
            a.open(
                    new MainActivity.Screen(
                            () -> {
                                activeTab = 1;
                                new MobileShell(a).render();
                            }),
                    pushBack);
        } else {
            new MobileShell(a).render();
        }
    }

    private int statusBarHeight() {
        return a.statusBarHeight();
    }

    static GradientDrawable glassBg(
            int topColor, int bottomColor, float radiusPx, float strokePx, int strokeColor) {
        GradientDrawable gd =
                new GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM, new int[] {topColor, bottomColor});
        gd.setCornerRadius(radiusPx);
        if (strokePx > 0) {
            gd.setStroke(Math.max(1, Math.round(strokePx)), strokeColor);
        }
        return gd;
    }

    /**
     * Bottom-sheet drawer selector for all customizable settings on mobile (replaces tap-to-toggle
     * and modal dialogs with a unified slide-up drawer).
     */
    static void showDrawerPicker(
            MainActivity a,
            String title,
            String[] options,
            int selectedIndex,
            PlayerBubble.IntAction onSelect) {
        showDrawerPicker(a, title, "", options, selectedIndex, onSelect);
    }

    static void showDrawerPicker(
            MainActivity a,
            String title,
            String subtitle,
            String[] options,
            int selectedIndex,
            PlayerBubble.IntAction onSelect) {
        final android.app.Dialog dlg = new android.app.Dialog(a);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        if (dlg.getWindow() != null) {
            dlg.getWindow().getDecorView().setTag("app-dialog");
            dlg.getWindow()
                    .setBackgroundDrawable(
                            new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            dlg.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            dlg.getWindow()
                    .setLayout(
                            android.view.WindowManager.LayoutParams.MATCH_PARENT,
                            android.view.WindowManager.LayoutParams.MATCH_PARENT);
        }

        FrameLayout backdrop = new FrameLayout(a);
        backdrop.setMinimumWidth(a.windowWidth());
        backdrop.setMinimumHeight(a.windowHeight());
        backdrop.setBackgroundColor(0x96000000);
        backdrop.setOnClickListener(v -> dlg.dismiss());

        int cardWidth = Math.min(a.windowWidth() - a.dp(32), a.dp(410));
        LinearLayout sheet = a.vertical();
        sheet.setTag("mobile-drawer");
        sheet.setClickable(true);
        sheet.setMinimumWidth(cardWidth);
        sheet.setPadding(a.dp(20), a.dp(18), a.dp(20), a.dp(16));
        GradientDrawable sheetBg =
                new GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[] {0xf41c2421, 0xf8111715});
        sheetBg.setCornerRadius(a.dp(26));
        sheetBg.setStroke(Math.max(1, a.dp(1)), 0x36ffffff);
        sheet.setBackground(sheetBg);

        LinearLayout headerRow = a.row();
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleCol = a.vertical();
        TextView titleView = a.text(title, 18, Color.WHITE);
        titleView.setTypeface(null, Typeface.BOLD);
        titleCol.addView(titleView);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView subView = a.text(subtitle, 12.5f, MainActivity.MUTED);
            subView.setPadding(0, a.dp(4), 0, 0);
            titleCol.addView(subView);
        }
        headerRow.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView closeBtn = a.text("✕", 13.5f, 0xffe5e7eb);
        closeBtn.setGravity(Gravity.CENTER);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setShape(GradientDrawable.OVAL);
        closeBg.setColor(0x22ffffff);
        closeBg.setStroke(Math.max(1, a.dp(1)), 0x28ffffff);
        closeBtn.setBackground(closeBg);
        MobileDetailScreen.bindTouchFeedback(closeBtn);
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(a.dp(32), a.dp(32));
        closeLp.leftMargin = a.dp(8);
        headerRow.addView(closeBtn, closeLp);
        sheet.addView(headerRow, new LinearLayout.LayoutParams(-1, -2));

        a.gap(sheet, 14);

        LinearLayout list = a.vertical();
        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            boolean active = (i == selectedIndex);
            LinearLayout optRow = a.row();
            optRow.setGravity(Gravity.CENTER_VERTICAL);
            optRow.setPadding(a.dp(16), a.dp(13), a.dp(16), a.dp(13));
            optRow.setBackground(
                    active
                            ? glassBg(0x380a84ff, 0x260a84ff, a.dp(16), a.dp(1f), 0x885ac8fa)
                            : glassBg(0xb8202926, 0xb818201d, a.dp(16), a.dp(0.7f), 0x22ffffff));
            MobileDetailScreen.bindTouchFeedback(optRow);

            TextView label = a.text(options[i], 14.5f, active ? Color.WHITE : 0xffe5e7eb);
            label.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
            optRow.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView check = a.text(active ? "✓" : "", 16, 0xff5ac8fa);
            check.setTypeface(null, Typeface.BOLD);
            optRow.addView(check, new LinearLayout.LayoutParams(-2, -2));

            optRow.setOnClickListener(
                    v -> {
                        dlg.dismiss();
                        if (onSelect != null) onSelect.accept(idx);
                    });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = i == options.length - 1 ? a.dp(2) : a.dp(8);
            list.addView(optRow, lp);
        }
        int maxScrollHeight = Math.max(a.dp(180), Math.round(a.windowHeight() * 0.58f));
        list.measure(
                View.MeasureSpec.makeMeasureSpec(cardWidth - a.dp(40), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(list, new ScrollView.LayoutParams(-1, -2));
        sheet.addView(
                scroll,
                new LinearLayout.LayoutParams(
                        -1,
                        Math.min(maxScrollHeight, Math.max(a.dp(48), list.getMeasuredHeight()))));

        FrameLayout.LayoutParams sheetLp =
                new FrameLayout.LayoutParams(cardWidth, -2, Gravity.CENTER);
        sheetLp.topMargin = a.dp(24);
        sheetLp.bottomMargin = a.dp(24);
        backdrop.addView(sheet, sheetLp);

        dlg.setContentView(
                backdrop,
                new android.view.ViewGroup.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow()
                    .setLayout(
                            android.view.WindowManager.LayoutParams.MATCH_PARENT,
                            android.view.WindowManager.LayoutParams.MATCH_PARENT);
            dlg.getWindow().setGravity(Gravity.CENTER);
        }
        if (!a.reduced) {
            sheet.setScaleX(0.95f);
            sheet.setScaleY(0.95f);
            sheet.setAlpha(0f);
            sheet.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(165)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
        }
    }

    /** Mobile entry for adding a MacCMS site (replaces legacy TVBox config import sheet). */
    static void showMobileImportDialog(MainActivity a) {
        MacCmsSettings.showAddDialog(a);
    }

    static void pasteConfigFromClipboard(MainActivity a) {
        ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
        String text = "";
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                text = clip.getItemAt(0).getText().toString().trim();
            }
        }
        if (text.isEmpty()) {
            a.toast("剪贴板为空，请先复制配置网址或源码内容");
            return;
        }
        importTextOrUrl(a, text);
    }

    static byte[] fetchZipBytes(String address) throws Exception {
        if (!Cms.isHttp(address)) {
            throw new IOException("只支持 HTTP(S) 地址");
        }
        URL current = new URL(Cms.normalizeHttp(address));
        Map<String, String> forwardedHeaders = new LinkedHashMap<>();
        forwardedHeaders.put("User-Agent", Cms.USER_AGENT);
        forwardedHeaders.put("Accept", "*/*");
        Map<String, Cms.RedirectCookie> redirectCookies = new LinkedHashMap<>();

        for (int hop = 0; hop < 5; hop++) {
            if (Thread.currentThread().isInterrupted()) {
                throw new java.io.InterruptedIOException();
            }
            HttpURLConnection conn = ProxyAddress.openHttpConnection(current);
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(25000);
            for (Map.Entry<String, String> entry : forwardedHeaders.entrySet()) {
                conn.setRequestProperty(entry.getKey(), entry.getValue());
            }

            try {
                int status = conn.getResponseCode();

                // Track Set-Cookie headers across hops
                List<String> setCookies = conn.getHeaderFields().get("Set-Cookie");
                if (setCookies == null) {
                    for (Map.Entry<String, List<String>> entry :
                            conn.getHeaderFields().entrySet()) {
                        if ("set-cookie".equalsIgnoreCase(entry.getKey())) {
                            setCookies = entry.getValue();
                            break;
                        }
                    }
                }
                List<Cms.RedirectCookie> newCookies = Cms.parseSetCookies(setCookies, current);
                for (Cms.RedirectCookie cookie : newCookies) {
                    redirectCookies.put(
                            cookie.domain
                                    + "|"
                                    + cookie.hostOnly
                                    + "|"
                                    + cookie.path
                                    + "|"
                                    + cookie.name,
                            cookie);
                }

                if (status == 301
                        || status == 302
                        || status == 303
                        || status == 307
                        || status == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) {
                        throw new IOException("重定向缺少地址");
                    }
                    URL target = new URL(current, loc.trim());
                    if (!Cms.isHttp(target.toString())) {
                        throw new IOException("不支持此重定向协议: " + target.getProtocol());
                    }
                    if (target.getUserInfo() != null) {
                        throw new IOException("来源重定向不能注入登录凭据");
                    }
                    forwardedHeaders =
                            Cms.inheritedHeaders(
                                    current.toString(), target.toString(), forwardedHeaders);
                    Cms.mergeRedirectCookies(forwardedHeaders, redirectCookies.values(), target);
                    current = target;
                    continue;
                }

                if (status < 200 || status >= 300) {
                    throw new IOException("远程服务器返回 HTTP " + status);
                }

                try (InputStream in = conn.getInputStream();
                        ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (bos.size() + n > 28 * 1024 * 1024) {
                            throw new IOException("远程包超过 28 MB 限制");
                        }
                        bos.write(buf, 0, n);
                    }
                    return bos.toByteArray();
                }
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("来源重定向次数过多");
    }

    static void importTextOrUrl(MainActivity a, String rawInput) {
        final String pasted = rawInput == null ? "" : rawInput.trim();
        if (pasted.isEmpty()) {
            a.toast("请输入有效的配置网址或源码内容");
            return;
        }
        a.toast("正在读取并解析配置…");
        a.worker.execute(
                () -> {
                    try {
                        String origin = a.configOrigin;
                        String rawJson = pasted;
                        if (Cms.isHttp(pasted)) {
                            origin = Cms.normalizeHttp(pasted);
                            String lowerOrigin = origin.toLowerCase(Locale.ROOT);
                            if (lowerOrigin.endsWith(".zip") || lowerOrigin.contains(".zip?")) {
                                byte[] bytes = fetchZipBytes(origin);
                                LocalSourcePackage pkg =
                                        LocalSourcePackage.open(a.getFilesDir(), bytes);
                                a.ui.post(
                                        () -> {
                                            try {
                                                SourceController.applyLocalPackage(a, pkg);
                                            } catch (Exception ex) {
                                                a.toast("保存配置失败：" + a.message(ex));
                                            }
                                        });
                                return;
                            } else {
                                rawJson = SourceController.fetchImport(a, origin);
                                origin = SourceController.importOrigin(origin);
                            }
                        }
                        try {
                            Cms.Config parsed = Cms.parseConfig(rawJson, origin);
                            final String savedOrigin = origin;
                            a.ui.post(
                                    () -> {
                                        try {
                                            a.saveConfig(parsed, savedOrigin);
                                            a.toast("配置导入成功（共 " + parsed.sites.size() + " 个片源）");
                                        } catch (Exception ex) {
                                            a.toast("保存配置失败：" + a.message(ex));
                                        }
                                    });
                        } catch (Exception parseEx) {
                            String trimmed = rawJson == null ? "" : rawJson.trim();
                            if (trimmed.startsWith("#EXTM3U")
                                    || trimmed.contains("#genre#")
                                    || trimmed.contains(",http://")
                                    || trimmed.contains(",https://")
                                    || trimmed.contains(",rtmp://")
                                    || trimmed.contains(",rtsp://")) {
                                SourceController.importLiveTextOrUrl(a, pasted);
                                return;
                            }
                            throw parseEx;
                        }
                    } catch (Exception e) {
                        a.ui.post(() -> a.toast("配置读取失败：" + a.message(e)));
                    }
                });
    }

    void render() {
        a.clearPlaybackLoading();
        a.cancelArtwork();
        a.cancelPageRequests();
        if (a.current != null) a.current.home = true;
        if (a.searchScreen != null) {
            a.searchScreen.close();
            a.searchScreen = null;
        }
        a.stopWeb();
        a.stopMagnet();
        a.releasePlayer();
        a.generation++;

        // Edge-to-edge transparent status bar over the iPhone emerald-obsidian ambient canvas
        a.applyMobileSystemBars(false);

        resolveActiveSite();

        a.root = a.newGlassBackdropRoot();
        a.root.setBackgroundColor(0xff070c0a);
        a.setContentView(a.root);
        a.watchRootLayout(a.root);
        renderedPortrait = a.isPortrait();
        final boolean builtPortrait = renderedPortrait;
        final FrameLayout shellRoot = a.root;
        shellRoot.addOnLayoutChangeListener(
                (view, l, t, r, b, ol, ot, or, ob) -> {
                    int w = r - l, h = b - t;
                    if (w <= 0 || h <= 0 || a.root != shellRoot) return;
                    a.usableWidth = w;
                    a.usableHeight = h;
                    if ((w < h) != builtPortrait) {
                        a.ui.post(
                                () -> {
                                    if (!a.isFinishing()
                                            && !a.isDestroyed()
                                            && a.root == shellRoot
                                            && a.current != null
                                            && a.current.home) {
                                        MobileShell.show(a);
                                    }
                                });
                    }
                });

        // Layer 0: iOS 27 Emerald-Obsidian Ambient Background / Custom Wallpaper
        ambientCanvas = new AmbientCanvasView(a);
        a.root.addView(ambientCanvas, new FrameLayout.LayoutParams(-1, -1));

        float widthDp = a.windowWidth() / a.getResources().getDisplayMetrics().density;
        boolean tabletSideRail = widthDp >= 640 && !a.isPortrait();
        float navScale = Prefs.clampNavScale(a.prefs.getInt(Prefs.NAV_SCALE_PERCENT, 100)) / 100f;

        if (tabletSideRail) {
            LinearLayout mainRow = a.row();
            mainRow.setGravity(Gravity.TOP);
            a.root.addView(mainRow, new FrameLayout.LayoutParams(-1, -1));

            contentContainer = new FrameLayout(a);
            mainRow.addView(contentContainer, new LinearLayout.LayoutParams(0, -1, 1));

            FrameLayout railWrap = new FrameLayout(a);
            railWrap.setPadding(a.dp(8), statusBarHeight() + a.dp(12), a.dp(12), a.dp(12));
            LinearLayout sideRail = buildNavigationBar(true);
            floatingDock = sideRail;
            FrameLayout.LayoutParams railLp =
                    new FrameLayout.LayoutParams(
                            a.dp(72 * navScale), a.dp(296 * navScale), Gravity.CENTER_VERTICAL);
            railWrap.addView(sideRail, railLp);
            mainRow.addView(railWrap, new LinearLayout.LayoutParams(-2, -1));
        } else {
            // Layer 1: Full-bleed page container
            contentContainer = new FrameLayout(a);
            a.root.addView(contentContainer, new FrameLayout.LayoutParams(-1, -1));

            // Layer 2: Soft top status-bar edge fade (matching iPhone ShaderMask)
            TopEdgeFadeView topFade = new TopEdgeFadeView(a);
            topFade.setClickable(false);
            topFade.setFocusable(false);
            a.root.addView(
                    topFade,
                    new FrameLayout.LayoutParams(-1, statusBarHeight() + a.dp(24), Gravity.TOP));

            // Layer 3: Bottom edge subtle vignette behind the floating dock
            BottomEdgeFadeView bottomFade = new BottomEdgeFadeView(a);
            bottomFade.setClickable(false);
            bottomFade.setFocusable(false);
            a.root.addView(
                    bottomFade,
                    new FrameLayout.LayoutParams(-1, a.dp(92 * navScale), Gravity.BOTTOM));

            // Layer 4: iPhone Floating Liquid Glass 4-Tab Pill Dock
            LinearLayout bottomDock = buildNavigationBar(false);
            floatingDock = bottomDock;
            int dockWidthPx =
                    Math.min(a.dp(286 * navScale), Math.max(a.dp(244), a.windowWidth() - a.dp(32)));
            FrameLayout.LayoutParams dockLp =
                    new FrameLayout.LayoutParams(
                            dockWidthPx,
                            a.dp(64 * navScale),
                            Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            dockLp.bottomMargin = a.dp(16) + a.navigationBarHeight();
            a.root.addView(bottomDock, dockLp);
        }

        switchTab(activeTab);
        retainedRoot = a.root;
        retainedWidth = a.windowWidth();
        retainedHeight = a.windowHeight();
        retainedEpoch = a.engineEpoch;
        if (a.current != null) a.current.mobileHome = this;
    }

    private void resolveActiveSite() {
        currentSite = null;
        if (a.config != null && !a.config.sites.isEmpty()) {
            String wanted = a.prefs.getString(Prefs.SELECTED_SITE, "");
            for (Cms.Site s : a.config.sites) {
                if (s.key.equals(wanted) && a.available(s)) {
                    currentSite = s;
                    break;
                }
            }
            // Skip MacCMS peers that timed out / were marked unavailable.
            if (currentSite != null && MacCmsBridge.isMacCmsSite(currentSite)) {
                Cms.Site healthy = MacCmsHealth.resolveBrowseSite(a, currentSite);
                if (healthy != null && !healthy.key.equals(currentSite.key)) {
                    a.prefs.edit().putString(Prefs.SELECTED_SITE, healthy.key).apply();
                    currentSite = healthy;
                } else if (healthy == null
                        || MacCmsHealth.isPausedSite(a.prefs, currentSite)) {
                    currentSite = healthy;
                }
            }
            if (currentSite == null) {
                for (Cms.Site s : a.config.sites) {
                    if (!a.available(s)) continue;
                    if (MacCmsBridge.isMacCmsSite(s) && MacCmsHealth.isPausedSite(a.prefs, s))
                        continue;
                    currentSite = s;
                    a.prefs.edit().putString(Prefs.SELECTED_SITE, s.key).apply();
                    break;
                }
            }
        }
        String nextSiteKey = currentSite != null ? currentSite.key : "";
        if (!nextSiteKey.equals(cachedCategorySiteKey)) {
            cachedCategorySiteKey = nextSiteKey;
            selectedCategoryId = "";
            currentCategories = new ArrayList<>();
            filterSchema = "{}";
            selectedFilters.clear();
            cachedCatScrollX = 0;
        }
    }

    /**
     * Builds the iPhone Portrait Header Row inside the scrollable Home tab (or standalone top bar):
     * Left brand logo + title, right Source selector capsule, Netdisk capsule, and circular Search
     * icon button.
     */
    private View buildHomeTopHeaderRow() {
        LinearLayout bar = a.row();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(a.dp(16), a.dp(6), a.dp(16), a.dp(6));

        // Left: Brand title only (launcher icon stays on the home screen, not in-app).
        LinearLayout brandRow = a.row();
        brandRow.setTag("home-brand");
        brandRow.setGravity(Gravity.CENTER_VERTICAL);

        boolean compactBrand =
                a.windowWidth() < a.dp(360) || a.getResources().getConfiguration().fontScale > 1.2f;
        TextView brandTitle =
                a.text(
                        a.privateMode ? "隐私 · 退出" : compactBrand ? "柠檬\n影视" : "柠檬影视",
                        compactBrand ? 12 : 14,
                        Color.WHITE);
        brandTitle.setTypeface(null, Typeface.BOLD);
        brandTitle.setSingleLine(!compactBrand);
        brandTitle.setMaxLines(compactBrand ? 2 : 1);
        brandTitle.setContentDescription(a.privateMode ? "退出隐私空间" : "柠檬影视");
        brandRow.addView(brandTitle);
        brandRow.setMinimumHeight(a.dp(44));
        brandRow.setOnClickListener(
                v -> {
                    if (a.privateMode) PrivacySpace.switchSpace(a, false);
                    else PrivacySpace.logoTap(a);
                });
        bar.addView(brandRow, new LinearLayout.LayoutParams(-2, -2));

        // Spacer keeps search on the right edge after removing the home resource switcher.
        View spacer = new View(a);
        LinearLayout.LayoutParams spacerLp = new LinearLayout.LayoutParams(0, a.dp(34), 1f);
        bar.addView(spacer, spacerLp);

        // Circular Liquid Glass Search button (`nav-search`) — 网盘入口已取消
        FrameLayout searchCircle = new FrameLayout(a);
        searchCircle.setTag("nav-search");
        a.glass(searchCircle, 999);
        MobileDetailScreen.bindTouchFeedback(searchCircle);
        searchCircle.setOnClickListener(v -> switchTab(1));
        NavGlyph searchGlyph = new NavGlyph(a, 1);
        searchGlyph.setIconTint(0xfff3f4f6);
        searchCircle.addView(
                searchGlyph, new FrameLayout.LayoutParams(a.dp(17), a.dp(17), Gravity.CENTER));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(a.dp(34), a.dp(34));
        searchLp.leftMargin = a.dp(6);
        bar.addView(searchCircle, searchLp);

        return bar;
    }

    /**
     * Builds the iOS 27 Floating Liquid Glass 4-Tab Pill Dock (`主页` · `直播` · `片库` · `设置`), with an
     * inner translucent glass lens on the active tab and continuous press-and-slide tab switching.
     */
    private LinearLayout buildNavigationBar(final boolean verticalRail) {
        final int touchSlop = a.dp(7);
        LinearLayout bar =
                new LinearLayout(a) {
                    private float downX;
                    private float downY;
                    private boolean sliding;
                    private int pendingTab = -1;

                    @Override
                    public boolean onInterceptTouchEvent(android.view.MotionEvent ev) {
                        int action = ev.getActionMasked();
                        if (action == android.view.MotionEvent.ACTION_DOWN) {
                            downX = ev.getX();
                            downY = ev.getY();
                            sliding = false;
                            pendingTab = -1;
                        } else if (action == android.view.MotionEvent.ACTION_MOVE) {
                            float delta =
                                    verticalRail
                                            ? Math.abs(ev.getY() - downY)
                                            : Math.abs(ev.getX() - downX);
                            if (delta > touchSlop) {
                                sliding = true;
                                return true;
                            }
                        }
                        return super.onInterceptTouchEvent(ev);
                    }

                    @Override
                    public boolean onTouchEvent(android.view.MotionEvent ev) {
                        int action = ev.getActionMasked();
                        if (action == android.view.MotionEvent.ACTION_DOWN
                                || action == android.view.MotionEvent.ACTION_MOVE) {
                            int count = DOCK_TAB_INDICES.length;
                            float pad = a.dp(6);
                            float span = (verticalRail ? getHeight() : getWidth()) - pad * 2f;
                            float coord = (verticalRail ? ev.getY() : ev.getX()) - pad;
                            if (span > 0 && count > 0) {
                                int slot =
                                        Math.max(
                                                0,
                                                Math.min(
                                                        count - 1,
                                                        (int) Math.floor((coord / span) * count)));
                                int targetTab = DOCK_TAB_INDICES[slot];
                                int currentDockTab =
                                        pendingTab >= 0
                                                ? pendingTab
                                                : (activeTab == 1 ? 0 : activeTab);
                                if (targetTab != currentDockTab) {
                                    performHapticFeedback(
                                            android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                                    pendingTab = targetTab;
                                }
                            }
                            return true;
                        }
                        if (action == android.view.MotionEvent.ACTION_UP
                                || action == android.view.MotionEvent.ACTION_CANCEL) {
                            sliding = false;
                            if (action == android.view.MotionEvent.ACTION_UP && pendingTab >= 0)
                                switchTab(pendingTab);
                            pendingTab = -1;
                            return true;
                        }
                        return super.onTouchEvent(ev);
                    }
                };
        bar.setOrientation(verticalRail ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        bar.setTag("home-dock");
        bar.setGravity(Gravity.CENTER);
        bar.setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6));
        a.glass(bar, 26);
        bar.setElevation(a.dp(18));

        String[] navKeys = {"nav-home", "nav-search", "nav-live", "nav-favorites", "nav-settings"};
        float navScale = Prefs.clampNavScale(a.prefs.getInt(Prefs.NAV_SCALE_PERCENT, 100)) / 100f;

        for (int pos = 0; pos < DOCK_TAB_INDICES.length; pos++) {
            final int tabIdx = DOCK_TAB_INDICES[pos];
            LinearLayout tab = a.vertical();
            tab.setTag(navKeys[tabIdx]);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
            MobileDetailScreen.bindTouchFeedback(tab);

            NavGlyph glyph = new NavGlyph(a, tabIdx);
            navIcons[tabIdx] = glyph;
            tab.addView(
                    glyph, new LinearLayout.LayoutParams(a.dp(22 * navScale), a.dp(22 * navScale)));

            TextView label = a.text(TAB_NAMES[tabIdx], 10.5f * navScale, 0xffe5e7eb);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, a.dp(2), 0, 0);
            navLabels[tabIdx] = label;
            tab.addView(label, new LinearLayout.LayoutParams(-2, -2));

            tab.setOnClickListener(v -> switchTab(tabIdx));
            navTabs[tabIdx] = tab;

            LinearLayout.LayoutParams lp =
                    verticalRail
                            ? new LinearLayout.LayoutParams(-1, 0, 1f)
                            : new LinearLayout.LayoutParams(0, -1, 1f);
            bar.addView(tab, lp);
        }
        return bar;
    }

    private int homeScrollY;
    private ScrollView homeScroll;
    private LinearLayout homeBody;

    void switchTab(int index) {
        ++homeRequest;
        homeReady = false;
        ++a.generation;
        if (activeTab == 0 && homeScroll != null) homeScrollY = homeScroll.getScrollY();
        int nextTab = Math.max(0, Math.min(4, index));
        if (nextTab != 1 && activeSearchCoordinator != null) {
            activeSearchCoordinator.close();
            activeSearchCoordinator = null;
        }
        if (nextTab == 4 && activeTab == 4 && MobileIosSettings.hasSubPage()) {
            MobileIosSettings.resetToRoot();
        }
        activeTab = nextTab;
        a.cancelPageRequests();
        // When on Search tab (1), highlight Home (0) in the 4-tab dock
        int highlightedDockTab = activeTab == 1 ? 0 : activeTab;
        for (int pos = 0; pos < DOCK_TAB_INDICES.length; pos++) {
            int i = DOCK_TAB_INDICES[pos];
            boolean selected = i == highlightedDockTab;
            if (navTabs[i] != null) {
                if (selected) {
                    navTabs[i].setBackground(
                            glassBg(0x38ffffff, 0x1effffff, a.dp(20), a.dp(0.8f), 0x52ffffff));
                } else {
                    navTabs[i].setBackground(null);
                }
            }
            if (navLabels[i] != null) {
                navLabels[i].setTextColor(selected ? 0xff0a84ff : 0xffe5e7eb);
                navLabels[i].setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            }
            if (navIcons[i] != null) {
                navIcons[i].setSelectedState(selected);
            }
        }
        contentContainer.removeAllViews();
        switch (activeTab) {
            case 0:
                renderHomeTab();
                break;
            case 1:
                renderSearchTab();
                break;
            case 2:
                renderLiveTab();
                break;
            case 3:
                renderMyTab();
                break;
            case 4:
                renderSettingsTab();
                break;
        }
    }

    // =========================================================================
    // TAB 0: IPHONE PORTRAIT HOME (Scrollable Header + Category Pills + 3-Col Grid)
    // =========================================================================
    private void renderHomeTab() {
        if (a.config == null || currentSite == null) {
            renderEmptyWelcome();
            return;
        }

        final Runnable[] triggerPullRefresh = new Runnable[1];
        final TextView pullRefreshBadge = a.text("↓ 下拉刷新当前内容", 12.5f, MainActivity.WHITE);
        pullRefreshBadge.setTypeface(null, Typeface.BOLD);
        pullRefreshBadge.setGravity(Gravity.CENTER);
        pullRefreshBadge.setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(8));
        pullRefreshBadge.setBackground(
                glassBg(0xd81e2824, 0xd8141b18, a.dp(999), a.dp(0.8f), 0x40ffffff));
        pullRefreshBadge.setElevation(a.dp(12));
        pullRefreshBadge.setVisibility(View.GONE);

        final LinearLayout body = a.vertical();
        final int pullSlop = a.dp(10);
        final int pullThreshold = a.dp(44);
        final int pullMaxOffset = a.dp(76);
        final ScrollView scrollView =
                new ScrollView(a) {
                    private float startX;
                    private float startY;
                    private boolean trackingTopPull;
                    private boolean pullingDown;
                    private float currentPullOffset;

                    @Override
                    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
                        int action = ev.getActionMasked();
                        if (action == android.view.MotionEvent.ACTION_DOWN) {
                            startX = ev.getRawX();
                            startY = ev.getRawY();
                            trackingTopPull = getScrollY() <= 0;
                            pullingDown = false;
                            currentPullOffset = 0f;
                        } else if (action == android.view.MotionEvent.ACTION_MOVE) {
                            if (!trackingTopPull && getScrollY() <= 0) {
                                startX = ev.getRawX();
                                startY = ev.getRawY();
                                trackingTopPull = true;
                            } else if (getScrollY() > 0 && !pullingDown) {
                                trackingTopPull = false;
                            }
                            if (trackingTopPull) {
                                float dx = ev.getRawX() - startX;
                                float dy = ev.getRawY() - startY;
                                if (!pullingDown
                                        && dy > pullSlop
                                        && dy > Math.abs(dx) * 1.2f
                                        && getScrollY() <= 0) {
                                    pullingDown = true;
                                }
                                if (pullingDown) {
                                    currentPullOffset =
                                            Math.max(
                                                    0f,
                                                    Math.min(
                                                            pullMaxOffset,
                                                            (dy - pullSlop) * 0.42f));
                                    body.setTranslationY(currentPullOffset);
                                    pullRefreshBadge.setVisibility(View.VISIBLE);
                                    pullRefreshBadge.setAlpha(
                                            Math.min(1f, currentPullOffset / pullThreshold));
                                    pullRefreshBadge.setText(
                                            currentPullOffset >= pullThreshold
                                                    ? "↑ 松开刷新当前内容"
                                                    : "↓ 下拉刷新当前内容");
                                    return true;
                                }
                            }
                        } else if (action == android.view.MotionEvent.ACTION_UP
                                || action == android.view.MotionEvent.ACTION_CANCEL) {
                            if (pullingDown) {
                                boolean shouldRefresh =
                                        action == android.view.MotionEvent.ACTION_UP
                                                && currentPullOffset >= pullThreshold;
                                pullingDown = false;
                                trackingTopPull = false;
                                currentPullOffset = 0f;
                                body.animate().translationY(0f).setDuration(180).start();
                                if (shouldRefresh && triggerPullRefresh[0] != null) {
                                    pullRefreshBadge.setVisibility(View.VISIBLE);
                                    pullRefreshBadge.setAlpha(1f);
                                    pullRefreshBadge.setText("正在刷新…");
                                    triggerPullRefresh[0].run();
                                } else {
                                    pullRefreshBadge.setVisibility(View.GONE);
                                }
                                return true;
                            }
                            trackingTopPull = false;
                        }
                        return super.dispatchTouchEvent(ev);
                    }
                };
        homeScroll = scrollView;
        scrollView.post(() -> scrollView.scrollTo(0, homeScrollY));
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setClipToPadding(false);
        a.scroll = scrollView;
        contentContainer.addView(scrollView, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams badgeLp =
                new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        badgeLp.topMargin = statusBarHeight() + a.dp(10);
        contentContainer.addView(pullRefreshBadge, badgeLp);

        a.body = body;
        homeBody = body;
        body.setPadding(0, statusBarHeight() + a.dp(8), 0, a.dp(106));
        scrollView.addView(body, new ScrollView.LayoutParams(-1, -2));

        // 1. Scrollable Top Header Row (Brand + Site Capsule + Netdisk Capsule + Search Icon)
        body.addView(buildHomeTopHeaderRow(), new LinearLayout.LayoutParams(-1, -2));

        // 2. History shelf; the newest entry remains first and resumes on tap.
        final LinearLayout historyHost = a.vertical();
        body.addView(historyHost, new LinearLayout.LayoutParams(-1, -2));
        final Runnable refreshHistoryShelf =
                () -> {
                    historyHost.removeAllViews();
                    List<WatchHistory.Entry> history = a.watchHistory();
                    if (history.isEmpty() || !a.prefs.getBoolean(Prefs.MOBILE_SHOW_HISTORY, true)) {
                        return;
                    }
                    LinearLayout histHeader = a.row();
                    histHeader.setGravity(Gravity.CENTER_VERTICAL);
                    histHeader.setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(8));
                    TextView hTitle = a.text("历史记录", 18, MainActivity.WHITE);
                    hTitle.setTypeface(null, Typeface.BOLD);
                    histHeader.addView(hTitle, new LinearLayout.LayoutParams(0, -2, 1));
                    TextView moreHist = a.text("查看全部", 13, 0xff0a84ff);
                    moreHist.setTypeface(null, Typeface.BOLD);
                    MobileDetailScreen.bindTouchFeedback(moreHist);
                    moreHist.setOnClickListener(
                            v -> {
                                mySubTab = 0;
                                switchTab(3);
                            });
                    histHeader.addView(moreHist);
                    historyHost.addView(histHeader, new LinearLayout.LayoutParams(-1, -2));

                    HorizontalScrollView histScroll = new HorizontalScrollView(a);
                    histScroll.setHorizontalScrollBarEnabled(false);
                    histScroll.setClipToPadding(false);
                    histScroll.setPadding(a.dp(16), a.dp(2), a.dp(16), a.dp(2));
                    LinearLayout histRow = a.row();
                    histScroll.addView(histRow);
                    for (int i = 0; i < Math.min(8, history.size()); i++) {
                        final WatchHistory.Entry e = history.get(i);
                        LinearLayout card = a.row();
                        card.setTag("home-history:" + i);
                        card.setGravity(Gravity.CENTER_VERTICAL);
                        card.setPadding(a.dp(10), a.dp(10), a.dp(12), a.dp(10));
                        card.setBackground(
                                glassBg(0xb81e2724, 0xb8151b19, a.dp(18), a.dp(0.8f), 0x2effffff));
                        MobileDetailScreen.bindTouchFeedback(card);
                        card.setOnClickListener(v -> a.resumeHistory(e));

                        ImageView thumb = new ImageView(a);
                        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        thumb.setBackground(a.bg(0xff232b28, 10));
                        thumb.setClipToOutline(true);
                        LinearLayout.LayoutParams thumbLp =
                                new LinearLayout.LayoutParams(a.dp(46), a.dp(64));
                        thumbLp.rightMargin = a.dp(10);
                        card.addView(thumb, thumbLp);
                        if (e.poster != null && !e.poster.isEmpty()) a.poster(e.poster, thumb);

                        LinearLayout meta = a.vertical();
                        TextView t = a.text(e.title, 13.5f, MainActivity.WHITE);
                        t.setTypeface(null, Typeface.BOLD);
                        t.setSingleLine(true);
                        t.setEllipsize(TextUtils.TruncateAt.END);
                        meta.addView(t);

                        TextView sub = a.text(a.historyLabel(e), 11.5f, 0xff9ca3af);
                        sub.setSingleLine(true);
                        sub.setEllipsize(TextUtils.TruncateAt.END);
                        sub.setPadding(0, a.dp(3), 0, a.dp(7));
                        meta.addView(sub);

                        // Progress bar matching iPhone Continue Watching card
                        FrameLayout progTrack = new FrameLayout(a);
                        progTrack.setBackground(a.bg(0x33ffffff, 2));
                        float frac =
                                e.duration > 0
                                        ? Math.max(
                                                0.12f,
                                                Math.min(1f, (float) e.position / e.duration))
                                        : 0.2f;
                        View progFill = new View(a);
                        progFill.setBackground(a.bg(0xff0a84ff, 2));
                        progTrack.addView(
                                progFill,
                                new FrameLayout.LayoutParams(
                                        a.dp(Math.round(126 * frac)), a.dp(3), Gravity.START));
                        meta.addView(progTrack, new LinearLayout.LayoutParams(a.dp(126), a.dp(3)));

                        card.addView(meta, new LinearLayout.LayoutParams(0, -2, 1));

                        LinearLayout.LayoutParams cardLp =
                                new LinearLayout.LayoutParams(a.dp(212), a.dp(84));
                        cardLp.rightMargin = a.dp(12);
                        histRow.addView(card, cardLp);
                    }
                    historyHost.addView(histScroll, new LinearLayout.LayoutParams(-1, -2));
                };
        refreshHistoryShelf.run();

        // 3. Featured Hero Showcase Card Container ("今日首推")
        final FrameLayout heroContainer = new FrameLayout(a);
        heroContainer.setPadding(a.dp(16), a.dp(14), a.dp(16), 0);
        heroContainer.setVisibility(View.GONE);
        body.addView(heroContainer, new LinearLayout.LayoutParams(-1, -2));

        // 4. Horizontal Scrollable Category Pill Bar
        HorizontalScrollView catScroll =
                new HorizontalScrollView(a) {
                    @Override
                    protected void dispatchDraw(Canvas canvas) {
                        int save = canvas.save();
                        canvas.clipRect(getScrollX(), 0, getScrollX() + getWidth(), getHeight());
                        super.dispatchDraw(canvas);
                        canvas.restoreToCount(save);
                    }
                };
        catScroll.setHorizontalScrollBarEnabled(false);
        catScroll.setClipChildren(true);
        catScroll.setClipToPadding(false);
        catScroll.setPadding(a.dp(16), a.dp(14), a.dp(8), a.dp(10));
        catScroll
                .getViewTreeObserver()
                .addOnScrollChangedListener(
                        () -> {
                            if (catScroll.getWidth() > 0) {
                                cachedCatScrollX = catScroll.getScrollX();
                            }
                        });
        final LinearLayout catRow = a.row();
        catRow.setGravity(Gravity.CENTER_VERTICAL);
        catScroll.addView(catRow);
        LinearLayout categoryBar = a.row();
        categoryBar.setClipChildren(true);
        categoryBar.setGravity(Gravity.CENTER_VERTICAL);
        categoryBar.addView(catScroll, new LinearLayout.LayoutParams(0, -2, 1));
        float navScale = Prefs.clampNavScale(a.prefs.getInt(Prefs.NAV_SCALE_PERCENT, 100)) / 100f;
        TextView filterButton = a.text("筛选", 13 * navScale, MainActivity.WHITE);
        filterButton.setTag("home-filters");
        filterButton.setSingleLine(true);
        filterButton.setGravity(Gravity.CENTER);
        filterButton.setPadding(
                a.dp(14 * navScale), a.dp(9 * navScale), a.dp(14 * navScale), a.dp(9 * navScale));
        a.glass(filterButton, 999);
        LinearLayout.LayoutParams filterSize = new LinearLayout.LayoutParams(-2, -2);
        filterSize.leftMargin = a.dp(8);
        filterSize.rightMargin = a.dp(16);
        filterSize.topMargin = a.dp(2);
        categoryBar.addView(filterButton, filterSize);
        body.addView(categoryBar, new LinearLayout.LayoutParams(-1, -2));

        // 5. Status & 3-Column Poster Grid Container
        final TextView statusText = a.text("正在加载片单…", 13, MainActivity.MUTED);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(a.dp(16), a.dp(24), a.dp(16), a.dp(24));
        body.addView(statusText, new LinearLayout.LayoutParams(-1, -2));

        final LinearLayout gridContainer = a.vertical();
        gridContainer.setPadding(a.dp(16), a.dp(2), a.dp(16), 0);
        body.addView(gridContainer, new LinearLayout.LayoutParams(-1, -2));

        final TextView loadMoreBtn = a.text("加载更多影片", 13.5f, MainActivity.WHITE);
        loadMoreBtn.setTag("home-load-more");
        loadMoreBtn.setTypeface(null, Typeface.BOLD);
        loadMoreBtn.setGravity(Gravity.CENTER);
        loadMoreBtn.setPadding(a.dp(20), a.dp(11), a.dp(20), a.dp(11));
        loadMoreBtn.setBackground(
                glassBg(0xcc262e2b, 0xb81a211f, a.dp(999), a.dp(0.8f), 0x33ffffff));
        loadMoreBtn.setVisibility(View.GONE);
        MobileDetailScreen.bindTouchFeedback(loadMoreBtn);
        LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(-1, -2);
        moreLp.setMargins(a.dp(16), a.dp(14), a.dp(16), a.dp(8));
        body.addView(loadMoreBtn, moreLp);

        final boolean[] loadingPage = {false};
        final boolean[] pageFailed = {false};
        final int[] completedPage = {0};
        resumeHome =
                () -> {
                    refreshHistoryShelf.run();
                    boolean showHero =
                            !SourceController.isConfigOrNetdiskSite(currentSite)
                                    && a.prefs.getBoolean(Prefs.SHOW_HERO_BANNER, true)
                                    && selectedCategoryId.isEmpty()
                                    && !currentVideos.isEmpty();
                    if (showHero) {
                        if (heroContainer.getChildCount() == 0) {
                            heroContainer.addView(
                                    buildHeroShowcaseCard(currentSite, currentVideos.get(0)));
                        }
                        heroContainer.setVisibility(View.VISIBLE);
                    } else {
                        heroContainer.removeAllViews();
                        heroContainer.setVisibility(View.GONE);
                    }
                    if (!loadingPage[0]) return;
                    loadingPage[0] = false;
                    pageFailed[0] = false;
                    currentPage = Math.max(1, completedPage[0]);
                    loadMoreBtn.setVisibility(View.GONE);
                };
        final Runnable[] fetchCategoryPage = new Runnable[1];
        reloadCategory =
                () -> {
                    if (currentSite != null && selectedCategoryId.isEmpty()) {
                        a.homeData.remove(currentSite.key);
                    }
                    forceCategoryNetwork = true;
                    currentPage = 1;
                    if (fetchCategoryPage[0] != null) fetchCategoryPage[0].run();
                };
        triggerPullRefresh[0] =
                () -> {
                    if (loadingPage[0]) {
                        pullRefreshBadge.setVisibility(View.GONE);
                        return;
                    }
                    if (currentSite != null && selectedCategoryId.isEmpty()) {
                        a.homeData.remove(currentSite.key);
                    }
                    forceCategoryNetwork = true;
                    currentPage = 1;
                    if (fetchCategoryPage[0] != null) fetchCategoryPage[0].run();
                };
        final Runnable renderCategoryChips =
                new Runnable() {
                    @Override
                    public void run() {
                        final int savedCatX =
                                catScroll.getScrollX() > 0
                                        ? catScroll.getScrollX()
                                        : cachedCatScrollX;
                        boolean configSite = SourceController.isConfigOrNetdiskSite(currentSite);
                        filterButton.setVisibility(configSite ? View.GONE : View.VISIBLE);
                        filterButton.setText(
                                selectedFilters.isEmpty()
                                        ? "筛选"
                                        : "筛选 · " + selectedFilters.size());
                        List<Cms.Category> roots =
                                Cms.topLevelCategories(currentCategories);
                        if (configSite
                                && selectedCategoryId.isEmpty()
                                && !roots.isEmpty()) {
                            selectedCategoryId = roots.get(0).id;
                        }
                        catRow.removeAllViews();
                        if (!configSite || roots.isEmpty()) {
                            addCategoryChip(catRow, "推荐", "", this, fetchCategoryPage[0]);
                        }
                        // 仅一级；二级分类走「筛选」面板（对齐 TV / Lomen）
                        for (Cms.Category c : roots) {
                            addCategoryChip(catRow, c.name, c.id, this, fetchCategoryPage[0]);
                        }
                        if (savedCatX > 0) {
                            catScroll.scrollTo(savedCatX, 0);
                            catScroll.post(() -> catScroll.scrollTo(savedCatX, 0));
                        }
                    }
                };

        filterButton.setOnClickListener(
                v ->
                        VideoFilterDialog.show(
                                a,
                                mobileFilterDefinitions(),
                                selectedFilters,
                                () -> {
                                    if (selectedCategoryId.isEmpty()
                                            && !currentCategories.isEmpty()) {
                                        selectedCategoryId = currentCategories.get(0).id;
                                        renderCategoryChips.run();
                                    }
                                    currentPage = 1;
                                    filterButton.setText(
                                            selectedFilters.isEmpty()
                                                    ? "筛选"
                                                    : "筛选 · " + selectedFilters.size());
                                    fetchCategoryPage[0].run();
                                }));
        fetchCategoryPage[0] =
                () -> {
                    final int request = ++homeRequest;
                    loadingPage[0] = true;
                    final Cms.Site siteSnapshot = currentSite;
                    final String catSnapshot = selectedCategoryId;
                    final int pageSnapshot = currentPage;
                    final java.util.Map<String, String> filterSnapshot =
                            new java.util.LinkedHashMap<>(selectedFilters);
                    final List<VideoFilters.Definition> definitions = mobileFilterDefinitions();
                    final int ticket = a.generation;
                    final HomeScreen.Snapshot cached =
                            siteSnapshot == null ? null : a.homeData.get(siteSnapshot.key);
                    final boolean[] showedCache = {false};
                    final boolean forceNetwork = forceCategoryNetwork;
                    forceCategoryNetwork = false;
                    if (currentPage == 1) {
                        if (!selectedCategoryId.isEmpty()) {
                            heroContainer.removeAllViews();
                            heroContainer.setVisibility(View.GONE);
                        }
                        // 有分类缓存时先秒显，避免「电影/电视剧」长时间转圈
                        if (!catSnapshot.isEmpty()
                                && filterSnapshot.isEmpty()
                                && siteSnapshot != null) {
                            CategoryListCache.Entry disk =
                                    CategoryListCache.readEntry(a, siteSnapshot.key, catSnapshot);
                                    if (disk != null
                                    && disk.listing != null
                                    && !disk.listing.videos.isEmpty()) {
                                currentVideos.clear();
                                currentVideos.addAll(
                                        PrivacyStore.filterVideos(a, disk.listing.videos));
                                totalPages = Math.max(1, disk.listing.pageCount);
                                homeReady = true;
                                statusText.setVisibility(View.GONE);
                                renderVideoGrid(gridContainer, siteSnapshot, currentVideos, 0);
                                showedCache[0] = true;
                                // 缓存仍新鲜且非强制刷新：跳过网络，直接秒开
                                if (!forceNetwork
                                        && !CategoryListCache.isStale(
                                                disk.savedAt, a.isTvDevice())) {
                                    loadingPage[0] = false;
                                    pageFailed[0] = false;
                                    completedPage[0] = 1;
                                    loadMoreBtn.setVisibility(View.GONE);
                                    return;
                                }
                            }
                        }
                        if (!showedCache[0]) {
                            statusText.setVisibility(View.VISIBLE);
                            statusText.setText("正在加载…");
                        }
                    }
                    loadMoreBtn.setVisibility(View.GONE);
                    if (catSnapshot.isEmpty() && pageSnapshot == 1 && siteSnapshot != null) {
                        commitLoadingSite(a, siteSnapshot.key);
                    }
                    a.submitPage(
                            () -> {
                                try {
                                    SourceEngine eng = a.engine(siteSnapshot);
                                    List<Cms.Category> cats = currentCategories;
                                    List<Cms.Category> rawCats = cats;
                                    Cms.Listing list;
                                    HomeScreen.Snapshot homeSnapshot = null;
                                    String satisfiedDim = null;
                                    if (catSnapshot.isEmpty() && pageSnapshot == 1) {
                                        String raw =
                                                cached != null
                                                                && System.currentTimeMillis()
                                                                                - cached.time
                                                                        < 300000
                                                        ? cached.filterSchema
                                                        : eng.home();
                                        rawCats = Cms.categories(raw);
                                        cats = PrivacyStore.filterCategories(a, rawCats);
                                        list =
                                                new JSONObject(raw).has("list")
                                                        ? Cms.listing(raw)
                                                        : new Cms.Listing();
                                        if (list.videos.isEmpty()
                                                && cached != null
                                                && System.currentTimeMillis() - cached.time
                                                        < 300000) {
                                            list.videos.addAll(cached.videos);
                                            list.pageCount = cached.pages;
                                        }
                                        if (list.videos.isEmpty()) {
                                            try {
                                                list = Cms.listing(eng.homeVideos());
                                            } catch (Throwable ignored) {
                                            }
                                        }
                                        if (list.videos.isEmpty() && !cats.isEmpty()) {
                                            List<Cms.Category> roots =
                                                    Cms.topLevelCategories(cats);
                                            list =
                                                    Cms.listing(
                                                            eng.category(
                                                                    !roots.isEmpty()
                                                                            ? roots.get(0).id
                                                                            : cats.get(0).id,
                                                                    1));
                                        }
                                        HomeScreen.Snapshot saved =
                                                new HomeScreen.Snapshot(
                                                        list.videos, rawCats, "", list.pageCount);
                                        saved.filterSchema = raw;
                                        homeSnapshot = saved;
                                    } else {
                                        if (cats.isEmpty()) {
                                            if (cached != null
                                                    && cached.categories != null
                                                    && !cached.categories.isEmpty()) {
                                                rawCats = new ArrayList<>(cached.categories);
                                            } else {
                                                try {
                                                    String rawHome = eng.home();
                                                    rawCats = Cms.categories(rawHome);
                                                    if (filterSchema == null
                                                            || filterSchema.isEmpty()
                                                            || "{}".equals(filterSchema)) {
                                                        filterSchema = rawHome;
                                                    }
                                                } catch (Throwable ignored) {
                                                }
                                            }
                                        } else if (cached != null
                                                && cached.categories != null
                                                && !cached.categories.isEmpty()) {
                                            rawCats = new ArrayList<>(cached.categories);
                                        }
                                        cats = PrivacyStore.filterCategories(a, rawCats);
                                        String targetCat = catSnapshot;
                                        if (!targetCat.isEmpty()
                                                && Cms.findCategory(cats, targetCat) == null) {
                                            targetCat = "";
                                        }
                                        if (targetCat.isEmpty() && !cats.isEmpty()) {
                                            List<Cms.Category> roots =
                                                    Cms.topLevelCategories(cats);
                                            targetCat =
                                                    !roots.isEmpty()
                                                            ? roots.get(0).id
                                                            : cats.get(0).id;
                                        }
                                        String primaryCat =
                                                Cms.primaryCategoryId(cats, targetCat);
                                        if (!primaryCat.isEmpty()) targetCat = primaryCat;
                                        VideoFilters.SubCategoryMatch subMatch =
                                                VideoFilters.resolveMatchingSubCategory(
                                                        cats,
                                                        targetCat,
                                                        definitions,
                                                        filterSnapshot);
                                        String effectiveCat =
                                                subMatch != null
                                                        ? subMatch.categoryId
                                                        : targetCat;
                                        satisfiedDim =
                                                subMatch != null
                                                        ? subMatch.satisfiedDimension
                                                        : null;
                                        java.util.Map<String, String> remoteFilters =
                                                VideoFilters.remoteValues(
                                                        definitions,
                                                        filterSnapshot,
                                                        siteSnapshot.supported());
                                        if (satisfiedDim != null) {
                                            remoteFilters.remove(satisfiedDim);
                                        }
                                        List<String> queryIds =
                                                Cms.expandCategoryQueryIds(cats, effectiveCat);
                                        list =
                                                queryIds.size() <= 1
                                                        ? Cms.listing(
                                                                eng.category(
                                                                        effectiveCat,
                                                                        pageSnapshot,
                                                                        remoteFilters))
                                                        : Cms.mergeCategoryPages(
                                                                eng,
                                                                queryIds,
                                                                pageSnapshot,
                                                                remoteFilters);
                                    }
                                    final HomeScreen.Snapshot finalHomeSnapshot = homeSnapshot;
                                    final List<Cms.Category> finalCats = cats;
                                    final Cms.Listing finalList = list;
                                    final List<Cms.Video> filtered =
                                            PrivacyStore.filterVideos(
                                                    a,
                                                    VideoFilters.applyExcluding(
                                                            list.videos,
                                                            definitions,
                                                            filterSnapshot,
                                                            satisfiedDim));
                                    a.learnTitles(finalList.videos);
                                    a.ui.post(
                                            () -> {
                                                a.prefs
                                                        .edit()
                                                        .putString(Prefs.LOADING_SITE, "")
                                                        .apply();
                                                if (ticket != a.generation
                                                        || a.isFinishing()
                                                        || request != homeRequest) return;
                                                loadingPage[0] = false;
                                                pageFailed[0] = false;
                                                completedPage[0] = pageSnapshot;
                                                homeReady = true;
                                                pullRefreshBadge.setVisibility(View.GONE);
                                                if (finalHomeSnapshot != null) {
                                                    filterSchema = finalHomeSnapshot.filterSchema;
                                                    a.homeData.put(
                                                            siteSnapshot.key, finalHomeSnapshot);
                                                }
                                                currentCategories = finalCats;
                                                if (!selectedCategoryId.isEmpty()
                                                        && Cms.findCategory(
                                                                        currentCategories,
                                                                        selectedCategoryId)
                                                                == null) {
                                                    selectedCategoryId = "";
                                                    selectedFilters.clear();
                                                }
                                                if (pageSnapshot == 1) {
                                                    renderCategoryChips.run();
                                                }
                                                boolean configOrNetdisk =
                                                        SourceController.isConfigOrNetdiskSite(
                                                                siteSnapshot);
                                                final int prevVideoCount =
                                                        pageSnapshot == 1
                                                                ? 0
                                                                : currentVideos.size();
                                                List<Cms.Video> incoming = new ArrayList<>();
                                                java.util.Set<String> seenIds =
                                                        new java.util.HashSet<>();
                                                if (pageSnapshot > 1) {
                                                    for (Cms.Video existing : currentVideos) {
                                                        if (existing != null
                                                                && existing.id != null) {
                                                            seenIds.add(existing.id);
                                                        }
                                                    }
                                                }
                                                int addedCount = 0;
                                                for (Cms.Video v : filtered) {
                                                    if (v == null
                                                            || v.id == null
                                                            || v.id.trim().isEmpty()) {
                                                        continue;
                                                    }
                                                    if ((configOrNetdisk
                                                                    || v.action == null
                                                                    || v.action.isEmpty())
                                                            && seenIds.add(v.id)) {
                                                        incoming.add(v);
                                                        addedCount++;
                                                    }
                                                }
                                                int resolvedPages =
                                                        Math.max(1, finalList.pageCount);
                                                if (pageSnapshot > 1
                                                        && (finalList.videos.isEmpty()
                                                                || (addedCount == 0
                                                                        && filterSnapshot
                                                                                .isEmpty()))) {
                                                    resolvedPages = pageSnapshot;
                                                }
                                                totalPages = resolvedPages;
                                                boolean listingUnchanged =
                                                        pageSnapshot == 1
                                                                && showedCache[0]
                                                                && CategoryListCache
                                                                        .sameListingVideos(
                                                                                currentVideos,
                                                                                incoming)
                                                                && totalPages
                                                                        == Math.max(
                                                                                1,
                                                                                finalList
                                                                                        .pageCount);
                                                if (pageSnapshot == 1) {
                                                    if (!listingUnchanged) {
                                                        currentVideos.clear();
                                                        currentVideos.addAll(incoming);
                                                    }
                                                } else {
                                                    currentVideos.addAll(incoming);
                                                }
                                                if (pageSnapshot == 1
                                                        && filterSnapshot.isEmpty()
                                                        && !catSnapshot.isEmpty()
                                                        && !currentVideos.isEmpty()) {
                                                    Cms.Listing toCache = new Cms.Listing();
                                                    toCache.page = 1;
                                                    toCache.pageCount = resolvedPages;
                                                    toCache.videos.addAll(currentVideos);
                                                    CategoryListCache.writeAsync(
                                                            a,
                                                            siteSnapshot.key,
                                                            catSnapshot,
                                                            toCache);
                                                }
                                                statusText.setVisibility(
                                                        currentVideos.isEmpty()
                                                                ? View.VISIBLE
                                                                : View.GONE);
                                                if (currentVideos.isEmpty()) {
                                                    statusText.setText(
                                                            selectedFilters.isEmpty()
                                                                    ? "当前分类暂无影片"
                                                                    : "当前筛选暂无匹配，可下滑继续筛选后续影片");
                                                }
                                                if (pageSnapshot == 1) {
                                                    // Render Featured Hero Showcase on Recommend
                                                    // tab
                                                    if (!configOrNetdisk
                                                            && a.prefs.getBoolean(
                                                                    Prefs.SHOW_HERO_BANNER, true)
                                                            && catSnapshot.isEmpty()
                                                            && !currentVideos.isEmpty()) {
                                                        heroContainer.removeAllViews();
                                                        heroContainer.addView(
                                                                buildHeroShowcaseCard(
                                                                        siteSnapshot,
                                                                        currentVideos.get(0)));
                                                        heroContainer.setVisibility(View.VISIBLE);
                                                    } else {
                                                        heroContainer.removeAllViews();
                                                        heroContainer.setVisibility(View.GONE);
                                                    }
                                                    if (!listingUnchanged) {
                                                        renderVideoGrid(
                                                                gridContainer,
                                                                siteSnapshot,
                                                                currentVideos,
                                                                0);
                                                    }
                                                } else if (addedCount > 0) {
                                                    renderVideoGrid(
                                                            gridContainer,
                                                            siteSnapshot,
                                                            currentVideos,
                                                            prevVideoCount);
                                                }
                                                loadMoreBtn.setVisibility(View.GONE);
                                            });
                                } catch (Throwable e) {
                                    AppLog.w("MobileShell", "fetchCategoryPage failed", e);
                                    a.ui.post(
                                            () -> {
                                                if (siteSnapshot != null
                                                        && siteSnapshot.key.equals(
                                                                a.prefs.getString(
                                                                        Prefs.LOADING_SITE, ""))) {
                                                    a.prefs
                                                            .edit()
                                                            .putString(Prefs.LOADING_SITE, "")
                                                            .apply();
                                                }
                                                if (ticket != a.generation
                                                        || a.isFinishing()
                                                        || request != homeRequest) return;
                                                loadingPage[0] = false;
                                                pageFailed[0] = true;
                                                homeReady = !currentVideos.isEmpty();
                                                pullRefreshBadge.setVisibility(View.GONE);
                                                // 已有缓存秒显时保留列表，仅提示刷新失败
                                                if (showedCache[0] && !currentVideos.isEmpty()) {
                                                    statusText.setVisibility(View.GONE);
                                                    loadMoreBtn.setVisibility(View.GONE);
                                                } else {
                                                    statusText.setVisibility(View.VISIBLE);
                                                    statusText.setText("加载失败：" + a.message(e));
                                                    loadMoreBtn.setVisibility(View.VISIBLE);
                                                    loadMoreBtn.setText("点击重试");
                                                }
                                            });
                                } finally {
                                    if (siteSnapshot != null
                                            && siteSnapshot.key.equals(
                                                    a.prefs.getString(Prefs.LOADING_SITE, ""))) {
                                        commitLoadingSite(a, "");
                                    }
                                }
                            });
                };

        loadMoreBtn.setOnClickListener(
                v -> {
                    if (loadingPage[0]) return;
                    if (!pageFailed[0] && currentPage < totalPages) currentPage++;
                    fetchCategoryPage[0].run();
                });

        // Auto-load next page when scrolling near bottom (matching iPhone infinite scroll)
        scrollView
                .getViewTreeObserver()
                .addOnScrollChangedListener(
                        () -> {
                            if (loadingPage[0] || pageFailed[0] || currentPage >= totalPages)
                                return;
                            View child = scrollView.getChildAt(0);
                            if (child == null) return;
                            int diff =
                                    child.getBottom()
                                            - (scrollView.getHeight() + scrollView.getScrollY());
                            if (diff <= a.dp(240)) {
                                currentPage++;
                                fetchCategoryPage[0].run();
                            }
                        });

        renderCategoryChips.run();
        fetchCategoryPage[0].run();
    }

    /**
     * Builds the iPhone Featured Hero Showcase card (`_buildHeroShowcaseCard` in
     * `adaptive_shell.dart`): rounded `24dp` glass container with dimmed backdrop artwork, left
     * `2:3` poster, right `今日首推` pill, bold title, metadata chips, and bottom-right white `▶ 立即观看`
     * capsule button.
     */
    private View buildHeroShowcaseCard(final Cms.Site site, final Cms.Video featured) {
        FrameLayout card = new FrameLayout(a);
        card.setTag("hero-watch-now-button");
        card.setBackground(glassBg(0xff141c19, 0xff0d1311, a.dp(24), a.dp(0.8f), 0x38ffffff));
        card.setClipToOutline(true);
        MobileDetailScreen.bindTouchFeedback(card);
        card.setOnClickListener(
                v -> {
                    a.capturePendingDetailOrigin(card);
                    a.openListing(site, featured);
                });

        // Ambient backdrop image
        ImageView bgImg = new ImageView(a);
        bgImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bgImg.setAlpha(0.32f);
        card.addView(bgImg, new FrameLayout.LayoutParams(-1, -1));
        if (featured.poster != null && !featured.poster.isEmpty()) a.poster(featured.poster, bgImg);

        // Dark gradient scrim
        View scrim = new View(a);
        scrim.setBackground(
                new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[] {0x44000000, 0xb8080d0b, 0xeb060908}));
        card.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout contentRow = a.row();
        contentRow.setGravity(Gravity.CENTER_VERTICAL);
        contentRow.setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(16));
        card.addView(contentRow, new FrameLayout.LayoutParams(-1, a.dp(198)));

        // Left 2:3 Poster
        ImageView poster = new ImageView(a);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setBackground(a.bg(0xff1e2623, 14));
        poster.setClipToOutline(true);
        LinearLayout.LayoutParams posterLp = new LinearLayout.LayoutParams(a.dp(110), a.dp(166));
        posterLp.rightMargin = a.dp(14);
        contentRow.addView(poster, posterLp);
        if (featured.poster != null && !featured.poster.isEmpty())
            a.poster(featured.poster, poster);

        // Right Column
        LinearLayout rightCol = a.vertical();
        contentRow.addView(rightCol, new LinearLayout.LayoutParams(0, -1, 1f));

        TextView topBadge = a.text("✦ 今日首推 · " + site.name, 11, Color.WHITE);
        topBadge.setTypeface(null, Typeface.BOLD);
        topBadge.setSingleLine(true);
        topBadge.setEllipsize(TextUtils.TruncateAt.END);
        topBadge.setPadding(a.dp(9), a.dp(3), a.dp(9), a.dp(3));
        topBadge.setBackground(glassBg(0x38ffffff, 0x24ffffff, a.dp(999), a.dp(0.6f), 0x33ffffff));
        rightCol.addView(topBadge, new LinearLayout.LayoutParams(-2, -2));

        TextView title = a.text(featured.title, 18, Color.WHITE);
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(0, a.dp(7), 0, a.dp(5));
        rightCol.addView(title);

        LinearLayout chipsRow = a.row();
        String[] tags = {featured.year, featured.area, featured.remarks};
        boolean hasChip = false;
        for (String rawTag : tags) {
            if (rawTag == null || rawTag.trim().isEmpty()) continue;
            TextView chip = a.text(rawTag.trim(), 10.5f, 0xffd1d5db);
            chip.setTypeface(null, Typeface.BOLD);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setMaxWidth(a.dp(110));
            chip.setPadding(a.dp(7), a.dp(2), a.dp(7), a.dp(2));
            chip.setBackground(a.bg(0x29ffffff, 6));
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(-2, -2);
            chipLp.rightMargin = a.dp(6);
            chipsRow.addView(chip, chipLp);
            hasChip = true;
        }
        if (hasChip) {
            rightCol.addView(chipsRow, new LinearLayout.LayoutParams(-1, -2));
        }

        View flexSpacer = new View(a);
        rightCol.addView(flexSpacer, new LinearLayout.LayoutParams(1, 0, 1f));

        // Bottom-right Watch Now white capsule button
        LinearLayout bottomRow = a.row();
        bottomRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView watchBtn = a.text("▶ 立即观看", 12.5f, 0xff0b0f0d);
        watchBtn.setTypeface(null, Typeface.BOLD);
        watchBtn.setGravity(Gravity.CENTER);
        watchBtn.setPadding(a.dp(14), a.dp(7), a.dp(14), a.dp(7));
        watchBtn.setBackground(glassBg(0xffffffff, 0xffeaeaf0, a.dp(999), 0, 0));
        bottomRow.addView(watchBtn, new LinearLayout.LayoutParams(-2, -2));
        rightCol.addView(bottomRow, new LinearLayout.LayoutParams(-1, -2));

        return card;
    }

    private List<VideoFilters.Definition> mobileFilterDefinitions() {
        String category = selectedCategoryId;
        if (category.isEmpty() && !currentCategories.isEmpty()) {
            List<Cms.Category> roots = Cms.topLevelCategories(currentCategories);
            category =
                    !roots.isEmpty()
                            ? roots.get(0).id
                            : currentCategories.get(0).id;
        }
        String primary = Cms.primaryCategoryId(currentCategories, category);
        if (!primary.isEmpty()) category = primary;
        List<VideoFilters.Definition> defs = new ArrayList<>();
        VideoFilters.Definition cateDef =
                VideoFilters.typePidCategoryDefinition(currentCategories, category);
        if (cateDef != null) defs.add(cateDef);
        List<VideoFilters.Definition> schemaDefs =
                VideoFilters.definitions(filterSchema, category, currentVideos);
        if (currentSite != null && currentSite.supported())
            for (VideoFilters.Definition def : schemaDefs)
                if (!VideoFilters.allowedKey(def.key)) def.remote = false;
        defs.addAll(schemaDefs);
        PrivacyStore.stripKeywordChoices(defs, PrivacyStore.getActiveProfile(a));
        return defs;
    }

    /**
     * Builds a category pill 1:1 with iPhone `_buildCategoryPill`: white stadium pill with black
     * bold text when selected, translucent dark glass pill with white text when unselected.
     */
    private void addCategoryChip(
            LinearLayout row,
            String label,
            String catId,
            Runnable refreshChips,
            Runnable loadPage) {
        boolean active =
                catId == null || catId.isEmpty()
                        ? selectedCategoryId == null || selectedCategoryId.isEmpty()
                        : catId.equals(selectedCategoryId)
                                || catId.equals(
                                        Cms.primaryCategoryId(
                                                currentCategories, selectedCategoryId));
        float navScale = Prefs.clampNavScale(a.prefs.getInt(Prefs.NAV_SCALE_PERCENT, 100)) / 100f;
        TextView chip = a.text(label, 13 * navScale, active ? 0xff000000 : 0xfff3f4f6);
        chip.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(
                a.dp(15 * navScale), a.dp(7 * navScale), a.dp(15 * navScale), a.dp(7 * navScale));
        if (active) {
            chip.setBackground(glassBg(0xffffffff, 0xffeaeaf0, a.dp(999), a.dp(0.7f), 0xffffffff));
        } else {
            chip.setBackground(glassBg(0xcc262e2b, 0xb81a211f, a.dp(999), a.dp(0.7f), 0x2effffff));
        }
        MobileDetailScreen.bindTouchFeedback(chip);
        chip.setOnClickListener(
                v -> {
                    if (selectedCategoryId.equals(catId)) return;
                    selectedCategoryId = catId;
                    selectedFilters.clear();
                    currentPage = 1;
                    homeScrollY = 0;
                    refreshChips.run();
                    loadPage.run();
                });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = a.dp(8);
        row.addView(chip, lp);
    }

    /**
     * Renders the 3-column portrait poster grid matching the iPhone screenshot (`_buildVideoCard`):
     * `12dp` rounded `2:3` poster with a smooth bottom gradient scrim and right-aligned `remarks`
     * inside the poster bottom edge, plus two-line left-aligned `title` + `year · area` below.
     */
    private void renderVideoGrid(
            LinearLayout container, Cms.Site site, List<Cms.Video> videos, int startIndex) {
        int safeStart = Math.max(0, startIndex);
        if (safeStart == 0 || container.getChildCount() == 0) {
            container.removeAllViews();
            safeStart = 0;
        }
        float widthDp = a.windowWidth() / a.getResources().getDisplayMetrics().density;
        int baseCols = widthDp >= 720 ? 5 : (widthDp >= 520 ? 4 : 3);
        int densityPref = a.prefs.getInt(Prefs.MOBILE_POSTER_DENSITY, 1);
        int cols =
                densityPref == 0
                        ? Math.max(2, baseCols - 1)
                        : (densityPref == 2 ? Math.min(6, baseCols + 1) : baseCols);
        int subtitleMode = a.prefs.getInt(Prefs.MOBILE_CARD_SUBTITLE, 0);
        int horizontalPaddingDp = widthDp >= 640 && !a.isPortrait() ? 116 : 32;
        int cardWidthDp =
                Math.max(76, (int) ((widthDp - horizontalPaddingDp - (cols - 1) * 12) / cols));
        int posterHeightDp = Math.round(cardWidthDp * 1.48f);

        LinearLayout currentRow = null;
        if (safeStart > 0 && safeStart % cols != 0 && container.getChildCount() > 0) {
            View lastChild = container.getChildAt(container.getChildCount() - 1);
            if (lastChild instanceof LinearLayout) {
                currentRow = (LinearLayout) lastChild;
                for (int c = currentRow.getChildCount() - 1; c >= 0; c--) {
                    if ("grid-spacer".equals(currentRow.getChildAt(c).getTag())) {
                        currentRow.removeViewAt(c);
                    }
                }
            }
        }
        for (int i = safeStart; i < videos.size(); i++) {
            if (i % cols == 0 || currentRow == null) {
                currentRow = a.row();
                currentRow.setGravity(Gravity.TOP);
                container.addView(currentRow, new LinearLayout.LayoutParams(-1, -2));
            }
            final Cms.Video v = videos.get(i);
            LinearLayout card = a.vertical();
            card.setTag(i == 0 ? "primary" : "video:" + v.id);
            MobileDetailScreen.bindTouchFeedback(card);
            card.setOnClickListener(
                    view -> {
                        a.capturePendingDetailOrigin(card);
                        a.openListing(site, v);
                    });

            FrameLayout art = new FrameLayout(a);
            art.setBackground(glassBg(0xff1c2421, 0xff141a18, a.dp(12), a.dp(0.6f), 0x26ffffff));
            art.setClipToOutline(true);

            ImageView img = new ImageView(a);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.addView(img, new FrameLayout.LayoutParams(-1, -1));
            if (v.poster != null && !v.poster.isEmpty()) a.poster(v.poster, img);

            // Bottom gradient scrim + bottom-right remarks label inside poster (1:1 with iPhone)
            if (v.remarks != null && !v.remarks.trim().isEmpty()) {
                FrameLayout bottomScrim = new FrameLayout(a);
                bottomScrim.setPadding(a.dp(7), a.dp(16), a.dp(7), a.dp(5));
                bottomScrim.setBackground(
                        new GradientDrawable(
                                GradientDrawable.Orientation.TOP_BOTTOM,
                                new int[] {0x00000000, 0xc8000000}));
                TextView badge = a.text(v.remarks.trim(), 10, 0xfff5f7fa);
                badge.setTypeface(null, Typeface.BOLD);
                badge.setSingleLine(true);
                badge.setEllipsize(TextUtils.TruncateAt.END);
                badge.setGravity(Gravity.END);
                bottomScrim.addView(
                        badge, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.END));
                art.addView(bottomScrim, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            }

            card.addView(art, new LinearLayout.LayoutParams(-1, a.dp(posterHeightDp)));

            // Line 1: Title (bold 13sp white)
            TextView title = a.text(v.title, 13, 0xfff5f7fa);
            title.setTypeface(null, Typeface.BOLD);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(a.dp(1), a.dp(7), a.dp(1), 0);
            card.addView(title);

            // Line 2: Subtitle controlled by Settings -> 浏览 -> 海报与卡片
            if (subtitleMode != 3) {
                String subtitleText = formatCardSubtitle(v, site, subtitleMode);
                TextView sub = a.text(subtitleText, 11, 0xff8e959e);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setPadding(a.dp(1), a.dp(2), a.dp(1), a.dp(2));
                card.addView(sub);
            }

            LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, -2, 1);
            int colIdx = i % cols;
            cellLp.leftMargin = colIdx == 0 ? 0 : a.dp(5);
            cellLp.rightMargin = colIdx == cols - 1 ? 0 : a.dp(5);
            cellLp.topMargin = a.dp(4);
            cellLp.bottomMargin = a.dp(14);
            currentRow.addView(card, cellLp);
        }
        if (currentRow != null) {
            int rem = videos.size() % cols;
            if (rem > 0) {
                for (int i = rem; i < cols; i++) {
                    View spacer = new View(a);
                    spacer.setTag("grid-spacer");
                    LinearLayout.LayoutParams blankLp = new LinearLayout.LayoutParams(0, 1, 1);
                    blankLp.leftMargin = a.dp(5);
                    blankLp.rightMargin = i == cols - 1 ? 0 : a.dp(5);
                    currentRow.addView(spacer, blankLp);
                }
            }
        }
    }

    private static String formatCardSubtitle(Cms.Video v, Cms.Site site, int mode) {
        if (mode == 2) {
            return site != null && site.name != null ? site.name : "";
        }
        if (mode == 0 && v.remarks != null && !v.remarks.trim().isEmpty()) {
            return v.remarks.trim();
        }
        String year = v.year == null ? "" : v.year.trim();
        String area = v.area == null ? "" : v.area.trim();
        String tag = v.tag == null ? "" : v.tag.trim();
        StringBuilder sb = new StringBuilder();
        if (!year.isEmpty()) sb.append(year);
        if (!area.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(area);
        } else if (!tag.isEmpty() && !"folder".equalsIgnoreCase(tag)) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(tag);
        }
        if (sb.length() > 0) return sb.toString();
        if (v.remarks != null && !v.remarks.trim().isEmpty()) return v.remarks.trim();
        return site != null && site.name != null ? site.name : "";
    }

    private void renderEmptyWelcome() {
        if (!a.isTvDevice() && !a.prefs.getBoolean(Prefs.WALLPAPER_ENABLED, false)) {
            AuroraSurfaceView aurora = new AuroraSurfaceView(a);
            aurora.setReducedMotion(a.reduced);
            contentContainer.addView(aurora, new FrameLayout.LayoutParams(-1, -1));
        }
        ScrollView sv = new ScrollView(a);
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        contentContainer.addView(sv, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout wrap = a.vertical();
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        wrap.setPadding(a.dp(22), statusBarHeight() + a.dp(20), a.dp(22), a.dp(110));
        sv.addView(wrap, new ScrollView.LayoutParams(-1, -2));

        LinearLayout card = a.vertical();
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(a.dp(24), a.dp(26), a.dp(24), a.dp(26));
        card.setBackground(glassBg(0xd818221e, 0xd8101715, a.dp(26), a.dp(0.8f), 0x33ffffff));
        wrap.addView(card, new LinearLayout.LayoutParams(-1, -2));

        TextView brandTap =
                a.text(a.privateMode ? "隐私 · 退出" : "柠檬影视", 18, MainActivity.WHITE);
        brandTap.setTypeface(null, Typeface.BOLD);
        brandTap.setGravity(Gravity.CENTER);
        brandTap.setContentDescription(a.privateMode ? "退出隐私空间" : "柠檬影视");
        brandTap.setOnClickListener(
                v -> {
                    if (a.privateMode) PrivacySpace.switchSpace(a, false);
                    else PrivacySpace.logoTap(a);
                });
        card.addView(brandTap, new LinearLayout.LayoutParams(-2, -2));
        a.gap(card, 12);

        if (a.privateMode) {
            addMobileActionBtn(
                    card,
                    "退出隐私空间",
                    0xff1e2724,
                    MainActivity.WHITE,
                    () -> PrivacySpace.switchSpace(a, false));
            a.gap(card, 12);
        }

        TextView heading = a.text("订阅资源清单", 23, MainActivity.WHITE);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setGravity(Gravity.CENTER);
        card.addView(heading);
        a.gap(card, 10);

        TextView desc =
                a.text(
                        "填写远程资源清单文件地址（JSON 或 TXT），同步后自动启用其中的 MacCMS 站点。",
                        13.5f,
                        MainActivity.MUTED);
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(a.dp(4), 1f);
        card.addView(desc);
        a.gap(card, 22);

        TextView urlLabel = a.text("资源清单地址", 12.5f, 0xa8ebebf5);
        urlLabel.setPadding(0, 0, 0, a.dp(6));
        urlLabel.setGravity(Gravity.START);
        card.addView(urlLabel, new LinearLayout.LayoutParams(-1, -2));
        final EditText urlInput = new EditText(a);
        urlInput.setHint("https://example.com/maccms.json");
        urlInput.setHintTextColor(0xff6b7280);
        urlInput.setTextColor(MainActivity.WHITE);
        urlInput.setTextSize(14);
        urlInput.setSingleLine(true);
        urlInput.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setShowSoftInputOnFocus(true);
        urlInput.setLongClickable(true);
        urlInput.setTextIsSelectable(true);
        urlInput.setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12));
        urlInput.setBackground(a.bg(0xff1e2724, 16));
        String existingCatalog = MacCmsCatalog.catalogUrl(a.prefs);
        urlInput.setText(existingCatalog);
        card.addView(urlInput, new LinearLayout.LayoutParams(-1, -2));
        a.gap(card, 16);

        final TextView testBtn = a.text("测试清单", 14, MainActivity.WHITE);
        testBtn.setTypeface(null, Typeface.BOLD);
        testBtn.setGravity(Gravity.CENTER);
        testBtn.setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12));
        testBtn.setBackground(a.bg(0xff1e2724, 999));
        MobileDetailScreen.bindTouchFeedback(testBtn);
        final boolean[] testing = {false};
        testBtn.setOnClickListener(
                v -> {
                    if (testing[0]) return;
                    String url = MacCmsCatalog.normalizeCatalogUrl(urlInput.getText().toString());
                    if (url.isEmpty() || !Cms.isHttp(url)) {
                        a.toast("请先填写有效的清单 http(s) 地址");
                        return;
                    }
                    testing[0] = true;
                    testBtn.setText("测试中…");
                    a.worker.execute(
                            () -> {
                                MacCmsCatalog.Result result = MacCmsCatalog.testCatalog(url);
                                a.ui.post(
                                        () -> {
                                            testing[0] = false;
                                            testBtn.setText("测试清单");
                                            a.toast(result.message);
                                        });
                            });
                });
        card.addView(testBtn, new LinearLayout.LayoutParams(-1, -2));
        a.gap(card, 10);

        addMobileActionBtn(
                card,
                "保存并同步",
                0xff0a84ff,
                Color.WHITE,
                () -> {
                    String url = MacCmsCatalog.normalizeCatalogUrl(urlInput.getText().toString());
                    if (url.isEmpty() || !Cms.isHttp(url)) {
                        a.toast("请输入有效的清单 http(s) 地址");
                        return;
                    }
                    a.toast("正在同步资源清单…");
                    a.worker.execute(
                            () -> {
                                try {
                                    MacCmsCatalog.Result r =
                                            MacCmsCatalog.subscribeAndApplyBlocking(a, url, true);
                                    a.ui.post(
                                            () -> {
                                                a.toast(r.message);
                                                a.refresh();
                                            });
                                } catch (Throwable t) {
                                    a.ui.post(() -> a.toast(a.message(t)));
                                }
                            });
                });
        a.gap(card, 10);
        addMobileActionBtn(
                card,
                "直播源导入",
                0xff1e2724,
                MainActivity.WHITE,
                () -> SourceController.showLiveImportDialog(a));
        a.gap(wrap, 18);
        TextView legal =
                a.text("柠檬影视仅为本地 MacCMS 客户端，不内置、不提供、不托管任何影视内容。", 11.5f, 0xff6b7280);
        legal.setGravity(Gravity.CENTER);
        legal.setLineSpacing(a.dp(3), 1f);
        wrap.addView(legal);
    }

    private void addMobileActionBtn(
            LinearLayout parent, String text, int bgColor, int textColor, Runnable onClick) {
        TextView btn = a.text(text, 14, textColor);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12));
        btn.setBackground(a.bg(bgColor, 999));
        MobileDetailScreen.bindTouchFeedback(btn);
        btn.setOnClickListener(v -> onClick.run());
        parent.addView(btn, new LinearLayout.LayoutParams(-1, -2));
    }

    // =========================================================================
    // TAB 1: MOBILE SEARCH (System Soft Keyboard + Multi-Site Live Results)
    // =========================================================================
    private void renderSearchTab() {
        if (cachedSearchPrivate != a.privateMode) clearSearchSession();
        cachedSearchPrivate = a.privateMode;
        LinearLayout page = a.vertical();
        page.setPadding(a.dp(16), statusBarHeight() + a.dp(10), a.dp(16), 0);
        contentContainer.addView(page, new FrameLayout.LayoutParams(-1, -1));

        // Top row: back circle + search capsule
        LinearLayout topBar = a.row();
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        TextView backBtn = a.text("‹", 22, Color.WHITE);
        backBtn.setGravity(Gravity.CENTER);
        backBtn.setBackground(glassBg(0xb034343a, 0xc01e1e22, a.dp(999), a.dp(0.8f), 0x38ffffff));
        MobileDetailScreen.bindTouchFeedback(backBtn);
        backBtn.setOnClickListener(v -> switchTab(0));
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(a.dp(38), a.dp(38));
        backLp.rightMargin = a.dp(10);
        topBar.addView(backBtn, backLp);

        LinearLayout inputRow = a.row();
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(a.dp(14), a.dp(3), a.dp(5), a.dp(3));
        inputRow.setBackground(glassBg(0xd4222a27, 0xc4181e1c, a.dp(999), a.dp(0.8f), 0x33ffffff));

        final EditText input = new EditText(a);
        input.setHint("搜索片名、演员或拼音首字母…");
        input.setHintTextColor(0xff7c858e);
        input.setTextColor(MainActivity.WHITE);
        input.setTextSize(14);
        input.setSingleLine(true);
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setPadding(a.dp(2), a.dp(7), a.dp(8), a.dp(7));
        if (!pendingSearchKeyword.isEmpty()) {
            input.setText(pendingSearchKeyword);
            input.setSelection(pendingSearchKeyword.length());
        }
        inputRow.addView(input, new LinearLayout.LayoutParams(0, -2, 1));

        TextView clearBtn = a.text("✕", 13, MainActivity.MUTED);
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setPadding(a.dp(8), a.dp(6), a.dp(8), a.dp(6));
        MobileDetailScreen.bindTouchFeedback(clearBtn);
        inputRow.addView(clearBtn);

        TextView searchBtn = a.text("搜索", 13, Color.WHITE);
        searchBtn.setTypeface(null, Typeface.BOLD);
        searchBtn.setGravity(Gravity.CENTER);
        searchBtn.setPadding(a.dp(14), a.dp(7), a.dp(14), a.dp(7));
        searchBtn.setBackground(a.bg(0xff0a84ff, 999));
        MobileDetailScreen.bindTouchFeedback(searchBtn);
        inputRow.addView(searchBtn);

        topBar.addView(inputRow, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        // Search history chips
        final LinearLayout historyWrap = a.vertical();
        page.addView(historyWrap, new LinearLayout.LayoutParams(-1, -2));

        final TextView searchStatus = a.text("输入关键词搜索全部已启用的片源", 12, MainActivity.MUTED);
        searchStatus.setMaxLines(2);
        searchStatus.setEllipsize(TextUtils.TruncateAt.END);
        searchStatus.setPadding(a.dp(4), a.dp(10), a.dp(4), a.dp(6));
        page.addView(searchStatus);

        final HorizontalScrollView siteFilterScroll = new HorizontalScrollView(a);
        siteFilterScroll.setHorizontalScrollBarEnabled(false);
        siteFilterScroll.setPadding(0, a.dp(2), 0, a.dp(8));
        siteFilterScroll.setVisibility(View.GONE);
        siteFilterScroll
                .getViewTreeObserver()
                .addOnScrollChangedListener(
                        () -> {
                            cachedSiteFilterScrollX = siteFilterScroll.getScrollX();
                        });
        final LinearLayout siteFilterRow = a.row();
        siteFilterRow.setGravity(Gravity.CENTER_VERTICAL);
        siteFilterScroll.addView(siteFilterRow);
        page.addView(siteFilterScroll, new LinearLayout.LayoutParams(-1, -2));

        final ScrollView resultScroll = new ScrollView(a);
        resultScroll.setFillViewport(true);
        resultScroll.setVerticalScrollBarEnabled(false);
        resultScroll.setClipToPadding(false);
        resultScroll
                .getViewTreeObserver()
                .addOnScrollChangedListener(
                        () -> {
                            cachedSearchScrollY = resultScroll.getScrollY();
                        });
        final boolean[] userTouchingResults = {false};
        final boolean[] deferredResultRebuild = {false};
        final Runnable[] scheduleResultRefresh = new Runnable[1];
        resultScroll.setOnTouchListener(
                (v, ev) -> {
                    int act = ev.getActionMasked();
                    if (act == android.view.MotionEvent.ACTION_DOWN
                            || act == android.view.MotionEvent.ACTION_MOVE) {
                        userTouchingResults[0] = true;
                    } else if (act == android.view.MotionEvent.ACTION_UP
                            || act == android.view.MotionEvent.ACTION_CANCEL) {
                        userTouchingResults[0] = false;
                        if (deferredResultRebuild[0] && scheduleResultRefresh[0] != null) {
                            deferredResultRebuild[0] = false;
                            a.ui.postDelayed(scheduleResultRefresh[0], 48L);
                        }
                    }
                    return false;
                });
        page.addView(resultScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        final LinearLayout resultList = a.vertical();
        resultList.setPadding(0, 0, 0, a.dp(106));
        resultScroll.addView(resultList, new ScrollView.LayoutParams(-1, -2));

        final int[] searchSerial = {0};
        final java.util.Map<String, View> rowViewCache = new java.util.HashMap<String, View>();
        final boolean[] refreshPosted = {false};
        final long[] lastRefreshAtMs = {0L};
        final Runnable renderSearchStatus =
                () -> {
                    int separator = cachedSearchStatus.indexOf('\n');
                    String mainLine =
                            separator < 0
                                    ? cachedSearchStatus
                                    : cachedSearchStatus.substring(0, separator);
                    if (!cachedSearchSiteFilter.isEmpty() && !cachedSearchHits.isEmpty()) {
                        String filterName = cachedSearchSiteFilter;
                        int filteredCount = 0;
                        for (CachedSearchHit hit : cachedSearchHits) {
                            if (hit.site != null && cachedSearchSiteFilter.equals(hit.site.key)) {
                                filterName = hit.site.name;
                                filteredCount++;
                            }
                        }
                        mainLine =
                                "已筛选「"
                                        + filterName
                                        + "」："
                                        + filteredCount
                                        + " 条（共 "
                                        + cachedSearchHits.size()
                                        + " 条）";
                    }
                    searchStatus.setText(mainLine);
                };

        final String preferredSiteKey =
                currentSite != null ? currentSite.key : a.prefs.getString(Prefs.SELECTED_SITE, "");

        final Runnable[] refreshSiteFilterBar = new Runnable[1];
        final Runnable rebuildFilteredResults =
                () -> {
                    List<CachedSearchHit> ordered = new ArrayList<>();
                    for (CachedSearchHit hit : cachedSearchHits) {
                        if (cachedSearchSiteFilter.isEmpty()
                                || (hit.site != null
                                        && cachedSearchSiteFilter.equals(hit.site.key))) {
                            ordered.add(hit);
                        }
                    }
                    final String activeKw = cachedSearchKeyword;
                    Collections.sort(
                            ordered,
                            (h1, h2) -> {
                                boolean p1 =
                                        h1.site != null
                                                && preferredSiteKey != null
                                                && preferredSiteKey.equals(h1.site.key);
                                boolean p2 =
                                        h2.site != null
                                                && preferredSiteKey != null
                                                && preferredSiteKey.equals(h2.site.key);
                                int s1 =
                                        SearchVariants.scoreVideo(
                                                activeKw,
                                                h1.video,
                                                h1.site == null ? "" : h1.site.name,
                                                p1);
                                int s2 =
                                        SearchVariants.scoreVideo(
                                                activeKw,
                                                h2.video,
                                                h2.site == null ? "" : h2.site.name,
                                                p2);
                                return Integer.compare(s2, s1);
                            });
                    int limit = Math.min(ordered.size(), 180);
                    List<View> desiredViews = new ArrayList<View>(limit);
                    for (int idx = 0; idx < limit; idx++) {
                        CachedSearchHit hit = ordered.get(idx);
                        String cacheKey =
                                (hit.site == null ? "" : hit.site.key)
                                        + "\0"
                                        + (hit.video == null ? "" : hit.video.id);
                        View row = rowViewCache.get(cacheKey);
                        if (row == null) {
                            row = buildSearchResultRow(hit.site, hit.video);
                            rowViewCache.put(cacheKey, row);
                        }
                        desiredViews.add(row);
                    }
                    boolean identicalOrder = resultList.getChildCount() == desiredViews.size();
                    if (identicalOrder) {
                        for (int idx = 0; idx < desiredViews.size(); idx++) {
                            if (resultList.getChildAt(idx) != desiredViews.get(idx)) {
                                identicalOrder = false;
                                break;
                            }
                        }
                    }
                    if (!identicalOrder) {
                        resultList.removeAllViews();
                        for (int idx = 0; idx < desiredViews.size(); idx++) {
                            View row = desiredViews.get(idx);
                            if (row.getParent() instanceof ViewGroup) {
                                ((ViewGroup) row.getParent()).removeView(row);
                            }
                            resultList.addView(row);
                        }
                    }
                    lastRefreshAtMs[0] = android.os.SystemClock.uptimeMillis();
                    renderSearchStatus.run();
                    if (refreshSiteFilterBar[0] != null) refreshSiteFilterBar[0].run();
                };
        scheduleResultRefresh[0] =
                () -> {
                    if (userTouchingResults[0]) {
                        deferredResultRebuild[0] = true;
                        renderSearchStatus.run();
                        return;
                    }
                    long now = android.os.SystemClock.uptimeMillis();
                    long elapsed = now - lastRefreshAtMs[0];
                    if (elapsed >= 220L) {
                        refreshPosted[0] = false;
                        deferredResultRebuild[0] = false;
                        rebuildFilteredResults.run();
                    } else if (!refreshPosted[0]) {
                        refreshPosted[0] = true;
                        a.ui.postDelayed(
                                () -> {
                                    refreshPosted[0] = false;
                                    if (userTouchingResults[0]) {
                                        deferredResultRebuild[0] = true;
                                        renderSearchStatus.run();
                                    } else {
                                        deferredResultRebuild[0] = false;
                                        rebuildFilteredResults.run();
                                    }
                                },
                                Math.max(32L, 220L - elapsed));
                    }
                };

        refreshSiteFilterBar[0] =
                () -> {
                    siteFilterRow.removeAllViews();
                    if (cachedSearchHits.isEmpty()) {
                        siteFilterScroll.setVisibility(View.GONE);
                        return;
                    }
                    final java.util.Map<String, Cms.Site> hitSites =
                            new java.util.LinkedHashMap<>();
                    final java.util.Map<String, Integer> siteCounts =
                            new java.util.LinkedHashMap<>();
                    // Pin currentSite immediately after "全部" when it has results
                    if (preferredSiteKey != null && !preferredSiteKey.isEmpty()) {
                        for (CachedSearchHit hit : cachedSearchHits) {
                            if (hit.site != null && preferredSiteKey.equals(hit.site.key)) {
                                hitSites.put(hit.site.key, hit.site);
                                break;
                            }
                        }
                    }
                    for (CachedSearchHit hit : cachedSearchHits) {
                        if (hit.site == null || hit.site.key == null) continue;
                        hitSites.put(hit.site.key, hit.site);
                        Integer prev = siteCounts.get(hit.site.key);
                        siteCounts.put(hit.site.key, prev == null ? 1 : prev + 1);
                    }
                    if (!cachedSearchSiteFilter.isEmpty()
                            && !siteCounts.containsKey(cachedSearchSiteFilter)) {
                        cachedSearchSiteFilter = "";
                    }
                    siteFilterScroll.setVisibility(View.VISIBLE);

                    if (hitSites.size() >= 2) {
                        TextView drawerBtn = a.text("筛选线路 ▾", 12, 0xff5ac8fa);
                        drawerBtn.setTypeface(null, Typeface.BOLD);
                        drawerBtn.setSingleLine(true);
                        drawerBtn.setPadding(a.dp(12), a.dp(5), a.dp(12), a.dp(5));
                        drawerBtn.setBackground(
                                glassBg(0xd81b2a34, 0xc8131f28, a.dp(999), a.dp(0.8f), 0x405ac8fa));
                        MobileDetailScreen.bindTouchFeedback(drawerBtn);
                        drawerBtn.setOnClickListener(
                                v -> {
                                    final List<String> keys = new ArrayList<>();
                                    final List<String> labels = new ArrayList<>();
                                    keys.add("");
                                    labels.add("全部线路（" + cachedSearchHits.size() + "）");
                                    int currentIdx = 0;
                                    for (java.util.Map.Entry<String, Cms.Site> entry :
                                            hitSites.entrySet()) {
                                        String k = entry.getKey();
                                        Cms.Site s = entry.getValue();
                                        int c = siteCounts.containsKey(k) ? siteCounts.get(k) : 0;
                                        if (k.equals(cachedSearchSiteFilter)) {
                                            currentIdx = keys.size();
                                        }
                                        keys.add(k);
                                        labels.add(s.name + "（" + c + "）");
                                    }
                                    showDrawerPicker(
                                            a,
                                            "筛选搜索线路",
                                            "选择仅展示指定片源的搜索结果，或恢复查看全部线路",
                                            labels.toArray(new String[0]),
                                            currentIdx,
                                            which -> {
                                                if (which >= 0 && which < keys.size()) {
                                                    cachedSearchSiteFilter = keys.get(which);
                                                    cachedSearchScrollY = 0;
                                                    resultScroll.scrollTo(0, 0);
                                                    rebuildFilteredResults.run();
                                                }
                                            });
                                });
                        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
                        dlp.rightMargin = a.dp(7);
                        siteFilterRow.addView(drawerBtn, dlp);
                    }

                    boolean allActive = cachedSearchSiteFilter.isEmpty();
                    TextView allChip =
                            a.text(
                                    "全部 (" + cachedSearchHits.size() + ")",
                                    12,
                                    allActive ? 0xff000000 : 0xffe5e7eb);
                    allChip.setTypeface(null, allActive ? Typeface.BOLD : Typeface.NORMAL);
                    allChip.setSingleLine(true);
                    allChip.setPadding(a.dp(13), a.dp(5), a.dp(13), a.dp(5));
                    allChip.setBackground(
                            allActive
                                    ? glassBg(0xffffffff, 0xffeaeaf0, a.dp(999), 0, 0)
                                    : glassBg(
                                            0xcc262e2b,
                                            0xb81a211f,
                                            a.dp(999),
                                            a.dp(0.7f),
                                            0x2effffff));
                    MobileDetailScreen.bindTouchFeedback(allChip);
                    allChip.setOnClickListener(
                            v -> {
                                if (!cachedSearchSiteFilter.isEmpty()) {
                                    cachedSearchSiteFilter = "";
                                    cachedSearchScrollY = 0;
                                    resultScroll.scrollTo(0, 0);
                                    rebuildFilteredResults.run();
                                }
                            });
                    LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(-2, -2);
                    allLp.rightMargin = a.dp(7);
                    siteFilterRow.addView(allChip, allLp);

                    for (java.util.Map.Entry<String, Cms.Site> entry : hitSites.entrySet()) {
                        final String siteKey = entry.getKey();
                        final Cms.Site siteObj = entry.getValue();
                        int count = siteCounts.containsKey(siteKey) ? siteCounts.get(siteKey) : 0;
                        final boolean active = siteKey.equals(cachedSearchSiteFilter);
                        TextView chip =
                                a.text(
                                        siteObj.name + " (" + count + ")",
                                        12,
                                        active ? 0xff000000 : 0xffe5e7eb);
                        chip.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
                        chip.setSingleLine(true);
                        chip.setPadding(a.dp(13), a.dp(5), a.dp(13), a.dp(5));
                        chip.setBackground(
                                active
                                        ? glassBg(0xffffffff, 0xffeaeaf0, a.dp(999), 0, 0)
                                        : glassBg(
                                                0xcc262e2b,
                                                0xb81a211f,
                                                a.dp(999),
                                                a.dp(0.7f),
                                                0x2effffff));
                        MobileDetailScreen.bindTouchFeedback(chip);
                        chip.setOnClickListener(
                                v -> {
                                    cachedSearchSiteFilter = active ? "" : siteKey;
                                    cachedSearchScrollY = 0;
                                    resultScroll.scrollTo(0, 0);
                                    rebuildFilteredResults.run();
                                });
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                        lp.rightMargin = a.dp(7);
                        siteFilterRow.addView(chip, lp);
                    }
                };

        clearBtn.setOnClickListener(
                v -> {
                    searchSerial[0]++;
                    if (activeSearchCoordinator != null) {
                        activeSearchCoordinator.close();
                        activeSearchCoordinator = null;
                    }
                    a.cancelPageRequests();
                    input.setText("");
                    cachedSearchKeyword = "";
                    cachedSearchStatus = "";
                    cachedSearchSiteFilter = "";
                    cachedSearchHits.clear();
                    rowViewCache.clear();
                    deferredResultRebuild[0] = false;
                    cachedSearchScrollY = 0;
                    cachedSiteFilterScrollX = 0;
                    siteFilterRow.removeAllViews();
                    siteFilterScroll.setVisibility(View.GONE);
                    resultList.removeAllViews();
                    searchStatus.setText("输入关键词搜索全部已启用的片源");
                });

        final Runnable[] triggerSearch = new Runnable[1];
        final Runnable renderHistoryChips =
                () -> {
                    historyWrap.removeAllViews();
                    try {
                        JSONArray arr =
                                new JSONArray(a.prefs.getString(Prefs.GLOBAL_SEARCH_HISTORY, "[]"));
                        if (arr.length() == 0) return;
                        LinearLayout hRow = a.row();
                        hRow.setPadding(a.dp(2), a.dp(10), a.dp(2), a.dp(4));
                        TextView hLabel = a.text("历史搜索", 12, MainActivity.MUTED);
                        hRow.addView(hLabel, new LinearLayout.LayoutParams(0, -2, 1));
                        TextView clearHist = a.text("清空", 12, 0xff0a84ff);
                        MobileDetailScreen.bindTouchFeedback(clearHist);
                        clearHist.setOnClickListener(
                                v -> {
                                    a.prefs
                                            .edit()
                                            .putString(Prefs.GLOBAL_SEARCH_HISTORY, "[]")
                                            .apply();
                                    historyWrap.removeAllViews();
                                });
                        hRow.addView(clearHist);
                        historyWrap.addView(hRow);

                        HorizontalScrollView chipScroll = new HorizontalScrollView(a);
                        chipScroll.setHorizontalScrollBarEnabled(false);
                        LinearLayout chipRow = a.row();
                        chipScroll.addView(chipRow);
                        for (int i = 0; i < Math.min(12, arr.length()); i++) {
                            final String kw = arr.optString(i);
                            if (kw.isEmpty()) continue;
                            TextView chip = a.text(kw, 12, 0xffe5e7eb);
                            chip.setPadding(a.dp(13), a.dp(6), a.dp(13), a.dp(6));
                            chip.setBackground(
                                    glassBg(
                                            0xcc262e2b,
                                            0xb81a211f,
                                            a.dp(999),
                                            a.dp(0.7f),
                                            0x2effffff));
                            MobileDetailScreen.bindTouchFeedback(chip);
                            chip.setOnClickListener(
                                    v -> {
                                        input.setText(kw);
                                        input.setSelection(kw.length());
                                        triggerSearch[0].run();
                                    });
                            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                            lp.rightMargin = a.dp(8);
                            chipRow.addView(chip, lp);
                        }
                        historyWrap.addView(chipScroll);
                    } catch (Exception ignored) {
                    }
                };

        triggerSearch[0] =
                () -> {
                    String kw = input.getText().toString().trim();
                    if (kw.isEmpty()) {
                        a.toast("请输入搜索关键词");
                        return;
                    }
                    if (a.config == null || a.config.sites.isEmpty()) {
                        showMobileImportDialog(a);
                        return;
                    }
                    // Hide keyboard
                    try {
                        InputMethodManager imm =
                                (InputMethodManager)
                                        a.getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
                    } catch (Exception ignored) {
                    }

                    // Private queries never enter history or the shared phonetic dictionary.
                    if (!a.privateMode)
                        try {
                            JSONArray old =
                                    new JSONArray(
                                            a.prefs.getString(Prefs.GLOBAL_SEARCH_HISTORY, "[]"));
                            JSONArray updated = new JSONArray();
                            updated.put(kw);
                            for (int i = 0; i < old.length() && updated.length() < 16; i++) {
                                String item = old.optString(i);
                                if (!item.isEmpty() && !item.equals(kw)) updated.put(item);
                            }
                            a.prefs
                                    .edit()
                                    .putString(Prefs.GLOBAL_SEARCH_HISTORY, updated.toString())
                                    .apply();
                        } catch (Exception ignored) {
                        }
                    renderHistoryChips.run();

                    final int searchTicket = ++searchSerial[0];
                    if (activeSearchCoordinator != null) {
                        activeSearchCoordinator.close();
                        activeSearchCoordinator = null;
                    }
                    a.cancelPageRequests();
                    resultList.removeAllViews();
                    cachedSearchKeyword = kw;
                    cachedSearchSiteFilter = "";
                    cachedSearchHits.clear();
                    rowViewCache.clear();
                    deferredResultRebuild[0] = false;
                    cachedSearchScrollY = 0;
                    cachedSiteFilterScrollX = 0;
                    siteFilterRow.removeAllViews();
                    siteFilterScroll.setVisibility(View.GONE);

                    List<Cms.Site> searchableSites = new ArrayList<>();
                    for (Cms.Site s : SourcePreferences.prioritized(a, a.config.sites)) {
                        if (a.available(s) && s.searchable) searchableSites.add(s);
                    }
                    final String selectedKey =
                            currentSite != null
                                    ? currentSite.key
                                    : a.prefs.getString(Prefs.SELECTED_SITE, "");
                    Collections.sort(
                            searchableSites,
                            (x, y) ->
                                    Boolean.compare(
                                            !x.key.equals(selectedKey),
                                            !y.key.equals(selectedKey)));
                    if (searchableSites.isEmpty()) {
                        cachedSearchStatus = "当前没有可搜索的片源";
                        searchStatus.setText(cachedSearchStatus);
                        return;
                    }
                    final List<String> expandedTerms =
                            SearchVariants.mergeTerms(kw, Collections.singletonList(kw));
                    cachedSearchStatus = "正在并发搜索 " + searchableSites.size() + " 个片源…";
                    searchStatus.setText(cachedSearchStatus);
                    final int[] completed = {0};
                    final int[] hitCount = {0};

                    SearchCoordinator.configureThreads(a.prefs.getInt(Prefs.SEARCH_THREADS, 6));
                    activeSearchCoordinator =
                            new SearchCoordinator(
                                    (site, keyword) ->
                                            SearchVariants.run(
                                                    keyword,
                                                    expandedTerms,
                                                    t -> true,
                                                    term -> {
                                                        List<Cms.Video> matches = new ArrayList<>();
                                                        try {
                                                            Cms.Listing l =
                                                                    Cms.listing(
                                                                            a.engine(site)
                                                                                    .search(
                                                                                            term,
                                                                                            1));
                                                            for (Cms.Video v : l.videos) {
                                                                if (v.action == null
                                                                        || v.action.isEmpty()) {
                                                                    matches.add(v);
                                                                }
                                                            }
                                                        } catch (
                                                                com.pilipala.catpaw.CatPawHost
                                                                                .DrpySourceException
                                                                        error) {
                                                            if ("drpy_verification_required"
                                                                    .equals(error.code)) {
                                                                throw new SearchCoordinator
                                                                        .VerificationRequiredException();
                                                            }
                                                            throw error;
                                                        }
                                                        return matches;
                                                    }),
                                    (site, matches, outcome) ->
                                            a.ui.post(
                                                    () -> {
                                                        if (searchTicket != searchSerial[0]
                                                                || a.switchingPrivacy
                                                                || a.privateMode
                                                                        != PrivacySpace.active
                                                                || a.isFinishing()
                                                                || a.isDestroyed()) return;
                                                        completed[0]++;
                                                        if (matches != null && !matches.isEmpty()) {
                                                            for (final Cms.Video v : matches) {
                                                                hitCount[0]++;
                                                                if (kw.equals(
                                                                        cachedSearchKeyword)) {
                                                                    cachedSearchHits.add(
                                                                            new CachedSearchHit(
                                                                                    site, v));
                                                                }
                                                            }
                                                            boolean isFinalBatch =
                                                                    completed[0]
                                                                            >= searchableSites
                                                                                    .size();
                                                            if (isFinalBatch) {
                                                                deferredResultRebuild[0] = false;
                                                                rebuildFilteredResults.run();
                                                            } else {
                                                                scheduleResultRefresh[0].run();
                                                            }
                                                        } else if (completed[0]
                                                                >= searchableSites.size()) {
                                                            deferredResultRebuild[0] = false;
                                                            rebuildFilteredResults.run();
                                                        }
                                                        if (completed[0] < searchableSites.size()) {
                                                            cachedSearchStatus =
                                                                    "已找到 "
                                                                            + hitCount[0]
                                                                            + " 条结果（已完成 "
                                                                            + completed[0]
                                                                            + "/"
                                                                            + searchableSites.size()
                                                                            + " 个片源）";
                                                        } else {
                                                            cachedSearchStatus =
                                                                    hitCount[0] == 0
                                                                            ? "未找到与“" + kw
                                                                                    + "”相关的影片"
                                                                            : "搜索完成，共找到 "
                                                                                    + hitCount[0]
                                                                                    + " 条结果（点击上方片源标签可筛选线路）";
                                                        }
                                                        renderSearchStatus.run();
                                                    }),
                                    Prefs.clampSearchTimeoutSeconds(
                                                    a.prefs.getInt(Prefs.SEARCH_TIMEOUT, 20))
                                            * 1000L,
                                    90000L);
                    activeSearchCoordinator.start(searchableSites, kw);
                };

        searchBtn.setOnClickListener(v -> triggerSearch[0].run());
        input.setOnEditorActionListener(
                (v, actionId, event) -> {
                    if (actionId == EditorInfo.IME_ACTION_SEARCH
                            || (event != null
                                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                        triggerSearch[0].run();
                        return true;
                    }
                    return false;
                });

        renderHistoryChips.run();
        if (!pendingSearchKeyword.isEmpty()) {
            String wantedKw = pendingSearchKeyword;
            pendingSearchKeyword = "";
            input.setText(wantedKw);
            input.setSelection(wantedKw.length());
            if (wantedKw.equals(cachedSearchKeyword) && !cachedSearchHits.isEmpty()) {
                final int savedScroll = cachedSearchScrollY;
                final int savedFilterX = cachedSiteFilterScrollX;
                if (cachedSearchStatus.isEmpty())
                    cachedSearchStatus = "已保留搜索结果，共 " + cachedSearchHits.size() + " 条";
                rebuildFilteredResults.run();
                if (savedFilterX > 0) {
                    siteFilterScroll.post(() -> siteFilterScroll.scrollTo(savedFilterX, 0));
                }
                if (savedScroll > 0) {
                    resultScroll.post(() -> resultScroll.scrollTo(0, savedScroll));
                }
            } else {
                triggerSearch[0].run();
            }
        } else if (!cachedSearchKeyword.isEmpty()) {
            input.setText(cachedSearchKeyword);
            input.setSelection(cachedSearchKeyword.length());
            final int savedScroll = cachedSearchScrollY;
            final int savedFilterX = cachedSiteFilterScrollX;
            if (cachedSearchStatus.isEmpty())
                cachedSearchStatus = "已保留搜索结果，共 " + cachedSearchHits.size() + " 条";
            rebuildFilteredResults.run();
            if (savedFilterX > 0) {
                siteFilterScroll.post(() -> siteFilterScroll.scrollTo(savedFilterX, 0));
            }
            if (savedScroll > 0) {
                resultScroll.post(() -> resultScroll.scrollTo(0, savedScroll));
            }
        }
    }

    private View buildSearchResultRow(final Cms.Site site, final Cms.Video v) {
        LinearLayout row = a.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(a.dp(10), a.dp(10), a.dp(12), a.dp(10));
        row.setBackground(glassBg(0xb81b2320, 0xb8131917, a.dp(16), a.dp(0.7f), 0x26ffffff));
        MobileDetailScreen.bindTouchFeedback(row);
        row.setOnClickListener(
                view -> {
                    if (activeSearchCoordinator != null) {
                        activeSearchCoordinator.close();
                        activeSearchCoordinator = null;
                    }
                    activeTab = 1;
                    a.capturePendingDetailOrigin(row);
                    a.openListing(site, v);
                });

        ImageView poster = new ImageView(a);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setBackground(a.bg(0xff232b28, 10));
        poster.setClipToOutline(true);
        LinearLayout.LayoutParams posterLp = new LinearLayout.LayoutParams(a.dp(60), a.dp(86));
        posterLp.rightMargin = a.dp(12);
        row.addView(poster, posterLp);
        if (v.poster != null && !v.poster.isEmpty()) a.poster(v.poster, poster);

        LinearLayout info = a.vertical();
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        TextView title = a.text(v.title, 15, MainActivity.WHITE);
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);

        LinearLayout badgeRow = a.row();
        badgeRow.setGravity(Gravity.CENTER_VERTICAL);
        badgeRow.setPadding(0, a.dp(4), 0, 0);

        TextView badge = a.text("来源：" + site.name, 12, 0xff0a84ff);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setSingleLine(true);
        badge.setEllipsize(TextUtils.TruncateAt.END);
        badgeRow.addView(badge);

        String rawTag = v.tag == null ? "" : v.tag.trim();
        boolean isComic = SearchVariants.isComicOrShortDrama(v, site.name);
        String displayTag =
                !rawTag.isEmpty() && !"folder".equalsIgnoreCase(rawTag)
                        ? rawTag
                        : (isComic ? "漫剧/衍生" : "");
        if (!displayTag.isEmpty()) {
            TextView typePill = a.text(displayTag, 10.5f, isComic ? 0xffffb84d : 0xff6ee7b7);
            typePill.setTypeface(null, Typeface.BOLD);
            typePill.setSingleLine(true);
            typePill.setPadding(a.dp(7), a.dp(1.5f), a.dp(7), a.dp(1.5f));
            typePill.setBackground(a.bg(isComic ? 0x33ff9f0a : 0x2c30d158, 999));
            LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(-2, -2);
            tpLp.leftMargin = a.dp(7);
            badgeRow.addView(typePill, tpLp);
        }
        info.addView(badgeRow, new LinearLayout.LayoutParams(-1, -2));

        String sub =
                ((v.year == null ? "" : v.year)
                                + " "
                                + (v.area == null ? "" : v.area)
                                + " "
                                + (v.remarks == null ? "" : v.remarks))
                        .trim();
        if (!sub.isEmpty()) {
            TextView subView = a.text(sub, 12, MainActivity.MUTED);
            subView.setPadding(0, a.dp(4), 0, 0);
            subView.setSingleLine(true);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(subView);
        }

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
        rowLp.bottomMargin = a.dp(10);
        row.setLayoutParams(rowLp);
        return row;
    }

    // =========================================================================
    // TAB 2: MOBILE LIVE TV (Two-Tier Group Pills + Multi-Column Card Grid)
    // =========================================================================
    private void renderLiveTab() {
        LinearLayout page = a.vertical();
        contentContainer.addView(page, new FrameLayout.LayoutParams(-1, -1));

        final List<LiveCatalog.Source> sources = LiveController.sourcesFor(a);
        if (sources.isEmpty()) {
            page.setPadding(a.dp(24), statusBarHeight() + a.dp(24), a.dp(24), 0);
            renderCenteredHint(page, "当前未配置直播源（支持 M3U / TXT / JSON）");
            addMobileActionBtn(
                    page,
                    "导入电视直播源 (M3U / TXT / JSON)",
                    0xff0a84ff,
                    Color.WHITE,
                    () -> SourceController.showLiveImportDialog(a));
            return;
        }

        // Row 1: Top Header with Live Source Selector Pills + Quick Channel Filter
        LinearLayout topHeader = a.vertical();
        topHeader.setPadding(a.dp(16), statusBarHeight() + a.dp(10), a.dp(16), a.dp(8));
        page.addView(topHeader, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout titleSearchRow = a.row();
        titleSearchRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView titleView = a.text("电视直播", 22, Color.WHITE);
        titleView.setTypeface(null, Typeface.BOLD);
        titleSearchRow.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));

        final EditText searchInput = new EditText(a);
        searchInput.setHint("搜索频道…");
        searchInput.setHintTextColor(0xff7c858e);
        searchInput.setTextColor(Color.WHITE);
        searchInput.setTextSize(12.5f);
        searchInput.setSingleLine(true);
        searchInput.setPadding(a.dp(13), a.dp(6), a.dp(13), a.dp(6));
        searchInput.setBackground(
                glassBg(0xd4222a27, 0xc4181e1c, a.dp(999), a.dp(0.8f), 0x33ffffff));
        titleSearchRow.addView(searchInput, new LinearLayout.LayoutParams(a.dp(168), -2));
        topHeader.addView(titleSearchRow, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView srcScroll = new HorizontalScrollView(a);
        srcScroll.setHorizontalScrollBarEnabled(false);
        srcScroll.setPadding(0, a.dp(10), 0, a.dp(2));
        final LinearLayout srcRow = a.row();
        srcScroll.addView(srcRow);
        topHeader.addView(srcScroll, new LinearLayout.LayoutParams(-1, -2));

        // Row 2: Horizontal Channel Group Selector Pills
        HorizontalScrollView groupScroll = new HorizontalScrollView(a);
        groupScroll.setHorizontalScrollBarEnabled(false);
        groupScroll.setPadding(0, a.dp(6), 0, a.dp(2));
        final LinearLayout groupRow = a.row();
        groupScroll.addView(groupRow);
        topHeader.addView(groupScroll, new LinearLayout.LayoutParams(-1, -2));

        final TextView stateView = a.text("正在加载直播频道…", 13, MainActivity.MUTED);
        stateView.setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(16));
        page.addView(stateView);

        // Main Multi-Column Channel Card Grid Area
        ScrollView channelScroll = new ScrollView(a);
        channelScroll.setVerticalScrollBarEnabled(false);
        channelScroll.setClipToPadding(false);
        final LinearLayout channelGridCol = a.vertical();
        channelGridCol.setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(106));
        channelScroll.addView(channelGridCol);
        page.addView(channelScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        final int[] activeSrcIdx = {
            LivePreferences.resolveInitialSourceIndex(
                    sources, a.prefs.getString(Prefs.LIVE_LAST_SOURCE_URL, ""))
        };
        final int[] activeGroupIdx = {0};
        final LiveCatalog.Catalog[] activeCatalog = {null};
        final boolean[] nextForceRefresh = {false};
        final Runnable[] loadSource = new Runnable[1];
        final int[] liveRequest = {0};

        searchInput.addTextChangedListener(
                new android.text.TextWatcher() {
                    @Override
                    public void beforeTextChanged(
                            CharSequence s, int start, int count, int after) {}

                    @Override
                    public void onTextChanged(CharSequence s, int start, int before, int count) {}

                    @Override
                    public void afterTextChanged(android.text.Editable s) {
                        if (activeCatalog[0] != null) {
                            renderLiveGroupsAndChannels(
                                    sources.get(activeSrcIdx[0]),
                                    activeCatalog[0],
                                    activeGroupIdx,
                                    s.toString().trim(),
                                    searchInput,
                                    120,
                                    groupRow,
                                    channelGridCol);
                        }
                    }
                });

        loadSource[0] =
                () -> {
                    final int request = ++liveRequest[0];
                    final boolean forceRefresh = nextForceRefresh[0];
                    nextForceRefresh[0] = false;
                    a.cancelPageRequests();
                    activeCatalog[0] = null;
                    srcRow.removeAllViews();
                    for (int i = 0; i < sources.size(); i++) {
                        final int idx = i;
                        boolean active = i == activeSrcIdx[0];
                        TextView chip =
                                a.text(sources.get(i).name, 12, active ? Color.WHITE : 0xffd1d5db);
                        chip.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
                        chip.setPadding(a.dp(13), a.dp(5), a.dp(13), a.dp(5));
                        chip.setBackground(
                                active
                                        ? a.bg(0xff0a84ff, 999)
                                        : glassBg(
                                                0xcc262e2b,
                                                0xb81a211f,
                                                a.dp(999),
                                                a.dp(0.7f),
                                                0x2effffff));
                        MobileDetailScreen.bindTouchFeedback(chip);
                        chip.setOnClickListener(
                                v -> {
                                    activeSrcIdx[0] = idx;
                                    activeGroupIdx[0] = 0;
                                    a.prefs
                                            .edit()
                                            .putString(
                                                    Prefs.LIVE_LAST_SOURCE_URL,
                                                    sources.get(idx).url == null
                                                            ? ""
                                                            : sources.get(idx).url)
                                            .apply();
                                    loadSource[0].run();
                                });
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                        lp.rightMargin = a.dp(8);
                        srcRow.addView(chip, lp);
                    }
                    TextView refreshChip = a.text("刷新", 12, 0xffe5e7eb);
                    refreshChip.setTypeface(null, Typeface.BOLD);
                    refreshChip.setPadding(a.dp(13), a.dp(5), a.dp(13), a.dp(5));
                    refreshChip.setBackground(
                            glassBg(0xcc262e2b, 0xb81a211f, a.dp(999), a.dp(0.7f), 0x2effffff));
                    MobileDetailScreen.bindTouchFeedback(refreshChip);
                    refreshChip.setOnClickListener(
                            v -> {
                                nextForceRefresh[0] = true;
                                loadSource[0].run();
                            });
                    LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(-2, -2);
                    refLp.rightMargin = a.dp(8);
                    srcRow.addView(refreshChip, refLp);

                    TextView importLiveChip = a.text("＋ 导入直播", 12, 0xff5ac8fa);
                    importLiveChip.setTypeface(null, Typeface.BOLD);
                    importLiveChip.setPadding(a.dp(13), a.dp(5), a.dp(13), a.dp(5));
                    importLiveChip.setBackground(
                            glassBg(0xcc262e2b, 0xb81a211f, a.dp(999), a.dp(0.7f), 0x2effffff));
                    MobileDetailScreen.bindTouchFeedback(importLiveChip);
                    importLiveChip.setOnClickListener(
                            v -> SourceController.showLiveImportDialog(a));
                    srcRow.addView(importLiveChip, new LinearLayout.LayoutParams(-2, -2));

                    final LiveCatalog.Source selectedSource = sources.get(activeSrcIdx[0]);
                    if (!forceRefresh) {
                        LiveCatalog.Catalog cached =
                                LiveController.peekCachedCatalog(a, selectedSource);
                        if (cached != null) {
                            activeCatalog[0] = cached;
                            a.liveSession = new LiveSession(selectedSource, cached);
                            stateView.setVisibility(View.GONE);
                            renderLiveGroupsAndChannels(
                                    selectedSource,
                                    cached,
                                    activeGroupIdx,
                                    searchInput.getText().toString().trim(),
                                    searchInput,
                                    120,
                                    groupRow,
                                    channelGridCol);
                            return;
                        }
                    }

                    groupRow.removeAllViews();
                    channelGridCol.removeAllViews();
                    stateView.setVisibility(View.VISIBLE);
                    stateView.setText(forceRefresh ? "正在刷新频道列表…" : "正在加载频道列表…");
                    final int ticket = a.generation;
                    a.submitPage(
                            () -> {
                                try {
                                    final LiveCatalog.Catalog catalog =
                                            LiveController.loadCatalog(
                                                    a, selectedSource, forceRefresh);
                                    a.ui.post(
                                            () -> {
                                                if (ticket != a.generation
                                                        || a.isFinishing()
                                                        || request != liveRequest[0]) return;
                                                activeCatalog[0] = catalog;
                                                a.liveSession =
                                                        new LiveSession(selectedSource, catalog);
                                                stateView.setVisibility(View.GONE);
                                                renderLiveGroupsAndChannels(
                                                        selectedSource,
                                                        catalog,
                                                        activeGroupIdx,
                                                        searchInput.getText().toString().trim(),
                                                        searchInput,
                                                        120,
                                                        groupRow,
                                                        channelGridCol);
                                            });
                                } catch (Exception e) {
                                    a.ui.post(
                                            () -> {
                                                if (ticket != a.generation
                                                        || a.isFinishing()
                                                        || request != liveRequest[0]) return;
                                                stateView.setVisibility(View.VISIBLE);
                                                stateView.setText("读取直播源失败：" + a.message(e));
                                            });
                                }
                            });
                };

        loadSource[0].run();
    }

    private void renderLiveGroupsAndChannels(
            final LiveCatalog.Source source,
            final LiveCatalog.Catalog catalog,
            final int[] selectedGroupHolder,
            final String searchQuery,
            final EditText searchInput,
            final int maxVisibleCount,
            final LinearLayout groupRow,
            final LinearLayout channelGridCol) {
        groupRow.removeAllViews();
        channelGridCol.removeAllViews();
        if (catalog.groups.isEmpty()) return;

        final java.util.Set<String> favorites = LivePreferences.loadFavorites(a);
        final java.util.Set<String> blockedGroups = LivePreferences.loadBlockedGroups(a);
        final List<LiveCatalog.Group> visibleGroups =
                LivePreferences.buildDisplayGroups(catalog, favorites, blockedGroups, "");
        if (selectedGroupHolder[0] >= visibleGroups.size()) {
            selectedGroupHolder[0] = visibleGroups.isEmpty() ? -1 : 0;
        }

        final int selectedGroupIdx = selectedGroupHolder[0];
        final String qLower = searchQuery == null ? "" : searchQuery.toLowerCase(Locale.ROOT);
        int visibleChannelTotal = 0;
        for (LiveCatalog.Group vg : visibleGroups) {
            if (!LivePreferences.FAVORITES_GROUP_NAME.equals(vg.name)) {
                visibleChannelTotal += vg.channels.size();
            }
        }

        // Pill 0: All Channels (long-press restores hidden groups if any)
        boolean allActive = qLower.isEmpty() && selectedGroupIdx == -1;
        TextView allBtn =
                a.text("全部 (" + visibleChannelTotal + ")", 12, allActive ? 0xff000000 : 0xffe5e7eb);
        allBtn.setTypeface(null, allActive ? Typeface.BOLD : Typeface.NORMAL);
        allBtn.setPadding(a.dp(13), a.dp(5), a.dp(13), a.dp(5));
        allBtn.setBackground(
                allActive
                        ? glassBg(0xffffffff, 0xffeaeaf0, a.dp(999), 0, 0)
                        : glassBg(0xcc262e2b, 0xb81a211f, a.dp(999), a.dp(0.7f), 0x2effffff));
        MobileDetailScreen.bindTouchFeedback(allBtn);
        allBtn.setOnClickListener(
                v -> {
                    selectedGroupHolder[0] = -1;
                    if (searchInput != null && searchInput.getText().length() > 0) {
                        searchInput.setText("");
                        return;
                    }
                    renderLiveGroupsAndChannels(
                            source,
                            catalog,
                            selectedGroupHolder,
                            "",
                            searchInput,
                            120,
                            groupRow,
                            channelGridCol);
                });
        LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(-2, -2);
        allLp.rightMargin = a.dp(7);
        groupRow.addView(allBtn, allLp);

        for (int i = 0; i < visibleGroups.size(); i++) {
            final int gIdx = i;
            boolean active = qLower.isEmpty() && i == selectedGroupIdx;
            final LiveCatalog.Group g = visibleGroups.get(i);
            final boolean isFavGroup = LivePreferences.FAVORITES_GROUP_NAME.equals(g.name);
            TextView gBtn =
                    a.text(
                            g.name + " (" + g.channels.size() + ")",
                            12,
                            active ? 0xff000000 : (isFavGroup ? 0xfffbbf24 : 0xffe5e7eb));
            gBtn.setTypeface(null, active || isFavGroup ? Typeface.BOLD : Typeface.NORMAL);
            gBtn.setSingleLine(true);
            gBtn.setPadding(a.dp(13), a.dp(5), a.dp(13), a.dp(5));
            gBtn.setBackground(
                    active
                            ? glassBg(0xffffffff, 0xffeaeaf0, a.dp(999), 0, 0)
                            : glassBg(0xcc262e2b, 0xb81a211f, a.dp(999), a.dp(0.7f), 0x2effffff));
            MobileDetailScreen.bindTouchFeedback(gBtn);
            gBtn.setOnClickListener(
                    v -> {
                        selectedGroupHolder[0] = gIdx;
                        if (searchInput != null && searchInput.getText().length() > 0) {
                            searchInput.setText("");
                            return;
                        }
                        renderLiveGroupsAndChannels(
                                source,
                                catalog,
                                selectedGroupHolder,
                                "",
                                searchInput,
                                120,
                                groupRow,
                                channelGridCol);
                    });
            if (!isFavGroup) {
                gBtn.setOnLongClickListener(
                        v -> {
                            LivePreferences.toggleBlockedGroup(a, g.name);
                            a.toast("已隐藏分组：" + g.name + "（点击右侧「已隐藏」可恢复）");
                            selectedGroupHolder[0] = 0;
                            renderLiveGroupsAndChannels(
                                    source,
                                    catalog,
                                    selectedGroupHolder,
                                    searchQuery,
                                    searchInput,
                                    120,
                                    groupRow,
                                    channelGridCol);
                            return true;
                        });
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = a.dp(7);
            groupRow.addView(gBtn, lp);
        }

        if (!blockedGroups.isEmpty()) {
            TextView restoreBtn = a.text("已隐藏(" + blockedGroups.size() + ") · 恢复", 12, 0xff93c5fd);
            restoreBtn.setPadding(a.dp(12), a.dp(5), a.dp(12), a.dp(5));
            restoreBtn.setBackground(
                    glassBg(0xcc202926, 0xb8161d1b, a.dp(999), a.dp(0.7f), 0x2effffff));
            MobileDetailScreen.bindTouchFeedback(restoreBtn);
            restoreBtn.setOnClickListener(
                    v -> {
                        LivePreferences.clearBlockedGroups(a);
                        a.toast("已恢复全部隐藏分组");
                        renderLiveGroupsAndChannels(
                                source,
                                catalog,
                                selectedGroupHolder,
                                searchQuery,
                                searchInput,
                                120,
                                groupRow,
                                channelGridCol);
                    });
            groupRow.addView(restoreBtn, new LinearLayout.LayoutParams(-2, -2));
        }

        // Collect channels to display
        List<LiveCatalog.Channel> displayList = new ArrayList<>();
        List<String> displayGroups = new ArrayList<>();
        if (!qLower.isEmpty()) {
            for (LiveCatalog.Group g : visibleGroups) {
                if (LivePreferences.FAVORITES_GROUP_NAME.equals(g.name)) continue;
                for (LiveCatalog.Channel ch : g.channels) {
                    if (ch.name.toLowerCase(Locale.ROOT).contains(qLower)
                            || g.name.toLowerCase(Locale.ROOT).contains(qLower)) {
                        displayList.add(ch);
                        displayGroups.add(g.name);
                    }
                }
            }
        } else if (selectedGroupIdx == -1) {
            for (LiveCatalog.Group g : visibleGroups) {
                if (LivePreferences.FAVORITES_GROUP_NAME.equals(g.name)) continue;
                for (LiveCatalog.Channel ch : g.channels) {
                    displayList.add(ch);
                    displayGroups.add(g.name);
                }
            }
        } else if (!visibleGroups.isEmpty()) {
            int safeIdx = Math.max(0, Math.min(selectedGroupIdx, visibleGroups.size() - 1));
            LiveCatalog.Group g = visibleGroups.get(safeIdx);
            for (LiveCatalog.Channel ch : g.channels) {
                displayList.add(ch);
                displayGroups.add(g.name);
            }
        }

        if (displayList.isEmpty()) {
            TextView empty = a.text("未找到匹配的直播频道", 13, MainActivity.MUTED);
            empty.setPadding(a.dp(8), a.dp(24), a.dp(8), a.dp(24));
            channelGridCol.addView(empty);
            return;
        }

        int swDp = a.getResources().getConfiguration().screenWidthDp;
        final int cols = swDp >= 880 ? 4 : (swDp >= 580 ? 3 : 2);
        final int shownCount = Math.min(displayList.size(), Math.max(cols, maxVisibleCount));
        LinearLayout currentRow = null;
        final Runnable rerender =
                () ->
                        renderLiveGroupsAndChannels(
                                source,
                                catalog,
                                selectedGroupHolder,
                                searchQuery,
                                searchInput,
                                maxVisibleCount,
                                groupRow,
                                channelGridCol);

        for (int i = 0; i < shownCount; i++) {
            if (i % cols == 0) {
                currentRow = a.row();
                currentRow.setBaselineAligned(false);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
                rowLp.bottomMargin = a.dp(10);
                channelGridCol.addView(currentRow, rowLp);
            }
            final LiveCatalog.Channel ch = displayList.get(i);
            final String groupName = displayGroups.get(i);
            final boolean isFav = LivePreferences.isFavorite(favorites, ch);
            LinearLayout card = buildMobileLiveChannelCard(source, ch, groupName, isFav, rerender);
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i % cols != cols - 1) {
                cardLp.rightMargin = a.dp(10);
            }
            currentRow.addView(card, cardLp);
        }
        int remainder = shownCount % cols;
        if (remainder != 0 && currentRow != null) {
            for (int pad = remainder; pad < cols; pad++) {
                View spacer = new View(a);
                LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(0, 1, 1f);
                if (pad != cols - 1) {
                    spLp.rightMargin = a.dp(10);
                }
                currentRow.addView(spacer, spLp);
            }
        }
        if (shownCount < displayList.size()) {
            TextView moreBtn =
                    a.text(
                            "加载更多频道（已显示 " + shownCount + " / " + displayList.size() + "）",
                            13,
                            0xff5ac8fa);
            moreBtn.setTypeface(null, Typeface.BOLD);
            moreBtn.setGravity(Gravity.CENTER);
            moreBtn.setPadding(a.dp(16), a.dp(11), a.dp(16), a.dp(11));
            moreBtn.setBackground(
                    glassBg(0xcc202926, 0xb8161d1b, a.dp(999), a.dp(0.8f), 0x33ffffff));
            MobileDetailScreen.bindTouchFeedback(moreBtn);
            moreBtn.setOnClickListener(
                    v ->
                            renderLiveGroupsAndChannels(
                                    source,
                                    catalog,
                                    selectedGroupHolder,
                                    searchQuery,
                                    searchInput,
                                    shownCount + 120,
                                    groupRow,
                                    channelGridCol));
            LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(-1, -2);
            moreLp.topMargin = a.dp(4);
            channelGridCol.addView(moreBtn, moreLp);
        }
    }

    private LinearLayout buildMobileLiveChannelCard(
            final LiveCatalog.Source source,
            final LiveCatalog.Channel ch,
            final String groupName,
            final boolean isFavorite,
            final Runnable onStateChanged) {
        LinearLayout card = a.row();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10));
        card.setBackground(glassBg(0xb81c2522, 0xb8141a18, a.dp(16), a.dp(0.8f), 0x28ffffff));
        MobileDetailScreen.bindTouchFeedback(card);

        // Left: 台标 (tvg-logo / fanmingming) with monogram fallback
        FrameLayout logoBox = new FrameLayout(a);
        TextView badge = buildSmartChannelBadgeView(a, ch.name);
        logoBox.addView(badge, new FrameLayout.LayoutParams(-1, -1));
        ImageView logoImg = new ImageView(a);
        logoImg.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logoImg.setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3));
        logoImg.setVisibility(View.GONE);
        logoBox.addView(logoImg, new FrameLayout.LayoutParams(-1, -1));
        LiveChannelLogo.bind(a, ch, logoImg, badge);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(a.dp(40), a.dp(40));
        badgeLp.rightMargin = a.dp(9);
        card.addView(logoBox, badgeLp);

        // Middle: Two-Line Info
        LinearLayout infoCol = a.vertical();
        TextView name =
                a.text(
                        isFavorite ? "★ " + ch.name : ch.name,
                        13,
                        isFavorite ? 0xfffef3c7 : MainActivity.WHITE);
        name.setTypeface(null, Typeface.BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        infoCol.addView(name);

        LinearLayout subRow = a.row();
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        subRow.setPadding(0, a.dp(3), 0, 0);
        TextView sub =
                a.text(
                        groupName
                                + " · "
                                + (ch.streams.size() > 1 ? ch.streams.size() + "源" : "直连"),
                        11,
                        0xff9ca3af);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        subRow.addView(sub, new LinearLayout.LayoutParams(0, -2, 1f));
        infoCol.addView(subRow);

        card.addView(infoCol, new LinearLayout.LayoutParams(0, -2, 1f));

        card.setOnClickListener(
                v -> {
                    if (ch.streams.isEmpty()) return;
                    a.playLive(source, ch, ch.streams.get(0));
                });
        card.setOnLongClickListener(
                v -> {
                    final boolean hasMulti = ch.streams.size() > 1;
                    String[] actions = new String[1 + (hasMulti ? ch.streams.size() : 0)];
                    actions[0] = isFavorite ? "☆ 取消收藏频道" : "★ 收藏此频道";
                    if (hasMulti) {
                        for (int n = 0; n < ch.streams.size(); n++) {
                            String lbl = ch.streams.get(n).label;
                            actions[n + 1] =
                                    "播放线路 "
                                            + (n + 1)
                                            + (lbl != null && !lbl.trim().isEmpty()
                                                    ? " · " + lbl.trim()
                                                    : "");
                        }
                    }
                    showDrawerPicker(
                            a,
                            ch.name,
                            hasMulti ? "收藏频道或手动切换直播源线路" : "收藏后将在顶部分组置顶展示",
                            actions,
                            0,
                            idx -> {
                                if (idx == 0) {
                                    boolean nowFav = LivePreferences.toggleFavorite(a, ch);
                                    a.toast(nowFav ? "已收藏频道：" + ch.name : "已取消收藏：" + ch.name);
                                    if (onStateChanged != null) onStateChanged.run();
                                } else if (hasMulti && idx - 1 < ch.streams.size()) {
                                    a.playLive(source, ch, ch.streams.get(idx - 1));
                                }
                            });
                    return true;
                });
        return card;
    }

    static TextView buildSmartChannelBadgeView(MainActivity a, String rawName) {
        String name = rawName == null ? "TV" : rawName.trim();
        String upper = name.toUpperCase(Locale.ROOT);
        int bgColor = 0xff2563eb;
        String label;
        if (upper.startsWith("CCTV")) {
            bgColor = 0xffe11d48;
            String num = upper.replaceFirst("^CCTV[-\\s]*", "").replaceAll("[^0-9A-Z+]", "");
            if (num.length() > 3) num = num.substring(0, 3);
            label = num.isEmpty() ? "CCTV" : "CC\n" + num;
        } else if (name.contains("卫视")) {
            bgColor = 0xffd97706;
            String prefix = name.replaceAll("卫视.*$", "").trim();
            label = prefix.length() >= 2 ? prefix.substring(0, 2) : "卫视";
        } else if (name.contains("翡翠")
                || name.contains("明珠")
                || name.contains("凤凰")
                || upper.contains("TVB")) {
            bgColor = 0xff059669;
            label = name.contains("凤凰") ? "凤凰" : "TVB";
        } else if (upper.contains("4K") || upper.contains("8K")) {
            bgColor = 0xff7c3aed;
            label = upper.contains("8K") ? "8K" : "4K";
        } else {
            String clean = name.replaceAll("[\\[\\(（【].*?[\\]\\)）】]", "").trim();
            label = clean.length() >= 2 ? clean.substring(0, 2) : (clean.isEmpty() ? "TV" : clean);
        }
        TextView tv = a.text(label, 11, Color.WHITE);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(a.bg(bgColor, 10));
        return tv;
    }

    // =========================================================================
    // TAB 3: LIBRARY ("片库": Watch History, Favorites & Downloads)
    // =========================================================================
    private void renderMyTab() {
        LinearLayout page = a.vertical();
        page.setPadding(a.dp(16), statusBarHeight() + a.dp(10), a.dp(16), 0);
        contentContainer.addView(page, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout titleRow = a.row();
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(0, 0, 0, a.dp(10));
        TextView pageTitle = a.text("片库", 22, Color.WHITE);
        pageTitle.setTypeface(null, Typeface.BOLD);
        titleRow.addView(pageTitle, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(titleRow, new LinearLayout.LayoutParams(-1, -2));

        final boolean[] showFavorites = {mySubTab == 1};
        final boolean[] showDownloads = {mySubTab == 2};
        final LinearLayout headerRow = a.row();
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        final TextView tabHist = a.text("观看历史", 13.5f, Color.WHITE);
        final TextView tabFav = a.text("我的收藏", 13.5f, MainActivity.MUTED);
        final TextView tabDown = a.text("我的下载", 13.5f, MainActivity.MUTED);
        tabDown.setTag("my-downloads");
        final TextView clearBtn = a.text("清空历史", 12, 0xffef4444);

        HorizontalScrollView tabScroll = new HorizontalScrollView(a);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = a.row();
        tabScroll.addView(tabRow);
        tabRow.addView(tabHist);
        tabRow.addView(new View(a), new LinearLayout.LayoutParams(a.dp(8), 1));
        tabRow.addView(tabFav);
        tabRow.addView(new View(a), new LinearLayout.LayoutParams(a.dp(8), 1));
        tabRow.addView(tabDown);
        headerRow.addView(tabScroll, new LinearLayout.LayoutParams(0, -2, 1));
        headerRow.addView(clearBtn);
        page.addView(headerRow, new LinearLayout.LayoutParams(-1, -2));
        a.gap(page, 12);

        ScrollView sv = new ScrollView(a);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));

        final LinearLayout listBody = a.vertical();
        listBody.setPadding(0, 0, 0, a.dp(106));
        sv.addView(listBody, new ScrollView.LayoutParams(-1, -2));

        final Runnable renderSubTab =
                new Runnable() {
                    @Override
                    public void run() {
                        boolean favMode = showFavorites[0];
                        boolean downMode = showDownloads[0];
                        boolean histMode = !favMode && !downMode;
                        mySubTab = downMode ? 2 : favMode ? 1 : 0;
                        styleLibraryPill(tabHist, histMode);
                        styleLibraryPill(tabFav, favMode);
                        styleLibraryPill(tabDown, downMode);

                        clearBtn.setVisibility(histMode ? View.VISIBLE : View.GONE);
                        listBody.removeAllViews();

                        if (downMode) {
                            MobileDownloads.render(a, listBody);
                            return;
                        }
                        if (!favMode) {
                            List<WatchHistory.Entry> items = a.watchHistory();
                            if (items.isEmpty()) {
                                renderCenteredHint(listBody, "暂无观看历史记录");
                                return;
                            }
                            for (final WatchHistory.Entry e : items) {
                                LinearLayout row = a.row();
                                row.setGravity(Gravity.CENTER_VERTICAL);
                                row.setPadding(a.dp(10), a.dp(10), a.dp(12), a.dp(10));
                                row.setBackground(
                                        glassBg(
                                                0xb81b2320,
                                                0xb8131917,
                                                a.dp(16),
                                                a.dp(0.7f),
                                                0x26ffffff));
                                MobileDetailScreen.bindTouchFeedback(row);
                                row.setOnClickListener(v -> a.resumeHistory(e));

                                ImageView thumb = new ImageView(a);
                                thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                                thumb.setBackground(a.bg(0xff232b28, 10));
                                thumb.setClipToOutline(true);
                                LinearLayout.LayoutParams thumbLp =
                                        new LinearLayout.LayoutParams(a.dp(52), a.dp(74));
                                thumbLp.rightMargin = a.dp(12);
                                row.addView(thumb, thumbLp);
                                if (e.poster != null && !e.poster.isEmpty())
                                    a.poster(e.poster, thumb);

                                LinearLayout info = a.vertical();
                                TextView t = a.text(e.title, 15, MainActivity.WHITE);
                                t.setTypeface(null, Typeface.BOLD);
                                t.setSingleLine(true);
                                t.setEllipsize(TextUtils.TruncateAt.END);
                                info.addView(t);

                                TextView sub = a.text(a.historyLabel(e), 12, MainActivity.MUTED);
                                sub.setPadding(0, a.dp(5), 0, 0);
                                info.addView(sub);
                                row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

                                TextView del = a.text("删除", 12, 0xffef4444);
                                del.setPadding(a.dp(10), a.dp(6), a.dp(10), a.dp(6));
                                MobileDetailScreen.bindTouchFeedback(del);
                                del.setOnClickListener(
                                        v -> {
                                            final String entryKey = e.key();
                                            a.removeWatchHistory(
                                                    entryKey,
                                                    () -> {
                                                        CloudSyncDialog.onHistoryDeleted(
                                                                a, entryKey);
                                                        run();
                                                    });
                                        });
                                row.addView(del);

                                LinearLayout.LayoutParams lp =
                                        new LinearLayout.LayoutParams(-1, -2);
                                lp.bottomMargin = a.dp(8);
                                listBody.addView(row, lp);
                            }
                        } else {
                            List<Favorites.Entry> favs =
                                    Favorites.read(a.prefs.getString(Prefs.FAVORITES, "[]"));
                            if (favs.isEmpty()) {
                                renderCenteredHint(listBody, "还没有收藏任何影片");
                                return;
                            }
                            for (final Favorites.Entry f : favs) {
                                LinearLayout row = a.row();
                                row.setGravity(Gravity.CENTER_VERTICAL);
                                row.setPadding(a.dp(10), a.dp(10), a.dp(12), a.dp(10));
                                row.setBackground(
                                        glassBg(
                                                0xb81b2320,
                                                0xb8131917,
                                                a.dp(16),
                                                a.dp(0.7f),
                                                0x26ffffff));
                                MobileDetailScreen.bindTouchFeedback(row);

                                ImageView thumb = new ImageView(a);
                                thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                                thumb.setBackground(a.bg(0xff232b28, 10));
                                thumb.setClipToOutline(true);
                                LinearLayout.LayoutParams thumbLp =
                                        new LinearLayout.LayoutParams(a.dp(52), a.dp(74));
                                thumbLp.rightMargin = a.dp(12);
                                row.addView(thumb, thumbLp);
                                if (f.poster != null && !f.poster.isEmpty())
                                    a.poster(f.poster, thumb);

                                LinearLayout info = a.vertical();
                                TextView t = a.text(f.title, 15, MainActivity.WHITE);
                                t.setTypeface(null, Typeface.BOLD);
                                t.setSingleLine(true);
                                t.setEllipsize(TextUtils.TruncateAt.END);
                                info.addView(t);

                                TextView sub = a.text("已收藏 · 点击查看详情", 12, MainActivity.MUTED);
                                sub.setPadding(0, a.dp(5), 0, 0);
                                info.addView(sub);
                                row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

                                TextView unfav = a.text("移除", 12, 0xffef4444);
                                unfav.setPadding(a.dp(10), a.dp(6), a.dp(10), a.dp(6));
                                MobileDetailScreen.bindTouchFeedback(unfav);
                                unfav.setOnClickListener(
                                        v -> {
                                            a.prefs
                                                    .edit()
                                                    .putString(
                                                            Prefs.FAVORITES,
                                                            Favorites.toggle(
                                                                    a.prefs.getString(
                                                                            Prefs.FAVORITES, "[]"),
                                                                    f.site,
                                                                    f.video()))
                                                    .apply();
                                            CloudSyncDialog.onFavoriteToggled(
                                                    a, f.site, f.id, false);
                                            run();
                                        });
                                row.addView(unfav);

                                row.setOnClickListener(
                                        v -> {
                                            Cms.Site targetSite = null;
                                            if (a.config != null) {
                                                for (Cms.Site s : a.config.sites) {
                                                    if (s.key.equals(f.site)) {
                                                        targetSite = s;
                                                        break;
                                                    }
                                                }
                                            }
                                            if (targetSite == null) {
                                                a.toast("原片源不在当前订阅中，已自动全网搜索该影片");
                                                openSearchTab(a, f.title);
                                                return;
                                            }
                                            final Cms.Site resolvedSite = targetSite;
                                            Cms.Video video = f.video();
                                            a.capturePendingDetailOrigin(row);
                                            a.openListing(resolvedSite, video);
                                        });

                                LinearLayout.LayoutParams lp =
                                        new LinearLayout.LayoutParams(-1, -2);
                                lp.bottomMargin = a.dp(8);
                                listBody.addView(row, lp);
                            }
                        }
                    }
                };

        MobileDetailScreen.bindTouchFeedback(tabHist);
        MobileDetailScreen.bindTouchFeedback(tabFav);
        MobileDetailScreen.bindTouchFeedback(tabDown);
        MobileDetailScreen.bindTouchFeedback(clearBtn);
        tabHist.setOnClickListener(
                v -> {
                    showFavorites[0] = false;
                    showDownloads[0] = false;
                    renderSubTab.run();
                });
        tabFav.setOnClickListener(
                v -> {
                    showFavorites[0] = true;
                    showDownloads[0] = false;
                    renderSubTab.run();
                });
        tabDown.setOnClickListener(
                v -> {
                    showFavorites[0] = false;
                    showDownloads[0] = true;
                    renderSubTab.run();
                });
        clearBtn.setOnClickListener(
                v -> {
                    if (a.watchHistory().isEmpty()
                            && !WatchHistory.isCorrupted()
                            && !a.prefs.getBoolean(WatchHistory.CORRUPTED_PREF, false)) return;
                    new AppDialog.Builder(a)
                            .setTitle("清空观看历史？")
                            .setMessage("清空后将移除所有影片的本地观看进度记录。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton(
                                    "清空",
                                    (d, w) -> {
                                        final boolean wasCorrupted =
                                                WatchHistory.isCorrupted()
                                                        || a.prefs.getBoolean(
                                                                WatchHistory.CORRUPTED_PREF, false);
                                        final List<WatchHistory.Entry> prev =
                                                wasCorrupted
                                                        ? Collections.emptyList()
                                                        : a.watchHistory();
                                        a.clearWatchHistory(
                                                () -> {
                                                    if (!wasCorrupted) {
                                                        CloudSyncDialog.onHistoryCleared(a, prev);
                                                    }
                                                    renderSubTab.run();
                                                });
                                    })
                            .show();
                });

        renderSubTab.run();
    }

    private static void commitLoadingSite(MainActivity a, String siteKey) {
        if (a == null || a.prefs == null) return;
        a.prefs.edit().putString(Prefs.LOADING_SITE, siteKey == null ? "" : siteKey).commit();
    }

    private void styleLibraryPill(TextView pill, boolean active) {
        pill.setTextColor(active ? 0xff000000 : 0xffe5e7eb);
        pill.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        pill.setPadding(a.dp(15), a.dp(7), a.dp(15), a.dp(7));
        if (active) {
            pill.setBackground(glassBg(0xffffffff, 0xffeaeaf0, a.dp(999), 0, 0));
        } else {
            pill.setBackground(glassBg(0xcc262e2b, 0xb81a211f, a.dp(999), a.dp(0.7f), 0x2effffff));
        }
    }

    // =========================================================================
    // TAB 4: MOBILE SETTINGS (2-Level Clean Architecture, Zero Emojis, Zero Ghosting)
    // =========================================================================
    private void renderSettingsTab() {
        renderSettingsTabImpl();
    }

    private void renderSettingsTabImpl() {
        MobileIosSettings.render(a, contentContainer, currentSite, this);
    }

    void refreshSettingsPage(int slideDirection) {
        if (activeTab == 4 && contentContainer != null) {
            MobileIosSettings.render(a, contentContainer, currentSite, this, slideDirection);
        }
    }

    @SuppressWarnings("unused")
    private void renderLegacySettingsTabUnused() {
        contentContainer.removeAllViews();

        final ScrollView sv = new ScrollView(a);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        contentContainer.addView(sv, new FrameLayout.LayoutParams(-1, -1));

        final LinearLayout body = a.vertical();
        body.setPadding(a.dp(16), statusBarHeight() + a.dp(14), a.dp(16), a.dp(108));
        sv.addView(body, new ScrollView.LayoutParams(-1, -2));

        populateSettingsBody(body, sv);
    }

    private void populateSettingsBody(final LinearLayout body, final ScrollView sv) {
        final int savedScrollY = sv.getScrollY();
        body.removeAllViews();

        final Runnable refreshInPlace =
                () -> {
                    populateSettingsBody(body, sv);
                    body.invalidate();
                    sv.invalidate();
                    if (contentContainer != null) contentContainer.invalidate();
                    if (a.root != null) a.root.invalidate();
                };

        if (settingsSubPage != 0) {
            LinearLayout topNav = a.row();
            topNav.setGravity(Gravity.CENTER_VERTICAL);
            topNav.setPadding(0, 0, 0, a.dp(14));

            TextView backBtn = a.text("‹", 22, Color.WHITE);
            backBtn.setGravity(Gravity.CENTER);
            backBtn.setBackground(
                    glassBg(0xb034343a, 0xc01e1e22, a.dp(999), a.dp(0.8f), 0x38ffffff));
            MobileDetailScreen.bindTouchFeedback(backBtn);
            backBtn.setOnClickListener(
                    v -> {
                        settingsSubPage = 0;
                        sv.scrollTo(0, 0);
                        refreshInPlace.run();
                    });
            LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(a.dp(38), a.dp(38));
            backLp.rightMargin = a.dp(10);
            topNav.addView(backBtn, backLp);

            String subTitleText =
                    settingsSubPage == 1
                            ? "片源与直播配置"
                            : settingsSubPage == 2
                                    ? "播放、解码与字幕"
                                    : settingsSubPage == 3 ? "界面外观与偏好" : "备份、更新与诊断";
            TextView subTitle = a.text(subTitleText, 20, Color.WHITE);
            subTitle.setTypeface(null, Typeface.BOLD);
            topNav.addView(subTitle, new LinearLayout.LayoutParams(0, -2, 1));
            body.addView(topNav, new LinearLayout.LayoutParams(-1, -2));

            if (settingsSubPage == 1) {
                addSectionHeader(body, "配置与直播源导入");
                addSettingCard(
                        body,
                        SettingIconView.ICON_CLIPBOARD,
                        "从剪贴板一键粘贴配置",
                        "直接读取手机剪贴板中的 JSON、JS、PY、TXT/M3U 或配置网址",
                        () -> pasteConfigFromClipboard(a));
                addSettingCard(
                        body,
                        SettingIconView.ICON_LINK_CODE,
                        "输入或修改配置网址与源码",
                        a.configOrigin.isEmpty()
                                ? "支持 JSON / JS / PY / TXT / M3U / ZIP 地址"
                                : a.configOrigin,
                        () -> showMobileImportDialog(a));
                addSettingCard(
                        body,
                        SettingIconView.ICON_FOLDER_FILE,
                        "选择本地配置或本地包",
                        "支持导入 .json / .js / .py / .txt / .m3u / .zip 本地文件",
                        a::pickConfig);
                String savedLiveUrl = a.prefs.getString(Prefs.LIVE_URL, "");
                addSettingCard(
                        body,
                        SettingIconView.ICON_LIVE_TV,
                        "导入或管理电视直播源",
                        savedLiveUrl.isEmpty()
                                ? "支持 M3U、TXT (#genre#)、JSON 及本地直播文件"
                                : "当前直播源：" + savedLiveUrl,
                        () -> SourceController.showLiveImportDialog(a));

                a.gap(body, 18);
                addSectionHeader(body, "片源选择与扩展引擎");
                addSettingCard(
                        body,
                        SettingIconView.ICON_SWITCH_SOURCE,
                        "切换默认片源",
                        currentSite == null ? "未选择" : "当前：" + currentSite.name,
                        a::chooseSources);
                final boolean cspEnabled = a.prefs.getBoolean(Prefs.EXPERIMENTAL_CSP, true);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_PLUGIN_EXT,
                        "启用第三方扩展片源 (JAR / JS / PY)",
                        "已开启 · 允许运行配置源中的 JAR、JS 与 PY 扩展",
                        "已关闭 · 仅使用内置标准解析",
                        cspEnabled,
                        next -> {
                            a.prefs.edit().putBoolean(Prefs.EXPERIMENTAL_CSP, next).apply();
                            a.closeEngines();
                        });
                final boolean onlyHttps = a.prefs.getBoolean(Prefs.ONLY_ALLOW_HTTPS_PLUGINS, false);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_PLUGIN_EXT,
                        "仅允许 HTTPS 插件",
                        "已开启 · 仅允许从 HTTPS 加载 Spider 插件",
                        "已关闭 · 允许从 HTTP 镜像加载兼容插件",
                        onlyHttps,
                        next -> {
                            a.prefs.edit().putBoolean(Prefs.ONLY_ALLOW_HTTPS_PLUGINS, next).apply();
                            a.closeEngines();
                        });
            } else if (settingsSubPage == 2) {
                addSectionHeader(body, "播放器与解码器");
                final int engine = a.prefs.getInt(Prefs.PLAYER_ENGINE, 0);
                final String[] engineNames = {
                    "Exo 播放器（Media3 · 4K HDR 与字幕增强）",
                    "MPV 高画质内核（libmpv · HDR 映射 / Anime4K / ASS 字幕）",
                    "IJK 兼容模式（Media3 + FFmpeg · 直播与特殊封装优化）",
                    "Android 系统播放器"
                };
                final int[] engineVals = {0, 3, 2, 1};
                final int curEngIdx = engine == 3 ? 1 : (engine == 2 ? 2 : (engine == 1 ? 3 : 0));
                addSettingCard(
                        body,
                        SettingIconView.ICON_ENGINE_CORE,
                        "播放器内核",
                        engineNames[curEngIdx],
                        () ->
                                showDrawerPicker(
                                        a,
                                        "播放器内核",
                                        "作为后续播放的默认内核，播放页内也可随时切换",
                                        engineNames,
                                        curEngIdx,
                                        idx -> {
                                            if (idx >= 0 && idx < engineVals.length) {
                                                a.prefs
                                                        .edit()
                                                        .putInt(
                                                                Prefs.PLAYER_ENGINE,
                                                                engineVals[idx])
                                                        .apply();
                                                refreshInPlace.run();
                                            }
                                        }));
                final int decoder = a.prefs.getInt(Prefs.DECODER_MODE, 0);
                final String[] decNames = {"自动选择（推荐）", "硬件解码优先 (HW)", "软件解码优先 (SW)"};
                addSettingCard(
                        body,
                        SettingIconView.ICON_DECODER_CHIP,
                        "视频解码方式",
                        decNames[Math.max(0, Math.min(2, decoder))],
                        () ->
                                showDrawerPicker(
                                        a,
                                        "视频解码方式",
                                        "高码率 4K 视频建议使用自动或硬件解码",
                                        decNames,
                                        Math.max(0, Math.min(2, decoder)),
                                        idx -> {
                                            a.prefs.edit().putInt(Prefs.DECODER_MODE, idx).apply();
                                            refreshInPlace.run();
                                        }));
                final boolean tunnel = a.prefs.getBoolean(Prefs.TUNNELED_PLAYBACK, false);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_HDR_TUNNEL,
                        "4K HDR 隧道模式",
                        "已开启 · 硬件音视频隧道直通",
                        "已关闭 · 默认兼容渲染模式",
                        tunnel,
                        next -> a.prefs.edit().putBoolean(Prefs.TUNNELED_PLAYBACK, next).apply());
                final boolean hdrTm = a.prefs.getBoolean(Prefs.HDR_TONE_MAPPING, true);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_HDR_TUNNEL,
                        "MPV HDR 自动色调映射",
                        "已开启 · libplacebo 峰值动态映射",
                        "已关闭 · 使用原始色彩输出",
                        hdrTm,
                        next -> a.prefs.edit().putBoolean(Prefs.HDR_TONE_MAPPING, next).apply());
                final boolean anime4k = a.prefs.getBoolean(Prefs.ANIME4K_ENABLED, false);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_DECODER_CHIP,
                        "MPV Anime4K 实时超分",
                        "已开启 · CNN x2 动漫/高清锐化超分",
                        "已关闭 · 默认画质渲染",
                        anime4k,
                        next -> a.prefs.edit().putBoolean(Prefs.ANIME4K_ENABLED, next).apply());
                final boolean hlsProxy = a.prefs.getBoolean(Prefs.HLS_PROXY_ENABLED, true);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_ENGINE_CORE,
                        "HLS 伪装分片实时修正代理",
                        "已开启 · 自动剥离伪装 PNG/JPG 切片头",
                        "已关闭 · 直连 m3u8 分片",
                        hlsProxy,
                        next -> a.prefs.edit().putBoolean(Prefs.HLS_PROXY_ENABLED, next).apply());
                final boolean hlsAdStrip = a.prefs.getBoolean(Prefs.HLS_AD_STRIP, false);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_ENGINE_CORE,
                        "HLS 点播广告分段过滤",
                        "已开启 · 启发式剔除异域短插播广告段",
                        "已关闭 · 保留完整播放列表",
                        hlsAdStrip,
                        next -> a.prefs.edit().putBoolean(Prefs.HLS_AD_STRIP, next).apply());
                final boolean nativePy = a.prefs.getBoolean(Prefs.NATIVE_PYTHON_ENABLED, true);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_DECODER_CHIP,
                        "内置 CPython 3.11 爬虫引擎",
                        "已开启 · 原生执行 Python 3.11 扩展源",
                        "已关闭 · 回退内置 Skulpt 解释器",
                        nativePy,
                        next -> {
                            a.prefs.edit().putBoolean(Prefs.NATIVE_PYTHON_ENABLED, next).apply();
                            a.closeEngines();
                        });
                final boolean wvJs = a.prefs.getBoolean(Prefs.WEBVIEW_JS_FALLBACK, true);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_ENGINE_CORE,
                        "异步 JS 源 WebView 兜底",
                        "已开启 · QuickJS 异常时自动切换 Blink WebView",
                        "已关闭 · 仅使用 QuickJS 沙箱",
                        wvJs,
                        next -> {
                            a.prefs.edit().putBoolean(Prefs.WEBVIEW_JS_FALLBACK, next).apply();
                            a.closeEngines();
                        });
                final boolean autoNext = a.prefs.getBoolean(Prefs.AUTO_NEXT, true);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_AUTO_NEXT,
                        "自动连播下一集",
                        "已开启 · 当前剧集播放完毕自动切换下一集",
                        "已关闭 · 单集播放完毕后停止",
                        autoNext,
                        next -> a.prefs.edit().putBoolean(Prefs.AUTO_NEXT, next).apply());
                final boolean alwaysClock =
                        a.prefs.getBoolean(Prefs.PLAYER_ALWAYS_SHOW_CLOCK, false);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_SPEED_GAUGE,
                        "播放页常显时间",
                        "已开启 · 播放页面右上角持续显示系统时间",
                        "已关闭 · 仅在唤起控制栏时显示时间",
                        alwaysClock,
                        next ->
                                a.prefs
                                        .edit()
                                        .putBoolean(Prefs.PLAYER_ALWAYS_SHOW_CLOCK, next)
                                        .apply());

                a.gap(body, 18);
                addSectionHeader(body, "片头片尾与字幕样式");
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_SKIP_TIMELINE,
                        "跳过片头片尾 3 秒可取消倒计时",
                        "已开启 · 到达标记时先显示 3 秒倒计时，可取消",
                        "已关闭 · 到达标记后立即跳过",
                        PlayerHudPrefs.isSkipCountdownEnabled(a),
                        next -> PlayerHudPrefs.setSkipCountdownEnabled(a, next));
                int skipCount = PlaybackControls.countVideoSkipRecords(a);
                addSettingCard(
                        body,
                        SettingIconView.ICON_SKIP_TIMELINE,
                        "片头片尾独立记录",
                        skipCount <= 0
                                ? "播放页单击「片头 / 片尾」设为当前时间，双击可微调；仅对本片生效"
                                : "已独立记录 " + skipCount + " 部影片 · 点击查看或清空",
                        () -> PlaybackControls.showVideoSkipRecordsDialog(a, refreshInPlace));

                int subSize = Prefs.clampSubtitleSize(a.prefs.getInt(Prefs.SUBTITLE_SIZE_SP, 45));
                int subWeight =
                        Prefs.clampSubtitleWeight(a.prefs.getInt(Prefs.SUBTITLE_WEIGHT, 50));
                int subBg = Prefs.clampSubtitleBgStyle(a.prefs.getInt(Prefs.SUBTITLE_BG_STYLE, 0));
                addSettingCard(
                        body,
                        SettingIconView.ICON_SUBTITLE,
                        "全屏字幕触控调试（大小、粗细、位置与样式）",
                        "字号 "
                                + subSize
                                + " · 粗细 "
                                + subWeight
                                + " · "
                                + SubtitleOverlayView.bgStyleLabel(subBg)
                                + "（双指缩放 · 按住拖拽 · 中轴线指引）",
                        () -> PlaybackControls.showSubtitleAdjuster(a, null, refreshInPlace));
            } else if (settingsSubPage == 3) {
                addSectionHeader(body, "界面显示与交互");
                final boolean showHeroBanner = a.prefs.getBoolean(Prefs.SHOW_HERO_BANNER, true);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_HERO_CARD,
                        "首页推荐卡片",
                        "已开启 · 在首页顶部展示今日首推巨幕卡片",
                        "已关闭 · 隐藏首页顶部推荐卡片，直接展示海报墙",
                        showHeroBanner,
                        next -> a.prefs.edit().putBoolean(Prefs.SHOW_HERO_BANNER, next).apply());
                final int scale = a.prefs.getInt(Prefs.UI_SCALE_PERCENT, 100);
                final int[] scaleVals = {90, 100, 110, 120};
                final String[] scaleLabels = {
                    "紧凑 · 90%", "标准 · 100%（默认）", "放大 · 110%", "特大 · 120%"
                };
                int curScaleIdx = 1;
                for (int i = 0; i < scaleVals.length; i++) {
                    if (scaleVals[i] == scale) curScaleIdx = i;
                }
                final int finalScaleIdx = curScaleIdx;
                addSettingCard(
                        body,
                        SettingIconView.ICON_UI_SCALE,
                        "界面整体缩放比例",
                        "当前：" + scaleLabels[finalScaleIdx],
                        () ->
                                showDrawerPicker(
                                        a,
                                        "界面整体缩放比例",
                                        "调整按钮、文字与卡片整体显示比例",
                                        scaleLabels,
                                        finalScaleIdx,
                                        idx -> {
                                            a.prefs
                                                    .edit()
                                                    .putInt(Prefs.UI_SCALE_PERCENT, scaleVals[idx])
                                                    .apply();
                                            a.recreate();
                                        }));
                final int navScalePct =
                        Prefs.clampNavScale(a.prefs.getInt(Prefs.NAV_SCALE_PERCENT, 100));
                final int[] navVals = {85, 100, 115, 130, 140};
                final String[] navLabels = {
                    "紧凑 · 85%", "标准 · 100%（默认）", "偏大 · 115%", "大号 · 130%", "特大 · 140%"
                };
                int curNavIdx = 1;
                for (int i = 0; i < navVals.length; i++) {
                    if (navVals[i] == navScalePct) curNavIdx = i;
                }
                final int finalNavIdx = curNavIdx;
                addSettingCard(
                        body,
                        SettingIconView.ICON_NAV_FONT,
                        "导航栏字体与按钮大小",
                        "当前：" + navLabels[finalNavIdx] + "（自适应排版）",
                        () ->
                                showDrawerPicker(
                                        a,
                                        "导航栏字体与按钮大小",
                                        "调整导航栏文字与按钮尺寸，排版自动适应",
                                        navLabels,
                                        finalNavIdx,
                                        idx -> {
                                            a.prefs
                                                    .edit()
                                                    .putInt(Prefs.NAV_SCALE_PERCENT, navVals[idx])
                                                    .apply();
                                            a.recreate();
                                        }));
                final boolean reduced = a.prefs.getBoolean(Prefs.REDUCED, false);
                final boolean reducedTransparency =
                        a.prefs.getBoolean(Prefs.REDUCED_TRANSPARENCY, false);
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_GLASS_BLUR,
                        "减少透明效果",
                        "已开启 · 使用高对比实色面板",
                        "已关闭 · 使用背景液态毛玻璃材质",
                        reducedTransparency,
                        next -> {
                            a.prefs.edit().putBoolean(Prefs.REDUCED_TRANSPARENCY, next).apply();
                            com.pilipala.glass.GlassworkSurface.invalidateBackdrop(a.root);
                        });
                addSettingToggleCard(
                        body,
                        SettingIconView.ICON_MOTION_SPARK,
                        "精简界面动画",
                        "已开启 · 减少过渡动画，提升响应速度",
                        "已关闭 · 保留完整流畅动效",
                        reduced,
                        next -> {
                            a.reduced = next;
                            a.prefs.edit().putBoolean(Prefs.REDUCED, next).apply();
                        });
                addSettingCard(
                        body,
                        SettingIconView.ICON_TRASH_CLEAR,
                        "清空搜索历史记录",
                        "清除搜索页保存的全部历史关键词",
                        () ->
                                showDrawerPicker(
                                        a,
                                        "清空搜索历史记录",
                                        "确认清除搜索页保存的全部历史关键词？",
                                        new String[] {"确认清空全部搜索历史", "取消"},
                                        1,
                                        idx -> {
                                            if (idx == 0) {
                                                a.prefs
                                                        .edit()
                                                        .putString(
                                                                Prefs.GLOBAL_SEARCH_HISTORY, "[]")
                                                        .apply();
                                                cachedSearchKeyword = "";
                                                cachedSearchStatus = "";
                                                cachedSearchHits.clear();
                                                a.toast("已清空搜索历史记录");
                                            }
                                        }));
            } else {
                addSectionHeader(body, "更新、备份与诊断");
                addSettingCard(
                        body,
                        SettingIconView.ICON_UPDATE_CLOUD,
                        "检查软件更新",
                        "当前版本：" + UpdateManager.installedVersion(a) + " · 正式版",
                        () ->
                                a.open(
                                        new MainActivity.Screen(() -> new UpdateScreen(a).show()),
                                        true));
                addSettingCard(
                        body,
                        SettingIconView.ICON_DIAGNOSTIC_LOG,
                        "查看运行诊断日志",
                        "排查片源网络请求、代理与播放解码日志",
                        () -> new SettingsScreen(a).diagnostics());
                addSettingCard(
                        body,
                        SettingIconView.ICON_BACKUP_SAFE,
                        "完整高级设置与备份恢复",
                        "配置备份导出、恢复及完整系统参数页面",
                        () ->
                                a.open(
                                        new MainActivity.Screen(() -> new SettingsScreen(a).show()),
                                        true));
            }
            if (savedScrollY > 0) {
                sv.scrollTo(0, savedScrollY);
            }
            return;
        }

        // =====================================================================
        // LEVEL 1: CLEAN 5-CARD PRIMARY SETTINGS MENU (Zero Emojis)
        // =====================================================================
        TextView pageTitle = a.text("设置", 24, Color.WHITE);
        pageTitle.setTypeface(null, Typeface.BOLD);
        body.addView(pageTitle);

        a.gap(body, 18);
        final String[] categories = {"片源与直播配置", "播放、解码与字幕", "界面外观与偏好", "备份、更新与诊断"};
        final int[] icons = {1, 3, 4, 5};
        for (int i = 0; i < categories.length; i++) {
            final int page = i + 1;
            addSettingCard(
                    body,
                    icons[i],
                    categories[i],
                    "",
                    () -> {
                        settingsSubPage = page;
                        sv.scrollTo(0, 0);
                        refreshInPlace.run();
                    });
        }
    }

    private void addSectionHeader(LinearLayout parent, String title) {
        TextView h = a.text(title, 12.5f, 0xff5ac8fa);
        h.setTypeface(null, Typeface.BOLD);
        h.setPadding(a.dp(6), a.dp(10), a.dp(6), a.dp(10));
        parent.addView(h);
    }

    interface BooleanAction {
        void onToggle(boolean checked);
    }

    static void bindCardTouchFeedback(
            MainActivity a,
            View card,
            android.graphics.drawable.Drawable normalBg,
            android.graphics.drawable.Drawable pressedBg) {
        if (card == null) return;
        card.setOnTouchListener(
                (v, ev) -> {
                    int act = ev.getActionMasked();
                    if (act == android.view.MotionEvent.ACTION_DOWN) {
                        if (pressedBg != null) v.setBackground(pressedBg);
                        if (!a.reduced) {
                            v.animate().cancel();
                            v.animate().scaleX(0.986f).scaleY(0.986f).setDuration(80).start();
                        }
                    } else if (act == android.view.MotionEvent.ACTION_UP
                            || act == android.view.MotionEvent.ACTION_CANCEL) {
                        if (normalBg != null) v.setBackground(normalBg);
                        if (!a.reduced) {
                            v.animate().cancel();
                            v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                        }
                    }
                    return false;
                });
    }

    private void addSettingCard(
            LinearLayout parent, int iconKind, String title, String subtitle, Runnable action) {
        LinearLayout row = a.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16));
        GradientDrawable normalBg =
                glassBg(0xb81b2320, 0xb8131917, a.dp(20), a.dp(0.7f), 0x26ffffff);
        GradientDrawable pressedBg =
                glassBg(0xd825322d, 0xd81b2420, a.dp(20), a.dp(0.9f), 0x48ffffff);
        row.setBackground(normalBg);
        bindCardTouchFeedback(a, row, normalBg, pressedBg);
        row.setOnClickListener(v -> action.run());

        SettingIconView icon = new SettingIconView(a, iconKind);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(a.dp(38), a.dp(38));
        iconLp.rightMargin = a.dp(14);
        row.addView(icon, iconLp);

        LinearLayout textCol = a.vertical();
        TextView t = a.text(title, 15f, MainActivity.WHITE);
        t.setTypeface(null, Typeface.BOLD);
        textCol.addView(t);

        TextView s = a.text(subtitle, 12.5f, MainActivity.MUTED);
        s.setPadding(0, a.dp(4), 0, 0);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        if (!subtitle.isEmpty()) textCol.addView(s);

        row.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(a.text("›", 20, MainActivity.MUTED));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = a.dp(15);
        parent.addView(row, lp);
    }

    private void addSettingToggleCard(
            LinearLayout parent,
            int iconKind,
            String title,
            final String onSubtitle,
            final String offSubtitle,
            boolean initialChecked,
            final BooleanAction onToggle) {
        LinearLayout row = a.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16));
        GradientDrawable normalBg =
                glassBg(0xb81b2320, 0xb8131917, a.dp(20), a.dp(0.7f), 0x26ffffff);
        GradientDrawable pressedBg =
                glassBg(0xd825322d, 0xd81b2420, a.dp(20), a.dp(0.9f), 0x48ffffff);
        row.setBackground(normalBg);
        bindCardTouchFeedback(a, row, normalBg, pressedBg);

        SettingIconView icon = new SettingIconView(a, iconKind);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(a.dp(38), a.dp(38));
        iconLp.rightMargin = a.dp(14);
        row.addView(icon, iconLp);

        LinearLayout textCol = a.vertical();
        TextView t = a.text(title, 15f, MainActivity.WHITE);
        t.setTypeface(null, Typeface.BOLD);
        textCol.addView(t);

        final TextView s =
                a.text(initialChecked ? onSubtitle : offSubtitle, 12.5f, MainActivity.MUTED);
        s.setPadding(0, a.dp(4), 0, 0);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(s);

        row.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1));

        final IosSwitchView toggleSwitch = new IosSwitchView(a, initialChecked);
        LinearLayout.LayoutParams switchLp = new LinearLayout.LayoutParams(a.dp(50), a.dp(30));
        switchLp.leftMargin = a.dp(12);
        row.addView(toggleSwitch, switchLp);

        row.setOnClickListener(
                v -> {
                    boolean next = !toggleSwitch.isChecked();
                    toggleSwitch.setChecked(next, !a.reduced);
                    s.setText(next ? onSubtitle : offSubtitle);
                    if (onToggle != null) onToggle.onToggle(next);
                });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = a.dp(15);
        parent.addView(row, lp);
    }

    /** iOS-style capsule toggle switch (`50dp × 30dp`, emerald/iOS-green track + sliding white thumb). */
    static final class IosSwitchView extends View {
        private final MainActivity a;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean checked;
        private float progress;
        private android.animation.ValueAnimator animator;

        IosSwitchView(MainActivity activity, boolean initialChecked) {
            super(activity);
            this.a = activity;
            this.checked = initialChecked;
            this.progress = initialChecked ? 1f : 0f;
            setClickable(false);
            setFocusable(false);
        }

        boolean isChecked() {
            return checked;
        }

        void setChecked(boolean next, boolean animate) {
            this.checked = next;
            float target = next ? 1f : 0f;
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            if (!animate || Math.abs(progress - target) < 0.01f) {
                progress = target;
                invalidate();
                return;
            }
            animator = android.animation.ValueAnimator.ofFloat(progress, target);
            animator.setDuration(160);
            animator.setInterpolator(new android.view.animation.DecelerateInterpolator());
            animator.addUpdateListener(
                    anim -> {
                        progress = (Float) anim.getAnimatedValue();
                        invalidate();
                    });
            animator.start();
        }

        private static int blendColor(int c1, int c2, float ratio) {
            float r = Math.max(0f, Math.min(1f, ratio));
            int a1 = (c1 >>> 24) & 0xff,
                    r1 = (c1 >> 16) & 0xff,
                    g1 = (c1 >> 8) & 0xff,
                    b1 = c1 & 0xff;
            int a2 = (c2 >>> 24) & 0xff,
                    r2 = (c2 >> 16) & 0xff,
                    g2 = (c2 >> 8) & 0xff,
                    b2 = c2 & 0xff;
            int oa = Math.round(a1 + (a2 - a1) * r);
            int or = Math.round(r1 + (r2 - r1) * r);
            int og = Math.round(g1 + (g2 - g1) * r);
            int ob = Math.round(b1 + (b2 - b1) * r);
            return (oa << 24) | (or << 16) | (og << 8) | ob;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float radius = h / 2f;
            int trackColor = blendColor(0x58787880, 0xff30d158, progress);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(trackColor);
            RectF trackRect = new RectF(0, 0, w, h);
            c.drawRoundRect(trackRect, radius, radius, paint);

            if (progress < 0.95f) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1f, a.dp(0.8f)));
                paint.setColor(blendColor(0x2effffff, 0x00ffffff, progress));
                float inset = paint.getStrokeWidth() / 2f;
                c.drawRoundRect(
                        new RectF(inset, inset, w - inset, h - inset), radius, radius, paint);
            }

            float pad = a.dp(2f);
            float thumbRadius = (h - pad * 2f) / 2f;
            float minCx = pad + thumbRadius;
            float maxCx = w - pad - thumbRadius;
            float cx = minCx + (maxCx - minCx) * progress;
            float cy = h / 2f;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x33000000);
            c.drawCircle(cx, cy + a.dp(0.8f), thumbRadius, paint);

            paint.setColor(Color.WHITE);
            c.drawCircle(cx, cy, thumbRadius, paint);
        }
    }

    /**
     * Semantic vector icon badge for Settings cards (`38dp × 38dp` rounded-square tinted badge +
     * bespoke vector glyph per setting item).
     */
    static final class SettingIconView extends View {
        // Level-1 Primary Categories
        static final int ICON_SOURCES = 1;
        static final int ICON_NETDISK = 2;
        static final int ICON_PLAYBACK = 3;
        static final int ICON_APPEARANCE = 4;
        static final int ICON_SYSTEM = 5;

        // Subpage 1: 片源与直播配置
        static final int ICON_CLIPBOARD = 11;
        static final int ICON_LINK_CODE = 12;
        static final int ICON_FOLDER_FILE = 13;
        static final int ICON_LIVE_TV = 14;
        static final int ICON_SWITCH_SOURCE = 15;
        static final int ICON_PLUGIN_EXT = 16;

        // Subpage 2: 播放、解码与字幕
        static final int ICON_ENGINE_CORE = 21;
        static final int ICON_DECODER_CHIP = 22;
        static final int ICON_HDR_TUNNEL = 23;
        static final int ICON_AUTO_NEXT = 24;
        static final int ICON_SKIP_TIMELINE = 25;
        static final int ICON_SUBTITLE = 26;

        // Subpage 3: 界面外观与偏好
        static final int ICON_UI_SCALE = 31;
        static final int ICON_NAV_FONT = 32;
        static final int ICON_GLASS_BLUR = 33;
        static final int ICON_MOTION_SPARK = 34;
        static final int ICON_TRASH_CLEAR = 35;
        static final int ICON_HERO_CARD = 36;

        // Subpage 4: 备份、更新与诊断
        static final int ICON_UPDATE_CLOUD = 41;
        static final int ICON_DIAGNOSTIC_LOG = 42;
        static final int ICON_BACKUP_SAFE = 43;

        // Additional TV / Advanced Settings Icons
        static final int ICON_WALLPAPER = 51;
        static final int ICON_GRID_COLS = 52;
        static final int ICON_AUDIO_WAVE = 53;
        static final int ICON_ASPECT_RATIO = 54;
        static final int ICON_SPEED_GAUGE = 55;
        static final int ICON_REPEAT_LOOP = 56;

        private final MainActivity a;
        private final int kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        SettingIconView(MainActivity activity, int kind) {
            super(activity);
            this.a = activity;
            this.kind = kind;
        }

        static int kindForSetting(String key, String title) {
            String k = key == null ? "" : key;
            String t = title == null ? "" : title;
            if (k.contains("settings-appearance")) return ICON_APPEARANCE;
            if (k.contains("settings-playback")) return ICON_PLAYBACK;
            if (k.contains("settings-data")) return ICON_SOURCES;
            if (k.contains("settings-updates")) return ICON_UPDATE_CLOUD;
            if (k.contains("settings-cloud-sync") || t.contains("同步")) return ICON_NETDISK;
            if (k.contains("settings-maccms") || t.contains("MacCMS")) return ICON_LINK_CODE;
            if (k.contains("settings-accounts") || t.contains("网盘")) return ICON_NETDISK;
            if (k.contains("settings-live-import") || t.contains("直播")) return ICON_LIVE_TV;
            if (k.contains("settings-import") || t.contains("配置源")) return ICON_LINK_CODE;
            if (k.contains("settings-depots")
                    || k.contains(Prefs.TV_PLAYER_TOOLBAR_ORDER)
                    || t.contains("线路")
                    || t.contains("切换")
                    || t.contains("工具条")
                    || t.contains("按钮顺序")) return ICON_SWITCH_SOURCE;
            if (k.contains(Prefs.EXPERIMENTAL_CSP) || t.contains("扩展")) return ICON_PLUGIN_EXT;
            if (k.contains("settings-backup")
                    || k.contains("settings-restore")
                    || t.contains("备份")
                    || t.contains("还原")) return ICON_BACKUP_SAFE;
            if (k.contains("settings-logs") || t.contains("日志")) return ICON_DIAGNOSTIC_LOG;
            if (k.contains("clear-history") || t.contains("清除") || t.contains("清空"))
                return ICON_TRASH_CLEAR;
            if (k.contains("settings-history")
                    || k.contains("clear-images")
                    || k.contains("settings-reset")
                    || k.contains(Prefs.REPEAT_MODE)
                    || t.contains("循环")
                    || t.contains("历史")
                    || t.contains("恢复")) return ICON_REPEAT_LOOP;
            if (k.contains(Prefs.SHOW_HERO_BANNER)
                    || t.contains("推荐卡片")
                    || t.contains("首推")
                    || t.contains("巨幕")) return ICON_HERO_CARD;
            if (k.contains(Prefs.UI_SCALE_PERCENT) || t.contains("界面大小") || t.contains("缩放"))
                return ICON_UI_SCALE;
            if (k.contains(Prefs.NAV_SCALE_PERCENT) || t.contains("导航栏")) return ICON_NAV_FONT;
            if (k.contains(Prefs.HOME_COLUMNS) || t.contains("每行海报")) return ICON_GRID_COLS;
            if (k.contains("wallpaper")
                    || k.contains(Prefs.HOME_AMBIENT)
                    || t.contains("壁纸")
                    || t.contains("图片")
                    || t.contains("柔光")
                    || t.contains("压暗")) return ICON_WALLPAPER;
            if (k.contains(Prefs.REDUCED_TRANSPARENCY) || t.contains("透明")) return ICON_GLASS_BLUR;
            if (k.contains(Prefs.REDUCED)
                    || k.contains(Prefs.STARTUP_ANIMATION)
                    || t.contains("动画")
                    || t.contains("动态")) return ICON_MOTION_SPARK;
            if (k.contains(Prefs.VIDEO_OUTPUT)
                    || k.contains(Prefs.TUNNELED_PLAYBACK)
                    || t.contains("HDR")
                    || t.contains("画面输出")) return ICON_HDR_TUNNEL;
            if (k.contains(Prefs.PLAYER_ENGINE) || t.contains("播放器")) return ICON_ENGINE_CORE;
            if (k.contains(Prefs.DECODER_MODE) || k.contains("decoders") || t.contains("解码"))
                return ICON_DECODER_CHIP;
            if (k.contains(Prefs.SOFTWARE_AUDIO)
                    || k.contains(Prefs.PREFER_AAC)
                    || k.contains(Prefs.AUDIO_EFFECT)
                    || t.contains("音轨")
                    || t.contains("音效")
                    || t.contains("音频")) return ICON_AUDIO_WAVE;
            if (k.contains(Prefs.ASPECT)
                    || k.contains(Prefs.PICTURE_EFFECT)
                    || t.contains("画面比例")
                    || t.contains("色彩")) return ICON_ASPECT_RATIO;
            if (k.contains(Prefs.PLAY_SPEED)
                    || k.contains(Prefs.BUFFER_SECONDS)
                    || k.contains(Prefs.SEARCH_THREADS)
                    || k.contains(Prefs.SEARCH_TIMEOUT)
                    || t.contains("速度")
                    || t.contains("缓冲")) return ICON_SPEED_GAUGE;
            if (k.contains(Prefs.AUTO_NEXT) || t.contains("下一集")) return ICON_AUTO_NEXT;
            if (k.contains(Prefs.SKIP_INTRO) || k.contains(Prefs.SKIP_OUTRO) || t.contains("跳过片"))
                return ICON_SKIP_TIMELINE;
            if (k.contains(Prefs.SUBTITLE_SIZE)
                    || k.contains(Prefs.SUBTITLE_STYLE)
                    || k.contains(Prefs.DANMAKU_DEFAULT)
                    || t.contains("字幕")
                    || t.contains("弹幕")) return ICON_SUBTITLE;
            return ICON_SOURCES;
        }

        int iconKind() {
            return kind;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w / 2f, cy = h / 2f;
            int badgeBg;
            int strokeColor;
            switch (kind) {
                case ICON_SOURCES:
                case ICON_CLIPBOARD:
                case ICON_DECODER_CHIP:
                case ICON_GLASS_BLUR:
                    badgeBg = 0x2606b6d4;
                    strokeColor = 0xff22d3ee;
                    break;
                case ICON_NETDISK:
                case ICON_PLUGIN_EXT:
                case ICON_AUTO_NEXT:
                case ICON_REPEAT_LOOP:
                case ICON_HERO_CARD:
                    badgeBg = 0x2610b981;
                    strokeColor = 0xff34d399;
                    break;
                case ICON_PLAYBACK:
                case ICON_ENGINE_CORE:
                case ICON_SPEED_GAUGE:
                    badgeBg = 0x26f59e0b;
                    strokeColor = 0xfffbbf24;
                    break;
                case ICON_FOLDER_FILE:
                case ICON_SKIP_TIMELINE:
                    badgeBg = 0x26f97316;
                    strokeColor = 0xfffb923c;
                    break;
                case ICON_APPEARANCE:
                case ICON_HDR_TUNNEL:
                case ICON_UI_SCALE:
                case ICON_GRID_COLS:
                    badgeBg = 0x26a855f7;
                    strokeColor = 0xffc084fc;
                    break;
                case ICON_NAV_FONT:
                    badgeBg = 0x26ec4899;
                    strokeColor = 0xfff472b6;
                    break;
                case ICON_LIVE_TV:
                case ICON_AUDIO_WAVE:
                    badgeBg = 0x26f43f5e;
                    strokeColor = 0xfffb7185;
                    break;
                case ICON_TRASH_CLEAR:
                    badgeBg = 0x26ef4444;
                    strokeColor = 0xfff87171;
                    break;
                case ICON_MOTION_SPARK:
                    badgeBg = 0x26eab308;
                    strokeColor = 0xfffacc15;
                    break;
                case ICON_DIAGNOSTIC_LOG:
                case ICON_WALLPAPER:
                    badgeBg = 0x2614b8a6;
                    strokeColor = 0xff2dd4bf;
                    break;
                case ICON_SWITCH_SOURCE:
                case ICON_BACKUP_SAFE:
                    badgeBg = 0x266366f1;
                    strokeColor = 0xff818cf8;
                    break;
                case ICON_SUBTITLE:
                case ICON_ASPECT_RATIO:
                    badgeBg = 0x260ea5e9;
                    strokeColor = 0xff38bdf8;
                    break;
                case ICON_SYSTEM:
                case ICON_LINK_CODE:
                case ICON_UPDATE_CLOUD:
                default:
                    badgeBg = 0x263b82f6;
                    strokeColor = 0xff60a5fa;
                    break;
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(badgeBg);
            c.drawRoundRect(new RectF(0, 0, w, h), a.dp(10), a.dp(10), paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(strokeColor);
            paint.setStrokeWidth(a.dp(1.65f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);

            switch (kind) {
                case ICON_SOURCES:
                    {
                        // 3D stacked layers
                        Path top = new Path();
                        top.moveTo(cx, cy - a.dp(8f));
                        top.lineTo(cx + a.dp(8f), cy - a.dp(3.2f));
                        top.lineTo(cx, cy + a.dp(1.6f));
                        top.lineTo(cx - a.dp(8f), cy - a.dp(3.2f));
                        top.close();
                        c.drawPath(top, paint);
                        c.drawLine(cx - a.dp(8f), cy + a.dp(0.8f), cx, cy + a.dp(5.2f), paint);
                        c.drawLine(cx + a.dp(8f), cy + a.dp(0.8f), cx, cy + a.dp(5.2f), paint);
                        c.drawLine(cx - a.dp(8f), cy + a.dp(4.4f), cx, cy + a.dp(8.8f), paint);
                        c.drawLine(cx + a.dp(8f), cy + a.dp(4.4f), cx, cy + a.dp(8.8f), paint);
                        break;
                    }
                case ICON_NETDISK:
                    {
                        // Cloud drive with upward sync arrow
                        RectF base =
                                new RectF(
                                        cx - a.dp(8.2f),
                                        cy - a.dp(1.5f),
                                        cx + a.dp(8.2f),
                                        cy + a.dp(6.8f));
                        c.drawRoundRect(base, a.dp(4.2f), a.dp(4.2f), paint);
                        c.drawArc(
                                new RectF(
                                        cx - a.dp(5.2f),
                                        cy - a.dp(7.5f),
                                        cx + a.dp(5.2f),
                                        cy + a.dp(2.5f)),
                                185,
                                170,
                                false,
                                paint);
                        c.drawLine(cx, cy + a.dp(4.2f), cx, cy - a.dp(1.2f), paint);
                        c.drawLine(cx - a.dp(2.3f), cy + a.dp(1f), cx, cy - a.dp(1.4f), paint);
                        c.drawLine(cx + a.dp(2.3f), cy + a.dp(1f), cx, cy - a.dp(1.4f), paint);
                        break;
                    }
                case ICON_PLAYBACK:
                    {
                        // Cinema play screen
                        RectF scr =
                                new RectF(
                                        cx - a.dp(8.5f),
                                        cy - a.dp(6.5f),
                                        cx + a.dp(8.5f),
                                        cy + a.dp(6.5f));
                        c.drawRoundRect(scr, a.dp(2.8f), a.dp(2.8f), paint);
                        paint.setStyle(Paint.Style.FILL);
                        Path tri = new Path();
                        tri.moveTo(cx - a.dp(2.2f), cy - a.dp(3.2f));
                        tri.lineTo(cx + a.dp(3.4f), cy);
                        tri.lineTo(cx - a.dp(2.2f), cy + a.dp(3.2f));
                        tri.close();
                        c.drawPath(tri, paint);
                        break;
                    }
                case ICON_APPEARANCE:
                    {
                        // Dual tuning sliders
                        float x1 = cx - a.dp(8f), x2 = cx + a.dp(8f);
                        c.drawLine(x1, cy - a.dp(4.5f), x2, cy - a.dp(4.5f), paint);
                        c.drawLine(x1, cy + a.dp(4.5f), x2, cy + a.dp(4.5f), paint);
                        paint.setStyle(Paint.Style.FILL);
                        c.drawCircle(cx - a.dp(2.8f), cy - a.dp(4.5f), a.dp(2.4f), paint);
                        c.drawCircle(cx + a.dp(2.8f), cy + a.dp(4.5f), a.dp(2.4f), paint);
                        break;
                    }
                case ICON_CLIPBOARD:
                    {
                        // Clipboard with top clip & lines
                        RectF board =
                                new RectF(
                                        cx - a.dp(6.8f),
                                        cy - a.dp(6.2f),
                                        cx + a.dp(6.8f),
                                        cy + a.dp(8.2f));
                        c.drawRoundRect(board, a.dp(2.2f), a.dp(2.2f), paint);
                        RectF clip =
                                new RectF(
                                        cx - a.dp(3.2f),
                                        cy - a.dp(8.4f),
                                        cx + a.dp(3.2f),
                                        cy - a.dp(4.8f));
                        paint.setStyle(Paint.Style.FILL);
                        c.drawRoundRect(clip, a.dp(1.4f), a.dp(1.4f), paint);
                        paint.setStyle(Paint.Style.STROKE);
                        c.drawLine(
                                cx - a.dp(3.6f),
                                cy - a.dp(0.8f),
                                cx + a.dp(3.6f),
                                cy - a.dp(0.8f),
                                paint);
                        c.drawLine(
                                cx - a.dp(3.6f),
                                cy + a.dp(3.4f),
                                cx + a.dp(2.2f),
                                cy + a.dp(3.4f),
                                paint);
                        break;
                    }
                case ICON_LINK_CODE:
                    {
                        // Code brackets </>
                        c.drawLine(cx - a.dp(3.8f), cy - a.dp(4.5f), cx - a.dp(8.2f), cy, paint);
                        c.drawLine(cx - a.dp(8.2f), cy, cx - a.dp(3.8f), cy + a.dp(4.5f), paint);
                        c.drawLine(cx + a.dp(3.8f), cy - a.dp(4.5f), cx + a.dp(8.2f), cy, paint);
                        c.drawLine(cx + a.dp(8.2f), cy, cx + a.dp(3.8f), cy + a.dp(4.5f), paint);
                        c.drawLine(
                                cx + a.dp(1.8f),
                                cy - a.dp(6.2f),
                                cx - a.dp(1.8f),
                                cy + a.dp(6.2f),
                                paint);
                        break;
                    }
                case ICON_FOLDER_FILE:
                    {
                        // Folder with top tab
                        Path folder = new Path();
                        folder.moveTo(cx - a.dp(8.2f), cy - a.dp(6.8f));
                        folder.lineTo(cx - a.dp(2.2f), cy - a.dp(6.8f));
                        folder.lineTo(cx + a.dp(0.2f), cy - a.dp(4.2f));
                        folder.lineTo(cx + a.dp(8.2f), cy - a.dp(4.2f));
                        folder.lineTo(cx + a.dp(8.2f), cy + a.dp(7.2f));
                        folder.lineTo(cx - a.dp(8.2f), cy + a.dp(7.2f));
                        folder.close();
                        c.drawPath(folder, paint);
                        c.drawLine(
                                cx - a.dp(8f),
                                cy - a.dp(0.8f),
                                cx + a.dp(8f),
                                cy - a.dp(0.8f),
                                paint);
                        break;
                    }
                case ICON_LIVE_TV:
                    {
                        // TV monitor with dual antenna rabbit ears & live dot
                        RectF tv =
                                new RectF(
                                        cx - a.dp(8f),
                                        cy - a.dp(3.8f),
                                        cx + a.dp(8f),
                                        cy + a.dp(7.5f));
                        c.drawRoundRect(tv, a.dp(2.4f), a.dp(2.4f), paint);
                        c.drawLine(cx - a.dp(4.5f), cy - a.dp(8.5f), cx, cy - a.dp(3.8f), paint);
                        c.drawLine(cx + a.dp(4.5f), cy - a.dp(8.5f), cx, cy - a.dp(3.8f), paint);
                        paint.setStyle(Paint.Style.FILL);
                        c.drawCircle(cx, cy + a.dp(1.8f), a.dp(2f), paint);
                        break;
                    }
                case ICON_SWITCH_SOURCE:
                    {
                        // Two opposite horizontal swap arrows
                        float lx = cx - a.dp(7.5f), rx = cx + a.dp(7.5f);
                        float ty = cy - a.dp(3.5f), by = cy + a.dp(3.5f);
                        c.drawLine(lx, ty, rx, ty, paint);
                        c.drawLine(rx - a.dp(3f), ty - a.dp(2.6f), rx, ty, paint);
                        c.drawLine(rx - a.dp(3f), ty + a.dp(2.6f), rx, ty, paint);
                        c.drawLine(rx, by, lx, by, paint);
                        c.drawLine(lx + a.dp(3f), by - a.dp(2.6f), lx, by, paint);
                        c.drawLine(lx + a.dp(3f), by + a.dp(2.6f), lx, by, paint);
                        break;
                    }
                case ICON_PLUGIN_EXT:
                    {
                        // 2x2 modular plugin grid with popped top-right module
                        float s = a.dp(5.6f), g = a.dp(1.4f);
                        c.drawRoundRect(
                                new RectF(cx - g - s, cy - g - s, cx - g, cy - g),
                                a.dp(1.5f),
                                a.dp(1.5f),
                                paint);
                        c.drawRoundRect(
                                new RectF(cx - g - s, cy + g, cx - g, cy + g + s),
                                a.dp(1.5f),
                                a.dp(1.5f),
                                paint);
                        c.drawRoundRect(
                                new RectF(cx + g, cy + g, cx + g + s, cy + g + s),
                                a.dp(1.5f),
                                a.dp(1.5f),
                                paint);
                        paint.setStyle(Paint.Style.FILL);
                        c.drawRoundRect(
                                new RectF(
                                        cx + g + a.dp(0.8f),
                                        cy - g - s - a.dp(0.8f),
                                        cx + g + s + a.dp(0.8f),
                                        cy - g - a.dp(0.8f)),
                                a.dp(1.5f),
                                a.dp(1.5f),
                                paint);
                        break;
                    }
                case ICON_ENGINE_CORE:
                    {
                        // Play circle core
                        c.drawCircle(cx, cy, a.dp(8.5f), paint);
                        paint.setStyle(Paint.Style.FILL);
                        Path tri = new Path();
                        tri.moveTo(cx - a.dp(2.2f), cy - a.dp(3.4f));
                        tri.lineTo(cx + a.dp(3.6f), cy);
                        tri.lineTo(cx - a.dp(2.2f), cy + a.dp(3.4f));
                        tri.close();
                        c.drawPath(tri, paint);
                        break;
                    }
                case ICON_DECODER_CHIP:
                    {
                        // Hardware CPU/GPU decoder chip with pins
                        RectF chip =
                                new RectF(
                                        cx - a.dp(5.5f),
                                        cy - a.dp(5.5f),
                                        cx + a.dp(5.5f),
                                        cy + a.dp(5.5f));
                        c.drawRoundRect(chip, a.dp(1.8f), a.dp(1.8f), paint);
                        float p = a.dp(2.4f), in = a.dp(5.5f), out = a.dp(8.5f);
                        c.drawLine(cx - p, cy - out, cx - p, cy - in, paint);
                        c.drawLine(cx + p, cy - out, cx + p, cy - in, paint);
                        c.drawLine(cx - p, cy + in, cx - p, cy + out, paint);
                        c.drawLine(cx + p, cy + in, cx + p, cy + out, paint);
                        c.drawLine(cx - out, cy - p, cx - in, cy - p, paint);
                        c.drawLine(cx - out, cy + p, cx - in, cy + p, paint);
                        c.drawLine(cx + in, cy - p, cx + out, cy - p, paint);
                        c.drawLine(cx + in, cy + p, cx + out, cy + p, paint);
                        paint.setStyle(Paint.Style.FILL);
                        c.drawRoundRect(
                                new RectF(
                                        cx - a.dp(2.2f),
                                        cy - a.dp(2.2f),
                                        cx + a.dp(2.2f),
                                        cy + a.dp(2.2f)),
                                a.dp(0.8f),
                                a.dp(0.8f),
                                paint);
                        break;
                    }
                case ICON_HDR_TUNNEL:
                    {
                        // HDR display with sun & rays
                        RectF scr =
                                new RectF(
                                        cx - a.dp(8.5f),
                                        cy - a.dp(6.5f),
                                        cx + a.dp(8.5f),
                                        cy + a.dp(6.5f));
                        c.drawRoundRect(scr, a.dp(2.5f), a.dp(2.5f), paint);
                        c.drawCircle(cx, cy, a.dp(2.4f), paint);
                        c.drawLine(cx, cy - a.dp(4.6f), cx, cy - a.dp(3.8f), paint);
                        c.drawLine(cx, cy + a.dp(3.8f), cx, cy + a.dp(4.6f), paint);
                        c.drawLine(cx - a.dp(4.8f), cy, cx - a.dp(3.8f), cy, paint);
                        c.drawLine(cx + a.dp(3.8f), cy, cx + a.dp(4.8f), cy, paint);
                        break;
                    }
                case ICON_AUTO_NEXT:
                    {
                        // Fast-forward double-triangle + vertical bar (⏭)
                        paint.setStyle(Paint.Style.FILL);
                        Path t1 = new Path();
                        t1.moveTo(cx - a.dp(7.5f), cy - a.dp(4.5f));
                        t1.lineTo(cx - a.dp(1.2f), cy);
                        t1.lineTo(cx - a.dp(7.5f), cy + a.dp(4.5f));
                        t1.close();
                        c.drawPath(t1, paint);
                        Path t2 = new Path();
                        t2.moveTo(cx - a.dp(1.2f), cy - a.dp(4.5f));
                        t2.lineTo(cx + a.dp(5.2f), cy);
                        t2.lineTo(cx - a.dp(1.2f), cy + a.dp(4.5f));
                        t2.close();
                        c.drawPath(t2, paint);
                        paint.setStyle(Paint.Style.STROKE);
                        c.drawLine(
                                cx + a.dp(6.8f),
                                cy - a.dp(4.5f),
                                cx + a.dp(6.8f),
                                cy + a.dp(4.5f),
                                paint);
                        break;
                    }
                case ICON_SKIP_TIMELINE:
                    {
                        // Timeline bar with curved skip-over arc arrow
                        c.drawLine(
                                cx - a.dp(8f), cy + a.dp(5f), cx + a.dp(8f), cy + a.dp(5f), paint);
                        c.drawLine(
                                cx - a.dp(5f),
                                cy + a.dp(2.5f),
                                cx - a.dp(5f),
                                cy + a.dp(7.2f),
                                paint);
                        c.drawLine(
                                cx + a.dp(5f),
                                cy + a.dp(2.5f),
                                cx + a.dp(5f),
                                cy + a.dp(7.2f),
                                paint);
                        c.drawArc(
                                new RectF(
                                        cx - a.dp(6.5f),
                                        cy - a.dp(6.5f),
                                        cx + a.dp(6.5f),
                                        cy + a.dp(3.5f)),
                                195,
                                150,
                                false,
                                paint);
                        c.drawLine(
                                cx + a.dp(3.6f),
                                cy - a.dp(3.2f),
                                cx + a.dp(6.5f),
                                cy - a.dp(1f),
                                paint);
                        c.drawLine(
                                cx + a.dp(3.2f),
                                cy - a.dp(0.4f),
                                cx + a.dp(6.5f),
                                cy - a.dp(1f),
                                paint);
                        break;
                    }
                case ICON_SUBTITLE:
                    {
                        // Subtitle caption frame with bottom caption bars
                        RectF box =
                                new RectF(
                                        cx - a.dp(8.5f),
                                        cy - a.dp(6.5f),
                                        cx + a.dp(8.5f),
                                        cy + a.dp(6.5f));
                        c.drawRoundRect(box, a.dp(2.5f), a.dp(2.5f), paint);
                        c.drawLine(
                                cx - a.dp(5.2f),
                                cy + a.dp(0.5f),
                                cx + a.dp(5.2f),
                                cy + a.dp(0.5f),
                                paint);
                        c.drawLine(
                                cx - a.dp(3.6f),
                                cy + a.dp(3.5f),
                                cx + a.dp(3.6f),
                                cy + a.dp(3.5f),
                                paint);
                        break;
                    }
                case ICON_HERO_CARD:
                    {
                        // Featured showcase card with left poster thumbnail & right title lines
                        RectF card =
                                new RectF(
                                        cx - a.dp(8.5f),
                                        cy - a.dp(6.5f),
                                        cx + a.dp(8.5f),
                                        cy + a.dp(6.5f));
                        c.drawRoundRect(card, a.dp(2.4f), a.dp(2.4f), paint);
                        paint.setStyle(Paint.Style.FILL);
                        c.drawRoundRect(
                                new RectF(
                                        cx - a.dp(6f),
                                        cy - a.dp(4f),
                                        cx - a.dp(1.2f),
                                        cy + a.dp(4f)),
                                a.dp(1.2f),
                                a.dp(1.2f),
                                paint);
                        paint.setStyle(Paint.Style.STROKE);
                        c.drawLine(
                                cx + a.dp(1.2f),
                                cy - a.dp(2.2f),
                                cx + a.dp(5.8f),
                                cy - a.dp(2.2f),
                                paint);
                        c.drawLine(
                                cx + a.dp(1.2f),
                                cy + a.dp(1.8f),
                                cx + a.dp(4.4f),
                                cy + a.dp(1.8f),
                                paint);
                        break;
                    }
                case ICON_UI_SCALE:
                    {
                        // Four outward expansion corners
                        float d = a.dp(7.5f), s = a.dp(3.4f);
                        c.drawLine(cx - d, cy - d, cx - d + s, cy - d, paint);
                        c.drawLine(cx - d, cy - d, cx - d, cy - d + s, paint);
                        c.drawLine(cx + d, cy - d, cx + d - s, cy - d, paint);
                        c.drawLine(cx + d, cy - d, cx + d, cy - d + s, paint);
                        c.drawLine(cx - d, cy + d, cx - d + s, cy + d, paint);
                        c.drawLine(cx - d, cy + d, cx - d, cy + d - s, paint);
                        c.drawLine(cx + d, cy + d, cx + d - s, cy + d, paint);
                        c.drawLine(cx + d, cy + d, cx + d, cy + d - s, paint);
                        c.drawLine(
                                cx - a.dp(3f),
                                cy - a.dp(3f),
                                cx - d + a.dp(0.6f),
                                cy - d + a.dp(0.6f),
                                paint);
                        c.drawLine(
                                cx + a.dp(3f),
                                cy + a.dp(3f),
                                cx + d - a.dp(0.6f),
                                cy + d - a.dp(0.6f),
                                paint);
                        break;
                    }
                case ICON_NAV_FONT:
                    {
                        // Typography 'A' + nav pill bar
                        c.drawLine(
                                cx - a.dp(3.5f),
                                cy - a.dp(6.5f),
                                cx - a.dp(7.2f),
                                cy + a.dp(3f),
                                paint);
                        c.drawLine(
                                cx - a.dp(3.5f),
                                cy - a.dp(6.5f),
                                cx + a.dp(0.2f),
                                cy + a.dp(3f),
                                paint);
                        c.drawLine(
                                cx - a.dp(6f),
                                cy - a.dp(0.2f),
                                cx - a.dp(1f),
                                cy - a.dp(0.2f),
                                paint);
                        c.drawCircle(cx + a.dp(4.8f), cy + a.dp(0.2f), a.dp(2.6f), paint);
                        c.drawLine(
                                cx + a.dp(7.4f),
                                cy - a.dp(2.4f),
                                cx + a.dp(7.4f),
                                cy + a.dp(3f),
                                paint);
                        c.drawLine(
                                cx - a.dp(7.5f),
                                cy + a.dp(7f),
                                cx + a.dp(7.5f),
                                cy + a.dp(7f),
                                paint);
                        break;
                    }
                case ICON_GLASS_BLUR:
                    {
                        // Overlapping translucent glass circles
                        c.drawCircle(cx - a.dp(2.6f), cy - a.dp(2.2f), a.dp(5.4f), paint);
                        paint.setAlpha(110);
                        paint.setStyle(Paint.Style.FILL);
                        c.drawCircle(cx + a.dp(2.8f), cy + a.dp(2.4f), a.dp(5.4f), paint);
                        paint.setAlpha(255);
                        paint.setStyle(Paint.Style.STROKE);
                        c.drawCircle(cx + a.dp(2.8f), cy + a.dp(2.4f), a.dp(5.4f), paint);
                        break;
                    }
                case ICON_MOTION_SPARK:
                    {
                        // Lightning flash / dynamic animation
                        Path bolt = new Path();
                        bolt.moveTo(cx + a.dp(1.2f), cy - a.dp(8.2f));
                        bolt.lineTo(cx - a.dp(5.2f), cy + a.dp(0.6f));
                        bolt.lineTo(cx + a.dp(0.2f), cy + a.dp(0.6f));
                        bolt.lineTo(cx - a.dp(1.2f), cy + a.dp(8.2f));
                        bolt.lineTo(cx + a.dp(5.2f), cy - a.dp(0.6f));
                        bolt.lineTo(cx - a.dp(0.2f), cy - a.dp(0.6f));
                        bolt.close();
                        c.drawPath(bolt, paint);
                        break;
                    }
                case ICON_TRASH_CLEAR:
                    {
                        // Trash can
                        c.drawLine(
                                cx - a.dp(7.2f),
                                cy - a.dp(5.2f),
                                cx + a.dp(7.2f),
                                cy - a.dp(5.2f),
                                paint);
                        c.drawLine(
                                cx - a.dp(2.4f),
                                cy - a.dp(7.5f),
                                cx + a.dp(2.4f),
                                cy - a.dp(7.5f),
                                paint);
                        RectF bin =
                                new RectF(
                                        cx - a.dp(5.2f),
                                        cy - a.dp(5.2f),
                                        cx + a.dp(5.2f),
                                        cy + a.dp(7.8f));
                        c.drawRoundRect(bin, a.dp(1.8f), a.dp(1.8f), paint);
                        c.drawLine(
                                cx - a.dp(1.8f),
                                cy - a.dp(1.8f),
                                cx - a.dp(1.8f),
                                cy + a.dp(4.5f),
                                paint);
                        c.drawLine(
                                cx + a.dp(1.8f),
                                cy - a.dp(1.8f),
                                cx + a.dp(1.8f),
                                cy + a.dp(4.5f),
                                paint);
                        break;
                    }
                case ICON_DIAGNOSTIC_LOG:
                    {
                        // Diagnostic pulse monitor
                        RectF box =
                                new RectF(
                                        cx - a.dp(8.5f),
                                        cy - a.dp(6.8f),
                                        cx + a.dp(8.5f),
                                        cy + a.dp(6.8f));
                        c.drawRoundRect(box, a.dp(2.4f), a.dp(2.4f), paint);
                        Path pulse = new Path();
                        pulse.moveTo(cx - a.dp(5.8f), cy + a.dp(0.5f));
                        pulse.lineTo(cx - a.dp(2.6f), cy + a.dp(0.5f));
                        pulse.lineTo(cx - a.dp(1f), cy - a.dp(3.8f));
                        pulse.lineTo(cx + a.dp(1.2f), cy + a.dp(3.8f));
                        pulse.lineTo(cx + a.dp(2.8f), cy + a.dp(0.5f));
                        pulse.lineTo(cx + a.dp(5.8f), cy + a.dp(0.5f));
                        c.drawPath(pulse, paint);
                        break;
                    }
                case ICON_BACKUP_SAFE:
                    {
                        // Archive / backup box
                        RectF lid =
                                new RectF(
                                        cx - a.dp(8.2f),
                                        cy - a.dp(6.5f),
                                        cx + a.dp(8.2f),
                                        cy - a.dp(2.2f));
                        c.drawRoundRect(lid, a.dp(1.5f), a.dp(1.5f), paint);
                        RectF body =
                                new RectF(
                                        cx - a.dp(7f),
                                        cy - a.dp(2.2f),
                                        cx + a.dp(7f),
                                        cy + a.dp(7.5f));
                        c.drawRoundRect(body, a.dp(2f), a.dp(2f), paint);
                        c.drawLine(
                                cx - a.dp(2.4f),
                                cy + a.dp(1.8f),
                                cx + a.dp(2.4f),
                                cy + a.dp(1.8f),
                                paint);
                        break;
                    }
                case ICON_WALLPAPER:
                    {
                        // Landscape image frame with sun & mountains
                        RectF frame =
                                new RectF(
                                        cx - a.dp(8.5f),
                                        cy - a.dp(6.5f),
                                        cx + a.dp(8.5f),
                                        cy + a.dp(6.5f));
                        c.drawRoundRect(frame, a.dp(2.4f), a.dp(2.4f), paint);
                        paint.setStyle(Paint.Style.FILL);
                        c.drawCircle(cx - a.dp(3.8f), cy - a.dp(2.2f), a.dp(1.6f), paint);
                        paint.setStyle(Paint.Style.STROKE);
                        Path mtn = new Path();
                        mtn.moveTo(cx - a.dp(6.5f), cy + a.dp(5.2f));
                        mtn.lineTo(cx - a.dp(1.5f), cy + a.dp(0.2f));
                        mtn.lineTo(cx + a.dp(1.8f), cy + a.dp(3.2f));
                        mtn.lineTo(cx + a.dp(4.2f), cy + a.dp(1f));
                        mtn.lineTo(cx + a.dp(6.8f), cy + a.dp(5.2f));
                        c.drawPath(mtn, paint);
                        break;
                    }
                case ICON_GRID_COLS:
                    {
                        // 2x2 poster grid
                        float s = a.dp(5.8f), g = a.dp(1.4f);
                        c.drawRoundRect(
                                new RectF(cx - g - s, cy - g - s, cx - g, cy - g),
                                a.dp(1.4f),
                                a.dp(1.4f),
                                paint);
                        c.drawRoundRect(
                                new RectF(cx + g, cy - g - s, cx + g + s, cy - g),
                                a.dp(1.4f),
                                a.dp(1.4f),
                                paint);
                        c.drawRoundRect(
                                new RectF(cx - g - s, cy + g, cx - g, cy + g + s),
                                a.dp(1.4f),
                                a.dp(1.4f),
                                paint);
                        c.drawRoundRect(
                                new RectF(cx + g, cy + g, cx + g + s, cy + g + s),
                                a.dp(1.4f),
                                a.dp(1.4f),
                                paint);
                        break;
                    }
                case ICON_AUDIO_WAVE:
                    {
                        // Equalizer sound wave bars
                        c.drawLine(
                                cx - a.dp(6.8f),
                                cy - a.dp(3f),
                                cx - a.dp(6.8f),
                                cy + a.dp(3f),
                                paint);
                        c.drawLine(
                                cx - a.dp(3.4f),
                                cy - a.dp(7f),
                                cx - a.dp(3.4f),
                                cy + a.dp(7f),
                                paint);
                        c.drawLine(cx, cy - a.dp(4.5f), cx, cy + a.dp(4.5f), paint);
                        c.drawLine(
                                cx + a.dp(3.4f),
                                cy - a.dp(8f),
                                cx + a.dp(3.4f),
                                cy + a.dp(8f),
                                paint);
                        c.drawLine(
                                cx + a.dp(6.8f),
                                cy - a.dp(3.5f),
                                cx + a.dp(6.8f),
                                cy + a.dp(3.5f),
                                paint);
                        break;
                    }
                case ICON_ASPECT_RATIO:
                    {
                        // 16:9 frame with inner corner brackets
                        RectF frame =
                                new RectF(
                                        cx - a.dp(8.8f),
                                        cy - a.dp(6f),
                                        cx + a.dp(8.8f),
                                        cy + a.dp(6f));
                        c.drawRoundRect(frame, a.dp(2.2f), a.dp(2.2f), paint);
                        c.drawLine(
                                cx - a.dp(5.8f),
                                cy - a.dp(3.2f),
                                cx - a.dp(2.8f),
                                cy - a.dp(3.2f),
                                paint);
                        c.drawLine(
                                cx - a.dp(5.8f),
                                cy - a.dp(3.2f),
                                cx - a.dp(5.8f),
                                cy - a.dp(0.4f),
                                paint);
                        c.drawLine(
                                cx + a.dp(5.8f),
                                cy + a.dp(3.2f),
                                cx + a.dp(2.8f),
                                cy + a.dp(3.2f),
                                paint);
                        c.drawLine(
                                cx + a.dp(5.8f),
                                cy + a.dp(3.2f),
                                cx + a.dp(5.8f),
                                cy + a.dp(0.4f),
                                paint);
                        break;
                    }
                case ICON_SPEED_GAUGE:
                    {
                        // Speedometer gauge
                        c.drawArc(
                                new RectF(
                                        cx - a.dp(8f),
                                        cy - a.dp(6.5f),
                                        cx + a.dp(8f),
                                        cy + a.dp(9.5f)),
                                155,
                                230,
                                false,
                                paint);
                        c.drawLine(cx, cy + a.dp(2f), cx + a.dp(4.2f), cy - a.dp(3.2f), paint);
                        paint.setStyle(Paint.Style.FILL);
                        c.drawCircle(cx, cy + a.dp(2f), a.dp(1.6f), paint);
                        break;
                    }
                case ICON_REPEAT_LOOP:
                    {
                        // Circular history / repeat arrow
                        c.drawArc(
                                new RectF(
                                        cx - a.dp(7.5f),
                                        cy - a.dp(7.5f),
                                        cx + a.dp(7.5f),
                                        cy + a.dp(7.5f)),
                                -45,
                                290,
                                false,
                                paint);
                        c.drawLine(
                                cx + a.dp(2.5f),
                                cy - a.dp(7.5f),
                                cx + a.dp(6f),
                                cy - a.dp(4.5f),
                                paint);
                        c.drawLine(
                                cx + a.dp(6.5f),
                                cy - a.dp(8.2f),
                                cx + a.dp(6f),
                                cy - a.dp(4.5f),
                                paint);
                        c.drawLine(cx, cy - a.dp(3.5f), cx, cy + a.dp(0.5f), paint);
                        c.drawLine(cx, cy + a.dp(0.5f), cx + a.dp(2.8f), cy + a.dp(2.2f), paint);
                        break;
                    }
                case ICON_SYSTEM:
                case ICON_UPDATE_CLOUD:
                default:
                    {
                        // Circular update ring + arrow
                        c.drawArc(
                                new RectF(a.dp(9.5f), a.dp(9.5f), w - a.dp(9.5f), h - a.dp(9.5f)),
                                -30,
                                300,
                                false,
                                paint);
                        c.drawLine(cx, a.dp(13f), cx, cy + a.dp(3.5f), paint);
                        c.drawLine(cx - a.dp(2.8f), cy + a.dp(0.8f), cx, cy + a.dp(3.6f), paint);
                        c.drawLine(cx + a.dp(2.8f), cy + a.dp(0.8f), cx, cy + a.dp(3.6f), paint);
                        break;
                    }
            }
        }
    }

    private void renderCenteredHint(LinearLayout parent, String message) {
        TextView t = a.text(message, 14, MainActivity.MUTED);
        t.setGravity(Gravity.CENTER);
        t.setPadding(a.dp(20), a.dp(48), a.dp(20), a.dp(48));
        parent.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    /**
     * Deep emerald-obsidian ambient canvas matching the iPhone `AppleAmbientBackground` preset.
     */
    private static final class AmbientCanvasView extends View {
        private final MainActivity a;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint wpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect srcRect = new Rect();
        private final Rect dstRect = new Rect();
        private Bitmap wallpaperBmp;
        private long wallpaperMtime = -1L;

        AmbientCanvasView(MainActivity activity) {
            super(activity);
            this.a = activity;
            reloadWallpaper();
        }

        void reloadWallpaper() {
            if (a == null || !a.prefs.getBoolean(Prefs.WALLPAPER_ENABLED, false)) {
                wallpaperBmp = null;
                wallpaperMtime = -1L;
                return;
            }
            File wpFile = new File(a.getFilesDir(), "wallpaper.jpg");
            if (!wpFile.exists()) {
                wallpaperBmp = null;
                wallpaperMtime = -1L;
                return;
            }
            long mtime = wpFile.lastModified();
            if (wallpaperBmp != null && !wallpaperBmp.isRecycled() && mtime == wallpaperMtime) {
                return;
            }
            try {
                Bitmap decoded = BitmapFactory.decodeFile(wpFile.getAbsolutePath());
                if (decoded != null) {
                    wallpaperBmp = decoded;
                    wallpaperMtime = mtime;
                }
            } catch (Throwable ignored) {
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            if (wallpaperBmp != null
                    && !wallpaperBmp.isRecycled()
                    && a != null
                    && a.prefs.getBoolean(Prefs.WALLPAPER_ENABLED, false)) {
                int bw = wallpaperBmp.getWidth();
                int bh = wallpaperBmp.getHeight();
                if (bw > 0 && bh > 0) {
                    float scale = Math.max((float) w / bw, (float) h / bh);
                    int cropW = Math.round(w / scale);
                    int cropH = Math.round(h / scale);
                    int sx = Math.max(0, (bw - cropW) / 2);
                    int sy = Math.max(0, (bh - cropH) / 2);
                    srcRect.set(sx, sy, Math.min(bw, sx + cropW), Math.min(bh, sy + cropH));
                    dstRect.set(0, 0, w, h);
                    canvas.drawBitmap(wallpaperBmp, srcRect, dstRect, wpPaint);
                    int dimPct =
                            Math.max(20, Math.min(90, a.prefs.getInt(Prefs.WALLPAPER_DIM, 60)));
                    int dimAlpha = Math.round(255f * (dimPct / 100f));
                    canvas.drawColor((dimAlpha << 24) | 0x00060a08);
                    return;
                }
            }

            paint.setShader(
                    new LinearGradient(
                            0,
                            0,
                            0,
                            h,
                            new int[] {0xff11241c, 0xff0b1612, 0xff060a08},
                            new float[] {0f, 0.52f, 1f},
                            Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);

            if (a == null || a.prefs.getBoolean(Prefs.HOME_AMBIENT, true)) {
                float radius = Math.max(w, h) * 0.65f;
                glowPaint.setShader(
                        new RadialGradient(
                                w * 0.5f,
                                h * 0.14f,
                                radius,
                                new int[] {0x38205c44, 0x14123628, 0x00070c0a},
                                new float[] {0f, 0.55f, 1f},
                                Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, glowPaint);
            }
        }
    }

    /** Soft top-edge gradient veil so scrolling content dissolves gently under the status bar. */
    private static final class TopEdgeFadeView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        TopEdgeFadeView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            paint.setShader(
                    new LinearGradient(
                            0,
                            0,
                            0,
                            h,
                            new int[] {0xd80d1c16, 0x780d1c16, 0x000d1c16},
                            new float[] {0f, 0.58f, 1f},
                            Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
        }
    }

    /** Soft bottom-edge vignette behind the floating Liquid Glass dock. */
    private static final class BottomEdgeFadeView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        BottomEdgeFadeView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            paint.setShader(
                    new LinearGradient(
                            0,
                            0,
                            0,
                            h,
                            new int[] {0x00060a08, 0x90060a08, 0xe6060a08},
                            new float[] {0f, 0.55f, 1f},
                            Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
        }
    }

    /**
     * Custom vector icons matching the iPhone Cupertino dock icons:
     *
     * <ul>
     *   <li>`kind == 0`: `play_rectangle_fill` / `play_rectangle` (`主页`)
     *   <li>`kind == 1`: `search` magnifying glass (`搜索`)
     *   <li>`kind == 2`: `dot_radiowaves_left_right` (`直播`)
     *   <li>`kind == 3`: `square_favorites_alt` (`片库`)
     *   <li>`kind == 4`: `gear_alt` (`设置`)
     * </ul>
     */
    static final class NavGlyph extends View {
        private final MainActivity a;
        private final int kind;
        private boolean selected;
        private int customTint = 0;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        NavGlyph(MainActivity activity, int kind) {
            super(activity);
            this.a = activity;
            this.kind = kind;
        }

        void setSelectedState(boolean value) {
            this.selected = value;
            invalidate();
        }

        void setIconTint(int color) {
            this.customTint = color;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            int color = customTint != 0 ? customTint : (selected ? 0xff0a84ff : 0xffe5e7eb);
            paint.setColor(color);
            paint.setStrokeWidth(a.dp(1.75f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);

            if (kind == 0) {
                // iPhone `play_rectangle` / `play_rectangle_fill`
                RectF rect = new RectF(a.dp(2.5f), a.dp(4f), w - a.dp(2.5f), h - a.dp(4f));
                if (selected) {
                    paint.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(rect, a.dp(4.5f), a.dp(4.5f), paint);
                    paint.setColor(0xff101820);
                } else {
                    paint.setStyle(Paint.Style.STROKE);
                    c.drawRoundRect(rect, a.dp(4.5f), a.dp(4.5f), paint);
                    paint.setStyle(Paint.Style.FILL);
                }
                Path tri = new Path();
                tri.moveTo(cx - a.dp(2.2f), cy - a.dp(3.2f));
                tri.lineTo(cx + a.dp(3.4f), cy);
                tri.lineTo(cx - a.dp(2.2f), cy + a.dp(3.2f));
                tri.close();
                c.drawPath(tri, paint);
            } else if (kind == 1) {
                // Search magnifying glass
                paint.setStyle(Paint.Style.STROKE);
                float r = a.dp(5.5f);
                c.drawCircle(cx - a.dp(1.2f), cy - a.dp(1.2f), r, paint);
                c.drawLine(cx + a.dp(2.8f), cy + a.dp(2.8f), w - a.dp(2.5f), h - a.dp(2.5f), paint);
            } else if (kind == 2) {
                // iPhone `dot_radiowaves_left_right` (`((•))`)
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(cx, cy, a.dp(2f), paint);
                paint.setStyle(Paint.Style.STROKE);
                float r1 = a.dp(5.2f);
                RectF inner = new RectF(cx - r1, cy - r1, cx + r1, cy + r1);
                c.drawArc(inner, -48, 96, false, paint);
                c.drawArc(inner, 132, 96, false, paint);
                float r2 = a.dp(8.6f);
                RectF outer = new RectF(cx - r2, cy - r2, cx + r2, cy + r2);
                c.drawArc(outer, -52, 104, false, paint);
                c.drawArc(outer, 128, 104, false, paint);
            } else if (kind == 3) {
                // iPhone `square_favorites_alt` (rounded square card with heart/lines)
                paint.setStyle(Paint.Style.STROKE);
                RectF box = new RectF(a.dp(3.5f), a.dp(3f), w - a.dp(3.5f), h - a.dp(3f));
                c.drawRoundRect(box, a.dp(4f), a.dp(4f), paint);
                c.drawLine(a.dp(6.8f), h - a.dp(6.5f), w - a.dp(6.8f), h - a.dp(6.5f), paint);
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(cx - a.dp(1.6f), cy - a.dp(2.2f), a.dp(1.6f), paint);
                c.drawCircle(cx + a.dp(1.6f), cy - a.dp(2.2f), a.dp(1.6f), paint);
                Path heartTip = new Path();
                heartTip.moveTo(cx - a.dp(3.1f), cy - a.dp(1.7f));
                heartTip.lineTo(cx + a.dp(3.1f), cy - a.dp(1.7f));
                heartTip.lineTo(cx, cy + a.dp(1.8f));
                heartTip.close();
                c.drawPath(heartTip, paint);
            } else {
                // iPhone `gear_alt` (gear with 8 teeth + center circle)
                paint.setStyle(Paint.Style.STROKE);
                c.drawCircle(cx, cy, a.dp(3.1f), paint);
                c.drawCircle(cx, cy, a.dp(6.2f), paint);
                for (int deg = 0; deg < 360; deg += 45) {
                    double rad = Math.toRadians(deg);
                    float x1 = cx + (float) Math.cos(rad) * a.dp(6.2f);
                    float y1 = cy + (float) Math.sin(rad) * a.dp(6.2f);
                    float x2 = cx + (float) Math.cos(rad) * a.dp(8.3f);
                    float y2 = cy + (float) Math.sin(rad) * a.dp(8.3f);
                    c.drawLine(x1, y1, x2, y2, paint);
                }
            }
        }
    }
}
