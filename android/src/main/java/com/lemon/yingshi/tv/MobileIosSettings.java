package com.lemon.yingshi.tv;

import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import com.pilipala.glass.GlassworkSurface;
import com.lemon.yingshi.tv.hud.PlayerHudPrefs;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Android Mobile 2-Level Liquid Glass Settings architecture aligned with iOS {@code IosSettingsPage}:
 * - Level 1: Full-screen "设置" page with version subtitle (5-tap PrivacySpace) and 6 {@code 36dp}
 *   Liquid Glass category capsules
 * - Level 2: Full-screen secondary settings page (never a popup dialog) with top {@code ‹} back
 *   navigation, grouped section cards, wrapping {@code SettingsChoices} pills, and live glass slider.
 */
final class MobileIosSettings {
    private static final int COLOR_PURPLE = 0xffbf5af2;
    private static final int COLOR_BLUE = 0xff0a84ff;
    private static final int COLOR_ORANGE = 0xffff9f0a;
    private static final int COLOR_GREEN = 0xff30d158;
    private static final int COLOR_TEAL = 0xff5ac8fa;
    private static final int COLOR_INDIGO = 0xff5e5ce6;
    private static final int COLOR_CORAL = 0xffff6b4a;

    private static final int ICON_SPARKLES = 1;
    private static final int ICON_GRID = 2;
    private static final int ICON_PLAY_CIRCLE = 3;
    private static final int ICON_LAYERS = 4;
    private static final int ICON_TRAY = 5;
    private static final int ICON_INFO = 6;
    private static final int ICON_WALLPAPER = 7;
    private static final int ICON_DROPLET = 8;
    private static final int ICON_POSTER = 9;
    private static final int ICON_HOME_MODULE = 10;
    private static final int ICON_DISPLAY = 11;
    private static final int ICON_SPEED = 12;
    private static final int ICON_SKIP = 13;
    private static final int ICON_CLOUD = 14;
    private static final int ICON_BACKUP = 15;
    private static final int ICON_BROOM = 16;

    /** Empty string = Level 1 root page; non-empty = active Level 2 category title. */
    private static String activeCategoryTitle = "";

    private MobileIosSettings() {}

    static boolean hasSubPage() {
        return activeCategoryTitle != null && !activeCategoryTitle.isEmpty();
    }

    static void resetToRoot() {
        activeCategoryTitle = "";
        MobileShell.settingsSubPage = 0;
    }

    static boolean navigateBack(MainActivity a) {
        if (!hasSubPage()) return false;
        resetToRoot();
        if (a != null) {
            if (a.current != null && a.current.mobileHome != null) {
                a.current.mobileHome.refreshSettingsPage(-1);
            } else {
                MobileShell.show(a);
            }
        }
        return true;
    }

    static final class PaneSpec {
        final String title;
        final String subtitle;
        final int iconKind;
        final int color;
        final List<PaneSpec> children = new ArrayList<>();
        final PaneBuilder builder;

        PaneSpec(String title, String subtitle, int iconKind, int color, PaneBuilder builder) {
            this.title = title;
            this.subtitle = subtitle;
            this.iconKind = iconKind;
            this.color = color;
            this.builder = builder;
        }

        PaneSpec addChild(PaneSpec child) {
            children.add(child);
            return this;
        }
    }

    interface PaneBuilder {
        void build(LinearLayout body, PageController ctl);
    }

    interface ChoiceAction {
        void onSelect(int index);
    }

    static final class PageController {
        final MainActivity a;
        final FrameLayout contentContainer;
        final Cms.Site currentSite;
        final MobileShell shell;
        ScrollView activeScroll;

        PageController(
                MainActivity a,
                FrameLayout contentContainer,
                Cms.Site currentSite,
                MobileShell shell) {
            this.a = a;
            this.contentContainer = contentContainer;
            this.currentSite = currentSite;
            this.shell = shell;
        }

        void openSubPage(PaneSpec pane) {
            activeCategoryTitle = pane.title;
            MobileShell.settingsSubPage = 1;
            renderInternal(a, contentContainer, currentSite, shell, 1, 0);
        }

        void backToRoot() {
            resetToRoot();
            renderInternal(a, contentContainer, currentSite, shell, -1, 0);
        }

        void rerenderInPlace() {
            final int savedScrollY = activeScroll != null ? activeScroll.getScrollY() : 0;
            if (shell != null) shell.applyAppearancePreferences();
            renderInternal(a, contentContainer, currentSite, shell, 0, savedScrollY);
        }
    }

    static void render(
            final MainActivity a,
            final FrameLayout contentContainer,
            final Cms.Site currentSite,
            final MobileShell shell) {
        render(a, contentContainer, currentSite, shell, 0);
    }

    static void render(
            final MainActivity a,
            final FrameLayout contentContainer,
            final Cms.Site currentSite,
            final MobileShell shell,
            final int slideDirection) {
        renderInternal(a, contentContainer, currentSite, shell, slideDirection, 0);
    }

