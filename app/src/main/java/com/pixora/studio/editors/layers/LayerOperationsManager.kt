package com.pixora.studio.editors.layers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import com.pixora.studio.models.BackgroundMode
import com.pixora.studio.models.BackgroundState
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.ImageOverlayLayer
import com.pixora.studio.models.LayerGroup
import com.pixora.studio.models.LayerLockMode
import com.pixora.studio.models.MergedOverlayLayer
import com.pixora.studio.models.ShapeOverlayLayer
import com.pixora.studio.models.ShapeType
import com.pixora.studio.models.TextGradientConfig
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.pixora.studio.editors.canvas.MultiObjectTransformEngine
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.rendering.ImageOverlayRenderer
import com.pixora.studio.rendering.ImageRenderPipeline
import com.pixora.studio.rendering.OverlayHitBox

enum class LayerZOrderAction {
    BRING_TO_FRONT,
    MOVE_FORWARD,
    MOVE_BACKWARD,
    SEND_TO_BACK
}

object LayerOperationsManager {

    fun setLockMode(snapshot: EditorSnapshot, id: String, mode: LayerLockMode): EditorSnapshot {
        if (id == EditorLayerItem.LAYER_BACKGROUND_ID) {
            return snapshot.copy(backgroundLockMode = mode)
        }
        val lockedBool = mode.isLocked()
        return snapshot.copy(
            groups = snapshot.groups.map { if (it.id == id) it.copy(lockMode = mode) else it },
            textLayers = snapshot.textLayers.map {
                if (it.id == id) it.copy(lockMode = mode, isLocked = lockedBool) else it
            },
            shapeLayers = snapshot.shapeLayers.map {
                if (it.id == id) it.copy(lockMode = mode, isLocked = lockedBool) else it
            },
            stickerLayers = snapshot.stickerLayers.map {
                if (it.id == id) it.copy(lockMode = mode, isLocked = lockedBool) else it
            },
            imageOverlays = snapshot.imageOverlays.map {
                if (it.id == id) it.copy(lockMode = mode) else it
            },
            mergedLayers = snapshot.mergedLayers.map {
                if (it.id == id) it.copy(lockMode = mode, isLocked = lockedBool) else it
            }
        )
    }

