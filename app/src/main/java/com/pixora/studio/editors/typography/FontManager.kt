package com.pixora.studio.editors.typography

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.res.ResourcesCompat
import com.pixora.studio.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

enum class FontSourceType {
    BUNDLED, SYSTEM, CUSTOM
}

enum class FontFilterTab {
    ALL, RECENT, FAVORITES, CUSTOM
}

data class FontDescriptor(
    val id: String,
    val displayName: String,
    val sourceType: FontSourceType,
    val resId: Int = 0,
    val systemFamily: String? = null,
    val defaultStyle: Int = Typeface.NORMAL,
    val filePath: String? = null
)

object FontManager {

    private const val PREFS_NAME = "pixora_font_manager"
    private const val KEY_CUSTOM_FONTS = "custom_fonts"
    private const val KEY_RECENT_FONTS = "recent_fonts"
    private const val KEY_FAVORITE_FONTS = "favorite_fonts"
    private const val MAX_RECENT_FONTS = 8

    val builtInFonts: List<FontDescriptor> = listOf(
        FontDescriptor("bundled_plus_jakarta", "Plus Jakarta Sans", FontSourceType.BUNDLED, resId = R.font.plus_jakarta_sans),
        FontDescriptor("bundled_inter", "Inter Clean", FontSourceType.BUNDLED, resId = R.font.inter),
        FontDescriptor("sys_sans", "Modern Sans", FontSourceType.SYSTEM, systemFamily = "sans-serif"),
        FontDescriptor("sys_condensed", "Condensed Editorial", FontSourceType.SYSTEM, systemFamily = "sans-serif-condensed"),
        FontDescriptor("sys_black", "Display Black", FontSourceType.SYSTEM, systemFamily = "sans-serif-black"),
        FontDescriptor("sys_light", "Minimal Light", FontSourceType.SYSTEM, systemFamily = "sans-serif-light"),
        FontDescriptor("sys_serif", "Classic Serif", FontSourceType.SYSTEM, systemFamily = "serif"),
        FontDescriptor("sys_mono", "Studio Mono", FontSourceType.SYSTEM, systemFamily = "monospace"),
        FontDescriptor("sys_casual", "Casual Script", FontSourceType.SYSTEM, systemFamily = "casual"),
        FontDescriptor("sys_cursive", "Elegant Cursive", FontSourceType.SYSTEM, systemFamily = "cursive")
    )

