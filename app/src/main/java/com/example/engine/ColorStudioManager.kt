package com.example.engine

import android.content.Context
import android.content.SharedPreferences
import com.example.model.TextGradientConfig
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ColorStudioManager {

    private const val PREFS_NAME = "pixora_color_studio"
    private const val KEY_RECENT_COLORS = "recent_colors"
    private const val KEY_SAVED_COLORS = "saved_colors"
    private const val KEY_SAVED_GRADIENTS = "saved_gradients"
    private const val MAX_RECENT = 14
    private const val MAX_SAVED = 24

    val defaultPalette: List<Int> = listOf(
        0xFFFFFFFF.toInt(),
        0xFF121214.toInt(),
        0xFFFF525A.toInt(),
        0xFFEC3874.toInt(),
        0xFFFF9800.toInt(),
        0xFFFFD54F.toInt(),
        0xFF66BB6A.toInt(),
        0xFF26C6DA.toInt(),
        0xFF4FC3F7.toInt(),
        0xFF8B5CF6.toInt(),
        0xFFF48FB1.toInt(),
        0xFFB0BEC5.toInt()
    )

    val defaultGradients: List<TextGradientConfig> = listOf(
        TextGradientConfig(enabled = true, colors = listOf(0xFFFF5E4D.toInt(), 0xFFEC3874.toInt()), angleDegrees = 0f),
        TextGradientConfig(enabled = true, colors = listOf(0xFFFFD54F.toInt(), 0xFFFF525A.toInt()), angleDegrees = 45f),
        TextGradientConfig(enabled = true, colors = listOf(0xFF4FC3F7.toInt(), 0xFF8B5CF6.toInt()), angleDegrees = 45f),
        TextGradientConfig(enabled = true, colors = listOf(0xFF66BB6A.toInt(), 0xFF26C6DA.toInt()), angleDegrees = 90f),
        TextGradientConfig(enabled = true, colors = listOf(0xFFFFFFFF.toInt(), 0xFF9A9AA6.toInt()), angleDegrees = 90f),
        TextGradientConfig(
            enabled = true,
            colors = listOf(0xFFFF5E4D.toInt(), 0xFFFFD54F.toInt(), 0xFF4FC3F7.toInt()),
            stops = listOf(0f, 0.5f, 1f),
            angleDegrees = 0f
        )
    )

    private val recentColors = mutableListOf<Int>()
    private val savedColors = mutableListOf<Int>().apply { addAll(defaultPalette) }
    private val savedGradients = mutableListOf<TextGradientConfig>().apply { addAll(defaultGradients) }
    private var initialized = false

    fun ensureLoaded(context: Context) {
        if (initialized) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        loadFromPrefs(prefs)
        initialized = true
    }

    private fun loadFromPrefs(prefs: SharedPreferences) {
        prefs.getString(KEY_RECENT_COLORS, null)?.let { json ->
            runCatching {
                val arr = JSONArray(json)
                recentColors.clear()
                for (i in 0 until arr.length()) recentColors.add(arr.getInt(i))
            }
        }
        prefs.getString(KEY_SAVED_COLORS, null)?.let { json ->
            runCatching {
                val arr = JSONArray(json)
                if (arr.length() > 0) {
                    savedColors.clear()
                    for (i in 0 until arr.length()) savedColors.add(arr.getInt(i))
                }
            }
        }
        prefs.getString(KEY_SAVED_GRADIENTS, null)?.let { json ->
            runCatching {
                val arr = JSONArray(json)
                if (arr.length() > 0) {
                    savedGradients.clear()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val colsArr = obj.getJSONArray("colors")
                        val cols = List(colsArr.length()) { idx -> colsArr.getInt(idx) }
                        val stopsArr = obj.optJSONArray("stops")
                        val stops = if (stopsArr != null && stopsArr.length() == cols.size) {
                            List(stopsArr.length()) { idx -> stopsArr.getDouble(idx).toFloat() }
                        } else {
                            List(cols.size) { idx -> idx.toFloat() / (cols.size - 1).coerceAtLeast(1) }
                        }
                        savedGradients.add(
                            TextGradientConfig(
                                enabled = true,
                                isRadial = obj.optBoolean("isRadial", false),
                                colors = cols,
                                stops = stops,
                                angleDegrees = obj.optDouble("angle", 0.0).toFloat(),
                                centerX = obj.optDouble("cx", 0.5).toFloat(),
                                centerY = obj.optDouble("cy", 0.5).toFloat()
                            )
                        )
                    }
                }
            }
        }
    }

    fun getRecentColors(context: Context? = null): List<Int> {
        context?.let { ensureLoaded(it) }
        return recentColors.toList()
    }

    fun getSavedColors(context: Context? = null): List<Int> {
        context?.let { ensureLoaded(it) }
        return savedColors.toList()
    }

    fun getSavedGradients(context: Context? = null): List<TextGradientConfig> {
        context?.let { ensureLoaded(it) }
        return savedGradients.toList()
    }

    fun recordRecentColor(context: Context?, colorInt: Int) {
        context?.let { ensureLoaded(it) }
        recentColors.remove(colorInt)
        recentColors.add(0, colorInt)
        if (recentColors.size > MAX_RECENT) {
            recentColors.subList(MAX_RECENT, recentColors.size).clear()
        }
        context?.let { saveInts(it, KEY_RECENT_COLORS, recentColors) }
    }

    fun saveColorToPalette(context: Context?, colorInt: Int) {
        context?.let { ensureLoaded(it) }
        savedColors.remove(colorInt)
        savedColors.add(0, colorInt)
        if (savedColors.size > MAX_SAVED) {
            savedColors.subList(MAX_SAVED, savedColors.size).clear()
        }
        context?.let { saveInts(it, KEY_SAVED_COLORS, savedColors) }
    }

    fun saveGradient(context: Context?, config: TextGradientConfig) {
        context?.let { ensureLoaded(it) }
        val normalized = config.copy(enabled = true)
        savedGradients.removeAll { it == normalized }
        savedGradients.add(0, normalized)
        if (savedGradients.size > MAX_SAVED) {
            savedGradients.subList(MAX_SAVED, savedGradients.size).clear()
        }
        context?.let { ctx ->
            val arr = JSONArray()
            savedGradients.forEach { grad ->
                val obj = JSONObject()
                obj.put("isRadial", grad.isRadial)
                obj.put("angle", grad.angleDegrees.toDouble())
                obj.put("cx", grad.centerX.toDouble())
                obj.put("cy", grad.centerY.toDouble())
                obj.put("colors", JSONArray().apply { grad.colors.forEach { put(it) } })
                obj.put("stops", JSONArray().apply { grad.stops.forEach { put(it.toDouble()) } })
                arr.put(obj)
            }
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SAVED_GRADIENTS, arr.toString())
                .apply()
        }
    }

    private fun saveInts(context: Context, key: String, values: List<Int>) {
        val arr = JSONArray().apply { values.forEach { put(it) } }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(key, arr.toString())
            .apply()
    }

    // Pure-Kotlin Color Math (works identically on Android & JVM unit tests)

    fun argb(a: Int, r: Int, g: Int, b: Int): Int {
        return ((a and 0xFF) shl 24) or
            ((r and 0xFF) shl 16) or
            ((g and 0xFF) shl 8) or
            (b and 0xFF)
    }

    fun rgb(r: Int, g: Int, b: Int): Int = argb(255, r, g, b)

    fun alpha(color: Int): Int = (color ushr 24) and 0xFF
    fun red(color: Int): Int = (color ushr 16) and 0xFF
    fun green(color: Int): Int = (color ushr 8) and 0xFF
    fun blue(color: Int): Int = color and 0xFF

    fun withAlpha(color: Int, opacity: Float): Int {
        val origA = alpha(color)
        val nextA = (origA * opacity.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (nextA shl 24)
    }

    fun parseHexColor(raw: String): Int? {
        val cleaned = raw.trim().removePrefix("#")
        if (cleaned.length != 6 && cleaned.length != 8) return null
        val parsed = cleaned.toLongOrNull(16) ?: return null
        return if (cleaned.length == 6) {
            (0xFF000000L or parsed).toInt()
        } else {
            parsed.toInt()
        }
    }

    fun formatHexColor(color: Int, includeAlpha: Boolean = false): String {
        return if (includeAlpha) {
            String.format("#%08X", color)
        } else {
            String.format("#%06X", color and 0x00FFFFFF)
        }
    }

    fun rgbToHsv(color: Int): FloatArray {
        val r = red(color) / 255f
        val g = green(color) / 255f
        val b = blue(color) / 255f
        val maxVal = max(r, max(g, b))
        val minVal = min(r, min(g, b))
        val delta = maxVal - minVal

        val h = when {
            delta < 1e-5f -> 0f
            maxVal == r -> 60f * (((g - b) / delta) % 6f)
            maxVal == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val s = if (maxVal < 1e-5f) 0f else delta / maxVal
        return floatArrayOf(h, s, maxVal)
    }

    fun hsvToColorInt(h: Float, s: Float, v: Float, alphaByte: Int = 255): Int {
        val hue = ((h % 360f) + 360f) % 360f
        val sat = s.coerceIn(0f, 1f)
        val valNorm = v.coerceIn(0f, 1f)
        val c = valNorm * sat
        val x = c * (1f - abs(((hue / 60f) % 2f) - 1f))
        val m = valNorm - c
        val (rf, gf, bf) = when {
            hue < 60f -> Triple(c, x, 0f)
            hue < 120f -> Triple(x, c, 0f)
            hue < 180f -> Triple(0f, c, x)
            hue < 240f -> Triple(0f, x, c)
            hue < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return argb(
            alphaByte.coerceIn(0, 255),
            ((rf + m) * 255f).roundToInt().coerceIn(0, 255),
            ((gf + m) * 255f).roundToInt().coerceIn(0, 255),
            ((bf + m) * 255f).roundToInt().coerceIn(0, 255)
        )
    }
}
