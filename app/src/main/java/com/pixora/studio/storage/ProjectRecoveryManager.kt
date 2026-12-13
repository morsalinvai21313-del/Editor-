package com.pixora.studio.storage

import android.content.Context
import com.pixora.studio.models.PixoraProjectDocument
import com.pixora.studio.models.PixoraProjectLoadResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

data class RecoverableDraftSummary(
    val projectId: String,
    val projectName: String,
    val canvasWidth: Int,
    val canvasHeight: Int,
    val layerCount: Int,
    val savedAtMillis: Long
)

object ProjectRecoveryManager {

    private const val AUTOSAVE_DIR_NAME = "pixora_autosave"
    private const val DRAFT_FILE_NAME = "autosave_draft.pxproj"
    private const val DRAFT_META_FILE_NAME = "autosave_meta.json"

    private fun draftDir(context: Context): File =
        File(context.filesDir, AUTOSAVE_DIR_NAME).apply { if (!exists()) mkdirs() }

    private fun draftFile(context: Context): File = File(draftDir(context), DRAFT_FILE_NAME)

    private fun draftMetaFile(context: Context): File = File(draftDir(context), DRAFT_META_FILE_NAME)

    fun saveDraftAtomic(
        context: Context,
        project: PixoraProjectDocument
    ): Result<File> = runCatching {
        val target = draftFile(context)
        PixoraProjectRepository.writePxprojArchiveToFile(
            context = context,
            project = project,
            targetFile = target,
            embedLocalAssets = true
        )

        val metaObj = JSONObject().apply {
            put("projectId", project.projectId)
            put("projectName", project.projectName)
            put("canvasWidth", project.canvasWidth)
            put("canvasHeight", project.canvasHeight)
            put("layerCount", project.snapshot.effectiveOverlayOrder().size + 1)
            put("savedAtMillis", System.currentTimeMillis())
        }.toString()

        val metaTarget = draftMetaFile(context)
        val metaTmp = File(metaTarget.parentFile, "${DRAFT_META_FILE_NAME}.${UUID.randomUUID()}.tmp")
        metaTmp.writeText(metaObj, Charsets.UTF_8)
        if (metaTarget.exists()) metaTarget.delete()
        if (!metaTmp.renameTo(metaTarget)) {
            metaTmp.copyTo(metaTarget, overwrite = true)
            metaTmp.delete()
        }

        target
    }

    suspend fun saveDraftAtomicAsync(
        context: Context,
        project: PixoraProjectDocument
    ): Result<File> = withContext(Dispatchers.IO) {
        saveDraftAtomic(context, project)
    }

    fun hasRecoverableDraft(context: Context): Boolean {
        val f = draftFile(context)
        if (!f.exists() || f.length() <= 0L) return false
        return runCatching {
            ZipFile(f).use { zf ->
                zf.getEntry("document.json") != null
            }
        }.getOrDefault(false)
    }

    fun peekDraftSummary(context: Context): RecoverableDraftSummary? {
        if (!hasRecoverableDraft(context)) return null
        val meta = draftMetaFile(context)
        if (meta.exists() && meta.length() > 0L) {
            runCatching {
                val o = JSONObject(meta.readText(Charsets.UTF_8))
                return RecoverableDraftSummary(
                    projectId = o.optString("projectId", "draft"),
                    projectName = o.optString("projectName", "Untitled Project"),
                    canvasWidth = o.optInt("canvasWidth", 1080),
                    canvasHeight = o.optInt("canvasHeight", 1080),
                    layerCount = o.optInt("layerCount", 1),
                    savedAtMillis = o.optLong("savedAtMillis", meta.lastModified())
                )
            }
        }
        val f = draftFile(context)
        return runCatching {
            ZipFile(f).use { zf ->
                val entry = zf.getEntry("manifest.json") ?: return@use null
                val o = JSONObject(zf.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) })
                RecoverableDraftSummary(
                    projectId = o.optString("projectId", "draft"),
                    projectName = o.optString("projectName", "Untitled Project"),
                    canvasWidth = o.optInt("canvasWidth", 1080),
                    canvasHeight = o.optInt("canvasHeight", 1080),
                    layerCount = o.optInt("layerCount", 1),
                    savedAtMillis = o.optLong("updatedAtMillis", f.lastModified())
                )
            }
        }.getOrNull()
    }

    suspend fun loadRecoverableDraft(context: Context): Result<PixoraProjectLoadResult> {
        val f = draftFile(context)
        if (!f.exists() || f.length() <= 0L) {
            return Result.failure(IllegalStateException("No recoverable draft found"))
        }
        return PixoraProjectRepository.loadProjectWithReportFromFile(context, f)
    }

    fun clearDraft(context: Context) {
        runCatching {
            draftFile(context).delete()
            draftMetaFile(context).delete()
            val dir = File(context.filesDir, AUTOSAVE_DIR_NAME)
            if (dir.exists()) {
                dir.listFiles()?.filter { it.name.endsWith(".tmp") }?.forEach { it.delete() }
            }
        }
    }
}
