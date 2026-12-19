package com.lemon.yingshi.tv;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.util.List;

/** Settings helpers: MacCMS remote catalog subscription and multi-site enable. */
final class MacCmsSettings {
    private static final int DOT_ONLINE = 0xff34d399;
    private static final int DOT_OFFLINE = 0xfff87171;
    private static final int DOT_UNKNOWN = 0xff9ca3af;

    private MacCmsSettings() {}

    static String activeSummary(MainActivity a) {
        return MacCmsCatalog.summary(a);
    }

    /** Show sync + probe outcome without leaving the settings page. */
    static void showRefreshResult(MainActivity a, MacCmsCatalog.Result r) {
        if (a == null || a.isFinishing() || r == null) return;
        String title = r.success ? "清单刷新结果" : "清单刷新失败";
        String body =
                r.message == null || r.message.isEmpty()
                        ? (r.success ? "已完成" : "同步失败")
                        : r.message;
        new AppDialog.Builder(a)
                .setTitle(title)
                .setMessage(body)
                .setPositiveButton("知道了", null)
                .show();
    }

    /** Progress dialog while syncing catalog + probing each site. */
    static final class RefreshProgress {
        final AppDialog dialog;
        final ProgressBar bar;
        final TextView label;

        RefreshProgress(AppDialog dialog, ProgressBar bar, TextView label) {
            this.dialog = dialog;
            this.bar = bar;
            this.label = label;
        }

        void update(int step, int total, String text) {
            if (bar != null) {
                int max = Math.max(1, total);
                bar.setMax(max);
                bar.setProgress(Math.max(0, Math.min(step, max)));
            }
            if (label != null && text != null) label.setText(text);
        }

        void close() {
            try {
                if (dialog != null && dialog.isShowing()) dialog.dismiss();
            } catch (Throwable ignored) {
            }
        }
    }

    static RefreshProgress showRefreshProgress(MainActivity a) {
        LinearLayout box = a.vertical();
        box.setPadding(0, a.dp(4), 0, a.dp(4));
        TextView label = a.text("正在准备…", 13.5f, MainActivity.MUTED);
        label.setPadding(0, 0, 0, a.dp(12));
        box.addView(label);
        ProgressBar bar =
                new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        box.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        AppDialog dialog =
                new AppDialog.Builder(a)
                        .setTitle("刷新资源清单")
                        .setNarrow(true)
                        .setView(box)
                        .create();
        dialog.setCancelable(false);
        dialog.show();
        return new RefreshProgress(dialog, bar, label);
    }

    /** Sync catalog + probe sites with on-screen progress; stays on settings page. */
    static void runRefreshWithProgress(MainActivity a, Runnable afterStayOnPage) {
        if (a == null || a.isFinishing()) return;
        if (MacCmsCatalog.catalogUrl(a.prefs).isEmpty()) {
            a.toast("请先订阅资源清单");
            showCatalogDialog(a);
            return;
        }
        final RefreshProgress progress = showRefreshProgress(a);
        MacCmsCatalog.fetchAndApplyAsync(
                a,
                true,
                false,
                (step, total, label) -> progress.update(step, total, label),
                r -> {
                    progress.close();
                    if (a.isFinishing()) return;
                    showRefreshResult(a, r);
                    if (afterStayOnPage != null) afterStayOnPage.run();
                });
    }

    static void addRows(SettingsScreen s) {
        MainActivity a = s.a;
        String catalog = MacCmsCatalog.catalogUrl(a.prefs);
        s.link(
                catalog.isEmpty() ? "订阅资源清单" : "修改资源清单地址",
                catalog.isEmpty() ? "填写远程 JSON/TXT 清单链接" : catalog,
                "settings-maccms-catalog",
                () -> showCatalogDialog(a));
        s.link(
                "立即刷新清单",
                MacCmsCatalog.summary(a),
                "settings-maccms-refresh",
                () ->
                        runRefreshWithProgress(
                                a,
                                () -> {
                                    if (!a.isFinishing()) s.reloadResourcePaneInPlace();
                                }));
        List<MacCmsBridge.ServerEntry> servers = MacCmsBridge.loadServerEntries(a.prefs);
        if (servers.isEmpty()) {
            s.link("已启用站点", "清单同步后显示", "settings-maccms-empty", () -> {});
            return;
        }
        for (int i = 0; i < servers.size(); i++) {
            final MacCmsBridge.ServerEntry entry = servers.get(i);
            s.link(
                    entry.displayName(),
                    statusDetail(entry),
                    "settings-maccms-server-" + i,
                    () -> showServerInfo(a, entry),
                    statusDotColor(entry));
        }
    }

