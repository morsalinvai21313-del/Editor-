package com.pixora.studio.managers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.pixora.studio.models.CustomFilterPreset
import com.pixora.studio.models.FilterPreset
import com.pixora.studio.models.FilterState
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object ImageFilterManager {

    private const val PREFS_NAME = "pixora_custom_filters"
    private const val KEY_PRESETS = "custom_presets_json"

    private val customPresetsMemory = mutableListOf<CustomFilterPreset>()

    private val identityArray = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    )

    fun buildFilterColorMatrix(filter: FilterState): ColorMatrix? {
        val t = (filter.intensity / 100f).coerceIn(0f, 1f)
        if (filter.isDefault() || t <= 0.005f) return null

        val target = if (filter.preset == FilterPreset.CUSTOM && filter.customMatrix != null && filter.customMatrix.size == 20) {
            filter.customMatrix.toFloatArray()
        } else {
            getPresetMatrix(filter.preset).array
        }
        val blended = FloatArray(20)
        for (i in 0 until 20) {
            blended[i] = identityArray[i] + (target[i] - identityArray[i]) * t
        }
        return ColorMatrix(blended)
    }

    fun generateThumbnail(source: Bitmap, preset: FilterPreset, customMatrix: List<Float>? = null): Bitmap {
        val thumbSize = 144
        val scaled = Bitmap.createScaledBitmap(source, thumbSize, thumbSize, true)
        if (preset == FilterPreset.ORIGINAL) return scaled

        val out = Bitmap.createBitmap(thumbSize, thumbSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val matrix = if (preset == FilterPreset.CUSTOM && customMatrix != null && customMatrix.size == 20) {
            ColorMatrix(customMatrix.toFloatArray())
        } else {
            getPresetMatrix(preset)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        if (scaled !== source && scaled !== out) scaled.recycle()
        return out
    }

    fun getCustomPresets(context: Context? = null): List<CustomFilterPreset> {
        if (customPresetsMemory.isEmpty() && context != null) {
            loadCustomPresetsFromPrefs(context)
        }
        return customPresetsMemory.toList()
    }

    fun saveCustomPreset(
        context: Context?,
        name: String,
        matrixValues: List<Float>
    ): CustomFilterPreset {
        val cleanName = name.trim().ifEmpty { "Preset ${customPresetsMemory.size + 1}" }
        val normalized = if (matrixValues.size == 20) matrixValues else identityArray.toList()
        val preset = CustomFilterPreset(
            id = "cflt_${UUID.randomUUID()}",
            name = cleanName,
            matrixValues = normalized
        )
        customPresetsMemory.add(0, preset)
        if (context != null) persistCustomPresets(context)
        return preset
    }

    fun deleteCustomPreset(context: Context?, presetId: String) {
        customPresetsMemory.removeAll { it.id == presetId }
        if (context != null) persistCustomPresets(context)
    }

    private fun loadCustomPresetsFromPrefs(context: Context) {
        runCatching {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_PRESETS, null) ?: return
            val arr = JSONArray(raw)
            customPresetsMemory.clear()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val name = obj.optString("name")
                val matArr = obj.optJSONArray("matrix") ?: continue
                if (id.isNotBlank() && matArr.length() == 20) {
                    val values = List(20) { idx -> matArr.optDouble(idx, identityArray[idx].toDouble()).toFloat() }
                    customPresetsMemory.add(CustomFilterPreset(id, name, values))
                }
            }
        }
    }

    private fun persistCustomPresets(context: Context) {
        runCatching {
            val arr = JSONArray()
            customPresetsMemory.forEach { preset ->
                val obj = JSONObject()
                obj.put("id", preset.id)
                obj.put("name", preset.name)
                val matArr = JSONArray()
                preset.matrixValues.forEach { v -> matArr.put(v.toDouble()) }
                obj.put("matrix", matArr)
                arr.put(obj)
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PRESETS, arr.toString())
                .apply()
        }
    }

    fun getPresetMatrix(preset: FilterPreset): ColorMatrix = when (preset) {
        FilterPreset.ORIGINAL, FilterPreset.CUSTOM -> ColorMatrix()

        FilterPreset.WARM -> ColorMatrix(
            floatArrayOf(
                1.12f, 0.02f, 0f, 0f, 10f,
                0f, 1.03f, 0f, 0f, 4f,
                0f, 0f, 0.86f, 0f, -8f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.COOL -> ColorMatrix(
            floatArrayOf(
                0.88f, 0f, 0.04f, 0f, -6f,
                0f, 1.02f, 0.03f, 0f, 2f,
                0f, 0.04f, 1.15f, 0f, 12f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.VINTAGE -> ColorMatrix(
            floatArrayOf(
                0.92f, 0.12f, 0.05f, 0f, 14f,
                0.04f, 0.88f, 0.06f, 0f, 10f,
                0.02f, 0.08f, 0.70f, 0f, 16f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.CINEMATIC -> ColorMatrix(
            floatArrayOf(
                1.14f, -0.04f, -0.02f, 0f, -6f,
                0.02f, 1.06f, -0.02f, 0f, -4f,
                -0.02f, 0.05f, 1.10f, 0f, 6f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.BW -> ColorMatrix().apply {
            setSaturation(0f)
            postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1.18f, 0f, 0f, 0f, -18f,
                        0f, 1.18f, 0f, 0f, -18f,
                        0f, 0f, 1.18f, 0f, -18f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }

        FilterPreset.DRAMATIC -> ColorMatrix().apply {
            setSaturation(0.76f)
            postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1.32f, 0f, 0f, 0f, -34f,
                        0f, 1.28f, 0f, 0f, -30f,
                        0f, 0f, 1.36f, 0f, -26f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }

        FilterPreset.SOFT -> ColorMatrix(
            floatArrayOf(
                0.94f, 0.04f, 0.02f, 0f, 14f,
                0.02f, 0.94f, 0.02f, 0f, 12f,
                0.02f, 0.02f, 0.96f, 0f, 14f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.PORTRAIT -> ColorMatrix(
            floatArrayOf(
                1.08f, 0.03f, 0f, 0f, 8f,
                0.01f, 1.03f, 0.01f, 0f, 5f,
                0f, 0f, 0.96f, 0f, 2f,
                0f, 0f, 0f, 1f, 0f
            )
        )

        FilterPreset.NATURAL -> ColorMatrix().apply {
            setSaturation(1.16f)
            postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1.05f, 0f, 0f, 0f, -4f,
                        0f, 1.05f, 0f, 0f, -4f,
                        0f, 0f, 1.05f, 0f, -4f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
    }
}
