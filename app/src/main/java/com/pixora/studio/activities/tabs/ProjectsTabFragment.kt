package com.pixora.studio.activities.tabs

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.pixora.studio.activities.MainActivity
import com.pixora.studio.R
import com.pixora.studio.managers.HomeCatalog
import com.pixora.studio.databinding.FragmentProjectsTabBinding
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.exporting.ImageExportManager
import com.pixora.studio.importing.ImageLoaderHelper
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.storage.ProjectShareHelper
import com.pixora.studio.models.PixoraProjectConstants
import com.pixora.studio.models.PixoraProjectSummary
import com.pixora.studio.adapters.ProjectCardAdapter
import com.pixora.studio.adapters.SavedProjectAdapter
import com.pixora.studio.activities.EditorActivity
import com.pixora.studio.activities.ExportActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ProjectsTabFragment : Fragment() {

    private var _binding: FragmentProjectsTabBinding? = null
    private val binding get() = _binding!!
    private lateinit var savedAdapter: SavedProjectAdapter
    private var pendingSafExportSummary: PixoraProjectSummary? = null

    private val exportPxprojSafLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument(PixoraProjectConstants.PROJECT_MIME_TYPE)) { uri: Uri? ->
            val summary = pendingSafExportSummary
            pendingSafExportSummary = null
            if (uri == null || summary == null) return@registerForActivityResult
            val ctx = context ?: return@registerForActivityResult
            viewLifecycleOwner.lifecycleScope.launch {
                val loaded = PixoraProjectRepository.loadProjectWithReportFromFile(ctx, File(summary.filePath))
                loaded.onSuccess { report ->
                    val saved = PixoraProjectRepository.saveProjectToUri(ctx, uri, report.document)
                    saved.onSuccess {
                        showSnackbar(getString(R.string.project_export_copied_success, summary.projectName))
                    }.onFailure { err ->
                        showSnackbar(getString(R.string.export_error_generic, err.message ?: "Export failed"))
                    }
                }.onFailure { err ->
                    showSnackbar(getString(R.string.project_import_failed, err.message ?: "Error"))
                }
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentProjectsTabBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        savedAdapter = SavedProjectAdapter(
            onOpen = { summary -> openSavedProject(summary) },
            onRename = { summary -> showRenameDialog(summary) },
            onDuplicate = { summary -> duplicateSavedProject(summary) },
            onShare = { summary -> shareSavedProject(summary) },
            onExportProjectFile = { summary -> launchExportPxprojSaf(summary) },
            onExportImage = { summary -> exportProjectToImageStudio(summary) },
            onDelete = { summary -> confirmDeleteProject(summary) }
        )
        binding.rvSavedWorkspaceProjects.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSavedWorkspaceProjects.adapter = savedAdapter

        binding.rvProjectsGrid.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.rvProjectsGrid.adapter = ProjectCardAdapter(HomeCatalog.getRecentProjects()) { project ->
            startActivity(
                EditorActivity.createDrawableIntent(
                    context = requireContext(),
                    drawableRes = project.thumbRes
                )
            )
        }

        binding.btnProjectsPickPhoto.setOnClickListener {
            (activity as? MainActivity)?.openProjectEntrySheet(startInSetup = true)
        }
        binding.btnProjectsImportFile.setOnClickListener {
            (activity as? MainActivity)?.launchProjectImporter()
        }

        refreshSavedProjects()
    }

    override fun onResume() {
        super.onResume()
        refreshSavedProjects()
    }

    private fun refreshSavedProjects() {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val list = PixoraProjectRepository.listWorkspaceProjects(ctx)
            if (_binding == null) return@launch
            savedAdapter.submitList(list)
            binding.tvSavedProjectsEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            binding.rvSavedWorkspaceProjects.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun openSavedProject(summary: PixoraProjectSummary) {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = PixoraProjectRepository.loadProjectWithReportFromFile(ctx, File(summary.filePath))
            loaded.onSuccess { report ->
                EditorSessionManager.setPendingProjectLaunch(report.document, report.warnings)
                startActivity(EditorActivity.createPendingProjectIntent(ctx))
            }.onFailure { err ->
                val detail = err.message?.takeIf { it.isNotBlank() } ?: "Unreadable or corrupted project file"
                MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.project_import_error_title)
                    .setMessage(getString(R.string.project_import_failed, detail))
                    .setPositiveButton(R.string.dialog_ok, null)
                    .show()
            }
        }
    }

    private fun showRenameDialog(summary: PixoraProjectSummary) {
        val ctx = context ?: return
        val editText = TextInputEditText(ctx).apply {
            setHint(R.string.project_rename_hint)
            setText(summary.projectName)
            setSelection(text?.length ?: 0)
        }
        val pad = resources.getDimensionPixelSize(R.dimen.space_base)
        val container = FrameLayout(ctx).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(editText)
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.project_rename_title)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_apply) { _, _ ->
                val newName = editText.text?.toString()?.trim().orEmpty()
                if (newName.isNotEmpty()) {
                    viewLifecycleOwner.lifecycleScope.launch {
                        val res = PixoraProjectRepository.renameWorkspaceProject(ctx, summary.filePath, newName)
                        res.onSuccess {
                            showSnackbar(getString(R.string.project_renamed_success, newName))
                            refreshSavedProjects()
                        }.onFailure { err ->
                            showSnackbar(getString(R.string.export_error_generic, err.message ?: "Rename failed"))
                        }
                    }
                }
            }
            .show()
    }

    private fun duplicateSavedProject(summary: PixoraProjectSummary) {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val res = PixoraProjectRepository.duplicateWorkspaceProject(ctx, summary.filePath)
            res.onSuccess {
                showSnackbar(getString(R.string.project_duplicated_success, summary.projectName))
                refreshSavedProjects()
            }.onFailure { err ->
                showSnackbar(getString(R.string.export_error_generic, err.message ?: "Duplicate failed"))
            }
        }
    }

    private fun shareSavedProject(summary: PixoraProjectSummary) {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val res = PixoraProjectRepository.prepareShareableFromWorkspace(
                context = ctx,
                workspaceFilePath = summary.filePath,
                projectName = summary.projectName
            )
            res.onSuccess { shareFile ->
                ProjectShareHelper.shareProjectFile(ctx, shareFile, summary.projectName)
            }.onFailure { err ->
                showSnackbar(getString(R.string.export_error_generic, err.message ?: "Share failed"))
            }
        }
    }

    private fun launchExportPxprojSaf(summary: PixoraProjectSummary) {
        pendingSafExportSummary = summary
        val safeBase = ImageExportManager.sanitizeFileName(summary.projectName).ifBlank { "pixora_project" }
        exportPxprojSafLauncher.launch("$safeBase.${PixoraProjectConstants.PROJECT_FILE_EXTENSION}")
    }

    private fun exportProjectToImageStudio(summary: PixoraProjectSummary) {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = PixoraProjectRepository.loadProjectWithReportFromFile(ctx, File(summary.filePath))
            loaded.onSuccess { report ->
                val project = report.document
                val (resolvedUri, previewBmp) = withContext(Dispatchers.IO) {
                    val uri = project.sourceUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
                    val bmp = if (project.isBlankCanvas) {
                        ImageLoaderHelper.createBlankCanvasBitmap(
                            targetWidth = project.canvasWidth,
                            targetHeight = project.canvasHeight,
                            backgroundColor = project.canvasBackgroundColor
                        )
                    } else {
                        ImageLoaderHelper.loadPreview(ctx, uri, project.sourceDrawableRes, project.cachedSourceFilePath)
                            .getOrNull()?.previewBitmap
                            ?: ImageLoaderHelper.createBlankCanvasBitmap(
                                targetWidth = project.canvasWidth,
                                targetHeight = project.canvasHeight,
                                backgroundColor = project.canvasBackgroundColor
                            )
                    }
                    uri to bmp
                }
                EditorSessionManager.restoreProjectDocument(project, resolvedUri, previewBmp)
                startActivity(Intent(ctx, ExportActivity::class.java))
            }.onFailure { err ->
                showSnackbar(getString(R.string.project_import_failed, err.message ?: "Error"))
            }
        }
    }

    private fun confirmDeleteProject(summary: PixoraProjectSummary) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.projects_delete_confirm_title)
            .setMessage(getString(R.string.projects_delete_confirm_msg, summary.projectName))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.projects_delete_btn) { _, _ ->
                PixoraProjectRepository.deleteWorkspaceProject(summary.filePath)
                refreshSavedProjects()
            }
            .show()
    }

    private fun showSnackbar(message: String) {
        view?.let { Snackbar.make(it, message, Snackbar.LENGTH_LONG).show() }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
