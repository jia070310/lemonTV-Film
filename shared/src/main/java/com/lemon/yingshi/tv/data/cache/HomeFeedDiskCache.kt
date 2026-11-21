package com.lemon.yingshi.tv.data.cache

import android.content.Context
import com.lemon.yingshi.tv.data.remote.model.MacCmsVodItem
import com.lemon.yingshi.tv.domain.service.DeviceStorageProfile
import com.lemon.yingshi.tv.ui.screens.home.MacCmsHomeSection
import com.lemon.yingshi.tv.util.DiskCacheTrimHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 首页/发现/分类磁盘缓存：打开先秒显，后台刷新后覆盖落盘。
 * 达到上限后按最旧文件淘汰（LRU）。
 */
@Singleton
class HomeFeedDiskCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceStorageProfile: DeviceStorageProfile
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheDir: File
        get() = File(context.cacheDir, "home_feed").also { it.mkdirs() }

    fun read(serverUrl: String): CachedHomeFeed? {
        val file = cacheFile(serverUrl)
        if (!file.exists()) return null
        return runCatching {
            json.decodeFromString<CachedHomeFeed>(file.readText())
        }.getOrNull()
    }

    fun write(
        serverUrl: String,
        recommended: List<MacCmsVodItem>,
        sections: List<MacCmsHomeSection>,
        discoverPages: List<CachedPagedFeed> = emptyList(),
        categoryPages: List<CachedPagedFeed> = emptyList()
    ) {
        val existing = read(serverUrl)
        val mergedDiscover = mergePagedFeeds(
            existing = existing?.discoverPages.orEmpty(),
            incoming = discoverPages,
            maxEntries = MAX_DISCOVER_PAGES
        )
        val mergedCategory = mergePagedFeeds(
            existing = existing?.categoryPages.orEmpty(),
            incoming = categoryPages,
            maxEntries = MAX_CATEGORY_PAGES
        )
        val payload = CachedHomeFeed(
            serverUrl = serverUrl,
            savedAt = System.currentTimeMillis(),
            recommended = recommended.map { it.toSnapshot() },
            sections = sections
                .filter { it.isLoaded && it.items.isNotEmpty() }
                .map { section ->
                    CachedHomeSection(
                        sectionKey = section.sectionKey,
                        typeName = section.typeName,
                        typeId = section.typeId,
                        navTypeId = section.navTypeId,
                        total = section.total,
                        items = section.items.map { it.toSnapshot() }
                    )
                },
            discoverPages = mergedDiscover,
            categoryPages = mergedCategory
        )
        val bytes = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val maxBytes = deviceStorageProfile.homeFeedCacheMaxBytes()
        if (bytes.size > maxBytes) return

        val targetFile = cacheFile(serverUrl)
        DiskCacheTrimHelper.trimToMaxBytes(
            dir = cacheDir,
            maxBytes = maxBytes,
            reservedBytes = bytes.size.toLong(),
            exclude = targetFile.takeIf { it.exists() }
        )
        if (DiskCacheTrimHelper.directorySizeBytes(cacheDir) + bytes.size > maxBytes) return

        runCatching {
            targetFile.writeBytes(bytes)
        }
        DiskCacheTrimHelper.trimToMaxBytes(cacheDir, maxBytes)
    }

    fun toRecommendedItems(snapshots: List<CachedVodSnapshot>): List<MacCmsVodItem> =
        snapshots.map { it.toVodItem() }

    fun toHomeSection(cached: CachedHomeSection): MacCmsHomeSection =
        MacCmsHomeSection(
            sectionKey = cached.sectionKey,
            typeName = cached.typeName,
            typeId = cached.typeId,
            navTypeId = cached.navTypeId,
            items = cached.items.map { it.toVodItem() },
            total = cached.total,
            isLoaded = true,
            isLoading = false
        )

    fun toVodItems(cached: CachedPagedFeed): List<MacCmsVodItem> =
        cached.items.map { it.toVodItem() }

    fun findDiscoverPage(
        cached: CachedHomeFeed,
        tabKey: String,
        page: Int
    ): CachedPagedFeed? =
        cached.discoverPages.find { it.key == tabKey && it.page == page }

    fun findCategoryPage(
        cached: CachedHomeFeed,
        panelKey: String,
        page: Int
    ): CachedPagedFeed? =
        cached.categoryPages.find { it.key == panelKey && it.page == page }

    fun getCacheSizeBytes(): Long = DiskCacheTrimHelper.directorySizeBytes(cacheDir)

    fun maxCacheBytes(): Long = deviceStorageProfile.homeFeedCacheMaxBytes()

    fun clearAll() {
        runCatching {
            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile) file.delete()
            }
        }
    }

    private fun mergePagedFeeds(
        existing: List<CachedPagedFeed>,
        incoming: List<CachedPagedFeed>,
        maxEntries: Int
    ): List<CachedPagedFeed> {
        if (incoming.isEmpty() && existing.isEmpty()) return emptyList()
        val map = LinkedHashMap<String, CachedPagedFeed>()
        existing.forEach { map["${it.key}#${it.page}"] = it }
        incoming.forEach { map["${it.key}#${it.page}"] = it }
        return map.values
            .sortedByDescending { it.savedAt }
            .take(maxEntries)
    }

    private fun cacheFile(serverUrl: String): File {
        val hash = sha256(serverUrl.trim().lowercase())
        return File(cacheDir, "feed_$hash.json")
    }

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MAX_DISCOVER_PAGES = 12
        private const val MAX_CATEGORY_PAGES = 12
    }
}

