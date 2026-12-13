package com.pixora.studio.managers

import android.content.Context
import com.pixora.studio.models.VisualEffectCategory
import com.pixora.studio.models.VisualEffectType

enum class EffectBrowseFilterTab {
    ALL,
    RECENT,
    FAVORITES
}

object EffectHistoryManager {

    private const val PREFS_NAME = "pixora_effects_studio"
    private const val KEY_RECENTS = "recent_effect_types"
    private const val KEY_FAVORITES = "favorite_effect_types"
    private const val MAX_RECENTS = 12

    fun getRecentTypes(context: Context): List<VisualEffectType> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_RECENTS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(',')
            .mapNotNull { token -> runCatching { VisualEffectType.valueOf(token.trim()) }.getOrNull() }
    }

    fun recordRecent(context: Context, type: VisualEffectType) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val list = getRecentTypes(context).toMutableList()
        list.remove(type)
        list.add(0, type)
        val trimmed = list.take(MAX_RECENTS).joinToString(",") { it.name }
        prefs.edit().putString(KEY_RECENTS, trimmed).apply()
    }

    fun getFavoriteTypes(context: Context): Set<VisualEffectType> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getStringSet(KEY_FAVORITES, emptySet()).orEmpty()
        return stored.mapNotNull { token ->
            runCatching { VisualEffectType.valueOf(token) }.getOrNull()
        }.toSet()
    }

    fun toggleFavorite(context: Context, type: VisualEffectType): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = getFavoriteTypes(context).toMutableSet()
        val nowFav = if (type in set) {
            set.remove(type)
            false
        } else {
            set.add(type)
            true
        }
        prefs.edit().putStringSet(KEY_FAVORITES, set.map { it.name }.toSet()).apply()
        return nowFav
    }

    fun queryEffects(
        context: Context,
        query: String,
        category: VisualEffectCategory?,
        filterTab: EffectBrowseFilterTab
    ): List<VisualEffectType> {
        val recentOrder = getRecentTypes(context)
        val favorites = getFavoriteTypes(context)
        val base: List<VisualEffectType> = when (filterTab) {
            EffectBrowseFilterTab.ALL -> VisualEffectType.entries
            EffectBrowseFilterTab.RECENT -> recentOrder
            EffectBrowseFilterTab.FAVORITES -> VisualEffectType.entries.filter { it in favorites }
        }
        val byCat = if (category == null) base else base.filter { it.category == category }
        val q = query.trim().lowercase()
        if (q.isEmpty()) return byCat
        return byCat.filter { fx ->
            val label = context.getString(fx.labelRes).lowercase()
            val desc = context.getString(fx.descriptionRes).lowercase()
            val catName = context.getString(fx.category.labelRes).lowercase()
            label.contains(q) || desc.contains(q) || catName.contains(q) || fx.name.lowercase().contains(q)
        }
    }
}