    fun toggleVisibility(snapshot: EditorSnapshot, id: String): EditorSnapshot {
        if (id == EditorLayerItem.LAYER_BACKGROUND_ID) {
            return snapshot.copy(
                background = snapshot.background.copy(isVisible = !snapshot.background.isVisible)
            )
        }
        return snapshot.copy(
            groups = snapshot.groups.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it },
            textLayers = snapshot.textLayers.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.id == id) it.copy(isVisible = !it.isVisible) else it }
        )
    }

    fun renameLayer(snapshot: EditorSnapshot, id: String, newName: String): EditorSnapshot {
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) return snapshot
        return snapshot.copy(
            groups = snapshot.groups.map { if (it.id == id) it.copy(name = cleaned) else it },
            textLayers = snapshot.textLayers.map { if (it.id == id) it.copy(customName = cleaned) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.id == id) it.copy(customName = cleaned) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.id == id) it.copy(customName = cleaned) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.id == id) it.copy(customName = cleaned) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.id == id) it.copy(customName = cleaned) else it }
        )
    }

    fun deleteByIds(snapshot: EditorSnapshot, ids: Set<String>): EditorSnapshot {
        if (ids.isEmpty()) return snapshot
        val expandedIds = ids.toMutableSet()
        ids.forEach { id ->
            if (snapshot.findGroup(id) != null) {
                expandedIds.addAll(snapshot.getGroupChildIds(id))
                expandedIds.addAll(MultiObjectTransformEngine.collectDescendantGroupIds(snapshot, id))
            }
        }
        val resetBackground = EditorLayerItem.LAYER_BACKGROUND_ID in expandedIds
        val nextSnap = snapshot.copy(
            background = if (resetBackground) {
                BackgroundState(mode = BackgroundMode.TRANSPARENT, solidColor = Color.TRANSPARENT)
            } else {
                snapshot.background
            },
            backgroundLockMode = if (resetBackground) LayerLockMode.NONE else snapshot.backgroundLockMode,
            groups = snapshot.groups.filterNot { it.id in expandedIds },
            textLayers = snapshot.textLayers.filterNot { it.id in expandedIds },
            shapeLayers = snapshot.shapeLayers.filterNot { it.id in expandedIds },
            stickerLayers = snapshot.stickerLayers.filterNot { it.id in expandedIds },
            imageOverlays = snapshot.imageOverlays.filterNot { it.id in expandedIds },
            mergedLayers = snapshot.mergedLayers.filterNot { it.id in expandedIds },
            overlayOrder = snapshot.overlayOrder.filterNot { it in expandedIds },
            effectStack = snapshot.effectStack.filterNot { it.targetLayerId in expandedIds }
        )
        return pruneEmptyGroups(nextSnap)
    }

    fun setLayerBlendMode(
        snapshot: EditorSnapshot,
        id: String,
        blendMode: com.pixora.studio.models.LayerBlendMode
    ): EditorSnapshot {
        return snapshot.copy(
            textLayers = snapshot.textLayers.map { if (it.id == id) it.copy(blendMode = blendMode) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.id == id) it.copy(blendMode = blendMode) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.id == id) it.copy(blendMode = blendMode) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.id == id) it.copy(blendMode = blendMode) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.id == id) it.copy(blendMode = blendMode) else it }
        )
    }

    fun duplicateById(
        snapshot: EditorSnapshot,
        id: String,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): Pair<EditorSnapshot, String?> {
        if (id == EditorLayerItem.LAYER_BACKGROUND_ID && snapshot.background.hasExplicitFill()) {
            val bg = snapshot.background
            val order = snapshot.effectiveOverlayOrder().toMutableList()
            if (bg.mode == BackgroundMode.IMAGE && !bg.cachedImagePath.isNullOrBlank()) {
                val newId = "img_${UUID.randomUUID()}"
                val copy = ImageOverlayLayer(
                    id = newId,
                    customName = "Background Copy",
                    cachedImagePath = bg.cachedImagePath,
                    x = 0.5f,
                    y = 0.5f,
                    widthRatio = 1f,
                    heightRatio = 1f,
                    aspectLocked = false,
                    lockMode = LayerLockMode.NONE
                )
                order.add(newId)
                return snapshot.copy(
                    imageOverlays = snapshot.imageOverlays + copy,
                    overlayOrder = order
                ) to newId
            }
            val newId = "shape_${UUID.randomUUID()}"
            val isGrad = bg.mode == BackgroundMode.GRADIENT
            val gradColors = if (bg.useCustomGradient) {
                listOf(bg.customGradientStartColor, bg.customGradientEndColor)
            } else {
                listOf(bg.gradientPreset.startColor, bg.gradientPreset.endColor)
            }
            val copy = ShapeOverlayLayer(
                id = newId,
                customName = "Background Copy",
                type = ShapeType.SQUARE,
                x = 0.5f,
                y = 0.5f,
                widthRatio = 1f,
                heightRatio = 1f,
                aspectLocked = false,
                cornerRadiusRatio = 0f,
                fillColor = if (bg.mode == BackgroundMode.SOLID || bg.mode == BackgroundMode.CUSTOM_COLOR) {
                    bg.solidColor
                } else {
                    gradColors.first()
                },
                useGradient = isGrad,
                gradient = TextGradientConfig(
                    enabled = isGrad,
                    colors = gradColors,
                    angleDegrees = bg.customGradientAngle
                )
            )
            order.add(newId)
            return snapshot.copy(
                shapeLayers = snapshot.shapeLayers + copy,
                overlayOrder = order
            ) to newId
        }
        snapshot.findGroup(id)?.let { grp ->
            return duplicateGroupRecursive(
                snapshot = snapshot,
                sourceGroupId = grp.id,
                targetParentGroupId = grp.parentGroupId,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight,
                isTopLevel = true
            )
        }
        return duplicateOverlayChild(snapshot, id, targetGroupId = snapshot.getOverlayParentGroupId(id), canvasWidth = canvasWidth, canvasHeight = canvasHeight)
    }

    private fun duplicateGroupRecursive(
        snapshot: EditorSnapshot,
        sourceGroupId: String,
        targetParentGroupId: String?,
        canvasWidth: Int,
        canvasHeight: Int,
        isTopLevel: Boolean
    ): Pair<EditorSnapshot, String?> {
        val grp = snapshot.findGroup(sourceGroupId) ?: return snapshot to null
        val newGroupId = "group_${UUID.randomUUID()}"
        val newName = if (isTopLevel) "${grp.name} Copy" else grp.name
        val newGroup = grp.copy(
            id = newGroupId,
            name = newName,
            lockMode = LayerLockMode.NONE,
            parentGroupId = targetParentGroupId
        )
        var updated = snapshot.copy(groups = snapshot.groups + newGroup)
        val directChildGroupIds = snapshot.getGroupDirectChildGroupIds(sourceGroupId)
        val directChildLeafIds = snapshot.effectiveOverlayOrder().filter {
            snapshot.getOverlayParentGroupId(it) == sourceGroupId
        }
        directChildLeafIds.forEach { cid ->
            val (nextSnap, _) = duplicateOverlayChild(
                snapshot = updated,
                id = cid,
                targetGroupId = newGroupId,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight
            )
            updated = nextSnap
        }
        directChildGroupIds.forEach { subGid ->
            val (nextSnap, _) = duplicateGroupRecursive(
                snapshot = updated,
                sourceGroupId = subGid,
                targetParentGroupId = newGroupId,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight,
                isTopLevel = false
            )
            updated = nextSnap
        }
        return updated to newGroupId
    }

    private fun duplicateOverlayChild(
        snapshot: EditorSnapshot,
        id: String,
        targetGroupId: String?,
        canvasWidth: Int = 1080,
        canvasHeight: Int = 1080
    ): Pair<EditorSnapshot, String?> {
        val order = snapshot.effectiveOverlayOrder().toMutableList()
        snapshot.findTextLayer(id)?.let { src ->
            val newId = "text_${UUID.randomUUID()}"
            val copy = src.copy(
                id = newId,
                x = src.x + 0.04f,
                y = src.y + 0.04f,
                isLocked = false,
                lockMode = LayerLockMode.NONE,
                parentGroupId = targetGroupId
            )
            order.add(newId)
            val next = snapshot.copy(
                textLayers = snapshot.textLayers + copy,
                overlayOrder = order,
                effectStack = duplicateTargetEffects(snapshot, id, newId)
            )
            return ObjectTransformManager.enforceCanvasBoundary(next, newId, canvasWidth, canvasHeight) to newId
        }
        snapshot.findShapeLayer(id)?.let { src ->
            val newId = "shape_${UUID.randomUUID()}"
            val copy = src.copy(
                id = newId,
                x = src.x + 0.04f,
                y = src.y + 0.04f,
                isLocked = false,
                lockMode = LayerLockMode.NONE,
                parentGroupId = targetGroupId
            )
            order.add(newId)
            val next = snapshot.copy(
                shapeLayers = snapshot.shapeLayers + copy,
                overlayOrder = order,
                effectStack = duplicateTargetEffects(snapshot, id, newId)
            )
            return ObjectTransformManager.enforceCanvasBoundary(next, newId, canvasWidth, canvasHeight) to newId
        }
        snapshot.findStickerLayer(id)?.let { src ->
            val newId = "sticker_${UUID.randomUUID()}"
            val copy = src.copy(
                id = newId,
                x = src.x + 0.04f,
                y = src.y + 0.04f,
                isLocked = false,
                lockMode = LayerLockMode.NONE,
                parentGroupId = targetGroupId
            )
            order.add(newId)
            val next = snapshot.copy(
                stickerLayers = snapshot.stickerLayers + copy,
                overlayOrder = order,
                effectStack = duplicateTargetEffects(snapshot, id, newId)
            )
            return ObjectTransformManager.enforceCanvasBoundary(next, newId, canvasWidth, canvasHeight) to newId
        }
        snapshot.findImageOverlay(id)?.let { src ->
            val newId = "img_${UUID.randomUUID()}"
            val copy = src.copy(
                id = newId,
                x = src.x + 0.04f,
                y = src.y + 0.04f,
                lockMode = LayerLockMode.NONE,
                parentGroupId = targetGroupId
            )
            order.add(newId)
            val next = snapshot.copy(
                imageOverlays = snapshot.imageOverlays + copy,
                overlayOrder = order,
                effectStack = duplicateTargetEffects(snapshot, id, newId)
            )
            return ObjectTransformManager.enforceCanvasBoundary(next, newId, canvasWidth, canvasHeight) to newId
        }
        snapshot.findMergedLayer(id)?.let { src ->
            val newId = "merged_${UUID.randomUUID()}"
            val copy = src.copy(
                id = newId,
                x = src.x + 0.04f,
                y = src.y + 0.04f,
                isLocked = false,
                lockMode = LayerLockMode.NONE,
                parentGroupId = targetGroupId
            )
            order.add(newId)
            val next = snapshot.copy(
                mergedLayers = snapshot.mergedLayers + copy,
                overlayOrder = order,
                effectStack = duplicateTargetEffects(snapshot, id, newId)
            )
            return ObjectTransformManager.enforceCanvasBoundary(next, newId, canvasWidth, canvasHeight) to newId
        }
        return snapshot to null
    }

    private fun duplicateTargetEffects(
        snapshot: EditorSnapshot,
        sourceId: String,
        newId: String
    ): List<com.pixora.studio.models.AppliedEffectNode> {
        val copies = snapshot.effectStack
            .filter { it.targetLayerId == sourceId }
            .map { it.copy(id = "fx_${UUID.randomUUID()}", targetLayerId = newId) }
        return if (copies.isEmpty()) snapshot.effectStack else snapshot.effectStack + copies
    }

    fun groupSelectedLayers(
        snapshot: EditorSnapshot,
        selectedIds: Set<String>,
        groupName: String = "Group ${snapshot.groups.size + 1}"
    ): Pair<EditorSnapshot, String?> {
        val topUnits = MultiObjectTransformEngine.resolveTopLevelUnits(snapshot, selectedIds)
        val validLeafCount = expandToOverlayIds(snapshot, selectedIds).size
        if (topUnits.size < 2 && validLeafCount < 2) return snapshot to null

        val directGroupUnits = topUnits.filter { snapshot.findGroup(it) != null }.toSet()
        val directLeafUnits = topUnits.filter { snapshot.findGroup(it) == null }.toSet()
        val commonOuterParent = topUnits.map { snapshot.getOverlayParentGroupId(it) }.distinct().singleOrNull()

        val groupId = "group_${UUID.randomUUID()}"
        val group = LayerGroup(id = groupId, name = groupName, parentGroupId = commonOuterParent)
        val nextSnap = snapshot.copy(
            groups = snapshot.groups.map {
                if (it.id in directGroupUnits) it.copy(parentGroupId = groupId) else it
            } + group,
            textLayers = snapshot.textLayers.map { if (it.id in directLeafUnits) it.copy(parentGroupId = groupId) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.id in directLeafUnits) it.copy(parentGroupId = groupId) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.id in directLeafUnits) it.copy(parentGroupId = groupId) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.id in directLeafUnits) it.copy(parentGroupId = groupId) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.id in directLeafUnits) it.copy(parentGroupId = groupId) else it }
        )
        return pruneEmptyGroups(nextSnap) to groupId
    }

    fun ungroup(snapshot: EditorSnapshot, groupId: String): EditorSnapshot {
        val targetGroup = snapshot.findGroup(groupId) ?: return snapshot
        val reparentTo = targetGroup.parentGroupId
        return snapshot.copy(
            groups = snapshot.groups
                .filterNot { it.id == groupId }
                .map { if (it.parentGroupId == groupId) it.copy(parentGroupId = reparentTo) else it },
            textLayers = snapshot.textLayers.map { if (it.parentGroupId == groupId) it.copy(parentGroupId = reparentTo) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.parentGroupId == groupId) it.copy(parentGroupId = reparentTo) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.parentGroupId == groupId) it.copy(parentGroupId = reparentTo) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.parentGroupId == groupId) it.copy(parentGroupId = reparentTo) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.parentGroupId == groupId) it.copy(parentGroupId = reparentTo) else it }
        )
    }

    fun toggleGroupCollapsed(snapshot: EditorSnapshot, groupId: String): EditorSnapshot {
        return snapshot.copy(
            groups = snapshot.groups.map {
                if (it.id == groupId) it.copy(isCollapsed = !it.isCollapsed) else it
            }
        )
    }

    fun moveZOrder(snapshot: EditorSnapshot, layerId: String, action: LayerZOrderAction): EditorSnapshot {
        val order = snapshot.effectiveOverlayOrder().toMutableList()
        if (order.size < 2) return snapshot

        // Note: overlayOrder stores bottom-to-top (index 0 = bottom, last index = frontmost).
        val targetBlock = if (snapshot.findGroup(layerId) != null) {
            val childSet = snapshot.getGroupChildIds(layerId).toSet()
            order.filter { it in childSet }
        } else {
            listOf(layerId)
        }
        if (targetBlock.isEmpty() || targetBlock.any { it !in order }) return snapshot

        val firstIdx = order.indexOf(targetBlock.first())
        val lastIdx = order.indexOf(targetBlock.last())

        order.removeAll(targetBlock)
        val insertIndex = when (action) {
            LayerZOrderAction.BRING_TO_FRONT -> order.size
            LayerZOrderAction.SEND_TO_BACK -> 0
            LayerZOrderAction.MOVE_FORWARD -> (firstIdx + 1).coerceAtMost(order.size)
            LayerZOrderAction.MOVE_BACKWARD -> (firstIdx - 1).coerceAtLeast(0)
        }
        // Only apply if changed
        order.addAll(insertIndex, targetBlock)
        return if (order == snapshot.effectiveOverlayOrder() && lastIdx >= firstIdx) {
            snapshot
        } else {
            snapshot.copy(overlayOrder = order)
        }
    }

    fun reorderFromTopDownUiList(snapshot: EditorSnapshot, topDownOverlayIds: List<String>): EditorSnapshot {
        val currentOrder = snapshot.effectiveOverlayOrder()
        val validSet = currentOrder.toSet()
        // UI list shows top-most first, while overlayOrder stores bottom-to-top
        val reversedBottomToTop = topDownOverlayIds.asReversed().filter { it in validSet }.toMutableList()
        currentOrder.forEach { id ->
            if (id !in reversedBottomToTop) reversedBottomToTop.add(0, id)
        }
        return snapshot.copy(overlayOrder = reversedBottomToTop)
    }

    fun batchSetLockMode(snapshot: EditorSnapshot, selectedIds: Set<String>, mode: LayerLockMode): EditorSnapshot {
        if (selectedIds.isEmpty()) return snapshot
        var updated = snapshot
        selectedIds.forEach { id ->
            updated = setLockMode(updated, id, mode)
        }
        return updated
    }

    fun batchSetVisibility(snapshot: EditorSnapshot, selectedIds: Set<String>, visible: Boolean): EditorSnapshot {
        if (selectedIds.isEmpty()) return snapshot
        val ids = selectedIds.toSet()
        return snapshot.copy(
            groups = snapshot.groups.map { if (it.id in ids) it.copy(isVisible = visible) else it },
            textLayers = snapshot.textLayers.map { if (it.id in ids) it.copy(isVisible = visible) else it },
            shapeLayers = snapshot.shapeLayers.map { if (it.id in ids) it.copy(isVisible = visible) else it },
            stickerLayers = snapshot.stickerLayers.map { if (it.id in ids) it.copy(isVisible = visible) else it },
            imageOverlays = snapshot.imageOverlays.map { if (it.id in ids) it.copy(isVisible = visible) else it },
            mergedLayers = snapshot.mergedLayers.map { if (it.id in ids) it.copy(isVisible = visible) else it }
        )
    }

    fun expandToOverlayIds(snapshot: EditorSnapshot, selectedIds: Set<String>): Set<String> {
        val validAll = snapshot.effectiveOverlayOrder().toSet()
        val result = linkedSetOf<String>()
        selectedIds.forEach { id ->
            if (id in validAll) {
                result.add(id)
            } else if (snapshot.findGroup(id) != null) {
                result.addAll(snapshot.getGroupChildIds(id))
            }
        }
        return result
    }

    data class MergeSelectionAnalysis(
        val allExpandedIds: Set<String>,
        val lockedIds: Set<String>,
        val unlockedIds: Set<String>,
        val unlockedHiddenIds: Set<String>,
        val unlockedVisibleIds: Set<String>,
        val containsNonOverlaySystemLayer: Boolean
    )

    fun analyzeMergeSelection(snapshot: EditorSnapshot, selectedIds: Set<String>): MergeSelectionAnalysis {
        val hasSystem = EditorLayerItem.LAYER_MAIN_IMAGE_ID in selectedIds ||
            EditorLayerItem.LAYER_BACKGROUND_ID in selectedIds
        val expanded = expandToOverlayIds(snapshot, selectedIds)
        val locked = linkedSetOf<String>()
        val unlocked = linkedSetOf<String>()
        val unlockedHidden = linkedSetOf<String>()
        val unlockedVisible = linkedSetOf<String>()

        expanded.forEach { id ->
            if (snapshot.getOverlayLockMode(id).isLocked()) {
                locked.add(id)
            } else {
                unlocked.add(id)
                if (snapshot.isOverlayVisibleInHierarchy(id)) {
                    unlockedVisible.add(id)
                } else {
                    unlockedHidden.add(id)
                }
            }
        }

        return MergeSelectionAnalysis(
            allExpandedIds = expanded,
            lockedIds = locked,
            unlockedIds = unlocked,
            unlockedHiddenIds = unlockedHidden,
            unlockedVisibleIds = unlockedVisible,
            containsNonOverlaySystemLayer = hasSystem
        )
    }

    fun computeMergeDownPair(snapshot: EditorSnapshot, activeLayerId: String?): Set<String>? {
        if (activeLayerId == null) return null
        val order = snapshot.effectiveOverlayOrder() // bottom-to-top
        val idx = order.indexOf(activeLayerId)
        if (idx <= 0) return null
        val lowerId = order[idx - 1]
        return linkedSetOf(lowerId, activeLayerId)
    }

    fun findVisibleOverlayIds(snapshot: EditorSnapshot): Set<String> {
        return snapshot.effectiveOverlayOrder()
            .filter { snapshot.isOverlayVisibleInHierarchy(it) }
            .toCollection(linkedSetOf())
    }

    fun mergeSelectedLayers(
        context: Context,
        snapshot: EditorSnapshot,
        selectedIds: Set<String>,
        canvasWidth: Int,
        canvasHeight: Int,
        includeHiddenSelected: Boolean = true,
        customMergedName: String? = null
    ): EditorSnapshot? {
        val expanded = expandToOverlayIds(snapshot, selectedIds)
        val targetIds = if (includeHiddenSelected) {
            expanded
        } else {
            expanded.filter { snapshot.isOverlayVisibleInHierarchy(it) }.toCollection(linkedSetOf())
        }
        if (targetIds.size < 2) return null

        val rawW = canvasWidth.coerceAtLeast(256)
        val rawH = canvasHeight.coerceAtLeast(256)
        // Scale canvas cleanly for crisp vector/text bake while capping max side at 2048px for mid-range memory safety
        val maxRaw = max(rawW, rawH).toFloat()
        val scaleToOptimal = if (maxRaw < 1280f) (1280f / maxRaw) else if (maxRaw > 4096f) (4096f / maxRaw) else 1f
        val w = (rawW * scaleToOptimal).roundToInt().coerceIn(256, 4096)
        val h = (rawH * scaleToOptimal).roundToInt().coerceIn(256, 4096)

        val fullBmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        var croppedBmp: Bitmap? = null
        try {
            val fullCanvas = Canvas(fullBmp)

            // If user explicitly chose to include selected hidden layers, force visibility on for selected ones only
            val selectedOnlySnapshot = snapshot.copy(
                textLayers = snapshot.textLayers.filter { it.id in targetIds }.map {
                    if (includeHiddenSelected) it.copy(isVisible = true) else it
                },
                shapeLayers = snapshot.shapeLayers.filter { it.id in targetIds }.map {
                    if (includeHiddenSelected) it.copy(isVisible = true) else it
                },
                stickerLayers = snapshot.stickerLayers.filter { it.id in targetIds }.map {
                    if (includeHiddenSelected) it.copy(isVisible = true) else it
                },
                imageOverlays = snapshot.imageOverlays.filter { it.id in targetIds }.map {
                    if (includeHiddenSelected) it.copy(isVisible = true) else it
                },
                mergedLayers = snapshot.mergedLayers.filter { it.id in targetIds }.map {
                    if (includeHiddenSelected) it.copy(isVisible = true) else it
                },
                groups = snapshot.groups.map {
                    if (includeHiddenSelected) it.copy(isVisible = true) else it
                },
                overlayOrder = snapshot.effectiveOverlayOrder().filter { it in targetIds }
            )

            val boxes = ImageOverlayRenderer.drawOverlays(
                context = context,
                canvas = fullCanvas,
                imageRect = RectF(0f, 0f, w.toFloat(), h.toFloat()),
                snapshot = selectedOnlySnapshot,
                usePreviewCache = false
            )

            // Scan actual non-transparent rendered alpha bounds so rotations, shadows, glow,
            // outlines, and 3D extrusions never get clipped or shifted relative to canvas.
            val union = computeAlphaBoundingRect(fullBmp, boxes)
                ?: RectF(0f, 0f, w.toFloat(), h.toFloat())
            union.inset(-2f, -2f)
            union.intersect(0f, 0f, w.toFloat(), h.toFloat())

            val cropX = union.left.toInt().coerceIn(0, w - 2)
            val cropY = union.top.toInt().coerceIn(0, h - 2)
            val cropW = (kotlin.math.ceil(union.right.toDouble()).toInt() - cropX).coerceIn(2, w - cropX)
            val cropH = (kotlin.math.ceil(union.bottom.toDouble()).toInt() - cropY).coerceIn(2, h - cropY)

            val localCropped = Bitmap.createBitmap(fullBmp, cropX, cropY, cropW, cropH)
            croppedBmp = localCropped

            val dir = File(context.cacheDir, "merged_layers").apply { if (!exists()) mkdirs() }
            val outFile = File(dir, "merged_${UUID.randomUUID()}.png")
            val compressedOk = FileOutputStream(outFile).use { out ->
                val ok = localCropped.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.flush()
                ok
            }
            if (!compressedOk || !outFile.exists() || outFile.length() <= 0L) {
                runCatching { outFile.delete() }
                return null
            }

            val centerNormX = ((cropX + cropW * 0.5f) / w.toFloat()).coerceIn(0.001f, 0.999f)
            val centerNormY = ((cropY + cropH * 0.5f) / h.toFloat()).coerceIn(0.001f, 0.999f)
            val shortSide = min(w, h).toFloat().coerceAtLeast(1f)
            val widthRatio = (cropW / shortSide).coerceIn(0.005f, 4.0f)
            val heightRatio = (cropH / shortSide).coerceIn(0.005f, 4.0f)

            // Preserve shared group parent only if unselected siblings remain in that same group
            val parentGroups = targetIds.map { snapshot.getOverlayParentGroupId(it) }.distinct()
            val commonParent = if (parentGroups.size == 1 && parentGroups[0] != null) {
                val gid = parentGroups[0]!!
                val remainingSiblings = snapshot.getGroupChildIds(gid).any { it !in targetIds }
                if (remainingSiblings) gid else null
            } else {
                null
            }

            val mergedId = "merged_${UUID.randomUUID()}"
            val seqNum = snapshot.mergedLayers.size + 1
            val label = customMergedName?.takeIf { it.isNotBlank() }
                ?: "Merged Layer — %02d".format(java.util.Locale.US, seqNum)
            val mergedLayer = MergedOverlayLayer(
                id = mergedId,
                customName = label,
                bakedPngPath = outFile.absolutePath,
                x = centerNormX,
                y = centerNormY,
                widthRatio = widthRatio,
                heightRatio = heightRatio,
                parentGroupId = commonParent
            )

            // Place the new merged layer at the LOWEST stacking position among selected layers,
            // removing all old selected layers and preserving relative order of unselected layers.
            val currentOrder = snapshot.effectiveOverlayOrder()
            val lowestIdx = currentOrder.indexOfFirst { it in targetIds }.coerceAtLeast(0)
            val nextOrder = mutableListOf<String>()
            var inserted = false
            currentOrder.forEachIndexed { idx, id ->
                if (idx == lowestIdx && !inserted) {
                    nextOrder.add(mergedId)
                    inserted = true
                }
                if (id !in targetIds) {
                    nextOrder.add(id)
                }
            }
            if (!inserted) nextOrder.add(mergedId)

            val result = snapshot.copy(
                textLayers = snapshot.textLayers.filterNot { it.id in targetIds },
                shapeLayers = snapshot.shapeLayers.filterNot { it.id in targetIds },
                stickerLayers = snapshot.stickerLayers.filterNot { it.id in targetIds },
                imageOverlays = snapshot.imageOverlays.filterNot { it.id in targetIds },
                mergedLayers = snapshot.mergedLayers.filterNot { it.id in targetIds } + mergedLayer,
                overlayOrder = nextOrder,
                effectStack = snapshot.effectStack.filterNot { it.targetLayerId in targetIds }
            )
            return pruneEmptyGroups(result)
        } finally {
            if (!fullBmp.isRecycled) fullBmp.recycle()
            if (croppedBmp != null && !croppedBmp.isRecycled) croppedBmp.recycle()
        }
    }

    private fun computeAlphaBoundingRect(bmp: Bitmap, fallbackBoxes: List<OverlayHitBox>): RectF? {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0 || bmp.isRecycled) return null
        val row = IntArray(w)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if (((row[x] ushr 24) and 0xFF) > 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX >= minX && maxY >= minY) {
            return RectF(minX.toFloat(), minY.toFloat(), (maxX + 1).toFloat(), (maxY + 1).toFloat())
        }
        val union = RectF()
        fallbackBoxes.forEach { box ->
            if (!box.bounds.isEmpty) union.union(box.bounds)
        }
        return if (union.isEmpty) null else union
    }

    fun flattenProjectSnapshot(
        context: Context,
        snapshot: EditorSnapshot,
        sourceBitmap: Bitmap
    ): EditorSnapshot? {
        val flattenedBmp = ImageRenderPipeline.render(
            source = sourceBitmap,
            snapshot = snapshot,
            includeCrop = true,
            context = context,
            includeOverlays = true
        )
        return try {
            val dir = File(context.cacheDir, "flattened_layers").apply { if (!exists()) mkdirs() }
            val outFile = File(dir, "flattened_${UUID.randomUUID()}.png")
            val compressedOk = FileOutputStream(outFile).use { out ->
                val ok = flattenedBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.flush()
                ok
            }
            if (!compressedOk || !outFile.exists() || outFile.length() <= 0L) {
                runCatching { outFile.delete() }
                return null
            }
            val w = flattenedBmp.width.coerceAtLeast(1)
            val h = flattenedBmp.height.coerceAtLeast(1)
            val shortSide = min(w, h).toFloat().coerceAtLeast(1f)
            val flattenedId = "merged_${UUID.randomUUID()}"
            val flattenedLayer = MergedOverlayLayer(
                id = flattenedId,
                customName = "Flattened Layer",
                bakedPngPath = outFile.absolutePath,
                x = 0.5f,
                y = 0.5f,
                widthRatio = w.toFloat() / shortSide,
                heightRatio = h.toFloat() / shortSide
            )
            EditorSnapshot(
                background = BackgroundState(mode = BackgroundMode.TRANSPARENT),
                mergedLayers = listOf(flattenedLayer),
                overlayOrder = listOf(flattenedId),
                snappingEnabled = snapshot.snappingEnabled,
                constrainToCanvas = snapshot.constrainToCanvas
            )
        } finally {
            if (flattenedBmp !== sourceBitmap && !flattenedBmp.isRecycled) {
                flattenedBmp.recycle()
            }
        }
    }

    data class RasterizedBgRemoverTarget(
        val layerId: String,
        val sourcePngPath: String,
        val centerNormX: Float,
        val centerNormY: Float,
        val widthRatio: Float,
        val heightRatio: Float,
        val displayName: String,
        val opacity: Float,
        val blendMode: com.pixora.studio.models.LayerBlendMode,
        val parentGroupId: String?,
        val lockMode: LayerLockMode,
        val isVisible: Boolean
    )

    fun rasterizeSingleOverlayForBgRemover(
        context: Context,
        snapshot: EditorSnapshot,
        layerId: String,
        canvasWidth: Int,
        canvasHeight: Int
    ): RasterizedBgRemoverTarget? {
        snapshot.findImageOverlay(layerId)?.let { img ->
            if (img.cachedImagePath.isBlank() || !File(img.cachedImagePath).exists()) return null
            return RasterizedBgRemoverTarget(
                layerId = layerId,
                sourcePngPath = img.cachedImagePath,
                centerNormX = img.x,
                centerNormY = img.y,
                widthRatio = img.widthRatio,
                heightRatio = img.heightRatio,
                displayName = img.customName?.takeIf { it.isNotBlank() } ?: "Image Layer",
                opacity = img.opacity,
                blendMode = img.blendMode,
                parentGroupId = img.parentGroupId,
                lockMode = img.lockMode,
                isVisible = img.isVisible
            )
        }
        snapshot.findMergedLayer(layerId)?.let { merged ->
            if (merged.bakedPngPath.isBlank() || !File(merged.bakedPngPath).exists()) return null
            return RasterizedBgRemoverTarget(
                layerId = layerId,
                sourcePngPath = merged.bakedPngPath,
                centerNormX = merged.x,
                centerNormY = merged.y,
                widthRatio = merged.widthRatio,
                heightRatio = merged.heightRatio,
                displayName = merged.customName?.takeIf { it.isNotBlank() } ?: "Merged Layer",
                opacity = merged.opacity,
                blendMode = merged.blendMode,
                parentGroupId = merged.parentGroupId,
                lockMode = merged.lockMode,
                isVisible = merged.isVisible
            )
        }

        val shapeLayer = snapshot.findShapeLayer(layerId)
        val stickerLayer = snapshot.findStickerLayer(layerId)
        val textLayer = snapshot.findTextLayer(layerId)
        if (shapeLayer == null && stickerLayer == null && textLayer == null) return null

        val origOpacity = shapeLayer?.opacity ?: stickerLayer?.opacity ?: textLayer?.opacity ?: 1f
        val origBlendMode = shapeLayer?.blendMode ?: stickerLayer?.blendMode ?: textLayer?.blendMode
            ?: com.pixora.studio.models.LayerBlendMode.NORMAL
        val origParentGroupId = shapeLayer?.parentGroupId ?: stickerLayer?.parentGroupId ?: textLayer?.parentGroupId
        val origLockMode = shapeLayer?.lockMode ?: stickerLayer?.lockMode ?: textLayer?.lockMode ?: LayerLockMode.NONE
        val origVisible = shapeLayer?.isVisible ?: stickerLayer?.isVisible ?: textLayer?.isVisible ?: true
        val displayName = shapeLayer?.customName?.takeIf { it.isNotBlank() }
            ?: shapeLayer?.type?.let { "Cutout ${it.name.lowercase().replaceFirstChar(Char::titlecase)}" }
            ?: stickerLayer?.customName?.takeIf { it.isNotBlank() }
            ?: stickerLayer?.labelRes?.takeIf { it != 0 }?.let { runCatching { context.getString(it) }.getOrNull() }
            ?: stickerLayer?.let { "Cutout Sticker" }
            ?: textLayer?.customName?.takeIf { it.isNotBlank() }
            ?: textLayer?.text?.takeIf { it.isNotBlank() }?.take(20)
            ?: "Cutout Layer"

        val rawW = canvasWidth.coerceAtLeast(256)
        val rawH = canvasHeight.coerceAtLeast(256)
        val maxRaw = max(rawW, rawH).toFloat()
        val scaleToOptimal = if (maxRaw < 1080f) (1080f / maxRaw) else if (maxRaw > 1600f) (1600f / maxRaw) else 1f
        val w = (rawW * scaleToOptimal).roundToInt().coerceIn(256, 1600)
        val h = (rawH * scaleToOptimal).roundToInt().coerceIn(256, 1600)

        val fullBmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        var croppedBmp: Bitmap? = null
        return try {
            val fullCanvas = Canvas(fullBmp)
            val isolatedSnap = snapshot.copy(
                textLayers = textLayer?.let {
                    listOf(it.copy(isVisible = true, opacity = 1f, parentGroupId = null, blendMode = com.pixora.studio.models.LayerBlendMode.NORMAL))
                } ?: emptyList(),
                shapeLayers = shapeLayer?.let {
                    listOf(it.copy(isVisible = true, opacity = 1f, parentGroupId = null, blendMode = com.pixora.studio.models.LayerBlendMode.NORMAL))
                } ?: emptyList(),
                stickerLayers = stickerLayer?.let {
                    listOf(it.copy(isVisible = true, opacity = 1f, parentGroupId = null, blendMode = com.pixora.studio.models.LayerBlendMode.NORMAL))
                } ?: emptyList(),
                imageOverlays = emptyList(),
                mergedLayers = emptyList(),
                groups = emptyList(),
                overlayOrder = listOf(layerId),
                effectStack = snapshot.effectsForTarget(layerId)
            )
            val boxes = ImageOverlayRenderer.drawOverlays(
                context = context,
                canvas = fullCanvas,
                imageRect = RectF(0f, 0f, w.toFloat(), h.toFloat()),
                snapshot = isolatedSnap,
                usePreviewCache = false
            )
            val union = computeAlphaBoundingRect(fullBmp, boxes)
                ?: RectF(0f, 0f, w.toFloat(), h.toFloat())
            union.inset(-2f, -2f)
            union.intersect(0f, 0f, w.toFloat(), h.toFloat())

            val cropX = union.left.toInt().coerceIn(0, w - 2)
            val cropY = union.top.toInt().coerceIn(0, h - 2)
            val cropW = (kotlin.math.ceil(union.right.toDouble()).toInt() - cropX).coerceIn(2, w - cropX)
            val cropH = (kotlin.math.ceil(union.bottom.toDouble()).toInt() - cropY).coerceIn(2, h - cropY)

            val localCropped = Bitmap.createBitmap(fullBmp, cropX, cropY, cropW, cropH)
            croppedBmp = localCropped

            val dir = File(context.cacheDir, "bg_remover_src").apply { if (!exists()) mkdirs() }
            val outFile = File(dir, "src_${UUID.randomUUID()}.png")
            val compressedOk = FileOutputStream(outFile).use { out ->
                val ok = localCropped.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.flush()
                ok
            }
            if (!compressedOk || !outFile.exists() || outFile.length() <= 0L) {
                runCatching { outFile.delete() }
                return null
            }

            val centerNormX = ((cropX + cropW * 0.5f) / w.toFloat()).coerceIn(0.001f, 0.999f)
            val centerNormY = ((cropY + cropH * 0.5f) / h.toFloat()).coerceIn(0.001f, 0.999f)
            val shortSide = min(w, h).toFloat().coerceAtLeast(1f)
            val widthRatio = (cropW / shortSide).coerceIn(0.005f, 4.0f)
            val heightRatio = (cropH / shortSide).coerceIn(0.005f, 4.0f)

            RasterizedBgRemoverTarget(
                layerId = layerId,
                sourcePngPath = outFile.absolutePath,
                centerNormX = centerNormX,
                centerNormY = centerNormY,
                widthRatio = widthRatio,
                heightRatio = heightRatio,
                displayName = displayName,
                opacity = origOpacity,
                blendMode = origBlendMode,
                parentGroupId = origParentGroupId,
                lockMode = origLockMode,
                isVisible = origVisible
            )
        } finally {
            if (!fullBmp.isRecycled) fullBmp.recycle()
            if (croppedBmp != null && !croppedBmp.isRecycled) croppedBmp.recycle()
        }
    }

    private fun pruneEmptyGroups(snapshot: EditorSnapshot): EditorSnapshot {
        val aliveGroups = snapshot.groups.filter { grp ->
            snapshot.getGroupChildIds(grp.id).isNotEmpty()
        }
        return if (aliveGroups.size == snapshot.groups.size) snapshot else snapshot.copy(groups = aliveGroups)
    }
}
