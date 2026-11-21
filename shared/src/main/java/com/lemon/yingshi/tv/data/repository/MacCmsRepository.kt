package com.lemon.yingshi.tv.data.repository

import com.lemon.yingshi.tv.data.preferences.MacCmsPreferences
import com.lemon.yingshi.tv.data.preferences.MacCmsCategorySortPreferences
import com.lemon.yingshi.tv.data.preferences.PrivacyPreferences
import com.lemon.yingshi.tv.data.remote.api.MacCmsApi
import com.lemon.yingshi.tv.data.remote.model.MacCmsConnectionResult
import com.lemon.yingshi.tv.data.remote.model.MacCmsServerEntry
import com.lemon.yingshi.tv.data.remote.model.MacCmsFilterParams
import com.lemon.yingshi.tv.data.remote.model.MacCmsListResponse
import com.lemon.yingshi.tv.data.remote.model.MacCmsRestVodListInfo
import com.lemon.yingshi.tv.data.remote.model.MacCmsSortOption
import com.lemon.yingshi.tv.data.remote.model.MacCmsTypeItem
import com.lemon.yingshi.tv.data.remote.model.MacCmsVodItem
import com.lemon.yingshi.tv.data.remote.parser.MacCmsAssetUrl
import com.lemon.yingshi.tv.data.remote.parser.MacCmsPlayerConfigParser
import com.lemon.yingshi.tv.data.remote.parser.MacCmsVersionDetector
import com.lemon.yingshi.tv.domain.model.MacCmsFilterSupport
import com.lemon.yingshi.tv.domain.model.MacCmsNavCategory
import com.lemon.yingshi.tv.domain.model.MacCmsTaxonomy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

data class MacCmsCategoryFetchResult(
    val items: List<MacCmsVodItem>,
    val total: Int,
    val page: Int = 1,
    val pageCount: Int = 1,
    val error: String? = null
)