    private static void renderInternal(
            final MainActivity a,
            final FrameLayout contentContainer,
            final Cms.Site currentSite,
            final MobileShell shell,
            final int slideDirection,
            final int restoreScrollY) {
        contentContainer.removeAllViews();

        final ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        int topInset = getStatusBarHeight(a);
        int bottomDockClearance = a.dp(116) + a.navigationBarHeight();
        sv.setPadding(a.dp(20), topInset + a.dp(14), a.dp(20), bottomDockClearance);
        contentContainer.addView(sv, new FrameLayout.LayoutParams(-1, -1));

        final LinearLayout rootCol = a.vertical();
        sv.addView(rootCol, new ScrollView.LayoutParams(-1, -2));

        final PageController ctl = new PageController(a, contentContainer, currentSite, shell);
        ctl.activeScroll = sv;

        List<PaneSpec> pages = buildPages(a, currentSite, shell);
        PaneSpec activePane = null;
        if (hasSubPage()) {
            for (PaneSpec p : pages) {
                if (p.title.equals(activeCategoryTitle)) {
                    activePane = p;
                    break;
                }
            }
            if (activePane == null) {
                resetToRoot();
            }
        }
        MobileShell.settingsSubPage = activePane != null ? 1 : 0;

        if (!a.isTvDevice() && activePane != null && "关于应用".equals(activePane.title)) {
            AuroraSurfaceView aurora = new AuroraSurfaceView(a);
            aurora.setReducedMotion(a.reduced);
            contentContainer.addView(aurora, 0, new FrameLayout.LayoutParams(-1, -1));
        }

        if (activePane == null) {
            // ==================== LEVEL 1: PRIMARY SETTINGS PAGE ====================
            TextView largeTitle = a.text("设置", 32f, 0xfff5f5f7);
            largeTitle.setTypeface(null, Typeface.BOLD);
            largeTitle.setLetterSpacing(-0.02f);
            rootCol.addView(largeTitle, new LinearLayout.LayoutParams(-1, -2));

            a.gap(rootCol, 6);

            String verText = "柠檬影视 · v" + UpdateManager.installedVersion(a);
            if (a.privateMode) verText += " · 隐私空间";
            TextView verLabel = a.text(verText, 13f, a.privateMode ? COLOR_GREEN : 0xffd1d1da);
            verLabel.setOnClickListener(v -> PrivacySpace.logoTap(a));
            rootCol.addView(verLabel, new LinearLayout.LayoutParams(-1, -2));

            a.gap(rootCol, 22);

            int widthPx = a.windowWidth();
            float density = a.getResources().getDisplayMetrics().density;
            boolean twoCols = (widthPx / Math.max(1f, density)) >= 620f;

            if (!twoCols) {
                for (int i = 0; i < pages.size(); i++) {
                    final PaneSpec pane = pages.get(i);
                    View cap = buildSettingsCapsule(a, pane, () -> ctl.openSubPage(pane));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.bottomMargin = a.dp(12);
                    rootCol.addView(cap, lp);
                }
            } else {
                for (int i = 0; i < pages.size(); i += 2) {
                    LinearLayout row = a.row();
                    row.setGravity(Gravity.TOP);
                    final PaneSpec leftPane = pages.get(i);
                    View leftCap =
                            buildSettingsCapsule(a, leftPane, () -> ctl.openSubPage(leftPane));
                    LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, -2, 1f);
                    leftLp.rightMargin = a.dp(7);
                    row.addView(leftCap, leftLp);

                    if (i + 1 < pages.size()) {
                        final PaneSpec rightPane = pages.get(i + 1);
                        View rightCap =
                                buildSettingsCapsule(
                                        a, rightPane, () -> ctl.openSubPage(rightPane));
                        LinearLayout.LayoutParams rightLp =
                                new LinearLayout.LayoutParams(0, -2, 1f);
                        rightLp.leftMargin = a.dp(7);
                        row.addView(rightCap, rightLp);
                    } else {
                        LinearLayout.LayoutParams emptyLp = new LinearLayout.LayoutParams(0, 1, 1f);
                        emptyLp.leftMargin = a.dp(7);
                        row.addView(new View(a), emptyLp);
                    }
                    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
                    rowLp.bottomMargin = a.dp(12);
                    rootCol.addView(row, rowLp);
                }
            }
        } else {
            // ==================== LEVEL 2: SECONDARY SETTINGS PAGE ====================
            LinearLayout topNav = a.row();
            topNav.setGravity(Gravity.CENTER_VERTICAL);
            topNav.setPadding(0, 0, 0, a.dp(12));

            TextView backBtn = a.text("‹", 22f, Color.WHITE);
            backBtn.setTag("settings-back");
            backBtn.setGravity(Gravity.CENTER);
            backBtn.setPadding(0, 0, a.dp(1), a.dp(2));
            GradientDrawable backCircle = new GradientDrawable();
            backCircle.setShape(GradientDrawable.OVAL);
            backCircle.setColor(0x24ffffff);
            backCircle.setStroke(Math.max(1, a.dp(1)), 0x34ffffff);
            backBtn.setBackground(backCircle);
            bindPressFeedback(backBtn);
            backBtn.setOnClickListener(v -> ctl.backToRoot());
            LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(a.dp(38), a.dp(38));
            backLp.rightMargin = a.dp(12);
            topNav.addView(backBtn, backLp);

            LinearLayout titleStack = a.vertical();
            TextView crumb = a.text("设置", 11.5f, 0x99ebebf5);
            crumb.setOnClickListener(v -> ctl.backToRoot());
            titleStack.addView(crumb);

            TextView subTitle = a.text(activePane.title, 24f, 0xfff5f5f7);
            subTitle.setTypeface(null, Typeface.BOLD);
            titleStack.addView(subTitle);
            topNav.addView(titleStack, new LinearLayout.LayoutParams(0, -2, 1f));
            rootCol.addView(topNav, new LinearLayout.LayoutParams(-1, -2));

            if (activePane.subtitle != null && !activePane.subtitle.isEmpty()) {
                TextView desc = a.text(activePane.subtitle, 13f, 0xffd1d1da);
                desc.setLineSpacing(a.dp(3), 1f);
                desc.setPadding(a.dp(2), 0, a.dp(2), a.dp(16));
                rootCol.addView(desc, new LinearLayout.LayoutParams(-1, -2));
            }

            if (!activePane.children.isEmpty()) {
                for (int i = 0; i < activePane.children.size(); i++) {
                    PaneSpec section = activePane.children.get(i);
                    addSubSectionCard(a, rootCol, section, ctl);
                }
            }
            if (activePane.builder != null) {
                activePane.builder.build(rootCol, ctl);
            }
        }

