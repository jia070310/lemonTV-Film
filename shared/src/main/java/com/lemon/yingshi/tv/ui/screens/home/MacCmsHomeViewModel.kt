package com.lemon.yingshi.tv.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lemon.yingshi.tv.data.cache.CachedPagedFeed
import com.lemon.yingshi.tv.data.cache.HomeFeedDiskCache
import com.lemon.yingshi.tv.data.cache.toCachedSnapshot
import com.lemon.yingshi.tv.data.preferences.HomeFeedPreferences
import com.lemon.yingshi.tv.data.preferences.MacCmsCategorySortPreferences
import com.lemon.yingshi.tv.data.preferences.PrivacyPreferences
import com.lemon.yingshi.tv.data.remote.model.MacCmsVodItem
import com.lemon.yingshi.tv.data.repository.MacCmsErrorMessages
import com.lemon.yingshi.tv.data.repository.MacCmsRepository
import com.lemon.yingshi.tv.domain.model.MacCmsHomeSectionRef
import com.lemon.yingshi.tv.domain.model.MacCmsNavCategory
import com.lemon.yingshi.tv.domain.model.MacCmsTaxonomy
import com.lemon.yingshi.tv.domain.model.MediaType
import com.lemon.yingshi.tv.domain.model.mapMacCmsTypeName
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext

data class MacCmsHomeSection(
    val sectionKey: String,
    val typeName: String,
    val typeId: Int,
    /** 首页顶级分类栏目跳转筛选页时使用；二级子类栏目为 null */
    val navTypeId: Int? = null,
    val items: List<MacCmsVodItem>,
    val total: Int,
    val error: String? = null,
    val isLoading: Boolean = false,
    val isLoaded: Boolean = items.isNotEmpty()
)

/** 首页发现区胶囊分类 */
enum class HomeDiscoverTab(val label: String, val mediaType: MediaType?) {
    RECOMMEND("最新推荐", null),
    MOVIE("最新电影", MediaType.MOVIE),
    TV("最新电视", MediaType.TV_SHOW),
    VARIETY("最新综艺", MediaType.VARIETY),
    ANIME("最新动漫", MediaType.ANIME),
    DOCUMENTARY("最新纪录片", MediaType.DOCUMENTARY);

    companion object {
        val ordered: List<HomeDiscoverTab> = entries.toList()

        /** 推荐无数据时把「最新推荐」挪到发现栏末尾 */
        fun displayOrdered(recommendEmpty: Boolean): List<HomeDiscoverTab> {
            if (!recommendEmpty) return ordered
            return ordered.filter { it != RECOMMEND } + RECOMMEND
        }
    }
}

data class MacCmsHomeUiState(
    val isLoading: Boolean = false,
    val isLoadingSections: Boolean = false,
    val isConfigured: Boolean = false,
    val sections: List<MacCmsHomeSection> = emptyList(),
    val recommendedItems: List<MacCmsVodItem> = emptyList(),
    val recommendedTotal: Int = 0,
    /** 推荐区是否处于骨架占位（刷新中尚未出数据） */
    val isRecommendedLoading: Boolean = false,
    /** 发现区当前胶囊 Tab */
    val discoverTab: HomeDiscoverTab = HomeDiscoverTab.RECOMMEND,
    val discoverItems: List<MacCmsVodItem> = emptyList(),
    val discoverPage: Int = 1,
    val discoverPageCount: Int = 1,
    val discoverTotal: Int = 0,
    val isDiscoverLoading: Boolean = false,
    val discoverError: String? = null,
    /** 最新推荐接口已确认无数据：Tab 置灰并移到发现栏末尾 */
    val isDiscoverRecommendEmpty: Boolean = false,
    /** 侧栏电影/电视等分类面板（最新排序分页） */
    val categoryPanelKey: String? = null,
    val categoryPanelItems: List<MacCmsVodItem> = emptyList(),
    val categoryPanelPage: Int = 1,
    val categoryPanelPageCount: Int = 1,
    val categoryPanelTotal: Int = 0,
    val isCategoryPanelLoading: Boolean = false,
    val categoryPanelError: String? = null,
    val error: String? = null
)

