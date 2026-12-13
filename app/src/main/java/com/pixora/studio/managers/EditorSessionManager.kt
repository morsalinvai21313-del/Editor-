package com.pixora.studio.managers

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.annotation.DrawableRes
import com.pixora.studio.models.BackgroundMode
import com.pixora.studio.models.BackgroundState
import com.pixora.studio.models.EditorDocument
import com.pixora.studio.models.EditorSnapshot
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.models.PixoraProjectConstants
import com.pixora.studio.models.PixoraProjectDocument

object EditorSessionManager {

    private var currentDocument: EditorDocument? = null
    private var pendingProjectLaunch: PixoraProjectDocument? = null
    private var pendingProjectWarnings: List<String> = emptyList()

    fun setPendingProjectLaunch(project: PixoraProjectDocument?, warnings: List<String> = emptyList()) {
        pendingProjectLaunch = project
        pendingProjectWarnings = warnings
    }

    fun consumePendingProjectLaunch(): PixoraProjectDocument? {
        val p = pendingProjectLaunch
        pendingProjectLaunch = null
        return p
    }

    fun consumePendingProjectWarnings(): List<String> {
        val w = pendingProjectWarnings
        pendingProjectWarnings = emptyList()
        return w
    }

    fun getActiveDocument(): EditorDocument? = currentDocument

    fun hasActiveImage(): Boolean {
        val doc = currentDocument ?: return false
        val bmp = doc.originalPreviewBitmap
        return bmp != null && !bmp.isRecycled
    }

    fun startNewDocument(
        sourceUri: Uri?,
        @DrawableRes sourceDrawableRes: Int?,
        cachedSourceFilePath: String?,
        originalWidth: Int,
        originalHeight: Int,
        hasAlpha: Boolean,
        previewBitmap: Bitmap,
        projectName: String = "Photo Project",
        initialSnapshot: EditorSnapshot = EditorSnapshot(),
        isBlankProject: Boolean = false,
        canvasBackgroundColor: Int = Color.TRANSPARENT,
        isTransparentCanvas: Boolean = hasAlpha,
        openedOriginUri: Uri? = sourceUri,
        @DrawableRes openedOriginDrawableRes: Int? = sourceDrawableRes
    ): EditorDocument {
        recyclePreviousIfDifferent(previewBitmap)
        val doc = EditorDocument(
            sourceUri = sourceUri,
            sourceDrawableRes = sourceDrawableRes,
            cachedSourceFilePath = cachedSourceFilePath,
            originalWidth = originalWidth,
            originalHeight = originalHeight,
            hasAlpha = hasAlpha,
            originalPreviewBitmap = previewBitmap,
            snapshot = initialSnapshot,
            historyManager = EditorHistoryManager(),
            isExportedClean = true,
            projectName = projectName,
            isBlankProject = isBlankProject,
            canvasBackgroundColor = canvasBackgroundColor,
            isTransparentCanvas = isTransparentCanvas,
            openedOriginUri = openedOriginUri,
            openedOriginDrawableRes = openedOriginDrawableRes
        )
        currentDocument = doc
        return doc
    }

    fun startBlankProjectDocument(
        config: PixoraProjectConfig,
        previewBitmap: Bitmap
    ): EditorDocument {
        recyclePreviousIfDifferent(previewBitmap)
        val initialBg = if (config.isTransparentBackground || Color.alpha(config.backgroundColor) == 0) {
            BackgroundState(
                mode = BackgroundMode.TRANSPARENT,
                solidColor = Color.TRANSPARENT,
                isVisible = true
            )
        } else {
            BackgroundState(
                mode = BackgroundMode.SOLID,
                solidColor = config.backgroundColor,
                isVisible = true
            )
        }
        val doc = EditorDocument(
            sourceUri = null,
            sourceDrawableRes = null,
            cachedSourceFilePath = null,
            originalWidth = config.canvasWidth.coerceIn(64, 8192),
            originalHeight = config.canvasHeight.coerceIn(64, 8192),
            hasAlpha = config.isTransparentBackground,
            originalPreviewBitmap = previewBitmap,
            snapshot = EditorSnapshot(background = initialBg),
            historyManager = EditorHistoryManager(),
            isExportedClean = true,
            projectId = config.projectId,
            projectName = config.projectName.ifBlank { "Untitled Project" },
            isBlankProject = true,
            canvasBackgroundColor = config.backgroundColor,
            isTransparentCanvas = config.isTransparentBackground,
            projectVersion = PixoraProjectConstants.CURRENT_PROJECT_VERSION
        )
        currentDocument = doc
        return doc
    }