    private static int statusDotColor(MacCmsBridge.ServerEntry e) {
        if (e == null) return DOT_UNKNOWN;
        if (e.isOnline()) return DOT_ONLINE;
        if (e.isOffline()) return DOT_OFFLINE;
        return DOT_UNKNOWN;
    }

    private static String statusDetail(MacCmsBridge.ServerEntry e) {
        String status =
                e.isOnline() ? "在线" : (e.isOffline() ? "不可用" : "来自清单");
        return status + " · " + e.url;
    }

    private static String hostLabel(String base) {
        try {
            return new java.net.URL(base).getHost();
        } catch (Exception e) {
            return base;
        }
    }

    /** Subscribe or replace the remote catalog URL. */
    static void showCatalogDialog(MainActivity a) {
        String initial = MacCmsCatalog.catalogUrl(a.prefs);
        LinearLayout box = a.vertical();
        final AddressInput form =
                new AddressInput(
                        a,
                        "资源清单地址，如 https://example.com/maccms.json",
                        initial,
                        false);
        box.addView(form, new LinearLayout.LayoutParams(-1, -2));
        TextView tip =
                a.text(
                        "清单为 JSON（servers 数组）或 TXT（一行一个地址）。同步后整表覆盖本地 MacCMS 站点。",
                        12.5f,
                        0xa8ebebf5);
        tip.setPadding(0, a.dp(10), 0, 0);
        box.addView(tip);

        final boolean[] testing = {false};
        AppDialog d =
                new AppDialog.Builder(a)
                        .setTitle("订阅资源清单")
                        .setView(box)
                        .setNeutralButton("测试清单", null)
                        .setNegativeButton("取消", null)
                        .setPositiveButton("保存并同步", null)
                        .create();
        d.setOnShowListener(
                x -> {
                    Button testBtn = d.getButton(-3);
                    if (testBtn != null) {
                        testBtn.setOnClickListener(
                                v -> {
                                    if (testing[0]) return;
                                    String url = MacCmsCatalog.normalizeCatalogUrl(form.value());
                                    if (url.isEmpty() || !Cms.isHttp(url)) {
                                        form.invalid("请输入有效的 http(s) 清单地址");
                                        return;
                                    }
                                    testing[0] = true;
                                    testBtn.setText("测试中…");
                                    a.worker.execute(
                                            () -> {
                                                MacCmsCatalog.Result r =
                                                        MacCmsCatalog.testCatalog(url);
                                                a.ui.post(
                                                        () -> {
                                                            testing[0] = false;
                                                            testBtn.setText("测试清单");
                                                            a.toast(r.message);
                                                        });
                                            });
                                });
                    }
                    Button saveBtn = d.getButton(-1);
                    if (saveBtn != null) {
                        saveBtn.setOnClickListener(
                                v -> {
                                    String url = MacCmsCatalog.normalizeCatalogUrl(form.value());
                                    if (url.isEmpty() || !Cms.isHttp(url)) {
                                        form.invalid("请输入有效的 http(s) 清单地址");
                                        return;
                                    }
                                    d.dismiss();
                                    MacCmsCatalog.setCatalogUrl(a.prefs, url);
                                    runRefreshWithProgress(a, null);
                                });
                    }
                });
        d.show();
    }

    static void showAddDialog(MainActivity a) {
        showCatalogDialog(a);
    }

    static void showEditorDialog(MainActivity a, String ignored) {
        showCatalogDialog(a);
    }

