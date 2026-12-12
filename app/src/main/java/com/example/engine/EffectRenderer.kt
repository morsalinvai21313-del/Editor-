package com.example.engine

import android.graphics.Bitmap
import android.util.LruCache
import com.example.model.AppliedEffectNode
import com.example.model.LayerBlendMode
import com.example.model.VisualEffectCategory
import com.example.model.VisualEffectType
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object EffectRenderer {

    private val stackPreviewCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = if (value.isRecycled) 0 else value.byteCount
    }

    fun clearCache() {
        stackPreviewCache.evictAll()
    }

    /**
     * Applies a non-destructive stack of [AppliedEffectNode]s sequentially onto [source].
     * Always returns a mutable ARGB_8888 Bitmap (or a new copy if [stack] has no active nodes).
     */
    fun renderEffectStack(
        source: Bitmap,
        stack: List<AppliedEffectNode>,
        useCache: Boolean = true,
        preserveSourceAlpha: Boolean = false
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        val activeNodes = stack.filter { it.enabled }
        if (activeNodes.isEmpty()) {
            return source.copy(Bitmap.Config.ARGB_8888, true)
        }

        val cacheKey = if (useCache) buildStackCacheKey(source, activeNodes, preserveSourceAlpha) else null
        if (cacheKey != null) {
            stackPreviewCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { cached ->
                return cached.copy(Bitmap.Config.ARGB_8888, true)
            }
        }

        var current = source
        activeNodes.forEach { node ->
            val next = applySingleEffect(current, node, preserveSourceAlpha)
            if (current !== source && current !== next && !current.isRecycled) {
                current.recycle()
            }
            current = next
        }

        val finalBmp = if (current === source) {
            source.copy(Bitmap.Config.ARGB_8888, true)
        } else {
            current
        }

        if (cacheKey != null && !finalBmp.isRecycled && finalBmp.byteCount <= 4 * 1024 * 1024) {
            stackPreviewCache.put(cacheKey, finalBmp.copy(Bitmap.Config.ARGB_8888, false))
        }

        return finalBmp
    }

    fun applySingleEffect(
        source: Bitmap,
        node: AppliedEffectNode,
        preserveSourceAlpha: Boolean = false
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        if (!node.enabled) return source.copy(Bitmap.Config.ARGB_8888, true)
        val opacity = (node.params.opacity / 100f).coerceIn(0f, 1f)
        if (opacity <= 0.005f) return source.copy(Bitmap.Config.ARGB_8888, true)

        val maskAlpha = MaskRenderer.renderMaskAlpha(source.width, source.height, node.mask)

        val out = when (node.type.category) {
            VisualEffectCategory.BLUR -> {
                val blurred = BlurEngine.applyBlurEffect(source, node.type, node.params)
                val blended = if (node.blendMode != LayerBlendMode.NORMAL || opacity < 0.995f || maskAlpha != null) {
                    val mixed = BlendModeRenderer.blendEffectedLayer(
                        base = source,
                        effected = blurred,
                        blendMode = node.blendMode,
                        opacity = opacity,
                        maskAlpha = maskAlpha
                    )
                    if (blurred !== source && !blurred.isRecycled) blurred.recycle()
                    mixed
                } else {
                    blurred
                }
                blended
            }

            VisualEffectCategory.LIGHTING -> {
                LightingEffectEngine.applyLightingEffect(
                    source = source,
                    type = node.type,
                    params = node.params,
                    blendMode = node.blendMode,
                    maskAlpha = maskAlpha
                )
            }

            VisualEffectCategory.CINEMATIC -> {
                val processed = ColorGradingEngine.applyCinematicEffect(
                    source = source,
                    type = node.type,
                    params = node.params,
                    blendMode = node.blendMode
                )
                val needsMaskOrOpacity = (node.type != VisualEffectType.DOUBLE_EXPOSURE &&
                    node.type != VisualEffectType.COLOR_TINT &&
                    node.blendMode != LayerBlendMode.NORMAL) ||
                    opacity < 0.995f ||
                    maskAlpha != null

                if (needsMaskOrOpacity) {
                    val blendToUse = if (node.type == VisualEffectType.DOUBLE_EXPOSURE || node.type == VisualEffectType.COLOR_TINT) {
                        LayerBlendMode.NORMAL
                    } else {
                        node.blendMode
                    }
                    val mixed = BlendModeRenderer.blendEffectedLayer(
                        base = source,
                        effected = processed,
                        blendMode = blendToUse,
                        opacity = opacity,
                        maskAlpha = maskAlpha
                    )
                    if (processed !== source && !processed.isRecycled) processed.recycle()
                    mixed
                } else {
                    processed
                }
            }
        }

        if (preserveSourceAlpha && node.type.category == VisualEffectCategory.LIGHTING && node.type != VisualEffectType.NEON_GLOW) {
            clipToSourceAlpha(out, source)
        }
        return out
    }

    /**
     * Generates a crisp small thumbnail showing a live preview of [type] on the user's photo.
     */
    fun generateEffectThumbnail(previewBitmap: Bitmap, type: VisualEffectType): Bitmap {
        val targetSide = 128
        val scale = min(1f, targetSide.toFloat() / max(previewBitmap.width, previewBitmap.height).toFloat())
        val tw = (previewBitmap.width * scale).roundToInt().coerceAtLeast(32)
        val th = (previewBitmap.height * scale).roundToInt().coerceAtLeast(32)
        val tiny = Bitmap.createScaledBitmap(previewBitmap, tw, th, true)
        val sampleNode = AppliedEffectNode(
            id = "thumb_${type.name}",
            type = type,
            params = type.defaultParams().let { p ->
                // Exaggerate slightly on tiny 128px preview so thumbnail clearly conveys each FX character
                when (type) {
                    VisualEffectType.GAUSSIAN_BLUR -> p.copy(radius = 58f, intensity = 85f)
                    VisualEffectType.MOTION_BLUR, VisualEffectType.DIRECTIONAL_BLUR -> p.copy(distance = 64f, strength = 85f)
                    VisualEffectType.RADIAL_BLUR, VisualEffectType.ZOOM_BLUR -> p.copy(strength = 85f, intensity = 85f, distance = 60f)
                    VisualEffectType.VIGNETTE -> p.copy(strength = 88f, radius = 44f)
                    else -> p.copy(intensity = 82f)
                }
            }
        )
        val out = applySingleEffect(tiny, sampleNode)
        if (tiny !== out && !tiny.isRecycled) tiny.recycle()
        return out
    }

    private fun clipToSourceAlpha(target: Bitmap, alphaSource: Bitmap) {
        if (target.isRecycled || alphaSource.isRecycled) return
        val w = min(target.width, alphaSource.width)
        val h = min(target.height, alphaSource.height)
        if (w <= 0 || h <= 0) return

        val stripRows = max(1, (262_144 / w).coerceIn(1, h))
        val dstPix = IntArray(w * stripRows)
        val srcPix = IntArray(w * stripRows)
        var startY = 0
        while (startY < h) {
            val rows = min(stripRows, h - startY)
            val count = rows * w
            target.getPixels(dstPix, 0, w, 0, startY, w, rows)
            alphaSource.getPixels(srcPix, 0, w, 0, startY, w, rows)
            for (i in 0 until count) {
                val sa = (srcPix[i] ushr 24) and 0xFF
                if (sa == 0) {
                    dstPix[i] = 0
                } else if (sa < 255) {
                    val da = (dstPix[i] ushr 24) and 0xFF
                    val combinedA = ((da * sa) / 255).coerceIn(0, 255)
                    dstPix[i] = (combinedA shl 24) or (dstPix[i] and 0x00FFFFFF)
                }
            }
            target.setPixels(dstPix, 0, w, 0, startY, w, rows)
            startY += rows
        }
    }

    private fun buildStackCacheKey(
        source: Bitmap,
        activeNodes: List<AppliedEffectNode>,
        preserveSourceAlpha: Boolean
    ): String {
        val w = source.width
        val h = source.height
        val cx = w / 2
        val cy = h / 2
        val cSample = if (w > 0 && h > 0) source.getPixel(cx, cy) else 0
        val tl = if (w > 2 && h > 2) source.getPixel(1, 1) else 0
        val tr = if (w > 2 && h > 2) source.getPixel(w - 2, 1) else 0
        val bl = if (w > 2 && h > 2) source.getPixel(1, h - 2) else 0
        val br = if (w > 2 && h > 2) source.getPixel(w - 2, h - 2) else 0
        val sampleHash = cSample xor (tl * 31) xor (tr * 131) xor (bl * 997) xor (br * 8191)
        return "${w}x${h}_${sampleHash}_${preserveSourceAlpha}_${activeNodes.hashCode()}"
    }
}