    fun restoreProjectDocument(
        project: PixoraProjectDocument,
        sourceUri: Uri?,
        previewBitmap: Bitmap
    ): EditorDocument {
        recyclePreviousIfDifferent(previewBitmap)
        val doc = EditorDocument(
            sourceUri = sourceUri,
            sourceDrawableRes = project.sourceDrawableRes,
            cachedSourceFilePath = project.cachedSourceFilePath,
            originalWidth = project.canvasWidth.coerceIn(64, 8192),
            originalHeight = project.canvasHeight.coerceIn(64, 8192),
            hasAlpha = project.isTransparentCanvas || previewBitmap.hasAlpha(),
            originalPreviewBitmap = previewBitmap,
            snapshot = project.snapshot,
            historyManager = EditorHistoryManager(),
            isExportedClean = true,
            projectId = project.projectId,
            projectName = project.projectName,
            isBlankProject = project.isBlankCanvas,
            canvasBackgroundColor = project.canvasBackgroundColor,
            isTransparentCanvas = project.isTransparentCanvas,
            projectVersion = project.projectVersion,
            createdAtMillis = project.createdAtMillis,
            updatedAtMillis = project.updatedAtMillis
        )
        currentDocument = doc
        return doc
    }

    fun updateBlankCanvasDocument(
        canvasWidth: Int,
        canvasHeight: Int,
        backgroundColor: Int,
        isTransparent: Boolean,
        newPreviewBitmap: Bitmap,
        projectName: String? = null
    ): EditorDocument? {
        val current = currentDocument ?: return null
        if (current.originalPreviewBitmap !== newPreviewBitmap) {
            val prev = current.originalPreviewBitmap
            if (prev != null && !prev.isRecycled) prev.recycle()
        }
        val bgChanged = isTransparent != current.isTransparentCanvas || backgroundColor != current.canvasBackgroundColor
        val nextBgState = if (bgChanged) {
            if (isTransparent || Color.alpha(backgroundColor) == 0) {
                current.snapshot.background.copy(
                    mode = BackgroundMode.TRANSPARENT,
                    solidColor = Color.TRANSPARENT,
                    isVisible = true
                )
            } else {
                current.snapshot.background.copy(
                    mode = BackgroundMode.SOLID,
                    solidColor = backgroundColor,
                    isVisible = true
                )
            }
        } else {
            current.snapshot.background
        }
        val updated = current.copy(
            originalWidth = canvasWidth.coerceIn(64, 8192),
            originalHeight = canvasHeight.coerceIn(64, 8192),
            hasAlpha = isTransparent,
            originalPreviewBitmap = newPreviewBitmap,
            snapshot = current.snapshot.copy(background = nextBgState),
            projectName = projectName?.takeIf { it.isNotBlank() } ?: current.projectName,
            canvasBackgroundColor = backgroundColor,
            isTransparentCanvas = isTransparent,
            isExportedClean = false,
            updatedAtMillis = System.currentTimeMillis()
        )
        currentDocument = updated
        return updated
    }

    fun updateActiveSnapshot(snapshot: EditorSnapshot, markDirty: Boolean = true) {
        currentDocument?.let { doc ->
            val bg = snapshot.background
            val isTransparent = bg.isTransparent()
            val bgColor = if (bg.mode == BackgroundMode.SOLID || bg.mode == BackgroundMode.CUSTOM_COLOR) {
                bg.solidColor
            } else if (isTransparent) {
                Color.TRANSPARENT
            } else {
                doc.canvasBackgroundColor
            }
            currentDocument = doc.copy(
                snapshot = snapshot,
                isTransparentCanvas = isTransparent,
                canvasBackgroundColor = bgColor,
                hasAlpha = isTransparent || doc.hasAlpha,
                updatedAtMillis = System.currentTimeMillis(),
                isExportedClean = if (markDirty) false else doc.isExportedClean
            )
        }
    }

    fun markExportedClean() {
        currentDocument?.isExportedClean = true
    }

    fun updateProjectName(name: String) {
        val cleaned = name.trim()
        if (cleaned.isNotEmpty()) {
            currentDocument = currentDocument?.copy(
                projectName = cleaned,
                updatedAtMillis = System.currentTimeMillis()
            )
        }
    }

    fun clear() {
        val bmp = currentDocument?.originalPreviewBitmap
        if (bmp != null && !bmp.isRecycled) {
            bmp.recycle()
        }
        currentDocument = null
    }

    private fun recyclePreviousIfDifferent(nextBitmap: Bitmap) {
        val previous = currentDocument
        if (previous != null && previous.originalPreviewBitmap !== nextBitmap) {
            val prevBmp = previous.originalPreviewBitmap
            if (prevBmp != null && !prevBmp.isRecycled) {
                prevBmp.recycle()
            }
        }
    }
}