    private static void showServerInfo(MainActivity a, MacCmsBridge.ServerEntry entry) {
        if (entry == null) return;
        LinearLayout box = a.vertical();
        TextView title = a.text(entry.displayName(), 15, MainActivity.WHITE);
        title.setTypeface(null, Typeface.BOLD);
        box.addView(title);
        TextView urlView = a.text(entry.url, 12.5f, 0xa8ebebf5);
        urlView.setPadding(0, a.dp(6), 0, a.dp(6));
        box.addView(urlView);
        TextView tip =
                a.text("站点来自远程清单，修改请更新清单文件后刷新。", 12.5f, MainActivity.MUTED);
        tip.setPadding(0, a.dp(4), 0, 0);
        box.addView(tip);
        new AppDialog.Builder(a)
                .setTitle("清单站点")
                .setView(box)
                .setPositiveButton("测试连通性", (x, y) -> runQuickTest(a, entry.url, null))
                .setNegativeButton("关闭", null)
                .show();
    }

    private static GradientDrawable connectivityDot(MainActivity a, int color) {
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(color);
        int size = a.dp(10);
        dot.setSize(size, size);
        dot.setBounds(0, 0, size, size);
        return dot;
    }

    private static void runQuickTest(MainActivity a, String base, AppDialog parent) {
        a.toast("正在测试…");
        a.worker.execute(
                () -> {
                    MacCmsBridge.TestResult result = MacCmsBridge.testConnection(base);
                    MacCmsBridge.updateServerMeta(
                            a.prefs,
                            base,
                            null,
                            result.success
                                    ? MacCmsBridge.STATUS_AVAILABLE
                                    : MacCmsBridge.STATUS_UNAVAILABLE,
                            System.currentTimeMillis());
                    a.ui.post(
                            () -> {
                                if (a.isFinishing()) return;
                                a.toast(result.message);
                                if (parent != null && parent.isShowing()) parent.dismiss();
                                // Stay on settings — do not a.refresh() (would leave 资源管理).
                            });
                });
    }

    static void removeServer(MainActivity a, String base) {
        MacCmsBridge.removeServer(a.prefs, base);
    }

    /**
     * If prefs has more MacCMS servers than currently loaded sites, quietly rebuild a multi-site
     * config so upgrades keep all resources enabled.
     */
    static void ensureAllServersEnabled(MainActivity a) {
        if (a == null || a.config == null) return;
        List<MacCmsBridge.ServerEntry> servers = MacCmsBridge.loadServerEntries(a.prefs);
        if (servers.size() <= 1) return;
        int macSites = 0;
        java.util.HashSet<String> siteKeys = new java.util.HashSet<>();
        for (Cms.Site s : a.config.sites) {
            if (MacCmsBridge.isMacCmsSite(s)) {
                macSites++;
                if (s.key != null) siteKeys.add(s.key);
            }
        }
        boolean missingKey = false;
        for (MacCmsBridge.ServerEntry e : servers) {
            if (e == null || e.url == null || e.url.isEmpty()) continue;
            String key = MacCmsBridge.siteKeyForBase(e.url);
            if (!key.isEmpty() && !siteKeys.contains(key)) {
                missingKey = true;
                break;
            }
        }
        if (!missingKey && macSites >= servers.size()) return;
        String active =
                MacCmsBridge.normalizeBaseUrl(a.prefs.getString(MacCmsBridge.PREFS_ACTIVE, ""));
        if (active.isEmpty()) active = servers.get(0).url;
        try {
            MacCmsBridge.ServerEntry e = MacCmsBridge.findServer(a.prefs, active);
            String preferred = e != null ? e.name : null;
            String raw = MacCmsBridge.buildAllServersConfigJson(a.prefs, active, preferred);
            String wantKey = MacCmsBridge.siteKeyForBase(active);
            if (!wantKey.isEmpty()) {
                a.prefs.edit().putString(Prefs.SELECTED_SITE, wantKey).apply();
            }
            Cms.Config c = Cms.parseConfig(raw, SourceController.importOrigin(active));
            a.saveConfig(c, SourceController.importOrigin(active));
            AppLog.w(
                    "MacCmsSettings",
                    "enabled multi MacCMS sites="
                            + c.sites.size()
                            + " servers="
                            + servers.size());
        } catch (Throwable t) {
            AppLog.w("MacCmsSettings", "ensureAllServersEnabled failed", t);
        }
    }

