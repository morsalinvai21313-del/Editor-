package com.example.ui.editor

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.SheetExportBinding
import com.example.engine.ImageExportManager
import com.example.model.ExportFormat
import com.example.utils.InsetsHelper
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

class ExportBottomSheet(
    private val viewModel: EditorViewModel
) : BottomSheetDialogFragment() {

    private var _binding: SheetExportBinding? = null
    private val binding get() = _binding!!

    private var selectedFormat: ExportFormat = ExportFormat.PNG
    private var selectedQuality: Int = 92
    private var exportSelectedObjectOnly: Boolean = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = SheetExportBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        InsetsHelper.applyBottomSheetInsets(binding.root)

        val state = viewModel.uiState.value
        val (outW, outH) = state.outputDimensions()
        binding.tvExportDimensions.text = getString(R.string.export_resolution_info, outW, outH)
        binding.etExportFileName.setText(ImageExportManager.defaultFileName())
        binding.tvExportQualityValue.text = getString(R.string.percent_format, selectedQuality)

        val validLayerId = state.selectedOverlayLayerId?.takeIf {
            state.workingSnapshot.hasOverlayOrGroupId(it)
        }
        binding.rbScopeObject.isEnabled = !validLayerId.isNullOrBlank()
        binding.rbScopeObject.alpha = if (!validLayerId.isNullOrBlank()) 1f else 0.5f

        binding.rgExportScope.setOnCheckedChangeListener { _, checkedId ->
            exportSelectedObjectOnly = checkedId == R.id.rbScopeObject && !validLayerId.isNullOrBlank()
        }

        binding.rgExportFormat.setOnCheckedChangeListener { _, checkedId ->
            selectedFormat = when (checkedId) {
                R.id.rbFormatJpg -> ExportFormat.JPG
                R.id.rbFormatWebp -> ExportFormat.WEBP
                else -> ExportFormat.PNG
            }
            updateFormatUi()
        }

        binding.sliderExportQuality.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                selectedQuality = value.toInt().coerceIn(10, 100)
                binding.tvExportQualityValue.text = getString(R.string.percent_format, selectedQuality)
            }
        }

        binding.btnConfirmExport.setOnClickListener {
            val fileName = binding.etExportFileName.text?.toString().orEmpty()
            val curState = viewModel.uiState.value
            val targetId = curState.selectedOverlayLayerId
            val needsPrompt = selectedFormat == ExportFormat.JPG &&
                (exportSelectedObjectOnly || curState.isTransparentCanvas || curState.workingSnapshot.background.isTransparent())
            if (needsPrompt) {
                val ctx = requireContext()
                val options = arrayOf(
                    getString(R.string.canvas_bg_white),
                    getString(R.string.export_jpg_bg_black),
                    getString(R.string.export_jpg_bg_charcoal),
                    getString(R.string.bg_custom_color)
                )
                com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.export_jpg_prompt_title)
                    .setMessage(R.string.export_jpg_prompt_message)
                    .setItems(options) { _, which ->
                        when (which) {
                            0 -> dispatchQuickExport(fileName, targetId, android.graphics.Color.WHITE)
                            1 -> dispatchQuickExport(fileName, targetId, android.graphics.Color.BLACK)
                            2 -> dispatchQuickExport(fileName, targetId, 0xFF1F2430.toInt())
                            else -> ColorPickerDialogHelper.show(
                                context = ctx,
                                initialColor = android.graphics.Color.WHITE,
                                titleRes = R.string.export_jpg_bg_label
                            ) { picked ->
                                dispatchQuickExport(fileName, targetId, picked or (0xFF shl 24))
                            }
                        }
                    }
                    .setNegativeButton(R.string.action_cancel, null)
                    .show()
            } else {
                dispatchQuickExport(fileName, targetId, android.graphics.Color.WHITE)
            }
        }

        updateFormatUi()
        observeExportState()
    }

    private fun dispatchQuickExport(fileName: String, targetId: String?, fallbackColor: Int) {
        if (exportSelectedObjectOnly && !targetId.isNullOrBlank()) {
            viewModel.exportSingleSelectedLayer(
                context = requireContext(),
                layerId = targetId,
                fileName = fileName,
                format = selectedFormat,
                quality = selectedQuality,
                solidFallbackColor = fallbackColor
            )
        } else {
            viewModel.exportFullResolution(
                context = requireContext(),
                format = selectedFormat,
                quality = selectedQuality,
                fileName = fileName,
                solidBackgroundFallbackColor = fallbackColor
            )
        }
    }

    private fun updateFormatUi() {
        val isLossy = selectedFormat != ExportFormat.PNG
        binding.qualitySection.visibility = if (isLossy) View.VISIBLE else View.GONE
        binding.tvPngLosslessNote.visibility = if (isLossy) View.GONE else View.VISIBLE
    }

    private fun observeExportState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    when (state.exportStatus) {
                        is ExportStatus.Exporting -> {
                            isCancelable = false
                            binding.exportProgressContainer.visibility = View.VISIBLE
                            binding.btnConfirmExport.isEnabled = false
                        }
                        is ExportStatus.Success -> {
                            isCancelable = true
                            binding.exportProgressContainer.visibility = View.GONE
                            binding.btnConfirmExport.isEnabled = true
                            dismissAllowingStateLoss()
                        }
                        is ExportStatus.Error -> {
                            isCancelable = true
                            binding.exportProgressContainer.visibility = View.GONE
                            binding.btnConfirmExport.isEnabled = true
                            dismissAllowingStateLoss()
                        }
                        is ExportStatus.Idle -> {
                            isCancelable = true
                            binding.exportProgressContainer.visibility = View.GONE
                            binding.btnConfirmExport.isEnabled = true
                        }
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
