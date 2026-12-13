package com.pixora.studio.editors.stickers

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Base64
import com.pixora.studio.models.FrameCategory
import com.pixora.studio.models.FramePresetDefinition
import com.pixora.studio.models.StickerCategory
import com.pixora.studio.models.StickerFilterTab
import com.pixora.studio.models.StickerFormat
import com.pixora.studio.models.StickerLibraryAsset
import com.pixora.studio.models.StickerPack
import com.pixora.studio.models.StickerSemanticSearchProvider
import com.pixora.studio.models.StickerSourceType
import com.pixora.studio.models.StickerUsageEntry
import com.pixora.studio.models.StudioCategoryCollection
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

object StickerLibraryRepository {

    private const val PREFS_NAME = "pixora_sticker_studio"
    private const val KEY_IMPORTED_JSON = "imported_stickers_json"
    private const val KEY_FAVORITE_IDS = "favorite_sticker_ids"
    private const val KEY_RECENT_IDS = "recent_sticker_ids"
    private const val KEY_USAGE_HISTORY_JSON = "usage_history_json"
    private const val KEY_PACKS_JSON = "custom_packs_json"
    private const val KEY_RECENT_SEARCHES = "recent_sticker_searches_json"
    private const val CATALOG_ASSET_PATH = "stickers_catalog.json"
    private const val CUSTOM_CATEGORY_ID = "custom_collections"

    private var loaded = false
    private val categories = mutableListOf<StickerCategory>()
    private val builtInStickers = mutableListOf<StickerLibraryAsset>()
    private val importedStickers = mutableListOf<StickerLibraryAsset>()
    private val favoriteIds = LinkedHashSet<String>()
    private val recentIds = mutableListOf<String>()
    private val recentSearches = mutableListOf<String>()
    private val usageHistory = linkedMapOf<String, StickerUsageEntry>()
    private val customPacks = mutableListOf<StickerPack>()

    @Volatile
    var semanticSearchProvider: StickerSemanticSearchProvider? = null

    private val studioCollections: List<StudioCategoryCollection> = listOf(
        StudioCategoryCollection(
            id = "studio_love",
            name = "Love & Romantic",
            categoryIds = listOf("hearts"),
            keywords = listOf("love", "romantic", "valentine", "heart", "couple")
        ),
        StudioCategoryCollection(
            id = "studio_flowers",
            name = "Flowers & Nature",
            categoryIds = listOf("flowers", "nature"),
            keywords = listOf("flower", "lotus", "sakura", "leaf", "nature", "mountain", "tropical")
        ),
        StudioCategoryCollection(
            id = "studio_gaming",
            name = "Gaming",
            categoryIds = listOf("gaming"),
            keywords = listOf("gaming", "esports", "controller", "trophy", "arcade")
        ),
        StudioCategoryCollection(
            id = "studio_birthday",
            name = "Birthday & Celebration",
            categoryIds = listOf("decorative"),
            keywords = listOf("birthday", "celebration", "cake", "balloons", "confetti", "gift", "party")
        ),
        StudioCategoryCollection(
            id = "studio_social",
            name = "Social Media",
            categoryIds = listOf("social_media"),
            keywords = listOf("social", "live", "like", "verified", "camera", "creator")
        ),
        StudioCategoryCollection(
            id = "studio_emoji",
            name = "Emoji & Symbols",
            categoryIds = listOf("emoji", "symbols", "stars", "crowns"),
            keywords = listOf("emoji", "smile", "symbol", "infinity", "music", "compass", "star", "crown")
        ),
        StudioCategoryCollection(
            id = "studio_decorative",
            name = "Decorative Elements",
            categoryIds = listOf("decorative", "decorative_borders", "3d_elements", "arrows"),
            keywords = listOf("decorative", "ribbon", "flourish", "laurel", "arrow", "gem", "3d")
        ),
        StudioCategoryCollection(
            id = "studio_islamic",
            name = "Islamic Graphics",
            categoryIds = listOf("symbols"),
            keywords = listOf("islamic", "crescent", "lantern", "fanoos", "mandala", "arch", "mosque", "ramadan", "eid")
        ),
        StudioCategoryCollection(
            id = "studio_typography",
            name = "Typography Stickers",
            categoryIds = listOf("custom_collections"),
            keywords = listOf("typography", "new", "vip", "sale", "glow", "badge")
        ),
        StudioCategoryCollection(
            id = "studio_neon",
            name = "Light & Neon Effects",
            categoryIds = listOf("neon", "light_effects", "lightning", "fire", "smoke"),
            keywords = listOf("neon", "light", "flare", "sparkle", "lightning", "fire", "smoke", "glow")
        ),
        StudioCategoryCollection(
            id = "studio_wings",
            name = "Wings & Dragons",
            categoryIds = listOf("wings", "dragons"),
            keywords = listOf("wings", "dragon", "angel", "cyber", "crest", "myth")
        ),
        StudioCategoryCollection(
            id = "studio_frames",
            name = "Frames & Borders",
            categoryIds = listOf("frames", "borders", "decorative_borders"),
            keywords = listOf("frame", "border", "polaroid", "corner", "dotted")
        ),
        StudioCategoryCollection(
            id = "studio_abstract",
            name = "Abstract Graphics",
            categoryIds = listOf("abstract"),
            keywords = listOf("abstract", "wave", "orbit", "fluid")
        ),
        StudioCategoryCollection(
            id = "studio_pro_design",
            name = "Professional Design Elements",
            categoryIds = listOf("abstract", "custom_collections", "arrows", "borders"),
            keywords = listOf("professional", "design", "grid", "reticle", "bracket", "editorial", "stamp", "studio")
        )
    )

