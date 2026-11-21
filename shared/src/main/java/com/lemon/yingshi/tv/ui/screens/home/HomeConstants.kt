package com.lemon.yingshi.tv.ui.screens.home

/** 首页发现区每排固定展示张数（全部露出，不横滑） */
const val HOME_ROW_VISIBLE_CARDS = 7
const val HOME_MACCMS_MAX_ITEMS = HOME_ROW_VISIBLE_CARDS
/** 首页历史记录横滑最多展示条数 */
const val HOME_HISTORY_MAX_ITEMS = 12
/** 侧栏分类面板：每行卡片数 */
const val HOME_CATEGORY_GRID_COLUMNS = HOME_ROW_VISIBLE_CARDS
/** 侧栏分类面板：每页行数 */
const val HOME_CATEGORY_ROWS = 8
/** 侧栏分类面板：每页 = 7×8 */
const val HOME_CATEGORY_PAGE_SIZE = HOME_CATEGORY_GRID_COLUMNS * HOME_CATEGORY_ROWS
/** @deprecated 使用 [HOME_CATEGORY_PAGE_SIZE] */
const val HOME_CATEGORY_PANEL_MAX_ITEMS = HOME_CATEGORY_PAGE_SIZE
/** 首页横向行首屏可见卡片数，优先补全封面 */
const val HOME_VISIBLE_ENRICH_ITEMS = 3
/** 首屏立即加载的栏目数（其余滑动到附近再加载） */
const val HOME_INITIAL_LOAD_SECTIONS = 5
/** 骨架屏占位卡片数 */
const val HOME_SKELETON_CARD_COUNT = HOME_ROW_VISIBLE_CARDS
/**
 * 首页发现区「最新推荐」使用的 MacCMS 推荐等级。
 * 后台给影片设「推荐 = 8」即可出现在此区；等级 1 多为幻灯片，勿占用。
 * 主路径（API V2）：`/api.php/vod/get_list/?vod_level=8&offset=0&limit=500`
 * 回退：模板页 `/index.php/vod/show/level/8.html`。
 */
const val HOME_RECOMMEND_LEVEL = 8
const val HOME_RECOMMENDED_COLUMNS = HOME_ROW_VISIBLE_CARDS
const val HOME_RECOMMENDED_ROWS = 1
const val HOME_RECOMMENDED_HOME_ITEMS = HOME_ROW_VISIBLE_CARDS
const val HOME_RECOMMENDED_PAGE_SIZE = 30
/** 发现区网格行数（与每排 [HOME_ROW_VISIBLE_CARDS] 组成一页） */
const val HOME_DISCOVER_ROWS = 3
/** 发现区分页：每页 = 7 列 × 3 行 */
const val HOME_DISCOVER_PAGE_SIZE = HOME_ROW_VISIBLE_CARDS * HOME_DISCOVER_ROWS
/** 发现区分类（最新电影等）最多展示页数 */
const val HOME_DISCOVER_MAX_PAGES = 10
/** 当天回到首页的自动刷新间隔 */
const val HOME_AUTO_REFRESH_INTERVAL_MS = 5L * 60 * 60 * 1000
/** 左侧导航栏收起/展开宽度（dp）— 展开仅容纳图标+短标签 */
const val HOME_SIDEBAR_COLLAPSED_WIDTH_DP = 52
const val HOME_SIDEBAR_EXPANDED_WIDTH_DP = 108
/** @deprecated 使用收起/展开宽度 */
const val HOME_SIDEBAR_WIDTH_DP = HOME_SIDEBAR_EXPANDED_WIDTH_DP