    private val customFonts = mutableListOf<FontDescriptor>()
    private val recentFontIds = mutableListOf<String>()
    private val favoriteFontIds = linkedSetOf("bundled_plus_jakarta", "sys_serif")
    private val typefaceCache = mutableMapOf<String, Typeface>()
    @Volatile
    private var loaded = false

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_CUSTOM_FONTS, null)?.let { json ->
            runCatching {
                val arr = JSONArray(json)
                customFonts.clear()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val path = obj.getString("path")
                    if (File(path).exists()) {
                        customFonts.add(
                            FontDescriptor(
                                id = obj.getString("id"),
                                displayName = obj.getString("name"),
                                sourceType = FontSourceType.CUSTOM,
                                filePath = path
                            )
                        )
                    }
                }
            }
        }
        prefs.getString(KEY_RECENT_FONTS, null)?.let { json ->
            runCatching {
                val arr = JSONArray(json)
                recentFontIds.clear()
                for (i in 0 until arr.length()) recentFontIds.add(arr.getString(i))
            }
        }
        prefs.getString(KEY_FAVORITE_FONTS, null)?.let { json ->
            runCatching {
                val arr = JSONArray(json)
                favoriteFontIds.clear()
                for (i in 0 until arr.length()) favoriteFontIds.add(arr.getString(i))
            }
        }
        loaded = true
    }

    fun getAllFonts(context: Context? = null): List<FontDescriptor> {
        context?.let { ensureLoaded(it) }
        return customFonts + builtInFonts
    }

    fun filterFonts(
        allFonts: List<FontDescriptor>,
        query: String,
        tab: FontFilterTab,
        recentIds: List<String> = recentFontIds,
        favoriteIds: Set<String> = favoriteFontIds
    ): List<FontDescriptor> {
        val byTab = when (tab) {
            FontFilterTab.ALL -> allFonts
            FontFilterTab.RECENT -> {
                val map = allFonts.associateBy { it.id }
                recentIds.mapNotNull { map[it] }
            }
            FontFilterTab.FAVORITES -> allFonts.filter { it.id in favoriteIds }
            FontFilterTab.CUSTOM -> allFonts.filter { it.sourceType == FontSourceType.CUSTOM }
        }
        val q = query.trim()
        if (q.isEmpty()) return byTab
        return byTab.filter { it.displayName.contains(q, ignoreCase = true) }
    }

    fun getFavoriteIds(context: Context? = null): Set<String> {
        context?.let { ensureLoaded(it) }
        return favoriteFontIds.toSet()
    }

    fun getRecentIds(context: Context? = null): List<String> {
        context?.let { ensureLoaded(it) }
        return recentFontIds.toList()
    }

    fun isFavorite(fontId: String): Boolean = fontId in favoriteFontIds

    fun toggleFavorite(context: Context?, fontId: String) {
        context?.let { ensureLoaded(it) }
        if (fontId in favoriteFontIds) {
            favoriteFontIds.remove(fontId)
        } else {
            favoriteFontIds.add(fontId)
        }
        context?.let { ctx ->
            val arr = JSONArray().apply { favoriteFontIds.forEach { put(it) } }
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_FAVORITE_FONTS, arr.toString())
                .apply()
        }
    }

    fun recordRecent(context: Context?, fontId: String) {
        context?.let { ensureLoaded(it) }
        recentFontIds.remove(fontId)
        recentFontIds.add(0, fontId)
        if (recentFontIds.size > MAX_RECENT_FONTS) {
            recentFontIds.subList(MAX_RECENT_FONTS, recentFontIds.size).clear()
        }
        context?.let { ctx ->
            val arr = JSONArray().apply { recentFontIds.forEach { put(it) } }
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_RECENT_FONTS, arr.toString())
                .apply()
        }
    }

    fun importCustomFont(context: Context, uri: Uri): Result<FontDescriptor> {
        ensureLoaded(context)
        return runCatching {
            val rawName = resolveDisplayName(context, uri) ?: "Custom_Font_${System.currentTimeMillis()}.ttf"
            val ext = rawName.substringAfterLast('.', "").lowercase()
            require(ext == "ttf" || ext == "otf") { "Only .ttf and .otf files are supported" }

            val fontsDir = File(context.filesDir, "custom_fonts").apply { if (!exists()) mkdirs() }
            val uniqueToken = UUID.randomUUID().toString()
            val safeFile = File(fontsDir, "font_$uniqueToken.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(safeFile).use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalStateException("Unable to read selected font")

            // Validate font can actually be loaded by Android Skia/Typeface
            val tf = runCatching { Typeface.createFromFile(safeFile) }.getOrNull()
            if (tf == null) {
                safeFile.delete()
                throw IllegalArgumentException("Invalid font binary")
            }

            val cleanDisplay = rawName.substringBeforeLast('.')
                .replace('_', ' ')
                .replace('-', ' ')
                .trim()
                .ifBlank { "Custom Font" }

            val descriptor = FontDescriptor(
                id = "custom_$uniqueToken",
                displayName = cleanDisplay,
                sourceType = FontSourceType.CUSTOM,
                filePath = safeFile.absolutePath
            )
            customFonts.add(0, descriptor)
            typefaceCache[descriptor.id] = tf
            saveCustomFonts(context)
            recordRecent(context, descriptor.id)
            descriptor
        }
    }

    fun registerRestoredCustomFont(
        context: Context,
        fontId: String,
        displayName: String,
        sourceFontFile: File
    ): FontDescriptor? {
        ensureLoaded(context)
        if (!sourceFontFile.exists() || sourceFontFile.length() <= 0L) return null
        val ext = sourceFontFile.extension.lowercase().let { if (it == "otf") "otf" else "ttf" }
        val fontsDir = File(context.filesDir, "custom_fonts").apply { if (!exists()) mkdirs() }
        val safeId = fontId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "custom_${UUID.randomUUID()}" }
        val existingById = customFonts.firstOrNull { it.id == fontId }
        val existingFile = existingById?.filePath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
        val destFile = existingFile ?: File(fontsDir, "restored_${safeId}.$ext")
        runCatching {
            if (existingFile == null && sourceFontFile.canonicalPath != destFile.canonicalPath) {
                sourceFontFile.copyTo(destFile, overwrite = true)
            }
        }.onFailure { return null }

        val tf = runCatching { Typeface.createFromFile(destFile) }.getOrNull() ?: run {
            if (existingFile == null) destFile.delete()
            return null
        }

        val existingIdx = customFonts.indexOfFirst { it.id == fontId }
        val descriptor = FontDescriptor(
            id = fontId,
            displayName = displayName.ifBlank { "Custom Font" },
            sourceType = FontSourceType.CUSTOM,
            filePath = destFile.absolutePath
        )
        if (existingIdx >= 0) {
            customFonts[existingIdx] = descriptor
        } else {
            customFonts.add(0, descriptor)
        }
        typefaceCache[fontId] = tf
        saveCustomFonts(context)
        return descriptor
    }

    fun findDescriptor(context: Context?, fontId: String): FontDescriptor? {
        return getAllFonts(context).firstOrNull { it.id == fontId }
    }

    fun resolveTypeface(
        context: Context?,
        fontId: String,
        isBold: Boolean,
        isItalic: Boolean
    ): Typeface {
        val style = when {
            isBold && isItalic -> Typeface.BOLD_ITALIC
            isBold -> Typeface.BOLD
            isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        if (context == null) {
            return Typeface.create(Typeface.SANS_SERIF, style)
        }
        ensureLoaded(context)
        val desc = getAllFonts(context).firstOrNull { it.id == fontId }
        val base = getBaseTypeface(context, fontId)
        if (style == Typeface.NORMAL) {
            return base
        }
        // For single-file custom fonts (including Bengali custom TTF/OTF), avoid overriding if NORMAL works;
        // Typeface.create with style preserves base font + synthesizes style cleanly in Skia/Minikin.
        if (desc?.sourceType == FontSourceType.CUSTOM && isBold && !isItalic) {
            return base
        }
        return Typeface.create(base, style)
    }

    fun getBaseTypeface(context: Context, fontId: String): Typeface {
        typefaceCache[fontId]?.let { return it }
        val desc = getAllFonts(context).firstOrNull { it.id == fontId }
            ?: return Typeface.SANS_SERIF

        val resolved = when (desc.sourceType) {
            FontSourceType.BUNDLED -> {
                runCatching { ResourcesCompat.getFont(context, desc.resId) }.getOrNull()
                    ?: Typeface.SANS_SERIF
            }
            FontSourceType.SYSTEM -> {
                Typeface.create(desc.systemFamily ?: "sans-serif", desc.defaultStyle)
            }
            FontSourceType.CUSTOM -> {
                val path = desc.filePath
                if (path != null && File(path).exists()) {
                    runCatching { Typeface.createFromFile(path) }.getOrNull() ?: Typeface.SANS_SERIF
                } else {
                    Typeface.SANS_SERIF
                }
            }
        }
        typefaceCache[fontId] = resolved
        return resolved
    }

    fun resetForTest(context: Context? = null) {
        customFonts.clear()
        typefaceCache.clear()
        loaded = false
        context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()?.clear()?.commit()
    }

    private fun saveCustomFonts(context: Context) {
        val arr = JSONArray()
        customFonts.forEach { font ->
            val obj = JSONObject()
            obj.put("id", font.id)
            obj.put("name", font.displayName)
            obj.put("path", font.filePath)
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_FONTS, arr.toString())
            .commit()
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
        }
        return uri.lastPathSegment
    }
}
