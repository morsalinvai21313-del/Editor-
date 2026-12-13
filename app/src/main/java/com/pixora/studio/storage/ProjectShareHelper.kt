package com.pixora.studio.storage

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.pixora.studio.R
import com.pixora.studio.models.PixoraProjectConstants
import java.io.File

object ProjectShareHelper {

    fun getShareUri(context: Context, projectFile: File): Uri {
        val authority = "${context.packageName}.fileprovider"
        return FileProvider.getUriForFile(context, authority, projectFile)
    }

    fun buildShareIntent(context: Context, projectFile: File, projectName: String): Intent {
        val shareUri = getShareUri(context, projectFile)
        val cleanName = projectName.ifBlank { context.getString(R.string.canvas_name_hint) }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = PixoraProjectConstants.PROJECT_MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, cleanName)
            putExtra(
                Intent.EXTRA_TEXT,
                context.getString(R.string.project_share_text, cleanName)
            )
            clipData = ClipData.newUri(context.contentResolver, cleanName, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(
            sendIntent,
            context.getString(R.string.project_share_chooser_title)
        ).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun shareProjectFile(context: Context, projectFile: File, projectName: String): Result<Intent> = runCatching {
        require(projectFile.exists() && projectFile.length() > 0L) {
            "Shareable project file does not exist or is empty"
        }
        val chooser = buildShareIntent(context, projectFile, projectName)
        context.startActivity(chooser)
        chooser
    }
}