@Serializable
data class CachedHomeFeed(
    val serverUrl: String,
    val savedAt: Long,
    val recommended: List<CachedVodSnapshot> = emptyList(),
    val sections: List<CachedHomeSection> = emptyList(),
    val discoverPages: List<CachedPagedFeed> = emptyList(),
    val categoryPages: List<CachedPagedFeed> = emptyList()
)

@Serializable
data class CachedHomeSection(
    val sectionKey: String,
    val typeName: String,
    val typeId: Int,
    val navTypeId: Int? = null,
    val total: Int = 0,
    val items: List<CachedVodSnapshot> = emptyList()
)

@Serializable
data class CachedPagedFeed(
    val key: String,
    val page: Int,
    val pageCount: Int = 1,
    val total: Int = 0,
    val items: List<CachedVodSnapshot> = emptyList(),
    val savedAt: Long = System.currentTimeMillis()
)

@Serializable
data class CachedVodSnapshot(
    val vodId: Int,
    val vodName: String,
    val vodPic: String? = null,
    val vodPicThumb: String? = null,
    val vodScore: String? = null,
    val vodClass: String? = null,
    val vodYear: String? = null,
    val vodRemarks: String? = null,
    val typeId: Int = 0,
    val typeName: String? = null
)

private fun MacCmsVodItem.toSnapshot(): CachedVodSnapshot =
    CachedVodSnapshot(
        vodId = vodId,
        vodName = vodName,
        vodPic = vodPic,
        vodPicThumb = vodPicThumb,
        vodScore = vodScore,
        vodClass = vodClass,
        vodYear = vodYear,
        vodRemarks = vodRemarks,
        typeId = typeId,
        typeName = typeName
    )

internal fun MacCmsVodItem.toCachedSnapshot(): CachedVodSnapshot = toSnapshot()

private fun CachedVodSnapshot.toVodItem(): MacCmsVodItem =
    MacCmsVodItem(
        vodId = vodId,
        vodName = vodName,
        vodPic = vodPic,
        vodPicThumb = vodPicThumb,
        vodScore = vodScore,
        vodClass = vodClass,
        vodYear = vodYear,
        vodRemarks = vodRemarks,
        typeId = typeId,
        typeName = typeName
    )
