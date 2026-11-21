package com.lemon.yingshi.tv.ui.screens.home

import com.lemon.yingshi.tv.domain.model.MediaType
import com.lemon.yingshi.tv.domain.model.mapMacCmsTypeName

/**
 * 首页左侧可收起导航栏栏目。
 * - [Content]：右侧切换内容面板
 * - [Destination]：跳转到搜索/收藏/筛选/设置等页面
 */
enum class HomeSidebarItem(
    val key: String,
    val label: String,
    val kind: Kind,
    /** 仅 Content 类型使用；null = 首页聚合「最近更新」 */
    val mediaType: MediaType? = null
) {
    HOME("home", "首页", Kind.Content, null),
    MOVIE("movie", "电影", Kind.Content, MediaType.MOVIE),
    TV("tv", "电视", Kind.Content, MediaType.TV_SHOW),
    VARIETY("variety", "综艺", Kind.Content, MediaType.VARIETY),
    ANIME("anime", "动漫", Kind.Content, MediaType.ANIME),
    DOCUMENTARY("documentary", "纪录片", Kind.Content, MediaType.DOCUMENTARY),
    SEARCH("search", "搜索", Kind.Destination),
    FAVORITES("favorites", "收藏", Kind.Destination),
    FILTER("filter", "筛选", Kind.Destination),
    SETTINGS("settings", "设置", Kind.Destination);

    enum class Kind { Content, Destination }

    val isContent: Boolean get() = kind == Kind.Content
    val isDestination: Boolean get() = kind == Kind.Destination
    /** 首页固定置顶，不参与中部分类滚动区 */
    val isPinnedHome: Boolean get() = this == HOME
    /** 中部分类滚动区（电影/电视等） */
    val isCategory: Boolean get() = isContent && this != HOME

    companion object {
        val ordered: List<HomeSidebarItem> = entries.toList()
        val categoryItems: List<HomeSidebarItem> = ordered.filter { it.isCategory }
        val destinationItems: List<HomeSidebarItem> = ordered.filter { it.isDestination }
        /** 兼容旧命名 */
        val RECENT_UPDATES: HomeSidebarItem get() = HOME
    }
}

fun MacCmsHomeSection.matchesSidebar(item: HomeSidebarItem): Boolean {
    if (!item.isContent) return false
    val target = item.mediaType ?: return true
    return mapMacCmsTypeName(typeName) == target
}

fun List<MacCmsHomeSection>.forSidebar(item: HomeSidebarItem): List<MacCmsHomeSection> {
    if (!item.isContent) return emptyList()
    return when (item) {
        HomeSidebarItem.HOME -> {
            val preferred = listOf(
                MediaType.MOVIE,
                MediaType.TV_SHOW,
                MediaType.VARIETY,
                MediaType.ANIME,
                MediaType.DOCUMENTARY
            )
            preferred.mapNotNull { media ->
                firstOrNull {
                    mapMacCmsTypeName(it.typeName) == media &&
                        (it.isLoaded || it.isLoading || it.items.isNotEmpty())
                } ?: firstOrNull { mapMacCmsTypeName(it.typeName) == media }
            }.ifEmpty {
                filter { it.items.isNotEmpty() || it.isLoading || !it.isLoaded }
            }
        }
        else -> filter { it.matchesSidebar(item) }
    }
}

fun recentUpdateSectionTitle(typeName: String): String {
    val trimmed = typeName.trim()
    return if (trimmed.startsWith("最新")) trimmed else "最新$trimmed"
}