        if (restoreScrollY > 0) {
            sv.post(() -> sv.scrollTo(0, restoreScrollY));
        }
        if (slideDirection != 0 && !a.reduced) {
            rootCol.setTranslationX(slideDirection > 0 ? a.dp(26) : -a.dp(22));
            rootCol.setAlpha(0.35f);
            rootCol.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(170)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }
    }

    private static void addSubSectionCard(
            MainActivity a, LinearLayout parent, PaneSpec section, PageController ctl) {
        LinearLayout card = a.vertical();
        card.setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(10));
        int intensity = a.prefs.getInt(Prefs.MOBILE_GLASS_INTENSITY, 65);
        int fillAlpha = Math.round(0x12 + (intensity / 100f) * 0x14);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(a.dp(28));
        bg.setColor((fillAlpha << 24) | 0x00ffffff);
        bg.setStroke(Math.max(1, a.dp(1)), 0x22ffffff);
        card.setBackground(bg);

        LinearLayout secHeader = a.row();
        secHeader.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout badge = new FrameLayout(a);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor((section.color & 0x00ffffff) | 0x2e000000);
        badge.setBackground(circle);
        badge.addView(
                new CapsuleIconView(a, section.iconKind, section.color),
                new FrameLayout.LayoutParams(a.dp(18), a.dp(18), Gravity.CENTER));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(a.dp(32), a.dp(32));
        badgeLp.rightMargin = a.dp(10);
        secHeader.addView(badge, badgeLp);

        LinearLayout secTitles = a.vertical();
        TextView st = a.text(section.title, 16f, 0xfff5f5f7);
        st.setTypeface(null, Typeface.BOLD);
        secTitles.addView(st);
        if (section.subtitle != null && !section.subtitle.isEmpty()) {
            TextView ss = a.text(section.subtitle, 11.5f, 0xb8d1d1da);
            ss.setPadding(0, a.dp(2), 0, 0);
            secTitles.addView(ss);
        }
        secHeader.addView(secTitles, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(secHeader, new LinearLayout.LayoutParams(-1, -2));

        a.gap(card, 14);
        if (section.builder != null) {
            section.builder.build(card, ctl);
        }

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
        cardLp.bottomMargin = a.dp(14);
        parent.addView(card, cardLp);
    }

    private static List<PaneSpec> buildPages(
            final MainActivity a, final Cms.Site currentSite, final MobileShell shell) {
        // Align with TV Lomen settings: 资源 / 首页 / 播放 / 关于.
        List<PaneSpec> top = new ArrayList<>();

        PaneSpec resourcePane =
                new PaneSpec(
                        "资源管理",
                        "订阅远程资源清单并同步 MacCMS 站点",
                        ICON_LAYERS,
                        COLOR_GREEN,
                        (body, ctl) -> {
                            addActionCapsule(
                                    a,
                                    body,
                                    ICON_LAYERS,
                                    COLOR_GREEN,
                                    "订阅资源清单",
                                    MacCmsSettings.activeSummary(a),
                                    () -> MacCmsSettings.showCatalogDialog(a));
                            addActionCapsule(
                                    a,
                                    body,
                                    ICON_LAYERS,
                                    COLOR_BLUE,
                                    "立即刷新清单",
                                    MacCmsCatalog.summary(a),
                                    () ->
                                            MacCmsSettings.runRefreshWithProgress(
                                                    a,
                                                    () -> {
                                                        if (!a.isFinishing())
                                                            ctl.rerenderInPlace();
                                                    }));

                            java.util.List<MacCmsBridge.ServerEntry> servers =
                                    MacCmsBridge.loadServerEntries(a.prefs);
                            if (servers.isEmpty()) {
                                TextView tip =
                                        a.text(
                                                "订阅远程 JSON/TXT 清单后，将自动启用其中的 MacCMS 站点。",
                                                12.5f,
                                                0x8cebebf5);
                                tip.setPadding(a.dp(6), a.dp(8), a.dp(6), a.dp(4));
                                tip.setLineSpacing(a.dp(3), 1f);
                                body.addView(tip, new LinearLayout.LayoutParams(-1, -2));
                            } else {
                                for (int i = 0; i < servers.size(); i++) {
                                    final MacCmsBridge.ServerEntry entry = servers.get(i);
                                    boolean offline = entry.isOffline();
                                    boolean online = entry.isOnline();
                                    String detail =
                                            (online
                                                            ? "在线"
                                                            : (offline ? "不可用" : "来自清单"))
                                                    + " · "
                                                    + entry.url;
                                    int tint =
                                            online
                                                    ? COLOR_GREEN
                                                    : (offline ? COLOR_CORAL : COLOR_BLUE);
                                    addActionCapsule(
                                            a,
                                            body,
                                            ICON_DISPLAY,
                                            tint,
                                            entry.displayName(),
                                            detail,
                                            () -> a.toast("站点来自远程清单，请更新清单文件后刷新"));
                                }
                            }
                        });
        top.add(resourcePane);

        PaneSpec homePane =
                new PaneSpec(
                        "首页设置",
                        "分类、敏感词与本地缓存",
                        ICON_HOME_MODULE,
                        COLOR_BLUE,
                        (body, ctl) -> {
                            addActionCapsule(
                                    a,
                                    body,
                                    ICON_HOME_MODULE,
                                    COLOR_BLUE,
                                    "首页分类设置",
                                    "设置首页显示的分类、排序与二级类目开关",
                                    () -> new SettingsScreen(a).showHomeCategoryDialog());
                            String kw = PrivacyStore.globalKeywords(a);
                            addActionCapsule(
                                    a,
                                    body,
                                    ICON_DROPLET,
                                    COLOR_PURPLE,
                                    "敏感关键词过滤",
                                    kw.isEmpty()
                                            ? "对所有资源站生效；分类名含关键词则隐藏"
                                            : ("全局 · 已设置关键词"),
                                    () -> new SettingsScreen(a).showPrivacyKeywordsDialog());
                            addActionCapsule(
                                    a,
                                    body,
                                    ICON_BROOM,
                                    COLOR_ORANGE,
                                    "清除缓存数据",
                                    "重置首页分类显示与排序，并清理片单缓存",
                                    () ->
                                            new AppDialog.Builder(a)
                                                    .setTitle("清除缓存数据？")
                                                    .setMessage("将重置首页分类显示与排序设置，并清理本地片单缓存。")
                                                    .setNegativeButton("取消", null)
                                                    .setPositiveButton(
                                                            "清除",
                                                            (d, w) -> {
                                                                a.prefs
                                                                        .edit()
                                                                        .remove(Prefs.HOME_SECTIONS)
                                                                        .apply();
                                                                a.homeData.clear();
                                                                CategoryListCache.clearAll(
                                                                        a.getCacheDir());
                                                                try {
                                                                    File snapDir =
                                                                            new File(
                                                                                    a.getCacheDir(),
                                                                                    "home_snap_v1");
                                                                    File[] files =
                                                                            snapDir.listFiles();
                                                                    if (files != null)
                                                                        for (File f : files)
                                                                            f.delete();
                                                                } catch (Throwable ignored) {
                                                                }
                                                                a.toast("已重置首页分类设置");
                                                                ctl.rerenderInPlace();
                                                            })
                                                    .show());
                        });
        top.add(homePane);

        PaneSpec playbackPane =
                new PaneSpec(
                        "播放设置",
                        "续播、快进时长与缓存管理",
                        ICON_PLAY_CIRCLE,
                        COLOR_ORANGE,
                        (body, ctl) -> {
                            int seek = a.prefs.getInt(Prefs.SEEK_DURATION_SECONDS, 15);
                            final int[] seekVals = {15, 20, 25, 30, 35};
                            int seekIdx = 0;
                            for (int i = 0; i < seekVals.length; i++)
                                if (seekVals[i] == seek) seekIdx = i;
                            addChoices(
                                    a,
                                    body,
                                    "快进快退时长",
                                    new String[] {"15 秒", "20 秒", "25 秒", "30 秒", "35 秒"},
                                    seekIdx,
                                    idx -> {
                                        a.prefs
                                                .edit()
                                                .putInt(Prefs.SEEK_DURATION_SECONDS, seekVals[idx])
                                                .apply();
                                        ctl.rerenderInPlace();
                                    });

                            boolean remember =
                                    a.prefs.getBoolean(Prefs.REMEMBER_PLAYBACK_POSITION, true);
                            addChoices(
                                    a,
                                    body,
                                    "记忆续播功能",
                                    new String[] {"开启", "关闭"},
                                    remember ? 0 : 1,
                                    idx -> {
                                        a.prefs
                                                .edit()
                                                .putBoolean(
                                                        Prefs.REMEMBER_PLAYBACK_POSITION, idx == 0)
                                                .apply();
                                        ctl.rerenderInPlace();
                                    });

                            int cacheMb = a.prefs.getInt(Prefs.MEDIA_CACHE_MB, 256);
                            final int[] cacheVals = {0, 128, 256, 512, 1024};
                            int cacheIdx = 2;
                            for (int i = 0; i < cacheVals.length; i++)
                                if (cacheVals[i] == cacheMb) cacheIdx = i;
                            addChoices(
                                    a,
                                    body,
                                    "播放缓存",
                                    new String[] {
                                        "关闭", "128 MB", "256 MB（默认）", "512 MB", "1024 MB"
                                    },
                                    cacheIdx,
                                    idx -> {
                                        a.prefs
                                                .edit()
                                                .putInt(Prefs.MEDIA_CACHE_MB, cacheVals[idx])
                                                .apply();
                                        ctl.rerenderInPlace();
                                    });

                                addActionCapsule(
                                        a,
                                        body,
                        ICON_BROOM,
                        COLOR_ORANGE,
                                    "一键清除全部缓存",
                                    "清除播放、封面与首页数据缓存",
                                    () ->
                                            new AppDialog.Builder(a)
                                                    .setTitle("清除全部缓存？")
                                                    .setNegativeButton("取消", null)
                                                    .setPositiveButton(
                                                            "清除",
                                                            (d, w) -> {
                                                                a.cancelArtwork();
                                        a.images.evictAll();
                                        a.homeData.clear();
                                                                CategoryListCache.clearAll(
                                                                        a.getCacheDir());
                                                                try {
                                                                    File cache = a.getCacheDir();
                                                                    deleteDirContents(
                                                                            new File(cache, "posters"));
                                                                    deleteDirContents(
                                                                            new File(
                                                                                    cache,
                                                                                    "home_snap_v1"));
                                                                    deleteDirContents(
                                                                            new File(
                                                                                    cache,
                                                                                    CategoryListCache
                                                                                            .DIR));
                                                                    deleteDirContents(
                                                                            new File(cache, "media"));
                                                                } catch (Throwable ignored) {
                                                                }
                                                                a.toast("已清除全部缓存");
                                        ctl.rerenderInPlace();
                                                            })
                                                    .show());

                            addActionCapsule(
                                    a,
                                    body,
                                    ICON_SKIP,
                                    COLOR_CORAL,
                                    "清空最近播放记录",
                                    "清除所有最近播放记录，此操作不可恢复",
                                    () ->
                                            new AppDialog.Builder(a)
                                                    .setTitle("清空最近播放记录？")
                                                    .setNegativeButton("取消", null)
                                                    .setPositiveButton(
                                                            "清空",
                                                            (d, w) ->
                                                                    a.clearWatchHistory(
                                                                            () -> {
                                                                                a.toast(
                                                                                        "已清空最近播放记录");
                                                                                ctl.rerenderInPlace();
                                                                            }))
                                                    .show());
                        });
        top.add(playbackPane);

        PaneSpec aboutPane =
                new PaneSpec(
                        "关于应用",
                        "版本信息与更新",
                        ICON_INFO,
                        COLOR_INDIGO,
                        (body, ctl) -> {
                            LinearLayout brandCard = a.vertical();
                            brandCard.setGravity(Gravity.CENTER_HORIZONTAL);
                            brandCard.setPadding(a.dp(20), a.dp(22), a.dp(20), a.dp(20));
                            GradientDrawable cardBg = new GradientDrawable();
                            cardBg.setShape(GradientDrawable.RECTANGLE);
                            cardBg.setCornerRadius(a.dp(26));
                            cardBg.setColor(0x16ffffff);
                            cardBg.setStroke(Math.max(1, a.dp(1)), 0x22ffffff);
                            brandCard.setBackground(cardBg);

                            ImageView logo = new ImageView(a);
                            try {
                                logo.setImageResource(R.drawable.logo_mark);
                            } catch (Throwable ignored) {
                                logo.setImageResource(R.mipmap.ic_launcher);
                            }
                            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
                            brandCard.addView(
                                    logo, new LinearLayout.LayoutParams(a.dp(52), a.dp(52)));

                            a.gap(brandCard, 12);
                            TextView appName = a.text("柠檬影视", 22f, 0xfff5f5f7);
                            appName.setTypeface(null, Typeface.BOLD);
                            brandCard.addView(appName);

                            a.gap(brandCard, 4);
                            TextView ver =
                                    a.text(
                                            "当前版本 v" + UpdateManager.installedVersion(a),
                                            13f,
                                            0xffd1d1da);
                            brandCard.addView(ver);

                            LinearLayout.LayoutParams brandLp =
                                    new LinearLayout.LayoutParams(-1, -2);
                            brandLp.bottomMargin = a.dp(14);
                            body.addView(brandCard, brandLp);

                            addActionCapsule(
                                    a,
                                    body,
                                    ICON_INFO,
                                    COLOR_INDIGO,
                                    "检查软件更新",
                                    "在线检测新版本说明、校验签名并下载安装包",
                                    () ->
                                            a.open(
                                                    new MainActivity.Screen(
                                                            () -> new UpdateScreen(a).show()),
                                                    true));

                            addActionCapsule(
                                    a,
                                    body,
                                    ICON_BACKUP,
                                    COLOR_TEAL,
                                    "备份与恢复",
                                    "导出或还原配置、偏好与观看记录",
                                    () -> {
                                        new AppDialog.Builder(a)
                                                .setTitle("备份与恢复")
                                                .setItems(
                                                        new String[] {"导出备份", "从备份恢复"},
                                                        (d, which) -> {
                                                            if (which == 0)
                                                                new SettingsScreen(a)
                                                                        .pick(
                                                                                45,
                                                                                "application/json",
                                                                                true);
                                                            else
                                                                new SettingsScreen(a)
                                                                        .pick(46, "*/*", false);
                                                        })
                                                .setNegativeButton("关闭", null)
                                                .show();
                                    });

                            TextView legal =
                                    a.text(
                                            "柠檬影视仅为本地 MacCMS 客户端，内置不包含任何影视内容。请仅连接您自建或已获授权的站点。",
                                            12f,
                                            0x8cebebf5);
                            legal.setLineSpacing(a.dp(4), 1f);
                            legal.setPadding(a.dp(6), a.dp(10), a.dp(6), a.dp(4));
                            body.addView(legal, new LinearLayout.LayoutParams(-1, -2));
                        });
        top.add(aboutPane);

        return top;
    }

    /**
     * 1:1 {@code SettingsCapsule} from {@code ios_settings.dart}:
     * 36dp stadium radius, 18dp H / 14dp V padding, 38x38dp 18%-alpha circular badge + 21dp glyph,
     * 17sp w700 title + 12sp subtitle, right '›'.
     */
    private static View buildSettingsCapsule(MainActivity a, PaneSpec pane, Runnable onTap) {
        return buildCapsuleRow(a, pane.iconKind, pane.color, pane.title, pane.subtitle, onTap);
    }

    private static void addActionCapsule(
            MainActivity a,
            LinearLayout parent,
            int iconKind,
            int color,
            String title,
            String subtitle,
            Runnable onTap) {
        View v = buildCapsuleRow(a, iconKind, color, title, subtitle, onTap);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = a.dp(10);
        parent.addView(v, lp);
    }

    private static View buildCapsuleRow(
            MainActivity a,
            int iconKind,
            int color,
            String title,
            String subtitle,
            Runnable onTap) {
        LinearLayout row = a.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(a.dp(18), a.dp(14), a.dp(18), a.dp(14));

        int intensity = a.prefs.getInt(Prefs.MOBILE_GLASS_INTENSITY, 65);
        int fillAlpha = Math.round(0x14 + (intensity / 100f) * 0x16);
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(a.dp(36));
        gd.setColor((fillAlpha << 24) | 0x00ffffff);
        gd.setStroke(Math.max(1, a.dp(1)), 0x24ffffff);
        row.setBackground(gd);

        // 38x38dp circular icon container with 18% alpha tint
        FrameLayout badge = new FrameLayout(a);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor((color & 0x00ffffff) | 0x2e000000);
        badge.setBackground(circle);
        badge.addView(
                new CapsuleIconView(a, iconKind, color),
                new FrameLayout.LayoutParams(a.dp(21), a.dp(21), Gravity.CENTER));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(a.dp(38), a.dp(38));
        badgeLp.rightMargin = a.dp(14);
        row.addView(badge, badgeLp);

        LinearLayout col = a.vertical();
        TextView t = a.text(title, 16.5f, 0xfff5f5f7);
        t.setTypeface(null, Typeface.BOLD);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = a.text(subtitle, 12f, 0xffd1d1da);
            s.setMaxLines(2);
            s.setEllipsize(TextUtils.TruncateAt.END);
            s.setPadding(0, a.dp(2), 0, 0);
            col.addView(s);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView chev = a.text("›", 17f, 0x52ebebf5);
        chev.setTypeface(null, Typeface.BOLD);
        chev.setPadding(a.dp(8), 0, 0, a.dp(1));
        row.addView(chev);

        bindPressFeedback(row);
        row.setOnClickListener(v -> onTap.run());
        return row;
    }

    /**
     * 1:1 {@code SettingsChoices} from {@code ios_settings.dart}:
     * 13sp w600 #FFD1D1DA label + 8dp gap + wrapping {@code AppleCapsuleButton} pills (selected in
     * #FF0A84FF with '✓ ' prefix).
     */
    private static void addChoices(
            MainActivity a,
            LinearLayout parent,
            String label,
            String[] options,
            int selectedIndex,
            final ChoiceAction onSelect) {
        LinearLayout group = a.vertical();
        TextView heading = a.text(label, 13f, 0xffd1d1da);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setPadding(a.dp(4), 0, a.dp(4), a.dp(8));
        group.addView(heading, new LinearLayout.LayoutParams(-1, -2));

        FlowWrapLayout wrap = new FlowWrapLayout(a, a.dp(8), a.dp(8));
        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            boolean active = (i == selectedIndex);
            String pillLabel = active ? "✓ " + options[i] : options[i];
            TextView pill = a.text(pillLabel, 13f, active ? Color.WHITE : 0xe6f5f5f7);
            pill.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
            pill.setSingleLine(true);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8));

            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(a.dp(999));
            if (active) {
                bg.setColor(COLOR_BLUE);
            } else {
                bg.setColor(0x1cffffff);
                bg.setStroke(Math.max(1, a.dp(1)), 0x26ffffff);
            }
            pill.setBackground(bg);
            bindPressFeedback(pill);
            pill.setOnClickListener(v -> onSelect.onSelect(idx));
            wrap.addView(pill);
        }
        group.addView(wrap, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = a.dp(16);
        parent.addView(group, lp);
    }

    private static void addGlassSliderCard(
            final MainActivity a, LinearLayout parent, int currentVal, final PageController ctl) {
        LinearLayout box = a.vertical();
        box.setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(a.dp(24));
        bg.setColor(0x1affffff);
        bg.setStroke(Math.max(1, a.dp(1)), 0x24ffffff);
        box.setBackground(bg);

        LinearLayout topRow = a.row();
        TextView label = a.text("玻璃磨砂强度", 14f, 0xfff5f5f7);
        label.setTypeface(null, Typeface.BOLD);
        topRow.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));

        final TextView valTv = a.text(currentVal + "%", 13.5f, COLOR_TEAL);
        valTv.setTypeface(null, Typeface.BOLD);
        topRow.addView(valTv);
        box.addView(topRow, new LinearLayout.LayoutParams(-1, -2));

        a.gap(box, 8);
        SeekBar bar = new SeekBar(a);
        bar.setMax(100);
        bar.setProgress(Math.max(0, Math.min(100, currentVal)));
        if (Build.VERSION.SDK_INT >= 21) {
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(COLOR_BLUE));
            bar.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
            bar.setProgressBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(0x33ffffff));
        }
        bar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        valTv.setText(progress + "%");
                        if (fromUser) {
                            a.prefs
                                    .edit()
                                    .putInt(Prefs.MOBILE_GLASS_INTENSITY, progress)
                                    .putBoolean(Prefs.REDUCED_TRANSPARENCY, progress >= 96)
                                    .apply();
                            if (ctl.shell != null) ctl.shell.applyAppearancePreferences();
                        }
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar seekBar) {}

                    @Override
                    public void onStopTrackingTouch(SeekBar seekBar) {
                        GlassworkSurface.invalidateBackdrop(a.root);
                        ctl.rerenderInPlace();
                    }
                });
        box.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = a.dp(16);
        parent.addView(box, lp);
    }

    private static int matchPresetOrCustom(int[] presets, int val) {
        for (int i = 0; i < presets.length; i++) {
            if (presets[i] == val) return i;
        }
        return presets.length;
    }

    private static int getStatusBarHeight(MainActivity a) {
        int resId = a.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return resId > 0 ? a.getResources().getDimensionPixelSize(resId) : a.dp(24);
    }

    private static void deleteDirContents(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) deleteDirContents(f);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static long computeDirBytes(File dir) {
        if (dir == null || !dir.exists()) return 0;
        long sum = 0;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File f : children) {
                sum += f.isDirectory() ? computeDirBytes(f) : f.length();
            }
        }
        return sum;
    }

    private static void clearImageCacheFiles(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File f : children) {
            String n = f.getName();
            if (f.isDirectory()) {
                if ("home_snap_v1".equals(n) || n.contains("img") || n.contains("poster")) {
                    File[] sub = f.listFiles();
                    if (sub != null) for (File sf : sub) sf.delete();
                }
            } else if (n.endsWith(".img")
                    || n.startsWith("mob_hd_poster_")
                    || n.startsWith("tv_wide_")) {
                f.delete();
            }
        }
    }

    private static void bindPressFeedback(View view) {
        view.setOnTouchListener(
                (v, ev) -> {
                    int act = ev.getActionMasked();
                    if (act == MotionEvent.ACTION_DOWN) {
                        v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
                    } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(130).start();
                    }
                    return false;
                });
    }

    /** Multi-line wrapping layout matching Flutter's {@code Wrap(spacing, runSpacing)}. */
    static final class FlowWrapLayout extends ViewGroup {
        private final int hSpacing;
        private final int vSpacing;

        FlowWrapLayout(MainActivity a, int hSpacing, int vSpacing) {
            super(a);
            this.hSpacing = hSpacing;
            this.vSpacing = vSpacing;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int maxWidth = MeasureSpec.getSize(widthMeasureSpec);
            int mode = MeasureSpec.getMode(widthMeasureSpec);
            if (mode == MeasureSpec.UNSPECIFIED || maxWidth <= 0) {
                maxWidth = getResources().getDisplayMetrics().widthPixels;
            }
            int availW = maxWidth - getPaddingLeft() - getPaddingRight();

            int lineW = 0;
            int lineH = 0;
            int totalH = getPaddingTop() + getPaddingBottom();
            int maxUsedW = 0;

            int count = getChildCount();
            for (int i = 0; i < count; i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                child.measure(
                        MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                int cw = child.getMeasuredWidth();
                int ch = child.getMeasuredHeight();
                if (lineW > 0 && lineW + hSpacing + cw > availW) {
                    maxUsedW = Math.max(maxUsedW, lineW);
                    totalH += lineH + vSpacing;
                    lineW = cw;
                    lineH = ch;
                } else {
                    lineW = lineW == 0 ? cw : lineW + hSpacing + cw;
                    lineH = Math.max(lineH, ch);
                }
            }
            maxUsedW = Math.max(maxUsedW, lineW);
            totalH += lineH;

            int finalW =
                    mode == MeasureSpec.EXACTLY
                            ? maxWidth
                            : Math.min(maxWidth, maxUsedW + getPaddingLeft() + getPaddingRight());
            setMeasuredDimension(finalW, resolveSize(totalH, heightMeasureSpec));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int availW = (r - l) - getPaddingRight();
            int x = getPaddingLeft();
            int y = getPaddingTop();
            int lineH = 0;

            int count = getChildCount();
            for (int i = 0; i < count; i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                int cw = child.getMeasuredWidth();
                int ch = child.getMeasuredHeight();
                if (x > getPaddingLeft() && x + cw > availW) {
                    x = getPaddingLeft();
                    y += lineH + vSpacing;
                    lineH = 0;
                }
                child.layout(x, y, x + cw, y + ch);
                x += cw + hSpacing;
                lineH = Math.max(lineH, ch);
            }
        }
    }

    /** Crisp anti-aliased Cupertino-inspired vector icons inside each 38x38dp capsule badge. */
    private static final class CapsuleIconView extends View {
        private final int kind;
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        CapsuleIconView(MainActivity a, int kind, int color) {
            super(a);
            this.kind = kind;
            stroke.setColor(color);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(Math.max(2f, a.dp(1.8f)));
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);

            fill.setColor(color);
            fill.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            path.reset();
            switch (kind) {
                case ICON_SPARKLES:
                    {
                        // 4-point Cupertino sparkle star + secondary star
                        drawStar(c, w * 0.44f, h * 0.52f, w * 0.34f);
                        drawStar(c, w * 0.78f, h * 0.24f, w * 0.16f);
                        break;
                    }
                case ICON_GRID:
                case ICON_POSTER:
                    {
                        float r = w * 0.08f;
                        rect.set(w * 0.14f, h * 0.14f, w * 0.45f, h * 0.45f);
                        c.drawRoundRect(rect, r, r, stroke);
                        rect.set(w * 0.55f, h * 0.14f, w * 0.86f, h * 0.45f);
                        c.drawRoundRect(rect, r, r, stroke);
                        rect.set(w * 0.14f, h * 0.55f, w * 0.45f, h * 0.86f);
                        c.drawRoundRect(rect, r, r, stroke);
                        rect.set(w * 0.55f, h * 0.55f, w * 0.86f, h * 0.86f);
                        c.drawRoundRect(rect, r, r, stroke);
                        break;
                    }
                case ICON_PLAY_CIRCLE:
                    {
                        c.drawCircle(w * 0.5f, h * 0.5f, w * 0.38f, stroke);
                        path.moveTo(w * 0.42f, h * 0.35f);
                        path.lineTo(w * 0.66f, h * 0.50f);
                        path.lineTo(w * 0.42f, h * 0.65f);
                        path.close();
                        c.drawPath(path, fill);
                        break;
                    }
                case ICON_LAYERS:
                    {
                        path.moveTo(w * 0.50f, h * 0.16f);
                        path.lineTo(w * 0.86f, h * 0.34f);
                        path.lineTo(w * 0.50f, h * 0.52f);
                        path.lineTo(w * 0.14f, h * 0.34f);
                        path.close();
                        c.drawPath(path, stroke);
                        c.drawLine(w * 0.16f, h * 0.54f, w * 0.50f, h * 0.70f, stroke);
                        c.drawLine(w * 0.84f, h * 0.54f, w * 0.50f, h * 0.70f, stroke);
                        c.drawLine(w * 0.16f, h * 0.70f, w * 0.50f, h * 0.86f, stroke);
                        c.drawLine(w * 0.84f, h * 0.70f, w * 0.50f, h * 0.86f, stroke);
                        break;
                    }
                case ICON_TRAY:
                case ICON_BACKUP:
                    {
                        rect.set(w * 0.14f, h * 0.42f, w * 0.86f, h * 0.84f);
                        c.drawRoundRect(rect, w * 0.12f, w * 0.12f, stroke);
                        c.drawLine(w * 0.50f, h * 0.14f, w * 0.50f, h * 0.58f, stroke);
                        c.drawLine(w * 0.35f, h * 0.44f, w * 0.50f, h * 0.59f, stroke);
                        c.drawLine(w * 0.65f, h * 0.44f, w * 0.50f, h * 0.59f, stroke);
                        break;
                    }
                case ICON_INFO:
                    {
                        c.drawCircle(w * 0.5f, h * 0.5f, w * 0.38f, stroke);
                        c.drawCircle(w * 0.5f, h * 0.33f, w * 0.05f, fill);
                        c.drawLine(w * 0.5f, h * 0.46f, w * 0.5f, h * 0.70f, stroke);
                        break;
                    }
                case ICON_WALLPAPER:
                case ICON_HOME_MODULE:
                    {
                        rect.set(w * 0.14f, h * 0.18f, w * 0.86f, h * 0.82f);
                        c.drawRoundRect(rect, w * 0.14f, w * 0.14f, stroke);
                        c.drawCircle(w * 0.35f, h * 0.38f, w * 0.07f, fill);
                        path.moveTo(w * 0.20f, h * 0.76f);
                        path.lineTo(w * 0.46f, h * 0.52f);
                        path.lineTo(w * 0.62f, h * 0.66f);
                        path.lineTo(w * 0.78f, h * 0.50f);
                        c.drawPath(path, stroke);
                        break;
                    }
                case ICON_DROPLET:
                    {
                        path.moveTo(w * 0.50f, h * 0.14f);
                        path.cubicTo(
                                w * 0.82f, h * 0.48f, w * 0.80f, h * 0.84f, w * 0.50f, h * 0.86f);
                        path.cubicTo(
                                w * 0.20f, h * 0.84f, w * 0.18f, h * 0.48f, w * 0.50f, h * 0.14f);
                        c.drawPath(path, stroke);
                        break;
                    }
                case ICON_DISPLAY:
                    {
                        rect.set(w * 0.12f, h * 0.18f, w * 0.88f, h * 0.68f);
                        c.drawRoundRect(rect, w * 0.10f, w * 0.10f, stroke);
                        c.drawLine(w * 0.34f, h * 0.84f, w * 0.66f, h * 0.84f, stroke);
                        c.drawLine(w * 0.50f, h * 0.68f, w * 0.50f, h * 0.84f, stroke);
                        break;
                    }
                case ICON_SPEED:
                    {
                        rect.set(w * 0.14f, h * 0.20f, w * 0.86f, h * 0.88f);
                        c.drawArc(rect, 195f, 150f, false, stroke);
                        c.drawLine(w * 0.50f, h * 0.58f, w * 0.70f, h * 0.36f, stroke);
                        c.drawCircle(w * 0.50f, h * 0.58f, w * 0.06f, fill);
                        break;
                    }
                case ICON_SKIP:
                    {
                        path.moveTo(w * 0.20f, h * 0.28f);
                        path.lineTo(w * 0.58f, h * 0.50f);
                        path.lineTo(w * 0.20f, h * 0.72f);
                        path.close();
                        c.drawPath(path, stroke);
                        c.drawLine(w * 0.74f, h * 0.26f, w * 0.74f, h * 0.74f, stroke);
                        break;
                    }
                case ICON_CLOUD:
                    {
                        rect.set(w * 0.14f, h * 0.38f, w * 0.86f, h * 0.78f);
                        c.drawRoundRect(rect, w * 0.20f, w * 0.20f, stroke);
                        rect.set(w * 0.28f, h * 0.20f, w * 0.68f, h * 0.56f);
                        c.drawArc(rect, 195f, 160f, false, stroke);
                        break;
                    }
                default:
                    {
                        c.drawCircle(w * 0.5f, h * 0.5f, w * 0.34f, stroke);
                        break;
                    }
            }
        }

        private void drawStar(Canvas c, float cx, float cy, float r) {
            path.reset();
            float inner = r * 0.30f;
            path.moveTo(cx, cy - r);
            path.quadTo(cx + inner, cy - inner, cx + r, cy);
            path.quadTo(cx + inner, cy + inner, cx, cy + r);
            path.quadTo(cx - inner, cy + inner, cx - r, cy);
            path.quadTo(cx - inner, cy - inner, cx, cy - r);
            path.close();
            c.drawPath(path, fill);
        }
    }
}