@HiltViewModel
class MacCmsHomeViewModel @Inject constructor(
    private val macCmsRepository: MacCmsRepository,
    private val categorySortPreferences: MacCmsCategorySortPreferences,
    private val privacyPreferences: PrivacyPreferences,
    private val homeFeedDiskCache: HomeFeedDiskCache,
    private val homeFeedPreferences: HomeFeedPreferences
) : ViewModel() {

    private val _uiState = MutableStateFlow(MacCmsHomeUiState(isLoading = true))
    val uiState: StateFlow<MacCmsHomeUiState> = _uiState.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private var homeLoadGeneration = 0
    private var discoverLoadGeneration = 0
    private var discoverJob: Job? = null
    private var categoryPanelLoadGeneration = 0
    private var categoryPanelJob: Job? = null
    private val sectionEnrichTokens = ConcurrentHashMap<String, Int>()
    private var cachedTaxonomy: MacCmsTaxonomy? = null
    private var cachedSectionRefs: List<MacCmsHomeSectionRef> = emptyList()
    private var cachedSectionOrder: List<String> = emptyList()
    private val loadedSectionKeys = ConcurrentHashMap.newKeySet<String>()
    private val loadingSectionKeys = ConcurrentHashMap.newKeySet<String>()
    private val sectionLoadSemaphore = Semaphore(MAX_CONCURRENT_SECTION_LOADS)
    /** 进程内发现区分页缓存：tab#page → 内容 */
    private val discoverMemoryCache = ConcurrentHashMap<String, PagedFeedMemory>()
    /** 进程内分类面板分页缓存：panelKey#page → 内容 */
    private val categoryMemoryCache = ConcurrentHashMap<String, PagedFeedMemory>()

    init {
        viewModelScope.launch {
            // 始终走同一套：先磁盘秒显，再按需后台刷新
            loadHome(forceRefresh = shouldAutoRefresh())
        }
        observeHomeConfigChanges()
        observePrivacyConfigChanges()
        observeServerUrlChanges()
    }

    /**
     * 回到首页时调用：当天首次打开强制刷新；
     * 同一天距上次成功刷新超过 [HOME_AUTO_REFRESH_INTERVAL_MS] 也强制刷新。
     */
    fun onHomeVisible() {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            if (_isRefreshing.value) return@launch
            if (shouldAutoRefresh()) {
                loadHome(forceRefresh = true)
            }
        }
    }

    fun loadHome(forceRefresh: Boolean = false) {
        if (forceRefresh) {
            if (_isRefreshing.value) return
            _isRefreshing.value = true
        }
        viewModelScope.launch {
            val generation = ++homeLoadGeneration
            loadedSectionKeys.clear()
            loadingSectionKeys.clear()
            sectionEnrichTokens.clear()

            val serverUrl = macCmsRepository.getServerUrl()
            if (serverUrl.isBlank()) {
                _uiState.update {
                    MacCmsHomeUiState(
                        isLoading = false,
                        isConfigured = false,
                        error = "请先在设置中配置 MacCMS 服务器"
                    )
                }
                finishRefresh(generation)
                return@launch
            }

            // 强制刷新也先读磁盘秒显，不清空已有内容
            val diskFeed = withContext(Dispatchers.IO) { homeFeedDiskCache.read(serverUrl) }
            if (generation != homeLoadGeneration) return@launch
            if (diskFeed != null) {
                applyDiskHomeFeed(diskFeed, softLoading = forceRefresh)
                schedulePosterEnrich(generation)
            }

            val hasVisibleContent = _uiState.value.sections.any { it.isLoaded && it.items.isNotEmpty() } ||
                _uiState.value.recommendedItems.isNotEmpty() ||
                _uiState.value.discoverItems.isNotEmpty()
            _uiState.update {
                it.copy(
                    isLoading = !hasVisibleContent,
                    isLoadingSections = forceRefresh || !hasVisibleContent,
                    isRecommendedLoading = forceRefresh && it.recommendedItems.isEmpty(),
                    isDiscoverLoading = forceRefresh || it.discoverItems.isEmpty(),
                    error = null,
                    isConfigured = true
                )
            }

            if (forceRefresh) {
                macCmsRepository.invalidateRecommendedCache()
            }

            try {
                privacyPreferences.prepare()
                val taxonomy = withContext(Dispatchers.IO) {
                    val raw = macCmsRepository.fetchTaxonomy(forceRefresh = forceRefresh)
                    val keywords = privacyPreferences.filterKeywords.first()
                    val hiddenIds = privacyPreferences.hiddenTypeIds.first()
                    raw.applyPrivacyFilter(keywords, hiddenIds)
                }
                if (generation != homeLoadGeneration) return@launch
                cachedTaxonomy = taxonomy

                val savedOrder = categorySortPreferences.sectionOrder.first()
                val savedVisible = categorySortPreferences.visibleSectionKeys.first()
                val visibilityConfigured = categorySortPreferences.visibilityConfigured.first()
                val sectionRefs = taxonomy.buildHomeSectionRefs(
                    savedOrder = savedOrder,
                    savedVisible = savedVisible,
                    visibilityConfigured = visibilityConfigured
                )
                cachedSectionRefs = sectionRefs
                cachedSectionOrder = sectionRefs.map { it.sectionKey }

                val sectionConfigError = if (sectionRefs.isEmpty()) {
                    "请在设置中开启至少一个首页分类"
                } else {
                    null
                }

                val placeholders = sectionRefs.mapIndexed { index, ref ->
                    placeholderSection(
                        ref = ref,
                        loading = index < HOME_INITIAL_LOAD_SECTIONS
                    )
                }
                _uiState.update { state ->
                    // 无论是否强制刷新，都保留已有栏目内容，后台替换
                    val mergedSections = mergePlaceholders(state.sections, placeholders)
                    state.copy(
                        isLoading = false,
                        isConfigured = true,
                        isLoadingSections = sectionRefs.isNotEmpty(),
                        isRecommendedLoading = state.recommendedItems.isEmpty(),
                        sections = mergedSections,
                        error = sectionConfigError
                    )
                }
                schedulePosterEnrich(generation)

                launch {
                    try {
                        val currentRecommended = _uiState.value.recommendedItems
                        if (currentRecommended.isNotEmpty() && sectionNeedsPosterEnrich(currentRecommended)) {
                            val enriched = withContext(Dispatchers.IO) {
                                macCmsRepository.enrichVodItemsForDisplay(currentRecommended)
                            }
                            if (generation != homeLoadGeneration) return@launch
                            _uiState.update {
                                it.copy(
                                    recommendedItems = enriched,
                                    isRecommendedLoading = false
                                )
                            }
                        }
                    } catch (_: Exception) {
                        // 推荐区封面补全失败不阻塞
                    }
                }

                // 每次进首页都重探「推荐等级 8」：有数据则 Tab 回最前并可点；无数据仍置灰挪末尾
                val recommendRecovered = refreshDiscoverRecommendAvailability()
                if (generation != homeLoadGeneration) return@launch
                val discoverTab = when {
                    recommendRecovered -> HomeDiscoverTab.RECOMMEND
                    _uiState.value.isDiscoverRecommendEmpty &&
                        _uiState.value.discoverTab == HomeDiscoverTab.RECOMMEND -> HomeDiscoverTab.MOVIE
                    else -> _uiState.value.discoverTab
                }
                if (discoverTab != _uiState.value.discoverTab) {
                    _uiState.update { it.copy(discoverTab = discoverTab) }
                }
                loadDiscoverPage(
                    page = if (forceRefresh || recommendRecovered) 1
                    else _uiState.value.discoverPage.coerceAtLeast(1),
                    tab = discoverTab
                )

                if (sectionRefs.isEmpty()) {
                    finishRefresh(generation)
                    return@launch
                }

                val initialKeys = sectionRefs
                    .take(HOME_INITIAL_LOAD_SECTIONS)
                    .map { it.sectionKey }
                val started = startSectionLoads(initialKeys, generation, sectionConfigError)
                if (!started) {
                    finishRefresh(generation)
                }
            } catch (e: Exception) {
                if (generation != homeLoadGeneration) return@launch
                val switched = if (shouldFailover(e)) {
                    withContext(Dispatchers.IO) {
                        macCmsRepository.failoverToAvailableServer()
                    }
                } else {
                    null
                }
                if (generation != homeLoadGeneration) return@launch
                if (!switched.isNullOrBlank()) {
                    // 当前源不可用时已切到备用源，serverUrl Flow 会触发重新 loadHome
                    finishRefresh(generation)
                    return@launch
                }
                // 有缓存内容时保留展示，只挂错误文案
                _uiState.update { state ->
                    val keep = state.recommendedItems.isNotEmpty() ||
                        state.discoverItems.isNotEmpty() ||
                        state.sections.any { it.isLoaded && it.items.isNotEmpty() }
                    if (keep) {
                        state.copy(
                            isLoading = false,
                            isConfigured = true,
                            isRecommendedLoading = false,
                            isDiscoverLoading = false,
                            isLoadingSections = false,
                            error = MacCmsErrorMessages.fromThrowable(e, "加载首页失败")
                        )
                    } else {
                        MacCmsHomeUiState(
                            isLoading = false,
                            isConfigured = true,
                            isRecommendedLoading = false,
                            error = MacCmsErrorMessages.fromThrowable(e, "加载首页失败")
                        )
                    }
                }
                finishRefresh(generation)
            }
        }
    }

    private fun applyDiskHomeFeed(
        cached: com.lemon.yingshi.tv.data.cache.CachedHomeFeed,
        softLoading: Boolean
    ) {
        val recommended = homeFeedDiskCache.toRecommendedItems(cached.recommended)
        val sections = cached.sections.map { homeFeedDiskCache.toHomeSection(it) }
        val discoverTab = _uiState.value.discoverTab
        val discoverCached = homeFeedDiskCache.findDiscoverPage(
            cached = cached,
            tabKey = discoverTab.name,
            page = 1
        )
        if (discoverCached != null) {
            rememberDiscoverPage(
                tab = discoverTab,
                page = discoverCached.page,
                items = homeFeedDiskCache.toVodItems(discoverCached),
                total = discoverCached.total,
                pageCount = discoverCached.pageCount
            )
        }
        cached.discoverPages.forEach { page ->
            val tab = runCatching { HomeDiscoverTab.valueOf(page.key) }.getOrNull() ?: return@forEach
            rememberDiscoverPage(
                tab = tab,
                page = page.page,
                items = homeFeedDiskCache.toVodItems(page),
                total = page.total,
                pageCount = page.pageCount
            )
        }
        cached.categoryPages.forEach { page ->
            rememberCategoryPage(
                panelKey = page.key,
                page = page.page,
                items = homeFeedDiskCache.toVodItems(page),
                total = page.total,
                pageCount = page.pageCount
            )
        }
        _uiState.update { state ->
            val discoverItems = discoverCached?.let { homeFeedDiskCache.toVodItems(it) }
                ?: state.discoverItems
            state.copy(
                isLoading = false,
                isConfigured = true,
                recommendedItems = recommended.ifEmpty { state.recommendedItems },
                recommendedTotal = if (recommended.isNotEmpty()) recommended.size else state.recommendedTotal,
                isRecommendedLoading = softLoading && recommended.isEmpty(),
                sections = if (sections.isNotEmpty()) sections else state.sections,
                discoverTab = discoverTab,
                discoverItems = discoverItems.ifEmpty { state.discoverItems },
                discoverPage = discoverCached?.page ?: state.discoverPage,
                discoverPageCount = discoverCached?.pageCount ?: state.discoverPageCount,
                discoverTotal = discoverCached?.total ?: state.discoverTotal,
                isDiscoverLoading = softLoading && discoverItems.isEmpty(),
                discoverError = null,
                error = null
            )
        }
    }

    /** 滑动停顿时由 UI 调用：只加载屏幕内及邻近栏目 */
    fun ensureSectionsLoaded(sectionKeys: List<String>) {
        if (sectionKeys.isEmpty()) return
        startSectionLoads(sectionKeys, homeLoadGeneration, _uiState.value.error)
    }

    /**
     * @return 是否启动了至少一个栏目加载协程
     */
    private fun startSectionLoads(
        sectionKeys: List<String>,
        generation: Int,
        sectionConfigError: String?
    ): Boolean {
        val pending = sectionKeys.filter { key ->
            key !in loadedSectionKeys && key !in loadingSectionKeys
        }
        if (pending.isEmpty()) return false

        pending.forEach { key ->
            viewModelScope.launch {
                loadSection(key, generation, sectionConfigError)
            }
        }
        return true
    }

    private suspend fun loadSection(
        sectionKey: String,
        generation: Int,
        sectionConfigError: String?
    ) {
        if (!loadingSectionKeys.add(sectionKey)) return
        markSectionLoading(sectionKey, loading = true)

        val taxonomy = cachedTaxonomy
        val ref = cachedSectionRefs.find { it.sectionKey == sectionKey }
        if (taxonomy == null || ref == null) {
            loadingSectionKeys.remove(sectionKey)
            markSectionLoading(sectionKey, loading = false)
            finishRefreshIfIdle(generation)
            return
        }

        var acquired = false
        try {
            sectionLoadSemaphore.acquire()
            acquired = true
            val result = withContext(Dispatchers.IO) {
                when (ref) {
                    is MacCmsHomeSectionRef.Main ->
                        macCmsRepository.fetchLatestForNavCategory(
                            category = ref.category,
                            taxonomy = taxonomy,
                            limit = HOME_MACCMS_MAX_ITEMS,
                            enrichDetail = true
                        )
                    is MacCmsHomeSectionRef.Secondary ->
                        macCmsRepository.fetchLatestForType(
                            typeId = ref.typeId,
                            limit = HOME_MACCMS_MAX_ITEMS,
                            enrichDetail = true
                        )
                }
            }
            if (generation != homeLoadGeneration) return

            val section = buildSection(ref, result)
            if (section != null) {
                loadedSectionKeys.add(sectionKey)
                upsertSection(section.copy(isLoaded = true, isLoading = false), cachedSectionOrder)
                persistHomeCache()
                if (sectionNeedsPosterEnrich(section.items)) {
                    enrichSectionStaged(
                        sectionKey = section.sectionKey,
                        items = section.items,
                        homeGeneration = generation
                    )
                }
            } else {
                removeEmptyPlaceholder(sectionKey)
            }
        } catch (_: Exception) {
            markSectionLoading(sectionKey, loading = false)
        } finally {
            loadingSectionKeys.remove(sectionKey)
            if (acquired) {
                sectionLoadSemaphore.release()
            }
            if (generation == homeLoadGeneration) {
                _uiState.update { state ->
                    val visibleSections = state.sections.filter { it.isLoaded && it.items.isNotEmpty() }
                    state.copy(
                        isLoadingSections = loadingSectionKeys.isNotEmpty(),
                        error = clearErrorIfHasContent(state, sectionConfigError)
                            ?: if (visibleSections.isEmpty()) sectionConfigError else null
                    )
                }
                finishRefreshIfIdle(generation)
            }
        }
    }

    private fun markSectionLoading(sectionKey: String, loading: Boolean) {
        _uiState.update { state ->
            state.copy(
                sections = state.sections.map { section ->
                    if (section.sectionKey != sectionKey) section
                    else section.copy(isLoading = loading)
                }
            )
        }
    }

    private fun removeEmptyPlaceholder(sectionKey: String) {
        loadedSectionKeys.add(sectionKey)
        _uiState.update { state ->
            state.copy(sections = state.sections.filter { it.sectionKey != sectionKey })
        }
    }

    private fun mergePlaceholders(
        existing: List<MacCmsHomeSection>,
        placeholders: List<MacCmsHomeSection>
    ): List<MacCmsHomeSection> {
        if (existing.isEmpty()) return placeholders
        val existingByKey = existing.associateBy { it.sectionKey }
        return placeholders.map { placeholder ->
            val cached = existingByKey[placeholder.sectionKey]
            if (cached != null && cached.isLoaded && cached.items.isNotEmpty()) {
                cached.copy(isLoading = false)
            } else {
                placeholder
            }
        }
    }

    private fun placeholderSection(
        ref: MacCmsHomeSectionRef,
        loading: Boolean = false
    ): MacCmsHomeSection {
        val filterTypeId = when (ref) {
            is MacCmsHomeSectionRef.Main -> 0
            is MacCmsHomeSectionRef.Secondary -> ref.typeId
        }
        return MacCmsHomeSection(
            sectionKey = ref.sectionKey,
            typeName = ref.displayName,
            typeId = filterTypeId,
            navTypeId = ref.navTypeId,
            items = emptyList(),
            total = 0,
            isLoading = loading,
            isLoaded = false
        )
    }

    private fun clearErrorIfHasContent(
        state: MacCmsHomeUiState,
        sectionConfigError: String?
    ): String? =
        when {
            state.sections.any { it.isLoaded && it.items.isNotEmpty() } ||
                state.recommendedItems.isNotEmpty() ||
                state.discoverItems.isNotEmpty() -> null
            state.error != null -> state.error
            else -> sectionConfigError
        }

    private fun persistHomeCache(
        discoverPage: CachedPagedFeed? = null,
        categoryPage: CachedPagedFeed? = null
    ) {
        val state = _uiState.value
        viewModelScope.launch(Dispatchers.IO) {
            val serverUrl = macCmsRepository.getServerUrl()
            if (serverUrl.isBlank()) return@launch
            val discoverPayload = buildList {
                discoverPage?.let { add(it) }
                if (state.discoverItems.isNotEmpty()) {
                    add(
                        CachedPagedFeed(
                            key = state.discoverTab.name,
                            page = state.discoverPage,
                            pageCount = state.discoverPageCount,
                            total = state.discoverTotal,
                            items = state.discoverItems.map { it.toCachedSnapshot() }
                        )
                    )
                }
            }
            val categoryPayload = buildList {
                categoryPage?.let { add(it) }
                val panelKey = state.categoryPanelKey
                if (!panelKey.isNullOrBlank() && state.categoryPanelItems.isNotEmpty()) {
                    add(
                        CachedPagedFeed(
                            key = panelKey,
                            page = state.categoryPanelPage,
                            pageCount = state.categoryPanelPageCount,
                            total = state.categoryPanelTotal,
                            items = state.categoryPanelItems.map { it.toCachedSnapshot() }
                        )
                    )
                }
            }
            homeFeedDiskCache.write(
                serverUrl = serverUrl,
                recommended = state.recommendedItems,
                sections = state.sections,
                discoverPages = discoverPayload,
                categoryPages = categoryPayload
            )
        }
    }

    private data class PagedFeedMemory(
        val items: List<MacCmsVodItem>,
        val total: Int,
        val pageCount: Int
    )

    private fun discoverCacheKey(tab: HomeDiscoverTab, page: Int): String =
        "${tab.name}#$page"

    private fun categoryCacheKey(panelKey: String, page: Int): String =
        "$panelKey#$page"

    private fun rememberDiscoverPage(
        tab: HomeDiscoverTab,
        page: Int,
        items: List<MacCmsVodItem>,
        total: Int,
        pageCount: Int
    ) {
        if (items.isEmpty()) return
        discoverMemoryCache[discoverCacheKey(tab, page)] =
            PagedFeedMemory(items = items, total = total, pageCount = pageCount)
    }

    private fun rememberCategoryPage(
        panelKey: String,
        page: Int,
        items: List<MacCmsVodItem>,
        total: Int,
        pageCount: Int
    ) {
        if (items.isEmpty()) return
        categoryMemoryCache[categoryCacheKey(panelKey, page)] =
            PagedFeedMemory(items = items, total = total, pageCount = pageCount)
    }

    private suspend fun hydrateDiscoverFromCache(
        tab: HomeDiscoverTab,
        page: Int
    ): PagedFeedMemory? {
        discoverMemoryCache[discoverCacheKey(tab, page)]?.let { return it }
        val serverUrl = macCmsRepository.getServerUrl()
        if (serverUrl.isBlank()) return null
        val disk = withContext(Dispatchers.IO) { homeFeedDiskCache.read(serverUrl) } ?: return null
        val pageFeed = homeFeedDiskCache.findDiscoverPage(disk, tab.name, page) ?: return null
        val memory = PagedFeedMemory(
            items = homeFeedDiskCache.toVodItems(pageFeed),
            total = pageFeed.total,
            pageCount = pageFeed.pageCount
        )
        rememberDiscoverPage(tab, page, memory.items, memory.total, memory.pageCount)
        return memory
    }

    private suspend fun hydrateCategoryFromCache(
        panelKey: String,
        page: Int
    ): PagedFeedMemory? {
        categoryMemoryCache[categoryCacheKey(panelKey, page)]?.let { return it }
        val serverUrl = macCmsRepository.getServerUrl()
        if (serverUrl.isBlank()) return null
        val disk = withContext(Dispatchers.IO) { homeFeedDiskCache.read(serverUrl) } ?: return null
        val pageFeed = homeFeedDiskCache.findCategoryPage(disk, panelKey, page) ?: return null
        val memory = PagedFeedMemory(
            items = homeFeedDiskCache.toVodItems(pageFeed),
            total = pageFeed.total,
            pageCount = pageFeed.pageCount
        )
        rememberCategoryPage(panelKey, page, memory.items, memory.total, memory.pageCount)
        return memory
    }

    private fun finishRefresh(generation: Int) {
        if (generation != homeLoadGeneration) return
        _isRefreshing.value = false
        _uiState.update {
            it.copy(
                isLoadingSections = false,
                isRecommendedLoading = it.recommendedItems.isEmpty() && it.isRecommendedLoading
            )
        }
        markRefreshSuccessIfHasContent()
    }

    private fun finishRefreshIfIdle(generation: Int) {
        if (generation != homeLoadGeneration) return
        if (loadingSectionKeys.isNotEmpty()) return
        finishRefresh(generation)
    }

    private fun markRefreshSuccessIfHasContent() {
        val state = _uiState.value
        val hasContent = state.recommendedItems.isNotEmpty() ||
            state.discoverItems.isNotEmpty() ||
            state.sections.any { it.isLoaded && it.items.isNotEmpty() }
        if (!hasContent) return
        viewModelScope.launch {
            homeFeedPreferences.setLastSuccessfulRefreshAt(System.currentTimeMillis())
        }
    }

    private suspend fun shouldAutoRefresh(): Boolean {
        val last = homeFeedPreferences.getLastSuccessfulRefreshAt()
        if (last <= 0L) return true
        val now = System.currentTimeMillis()
        if (!isSameCalendarDay(last, now)) return true
        return now - last >= HOME_AUTO_REFRESH_INTERVAL_MS
    }

    private fun isSameCalendarDay(a: Long, b: Long): Boolean {
        val calA = Calendar.getInstance().apply { timeInMillis = a }
        val calB = Calendar.getInstance().apply { timeInMillis = b }
        return calA.get(Calendar.YEAR) == calB.get(Calendar.YEAR) &&
            calA.get(Calendar.DAY_OF_YEAR) == calB.get(Calendar.DAY_OF_YEAR)
    }

    private fun observeHomeConfigChanges() {
        viewModelScope.launch {
            categorySortPreferences.homeConfigChanges
                .drop(1)
                .collect {
                    discoverMemoryCache.clear()
                    categoryMemoryCache.clear()
                    loadHome(forceRefresh = true)
                }
        }
    }

    private fun observePrivacyConfigChanges() {
        viewModelScope.launch {
            privacyPreferences.privacyConfigChanges
                .drop(1)
                .collect {
                    discoverMemoryCache.clear()
                    categoryMemoryCache.clear()
                    loadHome(forceRefresh = true)
                }
        }
    }

    private fun observeServerUrlChanges() {
        viewModelScope.launch {
            macCmsRepository.serverUrl
                .drop(1)
                .collect {
                    discoverMemoryCache.clear()
                    categoryMemoryCache.clear()
                    // 换源后先清推荐空态，等 loadHome 重新探测 vod_level=8
                    _uiState.update {
                        it.copy(
                            isDiscoverRecommendEmpty = false,
                            discoverTab = HomeDiscoverTab.RECOMMEND
                        )
                    }
                    loadHome(forceRefresh = true)
                }
        }
    }

    /**
     * 探测当前源是否有「推荐等级 [HOME_RECOMMEND_LEVEL]」影片。
     * @return true = 从无数据恢复为有数据（应把发现区切回最新推荐）
     */
    private suspend fun refreshDiscoverRecommendAvailability(): Boolean {
        val wasEmpty = _uiState.value.isDiscoverRecommendEmpty
        return try {
            val result = withContext(Dispatchers.IO) {
                fetchDiscover(tab = HomeDiscoverTab.RECOMMEND, page = 1)
            }
            val empty = result.items.isEmpty()
            if (!empty) {
                rememberDiscoverPage(
                    tab = HomeDiscoverTab.RECOMMEND,
                    page = 1,
                    items = result.items,
                    total = result.total,
                    pageCount = result.pageCount.coerceAtLeast(1)
                )
            }
            _uiState.update {
                it.copy(
                    isDiscoverRecommendEmpty = empty,
                    recommendedItems = if (!empty) {
                        result.items.take(HOME_RECOMMENDED_HOME_ITEMS)
                    } else {
                        emptyList()
                    },
                    recommendedTotal = if (!empty) result.total else 0,
                    isRecommendedLoading = false
                )
            }
            wasEmpty && !empty
        } catch (_: Exception) {
            false
        }
    }

    private fun shouldFailover(error: Exception): Boolean {
        val message = error.message.orEmpty()
        if (message.contains("未配置 MacCMS 服务器")) return false
        if (MacCmsErrorMessages.isConnectionException(error)) return true
        return message.contains("无法获取服务器分类") || message.contains("服务器分类数据为空")
    }

    private fun buildSection(
        ref: MacCmsHomeSectionRef,
        result: com.lemon.yingshi.tv.data.repository.MacCmsCategoryFetchResult
    ): MacCmsHomeSection? {
        val filterTypeId = when (ref) {
            is MacCmsHomeSectionRef.Main -> 0
            is MacCmsHomeSectionRef.Secondary -> ref.typeId
        }
        if (result.items.isEmpty()) {
            return if (result.error != null) {
                MacCmsHomeSection(
                    sectionKey = ref.sectionKey,
                    typeName = ref.displayName,
                    typeId = filterTypeId,
                    navTypeId = ref.navTypeId,
                    items = emptyList(),
                    total = 0,
                    error = result.error,
                    isLoaded = true,
                    isLoading = false
                )
            } else {
                null
            }
        }
        return MacCmsHomeSection(
            sectionKey = ref.sectionKey,
            typeName = ref.displayName,
            typeId = filterTypeId,
            navTypeId = ref.navTypeId,
            items = result.items,
            total = result.total,
            isLoaded = true,
            isLoading = false
        )
    }

    private fun upsertSection(section: MacCmsHomeSection, sectionOrder: List<String>) {
        _uiState.update { state ->
            val existing = state.sections.find { it.sectionKey == section.sectionKey }
            val mergedSection = if (existing != null) {
                section.copy(items = mergeItemsPreservingPosters(existing.items, section.items))
            } else {
                section
            }
            val updated = state.sections
                .filter { it.sectionKey != mergedSection.sectionKey } + mergedSection
            val ordered = updated.sortedBy { key ->
                sectionOrder.indexOf(key.sectionKey).takeIf { it >= 0 } ?: Int.MAX_VALUE
            }
            val visibleSections = ordered.filter { it.isLoaded && it.items.isNotEmpty() || !it.isLoaded }
            state.copy(
                sections = visibleSections,
                error = when {
                    visibleSections.any { it.isLoaded && it.items.isNotEmpty() } ||
                        state.recommendedItems.isNotEmpty() -> null
                    section.error != null -> section.error
                    else -> state.error
                }
            )
        }
    }

    private fun schedulePosterEnrich(generation: Int) {
        _uiState.value.sections.forEach { section ->
            if (section.items.isNotEmpty() && sectionNeedsPosterEnrich(section.items)) {
                enrichSectionStaged(section.sectionKey, section.items, generation)
            }
        }
    }

    private fun sectionNeedsPosterEnrich(items: List<MacCmsVodItem>): Boolean =
        items.any { item ->
            item.vodPic.isNullOrBlank() && item.vodPicThumb.isNullOrBlank()
        }

    /** 先补全可见卡片封面，再后台补全其余（每栏目独立 token，避免并行 enrich 互相覆盖） */
    private fun enrichSectionStaged(
        sectionKey: String,
        items: List<MacCmsVodItem>,
        homeGeneration: Int
    ) {
        val token = sectionEnrichTokens.merge(sectionKey, 1) { _, old -> old + 1 }!!
        viewModelScope.launch {
            if (items.isEmpty()) return@launch
            try {
                val enrichedAll = withContext(Dispatchers.IO) {
                    macCmsRepository.enrichVodItemsForDisplay(items)
                }
                mergeSectionEnriched(sectionKey, enrichedAll, token, homeGeneration)
                persistHomeCache()
            } catch (_: Exception) {
                // 详情补全失败不影响列表展示
            }
        }
    }

    private fun mergeItemsPreservingPosters(
        oldItems: List<MacCmsVodItem>,
        newItems: List<MacCmsVodItem>
    ): List<MacCmsVodItem> {
        if (oldItems.isEmpty()) return newItems
        val oldMap = oldItems.associateBy { it.vodId }
        return newItems.map { item ->
            val prev = oldMap[item.vodId] ?: return@map item
            item.copy(
                vodPic = item.vodPic?.takeIf { it.isNotBlank() } ?: prev.vodPic,
                vodPicThumb = item.vodPicThumb?.takeIf { it.isNotBlank() } ?: prev.vodPicThumb,
                vodPicSlide = item.vodPicSlide?.takeIf { it.isNotBlank() } ?: prev.vodPicSlide
            )
        }
    }

    private fun mergeSectionEnriched(
        sectionKey: String,
        enriched: List<MacCmsVodItem>,
        token: Int,
        homeGeneration: Int
    ) {
        if (sectionEnrichTokens[sectionKey] != token || homeGeneration != homeLoadGeneration) return
        val enrichedMap = enriched.associateBy { it.vodId }
        _uiState.update { state ->
            val section = state.sections.find { it.sectionKey == sectionKey } ?: return@update state
            val mergedItems = mergeItemsPreservingPosters(
                oldItems = section.items,
                newItems = section.items.map { enrichedMap[it.vodId] ?: it }
            )
            state.copy(
                sections = state.sections.map {
                    if (it.sectionKey == sectionKey) it.copy(items = mergedItems) else it
                }
            )
        }
    }

    fun cacheVodForDetail(vod: MacCmsVodItem) {
        macCmsRepository.putCachedVodSnapshot(vod)
    }

    /** 切换发现区胶囊分类，从第 1 页加载（保留旧列表避免整屏跳动） */
    fun selectDiscoverTab(tab: HomeDiscoverTab) {
        val state = _uiState.value
        // 推荐无数据时禁止切到该 Tab（由 UI 灰显 + Toast 提示）
        if (tab == HomeDiscoverTab.RECOMMEND && state.isDiscoverRecommendEmpty) return
        if (state.discoverTab == tab &&
            state.discoverItems.isNotEmpty() &&
            !state.isDiscoverLoading
        ) {
            return
        }
        if (state.discoverTab == tab && state.isDiscoverLoading) return
        _uiState.update {
            it.copy(
                discoverTab = tab,
                discoverPage = 1,
                discoverError = null,
                isDiscoverLoading = true
            )
        }
        loadDiscoverPage(page = 1, tab = tab, keepCurrentItems = true)
    }

    /** 发现区分页翻页：有缓存先秒显，再后台刷新覆盖 */
    fun loadDiscoverPage(
        page: Int,
        tab: HomeDiscoverTab = _uiState.value.discoverTab,
        keepCurrentItems: Boolean = true
    ) {
        val targetPage = page.coerceAtLeast(1)
        discoverJob?.cancel()
        val generation = ++discoverLoadGeneration
        discoverJob = viewModelScope.launch {
            val cached = hydrateDiscoverFromCache(tab, targetPage)
            if (generation != discoverLoadGeneration) return@launch
            if (cached != null && cached.items.isNotEmpty()) {
                _uiState.update {
                    it.copy(
                        discoverTab = tab,
                        discoverItems = cached.items,
                        discoverPage = targetPage,
                        discoverPageCount = cached.pageCount.coerceAtLeast(1),
                        discoverTotal = cached.total,
                        isDiscoverLoading = true,
                        discoverError = null,
                        recommendedItems = if (tab == HomeDiscoverTab.RECOMMEND) {
                            cached.items.take(HOME_RECOMMENDED_HOME_ITEMS)
                        } else {
                            it.recommendedItems
                        },
                        recommendedTotal = if (tab == HomeDiscoverTab.RECOMMEND) {
                            cached.total
                        } else {
                            it.recommendedTotal
                        },
                        isRecommendedLoading = false
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        discoverTab = tab,
                        discoverPage = targetPage,
                        isDiscoverLoading = true,
                        discoverError = null,
                        discoverItems = if (keepCurrentItems) it.discoverItems else emptyList()
                    )
                }
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    fetchDiscover(tab = tab, page = targetPage)
                }
                if (generation != discoverLoadGeneration) return@launch
                // 分类页（最新电影等）最多 10 页；推荐页按真实目录
                val cappedPageCount = if (tab == HomeDiscoverTab.RECOMMEND) {
                    result.pageCount.coerceAtLeast(1)
                } else {
                    result.pageCount.coerceIn(1, HOME_DISCOVER_MAX_PAGES)
                }
                val cappedTotal = if (tab == HomeDiscoverTab.RECOMMEND) {
                    result.total
                } else {
                    result.total.coerceAtMost(HOME_DISCOVER_PAGE_SIZE * HOME_DISCOVER_MAX_PAGES)
                }
                val pageNum = result.page.coerceIn(1, cappedPageCount)
                rememberDiscoverPage(
                    tab = tab,
                    page = pageNum,
                    items = result.items,
                    total = cappedTotal,
                    pageCount = cappedPageCount
                )
                val recommendEmpty = if (tab == HomeDiscoverTab.RECOMMEND) {
                    result.items.isEmpty()
                } else {
                    _uiState.value.isDiscoverRecommendEmpty
                }
                val shouldFallbackFromRecommend =
                    tab == HomeDiscoverTab.RECOMMEND &&
                        recommendEmpty &&
                        _uiState.value.discoverTab == HomeDiscoverTab.RECOMMEND
                _uiState.update {
                    it.copy(
                        discoverItems = if (shouldFallbackFromRecommend) emptyList() else result.items,
                        discoverPage = pageNum,
                        discoverPageCount = cappedPageCount,
                        discoverTotal = cappedTotal,
                        isDiscoverLoading = shouldFallbackFromRecommend,
                        discoverError = if (result.items.isEmpty()) result.error else null,
                        isDiscoverRecommendEmpty = if (tab == HomeDiscoverTab.RECOMMEND) {
                            recommendEmpty
                        } else {
                            it.isDiscoverRecommendEmpty
                        },
                        recommendedItems = if (tab == HomeDiscoverTab.RECOMMEND) {
                            result.items.take(HOME_RECOMMENDED_HOME_ITEMS)
                        } else {
                            it.recommendedItems
                        },
                        recommendedTotal = if (tab == HomeDiscoverTab.RECOMMEND) {
                            result.total
                        } else {
                            it.recommendedTotal
                        },
                        isRecommendedLoading = false,
                        discoverTab = if (shouldFallbackFromRecommend) {
                            HomeDiscoverTab.MOVIE
                        } else {
                            it.discoverTab
                        }
                    )
                }
                if (shouldFallbackFromRecommend) {
                    // 推荐为空：自动落到「最新电影」，并把推荐 Tab 置灰挪到末尾
                    loadDiscoverPage(page = 1, tab = HomeDiscoverTab.MOVIE, keepCurrentItems = false)
                    return@launch
                }
                if (result.items.isNotEmpty()) {
                    persistHomeCache(
                        discoverPage = CachedPagedFeed(
                            key = tab.name,
                            page = pageNum,
                            pageCount = cappedPageCount,
                            total = cappedTotal,
                            items = result.items.map { it.toCachedSnapshot() }
                        )
                    )
                    markRefreshSuccessIfHasContent()
                }
            } catch (e: Exception) {
                if (generation != discoverLoadGeneration) return@launch
                _uiState.update {
                    it.copy(
                        isDiscoverLoading = false,
                        discoverError = if (it.discoverItems.isEmpty()) {
                            MacCmsErrorMessages.fromThrowable(e, "加载发现内容失败")
                        } else {
                            null
                        }
                    )
                }
            }
        }
    }

    private suspend fun fetchDiscover(
        tab: HomeDiscoverTab,
        page: Int
    ): com.lemon.yingshi.tv.data.repository.MacCmsCategoryFetchResult {
        val safePage = if (tab == HomeDiscoverTab.RECOMMEND) {
            page.coerceAtLeast(1)
        } else {
            page.coerceIn(1, HOME_DISCOVER_MAX_PAGES)
        }
        if (tab == HomeDiscoverTab.RECOMMEND) {
            return macCmsRepository.fetchHomeDiscoverRecommend(
                level = HOME_RECOMMEND_LEVEL,
                page = safePage,
                pageSize = HOME_DISCOVER_PAGE_SIZE
            )
        }
        val taxonomy = cachedTaxonomy ?: macCmsRepository.fetchTaxonomy().also {
            cachedTaxonomy = it
        }
        val category = resolveDiscoverCategory(tab, taxonomy)
            ?: return com.lemon.yingshi.tv.data.repository.MacCmsCategoryFetchResult(
                items = emptyList(),
                total = 0,
                page = safePage,
                pageCount = 1,
                error = "未找到「${tab.label}」分类"
            )
        // 最新电影/电视等：按时间最新排序，每页 21（7×3），最多 10 页
        val result = macCmsRepository.fetchHomeDiscoverCategory(
            category = category,
            taxonomy = taxonomy,
            page = safePage,
            pageSize = HOME_DISCOVER_PAGE_SIZE
        )
        val cappedCount = result.pageCount.coerceIn(1, HOME_DISCOVER_MAX_PAGES)
        return result.copy(
            page = result.page.coerceIn(1, cappedCount),
            pageCount = cappedCount,
            total = result.total.coerceAtMost(HOME_DISCOVER_PAGE_SIZE * HOME_DISCOVER_MAX_PAGES)
        )
    }

    private fun resolveDiscoverCategory(
        tab: HomeDiscoverTab,
        taxonomy: MacCmsTaxonomy
    ): MacCmsNavCategory? {
        val media = tab.mediaType ?: return null
        return taxonomy.topCategories.firstOrNull { mapMacCmsTypeName(it.label) == media }
    }

    /** 侧栏电影/电视等：按最新排序分页加载 */
    fun selectCategoryPanel(item: HomeSidebarItem) {
        if (!item.isCategory) return
        val state = _uiState.value
        if (state.categoryPanelKey == item.key &&
            state.categoryPanelItems.isNotEmpty() &&
            !state.isCategoryPanelLoading
        ) {
            return
        }
        if (state.categoryPanelKey == item.key && state.isCategoryPanelLoading) return
        _uiState.update {
            it.copy(
                categoryPanelKey = item.key,
                categoryPanelPage = 1,
                categoryPanelError = null,
                isCategoryPanelLoading = true
            )
        }
        loadCategoryPanelPage(page = 1, item = item, keepCurrentItems = true)
    }

    fun loadCategoryPanelPage(
        page: Int,
        item: HomeSidebarItem? = null,
        keepCurrentItems: Boolean = true
    ) {
        val targetItem = item
            ?: HomeSidebarItem.ordered.firstOrNull { it.key == _uiState.value.categoryPanelKey }
            ?: return
        if (!targetItem.isCategory) return
        val targetPage = page.coerceAtLeast(1)
        categoryPanelJob?.cancel()
        val generation = ++categoryPanelLoadGeneration
        categoryPanelJob = viewModelScope.launch {
            val samePanel = _uiState.value.categoryPanelKey == targetItem.key
            val cached = hydrateCategoryFromCache(targetItem.key, targetPage)
            if (generation != categoryPanelLoadGeneration) return@launch
            if (cached != null && cached.items.isNotEmpty()) {
                _uiState.update {
                    it.copy(
                        categoryPanelKey = targetItem.key,
                        categoryPanelItems = cached.items,
                        categoryPanelPage = targetPage,
                        categoryPanelPageCount = cached.pageCount.coerceAtLeast(1),
                        categoryPanelTotal = cached.total,
                        isCategoryPanelLoading = true,
                        categoryPanelError = null
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        categoryPanelKey = targetItem.key,
                        categoryPanelPage = targetPage,
                        isCategoryPanelLoading = true,
                        categoryPanelError = null,
                        categoryPanelItems = if (keepCurrentItems && samePanel) {
                            it.categoryPanelItems
                        } else {
                            emptyList()
                        }
                    )
                }
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    fetchCategoryPanel(targetItem, targetPage)
                }
                if (generation != categoryPanelLoadGeneration) return@launch
                val pageCount = result.pageCount.coerceAtLeast(1)
                val pageNum = result.page.coerceIn(1, pageCount)
                rememberCategoryPage(
                    panelKey = targetItem.key,
                    page = pageNum,
                    items = result.items,
                    total = result.total,
                    pageCount = pageCount
                )
                _uiState.update {
                    it.copy(
                        categoryPanelItems = result.items,
                        categoryPanelPage = pageNum,
                        categoryPanelPageCount = pageCount,
                        categoryPanelTotal = result.total,
                        isCategoryPanelLoading = false,
                        categoryPanelError = if (result.items.isEmpty()) result.error else null
                    )
                }
                if (result.items.isNotEmpty()) {
                    persistHomeCache(
                        categoryPage = CachedPagedFeed(
                            key = targetItem.key,
                            page = pageNum,
                            pageCount = pageCount,
                            total = result.total,
                            items = result.items.map { it.toCachedSnapshot() }
                        )
                    )
                }
            } catch (e: Exception) {
                if (generation != categoryPanelLoadGeneration) return@launch
                _uiState.update {
                    it.copy(
                        isCategoryPanelLoading = false,
                        categoryPanelError = if (it.categoryPanelItems.isEmpty()) {
                            MacCmsErrorMessages.fromThrowable(e, "加载分类内容失败")
                        } else {
                            null
                        }
                    )
                }
            }
        }
    }

    private suspend fun fetchCategoryPanel(
        item: HomeSidebarItem,
        page: Int
    ): com.lemon.yingshi.tv.data.repository.MacCmsCategoryFetchResult {
        val taxonomy = cachedTaxonomy ?: macCmsRepository.fetchTaxonomy().also {
            cachedTaxonomy = it
        }
        val media = item.mediaType
            ?: return com.lemon.yingshi.tv.data.repository.MacCmsCategoryFetchResult(
                items = emptyList(),
                total = 0,
                page = page,
                pageCount = 1,
                error = "无效分类"
            )
        val category = taxonomy.topCategories.firstOrNull { mapMacCmsTypeName(it.label) == media }
            ?: return com.lemon.yingshi.tv.data.repository.MacCmsCategoryFetchResult(
                items = emptyList(),
                total = 0,
                page = page,
                pageCount = 1,
                error = "未找到「${item.label}」分类"
            )
        return macCmsRepository.fetchHomeDiscoverCategory(
            category = category,
            taxonomy = taxonomy,
            page = page.coerceAtLeast(1),
            pageSize = HOME_CATEGORY_PAGE_SIZE
        )
    }

    companion object {
        private const val MAX_CONCURRENT_SECTION_LOADS = 2
    }
}
