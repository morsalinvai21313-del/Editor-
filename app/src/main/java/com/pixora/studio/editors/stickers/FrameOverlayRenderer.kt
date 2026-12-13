package com.pixora.studio.editors.stickers

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import com.pixora.studio.models.FrameCategory
import com.pixora.studio.models.FramePresetDefinition
import com.pixora.studio.models.StickerFrameStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object FrameOverlayRenderer {

    private val thumbCache = object : LruCache<String, Bitmap>(3 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val frameBitmapCache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    val allPresets: List<FramePresetDefinition> = listOf(
        // 1. Decorative
        FramePresetDefinition("frame_deco_double_gold", "Ornate Gold", FrameCategory.DECORATIVE, 0xFFFACC15.toInt(), 0xFF92400E.toInt(), 14f, 10f),
        FramePresetDefinition("frame_deco_royal_corners", "Royal Corners", FrameCategory.DECORATIVE, 0xFFFDE68A.toInt(), 0xFFFF525A.toInt(), 12f, 14f),
        FramePresetDefinition("frame_deco_diamond_lace", "Diamond Lace", FrameCategory.DECORATIVE, 0xFFFFFFFF.toInt(), 0xFFD97706.toInt(), 13f, 8f),

        // 2. Floral
        FramePresetDefinition("frame_floral_vine", "Botanical Vine", FrameCategory.FLORAL, 0xFF34D399.toInt(), 0xFFF472B6.toInt(), 14f, 20f),
        FramePresetDefinition("frame_floral_sakura", "Sakura Bloom", FrameCategory.FLORAL, 0xFFF472B6.toInt(), 0xFFFDE68A.toInt(), 14f, 22f),
        FramePresetDefinition("frame_floral_wreath", "Laurel Gold", FrameCategory.FLORAL, 0xFFA3E635.toInt(), 0xFFFACC15.toInt(), 13f, 28f),

        // 3. Gaming
        FramePresetDefinition("frame_gaming_hud", "Esports HUD", FrameCategory.GAMING, 0xFF00E5FF.toInt(), 0xFFFF2E93.toInt(), 16f, 6f),
        FramePresetDefinition("frame_gaming_cyber", "Cyber Shield", FrameCategory.GAMING, 0xFFA855F7.toInt(), 0xFF38BDF8.toInt(), 16f, 4f),
        FramePresetDefinition("frame_gaming_champ", "Champion Trim", FrameCategory.GAMING, 0xFFFACC15.toInt(), 0xFFEF4444.toInt(), 15f, 8f),

        // 4. Neon
        FramePresetDefinition("frame_neon_synth", "Synthwave Glow", FrameCategory.NEON, 0xFFFF2E93.toInt(), 0xFF00E5FF.toInt(), 12f, 18f),
        FramePresetDefinition("frame_neon_laser", "Laser Dual", FrameCategory.NEON, 0xFF00E5FF.toInt(), 0xFF22D3EE.toInt(), 11f, 14f),
        FramePresetDefinition("frame_neon_emerald", "Emerald Pulse", FrameCategory.NEON, 0xFF10B981.toInt(), 0xFFA3E635.toInt(), 12f, 20f),

        // 5. Minimal
        FramePresetDefinition("frame_minimal_clean", "Clean Hairline", FrameCategory.MINIMAL, Color.WHITE, 0xFF94A3B8.toInt(), 8f, 0f),
        FramePresetDefinition("frame_minimal_double", "Gallery Rule", FrameCategory.MINIMAL, Color.WHITE, 0xFFCBD5E1.toInt(), 10f, 4f),
        FramePresetDefinition("frame_minimal_editorial", "Editorial Mat", FrameCategory.MINIMAL, 0xFFF8FAFC.toInt(), 0xFF64748B.toInt(), 16f, 0f),

        // 6. Rounded
        FramePresetDefinition("frame_rounded_soft", "Soft Rounded", FrameCategory.ROUNDED, Color.WHITE, 0xFFFF525A.toInt(), 14f, 36f),
        FramePresetDefinition("frame_rounded_pill", "Capsule Accent", FrameCategory.ROUNDED, 0xFF38BDF8.toInt(), 0xFFA78BFA.toInt(), 14f, 46f),
        FramePresetDefinition("frame_rounded_duo", "Squircle Duo", FrameCategory.ROUNDED, 0xFFFF525A.toInt(), 0xFFFACC15.toInt(), 15f, 28f),

        // 7. Artistic
        FramePresetDefinition("frame_artistic_polaroid", "Polaroid Card", FrameCategory.ARTISTIC, Color.WHITE, 0xFF1E293B.toInt(), 16f, 6f),
        FramePresetDefinition("frame_artistic_film", "Cinema Film", FrameCategory.ARTISTIC, 0xFF1E293B.toInt(), 0xFFF8FAFC.toInt(), 18f, 4f),
        FramePresetDefinition("frame_artistic_sketch", "Sketch Ink", FrameCategory.ARTISTIC, 0xFFF8FAFC.toInt(), 0xFFFF525A.toInt(), 10f, 12f),

        // 8. Custom
        FramePresetDefinition("frame_custom_dashed", "Dashed Studio", FrameCategory.CUSTOM, 0xFFFF525A.toInt(), Color.WHITE, 12f, 18f),
        FramePresetDefinition("frame_custom_brackets", "Corner Marks", FrameCategory.CUSTOM, Color.WHITE, 0xFF38BDF8.toInt(), 14f, 10f),
        FramePresetDefinition("frame_custom_gradient", "Prism Gradient", FrameCategory.CUSTOM, 0xFFFF5E4D.toInt(), 0xFF8B5CF6.toInt(), 16f, 22f)
    )

    fun getPresets(category: FrameCategory? = null): List<FramePresetDefinition> {
        return if (category == null) allPresets else allPresets.filter { it.category == category }
    }

    fun findPresetById(presetId: String?): FramePresetDefinition? =
        allPresets.firstOrNull { it.id == presetId }

    fun clearCaches() {
        thumbCache.evictAll()
        frameBitmapCache.evictAll()
    }

    fun renderPresetThumbnail(preset: FramePresetDefinition, sizePx: Int = 128): Bitmap {
        val key = "${preset.id}_$sizePx"
        thumbCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }
        val style = StickerFrameStyle(
            category = preset.category,
            presetId = preset.id,
            primaryColor = preset.defaultPrimaryColor,
            secondaryColor = preset.defaultSecondaryColor,
            thicknessPx = preset.defaultThicknessPx,
            cornerRadiusDp = preset.defaultCornerRadiusDp
        )
        val bmp = renderFrameBitmap(style, sizePx, sizePx, allowCache = false)
        thumbCache.put(key, bmp)
        return bmp
    }

    fun renderFrameBitmap(
        style: StickerFrameStyle,
        width: Int,
        height: Int,
        allowCache: Boolean = true
    ): Bitmap {
        val w = width.coerceIn(32, 4096)
        val h = height.coerceIn(32, 4096)
        val key = "${style.category.name}|${style.presetId}|${style.primaryColor}|${style.secondaryColor}|${style.thicknessPx}|${style.cornerRadiusDp}|${w}x$h"
        if (allowCache) {
            frameBitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }
        }

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(bmp)

        val shortSide = min(w, h).toFloat()
        val unit = (shortSide / 240f).coerceIn(0.35f, 16f)
        val strokePx = (style.thicknessPx * unit).coerceIn(2f, shortSide * 0.22f)
        val radiusPx = (style.cornerRadiusDp * unit).coerceIn(0f, shortSide * 0.45f)
        val inset = strokePx * 0.75f + 4f * unit
        val rect = RectF(inset, inset, w - inset, h - inset)

        val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            color = style.primaryColor
            strokeWidth = strokePx
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            color = style.secondaryColor
            strokeWidth = (strokePx * 0.45f).coerceAtLeast(2f)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

        when (style.category) {
            FrameCategory.MINIMAL -> {
                canvas.drawRoundRect(rect, radiusPx, radiusPx, primaryPaint)
                if (style.presetId == "frame_minimal_double") {
                    val inner = RectF(rect).apply { inset(strokePx * 0.9f, strokePx * 0.9f) }
                    canvas.drawRoundRect(inner, (radiusPx - strokePx).coerceAtLeast(0f), (radiusPx - strokePx).coerceAtLeast(0f), accentPaint)
                } else if (style.presetId == "frame_minimal_editorial") {
                    val cornerSize = shortSide * 0.08f
                    drawCornerTicks(canvas, rect, cornerSize, accentPaint)
                }
            }
            FrameCategory.ROUNDED -> {
                val r = radiusPx.coerceAtLeast(shortSide * 0.14f)
                primaryPaint.shader = LinearGradient(
                    0f, 0f, w.toFloat(), h.toFloat(),
                    intArrayOf(style.primaryColor, style.secondaryColor),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(rect, r, r, primaryPaint)
                if (style.presetId == "frame_rounded_duo") {
                    val inner = RectF(rect).apply { inset(strokePx * 0.75f, strokePx * 0.75f) }
                    canvas.drawRoundRect(inner, (r - strokePx).coerceAtLeast(0f), (r - strokePx).coerceAtLeast(0f), accentPaint)
                }
            }
            FrameCategory.NEON -> {
                val neonOuter = Paint(primaryPaint).apply {
                    strokeWidth = strokePx * 1.4f
                    maskFilter = BlurMaskFilter((strokePx * 0.85f).coerceAtLeast(2f), BlurMaskFilter.Blur.NORMAL)
                }
                val neonSecondary = Paint(accentPaint).apply {
                    strokeWidth = strokePx * 1.1f
                    maskFilter = BlurMaskFilter((strokePx * 0.65f).coerceAtLeast(2f), BlurMaskFilter.Blur.NORMAL)
                }
                canvas.drawRoundRect(rect, radiusPx, radiusPx, neonOuter)
                val inner = RectF(rect).apply { inset(strokePx * 0.8f, strokePx * 0.8f) }
                canvas.drawRoundRect(inner, (radiusPx - strokePx * 0.5f).coerceAtLeast(0f), (radiusPx - strokePx * 0.5f).coerceAtLeast(0f), neonSecondary)
                val core = Paint(primaryPaint).apply {
                    color = Color.WHITE
                    strokeWidth = (strokePx * 0.35f).coerceAtLeast(1.5f)
                }
                canvas.drawRoundRect(rect, radiusPx, radiusPx, core)
            }
            FrameCategory.GAMING -> {
                val cut = (shortSide * 0.12f).coerceAtLeast(strokePx * 1.4f)
                val path = Path().apply {
                    moveTo(rect.left + cut, rect.top)
                    lineTo(rect.right - cut, rect.top)
                    lineTo(rect.right, rect.top + cut)
                    lineTo(rect.right, rect.bottom - cut)
                    lineTo(rect.right - cut, rect.bottom)
                    lineTo(rect.left + cut, rect.bottom)
                    lineTo(rect.left, rect.bottom - cut)
                    lineTo(rect.left, rect.top + cut)
                    close()
                }
                primaryPaint.strokeJoin = Paint.Join.MITER
                canvas.drawPath(path, primaryPaint)
                val bracketLen = shortSide * 0.18f
                accentPaint.strokeWidth = (strokePx * 0.65f).coerceAtLeast(3f)
                drawCornerBrackets(canvas, rect, bracketLen, accentPaint)
            }
            FrameCategory.DECORATIVE -> {
                canvas.drawRoundRect(rect, radiusPx, radiusPx, primaryPaint)
                val inner = RectF(rect).apply { inset(strokePx * 0.9f, strokePx * 0.9f) }
                canvas.drawRoundRect(inner, (radiusPx - strokePx * 0.5f).coerceAtLeast(0f), (radiusPx - strokePx * 0.5f).coerceAtLeast(0f), accentPaint)
                val gemFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.FILL
                    color = style.secondaryColor
                }
                val rDiamond = strokePx * 0.7f
                drawDiamond(canvas, rect.left, rect.top, rDiamond, gemFill)
                drawDiamond(canvas, rect.right, rect.top, rDiamond, gemFill)
                drawDiamond(canvas, rect.right, rect.bottom, rDiamond, gemFill)
                drawDiamond(canvas, rect.left, rect.bottom, rDiamond, gemFill)
            }
            FrameCategory.FLORAL -> {
                canvas.drawRoundRect(rect, radiusPx, radiusPx, primaryPaint)
                val petalFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.FILL
                    color = style.secondaryColor
                }
                val leafFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.FILL
                    color = style.primaryColor
                }
                val blossomR = (strokePx * 0.52f).coerceAtLeast(4f)
                val corners = listOf(
                    rect.left to rect.top,
                    rect.right to rect.top,
                    rect.right to rect.bottom,
                    rect.left to rect.bottom
                )
                corners.forEach { (cx, cy) ->
                    for (k in 0 until 5) {
                        val theta = (2.0 * PI * k) / 5.0
                        val px = cx + (cos(theta) * blossomR * 1.15f).toFloat()
                        val py = cy + (sin(theta) * blossomR * 1.15f).toFloat()
                        canvas.drawCircle(px, py, blossomR * 0.72f, petalFill)
                    }
                    canvas.drawCircle(cx, cy, blossomR * 0.55f, leafFill)
                }
            }
            FrameCategory.ARTISTIC -> {
                if (style.presetId == "frame_artistic_polaroid") {
                    val sideW = strokePx * 1.1f
                    val bottomH = strokePx * 3.4f
                    val outerPath = Path().apply {
                        addRoundRect(RectF(2f, 2f, w - 2f, h - 2f), radiusPx, radiusPx, Path.Direction.CW)
                        addRect(RectF(sideW, sideW, w - sideW, (h - bottomH).coerceAtLeast(sideW + 10f)), Path.Direction.CCW)
                        fillType = Path.FillType.EVEN_ODD
                    }
                    val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.style = Paint.Style.FILL
                        color = style.primaryColor
                    }
                    canvas.drawPath(outerPath, fillP)
                    canvas.drawRect(RectF(sideW, sideW, w - sideW, (h - bottomH).coerceAtLeast(sideW + 10f)), accentPaint)
                } else if (style.presetId == "frame_artistic_film") {
                    val barW = strokePx * 1.5f
                    val filmPath = Path().apply {
                        addRect(RectF(2f, 2f, w - 2f, h - 2f), Path.Direction.CW)
                        addRect(RectF(barW, strokePx * 0.75f, w - barW, h - strokePx * 0.75f), Path.Direction.CCW)
                        fillType = Path.FillType.EVEN_ODD
                    }
                    val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.style = Paint.Style.FILL
                        color = style.primaryColor
                    }
                    canvas.drawPath(filmPath, fillP)
                    val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.style = Paint.Style.FILL
                        color = style.secondaryColor
                    }
                    val step = (barW * 1.25f).coerceAtLeast(10f)
                    var yy = step * 0.6f
                    val holeW = barW * 0.5f
                    val holeH = step * 0.55f
                    while (yy + holeH < h - step * 0.4f) {
                        canvas.drawRoundRect(RectF(barW * 0.25f, yy, barW * 0.25f + holeW, yy + holeH), 2f, 2f, holePaint)
                        canvas.drawRoundRect(RectF(w - barW * 0.75f, yy, w - barW * 0.75f + holeW, yy + holeH), 2f, 2f, holePaint)
                        yy += step
                    }
                } else {
                    val dash = (strokePx * 2.2f).coerceAtLeast(8f)
                    primaryPaint.pathEffect = DashPathEffect(floatArrayOf(dash, dash * 0.45f), 0f)
                    canvas.drawRoundRect(rect, radiusPx, radiusPx, primaryPaint)
                    val inner = RectF(rect).apply { inset(strokePx * 0.7f, strokePx * 0.7f) }
                    canvas.drawRoundRect(inner, radiusPx, radiusPx, accentPaint)
                }
            }
            FrameCategory.CUSTOM -> {
                if (style.presetId == "frame_custom_dashed") {
                    val dash = (strokePx * 1.6f).coerceAtLeast(6f)
                    primaryPaint.pathEffect = DashPathEffect(floatArrayOf(dash, dash * 0.8f), 0f)
                    canvas.drawRoundRect(rect, radiusPx, radiusPx, primaryPaint)
                } else if (style.presetId == "frame_custom_brackets") {
                    val len = shortSide * 0.22f
                    drawCornerBrackets(canvas, rect, len, primaryPaint)
                    accentPaint.strokeWidth = (strokePx * 0.35f).coerceAtLeast(2f)
                    canvas.drawRoundRect(rect, radiusPx, radiusPx, accentPaint)
                } else {
                    primaryPaint.shader = LinearGradient(
                        rect.left, rect.top, rect.right, rect.bottom,
                        intArrayOf(style.primaryColor, style.secondaryColor, style.primaryColor),
                        null,
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRoundRect(rect, radiusPx, radiusPx, primaryPaint)
                }
            }
        }

        if (allowCache) {
            frameBitmapCache.put(key, bmp)
        }
        return bmp
    }

    private fun drawCornerBrackets(canvas: Canvas, rect: RectF, len: Float, paint: Paint) {
        // Top-left
        canvas.drawLine(rect.left, rect.top + len, rect.left, rect.top, paint)
        canvas.drawLine(rect.left, rect.top, rect.left + len, rect.top, paint)
        // Top-right
        canvas.drawLine(rect.right - len, rect.top, rect.right, rect.top, paint)
        canvas.drawLine(rect.right, rect.top, rect.right, rect.top + len, paint)
        // Bottom-right
        canvas.drawLine(rect.right, rect.bottom - len, rect.right, rect.bottom, paint)
        canvas.drawLine(rect.right, rect.bottom, rect.right - len, rect.bottom, paint)
        // Bottom-left
        canvas.drawLine(rect.left + len, rect.bottom, rect.left, rect.bottom, paint)
        canvas.drawLine(rect.left, rect.bottom, rect.left, rect.bottom - len, paint)
    }

    private fun drawCornerTicks(canvas: Canvas, rect: RectF, len: Float, paint: Paint) {
        canvas.drawLine(rect.left - len * 0.35f, rect.top, rect.left + len, rect.top, paint)
        canvas.drawLine(rect.left, rect.top - len * 0.35f, rect.left, rect.top + len, paint)
        canvas.drawLine(rect.right - len, rect.top, rect.right + len * 0.35f, rect.top, paint)
        canvas.drawLine(rect.right, rect.top - len * 0.35f, rect.right, rect.top + len, paint)
        canvas.drawLine(rect.right - len, rect.bottom, rect.right + len * 0.35f, rect.bottom, paint)
        canvas.drawLine(rect.right, rect.bottom - len, rect.right, rect.bottom + len * 0.35f, paint)
        canvas.drawLine(rect.left - len * 0.35f, rect.bottom, rect.left + len, rect.bottom, paint)
        canvas.drawLine(rect.left, rect.bottom - len, rect.left, rect.bottom + len * 0.35f, paint)
    }

    private fun drawDiamond(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        val p = Path().apply {
            moveTo(cx, cy - r)
            lineTo(cx + r, cy)
            lineTo(cx, cy + r)
            lineTo(cx - r, cy)
            close()
        }
        canvas.drawPath(p, paint)
    }
}
