package com.pixora.studio.models

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.annotation.DrawableRes
import com.pixora.studio.managers.EditorHistoryManager
import java.util.UUID

data class EditorDocument(
    val id: String = UUID.randomUUID().toString(),
    val sourceUri: Uri? = null,
    @DrawableRes val sourceDrawableRes: Int? = null,
    val cachedSourceFilePath: String? = null,
    val originalWidth: Int = 0,
    val originalHeight: Int = 0,
    val hasAlpha: Boolean = false,
    val originalPreviewBitmap: Bitmap? = null,
    var snapshot: EditorSnapshot = EditorSnapshot(),
    val historyManager: EditorHistoryManager = EditorHistoryManager(),
    var isExportedClean: Boolean = true,
    val projectId: String = "proj_$id",
    var projectName: String = "Untitled Project",
    val isBlankProject: Boolean = false,
    val canvasBackgroundColor: Int = Color.TRANSPARENT,
    val isTransparentCanvas: Boolean = false,
    val projectVersion: Int = PixoraProjectConstants.CURRENT_PROJECT_VERSION,
    val createdAtMillis: Long = System.currentTimeMillis(),
    var updatedAtMillis: Long = System.currentTimeMillis(),
    val openedOriginUri: Uri? = null,
    @DrawableRes val openedOriginDrawableRes: Int? = null
) {
    fun matchesSource(uri: Uri?, @DrawableRes drawableRes: Int?): Boolean {
        val cmpUri = openedOriginUri ?: sourceUri
        val cmpRes = openedOriginDrawableRes ?: sourceDrawableRes
        return when {
            uri != null -> cmpUri?.toString() == uri.toString()
            drawableRes != null && drawableRes != 0 -> cmpUri == null && cmpRes == drawableRes
            else -> false
        }
    }
}
