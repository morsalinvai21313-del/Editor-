package com.pixora.studio.dialogs

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.pixora.studio.R
import com.pixora.studio.databinding.DialogSaveProjectBinding
import com.pixora.studio.importing.ImageLoaderHelper
import com.pixora.studio.rendering.ImageRenderPipeline
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.storage.ProjectShareHelper
import com.pixora.studio.models.PixoraProjectDocument
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

object SaveProjectDialogHelper {

    enum class SaveDestination {
        WORKSPACE_LIBRARY,
        DEVICE_FOLDER_SAF
    }

    fun show(
        activity: AppCompatActivity,
        initialProject: PixoraProjectDocument,
        previewSourceBitmap: Bitmap?,
        onSavedToWorkspace: (projectName: String) -> Unit,
        onRequestDeviceSafSave: (projectName: String) -> Unit,
        onError: (String) -> Unit
    ): AlertDialog {
        val dialogBinding = DialogSaveProjectBinding.inflate(LayoutInflater.from(activity))
        var destination = SaveDestination.WORKSPACE_LIBRARY
        var isBusy = false

        dialogBinding.etSaveProjectName.setText(initialProject.projectName)
        dialogBinding.etSaveProjectName.setSelection(initialProject.projectName.length)

        val layerCount = initialProject.snapshot.effectiveOverlayOrder().size + 1
        dialogBinding.tvSaveProjectMeta.text = activity.getString(
            R.string.projects_item_meta,
            initialProject.canvasWidth,
            initialProject.canvasHeight,
            layerCount
        )

        // Render live thumbnail into dialog preview (with blank-canvas fallback)
        activity.lifecycleScope.launch {
            val thumb = withContext(Dispatchers.Default) {
                runCatching {
                    val src = previewSourceBitmap?.takeIf { !it.isRecycled }
                        ?: ImageLoaderHelper.createBlankCanvasBitmap(
                            targetWidth = initialProject.canvasWidth,
                            targetHeight = initialProject.canvasHeight,
                            backgroundColor = initialProject.canvasBackgroundColor
                        )
                    ImageRenderPipeline.render(
                        source = src,
                        snapshot = initialProject.snapshot,
                        includeCrop = true,
                        context = activity.applicationContext,
                        includeOverlays = true
                    )
                }.getOrNull()
            }
            if (thumb != null && !thumb.isRecycled) {
                dialogBinding.ivSaveProjectThumb.setImageBitmap(thumb)
            }
        }

        fun updateDestPills() {
            val isWorkspace = destination == SaveDestination.WORKSPACE_LIBRARY
            dialogBinding.btnDestWorkspace.setBackgroundResource(
                if (isWorkspace) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark
            )
            dialogBinding.btnDestDeviceFolder.setBackgroundResource(
                if (!isWorkspace) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark
            )
        }
        updateDestPills()

        dialogBinding.btnDestWorkspace.setOnClickListener {
            if (!isBusy) {
                destination = SaveDestination.WORKSPACE_LIBRARY
                updateDestPills()
            }
        }
        dialogBinding.btnDestDeviceFolder.setOnClickListener {
            if (!isBusy) {
                destination = SaveDestination.DEVICE_FOLDER_SAF
                updateDestPills()
            }
        }

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(dialogBinding.root)
            .create()

        ViewCompat.setOnApplyWindowInsetsListener(dialogBinding.scrollSaveProjectRoot) { v, insets ->
            val sysBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            v.setPadding(0, 0, 0, sysBars.bottom.coerceAtLeast(0))
            insets
        }

        fun setBusy(busy: Boolean) {
            isBusy = busy
            dialogBinding.progressSaveProject.visibility = if (busy) View.VISIBLE else View.GONE
            dialogBinding.btnSaveProjectConfirm.isEnabled = !busy
            dialogBinding.btnSaveProjectCancel.isEnabled = !busy
            dialogBinding.btnSaveDialogShare.isEnabled = !busy
            dialogBinding.btnDestWorkspace.isEnabled = !busy
            dialogBinding.btnDestDeviceFolder.isEnabled = !busy
        }

        dialogBinding.btnSaveProjectCancel.setOnClickListener { dialog.dismiss() }

        dialogBinding.btnSaveDialogShare.setOnClickListener {
            val enteredName = dialogBinding.etSaveProjectName.text?.toString()?.trim()
                .orEmpty()
                .ifBlank { initialProject.projectName }
            val updatedProject = initialProject.copy(
                projectName = enteredName,
                updatedAtMillis = System.currentTimeMillis()
            )
            setBusy(true)
            activity.lifecycleScope.launch {
                val savedRes = PixoraProjectRepository.saveProjectToWorkspace(activity, updatedProject)
                val shareRes = if (savedRes.isSuccess) {
                    PixoraProjectRepository.prepareShareableProjectFile(activity, updatedProject)
                } else {
                    Result.failure(savedRes.exceptionOrNull() ?: IllegalStateException("Save failed"))
                }
                setBusy(false)
                shareRes.onSuccess { shareFile ->
                    onSavedToWorkspace(enteredName)
                    dialog.dismiss()
                    ProjectShareHelper.shareProjectFile(activity, shareFile, enteredName)
                }.onFailure { err ->
                    onError(err.message ?: activity.getString(R.string.export_error_generic, "Share failed"))
                }
            }
        }

        dialogBinding.btnSaveProjectConfirm.setOnClickListener {
            val enteredName = dialogBinding.etSaveProjectName.text?.toString()?.trim()
                .orEmpty()
                .ifBlank { initialProject.projectName }

            if (destination == SaveDestination.DEVICE_FOLDER_SAF) {
                dialog.dismiss()
                onRequestDeviceSafSave(enteredName)
                return@setOnClickListener
            }

            val updatedProject = initialProject.copy(
                projectName = enteredName,
                updatedAtMillis = System.currentTimeMillis()
            )
            setBusy(true)
            activity.lifecycleScope.launch {
                val result = PixoraProjectRepository.saveProjectToWorkspace(
                    context = activity,
                    project = updatedProject,
                    embedLocalAssets = true
                )
                setBusy(false)
                result.onSuccess { savedFile ->
                    if (savedFile.exists() && savedFile.length() > 0L) {
                        dialog.dismiss()
                        onSavedToWorkspace(enteredName)
                    } else {
                        onError(activity.getString(R.string.save_project_verify_failed))
                    }
                }.onFailure { err ->
                    onError(err.message ?: activity.getString(R.string.export_error_generic, "Save failed"))
                }
            }
        }

        dialog.show()
        dialog.window?.let { win ->
            val dm = activity.resources.displayMetrics
            val maxDialogWidth = (560f * dm.density).roundToInt()
            val horizontalPad = (28f * dm.density).roundToInt()
            val targetWidth = min(dm.widthPixels - horizontalPad, maxDialogWidth)
            if (targetWidth > 0) {
                win.setLayout(targetWidth, WindowManager.LayoutParams.WRAP_CONTENT)
            }
            @Suppress("DEPRECATION")
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        return dialog
    }
}