@Singleton
class MacCmsRepository @Inject constructor(
    private val macCmsApi: MacCmsApi,
    private val macCmsPreferences: MacCmsPreferences,
    private val categorySortPreferences: MacCmsCategorySortPreferences,
    private val privacyPreferences: PrivacyPreferences,
    private val okHttpClient: OkHttpClient
) {
    val serverUrl: Flow<String> = macCmsPreferences.serverUrl
    val serverList: Flow<List<MacCmsServerEntry>> = macCmsPreferences.serverList
    val isConfigured: Flow<Boolean> = macCmsPreferences.isConfigured

    @Volatile
    private var cachedPlayerShowNames: Map<String, String> = emptyMap()
    private var cachedPlayerParseEndpoints: List<String> = emptyList()

    @Volatile
    private var cachedPlayerConfigBaseUrl: String? = null

    @Volatile
    private var cachedTaxonomy: MacCmsTaxonomy? = null

    @Volatile
    private var cachedTaxonomyUrl: String? = null

    @Volatile
    private var cachedVodDetails: MutableMap<Int, MacCmsVodItem> = linkedMapOf()

    fun invalidateTaxonomyCache() {
        cachedTaxonomy = null
        cachedTaxonomyUrl = null
    }

    fun invalidateVodDetailCache() {
        cachedVodDetails = linkedMapOf()
    }

    fun getCachedVodDetail(vodId: Int): MacCmsVodItem? = cachedVodDetails[vodId]

    /** 点击卡片进入详情前写入，便于详情页秒开基本信息 */
    fun putCachedVodSnapshot(vod: MacCmsVodItem) {
        if (vod.vodId <= 0) return
        cacheVodDetail(vod)
    }

    private fun cacheVodDetail(item: MacCmsVodItem) {
        if (item.vodId <= 0) return
        val existing = cachedVodDetails[item.vodId]
        val merged = if (existing != null) mergeFullVodDetail(existing, item) else item
        if (cachedVodDetails.size >= VOD_DETAIL_CACHE_MAX && !cachedVodDetails.containsKey(item.vodId)) {
            val oldestKey = cachedVodDetails.keys.firstOrNull() ?: return
            cachedVodDetails.remove(oldestKey)
        }
        cachedVodDetails[item.vodId] = merged
    }

    private fun hasPlayInfo(vod: MacCmsVodItem): Boolean =
        !vod.vodPlayFrom.isNullOrBlank() && !vod.vodPlayUrl.isNullOrBlank()

    /**
     * 拉取分类树：优先 REST `/type/get_list/`，不可用时回退到 provide/vod 的 class 字段。
     */
    suspend fun fetchTaxonomy(forceRefresh: Boolean = false, baseUrlOverride: String? = null): MacCmsTaxonomy {
        val baseUrl = macCmsPreferences.normalizeBaseUrl(
            baseUrlOverride ?: getServerUrl()
        )
        if (baseUrl.isBlank()) {
            throw IllegalStateException("未配置 MacCMS 服务器")
        }

        val activeUrl = getServerUrl()
        val writeCache = baseUrl == activeUrl
        if (!forceRefresh && writeCache && cachedTaxonomy != null && cachedTaxonomyUrl == baseUrl) {
            return cachedTaxonomy!!
        }

        val taxonomy = fetchTaxonomyFromRest(baseUrl)
            ?: fetchTaxonomyFromProvide(baseUrl)
            ?: throw IllegalStateException("无法获取服务器分类，请确认已开启视频 API")

        if (taxonomy.topCategories.isEmpty()) {
            throw IllegalStateException("服务器分类数据为空")
        }

        if (writeCache) {
            cachedTaxonomy = taxonomy
            cachedTaxonomyUrl = baseUrl
        }
        return taxonomy
    }

    /** REST 分类树（需后台开启「公共 API」） */
    private suspend fun fetchTaxonomyFromRest(baseUrl: String): MacCmsTaxonomy? = runCatching {
        val url = "$baseUrl/api.php/type/get_list/"
        val response = macCmsApi.fetchTypeList(url)
        if (!response.isSuccessful) return@runCatching null
        val body = response.body() ?: return@runCatching null
        if (body.code != 1) return@runCatching null
        val rows = body.info?.rows.orEmpty()
        if (rows.isEmpty()) return@runCatching null
        val taxonomy = MacCmsTaxonomy.fromServerTypes(rows)
        taxonomy.takeIf { it.topCategories.isNotEmpty() }
    }.getOrNull()

    /** 采集接口 class 字段（兼容大多数 MacCMS 站点） */
    private suspend fun fetchTaxonomyFromProvide(baseUrl: String): MacCmsTaxonomy? = runCatching {
        val response = macCmsApi.fetchVodList(
            buildListUrl(baseUrl, MacCmsFilterParams(page = 1, pageSize = 1))
        )
        if (!response.isSuccessful) return@runCatching null
        val body = response.body() ?: return@runCatching null
        if (body.code != 1) return@runCatching null
        val classes = body.categories
        if (classes.isEmpty()) return@runCatching null
        val taxonomy = MacCmsTaxonomy.fromFlatTypeItems(classes)
        taxonomy.takeIf { it.topCategories.isNotEmpty() }
    }.getOrNull()

    suspend fun getServerUrl(): String = macCmsPreferences.serverUrl.first()

    suspend fun saveServerUrl(url: String, name: String = "") {
        val oldUrl = getServerUrl()
        val normalizedNew = macCmsPreferences.normalizeBaseUrl(url)
        macCmsPreferences.saveServerUrl(url, name)
        privacyPreferences.ensureProfile(normalizedNew)
        if (oldUrl != normalizedNew) {
            onActiveServerChanged()
        }
    }

    suspend fun removeServer(url: String) {
        val oldUrl = getServerUrl()
        macCmsPreferences.removeServer(url)
        privacyPreferences.removeProfile(url)
        val newUrl = getServerUrl()
        if (oldUrl != newUrl) {
            onActiveServerChanged()
        }
    }

    suspend fun failoverToAvailableServer(): String? = failoverMutex.withLock {
        val current = getServerUrl()
        val candidates = macCmsPreferences.getServerList()
            .map { it.url }
            .filter { it.isNotBlank() && it != current }
            .distinct()
        for (candidate in candidates) {
            if (probeServerReachable(candidate)) {
                saveServerUrl(candidate)
                return@withLock candidate
            }
        }
        null
    }

    suspend fun probeServerReachable(url: String): Boolean {
        val baseUrl = macCmsPreferences.normalizeBaseUrl(url)
        if (baseUrl.isBlank()) return false
        return try {
            val response = macCmsApi.fetchVodList(
                buildListUrl(baseUrl, MacCmsFilterParams(page = 1, pageSize = 1))
            )
            response.isSuccessful && response.body()?.code == 1
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun onActiveServerChanged() {
        invalidateTaxonomyCache()
        invalidateRecommendedCache()
        invalidateVodDetailCache()
        cachedPlayerShowNames = emptyMap()
        cachedPlayerParseEndpoints = emptyList()
        cachedPlayerConfigBaseUrl = null
        categorySortPreferences.clearHomeCategoryCache()
    }

    suspend fun testConnection(url: String? = null): MacCmsConnectionResult {
        val baseUrl = macCmsPreferences.normalizeBaseUrl(url ?: getServerUrl())
        if (baseUrl.isBlank()) {
            return MacCmsConnectionResult(
                success = false,
                message = "请先填写服务器地址"
            )
        }

        return try {
            val response = macCmsApi.fetchVodList(
                buildListUrl(baseUrl, MacCmsFilterParams(page = 1, pageSize = 1))
            )
            if (!response.isSuccessful) {
                val msg = MacCmsErrorMessages.httpFailure(response.code())
                macCmsPreferences.saveConnectionTestResult(msg)
                return MacCmsConnectionResult(success = false, message = msg)
            }

            val body = response.body()
            if (body == null || body.code != 1) {
                val msg = body?.msg?.takeIf { it.isNotBlank() } ?: "服务器返回异常数据"
                macCmsPreferences.saveConnectionTestResult(msg)
                return MacCmsConnectionResult(success = false, message = msg)
            }

            refreshPlayerShowNames(baseUrl)
            val taxonomy = runCatching {
                fetchTaxonomy(forceRefresh = true, baseUrlOverride = baseUrl)
            }.getOrNull()
            val versionProbe = probeMacCmsVersion(
                baseUrl = baseUrl,
                restTypeApiAvailable = taxonomy?.sourceLabel == MacCmsTaxonomy.SOURCE_REST
            )
            val maccmsVersionLabel = MacCmsVersionDetector.formatVersionLabel(versionProbe)
            val categoryCount = taxonomy?.categoryCount ?: 0
            val apiSource = taxonomy?.sourceLabel
            MacCmsConnectionResult(
                success = true,
                message = "连接成功",
                categoryCount = categoryCount,
                siteName = baseUrl,
                apiSourceLabel = apiSource,
                maccmsVersionLabel = maccmsVersionLabel
            ).also {
                macCmsPreferences.saveConnectionTestResult(
                    status = "已连接",
                    siteName = baseUrl,
                    maccmsVersion = maccmsVersionLabel,
                    categoryCount = categoryCount,
                    apiSourceLabel = apiSource
                )
            }
        } catch (e: Exception) {
            val msg = MacCmsErrorMessages.fromThrowable(e, "网络异常")
            macCmsPreferences.saveConnectionTestResult(msg)
            MacCmsConnectionResult(success = false, message = msg)
        }
    }

    suspend fun applyConnectionMeta(url: String, result: MacCmsConnectionResult) {
        if (result.success) {
            macCmsPreferences.updateServerMeta(
                url = url,
                lastStatus = "已连接",
                version = result.maccmsVersionLabel,
                categoryCount = result.categoryCount,
                apiSource = result.apiSourceLabel
            )
            macCmsPreferences.saveConnectionTestResult(
                status = "已连接",
                siteName = result.siteName,
                maccmsVersion = result.maccmsVersionLabel,
                categoryCount = result.categoryCount,
                apiSourceLabel = result.apiSourceLabel
            )
        } else {
            macCmsPreferences.updateServerMeta(url, lastStatus = result.message)
        }
    }

    /** 筛选页分类：使用当前服务器 taxonomy */
    suspend fun getFilterCategories(): List<MacCmsTypeItem> =
        fetchTaxonomy().filterCategories().map { (typeId, label) ->
            MacCmsTypeItem(typeId = typeId, typeName = label)
        }

    suspend fun fetchLatestForNavCategory(
        category: MacCmsNavCategory,
        taxonomy: MacCmsTaxonomy,
        limit: Int = 10,
        enrichDetail: Boolean = true
    ): MacCmsCategoryFetchResult {
        val typeIds = taxonomy.listQueryTypeIds(category)
        if (typeIds.isEmpty()) return MacCmsCategoryFetchResult(emptyList(), 0)

        val allow = taxonomy.allowedTypeIds(category)
        val seen = mutableSetOf<Int>()
        val pool = mutableListOf<MacCmsVodItem>()
        var lastError: String? = null
        var totalCount = 0

        for (typeId in typeIds) {
            val response = fetchVodList(
                MacCmsFilterParams(
                    typeId = typeId,
                    sort = MacCmsSortOption.LATEST,
                    page = 1,
                    pageSize = limit + 8
                )
            )
            if (response.code != 1) {
                lastError = response.msg ?: lastError
                continue
            }
            totalCount += response.total
            for (row in response.list) {
                if (row.typeId !in allow) continue
                if (!seen.add(row.vodId)) continue
                pool.add(row)
            }
        }

        val sorted = pool
            .sortedByDescending { vodTimeMs(it.vodTime) }
            .take(limit)
        if (sorted.isEmpty()) {
            return MacCmsCategoryFetchResult(emptyList(), 0, error = lastError)
        }
        val displayItems = if (enrichDetail) {
            enrichWithDetail(baseUrl = getServerUrl(), rows = sorted)
        } else {
            prepareListForDisplay(baseUrl = getServerUrl(), rows = sorted)
        }
        return MacCmsCategoryFetchResult(
            items = displayItems,
            total = totalCount.coerceAtLeast(displayItems.size)
        )
    }

    /**
     * 首页「最新推荐」专用：按推荐等级 [level]（默认 8）取一页。
     * 后台：影片编辑 → 推荐等级设为 8（等级 1 多为幻灯片，勿占用）。
     */
    suspend fun fetchHomeRecommendSimple(
        level: Int = 8,
        limit: Int = 7
    ): MacCmsCategoryFetchResult {
        val page = fetchHomeDiscoverRecommend(level = level, page = 1, pageSize = limit)
        return page.copy(items = page.items.take(limit))
    }

    /**
     * 首页发现区「最新推荐」分页（推荐等级 [level]，默认 8）。
     *
     * 主路径：公共 API V2 `/api.php/vod/get_list/?vod_level=N&limit=500` 拉全目录，
     * 再按 [pageSize] 客户端切片。禁止用 provide `level=`（常回全库 total）。
     */
    suspend fun fetchHomeDiscoverRecommend(
        level: Int = 8,
        page: Int = 1,
        pageSize: Int = 20
    ): MacCmsCategoryFetchResult {
        val baseUrl = getServerUrl()
        if (baseUrl.isBlank()) {
            return MacCmsCategoryFetchResult(items = emptyList(), total = 0)
        }
        val safePage = page.coerceAtLeast(1)
        val size = pageSize.coerceIn(1, 100)

        val catalog = ensureHomeDiscoverRecommendCatalog(baseUrl = baseUrl, level = level)
        if (catalog.isEmpty()) {
            return MacCmsCategoryFetchResult(
                items = emptyList(),
                total = 0,
                page = 1,
                pageCount = 1,
                error = "暂无推荐等级 $level 的影片，请在后台将影片「推荐」设为 $level"
            )
        }
        val pageCount = ((catalog.size + size - 1) / size).coerceAtLeast(1)
        val pageIndex = safePage.coerceAtMost(pageCount)
        val slice = catalog.drop((pageIndex - 1) * size).take(size)
        val enriched = enrichVodItemsForDisplay(slice)
        return MacCmsCategoryFetchResult(
            items = enriched,
            total = catalog.size,
            page = pageIndex,
            pageCount = pageCount
        )
    }

    /**
     * 推荐目录：优先 V2 `vod_level` 接口（limit 拉满，offset 翻页直到取完），
     * 不足时再补模板页，避免漏片。
     */
    private suspend fun ensureHomeDiscoverRecommendCatalog(
        baseUrl: String,
        level: Int
    ): List<MacCmsVodItem> = homeDiscoverRecommendMutex.withLock {
        val normalized = macCmsPreferences.normalizeBaseUrl(baseUrl).trimEnd('/')
        if (cachedHomeDiscoverRecommendLevel == level &&
            cachedHomeDiscoverRecommendUrl == normalized &&
            !cachedHomeDiscoverRecommendItems.isNullOrEmpty()
        ) {
            return@withLock cachedHomeDiscoverRecommendItems.orEmpty()
        }

        val merged = LinkedHashMap<Int, MacCmsVodItem>()

        // ① V2：/api.php/vod/get_list/?vod_level=N&limit=500（文档上限）
        fetchAllRestVodByLevel(normalized, level).forEach { item ->
            merged[item.vodId] = item
        }

        // ② 模板页补漏（与 {maccms:vod level="N"} 同源）
        if (merged.size < HOME_DISCOVER_RECOMMEND_SOFT_MIN) {
            fetchRecommendedFromShowPage(normalized, level).orEmpty().forEach { item ->
                merged.putIfAbsent(item.vodId, item)
            }
        }

        val sorted = merged.values.sortedWith(recommendedSortComparator)
        cachedHomeDiscoverRecommendItems = sorted
        cachedHomeDiscoverRecommendLevel = level
        cachedHomeDiscoverRecommendUrl = normalized
        sorted
    }

    /**
     * 用 V2 `vod_level` 筛推荐，单次 limit 用文档最大值 500；
     * 若 total 更大则按 offset 继续拉，直到取完或达安全上限。
     */
    private suspend fun fetchAllRestVodByLevel(
        baseUrl: String,
        level: Int
    ): List<MacCmsVodItem> {
        val merged = LinkedHashMap<Int, MacCmsVodItem>()
        var offset = 0
        var total = Int.MAX_VALUE
        var pages = 0
        while (offset < total &&
            pages < HOME_DISCOVER_RECOMMEND_V2_MAX_PAGES &&
            merged.size < HOME_DISCOVER_RECOMMEND_HARD_MAX
        ) {
            val page = fetchRestVodListByLevel(
                baseUrl = baseUrl,
                level = level,
                offset = offset,
                limit = HOME_DISCOVER_RECOMMEND_V2_LIMIT
            ) ?: break
            if (page.total > 0) total = page.total
            if (page.rows.isEmpty()) break
            page.rows.forEach { row ->
                merged[row.vodId] = resolveItemAssets(baseUrl, row)
            }
            offset += page.rows.size
            pages++
            if (page.rows.size < HOME_DISCOVER_RECOMMEND_V2_LIMIT) break
        }
        return merged.values.toList()
    }

    private suspend fun fetchRestVodListByLevel(
        baseUrl: String,
        level: Int,
        offset: Int,
        limit: Int
    ): MacCmsRestVodListInfo? {
        return runCatching {
            val url =
                "$baseUrl/api.php/vod/get_list/?vod_level=$level&offset=$offset&limit=$limit"
            val response = macCmsApi.fetchRestVodList(url)
            if (!response.isSuccessful) return@runCatching null
            val body = response.body() ?: return@runCatching null
            if (body.code != 1) return@runCatching null
            body.info
        }.getOrNull()
    }

    /**
     * 发现区「最新电影/电视…」分页：按 taxonomy 展开父级+子类 typeId，按最新排序。
     * 仅查父级 typeId 时列表常为空（片子挂在动作/喜剧等子类）。默认每页 21（7×3）。
     */
    suspend fun fetchHomeDiscoverCategory(
        category: MacCmsNavCategory,
        taxonomy: MacCmsTaxonomy,
        page: Int = 1,
        pageSize: Int = 21
    ): MacCmsCategoryFetchResult {
        val baseUrl = getServerUrl()
        if (baseUrl.isBlank()) {
            return MacCmsCategoryFetchResult(items = emptyList(), total = 0)
        }
        val safePage = page.coerceAtLeast(1)
        val size = pageSize.coerceIn(1, 100)
        val typeIds = taxonomy.listQueryTypeIds(category)
        if (typeIds.isEmpty()) {
            return MacCmsCategoryFetchResult(
                items = emptyList(),
                total = 0,
                page = safePage,
                pageCount = 1,
                error = "分类无效"
            )
        }
        val response = fetchFilterResults(
            typeIds = typeIds,
            params = MacCmsFilterParams(
                sort = MacCmsSortOption.LATEST,
                page = safePage,
                pageSize = size
            ),
            allowedTypeIds = taxonomy.allowedTypeIds(category)
        )
        if (response.code != 1) {
            return MacCmsCategoryFetchResult(
                items = emptyList(),
                total = 0,
                page = safePage,
                pageCount = 1,
                error = response.msg
            )
        }
        val prepared = prepareListForDisplay(baseUrl, response.list.take(size))
        val enriched = enrichVodItemsForDisplay(prepared)
        val total = response.total.coerceAtLeast(enriched.size)
        val pageCount = when {
            response.pagecount > 0 -> response.pagecount
            total <= 0 -> 1
            else -> ((total + size - 1) / size).coerceAtLeast(1)
        }
        return MacCmsCategoryFetchResult(
            items = enriched,
            total = total,
            page = safePage.coerceAtMost(pageCount),
            pageCount = pageCount
        )
    }

    /** 拉取指定推荐等级的视频（推荐列表页仍可用；默认 level=9） */
    suspend fun fetchRecommendedVods(
        level: Int = 9,
        page: Int = 1,
        pageSize: Int = 30,
        homePreviewLimit: Int? = null,
        fullScan: Boolean = homePreviewLimit == null,
        /** 手机推荐页：仅快速探测，无数据立即返回，不 deep scan */
        quickPreview: Boolean = false
    ): MacCmsCategoryFetchResult {
        val effectiveFullScan = if (quickPreview) false else fullScan
        val forceQuick = quickPreview || (homePreviewLimit != null && !effectiveFullScan)
        val all = if (forceQuick) {
            fetchAllRecommendedLevel9(level = level, fullScan = false)
        } else {
            val cached = peekRecommendedCache(level)
            when {
                cached != null && (!effectiveFullScan || cachedRecommendedFullScanComplete) -> cached
                else -> fetchAllRecommendedLevel9(level = level, fullScan = effectiveFullScan)
            }
        }
        if (homePreviewLimit != null) {
            return MacCmsCategoryFetchResult(
                items = all.take(homePreviewLimit),
                total = all.size
            )
        }
        val safePage = page.coerceAtLeast(1)
        val start = (safePage - 1) * pageSize
        val pageItems = all.drop(start).take(pageSize)
        val pageCount = if (all.isEmpty()) 1 else ((all.size + pageSize - 1) / pageSize)
        return MacCmsCategoryFetchResult(
            items = pageItems,
            total = all.size,
            page = safePage.coerceAtMost(pageCount),
            pageCount = pageCount
        )
    }

    @Volatile
    private var cachedRecommendedItems: List<MacCmsVodItem>? = null

    @Volatile
    private var cachedRecommendedLevel: Int? = null

    @Volatile
    private var cachedRecommendedUrl: String? = null

    @Volatile
    private var cachedRecommendedFullScanComplete: Boolean = false

    /** 发现区「最新推荐」(level=8) 模板页/补扫目录缓存 */
    @Volatile
    private var cachedHomeDiscoverRecommendItems: List<MacCmsVodItem>? = null

    @Volatile
    private var cachedHomeDiscoverRecommendLevel: Int? = null

    @Volatile
    private var cachedHomeDiscoverRecommendUrl: String? = null

    private val recommendedFetchMutex = Mutex()
    private val homeDiscoverRecommendMutex = Mutex()
    private val failoverMutex = Mutex()

    fun invalidateRecommendedCache() {
        cachedRecommendedItems = null
        cachedRecommendedLevel = null
        cachedRecommendedUrl = null
        cachedRecommendedFullScanComplete = false
        cachedHomeDiscoverRecommendItems = null
        cachedHomeDiscoverRecommendLevel = null
        cachedHomeDiscoverRecommendUrl = null
    }

    /** 内存中是否已有该等级的推荐列表（含首页快速预览产生的部分缓存） */
    suspend fun hasRecommendedCache(level: Int = 9): Boolean =
        !peekRecommendedCache(level).isNullOrEmpty()

    /** 完整深扫是否已完成，推荐 Tab 可直接命中缓存 */
    suspend fun hasWarmRecommendedCache(level: Int = 9): Boolean {
        if (!hasRecommendedCache(level)) return false
        return cachedRecommendedFullScanComplete && !cachedRecommendedItems.isNullOrEmpty()
    }

    suspend fun peekRecommendedCache(level: Int = 9): List<MacCmsVodItem>? {
        val baseUrl = getServerUrl()
        if (cachedRecommendedLevel == level && cachedRecommendedUrl == baseUrl) {
            return cachedRecommendedItems
        }
        return null
    }

    /** 推荐 Tab：一次返回全量列表，避免分页循环 */
    suspend fun fetchAllRecommendedList(
        level: Int = 9,
        forceRefresh: Boolean = false
    ): MacCmsCategoryFetchResult {
        if (forceRefresh) invalidateRecommendedCache()
        val needFullScan = forceRefresh || !hasWarmRecommendedCache(level)
        val all = fetchAllRecommendedLevel9(level = level, fullScan = needFullScan)
        return MacCmsCategoryFetchResult(items = all, total = all.size)
    }

    /** 首页预览加载后后台预热，进入推荐 Tab 时可直接读缓存 */
    suspend fun preloadRecommendedFullList(level: Int = 9) {
        if (hasWarmRecommendedCache(level)) return
        fetchAllRecommendedLevel9(level = level, fullScan = true)
    }

    /** 拉取并缓存全部推荐9视频；优先走网页筛选页（与模板 level="9" 一致） */
    private suspend fun fetchAllRecommendedLevel9(level: Int, fullScan: Boolean): List<MacCmsVodItem> =
        recommendedFetchMutex.withLock {
            fetchAllRecommendedLevel9Locked(level, fullScan)
        }

    private suspend fun fetchAllRecommendedLevel9Locked(level: Int, fullScan: Boolean): List<MacCmsVodItem> {
        val baseUrl = getServerUrl()
        if (
            cachedRecommendedItems != null &&
            cachedRecommendedLevel == level &&
            cachedRecommendedUrl == baseUrl &&
            (!fullScan || cachedRecommendedFullScanComplete)
        ) {
            return cachedRecommendedItems!!
        }

        if (!fullScan) {
            return fetchRecommendedQuick(level, baseUrl)
        }

        val firstResponse = fetchVodList(
            MacCmsFilterParams(
                level = level,
                sort = MacCmsSortOption.LATEST,
                page = 1,
                pageSize = RECOMMENDED_FETCH_PAGE_SIZE
            )
        )
        if (firstResponse.code != 1) {
            return cachedRecommendedItems.orEmpty()
        }

        val apiTotal = firstResponse.total
        val levelFilterBroken = isRecommendedLevelFilterBroken(apiTotal)
        val sorted = when {
            levelFilterBroken -> fetchRecommendedLevelBrokenScan(
                baseUrl = baseUrl,
                level = level,
                firstPage = firstResponse.list,
                fullScan = fullScan,
                existing = if (fullScan && cachedRecommendedUrl == baseUrl) cachedRecommendedItems else null
            )
            apiTotal in 1..RECOMMENDED_SERVER_FILTER_MAX_TOTAL ->
                fetchRecommendedServerFiltered(baseUrl, level, apiTotal, firstResponse.list)
            else -> fetchRecommendedLevelBrokenScan(
                baseUrl = baseUrl,
                level = level,
                firstPage = firstResponse.list,
                fullScan = fullScan,
                existing = if (fullScan && cachedRecommendedUrl == baseUrl) cachedRecommendedItems else null
            )
        }

        // 并行快速预览不得覆盖已完成的完整扫描结果
        if (cachedRecommendedFullScanComplete && !fullScan) {
            return cachedRecommendedItems.orEmpty()
        }

        val merged = linkedMapOf<Int, MacCmsVodItem>()
        sorted.forEach { merged[it.vodId] = it }
        mergeShowPageRecommendations(baseUrl, level, merged)
        val complete = merged.values.sortedWith(recommendedSortComparator)

        cachedRecommendedItems = complete
        cachedRecommendedLevel = level
        cachedRecommendedUrl = baseUrl
        cachedRecommendedFullScanComplete = fullScan || cachedRecommendedFullScanComplete
        return complete
    }

    /**
     * 首页预览走采集接口 `level=9`（此前可用的路径）。
     * `/vod/show/level/9.html` 常缺条目，只作补漏，不当唯一数据源。
     */
    private suspend fun fetchRecommendedQuick(level: Int, baseUrl: String): List<MacCmsVodItem> {
        val firstResponse = fetchRecommendedProvidePage(level)
        if (firstResponse.code != 1) {
            return cachedRecommendedItems.orEmpty()
        }
        if (firstResponse.list.isEmpty() && firstResponse.total <= 0) {
            val showOnly = linkedMapOf<Int, MacCmsVodItem>()
            mergeShowPageRecommendations(baseUrl, level, showOnly)
            val sorted = showOnly.values.sortedWith(recommendedSortComparator)
            cacheRecommendedResult(level, baseUrl, sorted, fullScanComplete = false)
            return sorted
        }

        val collected = linkedMapOf<Int, MacCmsVodItem>()
        val levelFromList = firstResponse.list.filter { it.vodLevel == level }
        if (levelFromList.isNotEmpty()) {
            absorbRecommendedListRows(baseUrl, levelFromList, collected)
        }

        val apiTotal = firstResponse.total
        val serverFilterLooksValid = apiTotal in 1..RECOMMENDED_SERVER_FILTER_MAX_TOTAL
        if (serverFilterLooksValid) {
            if (collected.isEmpty()) {
                absorbRecommendedListRows(baseUrl, firstResponse.list, collected)
            }
            var page = 2
            while (collected.size < apiTotal && page <= RECOMMENDED_MAX_PAGES) {
                val more = fetchVodList(
                    MacCmsFilterParams(
                        level = level,
                        sort = MacCmsSortOption.LATEST,
                        page = page,
                        pageSize = RECOMMENDED_FETCH_PAGE_SIZE
                    )
                )
                if (more.code != 1 || more.list.isEmpty()) break
                val matched = more.list.filter { row ->
                    row.vodLevel == null || row.vodLevel == 0 || row.vodLevel == level
                }
                absorbRecommendedListRows(
                    baseUrl,
                    if (levelFromList.isNotEmpty()) {
                        more.list.filter { it.vodLevel == level }.ifEmpty { matched }
                    } else {
                        matched.ifEmpty { more.list }
                    },
                    collected
                )
                if (more.list.size < RECOMMENDED_FETCH_PAGE_SIZE) break
                page++
            }
        }

        if (collected.isEmpty()) {
            absorbLevelMatchedRows(
                baseUrl = baseUrl,
                level = level,
                rows = firstResponse.list.take(RECOMMENDED_QUICK_DETAIL_LIMIT),
                collected = collected
            )
        }

        mergeShowPageRecommendations(baseUrl, level, collected)
        val sorted = collected.values.sortedWith(recommendedSortComparator)
        cacheRecommendedResult(level, baseUrl, sorted, fullScanComplete = false)
        return sorted
    }

    /** 优先 videolist（含 vod_level）；否则 ac=list&level=9。不把未筛选的最新列表当成推荐。 */
    private suspend fun fetchRecommendedProvidePage(level: Int): MacCmsListResponse {
        val videoList = fetchProvideByAc(ac = "videolist", level = level)
        if (videoList.code == 1 && videoList.list.any { it.vodLevel == level }) {
            return videoList
        }
        return fetchVodList(
            MacCmsFilterParams(
                level = level,
                sort = MacCmsSortOption.LATEST,
                page = 1,
                pageSize = RECOMMENDED_FETCH_PAGE_SIZE
            )
        )
    }

    private suspend fun fetchProvideByAc(
        ac: String,
        level: Int,
        page: Int = 1,
        pageSize: Int = RECOMMENDED_FETCH_PAGE_SIZE
    ): MacCmsListResponse {
        val baseUrl = getServerUrl()
        if (baseUrl.isBlank()) {
            return MacCmsListResponse(code = 0, msg = "未配置 MacCMS 服务器")
        }
        return try {
            val size = pageSize.coerceIn(1, 100)
            val pg = page.coerceAtLeast(1)
            val url = "$baseUrl/api.php/provide/vod/?ac=$ac&pg=$pg&pagesize=$size&level=$level"
            val response = macCmsApi.fetchVodList(url)
            if (!response.isSuccessful) {
                return MacCmsListResponse(code = 0, msg = MacCmsErrorMessages.httpFailure(response.code()))
            }
            val body = response.body() ?: MacCmsListResponse(code = 0, msg = "空响应")
            body.copy(list = body.list.map { resolveItemAssets(baseUrl, it) })
        } catch (e: Exception) {
            MacCmsListResponse(code = 0, msg = MacCmsErrorMessages.fromThrowable(e, "加载失败"))
        }
    }

    private fun cacheRecommendedResult(
        level: Int,
        baseUrl: String,
        items: List<MacCmsVodItem>,
        fullScanComplete: Boolean
    ) {
        cachedRecommendedItems = items
        cachedRecommendedLevel = level
        cachedRecommendedUrl = baseUrl
        cachedRecommendedFullScanComplete = fullScanComplete
    }

    /** 采集接口未按 level 筛选时（total≈全库），通过详情接口在客户端识别推荐等级 */
    private fun isRecommendedLevelFilterBroken(apiTotal: Int): Boolean =
        apiTotal > RECOMMENDED_SERVER_FILTER_MAX_TOTAL

    /**
     * 拉取网页筛选页 `/vod/show/level/N.html`，与模板 `{maccms:vod level="N"}` 同源。
     * 解析 vod_id 后批量走 provide detail 补全封面与字段。
     */
    private suspend fun fetchRecommendedFromShowPage(
        baseUrl: String,
        level: Int
    ): List<MacCmsVodItem>? {
        val normalizedBase = macCmsPreferences.normalizeBaseUrl(baseUrl).trimEnd('/')
        if (normalizedBase.isBlank()) return null

        val showUrls = listOf(
            "$normalizedBase/index.php/vod/show/level/$level.html",
            "$normalizedBase/index.php/vod/show/by/time/level/$level.html",
            "$normalizedBase/vodshow/level/$level.html"
        )
        var html = ""
        for (showUrl in showUrls) {
            html = fetchHttpText(showUrl)?.take(SHOW_PAGE_HTML_MAX_CHARS).orEmpty()
            if (html.isNotBlank() && SHOW_PAGE_VOD_ID_PATTERN.containsMatchIn(html)) break
        }
        if (html.isBlank()) return null

        val vodIds = linkedSetOf<Int>()
        for (match in SHOW_PAGE_VOD_ID_PATTERN.findAll(html)) {
            if (vodIds.size >= SHOW_PAGE_MAX_VOD_IDS) break
            val id = match.groupValues[1].toIntOrNull() ?: continue
            if (id > 0) vodIds.add(id)
        }
        if (vodIds.isEmpty()) return null

        val detailMap = fetchVodRowsByDetailIds(
            baseUrl = normalizedBase,
            ids = vodIds.toList(),
            chunkSize = RECOMMENDED_DETAIL_CHUNK_SIZE
        )
        val items = vodIds.mapNotNull { id ->
            val detail = detailMap[id] ?: return@mapNotNull null
            if (detail.vodLevel != null && detail.vodLevel != level) return@mapNotNull null
            resolveItemAssets(normalizedBase, detail)
        }
        return items.takeIf { it.isNotEmpty() }
    }

    private suspend fun mergeShowPageRecommendations(
        baseUrl: String,
        level: Int,
        collected: LinkedHashMap<Int, MacCmsVodItem>
    ) {
        fetchRecommendedFromShowPage(baseUrl, level).orEmpty().forEach { item ->
            if (!collected.containsKey(item.vodId)) {
                collected[item.vodId] = item
            }
        }
    }

    /**
     * 服务端 level 参数未生效时的扫描：
     * - 快速模式（首页）：仅降序扫前几页，凑够预览条数即停
     * - 完整模式（推荐页）：降序 + 升序深扫，补全全部推荐9
     */
    private suspend fun fetchRecommendedLevelBrokenScan(
        baseUrl: String,
        level: Int,
        firstPage: List<MacCmsVodItem>,
        fullScan: Boolean,
        existing: List<MacCmsVodItem>? = null
    ): List<MacCmsVodItem> {
        val collected = linkedMapOf<Int, MacCmsVodItem>()
        existing.orEmpty().forEach { item -> collected[item.vodId] = item }

        if (fullScan) {
            scanProvidePagesForLevel(
                baseUrl = baseUrl,
                level = level,
                sortAscending = false,
                collected = collected,
                firstPage = if (collected.isEmpty()) firstPage else null,
                maxPages = RECOMMENDED_DESC_SCAN_MAX_PAGES,
                idlePageLimit = RECOMMENDED_DESC_IDLE_PAGE_LIMIT,
                stopWhenCount = null
            )
        } else {
            scanProvidePagesForLevel(
                baseUrl = baseUrl,
                level = level,
                sortAscending = false,
                collected = collected,
                firstPage = if (collected.isEmpty()) firstPage else null,
                maxPages = RECOMMENDED_FAST_SCAN_MAX_PAGES,
                idlePageLimit = RECOMMENDED_FAST_IDLE_PAGE_LIMIT,
                stopWhenCount = RECOMMENDED_FAST_STOP_COUNT
            )
        }

        if (fullScan) {
            scanAscSupplementPageRanges(baseUrl, level, collected)
        }

        if (fullScan) {
            return finalizeRecommendedList(baseUrl, level, collected)
        }
        return collected.values.sortedWith(recommendedSortComparator)
    }

    /** 升序补扫关键页码区间（早期条目 + 后部页码如 47045 所在第 172 页） */
    private suspend fun scanAscSupplementPageRanges(
        baseUrl: String,
        level: Int,
        collected: LinkedHashMap<Int, MacCmsVodItem>
    ) {
        for (range in RECOMMENDED_ASC_SUPPLEMENT_PAGE_RANGES) {
            for (page in range) {
                val response = fetchVodList(
                    MacCmsFilterParams(
                        level = level,
                        sort = MacCmsSortOption.LATEST,
                        sortAscending = true,
                        page = page,
                        pageSize = RECOMMENDED_FETCH_PAGE_SIZE
                    )
                )
                if (response.code != 1 || response.list.isEmpty()) continue
                absorbLevelMatchedRows(baseUrl, level, response.list, collected)
            }
        }
    }

    private suspend fun scanProvidePagesForLevel(
        baseUrl: String,
        level: Int,
        sortAscending: Boolean,
        collected: LinkedHashMap<Int, MacCmsVodItem>,
        firstPage: List<MacCmsVodItem>?,
        maxPages: Int,
        idlePageLimit: Int?,
        stopWhenCount: Int? = null
    ) {
        var page = 1
        var idlePages = 0
        while (page <= maxPages) {
            if (stopWhenCount != null && collected.size >= stopWhenCount) break
            if (idlePageLimit != null && idlePages >= idlePageLimit) break
            val rows = if (page == 1 && firstPage != null) {
                firstPage
            } else {
                val response = fetchVodList(
                    MacCmsFilterParams(
                        level = level,
                        sort = MacCmsSortOption.LATEST,
                        sortAscending = sortAscending,
                        page = page,
                        pageSize = RECOMMENDED_FETCH_PAGE_SIZE
                    )
                )
                if (response.code != 1 || response.list.isEmpty()) break
                response.list
            }
            val beforeSize = collected.size
            absorbLevelMatchedRows(baseUrl, level, rows, collected)
            idlePages = if (collected.size == beforeSize) idlePages + 1 else 0
            if (rows.size < RECOMMENDED_FETCH_PAGE_SIZE) break
            page++
        }
    }

    private suspend fun absorbLevelMatchedRows(
        baseUrl: String,
        level: Int,
        rows: List<MacCmsVodItem>,
        collected: LinkedHashMap<Int, MacCmsVodItem>
    ) {
        if (rows.isEmpty()) return
        val needDetail = mutableListOf<MacCmsVodItem>()
        for (row in rows) {
            when (row.vodLevel) {
                level -> collected[row.vodId] = resolveItemAssets(baseUrl, row)
                null, 0 -> needDetail.add(row)
                else -> Unit
            }
        }
        if (needDetail.isEmpty()) return
        val detailMap = fetchVodRowsByDetailIds(
            baseUrl = baseUrl,
            ids = needDetail.map { it.vodId },
            chunkSize = RECOMMENDED_DETAIL_CHUNK_SIZE
        )
        for (row in needDetail) {
            val detail = detailMap[row.vodId] ?: continue
            if (detail.vodLevel != level) continue
            collected[detail.vodId] = resolveItemAssets(
                baseUrl,
                mergeListRowWithDetail(row, detail)
            )
        }
    }

    /** 服务端 level 筛选生效：直接信任列表，不拉详情，分页直到凑齐 total */
    private suspend fun fetchRecommendedServerFiltered(
        baseUrl: String,
        level: Int,
        apiTotal: Int,
        firstPage: List<MacCmsVodItem>
    ): List<MacCmsVodItem> {
        val collected = linkedMapOf<Int, MacCmsVodItem>()
        absorbRecommendedListRows(baseUrl, firstPage, collected)

        if (collected.size < apiTotal) {
            val exactSize = apiTotal.coerceIn(1, RECOMMENDED_FETCH_PAGE_SIZE)
            val exactResponse = fetchVodList(
                MacCmsFilterParams(
                    level = level,
                    sort = MacCmsSortOption.LATEST,
                    page = 1,
                    pageSize = exactSize
                )
            )
            if (exactResponse.code == 1) {
                absorbRecommendedListRows(baseUrl, exactResponse.list, collected)
            }
        }

        var page = 2
        while (collected.size < apiTotal && page <= RECOMMENDED_MAX_PAGES) {
            val response = fetchVodList(
                MacCmsFilterParams(
                    level = level,
                    sort = MacCmsSortOption.LATEST,
                    page = page,
                    pageSize = RECOMMENDED_FETCH_PAGE_SIZE
                )
            )
            if (response.code != 1 || response.list.isEmpty()) break
            absorbRecommendedListRows(baseUrl, response.list, collected)
            if (collected.size >= apiTotal) break
            page++
        }

        supplementRecommendedGaps(baseUrl, level, apiTotal, collected)

        return finalizeRecommendedList(baseUrl, level, collected)
    }

    /** 合并 REST 按推荐等级排序的结果，补回采集接口因播放器过滤遗漏的条目 */
    private suspend fun finalizeRecommendedList(
        baseUrl: String,
        level: Int,
        collected: LinkedHashMap<Int, MacCmsVodItem>
    ): List<MacCmsVodItem> {
        mergeRecommendedFromRestLevelOrder(baseUrl, level, collected)
        return collected.values.sortedWith(recommendedSortComparator)
    }

    /**
     * REST get_list 按 vod_level 降序分页，再用 get_detail 校验等级。
     * 采集接口 total 会受播放器过滤影响（后台 24 条可能只返回 22），此路径可补全。
     */
    private suspend fun mergeRecommendedFromRestLevelOrder(
        baseUrl: String,
        level: Int,
        collected: LinkedHashMap<Int, MacCmsVodItem>,
        maxPages: Int = Int.MAX_VALUE
    ) {
        var offset = 0
        val limit = REST_RECOMMENDED_LEVEL_PAGE_SIZE
        var pagesWithoutTargetLevel = 0
        var pages = 0
        while (pages < maxPages && pagesWithoutTargetLevel < 2 && offset < REST_RECOMMENDED_LEVEL_SCAN_MAX) {
            val rows = fetchRestVodListRows(baseUrl, offset, limit, orderby = "level")
            if (rows.isEmpty()) break

            var foundTargetLevelOnPage = false
            for (row in rows) {
                if (collected.containsKey(row.vodId)) {
                    foundTargetLevelOnPage = true
                    continue
                }
                val item = fetchVodDetailFromRest(baseUrl, row.vodId) ?: continue
                if (item.vodLevel == level) {
                    collected[item.vodId] = resolveItemAssets(baseUrl, item)
                    foundTargetLevelOnPage = true
                }
            }
            if (!foundTargetLevelOnPage) {
                pagesWithoutTargetLevel++
            } else {
                pagesWithoutTargetLevel = 0
            }
            offset += limit
            pages++
        }
    }

    /** 补齐列表接口遗漏的推荐条目（如 47045 因播放器过滤未出现在采集列表中） */
    private suspend fun supplementRecommendedGaps(
        baseUrl: String,
        level: Int,
        apiTotal: Int,
        collected: LinkedHashMap<Int, MacCmsVodItem>
    ) {
        if (collected.size >= apiTotal) return

        paginateRecommendedInto(
            baseUrl = baseUrl,
            level = level,
            collected = collected,
            sortAscending = true,
            stopWhenComplete = true,
            apiTotal = apiTotal
        )
        if (collected.size >= apiTotal) return

        fetchRecommendedSingleItemPages(baseUrl, level, apiTotal, collected, sortAscending = false)
        if (collected.size >= apiTotal) return

        fetchRecommendedSingleItemPages(baseUrl, level, apiTotal, collected, sortAscending = true)
    }

    private suspend fun fetchRecommendedSingleItemPages(
        baseUrl: String,
        level: Int,
        apiTotal: Int,
        collected: LinkedHashMap<Int, MacCmsVodItem>,
        sortAscending: Boolean
    ) {
        val maxPages = (apiTotal + 5).coerceIn(1, 500)
        for (page in 1..maxPages) {
            if (collected.size >= apiTotal) break
            val response = fetchVodList(
                MacCmsFilterParams(
                    level = level,
                    sort = MacCmsSortOption.LATEST,
                    sortAscending = sortAscending,
                    page = page,
                    pageSize = 1
                )
            )
            if (response.code != 1) continue
            if (response.list.isNotEmpty()) {
                absorbRecommendedListRows(baseUrl, response.list, collected)
            }
        }
    }

    private suspend fun paginateRecommendedInto(
        baseUrl: String,
        level: Int,
        collected: LinkedHashMap<Int, MacCmsVodItem>,
        sortAscending: Boolean,
        stopWhenComplete: Boolean,
        apiTotal: Int
    ) {
        var page = 1
        while (page <= RECOMMENDED_MAX_PAGES) {
            if (stopWhenComplete && collected.size >= apiTotal) break
            val response = fetchVodList(
                MacCmsFilterParams(
                    level = level,
                    sort = MacCmsSortOption.LATEST,
                    sortAscending = sortAscending,
                    page = page,
                    pageSize = RECOMMENDED_FETCH_PAGE_SIZE
                )
            )
            if (response.code != 1 || response.list.isEmpty()) break
            absorbRecommendedListRows(baseUrl, response.list, collected)
            if (stopWhenComplete && collected.size >= apiTotal) break
            if (response.list.size < RECOMMENDED_FETCH_PAGE_SIZE && !stopWhenComplete) break
            page++
        }
    }

    /** REST 详情不走采集接口的播放器过滤 */
    private suspend fun fetchRestVodListRows(
        baseUrl: String,
        offset: Int,
        limit: Int,
        orderby: String = "time"
    ): List<MacCmsVodItem> {
        return runCatching {
            val url = "$baseUrl/api.php/vod/get_list/?offset=$offset&limit=$limit&orderby=$orderby"
            val response = macCmsApi.fetchRestVodList(url)
            if (!response.isSuccessful) return@runCatching emptyList()
            val body = response.body() ?: return@runCatching emptyList()
            if (body.code != 1) return@runCatching emptyList()
            body.info?.rows.orEmpty()
        }.getOrDefault(emptyList())
    }

    private suspend fun fetchVodDetailFromRest(baseUrl: String, vodId: Int): MacCmsVodItem? {
        return runCatching {
            val url = "$baseUrl/api.php/vod/get_detail/?vod_id=$vodId"
            val response = macCmsApi.fetchRestVodDetail(url)
            if (!response.isSuccessful) return@runCatching null
            val body = response.body() ?: return@runCatching null
            if (body.code != 1) return@runCatching null
            body.info?.firstOrNull()
        }.getOrNull()
    }

    private fun prepareListForDisplay(baseUrl: String, rows: List<MacCmsVodItem>): List<MacCmsVodItem> =
        rows.map { resolveItemAssets(baseUrl, it) }

    private fun absorbRecommendedListRows(
        baseUrl: String,
        rows: List<MacCmsVodItem>,
        collected: LinkedHashMap<Int, MacCmsVodItem>
    ) {
        rows.forEach { row ->
            collected[row.vodId] = resolveItemAssets(baseUrl, row)
        }
    }

    private val recommendedSortComparator =
        compareByDescending<MacCmsVodItem> { vodTimeMs(it.vodTime) }
            .thenByDescending { it.vodId }

    companion object {
        /** 与 MacCMS 模板页 `/vod/show/level/N.html` 中详情链接一致 */
        private val SHOW_PAGE_VOD_ID_PATTERN = Regex("""vod/detail/id/(\d+)""")
        private const val SHOW_PAGE_HTML_MAX_CHARS = 512_000
        private const val SHOW_PAGE_MAX_VOD_IDS = 500
        /** 服务端 level 筛选生效时，total 通常较小 */
        private const val RECOMMENDED_SERVER_FILTER_MAX_TOTAL = 200
        private const val RECOMMENDED_FETCH_PAGE_SIZE = 100
        /** V2 文档 limit 上限 500；一次拉满，避免推荐漏片 */
        private const val HOME_DISCOVER_RECOMMEND_V2_LIMIT = 500
        private const val HOME_DISCOVER_RECOMMEND_V2_MAX_PAGES = 4
        private const val HOME_DISCOVER_RECOMMEND_HARD_MAX = 2000
        /** 低于此数量时再用模板页补漏 */
        private const val HOME_DISCOVER_RECOMMEND_SOFT_MIN = 1
        private const val RECOMMENDED_MAX_PAGES = 20
        private const val RECOMMENDED_DESC_SCAN_MAX_PAGES = 50
        private const val RECOMMENDED_DESC_IDLE_PAGE_LIMIT = 15
        /** 首页快速预览：只扫前几页，凑够条数即停 */
        private const val RECOMMENDED_FAST_SCAN_MAX_PAGES = 15
        private const val RECOMMENDED_FAST_IDLE_PAGE_LIMIT = 6
        /** 手机/首页快速探测：无数据时尽快结束 */
        private const val RECOMMENDED_QUICK_SCAN_MAX_PAGES = 3
        private const val RECOMMENDED_QUICK_IDLE_PAGE_LIMIT = 2
        private const val RECOMMENDED_FAST_STOP_COUNT = 12
        private const val RECOMMENDED_QUICK_DETAIL_LIMIT = 20
        /** 升序补扫区间：前部早期推荐 + 后部页码（实测 47045 在第 172 页） */
        private val RECOMMENDED_ASC_SUPPLEMENT_PAGE_RANGES = listOf(1..8, 155..195)
        private const val RECOMMENDED_DETAIL_CHUNK_SIZE = 20
        private const val REST_RECOMMENDED_LEVEL_PAGE_SIZE = 50
        private const val REST_RECOMMENDED_LEVEL_SCAN_MAX = 1000
        private const val VOD_DETAIL_CACHE_MAX = 300
    }

    suspend fun fetchLatestForType(
        typeId: Int,
        limit: Int = 10,
        enrichDetail: Boolean = true
    ): MacCmsCategoryFetchResult {
        val response = fetchVodList(
            MacCmsFilterParams(
                typeId = typeId,
                sort = MacCmsSortOption.LATEST,
                page = 1,
                pageSize = limit
            )
        )
        if (response.code != 1) {
            return MacCmsCategoryFetchResult(
                items = emptyList(),
                total = 0,
                error = response.msg
            )
        }
        val sorted = response.list
            .sortedByDescending { vodTimeMs(it.vodTime) }
            .take(limit)
        val displayItems = if (enrichDetail) {
            enrichWithDetail(baseUrl = getServerUrl(), rows = sorted)
        } else {
            prepareListForDisplay(baseUrl = getServerUrl(), rows = sorted)
        }
        return MacCmsCategoryFetchResult(items = displayItems, total = response.total)
    }

    suspend fun fetchFilterResults(
        typeIds: List<Int>,
        params: MacCmsFilterParams,
        allowedTypeIds: Set<Int>? = null
    ): MacCmsListResponse {
        val filterState = MacCmsFilterSupport.FilterState(
            typeIds = typeIds,
            plot = params.vodClass,
            area = params.area,
            lang = params.lang,
            year = params.year,
            sort = params.sort
        )
        val result = advanceFilterCatalog(
            filter = filterState,
            continuation = null,
            targetSortedCount = params.page * params.pageSize,
            allowedTypeIds = allowedTypeIds
        )
        val start = (params.page - 1) * params.pageSize
        val pageItems = result.sorted.drop(start).take(params.pageSize)
        val total = if (MacCmsFilterSupport.filterListTotalUsesClientCount(
                filterState.plot, filterState.area, filterState.lang
            )
        ) {
            result.sorted.size
        } else {
            result.apiTotalSum.coerceAtLeast(result.sorted.size)
        }
        val pageCount = if (params.pageSize > 0) {
            ((total + params.pageSize - 1) / params.pageSize).coerceAtLeast(1)
        } else 1
        return MacCmsListResponse(
            code = 1,
            list = pageItems,
            total = total,
            page = params.page,
            pagecount = pageCount
        )
    }

    /**
     * 按波次合并 ac=list，本地过滤排序；达到 targetSortedCount 后可暂停续拉。
     * 与参考项目 advanceFilterCatalog 对齐。
     */
    suspend fun advanceFilterCatalog(
        filter: MacCmsFilterSupport.FilterState,
        continuation: FilterCatalogContinuation?,
        targetSortedCount: Int,
        allowedTypeIds: Set<Int>? = null
    ): FilterCatalogResult {
        val allow = allowedTypeIds ?: filter.typeIds.toSet()
        if (allow.isEmpty()) {
            val empty = createEmptyFilterContinuation(filter.typeIds)
            return FilterCatalogResult(empty, emptyList(), 0, true)
        }

        val state = continuation ?: createEmptyFilterContinuation(filter.typeIds)
        val pagesize = MacCmsFilterSupport.FILTER_FETCH_PAGE_SIZE
        val maxPg = MacCmsFilterSupport.FILTER_MAX_PAGES_PER_TYPE
        val pool = state.pool
        val seen = state.seen
        val exhausted = state.exhausted

        fun mergeBatch(batch: List<MacCmsVodItem>) {
            for (row in batch) {
                if (row.typeId !in allow) continue
                if (row.vodId in seen) continue
                if (!MacCmsFilterSupport.rowMatchesFiltersListMerge(row, filter)) continue
                seen.add(row.vodId)
                pool.add(row)
            }
        }

        fun totalForUi(sortedLen: Int): Int =
            if (MacCmsFilterSupport.filterListTotalUsesClientCount(filter.plot, filter.area, filter.lang)) {
                sortedLen
            } else if (state.apiTotalSum > 0) {
                state.apiTotalSum
            } else {
                sortedLen
            }

        suspend fun enrichPoolThenStrictPrune() {
            if (!MacCmsFilterSupport.needsFilterDetailEnrichment(
                    filter.plot, filter.area, filter.lang, filter.year
                )
            ) {
                // 即便列表已有字段，也要剔除未命中项（避免凑够条数提前返回时混入）
                val kept = pool.filter { MacCmsFilterSupport.rowMatchesFiltersStrict(it, filter) }
                pool.clear()
                pool.addAll(kept)
                seen.clear()
                kept.forEach { seen.add(it.vodId) }
                return
            }
            val need = mutableSetOf<Int>()
            for (r in pool) {
                if (filter.plot.isNotBlank() && r.vodClass.isNullOrBlank()) need.add(r.vodId)
                if (filter.area.isNotBlank() && r.vodArea.isNullOrBlank()) need.add(r.vodId)
                if (filter.lang.isNotBlank() && r.vodLang.isNullOrBlank()) need.add(r.vodId)
                if (filter.year.isNotBlank() && r.vodYear.isNullOrBlank()) need.add(r.vodId)
            }
            if (need.isNotEmpty()) {
                val baseUrl = getServerUrl()
                val detailMap = fetchVodRowsByDetailIds(baseUrl, need.toList())
                for (i in pool.indices) {
                    val detail = detailMap[pool[i].vodId] ?: continue
                    pool[i] = mergeListRowWithDetail(pool[i], resolveItemAssets(baseUrl, detail))
                }
            }
            val kept = pool.filter { MacCmsFilterSupport.rowMatchesFiltersStrict(it, filter) }
            pool.clear()
            pool.addAll(kept)
            seen.clear()
            kept.forEach { seen.add(it.vodId) }
        }

        suspend fun finish(exhaustedAll: Boolean): FilterCatalogResult {
            enrichPoolThenStrictPrune()
            val sorted = MacCmsFilterSupport.sortFiltered(pool, filter.sort)
            val poolCap = targetSortedCount
                .coerceAtLeast(MacCmsFilterSupport.FILTER_UI_PAGE_SIZE)
                .coerceAtMost(MacCmsFilterSupport.FILTER_CATALOG_POOL_CAP)
            return FilterCatalogResult(
                continuation = state,
                sorted = sorted.take(poolCap.coerceAtMost(sorted.size)),
                apiTotalSum = totalForUi(sorted.size),
                exhaustedAll = exhaustedAll
            )
        }

        suspend fun hasEnoughSorted(): Boolean {
            enrichPoolThenStrictPrune()
            return MacCmsFilterSupport.sortFiltered(pool, filter.sort).size >= targetSortedCount
        }

        for (pg in state.nextPg..maxPg) {
            val activeTypes = filter.typeIds.filter { exhausted[it] != true }
            if (activeTypes.isEmpty()) {
                state.nextPg = pg
                return finish(true)
            }

            for (typeId in activeTypes) {
                val response = fetchVodList(
                    MacCmsFilterParams(
                        typeId = typeId,
                        area = filter.area,
                        lang = filter.lang,
                        year = filter.year,
                        vodClass = filter.plot,
                        sort = MacCmsSortOption.LATEST,
                        page = pg,
                        pageSize = pagesize
                    )
                )
                if (response.code != 1) {
                    exhausted[typeId] = true
                    continue
                }
                if (!state.totalsCaptured &&
                    !MacCmsFilterSupport.filterListTotalUsesClientCount(
                        filter.plot, filter.area, filter.lang
                    )
                ) {
                    if (response.total > 0) state.apiTotalSum += response.total
                }
                val batch = response.list
                mergeBatch(batch)
                if (typeId !in state.typePageCount) {
                    state.typePageCount[typeId] = MacCmsFilterSupport.resolveFilterTypePageCount(
                        pagecount = response.pagecount,
                        total = response.total,
                        batchSize = batch.size,
                        requestedPageSize = pagesize
                    )
                }
                val typePages = state.typePageCount[typeId] ?: 1
                if (MacCmsFilterSupport.isFilterTypePageExhausted(pg, batch.size, typePages)) {
                    exhausted[typeId] = true
                }
                if (hasEnoughSorted()) {
                    state.nextPg = pg + 1
                    state.totalsCaptured = true
                    return finish(filter.typeIds.all { exhausted[it] == true })
                }
            }
            state.totalsCaptured = true

            state.nextPg = pg + 1
            if (hasEnoughSorted()) {
                return finish(filter.typeIds.all { exhausted[it] == true })
            }
            if (filter.typeIds.all { exhausted[it] == true }) {
                return finish(true)
            }
        }

        return finish(filter.typeIds.all { exhausted[it] == true })
    }

    suspend fun fetchVodList(params: MacCmsFilterParams): MacCmsListResponse {
        val baseUrl = getServerUrl()
        if (baseUrl.isBlank()) {
            return MacCmsListResponse(code = 0, msg = "未配置 MacCMS 服务器")
        }

        return try {
            val response = macCmsApi.fetchVodList(buildListUrl(baseUrl, params))
            if (!response.isSuccessful) {
                return MacCmsListResponse(
                    code = 0,
                    msg = MacCmsErrorMessages.httpFailure(response.code())
                )
            }
            val body = response.body() ?: MacCmsListResponse(code = 0, msg = "空响应")
            body.copy(list = body.list.map { resolveItemAssets(baseUrl, it) })
        } catch (e: Exception) {
            MacCmsListResponse(code = 0, msg = MacCmsErrorMessages.fromThrowable(e, "加载失败"))
        }
    }

    suspend fun getPlayerParseEndpoints(forceRefresh: Boolean = false): List<String> {
        val baseUrl = macCmsPreferences.normalizeBaseUrl(getServerUrl())
        if (baseUrl.isBlank()) return emptyList()
        if (!forceRefresh &&
            cachedPlayerParseEndpoints.isNotEmpty() &&
            cachedPlayerConfigBaseUrl == baseUrl
        ) {
            return cachedPlayerParseEndpoints
        }
        refreshPlayerShowNames(baseUrl)
        return cachedPlayerParseEndpoints
    }

    suspend fun getPlayerShowNames(forceRefresh: Boolean = false): Map<String, String> {
        val baseUrl = macCmsPreferences.normalizeBaseUrl(getServerUrl())
        if (baseUrl.isBlank()) return emptyMap()
        if (!forceRefresh &&
            cachedPlayerShowNames.isNotEmpty() &&
            cachedPlayerConfigBaseUrl == baseUrl
        ) {
            return cachedPlayerShowNames
        }
        return refreshPlayerShowNames(baseUrl)
    }

    private suspend fun refreshPlayerShowNames(baseUrl: String): Map<String, String> {
        return withContext(Dispatchers.IO) {
            val normalizedBase = macCmsPreferences.normalizeBaseUrl(baseUrl)
            if (normalizedBase.isBlank()) return@withContext emptyMap()

            val candidateUrls = listOf(
                "${normalizedBase.trimEnd('/')}/static/js/playerconfig.js",
                "${normalizedBase.trimEnd('/')}/static_new/js/playerconfig.js"
            )

            for (url in candidateUrls) {
                val configs = fetchPlayerConfigsFromUrl(url)
                if (configs.isNotEmpty()) {
                    cachedPlayerShowNames = configs.mapValues { (_, config) -> config.show }
                        .filterValues { it.isNotBlank() }
                    cachedPlayerParseEndpoints = configs.values
                        .filter { it.ps && it.parse.isNotBlank() }
                        .map { it.parse }
                        .distinct()
                    cachedPlayerConfigBaseUrl = normalizedBase
                    return@withContext cachedPlayerShowNames
                }
            }
            emptyMap()
        }
    }

    private fun fetchPlayerConfigsFromUrl(url: String): Map<String, com.lemon.yingshi.tv.data.remote.parser.MacCmsPlayerLineConfig> {
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36")
                .get()
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyMap()
                MacCmsPlayerConfigParser.parsePlayerConfigs(response.body?.string().orEmpty())
            }
        }.getOrDefault(emptyMap())
    }

    private fun fetchPlayerShowNamesFromUrl(url: String): Map<String, String> =
        fetchPlayerConfigsFromUrl(url).mapValues { (_, config) -> config.show }.filterValues { it.isNotBlank() }

    suspend fun fetchVodDetail(vodId: Int, forceRefresh: Boolean = false): MacCmsVodItem? {
        val baseUrl = getServerUrl()
        if (baseUrl.isBlank()) return null

        if (!forceRefresh) {
            getCachedVodDetail(vodId)?.takeIf { hasPlayInfo(it) }?.let { cached ->
                return resolveItemAssets(baseUrl, cached)
            }
        }

        return try {
            val url = "$baseUrl/api.php/provide/vod/?ac=detail&ids=$vodId"
            val response = macCmsApi.fetchVodList(url)
            if (!response.isSuccessful) return null
            val row = response.body()?.list?.firstOrNull() ?: return null
            cacheVodDetail(row)
            resolveItemAssets(baseUrl, row)
        } catch (e: Exception) {
            throw MacCmsErrorMessages.wrapIOException(e)
        }
    }

    suspend fun searchVod(
        keyword: String,
        page: Int = 1,
        pageSize: Int = 30
    ): MacCmsListResponse {
        return fetchVodList(
            MacCmsFilterParams(
                keyword = keyword.trim(),
                page = page,
                pageSize = pageSize
            )
        )
    }

    private fun buildListUrl(baseUrl: String, params: MacCmsFilterParams): String {
        val query = buildString {
            append("$baseUrl/api.php/provide/vod/?ac=list")
            append("&pg=${params.page}")
            append("&pagesize=${params.pageSize}")
            if (params.typeId > 0) append("&t=${params.typeId}")
            if (params.keyword.isNotBlank()) append("&wd=${encode(params.keyword)}")
            if (params.area.isNotBlank()) append("&area=${encode(params.area)}")
            if (params.lang.isNotBlank()) append("&lang=${encode(params.lang)}")
            if (params.year.isNotBlank()) append("&year=${encode(params.year)}")
            if (params.vodClass.isNotBlank()) append("&class=${encode(params.vodClass)}")
            if (params.level != null) append("&level=${params.level}")
            when (params.sort) {
                MacCmsSortOption.LATEST -> {
                    append("&sort_direction=${if (params.sortAscending) "asc" else "desc"}")
                }
                else -> {
                    append("&by=${params.sort.by}")
                    append("&order=${params.sort.order}")
                }
            }
        }
        return query
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")

    /** 用 ac=detail 补全列表项的封面、年份、地区等卡片信息 */
    suspend fun enrichVodItemsForDisplay(rows: List<MacCmsVodItem>): List<MacCmsVodItem> =
        enrichWithDetail(getServerUrl(), rows)

    private fun resolveItemAssets(baseUrl: String, item: MacCmsVodItem): MacCmsVodItem {
        val normalizedBase = macCmsPreferences.normalizeBaseUrl(baseUrl)
        val posterRaw = MacCmsAssetUrl.pickPosterRaw(item.vodPic, item.vodPicThumb, item.vodPicSlide)
        return item.copy(
            vodPic = MacCmsAssetUrl.resolve(normalizedBase, posterRaw).takeIf { it.isNotBlank() },
            vodPicThumb = item.vodPicThumb?.let { MacCmsAssetUrl.resolve(normalizedBase, it) },
            vodPicSlide = item.vodPicSlide?.let { MacCmsAssetUrl.resolve(normalizedBase, it) }
        )
    }

    private suspend fun enrichWithDetail(
        baseUrl: String,
        rows: List<MacCmsVodItem>
    ): List<MacCmsVodItem> {
        if (rows.isEmpty()) return emptyList()
        val normalizedBase = macCmsPreferences.normalizeBaseUrl(baseUrl)
        if (normalizedBase.isBlank()) return rows.map { resolveItemAssets(normalizedBase, it) }

        val detailMap = fetchVodRowsByDetailIds(normalizedBase, rows.map { it.vodId })
        return rows.map { row ->
            val detail = detailMap[row.vodId]
            val merged = if (detail != null) mergeListRowWithDetail(row, detail) else row
            resolveItemAssets(normalizedBase, merged)
        }
    }

    private suspend fun fetchVodRowsByDetailIds(
        baseUrl: String,
        ids: List<Int>,
        chunkSize: Int = 8
    ): Map<Int, MacCmsVodItem> {
        val map = linkedMapOf<Int, MacCmsVodItem>()
        for (chunk in ids.chunked(chunkSize)) {
            if (chunk.isEmpty()) continue
            val url = "$baseUrl/api.php/provide/vod/?ac=detail&ids=${chunk.joinToString(",")}"
            val response = macCmsApi.fetchVodList(url)
            if (!response.isSuccessful) continue
            response.body()?.list.orEmpty().forEach { row ->
                map[row.vodId] = row
                cacheVodDetail(row)
            }
        }
        return map
    }

    private fun vodTimeMs(time: String?): Long {
        if (time.isNullOrBlank()) return 0L
        time.toLongOrNull()?.let { n ->
            return if (n < 20_000_000_000L) n * 1000 else n
        }
        return runCatching {
            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                .parse(time.replace('-', '/'))?.time ?: 0L
        }.getOrDefault(0L)
    }

    private suspend fun probeMacCmsVersion(
        baseUrl: String,
        restTypeApiAvailable: Boolean
    ): MacCmsVersionDetector.ProbeResult = withContext(Dispatchers.IO) {
        val xmlUrls = listOf(
            "$baseUrl/api.php/provide/vod/?ac=list&at=xml&pagesize=1",
            "$baseUrl/api.php/provide/vod/at/xml/?ac=list&pagesize=1"
        )
        var protocolVersion: String? = null
        for (url in xmlUrls) {
            val xml = fetchHttpText(url)?.take(4096).orEmpty()
            protocolVersion = MacCmsVersionDetector.parseProvideXmlProtocolVersion(xml)
            if (protocolVersion != null) break
        }

        val homepageVersion = fetchHttpText(baseUrl)
            ?.take(65536)
            ?.let { MacCmsVersionDetector.parseHomepageVersionCode(it) }

        MacCmsVersionDetector.ProbeResult(
            provideProtocolVersion = protocolVersion,
            homepageVersionCode = homepageVersion,
            restTypeApiAvailable = restTypeApiAvailable
        )
    }

    private suspend fun fetchHttpText(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(url).get().build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                response.body?.string()
            }
        }.getOrNull()
    }
}