    private val keywordStrictCollections = setOf(
        "studio_birthday",
        "studio_islamic",
        "studio_typography",
        "studio_pro_design"
    )

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        val appCtx = context.applicationContext
        categories.clear()
        builtInStickers.clear()
        importedStickers.clear()
        favoriteIds.clear()
        recentIds.clear()
        recentSearches.clear()
        usageHistory.clear()
        customPacks.clear()

        loadCatalogFromAssets(appCtx)
        loadDynamicAssetFolderStickers(appCtx)
        val prefs = prefs(appCtx)
        loadImportedStickers(prefs)
        loadFavorites(prefs)
        loadRecentIds(prefs)
        loadRecentSearches(prefs)
        loadUsageHistory(prefs)
        loadPacks(prefs)
        loaded = true
    }

    @Synchronized
    fun resetForTest(context: Context) {
        loaded = false
        semanticSearchProvider = null
        StickerAssetDecoder.clearCaches()
        ensureLoaded(context)
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // --- Catalog Loading ---

    private fun loadCatalogFromAssets(context: Context) {
        val jsonText = runCatching {
            context.assets.open(CATALOG_ASSET_PATH).bufferedReader().use { it.readText() }
        }.getOrNull() ?: return

        runCatching {
            val root = JSONObject(jsonText)
            val catArray = root.optJSONArray("categories") ?: JSONArray()
            for (i in 0 until catArray.length()) {
                val obj = catArray.getJSONObject(i)
                val tags = obj.optJSONArray("tags").toStringList()
                categories.add(
                    StickerCategory(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        sortOrder = obj.optInt("sortOrder", i + 1),
                        tags = tags
                    )
                )
            }
            categories.sortBy { it.sortOrder }

            val stickersArray = root.optJSONArray("stickers") ?: JSONArray()
            for (i in 0 until stickersArray.length()) {
                val obj = stickersArray.getJSONObject(i)
                val drawableName = obj.optString("drawableName")
                val assetPath = obj.optString("assetPath").takeIf { it.isNotBlank() }
                val drawableRes = if (drawableName.isNotBlank()) {
                    context.resources.getIdentifier(drawableName, "drawable", context.packageName)
                } else 0
                if (drawableRes == 0 && assetPath == null) continue

                val formatStr = obj.optString("format", StickerFormat.VECTOR_DRAWABLE.name)
                val format = runCatching { StickerFormat.valueOf(formatStr) }
                    .getOrDefault(StickerFormat.VECTOR_DRAWABLE)

                builtInStickers.add(
                    StickerLibraryAsset(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        categoryId = obj.getString("categoryId"),
                        drawableRes = drawableRes,
                        filePath = assetPath?.let { if (it.startsWith("asset://")) it else "asset://$it" },
                        format = format,
                        sourceType = StickerSourceType.BUNDLED_DRAWABLE,
                        tags = obj.optJSONArray("tags").toStringList(),
                        widthPx = obj.optInt("widthPx", 256),
                        heightPx = obj.optInt("heightPx", 256),
                        hasTransparency = obj.optBoolean("hasAlpha", true)
                    )
                )
            }
        }
    }

    /**
     * Allows adding new categories or PNG/WEBP/SVG/JPEG files under assets/stickers/<category_id>/
     * without changing Kotlin source code.
     */
    private fun loadDynamicAssetFolderStickers(context: Context) {
        val folders = runCatching { context.assets.list("stickers") }.getOrNull() ?: return
        val existingIds = builtInStickers.map { it.id }.toMutableSet()
        for (folder in folders) {
            val files = runCatching { context.assets.list("stickers/$folder") }.getOrNull() ?: continue
            if (categories.none { it.id == folder }) {
                categories.add(
                    StickerCategory(
                        id = folder,
                        name = folder.replace('_', ' ').replaceFirstChar { it.uppercase() },
                        sortOrder = categories.size + 1,
                        tags = listOf(folder)
                    )
                )
            }
            for (fileName in files) {
                val fmt = when (fileName.substringAfterLast('.', "").lowercase()) {
                    "png" -> StickerFormat.PNG
                    "webp" -> StickerFormat.WEBP
                    "jpg", "jpeg" -> StickerFormat.JPEG
                    "svg" -> StickerFormat.SVG
                    else -> continue
                }
                val assetId = "asset_${folder}_${fileName.substringBeforeLast('.')}"
                if (assetId in existingIds) continue
                existingIds.add(assetId)
                builtInStickers.add(
                    StickerLibraryAsset(
                        id = assetId,
                        name = fileName.substringBeforeLast('.').replace('_', ' ').replaceFirstChar { it.uppercase() },
                        categoryId = folder,
                        filePath = "asset://stickers/$folder/$fileName",
                        format = fmt,
                        sourceType = StickerSourceType.ASSET_FILE,
                        tags = listOf(folder, fmt.label.lowercase()),
                        hasTransparency = fmt != StickerFormat.JPEG
                    )
                )
            }
        }
    }

    // --- Queries ---

    @Synchronized
    fun getCategories(context: Context): List<StickerCategory> {
        ensureLoaded(context)
        return categories.toList()
    }

    fun getStudioCategories(context: Context): List<StudioCategoryCollection> {
        ensureLoaded(context)
        return studioCollections
    }

    fun getFramePresets(category: FrameCategory? = null): List<FramePresetDefinition> =
        FrameOverlayRenderer.getPresets(category)

    @Synchronized
    fun getCategoryName(context: Context, categoryId: String): String {
        ensureLoaded(context)
        return categories.firstOrNull { it.id == categoryId }?.name
            ?: categoryId.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    @Synchronized
    fun getAllStickers(context: Context): List<StickerLibraryAsset> {
        ensureLoaded(context)
        return builtInStickers + importedStickers
    }

    @Synchronized
    fun findStickerById(context: Context, stickerId: String?): StickerLibraryAsset? {
        if (stickerId == null) return null
        ensureLoaded(context)
        return builtInStickers.firstOrNull { it.id == stickerId }
            ?: importedStickers.firstOrNull { it.id == stickerId }
    }

    @Synchronized
    fun getImportedStickers(context: Context): List<StickerLibraryAsset> {
        ensureLoaded(context)
        return importedStickers.sortedByDescending { it.importDateMillis }
    }

    @Synchronized
    fun getFavorites(context: Context): List<StickerLibraryAsset> {
        ensureLoaded(context)
        val map = getAllStickers(context).associateBy { it.id }
        return favoriteIds.mapNotNull { map[it] }.reversed()
    }

    @Synchronized
    fun isFavorite(context: Context, stickerId: String): Boolean {
        ensureLoaded(context)
        return stickerId in favoriteIds
    }

    @Synchronized
    fun getRecentlyUsed(context: Context): List<StickerLibraryAsset> {
        ensureLoaded(context)
        val map = getAllStickers(context).associateBy { it.id }
        return recentIds.mapNotNull { map[it] }
    }

    @Synchronized
    fun getUsageHistory(context: Context): List<StickerUsageEntry> {
        ensureLoaded(context)
        return usageHistory.values.sortedByDescending { it.lastUsedMillis }
    }

    @Synchronized
    fun getUsageCount(context: Context, stickerId: String): Int {
        ensureLoaded(context)
        return usageHistory[stickerId]?.useCount ?: 0
    }

    @Synchronized
    fun getPacks(context: Context): List<StickerPack> {
        ensureLoaded(context)
        return customPacks.toList()
    }

    @Synchronized
    fun getPackById(context: Context, packId: String?): StickerPack? {
        if (packId == null) return null
        ensureLoaded(context)
        return customPacks.firstOrNull { it.id == packId }
    }

    @Synchronized
    fun getPackStickers(context: Context, packId: String): List<StickerLibraryAsset> {
        ensureLoaded(context)
        val pack = customPacks.firstOrNull { it.id == packId } ?: return emptyList()
        val map = getAllStickers(context).associateBy { it.id }
        return pack.stickerIds.mapNotNull { map[it] }
    }

    @Synchronized
    fun getPopularStickers(context: Context): List<StickerLibraryAsset> {
        ensureLoaded(context)
        val curatedPriority = listOf(
            "builtin_star", "builtin_heart", "builtin_fire", "builtin_crown",
            "builtin_sparkle", "builtin_smile", "builtin_neon_eye", "builtin_bolt",
            "builtin_arrow_neon", "builtin_trophy", "builtin_angel_wings", "builtin_like_bubble"
        ).withIndex().associate { it.value to it.index }

        return getAllStickers(context).sortedWith(
            compareByDescending<StickerLibraryAsset> { usageHistory[it.id]?.useCount ?: 0 }
                .thenByDescending { if (it.id in favoriteIds) 1 else 0 }
                .thenBy { curatedPriority[it.id] ?: Int.MAX_VALUE }
        )
    }

    @Synchronized
    fun getRecentlyAddedStickers(context: Context): List<StickerLibraryAsset> {
        ensureLoaded(context)
        val imported = importedStickers.sortedByDescending { it.importDateMillis }
        val freshBuiltInCategories = setOf("arrows", "decorative", "borders", "nature")
        val freshBuiltIn = builtInStickers.filter { it.categoryId in freshBuiltInCategories }.reversed()
        val olderBuiltIn = builtInStickers.filterNot { it.categoryId in freshBuiltInCategories }.reversed()
        return (imported + freshBuiltIn + olderBuiltIn).distinctBy { it.id }
    }

    @Synchronized
    fun searchStickers(
        context: Context,
        query: String = "",
        categoryId: String? = null,
        tab: StickerFilterTab = StickerFilterTab.ALL,
        selectedPackId: String? = null,
        studioCollectionId: String? = null
    ): List<StickerLibraryAsset> {
        ensureLoaded(context)

        val baseList: List<StickerLibraryAsset> = when (tab) {
            StickerFilterTab.ALL -> getAllStickers(context)
            StickerFilterTab.POPULAR -> getPopularStickers(context)
            StickerFilterTab.RECENTLY_ADDED -> getRecentlyAddedStickers(context)
            StickerFilterTab.RECENT -> getRecentlyUsed(context)
            StickerFilterTab.FAVORITES -> getFavorites(context)
            StickerFilterTab.MY_STICKERS -> {
                val packIds = customPacks.flatMap { it.stickerIds }.toSet()
                val myMap = getAllStickers(context).associateBy { it.id }
                val combined = (importedStickers + packIds.mapNotNull { myMap[it] }).distinctBy { it.id }
                combined
            }
            StickerFilterTab.IMPORTED -> getImportedStickers(context)
            StickerFilterTab.PACKS -> {
                if (selectedPackId != null) {
                    getPackStickers(context, selectedPackId)
                } else {
                    val packIds = customPacks.flatMap { it.stickerIds }.distinct()
                    val allMap = getAllStickers(context).associateBy { it.id }
                    packIds.mapNotNull { allMap[it] }
                }
            }
        }

        val catFiltered = when {
            !studioCollectionId.isNullOrBlank() -> {
                val collection = studioCollections.firstOrNull { it.id == studioCollectionId }
                if (collection == null) {
                    baseList
                } else {
                    val strictKeywords = collection.id in keywordStrictCollections
                    baseList.filter { sticker ->
                        val catMatch = sticker.categoryId in collection.categoryIds
                        val kwMatch = collection.keywords.any { kw ->
                            sticker.name.lowercase().contains(kw) ||
                                sticker.tags.any { it.lowercase().contains(kw) }
                        }
                        if (strictKeywords) {
                            (catMatch && kwMatch) || sticker.tags.any { t ->
                                collection.keywords.any { kw -> t.lowercase().contains(kw) }
                            }
                        } else {
                            catMatch || kwMatch
                        }
                    }
                }
            }
            categoryId.isNullOrBlank() -> baseList
            categoryId == "popular" -> getPopularStickers(context).filter { it in baseList }
            categoryId == "recently_added" -> getRecentlyAddedStickers(context).filter { it in baseList }
            categoryId == "favorites" -> getFavorites(context).filter { it in baseList }
            else -> baseList.filter { it.categoryId == categoryId }
        }

        val q = query.trim().lowercase()
        if (q.isEmpty()) return catFiltered

        val catNameById = categories.associate { it.id to it.name.lowercase() }
        val packNamesBySticker = HashMap<String, List<String>>()
        customPacks.forEach { pack ->
            val pName = pack.name.lowercase()
            pack.stickerIds.forEach { sid ->
                packNamesBySticker[sid] = (packNamesBySticker[sid].orEmpty()) + pName
            }
        }
        val semantic = semanticSearchProvider

        val scored = catFiltered.mapNotNull { sticker ->
            val catName = catNameById[sticker.categoryId].orEmpty()
            val directMatch = sticker.name.lowercase().contains(q) ||
                catName.contains(q) ||
                sticker.tags.any { it.lowercase().contains(q) } ||
                sticker.format.label.lowercase().contains(q) ||
                packNamesBySticker[sticker.id].orEmpty().any { it.contains(q) }
            val semanticScore = semantic?.scoreMatch(q, sticker, catName) ?: 0f
            if (directMatch || semanticScore > 0.35f) {
                sticker to (if (directMatch) 1f + semanticScore else semanticScore)
            } else {
                null
            }
        }
        return if (semantic != null) {
            scored.sortedByDescending { it.second }.map { it.first }
        } else {
            scored.map { it.first }
        }
    }

    fun getSearchSuggestions(context: Context): List<String> {
        ensureLoaded(context)
        return listOf("Fire", "Neon", "Wings", "Crown", "Dragon", "Gaming", "Heart", "Islamic", "Birthday", "SVG", "PNG")
    }

    @Synchronized
    fun getRecentSearches(context: Context): List<String> {
        ensureLoaded(context)
        return recentSearches.toList()
    }

    @Synchronized
    fun recordSearchQuery(context: Context, query: String) {
        ensureLoaded(context)
        val trimmed = query.trim()
        if (trimmed.length < 2) return
        recentSearches.removeAll { it.equals(trimmed, ignoreCase = true) }
        recentSearches.add(0, trimmed)
        if (recentSearches.size > 10) {
            recentSearches.subList(10, recentSearches.size).clear()
        }
        persistRecentSearches(context)
    }

    @Synchronized
    fun clearRecentSearches(context: Context) {
        ensureLoaded(context)
        recentSearches.clear()
        persistRecentSearches(context)
    }

    // --- Import & Sticker Library CRUD ---

    @Synchronized
    fun importStickerFromUri(
        context: Context,
        uri: Uri,
        categoryId: String = CUSTOM_CATEGORY_ID
    ): Result<StickerLibraryAsset> {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        val id = "imp_${UUID.randomUUID()}"
        val stickerDir = File(appCtx.filesDir, "imported_stickers")
        val thumbDir = File(appCtx.filesDir, "sticker_thumbs")

        val (savedFile, meta) = StickerAssetDecoder.inspectAndSaveValidatedSticker(
            context = appCtx,
            uri = uri,
            destDir = stickerDir,
            stickerId = id
        ).getOrElse { return Result.failure(it) }

        val thumbFile = StickerAssetDecoder.generateThumbnailFile(
            context = appCtx,
            sourceFile = savedFile,
            format = meta.format,
            thumbDir = thumbDir,
            stickerId = id
        )

        val resolvedCategory = if (categories.any { it.id == categoryId }) categoryId else CUSTOM_CATEGORY_ID
        val asset = StickerLibraryAsset(
            id = id,
            name = meta.displayName,
            categoryId = resolvedCategory,
            filePath = savedFile.absolutePath,
            thumbnailPath = thumbFile?.absolutePath,
            format = meta.format,
            sourceType = StickerSourceType.IMPORTED_FILE,
            tags = listOf("imported", meta.format.label.lowercase(), resolvedCategory),
            widthPx = meta.width,
            heightPx = meta.height,
            hasTransparency = meta.hasAlpha,
            sizeBytes = meta.sizeBytes,
            importDateMillis = System.currentTimeMillis()
        )
        importedStickers.add(0, asset)
        persistImportedStickers(appCtx)
        return Result.success(asset)
    }

    @Synchronized
    fun importStickerFromFile(
        context: Context,
        sourceFile: File,
        categoryId: String = CUSTOM_CATEGORY_ID
    ): Result<StickerLibraryAsset> {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        val id = "imp_${UUID.randomUUID()}"
        val stickerDir = File(appCtx.filesDir, "imported_stickers")
        val thumbDir = File(appCtx.filesDir, "sticker_thumbs")

        val (savedFile, meta) = StickerAssetDecoder.inspectAndSaveValidatedFile(
            sourceFile = sourceFile,
            destDir = stickerDir,
            stickerId = id
        ).getOrElse { return Result.failure(it) }

        val thumbFile = StickerAssetDecoder.generateThumbnailFile(
            context = appCtx,
            sourceFile = savedFile,
            format = meta.format,
            thumbDir = thumbDir,
            stickerId = id
        )

        val resolvedCategory = if (categories.any { it.id == categoryId }) categoryId else CUSTOM_CATEGORY_ID
        val asset = StickerLibraryAsset(
            id = id,
            name = meta.displayName,
            categoryId = resolvedCategory,
            filePath = savedFile.absolutePath,
            thumbnailPath = thumbFile?.absolutePath,
            format = meta.format,
            sourceType = StickerSourceType.IMPORTED_FILE,
            tags = listOf("imported", meta.format.label.lowercase(), resolvedCategory),
            widthPx = meta.width,
            heightPx = meta.height,
            hasTransparency = meta.hasAlpha,
            sizeBytes = meta.sizeBytes,
            importDateMillis = System.currentTimeMillis()
        )
        importedStickers.add(0, asset)
        persistImportedStickers(appCtx)
        return Result.success(asset)
    }

    @Synchronized
    fun renameImportedSticker(context: Context, stickerId: String, newName: String): Boolean {
        ensureLoaded(context)
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        val idx = importedStickers.indexOfFirst { it.id == stickerId }
        if (idx < 0) return false
        importedStickers[idx] = importedStickers[idx].copy(name = trimmed)
        persistImportedStickers(context)
        return true
    }

    @Synchronized
    fun deleteImportedSticker(context: Context, stickerId: String): Boolean {
        ensureLoaded(context)
        val removed = importedStickers.firstOrNull { it.id == stickerId } ?: return false
        importedStickers.removeAll { it.id == stickerId }
        removed.filePath?.let { runCatching { File(it).delete() } }
        removed.thumbnailPath?.let { runCatching { File(it).delete() } }

        favoriteIds.remove(stickerId)
        recentIds.removeAll { it == stickerId }
        usageHistory.remove(stickerId)
        var packsDirty = false
        for (i in customPacks.indices) {
            val pack = customPacks[i]
            if (stickerId in pack.stickerIds) {
                customPacks[i] = pack.copy(stickerIds = pack.stickerIds.filterNot { it == stickerId })
                packsDirty = true
            }
        }
        persistImportedStickers(context)
        persistFavorites(context)
        persistRecentIds(context)
        persistUsageHistory(context)
        if (packsDirty) persistPacks(context)
        return true
    }

    // --- Favorites & Recents ---

    @Synchronized
    fun toggleFavorite(context: Context, stickerId: String): Boolean {
        ensureLoaded(context)
        val added = if (stickerId in favoriteIds) {
            favoriteIds.remove(stickerId)
            false
        } else {
            favoriteIds.add(stickerId)
            true
        }
        persistFavorites(context)
        return added
    }

    @Synchronized
    fun recordUsage(context: Context, stickerId: String) {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        recentIds.removeAll { it == stickerId }
        recentIds.add(0, stickerId)
        if (recentIds.size > 40) {
            recentIds.subList(40, recentIds.size).clear()
        }
        val prev = usageHistory[stickerId]
        usageHistory[stickerId] = StickerUsageEntry(
            stickerId = stickerId,
            useCount = (prev?.useCount ?: 0) + 1,
            lastUsedMillis = now
        )
        persistRecentIds(context)
        persistUsageHistory(context)
    }

    // --- Custom Sticker Packs ---

    @Synchronized
    fun createPack(
        context: Context,
        name: String,
        initialStickerIds: List<String> = emptyList()
    ): StickerPack? {
        ensureLoaded(context)
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val pack = StickerPack(
            id = "pack_${UUID.randomUUID()}",
            name = trimmed,
            stickerIds = initialStickerIds.distinct(),
            createdAtMillis = System.currentTimeMillis()
        )
        customPacks.add(0, pack)
        persistPacks(context)
        return pack
    }

    @Synchronized
    fun renamePack(context: Context, packId: String, newName: String): Boolean {
        ensureLoaded(context)
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        val idx = customPacks.indexOfFirst { it.id == packId }
        if (idx < 0) return false
        customPacks[idx] = customPacks[idx].copy(name = trimmed)
        persistPacks(context)
        return true
    }

    @Synchronized
    fun deletePack(context: Context, packId: String): Boolean {
        ensureLoaded(context)
        val changed = customPacks.removeAll { it.id == packId }
        if (changed) persistPacks(context)
        return changed
    }

    @Synchronized
    fun duplicatePack(context: Context, packId: String): StickerPack? {
        ensureLoaded(context)
        val src = customPacks.firstOrNull { it.id == packId } ?: return null
        val copy = StickerPack(
            id = "pack_${UUID.randomUUID()}",
            name = "${src.name} Copy",
            stickerIds = src.stickerIds.toList(),
            createdAtMillis = System.currentTimeMillis()
        )
        customPacks.add(0, copy)
        persistPacks(context)
        return copy
    }

    @Synchronized
    fun addStickerToPack(context: Context, packId: String, stickerId: String): Boolean {
        ensureLoaded(context)
        val idx = customPacks.indexOfFirst { it.id == packId }
        if (idx < 0) return false
        val pack = customPacks[idx]
        if (stickerId in pack.stickerIds) return true
        customPacks[idx] = pack.copy(stickerIds = pack.stickerIds + stickerId)
        persistPacks(context)
        return true
    }

    @Synchronized
    fun removeStickerFromPack(context: Context, packId: String, stickerId: String): Boolean {
        ensureLoaded(context)
        val idx = customPacks.indexOfFirst { it.id == packId }
        if (idx < 0) return false
        val pack = customPacks[idx]
        if (stickerId !in pack.stickerIds) return false
        customPacks[idx] = pack.copy(
            stickerIds = pack.stickerIds.filterNot { it == stickerId },
            updatedAtMillis = System.currentTimeMillis()
        )
        persistPacks(context)
        return true
    }

    @Synchronized
    fun moveStickerInPack(context: Context, packId: String, stickerId: String, delta: Int): Boolean {
        ensureLoaded(context)
        val idx = customPacks.indexOfFirst { it.id == packId }
        if (idx < 0 || delta == 0) return false
        val pack = customPacks[idx]
        val curIndex = pack.stickerIds.indexOf(stickerId)
        if (curIndex < 0) return false
        val nextIndex = (curIndex + delta).coerceIn(0, pack.stickerIds.lastIndex)
        if (nextIndex == curIndex) return false
        val mutable = pack.stickerIds.toMutableList()
        val moved = mutable.removeAt(curIndex)
        mutable.add(nextIndex, moved)
        customPacks[idx] = pack.copy(
            stickerIds = mutable,
            updatedAtMillis = System.currentTimeMillis()
        )
        persistPacks(context)
        return true
    }

    @Synchronized
    fun reorderPackStickers(context: Context, packId: String, orderedStickerIds: List<String>): Boolean {
        ensureLoaded(context)
        val idx = customPacks.indexOfFirst { it.id == packId }
        if (idx < 0) return false
        val pack = customPacks[idx]
        val existingSet = pack.stickerIds.toSet()
        val validOrdered = orderedStickerIds.filter { it in existingSet }.distinct()
        val missing = pack.stickerIds.filterNot { it in validOrdered }
        customPacks[idx] = pack.copy(
            stickerIds = validOrdered + missing,
            updatedAtMillis = System.currentTimeMillis()
        )
        persistPacks(context)
        return true
    }

    @Synchronized
    fun exportPackToJson(context: Context, packId: String): Result<String> {
        ensureLoaded(context)
        val pack = customPacks.firstOrNull { it.id == packId }
            ?: return Result.failure(IllegalArgumentException("Sticker pack not found"))
        val stickerMap = getAllStickers(context).associateBy { it.id }
        val itemsArr = JSONArray()
        pack.stickerIds.forEach { sid ->
            val asset = stickerMap[sid] ?: return@forEach
            val itemObj = JSONObject().apply {
                put("id", asset.id)
                put("name", asset.name)
                put("categoryId", asset.categoryId)
                put("format", asset.format.name)
                put("tags", JSONArray(asset.tags))
                put("widthPx", asset.widthPx)
                put("heightPx", asset.heightPx)
                put("hasTransparency", asset.hasTransparency)
                put("isImported", asset.isImported)
            }
            val filePath = asset.filePath
            if (asset.isImported && !filePath.isNullOrBlank()) {
                val f = File(filePath)
                if (f.exists() && f.isFile) {
                    val b64 = Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
                    itemObj.put("base64Data", b64)
                }
            }
            itemsArr.put(itemObj)
        }
        val root = JSONObject().apply {
            put("version", 1)
            put("packId", pack.id)
            put("name", pack.name)
            put("createdAtMillis", pack.createdAtMillis)
            put("stickers", itemsArr)
        }
        return Result.success(root.toString(2))
    }

    fun exportPackToFile(context: Context, packId: String, destFile: File): Result<File> {
        val json = exportPackToJson(context, packId).getOrElse { return Result.failure(it) }
        return runCatching {
            destFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
            destFile.writeText(json, Charsets.UTF_8)
            destFile
        }
    }

    fun exportPackToUri(context: Context, packId: String, uri: Uri): Result<Unit> {
        val json = exportPackToJson(context, packId).getOrElse { return Result.failure(it) }
        return runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(json)
            } ?: error("Cannot open output stream for pack export")
        }
    }

    @Synchronized
    fun importPackFromJson(context: Context, jsonText: String): Result<StickerPack> {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        return runCatching {
            val root = JSONObject(jsonText)
            val packName = root.optString("name").trim().ifBlank { "Imported Pack" }
            val stickersArr = root.optJSONArray("stickers") ?: JSONArray()
            val resolvedIds = mutableListOf<String>()
            val existingAll = getAllStickers(appCtx).associateBy { it.id }

            val stickerDir = File(appCtx.filesDir, "imported_stickers")
            val thumbDir = File(appCtx.filesDir, "sticker_thumbs")
            var importedDirty = false

            for (i in 0 until stickersArr.length()) {
                val obj = stickersArr.optJSONObject(i) ?: continue
                val origId = obj.optString("id")
                val b64 = obj.optString("base64Data").takeIf { it.isNotBlank() }
                if (b64 != null) {
                    val rawBytes = Base64.decode(b64, Base64.DEFAULT)
                    val newId = if (origId.isNotBlank() && existingAll[origId] == null) {
                        origId
                    } else {
                        "imp_${UUID.randomUUID()}"
                    }
                    val formatName = obj.optString("format", StickerFormat.PNG.name)
                    val ext = runCatching { StickerFormat.valueOf(formatName).extension }.getOrDefault("png")
                    val displayName = obj.optString("name").ifBlank { "Imported Sticker" }
                    val savedPair = StickerAssetDecoder.inspectAndSaveBytes(
                        bytes = rawBytes,
                        rawDisplayName = "$displayName.$ext",
                        destDir = stickerDir,
                        stickerId = newId
                    ).getOrNull() ?: continue
                    val (savedFile, meta) = savedPair
                    val thumbFile = StickerAssetDecoder.generateThumbnailFile(
                        context = appCtx,
                        sourceFile = savedFile,
                        format = meta.format,
                        thumbDir = thumbDir,
                        stickerId = newId
                    )
                    val asset = StickerLibraryAsset(
                        id = newId,
                        name = displayName,
                        categoryId = obj.optString("categoryId", CUSTOM_CATEGORY_ID).takeIf { cid ->
                            categories.any { it.id == cid }
                        } ?: CUSTOM_CATEGORY_ID,
                        filePath = savedFile.absolutePath,
                        thumbnailPath = thumbFile?.absolutePath,
                        format = meta.format,
                        sourceType = StickerSourceType.IMPORTED_FILE,
                        tags = obj.optJSONArray("tags").toStringList().ifEmpty {
                            listOf("imported", meta.format.label.lowercase())
                        },
                        widthPx = meta.width,
                        heightPx = meta.height,
                        hasTransparency = meta.hasAlpha,
                        sizeBytes = meta.sizeBytes,
                        importDateMillis = System.currentTimeMillis()
                    )
                    importedStickers.add(0, asset)
                    importedDirty = true
                    resolvedIds.add(newId)
                } else if (origId.isNotBlank() && existingAll[origId] != null) {
                    resolvedIds.add(origId)
                }
            }

            if (importedDirty) {
                persistImportedStickers(appCtx)
            }
            val uniquePackName = if (customPacks.any { it.name.equals(packName, ignoreCase = true) }) {
                "$packName (Imported)"
            } else {
                packName
            }
            val pack = StickerPack(
                id = "pack_${UUID.randomUUID()}",
                name = uniquePackName,
                stickerIds = resolvedIds.distinct(),
                createdAtMillis = System.currentTimeMillis()
            )
            customPacks.add(0, pack)
            persistPacks(appCtx)
            pack
        }
    }

    fun importPackFromFile(context: Context, sourceFile: File): Result<StickerPack> {
        if (!sourceFile.exists() || !sourceFile.isFile) {
            return Result.failure(IllegalArgumentException("Sticker pack file does not exist"))
        }
        val text = runCatching { sourceFile.readText(Charsets.UTF_8) }
            .getOrElse { return Result.failure(it) }
        return importPackFromJson(context, text)
    }

    fun importPackFromUri(context: Context, uri: Uri): Result<StickerPack> {
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: error("Cannot read selected pack file")
        }.getOrElse { return Result.failure(it) }
        return importPackFromJson(context, text)
    }

    // --- Persistence Serialization ---

    private fun loadImportedStickers(prefs: SharedPreferences) {
        val raw = prefs.getString(KEY_IMPORTED_JSON, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val path = obj.optString("assetPath").takeIf { it.isNotBlank() } ?: continue
                if (!File(path).exists()) continue
                val fmt = runCatching { StickerFormat.valueOf(obj.getString("format")) }
                    .getOrDefault(StickerFormat.PNG)
                importedStickers.add(
                    StickerLibraryAsset(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        categoryId = obj.optString("categoryId", CUSTOM_CATEGORY_ID),
                        filePath = path,
                        thumbnailPath = obj.optString("thumbnailPath").takeIf { it.isNotBlank() },
                        format = fmt,
                        sourceType = StickerSourceType.IMPORTED_FILE,
                        tags = obj.optJSONArray("tags").toStringList(),
                        widthPx = obj.optInt("widthPx", 256),
                        heightPx = obj.optInt("heightPx", 256),
                        hasTransparency = obj.optBoolean("hasAlpha", true),
                        sizeBytes = obj.optLong("sizeBytes", 0L),
                        importDateMillis = obj.optLong("createdAtMillis", 0L)
                    )
                )
            }
        }
    }

    private fun persistImportedStickers(context: Context) {
        val arr = JSONArray()
        importedStickers.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("categoryId", s.categoryId)
                    put("assetPath", s.filePath.orEmpty())
                    put("thumbnailPath", s.thumbnailPath.orEmpty())
                    put("format", s.format.name)
                    put("tags", JSONArray(s.tags))
                    put("widthPx", s.widthPx)
                    put("heightPx", s.heightPx)
                    put("hasAlpha", s.hasTransparency)
                    put("sizeBytes", s.sizeBytes)
                    put("createdAtMillis", s.importDateMillis)
                }
            )
        }
        prefs(context).edit().putString(KEY_IMPORTED_JSON, arr.toString()).apply()
    }

    private fun loadFavorites(prefs: SharedPreferences) {
        val raw = prefs.getString(KEY_FAVORITE_IDS, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val id = arr.getString(i)
                if (id.isNotBlank()) favoriteIds.add(id)
            }
        }
    }

    private fun persistFavorites(context: Context) {
        prefs(context).edit().putString(KEY_FAVORITE_IDS, JSONArray(favoriteIds.toList()).toString()).apply()
    }

    private fun loadRecentIds(prefs: SharedPreferences) {
        val raw = prefs.getString(KEY_RECENT_IDS, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val id = arr.getString(i)
                if (id.isNotBlank()) recentIds.add(id)
            }
        }
    }

    private fun persistRecentIds(context: Context) {
        prefs(context).edit().putString(KEY_RECENT_IDS, JSONArray(recentIds).toString()).apply()
    }

    private fun loadRecentSearches(prefs: SharedPreferences) {
        val raw = prefs.getString(KEY_RECENT_SEARCHES, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val q = arr.getString(i).trim()
                if (q.isNotBlank()) recentSearches.add(q)
            }
        }
    }

    private fun persistRecentSearches(context: Context) {
        prefs(context).edit().putString(KEY_RECENT_SEARCHES, JSONArray(recentSearches).toString()).apply()
    }

    private fun loadUsageHistory(prefs: SharedPreferences) {
        val raw = prefs.getString(KEY_USAGE_HISTORY_JSON, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val sid = obj.getString("stickerId")
                usageHistory[sid] = StickerUsageEntry(
                    stickerId = sid,
                    useCount = obj.optInt("useCount", 1),
                    lastUsedMillis = obj.optLong("lastUsedAtMillis", 0L)
                )
            }
        }
    }

    private fun persistUsageHistory(context: Context) {
        val arr = JSONArray()
        usageHistory.values.forEach { entry ->
            arr.put(
                JSONObject().apply {
                    put("stickerId", entry.stickerId)
                    put("useCount", entry.useCount)
                    put("lastUsedAtMillis", entry.lastUsedMillis)
                }
            )
        }
        prefs(context).edit().putString(KEY_USAGE_HISTORY_JSON, arr.toString()).apply()
    }

    private fun loadPacks(prefs: SharedPreferences) {
        val raw = prefs.getString(KEY_PACKS_JSON, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val created = obj.optLong("createdAtMillis", 0L)
                customPacks.add(
                    StickerPack(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        stickerIds = obj.optJSONArray("stickerIds").toStringList(),
                        createdAtMillis = created,
                        updatedAtMillis = obj.optLong("updatedAtMillis", created)
                    )
                )
            }
        }
    }

    private fun persistPacks(context: Context) {
        val arr = JSONArray()
        customPacks.forEach { pack ->
            arr.put(
                JSONObject().apply {
                    put("id", pack.id)
                    put("name", pack.name)
                    put("stickerIds", JSONArray(pack.stickerIds))
                    put("createdAtMillis", pack.createdAtMillis)
                    put("updatedAtMillis", pack.updatedAtMillis)
                }
            )
        }
        prefs(context).edit().putString(KEY_PACKS_JSON, arr.toString()).apply()
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList(length()) {
            for (i in 0 until length()) {
                val v = optString(i)
                if (v.isNotBlank()) add(v)
            }
        }
    }
}