    static void applyServer(MainActivity a, String baseOrAny) {
        MacCmsBridge.ServerEntry e = MacCmsBridge.findServer(a.prefs, baseOrAny);
        applyServer(
                a,
                baseOrAny,
                e != null ? e.name : "",
                e != null ? e.lastStatus : "",
                e != null ? e.lastCheckedAt : 0L);
    }

    static void applyServer(
            MainActivity a, String baseOrAny, String name, String status, long checkedAt) {
        final String base = MacCmsBridge.normalizeBaseUrl(baseOrAny);
        if (base.isEmpty()) {
            a.toast("地址无效");
            return;
        }
        MacCmsBridge.rememberServer(a.prefs, base, name, status, checkedAt);
        a.open(
                new MainActivity.Screen(
                        () -> {
                            a.renderPage("正在连接 MacCMS", "CONNECTING MACCMS");
                            a.load(
                                    "读取 " + base + " …",
                                    () -> buildEnabledConfig(a, base, name),
                                    c -> finishApply(a, base, name, c, true));
                        }),
                true);
    }

    interface ApplyError {
        void accept(Throwable error);
    }

    /**
     * Enable / refresh MacCMS sites without navigating away — keeps QR / dialogs open so more
     * servers can be pushed from the phone admin page.
     */
    static void applyServerQuiet(
            MainActivity a,
            String baseOrAny,
            String name,
            String status,
            long checkedAt,
            Runnable onSuccess,
            ApplyError onError) {
        final String base = MacCmsBridge.normalizeBaseUrl(baseOrAny);
        if (base.isEmpty()) {
            if (onError != null) onError.accept(new IllegalArgumentException("地址无效"));
            else a.toast("地址无效");
            return;
        }
        MacCmsBridge.rememberServer(a.prefs, base, name, status, checkedAt);
        a.worker.execute(
                () -> {
                    try {
                        Cms.Config c = buildEnabledConfig(a, base, name);
                        a.ui.post(
                                () -> {
                                    if (a.isFinishing()) {
                                        if (onError != null)
                                            onError.accept(new java.io.IOException("应用已退出"));
                                        return;
                                    }
                                    try {
                                        finishApply(a, base, name, c, false);
                                        if (onSuccess != null) onSuccess.run();
                                    } catch (Throwable t) {
                                        if (onError != null) onError.accept(t);
                                        else a.toast(a.message(t));
                                    }
                                });
                    } catch (Throwable t) {
                        a.ui.post(
                                () -> {
                                    if (onError != null) onError.accept(t);
                                    else a.toast(a.message(t));
                                });
                    }
                });
    }

    private static Cms.Config buildEnabledConfig(MainActivity a, String base, String name)
            throws Exception {
        String preferred = name != null && !name.trim().isEmpty() ? name.trim() : null;
        if (preferred == null) {
            MacCmsBridge.ServerEntry saved = MacCmsBridge.findServer(a.prefs, base);
            if (saved != null && saved.name != null && !saved.name.trim().isEmpty()) {
                preferred = saved.name.trim();
            }
        }
        String raw = MacCmsBridge.buildAllServersConfigJson(a.prefs, base, preferred);
        String wantKey = MacCmsBridge.siteKeyForBase(base);
        if (!wantKey.isEmpty()) {
            a.prefs.edit().putString(Prefs.SELECTED_SITE, wantKey).apply();
        }
        return Cms.parseConfig(raw, SourceController.importOrigin(base));
    }

    private static void finishApply(
            MainActivity a, String base, String name, Cms.Config c, boolean toastDetail)
            throws Exception {
        a.saveConfig(c, SourceController.importOrigin(base));
        MacCmsBridge.updateServerMeta(
                a.prefs, base, name, MacCmsBridge.STATUS_AVAILABLE, System.currentTimeMillis());
        int n = MacCmsBridge.loadServerEntries(a.prefs).size();
        MacCmsBridge.ServerEntry e = MacCmsBridge.findServer(a.prefs, base);
        String label = e != null ? e.displayName() : hostLabel(base);
        if (toastDetail) {
            a.toast(
                    n > 1
                            ? ("已启用 " + n + " 站 · 浏览 " + label + "（详情多线路）")
                            : ("已接入 " + label));
        }
    }
}
